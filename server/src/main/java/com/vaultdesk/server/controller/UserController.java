package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.UserDAO;
import com.vaultdesk.server.dao.UserMailPrefsDAO;
import com.vaultdesk.server.model.User;
import com.vaultdesk.server.security.AuthContext;
import com.vaultdesk.server.security.TokenStore;
import com.vaultdesk.server.service.NotificationRouter;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserDAO userDAO;
    private final UserMailPrefsDAO prefsDAO;
    private final TokenStore tokenStore;

    public UserController(UserDAO userDAO, UserMailPrefsDAO prefsDAO, TokenStore tokenStore) {
        this.userDAO = userDAO;
        this.prefsDAO = prefsDAO;
        this.tokenStore = tokenStore;
    }

    @GetMapping
    public ResponseEntity<?> getAllUsers() {
        return ResponseEntity.ok(userDAO.getAllUsers());
    }

    @GetMapping("/all")
    public ResponseEntity<?> getAllUsersAdmin() {
        return ResponseEntity.ok(userDAO.getAllUsersAdmin());
    }
    @PostMapping
    public ResponseEntity<?> createUser(@RequestBody Map<String, String> body) {
        String username  = body.get("username");
        String password  = body.get("password");
        String fullName  = body.get("fullName");
        String role      = body.get("role");
        int deptId       = body.get("deptId") != null
                ? Integer.parseInt(body.get("deptId")) : 0;
        String email     = body.get("email");

        if (username == null || password == null
                || fullName == null || role == null)
            return ResponseEntity.badRequest().body("Missing fields");

        String hash = sha256(password);
        userDAO.saveUser(username, hash, fullName, role, deptId,email);
        applyDefaultMailPrefs(username, role, email);
        return ResponseEntity.status(201).body("User created");
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateUser(@PathVariable int id, @RequestBody Map<String, String> body) {
        String fullName = body.get("fullName");
        String username = body.get("username");
        String email    = body.get("email");
        String role     = body.get("role");
        int deptId      = Integer.parseInt(body.get("deptId"));

        User before = userDAO.getUserById(id);
        int rows = userDAO.updateUser(id, fullName, username, email, role, deptId);
        if (rows == 0) return ResponseEntity.notFound().build();

        if (before != null && before.role() != null && !before.role().equals(role)) {
            tokenStore.invalidateSubject(id, "ADMIN");
        }
        return ResponseEntity.ok("User updated");
    }

    @PutMapping("/{id}/password")
    public ResponseEntity<?> changePassword(@PathVariable int id,
                                            @RequestBody Map<String, String> body,
                                            @RequestHeader(value = "Authorization", required = false) String auth) {
        var info = AuthContext.get();
        if (info == null || "EMPLOYEE".equals(info.subjectType()) || info.subjectId() != id)
            return ResponseEntity.status(403).body("You can only change your own password.");

        String currentPassword = body.get("currentPassword");
        String newPassword     = body.get("newPassword");
        if (currentPassword == null || newPassword == null)
            return ResponseEntity.badRequest().body("Missing fields");
        if (newPassword.length() < 6)
            return ResponseEntity.badRequest().body("Password must be at least 6 characters.");

        boolean changed = userDAO.changePassword(id, sha256(currentPassword), sha256(newPassword));
        if (!changed)
            return ResponseEntity.status(401).body("Current password is incorrect");

        String keep = (auth != null && auth.startsWith("Bearer ")) ? auth.substring(7) : null;
        tokenStore.invalidateSubjectExcept(id, "ADMIN", keep);
        return ResponseEntity.ok("Password changed");
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deactivateUser(@PathVariable int id) {
        int rows = userDAO.deactivateUser(id);
        if (rows == 0) return ResponseEntity.notFound().build();
        tokenStore.invalidateSubject(id, "ADMIN");
        return ResponseEntity.ok("User deactivated");
    }

    @PutMapping("/{id}/reactivate")
    public ResponseEntity<?> reactivate(@PathVariable int id) {
        int rows = userDAO.reactivateUser(id);
        if (rows == 0) return ResponseEntity.notFound().build();
        return ResponseEntity.ok("User reactivated");
    }

    /** New staff users get sensible mail events by role. No valid email = no events. HODs get none. */
    private void applyDefaultMailPrefs(String username, String role, String email) {
        try {
            if (!NotificationRouter.isValid(email)) return;
            User created = userDAO.getUserByUsername(username);
            if (created == null) return;

            Map<String, String> p = new LinkedHashMap<>();
            if ("ADMIN".equalsIgnoreCase(role)) {
                for (String e : List.of("TICKET_CREATED", "TICKET_ASSIGNED", "TICKET_STATUS_CHANGED",
                        "TICKET_CLOSED", "TICKET_SLA_BREACH", "DAILY_SUMMARY",
                        "PASSWORD_RESET_REQUESTED", "PASSWORD_RESET_COMPLETED")) {
                    p.put(e, "ALL");
                }
            } else if ("ENGINEER".equalsIgnoreCase(role)) {
                for (String e : List.of("TICKET_ASSIGNED", "TICKET_STATUS_CHANGED",
                        "TICKET_CLOSED", "TICKET_SLA_BREACH")) {
                    p.put(e, "ASSIGNED");
                }
            }
            if (!p.isEmpty()) prefsDAO.setPrefs(created.id(), p);
        } catch (Exception e) {
            System.out.println("Default mail events skipped for " + username + ": " + e.getMessage());
        }
    }

    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash)
                sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }
}