package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.*;
import com.vaultdesk.server.model.Asset;
import com.vaultdesk.server.model.Ticket;
import com.vaultdesk.server.model.TicketRequest;
import com.vaultdesk.server.service.EmailService;
import com.vaultdesk.server.service.TicketMail;
import com.vaultdesk.server.service.TicketMail.Kind;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tickets")
public class TicketController {

    private final TicketDAO ticketDAO;
    private final NotificationDAO notificationDAO;
    private final UserDAO userDAO;
    private final JdbcTemplate jdbc;
    private final EmailService emailService;
    private final EmployeeDAO employeeDAO;
    private final AssetDAO assetDAO;
    private final AssetLinkDAO assetLinkDAO;

    public TicketController(TicketDAO ticketDAO,
                            NotificationDAO notificationDAO,
                            UserDAO userDAO,
                            JdbcTemplate jdbc, EmailService emailService, EmployeeDAO employeeDAO,
                            AssetDAO assetDAO, AssetLinkDAO assetLinkDAO) {
        this.ticketDAO        = ticketDAO;
        this.notificationDAO  = notificationDAO;
        this.userDAO          = userDAO;
        this.jdbc             = jdbc;
        this.emailService     = emailService;
        this.employeeDAO      = employeeDAO;
        this.assetDAO         = assetDAO;
        this.assetLinkDAO     = assetLinkDAO;
    }

    // ── Helpers ───────────────────────────────────────────────────

    private String engineerName(int userId) {
        if (userId <= 0) return "Unassigned";
        var u = userDAO.getUserById(userId);
        return u != null ? u.fullName() : "Unassigned";
    }

    /** Builds a mail carrying EVERYTHING about the ticket as it is right now. Reporter comes from the right table. */
    private TicketMail mailFor(Kind kind, Ticket t) {
        TicketDAO.ReporterContact rc = ticketDAO.getReporterContact(t.id());
        return TicketMail.of(kind, t.ticketNo(), t.title())
                .description(t.description())
                .category(t.category())
                .priority(t.priority())
                .status(t.status())
                .department(t.department())
                .reporter(rc.name(), rc.email())
                .engineer(t.assignedTo(), t.assignedTo() > 0 ? engineerName(t.assignedTo()) : null);
    }

    /** In-app bell for the reporter, sent to the right table (employee or staff user). */
    private void notifyReporterInApp(Ticket t, String message, String type) {
        if (t.reportedBy() <= 0) return;
        if ("USER".equals(ticketDAO.getReporterType(t.id()))) {
            notificationDAO.notifyUser(t.reportedBy(), message, type, t.id());
        } else {
            notificationDAO.notifyEmployee(t.reportedBy(), message, type, t.id());
        }
    }

    private String departmentOfUser(int userId) {
        try {
            return jdbc.queryForObject(
                    "SELECT d.name FROM users u JOIN departments d ON d.id = u.dept_id WHERE u.id = ?",
                    String.class, userId);
        } catch (Exception e) {
            return null;
        }
    }

    // ── Reads (unchanged) ─────────────────────────────────────────
    @GetMapping
    public ResponseEntity<?> getalltickets() {
        return ResponseEntity.ok(ticketDAO.getAllTickets());
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getticketbyid(@PathVariable int id) {
        Ticket ticket = ticketDAO.getTicketById(id);
        if (ticket == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(ticket);
    }

    @GetMapping("/open")
    public ResponseEntity<?> getticketbystatus() {
        List<Ticket> ticket = ticketDAO.getOpenTickets();
        if (ticket == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(ticket);
    }

    @GetMapping("/assignee/{userId}")
    public ResponseEntity<?> getticketbyassign(@PathVariable int userId) {
        List<Ticket> ticket = ticketDAO.getTicketsByAssignee(userId);
        if (ticket == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(ticket);
    }

    @GetMapping("/assignee/{userId}/department/{seldeptId}")
    public ResponseEntity<?> getticketbyassign(@PathVariable int userId, @PathVariable int seldeptId) {
        List<Ticket> ticket = ticketDAO.getTicketsByAssigneeByDept(userId, seldeptId);
        if (ticket == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(ticket);
    }

    @GetMapping("/api/employees/{id}/ticket-defaults")
    public ResponseEntity<?> getTicketDefaults(@PathVariable int id) {
        Map<String, Object> result = new HashMap<>();
        result.put("department", employeeDAO.getDepartmentNameForEmployee(id));

        List<Asset> assets = assetDAO.getAssetsByEmployee(id);
        List<Integer> ids = assets.stream().map(Asset::id).toList();
        List<Map<String, Object>> links = assetLinkDAO.getLinksForAssetIds(ids);

        List<Map<String, Object>> assetList = new ArrayList<>();
        for (Asset a : assets) {
            Map<String, Object> m = new HashMap<>();
            m.put("id", a.id());
            m.put("assetTag", a.assetTag());
            m.put("name", a.name());
            long accCount = links.stream()
                    .filter(l -> ((Number) l.get("owner_asset_id")).intValue() == a.id())
                    .count();
            m.put("accessoryCount", accCount);
            assetList.add(m);
        }
        result.put("assets", assetList);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/department/{deptId}")
    public ResponseEntity<?> getByDept(@PathVariable int deptId) {
        return ResponseEntity.ok(ticketDAO.getTicketsByDept(deptId));
    }

    @GetMapping("/{id}/comments")
    public ResponseEntity<?> getComments(@PathVariable int id) {
        return ResponseEntity.ok(ticketDAO.getComments(id));
    }

    @GetMapping("/{id}/history")
    public ResponseEntity<?> getHistory(@PathVariable int id) {
        Map<String, Object> result = new HashMap<>();
        result.put("timeline", ticketDAO.getStatusHistory(id));
        result.put("cycles", ticketDAO.getShapedCycles(id));
        return ResponseEntity.ok(result);
    }

    @GetMapping("/export")
    public ResponseEntity<?> exportTickets(@RequestParam String from, @RequestParam String to) {
        List<Ticket> tickets = ticketDAO.getTicketsForExport(from, to);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Ticket t : tickets) {
            Map<String, Object> row = new HashMap<>();
            row.put("ticket", t);
            row.put("cycles", ticketDAO.getShapedCycles(t.id()));
            result.add(row);
        }
        return ResponseEntity.ok(result);
    }

    @GetMapping("/pending-closure/reporter/{employeeId}")
    public ResponseEntity<?> getPendingClosure(@PathVariable int employeeId) {
        return ResponseEntity.ok(ticketDAO.getTicketsPendingClosure(employeeId));
    }

    @GetMapping("/asset/{assetId}")
    public ResponseEntity<?> getByAsset(@PathVariable int assetId) {
        return ResponseEntity.ok(ticketDAO.getTicketsByAsset(assetId));
    }

    // ══════════════════════════════════════════════════════════════
    //  EVENT 1 — CREATE (admin app: the reporter is a staff USER)
    // ══════════════════════════════════════════════════════════════
    @PostMapping
    public ResponseEntity<?> savetickets(@RequestBody TicketRequest request) {
        String department = departmentOfUser(request.reportedBy());
        String ticketNo = ticketDAO.saveTicket(request.title(), request.description(),
                request.category(), request.priority(),
                request.reportedBy(), department, request.assetId(), "USER");

        Ticket created = ticketDAO.getTicketByNo(ticketNo);
        if (created != null) {
            emailService.sendTicketMail(mailFor(Kind.CREATED, created));
        }
        return ResponseEntity.status(201).body(Map.of(
                "success", true,
                "message", "Ticket created",
                "id", created != null ? created.id() : 0,
                "ticketNo", ticketNo
        ));
    }

    // ══════════════════════════════════════════════════════════════
    //  EVENT 2 — STATUS CHANGE (mail only if the status really changed)
    // ══════════════════════════════════════════════════════════════
    @PutMapping("/{id}/status")
    public ResponseEntity<?> updateticketstatus(
            @PathVariable int id,
            @RequestParam String status,
            @RequestParam(required = false, defaultValue = "") String resolution) {

        Ticket before = ticketDAO.getTicketById(id);
        if (before == null) return ResponseEntity.notFound().build();

        if (before.assignedTo() <= 0) {
            return ResponseEntity.badRequest()
                    .body("Ticket must be assigned to an engineer before its status can be changed.");
        }

        int changedBy = com.vaultdesk.server.security.AuthContext.currentSubjectId();
        int rows = ticketDAO.updateTicketStatus(id, status, resolution, changedBy);
        if (rows == 0) return ResponseEntity.notFound().build();

        Ticket after = ticketDAO.getTicketById(id);
        if (after == null) return ResponseEntity.ok("Status updated");

        if (!after.status().equals(before.status())) {
            notifyReporterInApp(after, "Your ticket status changed to: " + after.status(), "STATUS_CHANGED");

            Kind kind = "Closed".equalsIgnoreCase(after.status()) ? Kind.CLOSED : Kind.STATUS;
            emailService.sendTicketMail(mailFor(kind, after).resolution(after.resolution()));
        }
        return ResponseEntity.ok("Status updated");
    }

    // ══════════════════════════════════════════════════════════════
    //  EVENT 3 — ASSIGN (mail only if the engineer actually changed)
    // ══════════════════════════════════════════════════════════════
    @PutMapping("/{id}/assign")
    public ResponseEntity<?> assignticket(
            @PathVariable int id,
            @RequestParam int userId) {

        Ticket before = ticketDAO.getTicketById(id);
        if (before == null) return ResponseEntity.notFound().build();

        int rows = ticketDAO.assignTicket(id, userId);
        if (rows == 0) return ResponseEntity.notFound().build();

        if ("Open".equals(before.status())) {
            ticketDAO.updateTicketStatus(id, "In Progress", "",
                    com.vaultdesk.server.security.AuthContext.currentSubjectId());
        }

        Ticket after = ticketDAO.getTicketById(id);
        if (after == null) return ResponseEntity.ok("Ticket assigned");

        if (before.assignedTo() != userId) {
            notificationDAO.notifyUser(userId, "Ticket assigned to you: " + after.title(),
                    "TICKET_ASSIGNED", id);
            emailService.sendTicketMail(mailFor(Kind.ASSIGNED, after));
        }
        return ResponseEntity.ok("Ticket assigned");
    }

    // ══════════════════════════════════════════════════════════════
    //  EVENT 4 — REPORTER APPROVES CLOSURE
    // ══════════════════════════════════════════════════════════════
    @PutMapping("/{id}/approve-closure")
    public ResponseEntity<?> approveClosure(@PathVariable int id) {
        int rows = ticketDAO.approveClosure(id);
        if (rows == 0) return ResponseEntity.notFound().build();

        Ticket after = ticketDAO.getTicketById(id);
        if (after == null) return ResponseEntity.notFound().build();

        emailService.sendTicketMail(mailFor(Kind.CLOSED, after).resolution(after.resolution()));
        return ResponseEntity.ok("Ticket closed");
    }

    // ══════════════════════════════════════════════════════════════
    //  EVENT 5 — REPORTER DENIES CLOSURE (ticket goes back to In Progress)
    // ══════════════════════════════════════════════════════════════
    @PutMapping("/{id}/deny-closure")
    public ResponseEntity<?> denyClosure(@PathVariable int id, @RequestBody Map<String, String> body) {
        String reason = body.get("reason");
        int rows = ticketDAO.denyClosure(id, reason);
        if (rows == 0) return ResponseEntity.notFound().build();

        Ticket after = ticketDAO.getTicketById(id);
        if (after == null) return ResponseEntity.notFound().build();

        if (after.assignedTo() > 0) {
            notificationDAO.notifyUser(after.assignedTo(),
                    "Ticket closure denied: " + after.title(), "STATUS_CHANGED", id);
        }
        emailService.sendTicketMail(mailFor(Kind.DENIED, after).note(reason));
        return ResponseEntity.ok("Closure denied, ticket reopened");
    }

    // ── Comments (unchanged — comment mail arrives in step 10) ────
    @PostMapping("/{id}/comments")
    public ResponseEntity<?> addComment(
            @PathVariable int id,
            @RequestBody Map<String, String> body) {
        String comment = body.get("comment");
        int addedBy = body.get("addedBy") != null
                ? Integer.parseInt(body.get("addedBy")) : 0;
        if (comment == null || comment.trim().isEmpty())
            return ResponseEntity.badRequest().body("Comment required");

        ticketDAO.saveComment(id, comment, addedBy);

        Ticket ticket = ticketDAO.getTicketById(id);
        if (ticket != null) {
            if (ticket.assignedTo() > 0) {
                notificationDAO.notifyUser(ticket.assignedTo(),
                        "New comment on ticket: " + ticket.title(),
                        "COMMENT_ADDED", id);
            }
            if (ticket.reportedBy() > 0 && addedBy != ticket.reportedBy()) {
                notificationDAO.notifyEmployee(ticket.reportedBy(),
                        "New comment on your ticket: " + ticket.title(),
                        "COMMENT_ADDED", id);
            }
        }
        return ResponseEntity.status(201).body("Comment added");
    }
}