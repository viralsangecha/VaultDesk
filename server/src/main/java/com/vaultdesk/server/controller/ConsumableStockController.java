package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.ConsumableStockDAO;
import com.vaultdesk.server.model.ConsumableStock;
import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/consumables")
public class ConsumableStockController {
    private final ConsumableStockDAO consumableStockDAO;
    private final AuditLog audit;

    public ConsumableStockController(ConsumableStockDAO consumableStockDAO, AuditLog audit) {
        this.consumableStockDAO = consumableStockDAO;
        this.audit = audit;
    }

    @GetMapping
    public ResponseEntity<?> getAll() {
        return ResponseEntity.ok(consumableStockDAO.getAllConsumables());
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getById(@PathVariable int id) {
        ConsumableStock c = consumableStockDAO.getConsumableById(id);
        if (c == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(c);
    }


    @GetMapping("/low-stock")
    public ResponseEntity<?> getLowStock() {
        return ResponseEntity.ok(consumableStockDAO.getLowStock());
    }

    @PostMapping
    public ResponseEntity<?> save(@RequestBody ConsumableStock c) {
        consumableStockDAO.saveConsumable(c);
        audit.record("CREATE", "consumable_stock", 0, "Consumable added: " + c.name());
        return ResponseEntity.status(201).body("Consumable added");
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable int id, @RequestBody ConsumableStock c) {
        int rows = consumableStockDAO.updateConsumable(c);
        if (rows == 0) return ResponseEntity.notFound().build();
        audit.record("UPDATE", "consumable_stock", id, "Consumable updated: " + c.name());
        return ResponseEntity.ok("Consumable updated");
    }

    @PutMapping("/{id}/quantity")
    public ResponseEntity<?> updateQuantity(@PathVariable int id, @RequestParam int quantity,
                                            @RequestParam(defaultValue = "Correction") String changeType,
                                            @RequestParam(defaultValue = "") String notes) {
        int changedBy = com.vaultdesk.server.security.AuthContext.currentSubjectId();
        int rows = consumableStockDAO.updateQuantity(id, quantity, changeType, notes, changedBy);
        if (rows == 0) return ResponseEntity.notFound().build();
        return ResponseEntity.ok("Quantity updated");
    }

    @GetMapping("/{id}/stock-history")
    public ResponseEntity<?> getStockHistory(@PathVariable int id) {
        return ResponseEntity.ok(consumableStockDAO.getStockHistory(id));
    }
}