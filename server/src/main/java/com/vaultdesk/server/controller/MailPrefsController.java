package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.UserDAO;
import com.vaultdesk.server.dao.UserMailPrefsDAO;
import com.vaultdesk.server.model.User;
import com.vaultdesk.server.security.AuthContext;
import com.vaultdesk.server.service.AuditLog;
import com.vaultdesk.server.service.NotificationRouter;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/mail-prefs")
public class MailPrefsController {

    private final UserMailPrefsDAO prefsDAO;
    private final UserDAO userDAO;
    private final AuditLog audit;

    public MailPrefsController(UserMailPrefsDAO prefsDAO, UserDAO userDAO, AuditLog audit) {
        this.prefsDAO = prefsDAO;
        this.userDAO = userDAO;
        this.audit = audit;
    }

    private boolean isAdmin() {
        return AuthContext.get() != null && "ADMIN".equals(AuthContext.get().role());
    }

    /** The events a user can choose from. */
    @GetMapping("/events")
    public ResponseEntity<?> events() {
        if (!isAdmin()) return ResponseEntity.status(403).body("Admins only.");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, String> e : UserMailPrefsDAO.EVENTS.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", e.getKey());
            m.put("label", e.getValue());
            m.put("ticketEvent", UserMailPrefsDAO.isTicketEvent(e.getKey()));
            out.add(m);
        }
        return ResponseEntity.ok(out);
    }

    /** Picker list: every active user, straight from the users table. */
    @GetMapping("/users")
    public ResponseEntity<?> users() {
        if (!isAdmin()) return ResponseEntity.status(403).body("Admins only.");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : prefsDAO.listActiveUsers()) {
            String email = r.get("email") == null ? "" : (String) r.get("email");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", ((Number) r.get("id")).intValue());
            m.put("username", r.get("username"));
            m.put("fullName", r.get("full_name") == null ? "" : r.get("full_name"));
            m.put("role", r.get("role") == null ? "" : r.get("role"));
            m.put("email", email);
            m.put("emailOk", NotificationRouter.isValid(email));
            m.put("prefCount", ((Number) r.get("pref_count")).intValue());
            out.add(m);
        }
        return ResponseEntity.ok(out);
    }

    /** One user's choices: { userId, prefs: { EVENT: "ALL"|"ASSIGNED" } } */
    @GetMapping("/users/{id}")
    public ResponseEntity<?> get(@PathVariable int id) {
        if (!isAdmin()) return ResponseEntity.status(403).body("Admins only.");
        if (userDAO.getUserById(id) == null) return ResponseEntity.notFound().build();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("userId", id);
        out.put("prefs", prefsDAO.getPrefs(id));
        return ResponseEntity.ok(out);
    }

    /** Body: { "prefs": { "TICKET_ASSIGNED": "ASSIGNED", "TICKET_CREATED": "ALL" } }  — replaces all of that user's choices. */
    @PutMapping("/users/{id}")
    public ResponseEntity<?> save(@PathVariable int id, @RequestBody Map<String, Object> body) {
        if (!isAdmin()) return ResponseEntity.status(403).body("Only admins can change mail events.");

        User u = userDAO.getUserById(id);
        if (u == null || u.active() != 1) return ResponseEntity.status(404).body("User not found or inactive.");

        Object raw = body.get("prefs");
        if (!(raw instanceof Map<?, ?> incoming))
            return ResponseEntity.badRequest().body("'prefs' object is required.");

        Map<String, String> clean = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : incoming.entrySet()) {
            String event = String.valueOf(e.getKey());
            String scope = String.valueOf(e.getValue()).toUpperCase();
            if (!UserMailPrefsDAO.EVENTS.containsKey(event))
                return ResponseEntity.badRequest().body("Unknown event: " + event);
            if (!scope.equals("ALL") && !scope.equals("ASSIGNED"))
                return ResponseEntity.badRequest().body("Scope for " + event + " must be ALL or ASSIGNED.");
            if (scope.equals("ASSIGNED") && !UserMailPrefsDAO.isTicketEvent(event))
                return ResponseEntity.badRequest().body(event + " is not a ticket event, so 'only assigned tickets' does not apply.");
            clean.put(event, scope);
        }

        if (!clean.isEmpty() && !NotificationRouter.isValid(u.email()))
            return ResponseEntity.badRequest().body(
                    "'" + u.username() + "' has no valid email address. Set the email in User Management first.");

        prefsDAO.setPrefs(id, clean);
        audit.record("MAIL_EVENTS", "users", id,
                "Mail events changed for " + u.username() + ": " + clean.size() + " event(s)");
        return ResponseEntity.ok("Saved");
    }
}