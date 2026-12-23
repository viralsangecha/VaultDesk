package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.UserDAO;
import com.vaultdesk.server.dao.UserPermissionDAO;
import com.vaultdesk.server.model.User;
import com.vaultdesk.server.security.AuthContext;
import com.vaultdesk.server.security.PermissionGuard;
import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

@RestController
@RequestMapping("/api/users")
public class UserPermissionController {

    private final UserPermissionDAO permissionDAO;
    private final UserDAO userDAO;
    private final PermissionGuard guard;
    private final AuditLog audit;

    public UserPermissionController(UserPermissionDAO permissionDAO, UserDAO userDAO,
                                    PermissionGuard guard, AuditLog audit) {
        this.permissionDAO = permissionDAO;
        this.userDAO = userDAO;
        this.guard = guard;
        this.audit = audit;
    }

    private boolean callerIsAdmin() {
        var info = AuthContext.get();
        return info != null && "ADMIN".equals(info.role());
    }

    // ── Get permissions for a user ────────────────────────
    @GetMapping("/{id}/permissions")
    public ResponseEntity<?> getPermissions(@PathVariable int id) {
        // safety rule: a non-admin cannot look at an ADMIN account's rights (reading your own is always fine)
        if (!callerIsAdmin() && id != AuthContext.currentSubjectId()) {
            User target = userDAO.getUserById(id);
            if (target != null && "ADMIN".equalsIgnoreCase(target.role()))
                return ResponseEntity.status(403).body("Only an administrator can manage an ADMIN account.");
        }
        return ResponseEntity.ok(Map.of(
                "userId", id,
                "permissions", permissionDAO.getPermissions(id),
                "allPermissions",
                permissionDAO.getAllDefinedPermissions()
        ));
    }

    // ── Set permissions for a user ────────────────────────
    @PutMapping("/{id}/permissions")
    public ResponseEntity<?> setPermissions(
            @PathVariable int id,
            @RequestBody Map<String, Object> body) {
        Object permsObj = body.get("permissions");
        if (permsObj == null)
            return ResponseEntity.badRequest()
                    .body("permissions field required");

        @SuppressWarnings("unchecked")
        List<String> permissions = (List<String>) permsObj;

        if (!callerIsAdmin()) {
            User target = userDAO.getUserById(id);
            if (target == null) return ResponseEntity.status(404).body("User not found.");

            // safety rule 2: no touching an ADMIN account
            if ("ADMIN".equalsIgnoreCase(target.role()))
                return ResponseEntity.status(403).body("Only an administrator can change an ADMIN account.");

            // safety rule 3: these two rights can only be given or removed by an administrator
            for (String restricted : List.of("MANAGE_USERS", "MANAGE_SETTINGS")) {
                boolean had = permissionDAO.getPermissions(id).contains(restricted);
                boolean wants = permissions.contains(restricted);
                if (had != wants)
                    return ResponseEntity.status(403).body(
                            "Only an administrator can give or remove the right " + restricted + ".");
            }

            // safety rule 1: you can only give rights that you have yourself
            // (rights the person already has may stay, and removing rights is always allowed)
            Set<String> mine = new HashSet<>(permissionDAO.getPermissions(AuthContext.currentSubjectId()));
            Set<String> alreadyHas = new HashSet<>(permissionDAO.getPermissions(id));
            for (String p : permissions) {
                if (!alreadyHas.contains(p) && !mine.contains(p))
                    return ResponseEntity.status(403).body(
                            "You cannot give the right " + p + " because you do not have it yourself.");
            }
        }

        Set<String> before = new HashSet<>(permissionDAO.getPermissions(id));
        permissionDAO.setPermissions(id, permissions);
        guard.invalidate(id);

        // log exactly what changed (nothing is logged when the save changes nothing)
        Set<String> now = new HashSet<>(permissions);
        Set<String> added = new TreeSet<>(now);
        added.removeAll(before);
        Set<String> removed = new TreeSet<>(before);
        removed.removeAll(now);
        if (!added.isEmpty() || !removed.isEmpty()) {
            User target = userDAO.getUserById(id);
            audit.record("PERMISSIONS", "users", id,
                    "Rights changed for " + (target != null ? target.username() : "#" + id)
                            + (added.isEmpty() ? "" : "; added " + added)
                            + (removed.isEmpty() ? "" : "; removed " + removed));
        }
        return ResponseEntity.ok("Permissions updated");
    }
}