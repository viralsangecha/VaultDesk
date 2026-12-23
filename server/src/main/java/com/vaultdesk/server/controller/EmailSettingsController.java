package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.EmailSettingsDAO;
import com.vaultdesk.server.security.AuthContext;
import com.vaultdesk.server.service.AuditLog;
import com.vaultdesk.server.service.EmailService;
import com.vaultdesk.server.service.NotificationRouter;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/email-settings")
public class EmailSettingsController {

    private final EmailSettingsDAO settingsDAO;
    private final EmailService emailService;
    private final AuditLog audit;

    public EmailSettingsController(EmailSettingsDAO settingsDAO, EmailService emailService, AuditLog audit) {
        this.settingsDAO = settingsDAO;
        this.emailService = emailService;
        this.audit = audit;
    }

    private boolean isAdmin() {
        return "ADMIN".equals(AuthContext.get() != null ? AuthContext.get().role() : null);
    }

    @GetMapping
    public ResponseEntity<?> get() {
        EmailSettingsDAO.EmailSettings s = settingsDAO.getSettings();
        if (s == null) {
            return ResponseEntity.ok(Map.of("configured", false, "publicUrl", ""));
        }
        Map<String, Object> result = new java.util.HashMap<>();
        result.put("configured", true);
        result.put("smtpHost", s.smtpHost());
        result.put("smtpPort", s.smtpPort());
        result.put("username", s.username());
        result.put("fromName", s.fromName());
        result.put("enabled", s.enabled());
        result.put("publicUrl", s.publicUrl() != null ? s.publicUrl() : "");
        // password intentionally never returned to the client
        return ResponseEntity.ok(result);
    }

    @PutMapping
    public ResponseEntity<?> save(@RequestBody Map<String, Object> body) {
        if (!isAdmin()) return ResponseEntity.status(403).body("Only admins can change email settings.");
        settingsDAO.saveSettings(
                (String) body.get("smtpHost"),
                ((Number) body.get("smtpPort")).intValue(),
                (String) body.get("username"),
                resolvePassword((String) body.get("password")),
                (String) body.getOrDefault("fromName", "VaultDesk"),
                Boolean.TRUE.equals(body.get("enabled")),
                (String) body.getOrDefault("publicUrl", ""));
        Object pw = body.get("password");
        audit.record("EMAIL_SETTINGS", "email_settings", 1,
                "Email settings saved: host " + body.get("smtpHost") + ", port " + body.get("smtpPort")
                        + ", sender " + body.get("username") + ", enabled " + body.get("enabled")
                        + ", public URL " + body.get("publicUrl")
                        + (pw != null && !String.valueOf(pw).isEmpty() ? ", password changed" : ""));
        return ResponseEntity.ok("Saved");
    }

    /** Sends a real test mail with the SAVED settings and reports the real reason if it fails. */
    @PostMapping("/test")
    public ResponseEntity<?> test(@RequestBody Map<String, String> body) {
        if (!isAdmin()) return ResponseEntity.status(403).body("Only admins can send a test mail.");
        String to = body.get("to");
        if (!NotificationRouter.isValid(to)) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "That is not a valid email address."));
        }
        String error = emailService.sendTestMail(to.trim());
        if (error == null) {
            return ResponseEntity.ok(Map.of("success", true, "message", "Test mail sent to " + to.trim()));
        }
        return ResponseEntity.badRequest().body(Map.of("success", false, "message", error));
    }

    private String resolvePassword(String submitted) {
        if (submitted != null && !submitted.isEmpty()) return submitted;
        EmailSettingsDAO.EmailSettings current = settingsDAO.getSettings();
        return current != null && current.password() != null ? current.password() : "";
    }
}