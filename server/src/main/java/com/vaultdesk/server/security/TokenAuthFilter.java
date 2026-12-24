package com.vaultdesk.server.security;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@Order(1)
public class TokenAuthFilter implements Filter {

    private final TokenStore tokenStore;
    private final PermissionGuard guard;

    // Paths that don't require a token — keep this list tight and explicit.
    private static final List<String> OPEN_PATHS = List.of(
            "/api/auth/login",
            "/api/auth/validate",
            "/api/auth/logout",
            "/api/employee/auth/login",
            "/api/auth/forgot-password",
            "/api/auth/reset-password",
            "/api/employee/auth/forgot-password",
            "/api/employee/auth/reset-password",
            "/api/forgot-password",
            "/api/reset-password",
            "/api/reset-password/check",
            "/api/health",
            "/api/version",
            "/api/version/download",
            "/api/system-status"
    );

    /** Only ADMIN-role staff may touch these. */
    private static final List<String> ADMIN_ONLY_PREFIXES = List.of(
            "/api/backup",
            "/api/email-settings",
            "/api/mail-prefs",
            "/api/notification-rules"
    );

    private static final Pattern USER_PATH = Pattern.compile("^/api/users/(\\d+)(/.*)?$");

    private static final String CSP =
            "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; " +
                    "img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; " +
                    "base-uri 'none'; form-action 'self'; object-src 'none'";

    public TokenAuthFilter(TokenStore tokenStore, PermissionGuard guard) {
        this.tokenStore = tokenStore;
        this.guard = guard;
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;

        // security headers on everything: pages, scripts and API
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Content-Security-Policy", CSP);

        // refuse path tricks like /portal/../api/users/all or /api/%2e%2e/...
        String raw = request.getRequestURI() == null ? "" : request.getRequestURI().toLowerCase();
        if (raw.contains("..") || raw.contains("%2e") || raw.contains(";")) {
            reject(response, 400, "Bad request path.");
            return;
        }

        // decide on the NORMALIZED path, never the raw one
        String path = request.getServletPath();
        if (path == null || path.isEmpty()) path = request.getRequestURI();

        if (!path.startsWith("/api/")) {
            chain.doFilter(req, res);          // static pages/JS/CSS aren't guarded
            return;
        }
        response.setHeader("Cache-Control", "no-store");

        if (OPEN_PATHS.contains(path)) {
            chain.doFilter(req, res);
            return;
        }

        String header = request.getHeader("Authorization");
        String token = (header != null && header.startsWith("Bearer ")) ? header.substring(7) : null;

        TokenStore.TokenInfo info = tokenStore.validate(token);
        if (info == null) {
            reject(response, 401, "Not authenticated. Please log in again.");
            return;
        }

        if ("EMPLOYEE".equals(info.subjectType())) {
            // employee tokens: the self-service API and nothing else
            if (!path.startsWith("/api/employee/")) {
                reject(response, 403, "Not allowed.");
                return;
            }
        } else if (!staffAllowed(request.getMethod(), path, info)) {
            reject(response, 403, "You do not have permission to do this.");
            return;
        }

        try {
            AuthContext.set(info);
            chain.doFilter(req, res);
        } finally {
            AuthContext.clear();
        }
    }

    private boolean staffAllowed(String method, String path, TokenStore.TokenInfo info) {
        if ("ADMIN".equals(info.role())) return true;

        for (String p : ADMIN_ONLY_PREFIXES) {
            if (path.equals(p) || path.startsWith(p + "/")) return false;
        }
        // creating users: needs MANAGE_USERS (the controller applies the safety rules)
        if (path.equals("/api/users") && !"GET".equalsIgnoreCase(method))
            return guard.has(info.subjectId(), "MANAGE_USERS");

        Matcher m = USER_PATH.matcher(path);
        if (m.matches()) {
            int id = Integer.parseInt(m.group(1));
            String rest = m.group(2) == null ? "" : m.group(2);
            boolean self = id == info.subjectId();
            if (rest.equals("/password")) return self;                                         // own password only
            if (rest.equals("/permissions") && self && "GET".equalsIgnoreCase(method)) return true; // read own rights
            return guard.has(info.subjectId(), "MANAGE_USERS");   // edit / deactivate / reactivate / give rights
        }
        return guard.allow(method, path, info);
    }

    private void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"success\":false,\"message\":\"" + message + "\"}");
    }
}