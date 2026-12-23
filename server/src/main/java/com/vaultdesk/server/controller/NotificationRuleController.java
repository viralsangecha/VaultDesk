package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.NotificationRuleDAO;
import com.vaultdesk.server.security.AuthContext;
import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/notification-rules")
public class NotificationRuleController {

    private final NotificationRuleDAO ruleDAO;
    private final AuditLog audit;

    public NotificationRuleController(NotificationRuleDAO ruleDAO, AuditLog audit) {
        this.ruleDAO = ruleDAO;
        this.audit = audit;
    }

    @GetMapping
    public ResponseEntity<?> getAll() {
        return ResponseEntity.ok(ruleDAO.getAllRules());
    }

    @PutMapping("/{eventKey}")
    public ResponseEntity<?> update(@PathVariable String eventKey, @RequestBody Map<String, Object> body) {
        if (!isAdmin()) return ResponseEntity.status(403).body("Only admins can change notification rules.");
        boolean enabled = Boolean.TRUE.equals(body.get("enabled"));
        boolean notifyReporter = Boolean.TRUE.equals(body.get("notifyReporter"));
        ruleDAO.updateRule(eventKey, enabled, notifyReporter);
        audit.record("NOTIFICATION_RULE", "notification_rules", 0,
                "Rule " + eventKey + ": enabled " + enabled + ", notify reporter " + notifyReporter);
        return ResponseEntity.ok("Updated");
    }

    private boolean isAdmin() {
        return AuthContext.get() != null && "ADMIN".equals(AuthContext.get().role());
    }
}