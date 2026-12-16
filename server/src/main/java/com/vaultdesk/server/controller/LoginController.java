package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.UserDAO;
import com.vaultdesk.server.dao.UserPermissionDAO;
import com.vaultdesk.server.model.User;
import com.vaultdesk.server.security.LoginThrottle;
import com.vaultdesk.server.security.TokenStore;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class LoginController {

    private final UserDAO userDAO;
    private final UserPermissionDAO permissionDAO;
    private final JdbcTemplate jdbc;
    private final TokenStore tokenStore;
    private final LoginThrottle throttle;

    public LoginController(UserDAO userDAO, UserPermissionDAO permissionDAO,
                           JdbcTemplate jdbc, TokenStore tokenStore, LoginThrottle throttle) {
        this.userDAO       = userDAO;
        this.permissionDAO = permissionDAO;
        this.jdbc          = jdbc;
        this.tokenStore    = tokenStore;
        this.throttle      = throttle;
    }

    private static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> request) {
        String username = request.get("username");
        String password = request.get("password");
        if (username == null || username.isBlank() || password == null || password.isEmpty())
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Missing fields"));

        String key = LoginThrottle.key("ADMIN", username);
        long locked = throttle.lockedSeconds(key);
        if (locked > 0) return EmployeeAuthController.tooMany(locked);

        if (userDAO.validateLogin(username, sha256(password))) {
            throttle.success(key);
            User user = userDAO.getUserByUsername(username);
            userDAO.updateLastLogin(user.id());
            try {
                jdbc.update(
                        "INSERT INTO activity_log " +
                                "(user_id, action, table_name, record_id, details, logged_at) " +
                                "VALUES (?, 'LOGIN', 'users', ?, ?, datetime('now'))",
                        user.id(), user.id(), "Login: " + user.username());
            } catch (Exception ignored) {}
            return ResponseEntity.ok(session(user));
        }
        throttle.fail(key);
        return ResponseEntity.status(401).body(Map.of(
                "success", false,
                "message", "Invalid credentials"
        ));
    }

    /** Admin-app auto-login with the stored password hash. */
    @PostMapping("/validate")
    public ResponseEntity<?> validate(@RequestBody Map<String, String> body) {
        String username     = body.get("username");
        String passwordHash = body.get("passwordHash");
        if (username == null || username.isBlank() || passwordHash == null || passwordHash.isEmpty())
            return ResponseEntity.badRequest().build();

        String key = LoginThrottle.key("ADMIN", username);
        long locked = throttle.lockedSeconds(key);
        if (locked > 0) return EmployeeAuthController.tooMany(locked);

        if (userDAO.validateLogin(username, passwordHash)) {
            throttle.success(key);
            User user = userDAO.getUserByUsername(username);
            userDAO.updateLastLogin(user.id());
            return ResponseEntity.ok(session(user));
        }
        throttle.fail(key);
        return ResponseEntity.status(401).build();
    }

    private Map<String, Object> session(User user) {
        List<String> permissions = permissionDAO.getPermissions(user.id());
        String token = tokenStore.issue(user.id(), "ADMIN", user.role());
        return Map.of(
                "success",     true,
                "message",     "Login successful",
                "role",        user.role(),
                "fullName",    user.fullName(),
                "userId",      user.id(),
                "deptId",      user.deptId(),
                "permissions", permissions,
                "token",       token
        );
    }
}