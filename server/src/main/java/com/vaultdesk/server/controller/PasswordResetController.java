package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.*;
import com.vaultdesk.server.model.Employee;
import com.vaultdesk.server.model.User;
import com.vaultdesk.server.security.LoginThrottle;
import com.vaultdesk.server.security.PasswordService;
import com.vaultdesk.server.security.TokenStore;
import com.vaultdesk.server.service.AuditLog;
import com.vaultdesk.server.service.EmailService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.MessageDigest;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class PasswordResetController {

    private static final String GENERIC =
            "If that username exists and has an email address on file, a reset link has been sent. " +
                    "If nothing arrives in a few minutes, please contact the IT department.";

    private final UserDAO userDAO;
    private final EmployeeDAO employeeDAO;
    private final PasswordResetDAO resetDAO;
    private final EmailService emailService;
    private final EmailSettingsDAO emailSettingsDAO;
    private final LoginThrottle throttle;
    private final TokenStore tokenStore;
    private final AuditLog audit;
    private final PasswordService passwords;
    private final RememberTokenDAO rememberTokens;

    public PasswordResetController(UserDAO userDAO, EmployeeDAO employeeDAO,
                                   PasswordResetDAO resetDAO, EmailService emailService,
                                   EmailSettingsDAO emailSettingsDAO,
                                   LoginThrottle throttle, TokenStore tokenStore, AuditLog audit,
                                   PasswordService passwords, RememberTokenDAO rememberTokens) {
        this.userDAO = userDAO;
        this.employeeDAO = employeeDAO;
        this.resetDAO = resetDAO;
        this.emailService = emailService;
        this.emailSettingsDAO = emailSettingsDAO;
        this.throttle = throttle;
        this.tokenStore = tokenStore;
        this.audit = audit;
        this.passwords = passwords;
        this.rememberTokens = rememberTokens;
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<?> forgotPassword(@RequestBody Map<String, String> body) {
        String username = body.get("username") == null ? "" : body.get("username").trim();
        String userType = "ADMIN".equalsIgnoreCase(body.getOrDefault("userType", "EMPLOYEE")) ? "ADMIN" : "EMPLOYEE";

        if (username.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Please enter your username."));
        }
        // throttled by the typed username, so it behaves the same whether or not the account exists
        if (!throttle.allowReset(LoginThrottle.key("RESET-" + userType, username))) {
            return ResponseEntity.status(429).body(Map.of("success", false,
                    "message", "Too many reset requests. Please wait a few minutes and try again."));
        }

        try {
            if ("ADMIN".equals(userType)) {
                User u = userDAO.getUserByUsername(username);
                if (u == null || u.active() != 1) {
                    System.out.println("[Reset] ADMIN '" + username + "': no active account — nothing sent");
                } else if (u.email() == null || u.email().isBlank()) {
                    System.out.println("[Reset] ADMIN '" + username + "': account has no email on file — nothing sent");
                } else {
                    String token = resetDAO.createToken("ADMIN", u.id());
                    emailService.sendPasswordResetLink(u.email(), u.fullName(), resetLink(token));
                    emailService.sendPasswordResetRequestedToAdmins(username, "ADMIN");
                    audit.recordAs("SYSTEM", 0, "PASSWORD_RESET_REQUESTED", "users", u.id(),
                            "Reset link requested for account " + u.username());
                }
            } else {
                Employee e = employeeDAO.getEmployeeByUsername(username);
                if (e == null) {
                    System.out.println("[Reset] EMPLOYEE '" + username + "': no active account — nothing sent");
                } else if (e.email() == null || e.email().isBlank()) {
                    System.out.println("[Reset] EMPLOYEE '" + username + "': account has no email on file — nothing sent");
                } else {
                    String token = resetDAO.createToken("EMPLOYEE", e.id());
                    emailService.sendPasswordResetLink(e.email(), e.name(), resetLink(token));
                    emailService.sendPasswordResetRequestedToAdmins(username, "EMPLOYEE");
                    audit.recordAs("SYSTEM", 0, "PASSWORD_RESET_REQUESTED", "employees", e.id(),
                            "Reset link requested for employee " + e.name() + " (" + username + ")");
                }
            }
        } catch (Exception ex) {
            System.out.println("[Reset] ERROR for '" + username + "': " + ex.getMessage());
        }
        // identical answer in every case
        return ResponseEntity.ok(Map.of("success", true, "message", GENERIC));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<?> resetPassword(@RequestBody Map<String, String> body) {
        String token = body.get("token");
        String newPassword = body.get("newPassword");
        if (newPassword == null || newPassword.length() < 6) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Password must be at least 6 characters."));
        }
        if (newPassword.equals("Welcome@123")) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Please choose a password other than the default."));
        }

        if (passwords.tooLong(newPassword)) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Password is too long (at most 72 bytes)."));
        }
        PasswordResetDAO.TokenInfo info = resetDAO.validateToken(token);
        if (info == null) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "This reset link is invalid or has expired."));
        }

        if ("ADMIN".equals(info.subjectType())) {
            userDAO.forceUpdatePassword(info.subjectId(), passwords.hash(newPassword));
            rememberTokens.deleteAllForUser(info.subjectId());
            User u = userDAO.getUserById(info.subjectId());
            if (u != null) emailService.notifyAllAboutSuccessfulReset(u.email(), u.username());
        } else {
            employeeDAO.forceUpdatePassword(info.subjectId(), passwords.hash(newPassword));
            Employee e = employeeDAO.getEmployeeById(info.subjectId());
            if (e != null) emailService.notifyAllAboutSuccessfulReset(e.email(), e.name());
        }
        resetDAO.markUsed(token);
        boolean staff = "ADMIN".equals(info.subjectType());
        audit.recordAs(staff ? "USER" : "EMPLOYEE", info.subjectId(), "PASSWORD_RESET",
                staff ? "users" : "employees", info.subjectId(),
                "Password reset completed with an email link");
        // anyone logged in with the old password is signed out everywhere
        tokenStore.invalidateSubject(info.subjectId(), info.subjectType());
        return ResponseEntity.ok(Map.of("success", true, "message", "Password reset successfully. You can now log in."));
    }

    private String resetLink(String token) {
        return emailSettingsDAO.getPublicUrl() + "/portal/reset-password.html?token=" + token;
    }

    /** Lets the reset page check a link before showing the form. Reveals nothing but valid/invalid and the account type. */
    @GetMapping("/reset-password/check")
    public ResponseEntity<?> checkToken(@RequestParam(required = false) String token) {
        PasswordResetDAO.TokenInfo info = (token == null || token.isBlank()) ? null : resetDAO.validateToken(token);
        if (info == null) return ResponseEntity.ok(Map.of("valid", false));
        return ResponseEntity.ok(Map.of("valid", true, "userType", info.subjectType()));
    }

}