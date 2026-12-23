package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.AssetSpecsDAO;
import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/assets")
public class AssetSpecsController {

    private final AssetSpecsDAO specsDAO;
    private final AuditLog audit;

    public AssetSpecsController(AssetSpecsDAO specsDAO, AuditLog audit) {
        this.specsDAO = specsDAO;
        this.audit = audit;
    }

    @GetMapping("/{id}/specs")
    public ResponseEntity<?> getSpecs(@PathVariable int id) {
        return ResponseEntity.ok(specsDAO.getSpecsByAsset(id));
    }

    @PutMapping("/{id}/specs")
    public ResponseEntity<?> saveSpecs(
            @PathVariable int id,
            @RequestBody Map<String, String> specs) {
        specsDAO.saveAllSpecs(id, specs);
        audit.record("UPDATE", "asset_specs", id, "Specifications saved for asset #" + id + " (" + specs.size() + " values)");
        return ResponseEntity.ok("Specs saved");
    }

    @DeleteMapping("/{id}/specs")
    public ResponseEntity<?> deleteSpecs(@PathVariable int id) {
        specsDAO.deleteAllSpecs(id);
        audit.record("DELETE", "asset_specs", id, "Specifications cleared for asset #" + id);
        return ResponseEntity.ok("Specs deleted");
    }
}