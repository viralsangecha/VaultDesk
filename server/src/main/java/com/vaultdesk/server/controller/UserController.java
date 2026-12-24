package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.RememberTokenDAO;
import com.vaultdesk.server.dao.UserDAO;
import com.vaultdesk.server.dao.UserMailPrefsDAO;
import com.vaultdesk.server.model.User;
import com.vaultdesk.server.security.AuthContext;
import com.vaultdesk.server.security.PasswordService;
import com.vaultdesk.server.security.PermissionGuard;
import com.vaultdesk.server.security.TokenStore;
import com.vaultdesk.server.service.AuditLog;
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
    private final PermissionGuard guard;
    private final AuditLog audit;
    private final PasswordService passwords;
    private final RememberTokenDAO rememberTokens;

    public UserController(UserDAO userDAO, UserMailPrefsDAO prefsDAO, TokenStore tokenStore,
                          PermissionGuard guard, AuditLog audit, PasswordService passwords,
                          RememberTokenDAO rememberTokens) {
        this.userDAO = userDAO;
        this.prefsDAO = prefsDAO;
        this.tokenStore = tokenStore;
        this.guard = guard;
        this.audit = audit;
        this.passwords = passwords;
        this.rememberTokens = rememberTokens;
    }

    private boolean callerIsAdmin() {
        var info = AuthContext.get();
        return info != null && "ADMIN".equals(info.role());
    }

    private boolean isAdminAccount(User u) {
        return u != null && "ADMIN".equalsIgnoreCase(u.role());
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

        // safety rule: only an administrator can create an ADMIN account
        if (!callerIsAdmin() && "ADMIN".equalsIgnoreCase(role))
            return ResponseEntity.status(403).body("Only an administrator can create an ADMIN account.");

        if (password.length() < 6)
            return ResponseEntity.badRequest().body("Password must be at least 6 characters.");
        if (passwords.tooLong(password))
            return ResponseEntity.badRequest().body("Password is too long (at most 72 bytes).");
        String hash = passwords.hash(password);
        userDAO.saveUser(username, hash, fullName, role, deptId, email);
        applyDefaultMailPrefs(username, role, email);

        User created = userDAO.getUserByUsername(username);
        audit.record("CREATE", "users", created != null ? created.id() : 0,
                "User created: " + username + " (role " + role + ")");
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

        // safety rules: a non-admin cannot touch an ADMIN account, and cannot make anyone ADMIN
        if (!callerIsAdmin()) {
            if (isAdminAccount(before))
                return ResponseEntity.status(403).body("Only an administrator can change an ADMIN account.");
            if ("ADMIN".equalsIgnoreCase(role))
                return ResponseEntity.status(403).body("Only an administrator can make a user ADMIN.");
        }

        int rows = userDAO.updateUser(id, fullName, username, email, role, deptId);
        if (rows == 0) return ResponseEntity.notFound().build();

        if (before != null && before.role() != null && !before.role().equals(role)) {
            tokenStore.invalidateSubject(id, "ADMIN");
        }
        guard.invalidate(id);

        StringBuilder what = new StringBuilder("User updated: " + username);
        if (before != null && before.role() != null && !before.role().equals(role))
            what.append(", role ").append(before.role()).append(" -> ").append(role);
        if (before != null && before.deptId() != deptId)
            what.append(", department ").append(before.deptId()).append(" -> ").append(deptId);
        audit.record("UPDATE", "users", id, what.toString());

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

        if (passwords.tooLong(newPassword))
            return ResponseEntity.badRequest().body("Password is too long (at most 72 bytes).");
        User me = userDAO.getUserById(id);
        if (me == null || me.active() != 1 || !passwords.verify(currentPassword, me.passwordHash()))
            return ResponseEntity.status(401).body("Current password is incorrect");
        userDAO.forceUpdatePassword(id, passwords.hash(newPassword));
        rememberTokens.deleteAllForUser(id);

        String keep = (auth != null && auth.startsWith("Bearer ")) ? auth.substring(7) : null;
        tokenStore.invalidateSubjectExcept(id, "ADMIN", keep);
        audit.record("PASSWORD_CHANGE", "users", id, "Password changed by the user");
        return ResponseEntity.ok("Password changed");
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deactivateUser(@PathVariable int id) {
        User target = userDAO.getUserById(id);
        if (!callerIsAdmin() && isAdminAccount(target))
            return ResponseEntity.status(403).body("Only an administrator can deactivate an ADMIN account.");

        int rows = userDAO.deactivateUser(id);
        if (rows == 0) return ResponseEntity.notFound().build();
        tokenStore.invalidateSubject(id, "ADMIN");
        rememberTokens.deleteAllForUser(id);
        guard.invalidate(id);
        audit.record("DEACTIVATE", "users", id,
                "User deactivated: " + (target != null ? target.username() : "#" + id));
        return ResponseEntity.ok("User deactivated");
    }

    @PutMapping("/{id}/reactivate")
    public ResponseEntity<?> reactivate(@PathVariable int id) {
        User target = userDAO.getUserById(id);
        if (!callerIsAdmin() && isAdminAccount(target))
            return ResponseEntity.status(403).body("Only an administrator can reactivate an ADMIN account.");

        int rows = userDAO.reactivateUser(id);
        if (rows == 0) return ResponseEntity.notFound().build();
        guard.invalidate(id);
        audit.record("REACTIVATE", "users", id,
                "User reactivated: " + (target != null ? target.username() : "#" + id));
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
}