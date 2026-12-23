package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.VendorContactDAO;
import com.vaultdesk.server.model.VendorContact;
import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/vendors")
public class VendorContactController
{
    private final VendorContactDAO vendorContactDAO;
    private final AuditLog audit;

    public VendorContactController(VendorContactDAO vendorContactDAO, AuditLog audit)
    {
        this.vendorContactDAO=vendorContactDAO;
        this.audit = audit;
    }

    @GetMapping
    public ResponseEntity<?> getAllVendors()
    {
        return ResponseEntity.ok(vendorContactDAO.getAllVendors());
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getVendorById(@PathVariable int id) {
        VendorContact v = vendorContactDAO.getVendorById(id);
        if (v == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(v);
    }

    @GetMapping("/all")
    public ResponseEntity<?> getAllVendorsAdmin() {
        return ResponseEntity.ok(vendorContactDAO.getAllVendorsAdmin());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deactivate(@PathVariable int id) {
        int rows = vendorContactDAO.deactivateVendor(id);
        if (rows == 0) return ResponseEntity.notFound().build();
        audit.record("DEACTIVATE", "vendor_contacts", id, "Vendor deactivated #" + id);
        return ResponseEntity.ok("Vendor deactivated");
    }

    @PutMapping("/{id}/reactivate")
    public ResponseEntity<?> reactivate(@PathVariable int id) {
        int rows = vendorContactDAO.reactivateVendor(id);
        if (rows == 0) return ResponseEntity.notFound().build();
        audit.record("REACTIVATE", "vendor_contacts", id, "Vendor reactivated #" + id);
        return ResponseEntity.ok("Vendor reactivated");
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateVendor(
            @PathVariable int id,
            @RequestBody VendorContact vendor) {
        int rows = vendorContactDAO.updateVendor(vendor);
        if (rows == 0) return ResponseEntity.notFound().build();
        audit.record("UPDATE", "vendor_contacts", id, "Vendor updated: " + vendor.name());
        return ResponseEntity.ok("Vendor updated");
    }

    @PostMapping
    public ResponseEntity<?> saveVendor(@RequestBody VendorContact vendorContact) {
        vendorContactDAO.saveVendor(vendorContact);
        audit.record("CREATE", "vendor_contacts", 0, "Vendor added: " + vendorContact.name());
        return ResponseEntity.status(201).body("Vendor added");
    }
}
