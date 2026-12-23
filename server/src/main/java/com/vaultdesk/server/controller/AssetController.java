package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.AssetDAO;
import com.vaultdesk.server.dao.AssetHistoryDAO;
import com.vaultdesk.server.dao.AssetLinkDAO;
import com.vaultdesk.server.model.Asset;
import com.vaultdesk.server.security.AuthContext;
import com.vaultdesk.server.security.PermissionGuard;
import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/assets")
public class AssetController {

    private final AssetDAO assetDAO;
    private final AssetHistoryDAO historyDAO;
    private final JdbcTemplate jdbc;
    private final AssetLinkDAO assetLinkDAO;
    private final PermissionGuard guard;
    private final AuditLog audit;

    public AssetController(AssetDAO assetDAO,
                           AssetHistoryDAO historyDAO,
                           JdbcTemplate jdbc, AssetLinkDAO assetLinkDAO,
                           PermissionGuard guard, AuditLog audit) {
        this.assetDAO   = assetDAO;
        this.historyDAO = historyDAO;
        this.jdbc       = jdbc;
        this.assetLinkDAO = assetLinkDAO;
        this.guard      = guard;
        this.audit      = audit;
    }

    /** The logged-in staff user (from the token). */
    private int actor() {
        return AuthContext.currentSubjectId();
    }

    // ── Department-head helpers ───────────────────────────
    /** Same asset with its department replaced. */
    private Asset inDept(Asset a, int dept) {
        return new Asset(a.id(), a.assetTag(), a.name(), a.category(), a.brand(), a.model(),
                a.serialNumber(), dept, a.location(), a.status(), a.assignedTo(), a.assignedDate(),
                a.purchaseDate(), a.warrantyExpiry(), a.vendorId(), a.purchaseCost(), a.notes(),
                a.createdAt(), a.updatedAt());
    }

    /** True when a department head asks about an asset outside their department. */
    private boolean outsideScope(int assetId) {
        int lim = guard.limitDept();
        if (lim == 0) return false;
        Asset a = assetDAO.getAssetById(assetId);
        return a == null || a.departmentId() != lim;
    }

    // ── Reads ─────────────────────────────────────────────
    @GetMapping
    public ResponseEntity<?> getallasset() {
        List<Asset> all = assetDAO.getAllAssets();
        int lim = guard.limitDept();
        if (lim != 0 && all != null)
            all = all.stream().filter(a -> a.departmentId() == lim).toList();
        return ResponseEntity.ok(all);
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getassetbyid(@PathVariable int id) {
        Asset asset = assetDAO.getAssetById(id);
        if (asset == null)
            return ResponseEntity.notFound().build();
        int lim = guard.limitDept();
        if (lim != 0 && asset.departmentId() != lim)
            return ResponseEntity.notFound().build();
        return ResponseEntity.ok(asset);
    }

    @GetMapping("/department/{deptId}")
    public ResponseEntity<?> getassetbydeptid(
            @PathVariable int deptId) {
        int lim = guard.limitDept();
        if (lim != 0 && deptId != lim)
            return ResponseEntity.status(403).body("You can only see your own department.");
        List<Asset> assets =
                assetDAO.getAssetsByDepartment(deptId);
        if (assets == null)
            return ResponseEntity.notFound().build();
        return ResponseEntity.ok(assets);
    }

    @GetMapping("/employee/{employeeId}")
    public ResponseEntity<?> getByEmployee(
            @PathVariable int employeeId) {
        List<Asset> list = assetDAO.getAssetsByEmployee(employeeId);
        int lim = guard.limitDept();
        if (lim != 0 && list != null)
            list = list.stream().filter(a -> a.departmentId() == lim).toList();
        return ResponseEntity.ok(list);
    }

    // ── Create ────────────────────────────────────────────
    @PostMapping
    public ResponseEntity<?> saveassets(@RequestBody Asset asset) {
        // a department head can only add to their own department (empty department = their own)
        int lim = guard.limitDept();
        if (lim != 0) {
            if (lim < 0 || (asset.departmentId() != 0 && asset.departmentId() != lim))
                return ResponseEntity.status(403).body("You can only add assets to your own department.");
            asset = inDept(asset, lim);
        }

        assetDAO.saveAsset(asset);

        // ── Get the id of the asset we just added (asset_tag is unique) ──
        int newId = 0;
        try {
            Integer found = jdbc.queryForObject(
                    "SELECT id FROM assets WHERE asset_tag = ?", Integer.class, asset.assetTag());
            newId = found != null ? found : 0;
        } catch (Exception ignored) {}

        // ── Auto log history ──────────────────────────────
        historyDAO.logHistory(newId,
                "Asset created and added to inventory",
                0, asset.assignedTo(), "", actor());

        if (asset.assignedTo() > 0) {
            historyDAO.logHistory(newId,
                    "Asset assigned to employee on creation",
                    0, asset.assignedTo(), "", actor());
        }

        audit.record("CREATE", "assets", newId,
                "Asset added: " + asset.name()
                        + " [" + asset.assetTag() + "]");

        return ResponseEntity.status(201).body("Assets added");
    }

    // ── Update ────────────────────────────────────────────
    @PutMapping("/{id}")
    public ResponseEntity<?> updateAsset(
            @PathVariable int id,
            @RequestBody Asset asset) {
        // the URL and the body must point at the same asset
        if (asset.id() != id)
            return ResponseEntity.badRequest().body("Asset id in the body does not match the URL.");

        // Get old asset to compare assigned_to
        Asset old = assetDAO.getAssetById(id);

        int lim = guard.limitDept();
        if (lim != 0) {
            if (old == null || old.departmentId() != lim)
                return ResponseEntity.status(403).body("This asset is not in your department.");
            if (asset.departmentId() != lim)
                return ResponseEntity.status(403).body("You cannot move an asset to another department.");
        }

        int rows = assetDAO.updateAsset(asset);
        if (rows == 0)
            return ResponseEntity.notFound().build();

        // ── Auto log assignment change ────────────────────
        if (old != null
                && old.assignedTo() != asset.assignedTo()) {
            historyDAO.logHistory(id,
                    "Asset reassigned",
                    old.assignedTo(),
                    asset.assignedTo(),
                    "Assignment updated", actor());
        }

        // ── Auto log status change ────────────────────────
        if (old != null
                && !old.status().equals(asset.status())) {
            historyDAO.logHistory(id,
                    "Status changed to: " + asset.status(),
                    0, 0, "", actor());
        }

        audit.record("UPDATE", "assets", id,
                "Asset updated: " + asset.name());

        return ResponseEntity.ok("Asset updated");
    }

    @PutMapping("/{id}/status")
    public ResponseEntity<?> updateasset(
            @PathVariable int id,
            @RequestParam String status) {
        if (outsideScope(id))
            return ResponseEntity.status(403).body("This asset is not in your department.");

        int rows = assetDAO.updateAssetStatus(id, status);
        if (rows == 0)
            return ResponseEntity.notFound().build();

        // ── Auto log ──────────────────────────────────────
        historyDAO.logHistory(id,
                "Status changed to: " + status,
                0, 0, "", actor());

        audit.record("UPDATE", "assets", id,
                "Asset #" + id
                        + " status changed to: " + status);

        return ResponseEntity.ok("Assets Status updated");
    }

    // ── Links ─────────────────────────────────────────────
    @GetMapping("/{id}/links")
    public ResponseEntity<?> getLinks(@PathVariable int id) {
        if (outsideScope(id))
            return ResponseEntity.status(403).body("This asset is not in your department.");
        return ResponseEntity.ok(assetLinkDAO.getLinksForAsset(id));
    }

    @PostMapping("/{id}/links")
    public ResponseEntity<?> addLink(@PathVariable int id, @RequestBody Map<String, Object> body) {
        int linkedAssetId = ((Number) body.get("linkedAssetId")).intValue();
        if (outsideScope(id) || outsideScope(linkedAssetId))
            return ResponseEntity.status(403).body("Both assets must be in your department.");
        String linkType = (String) body.getOrDefault("linkType", "");
        int newId = assetLinkDAO.addLink(id, linkedAssetId, linkType);
        if (newId == 0) {
            return ResponseEntity.badRequest().body("Already linked, or cannot link an asset to itself.");
        }
        audit.record("CREATE", "asset_links", newId,
                "Asset #" + id + " linked with asset #" + linkedAssetId);
        return ResponseEntity.status(201).body(Map.of("id", newId));
    }

    @DeleteMapping("/links/{linkId}")
    public ResponseEntity<?> removeLink(@PathVariable int linkId) {
        int rows = assetLinkDAO.removeLink(linkId);
        if (rows == 0) return ResponseEntity.notFound().build();
        audit.record("DELETE", "asset_links", linkId, "Asset link removed #" + linkId);
        return ResponseEntity.ok("Link removed");
    }
}