package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.MaintenanceLogDAO;
import com.vaultdesk.server.model.MaintenanceLog;
import com.vaultdesk.server.security.AuthContext;
import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/maintenance")
public class MaintenanceLogController {
    private final MaintenanceLogDAO maintenanceLogDAO;
    private final AuditLog audit;

    public MaintenanceLogController(MaintenanceLogDAO maintenanceLogDAO, AuditLog audit) {
        this.maintenanceLogDAO = maintenanceLogDAO;
        this.audit = audit;
    }

    /** Same log with "logged by" set to the logged-in person, whatever the app sent. */
    private MaintenanceLog withActor(MaintenanceLog l) {
        return new MaintenanceLog(l.id(), l.assetId(), l.maintenanceType(), l.description(),
                l.doneByInternal(), l.doneByVendor(), l.cost(), l.maintenanceDate(), l.nextDueDate(),
                l.status(), l.notes(), AuthContext.currentSubjectId(), l.createdAt());
    }

    @GetMapping
    public ResponseEntity<?> getAll() {
        return ResponseEntity.ok(maintenanceLogDAO.getAllLogs());
    }

    @GetMapping("/asset/{assetId}")
    public ResponseEntity<?> getByAsset(@PathVariable int assetId) {
        return ResponseEntity.ok(maintenanceLogDAO.getLogsByAsset(assetId));
    }

    @PostMapping
    public ResponseEntity<?> save(@RequestBody MaintenanceLog log) {
        maintenanceLogDAO.saveLog(withActor(log));
        audit.record("CREATE", "maintenance_log", 0,
                "Maintenance logged for asset #" + log.assetId() + " (" + log.maintenanceType() + ")");
        return ResponseEntity.status(201).body("Maintenance log added");
    }

    @GetMapping("/department/{deptId}")
    public ResponseEntity<?> getByDept(@PathVariable int deptId) {
        return ResponseEntity.ok(maintenanceLogDAO.getLogsByDept(deptId));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(
            @PathVariable int id,
            @RequestBody MaintenanceLog log) {
        // the URL and the body must point at the same log
        if (log.id() != id)
            return ResponseEntity.badRequest().body("Maintenance id in the body does not match the URL.");
        int rows = maintenanceLogDAO.updateLog(log);
        if (rows == 0) return ResponseEntity.notFound().build();
        audit.record("UPDATE", "maintenance_log", id, "Maintenance log updated #" + id);
        return ResponseEntity.ok("Maintenance log updated");
    }
}