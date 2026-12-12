package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.*;
import com.vaultdesk.server.model.Asset;
import com.vaultdesk.server.model.Ticket;
import com.vaultdesk.server.model.TicketRequest;
import com.vaultdesk.server.service.EmailService;
import com.vaultdesk.server.service.TicketMail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/employee")
public class EmployeePortalController {

    private final TicketDAO ticketDAO;
    private final AssetDAO assetDAO;
    private final EmployeeDAO employeeDAO;
    private final NotificationDAO notificationDAO;
    private final JdbcTemplate jdbc;
    private final UserDAO userDAO;
    private final EmailService emailService;
    private final AssetLinkDAO assetLinkDAO;

    public EmployeePortalController(TicketDAO ticketDAO,
                                    AssetDAO assetDAO,
                                    EmployeeDAO employeeDAO,
                                    NotificationDAO notificationDAO,
                                    JdbcTemplate jdbc, UserDAO userDAO, EmailService emailService, AssetLinkDAO assetLinkDAO) {
        this.ticketDAO        = ticketDAO;
        this.assetDAO         = assetDAO;
        this.employeeDAO      = employeeDAO;
        this.notificationDAO  = notificationDAO;
        this.jdbc             = jdbc;
        this.userDAO=userDAO;
        this.emailService = emailService;
        this.assetLinkDAO = assetLinkDAO;
    }

    // ── My Tickets ────────────────────────────────────────
    @GetMapping("/tickets/{employeeId}")
    public ResponseEntity<?> getMyTickets(
            @PathVariable int employeeId) {
        return ResponseEntity.ok(
                ticketDAO.getTicketsByReporter(employeeId));
    }

    // ── Raise Ticket ──────────────────────────────────────
    @PostMapping("/tickets")
    public ResponseEntity<?> raiseTicket(@RequestBody TicketRequest request) {
        String department = employeeDAO.getDepartmentNameForEmployee(request.reportedBy());

        // saveTicket returns the ticket number, so we load exactly THIS ticket
        String ticketNo = ticketDAO.saveTicket(
                request.title(), request.description(),
                request.category(), request.priority(),
                request.reportedBy(), department, request.assetId(), "EMPLOYEE");
        Ticket created = ticketDAO.getTicketByNo(ticketNo);
        int newId = created != null ? created.id() : 0;

        // in-app bell for admins
        notificationDAO.notifyAllAdmins(jdbc,
                "New ticket from employee: " + request.title(),
                "TICKET_CREATED", newId);

        // the reporter here is ALWAYS an employee
        var employee = employeeDAO.getEmployeeById(request.reportedBy());
        emailService.sendTicketMail(
                TicketMail.of(TicketMail.Kind.CREATED, ticketNo, request.title())
                        .description(request.description())
                        .category(request.category())
                        .priority(request.priority())
                        .status("Open")
                        .department(department)
                        .reporter(employee != null ? employee.name() : "Unknown",
                                employee != null ? employee.email() : null));

        return ResponseEntity.status(201).body(Map.of(
                "success", true,
                "message", "Ticket raised",
                "id", newId,
                "ticketNo", ticketNo
        ));
    }

    // ── My Assets ─────────────────────────────────────────
    @GetMapping("/assets/{employeeId}")
    public ResponseEntity<?> getMyAssets(
            @PathVariable int employeeId) {
        return ResponseEntity.ok(
                assetDAO.getAssetsByEmployee(employeeId));
    }

    // ── Profile ───────────────────────────────────────────
    @GetMapping("/profile/{employeeId}")
    public ResponseEntity<?> getProfile(
            @PathVariable int employeeId) {
        var emp = employeeDAO.getEmployeeById(employeeId);
        if (emp == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(emp);
    }

    // ── Change Password ───────────────────────────────────
    @PutMapping("/auth/password/{employeeId}")
    public ResponseEntity<?> changePassword(
            @PathVariable int employeeId,
            @RequestBody Map<String, String> body) {
        String current = body.get("currentPassword");
        String newPwd  = body.get("newPassword");
        if (current == null || newPwd == null)
            return ResponseEntity.badRequest().body("Missing fields");
        int rows = employeeDAO.changeEmployeePassword(
                employeeId, sha256(current), sha256(newPwd));
        if (rows == 0)
            return ResponseEntity.status(401)
                    .body("Current password incorrect");
        return ResponseEntity.ok("Password changed");
    }

    @PutMapping("/credentials/{employeeId}")
    public ResponseEntity<?> setCredentials(
            @PathVariable int employeeId,
            @RequestBody Map<String, String> body) {
        String username = body.get("username");
        String password = body.get("password");
        if (username == null || password == null)
            return ResponseEntity.badRequest().body("Missing fields");
        int rows = employeeDAO.setEmployeeCredentials(
                employeeId, username, sha256(password));
        if (rows == 0) return ResponseEntity.notFound().build();
        return ResponseEntity.ok("Credentials set");
    }

    // ── Employee app version ──────────────────────────────
    private static final String EMPLOYEE_LATEST_VERSION = "1.1.1";
    private static final String EMPLOYEE_CHANGELOG =
            "Initial release of VaultDesk Employee";

    @GetMapping("/version")
    public ResponseEntity<?> getEmployeeVersion() {
        return ResponseEntity.ok(Map.of(
                "version",     EMPLOYEE_LATEST_VERSION,
                "downloadUrl", "/api/employee/version/download",
                "changelog",   EMPLOYEE_CHANGELOG
        ));
    }

    @GetMapping("/assets-full/{employeeId}")
    public ResponseEntity<?> getMyAssetsFull(@PathVariable int employeeId) {
        List<Asset> assets = assetDAO.getAssetsByEmployee(employeeId);
        List<Integer> ids = assets.stream().map(Asset::id).toList();
        List<Map<String, Object>> links = assetLinkDAO.getLinksForAssetIds(ids);

        List<Map<String, Object>> result = new ArrayList<>();
        for (Asset a : assets) {
            Map<String, Object> row = new HashMap<>();
            row.put("id", a.id());
            row.put("assetTag", a.assetTag());
            row.put("name", a.name());
            row.put("category", a.category());
            row.put("status", a.status());
            List<Map<String, Object>> accessories = links.stream()
                    .filter(l -> ((Number) l.get("owner_asset_id")).intValue() == a.id())
                    .toList();
            row.put("linkedAssets", accessories);
            result.add(row);
        }
        return ResponseEntity.ok(result);
    }

    @GetMapping("/version/download")
    public ResponseEntity<org.springframework.core.io.Resource> downloadEmployeeJar() {
        java.io.File jar = new java.io.File("vaultdesk-employee-fat.jar");
        if (!jar.exists()) return ResponseEntity.notFound().build();
        org.springframework.core.io.Resource resource =
                new org.springframework.core.io.FileSystemResource(jar);
        return ResponseEntity.ok()
                .header("Content-Disposition",
                        "attachment; filename=vaultdesk-employee-fat.jar")
                .header("Content-Type", "application/java-archive")
                .body(resource);
    }

    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash)
                sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }
}