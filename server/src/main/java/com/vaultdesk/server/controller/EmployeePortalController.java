package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.*;
import com.vaultdesk.server.model.Asset;
import com.vaultdesk.server.model.Employee;
import com.vaultdesk.server.model.Ticket;
import com.vaultdesk.server.model.TicketRequest;
import com.vaultdesk.server.security.AuthContext;
import com.vaultdesk.server.security.PasswordService;
import com.vaultdesk.server.security.TokenStore;
import com.vaultdesk.server.service.AuditLog;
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
import java.util.Set;

@RestController
@RequestMapping("/api/employee")
public class EmployeePortalController {

    private static final Set<String> CATEGORIES = Set.of("Hardware", "Software", "SAP", "CCTV", "Printer",
            "Drive", "Zoho Mail", "Adobe acrobat", "IVMS", "Network", "General", "other");
    private static final Set<String> PRIORITIES = Set.of("Low", "Medium", "High", "Critical");

    private final TicketDAO ticketDAO;
    private final AssetDAO assetDAO;
    private final EmployeeDAO employeeDAO;
    private final NotificationDAO notificationDAO;
    private final JdbcTemplate jdbc;
    private final UserDAO userDAO;
    private final EmailService emailService;
    private final AssetLinkDAO assetLinkDAO;
    private final TokenStore tokenStore;
    private final AuditLog audit;
    private final PasswordService passwords;

    public EmployeePortalController(TicketDAO ticketDAO, AssetDAO assetDAO, EmployeeDAO employeeDAO,
                                    NotificationDAO notificationDAO, JdbcTemplate jdbc, UserDAO userDAO,
                                    EmailService emailService, AssetLinkDAO assetLinkDAO, TokenStore tokenStore, AuditLog audit,PasswordService passwords) {
        this.ticketDAO       = ticketDAO;
        this.assetDAO        = assetDAO;
        this.employeeDAO     = employeeDAO;
        this.notificationDAO = notificationDAO;
        this.jdbc            = jdbc;
        this.userDAO         = userDAO;
        this.emailService    = emailService;
        this.assetLinkDAO    = assetLinkDAO;
        this.tokenStore      = tokenStore;
        this.audit          = audit;
        this.passwords        = passwords;
    }

    // ═════════════ helpers ═════════════

    private boolean isEmployee() {
        var info = AuthContext.get();
        return info != null && "EMPLOYEE".equals(info.subjectType());
    }

    private int meId() { return AuthContext.currentSubjectId(); }

    /** True when an employee token is being used on someone else's id. Staff tokens pass. */
    private boolean notSelf(int employeeId) { return isEmployee() && meId() != employeeId; }

    private ResponseEntity<?> forbidden() {
        return ResponseEntity.status(403).body(Map.of("success", false, "message", "Not allowed."));
    }

    private ResponseEntity<?> notFound() {
        return ResponseEntity.status(404).body(Map.of("success", false, "message", "Not found."));
    }

    private ResponseEntity<?> bad(String message) {
        return ResponseEntity.badRequest().body(Map.of("success", false, "message", message));
    }

    /** The ticket, only if THIS employee raised it. Anything else looks like "not found". */
    private Ticket ownedTicket(int ticketId) {
        Ticket t = ticketDAO.getTicketById(ticketId);
        if (t == null) return null;
        if (t.reportedBy() != meId() || !"EMPLOYEE".equals(ticketDAO.getReporterType(ticketId))) return null;
        return t;
    }

    private String engineerName(int userId) {
        if (userId <= 0) return null;
        var u = userDAO.getUserById(userId);
        return u != null ? u.fullName() : null;
    }

    private String assetLabel(int assetId) {
        if (assetId <= 0) return "No asset";
        Asset a = assetDAO.getAssetById(assetId);
        return a == null ? "Asset #" + assetId : a.assetTag() + " — " + a.name();
    }

    private TicketMail mailFor(TicketMail.Kind kind, Ticket t) {
        TicketDAO.ReporterContact rc = ticketDAO.getReporterContact(t.id());
        return TicketMail.of(kind, t.ticketNo(), t.title())
                .description(t.description()).category(t.category()).priority(t.priority())
                .status(t.status()).department(t.department())
                .reporter(rc.name(), rc.email())
                .engineer(t.assignedTo(), engineerName(t.assignedTo()));
    }

    // ═════════════ profile ═════════════

    @GetMapping("/me")
    public ResponseEntity<?> me() {
        if (!isEmployee()) return forbidden();
        Employee e = employeeDAO.getEmployeeById(meId());
        if (e == null) return notFound();
        Map<String, Object> out = new HashMap<>();
        out.put("employeeId", e.id());
        out.put("name", e.name());
        out.put("empCode", e.empCode() != null ? e.empCode() : "");
        out.put("designation", e.designation() != null ? e.designation() : "");
        out.put("email", e.email() != null ? e.email() : "");
        out.put("departmentId", e.departmentId());
        out.put("department", employeeDAO.getDepartmentNameForEmployee(e.id()));
        out.put("mustChangePassword", employeeDAO.mustChangePassword(e.id()));
        return ResponseEntity.ok(out);
    }

    @GetMapping("/profile/{employeeId}")
    public ResponseEntity<?> getProfile(@PathVariable int employeeId) {
        if (notSelf(employeeId)) return forbidden();
        var emp = employeeDAO.getEmployeeById(employeeId);
        if (emp == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(emp);
    }

    // ═════════════ tickets ═════════════

    @GetMapping("/tickets/{employeeId}")
    public ResponseEntity<?> getMyTickets(@PathVariable int employeeId) {
        if (notSelf(employeeId)) return forbidden();
        return ResponseEntity.ok(ticketDAO.getTicketsByReporter(employeeId));
    }

    @GetMapping("/ticket/{ticketId}")
    public ResponseEntity<?> ticketDetail(@PathVariable int ticketId) {
        if (!isEmployee()) return forbidden();
        Ticket t = ownedTicket(ticketId);
        if (t == null) return notFound();
        Map<String, Object> out = new HashMap<>();
        out.put("ticket", t);
        out.put("engineerName", engineerName(t.assignedTo()));
        out.put("assetLabel", assetLabel(t.assetId()));
        out.put("cycles", ticketDAO.getShapedCycles(ticketId));
        out.put("comments", ticketDAO.getComments(ticketId));
        return ResponseEntity.ok(out);
    }

    @GetMapping("/ticket-defaults")
    public ResponseEntity<?> ticketDefaults() {
        if (!isEmployee()) return forbidden();
        int id = meId();
        Map<String, Object> result = new HashMap<>();
        result.put("department", employeeDAO.getDepartmentNameForEmployee(id));
        List<Asset> assets = assetDAO.getAssetsByEmployee(id);
        List<Integer> ids = assets.stream().map(Asset::id).toList();
        List<Map<String, Object>> links = assetLinkDAO.getLinksForAssetIds(ids);
        List<Map<String, Object>> list = new ArrayList<>();
        for (Asset a : assets) {
            Map<String, Object> m = new HashMap<>();
            m.put("id", a.id());
            m.put("assetTag", a.assetTag());
            m.put("name", a.name());
            m.put("accessoryCount", links.stream()
                    .filter(l -> ((Number) l.get("owner_asset_id")).intValue() == a.id()).count());
            list.add(m);
        }
        result.put("assets", list);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/tickets")
    public ResponseEntity<?> raiseTicket(@RequestBody TicketRequest request) {
        // an employee can only raise tickets as themselves
        int reporter = isEmployee() ? meId() : request.reportedBy();

        String title = request.title() == null ? "" : request.title().trim();
        String desc  = request.description() == null ? "" : request.description().trim();
        if (title.length() < 5 || title.length() > 150) return bad("Title must be 5 to 150 characters.");
        if (desc.length() < 10 || desc.length() > 2000) return bad("Description must be 10 to 2000 characters.");
        if (!CATEGORIES.contains(request.category())) return bad("Invalid category.");
        if (!PRIORITIES.contains(request.priority())) return bad("Invalid priority.");

        int assetId = request.assetId();
        if (assetId != 0) {
            boolean owned = assetDAO.getAssetsByEmployee(reporter).stream().anyMatch(a -> a.id() == assetId);
            if (!owned) return bad("That asset is not assigned to you.");
        }

        String department = employeeDAO.getDepartmentNameForEmployee(reporter);
        String ticketNo = ticketDAO.saveTicket(title, desc, request.category(), request.priority(),
                reporter, department, assetId, "EMPLOYEE");
        Ticket created = ticketDAO.getTicketByNo(ticketNo);
        int newId = created != null ? created.id() : 0;
        audit.record("CREATE", "tickets", newId, "Ticket raised from the portal: " + ticketNo);

        notificationDAO.notifyAllAdmins(jdbc, "New ticket from employee: " + title, "TICKET_CREATED", newId);

        var employee = employeeDAO.getEmployeeById(reporter);
        emailService.sendTicketMail(
                TicketMail.of(TicketMail.Kind.CREATED, ticketNo, title)
                        .description(desc).category(request.category()).priority(request.priority())
                        .status("Open").department(department)
                        .reporter(employee != null ? employee.name() : "Unknown",
                                employee != null ? employee.email() : null));

        return ResponseEntity.status(201).body(Map.of(
                "success", true, "message", "Ticket raised", "id", newId, "ticketNo", ticketNo));
    }

    // ═════════════ comments ═════════════

    @GetMapping("/ticket/{ticketId}/comments")
    public ResponseEntity<?> getComments(@PathVariable int ticketId) {
        if (!isEmployee()) return forbidden();
        if (ownedTicket(ticketId) == null) return notFound();
        return ResponseEntity.ok(ticketDAO.getComments(ticketId));
    }

    @PostMapping("/ticket/{ticketId}/comments")
    public ResponseEntity<?> addComment(@PathVariable int ticketId, @RequestBody Map<String, String> body) {
        if (!isEmployee()) return forbidden();
        Ticket t = ownedTicket(ticketId);
        if (t == null) return notFound();
        if ("Closed".equals(t.status())) return bad("This ticket is closed. Please raise a new ticket.");

        String text = body.get("comment") == null ? "" : body.get("comment").trim();
        if (text.isEmpty()) return bad("Comment is required.");
        if (text.length() > 1000) return bad("Comment is too long (max 1000 characters).");

        ticketDAO.saveComment(ticketId, text, meId(), "EMPLOYEE");

        if (t.assignedTo() > 0) {
            notificationDAO.notifyUser(t.assignedTo(), "New comment on ticket: " + t.title(), "COMMENT_ADDED", ticketId);
        }
        emailService.sendTicketMail(mailFor(TicketMail.Kind.COMMENT, t).note(text));
        return ResponseEntity.status(201).body(Map.of("success", true, "message", "Comment added"));
    }

    // ═════════════ approve / deny closure ═════════════

    @GetMapping("/pending")
    public ResponseEntity<?> pending() {
        if (!isEmployee()) return forbidden();
        return ResponseEntity.ok(ticketDAO.getTicketsPendingClosure(meId()));
    }

    @PutMapping("/ticket/{ticketId}/approve")
    public ResponseEntity<?> approve(@PathVariable int ticketId) {
        if (!isEmployee()) return forbidden();
        Ticket t = ownedTicket(ticketId);
        if (t == null) return notFound();
        if (!"Resolved".equals(t.status())) return bad("This ticket is not waiting for your approval.");

        ticketDAO.approveClosure(ticketId);
        audit.record("CLOSE", "tickets", ticketId, "Reporter approved closure of " + t.ticketNo());
        Ticket after = ticketDAO.getTicketById(ticketId);
        if (after != null) {
            if (after.assignedTo() > 0) {
                notificationDAO.notifyUser(after.assignedTo(),
                        "Reporter approved closure: " + after.title(), "STATUS_CHANGED", ticketId);
            }
            emailService.sendTicketMail(mailFor(TicketMail.Kind.CLOSED, after).resolution(after.resolution()));
        }
        return ResponseEntity.ok(Map.of("success", true, "message", "Ticket closed"));
    }

    @PutMapping("/ticket/{ticketId}/deny")
    public ResponseEntity<?> deny(@PathVariable int ticketId, @RequestBody Map<String, String> body) {
        if (!isEmployee()) return forbidden();
        Ticket t = ownedTicket(ticketId);
        if (t == null) return notFound();
        if (!"Resolved".equals(t.status())) return bad("This ticket is not waiting for your approval.");

        String reason = body.get("reason") == null ? "" : body.get("reason").trim();
        if (reason.length() < 5) return bad("Please tell us what is still not working (at least 5 characters).");
        if (reason.length() > 500) return bad("Reason is too long (max 500 characters).");

        ticketDAO.denyClosure(ticketId, reason);
        audit.record("REOPEN", "tickets", ticketId, "Reporter denied closure of " + t.ticketNo());
        Ticket after = ticketDAO.getTicketById(ticketId);
        if (after != null) {
            if (after.assignedTo() > 0) {
                notificationDAO.notifyUser(after.assignedTo(),
                        "Ticket closure denied: " + after.title(), "STATUS_CHANGED", ticketId);
            }
            emailService.sendTicketMail(mailFor(TicketMail.Kind.DENIED, after).note(reason));
        }
        return ResponseEntity.ok(Map.of("success", true, "message", "Ticket reopened"));
    }

    // ═════════════ assets ═════════════

    @GetMapping("/assets/{employeeId}")
    public ResponseEntity<?> getMyAssets(@PathVariable int employeeId) {
        if (notSelf(employeeId)) return forbidden();
        return ResponseEntity.ok(assetDAO.getAssetsByEmployee(employeeId));
    }

    @GetMapping("/assets-full/{employeeId}")
    public ResponseEntity<?> getMyAssetsFull(@PathVariable int employeeId) {
        if (notSelf(employeeId)) return forbidden();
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
            row.put("linkedAssets", links.stream()
                    .filter(l -> ((Number) l.get("owner_asset_id")).intValue() == a.id())
                    .toList());
            result.add(row);
        }
        return ResponseEntity.ok(result);
    }

    // ═════════════ notifications (own only) ═════════════

    @GetMapping("/notifications")
    public ResponseEntity<?> notifications() {
        if (!isEmployee()) return forbidden();
        return ResponseEntity.ok(notificationDAO.getAllForEmployee(meId()));
    }

    @GetMapping("/notifications/unread")
    public ResponseEntity<?> unread() {
        if (!isEmployee()) return forbidden();
        return ResponseEntity.ok(Map.of(
                "count", notificationDAO.getUnreadCountForEmployee(meId()),
                "notifications", notificationDAO.getUnreadForEmployee(meId())));
    }

    @PutMapping("/notifications/readall")
    public ResponseEntity<?> readAll() {
        if (!isEmployee()) return forbidden();
        notificationDAO.markAllReadForEmployee(meId());
        return ResponseEntity.ok(Map.of("success", true));
    }

    @PutMapping("/notifications/{id}/read")
    public ResponseEntity<?> readOne(@PathVariable int id) {
        if (!isEmployee()) return forbidden();
        notificationDAO.markReadForEmployee(id, meId());
        return ResponseEntity.ok(Map.of("success", true));
    }

    // ═════════════ password / session ═════════════

    @PutMapping("/auth/password/{employeeId}")
    public ResponseEntity<?> changePassword(@PathVariable int employeeId,
                                            @RequestBody Map<String, String> body,
                                            @RequestHeader(value = "Authorization", required = false) String auth) {
        if (notSelf(employeeId)) return forbidden();
        String current = body.get("currentPassword");
        String newPwd  = body.get("newPassword");
        if (current == null || newPwd == null) return bad("Missing fields");
        if (newPwd.length() < 6) return bad("Password must be at least 6 characters.");
        if (newPwd.equals("Welcome@123") || newPwd.equals(current))
            return bad("Please choose a new password that is different from the current one.");
        if (passwords.tooLong(newPwd)) return bad("Password is too long (at most 72 bytes).");
        if (!passwords.verify(current, employeeDAO.getPasswordHash(employeeId)))
            return ResponseEntity.status(401).body(Map.of("success", false, "message", "Current password incorrect"));
        employeeDAO.forceUpdatePassword(employeeId, passwords.hash(newPwd));

        audit.record("PASSWORD_CHANGE", "employees", employeeId, "Password changed by the employee");
        String keep = (auth != null && auth.startsWith("Bearer ")) ? auth.substring(7) : null;
        tokenStore.invalidateSubjectExcept(employeeId, "EMPLOYEE", keep);
        return ResponseEntity.ok(Map.of("success", true, "message", "Password changed"));
    }

    @PostMapping("/auth/logout")
    public ResponseEntity<?> logout(@RequestHeader(value = "Authorization", required = false) String auth) {
        if (auth != null && auth.startsWith("Bearer ")) tokenStore.invalidate(auth.substring(7));
        return ResponseEntity.ok(Map.of("success", true));
    }

    /** Staff only (admin app). Employees can never set credentials. */
    @PutMapping("/credentials/{employeeId}")
    public ResponseEntity<?> setCredentials(@PathVariable int employeeId, @RequestBody Map<String, String> body) {
        if (isEmployee()) return forbidden();
        String username = body.get("username");
        String password = body.get("password");
        if (username == null || password == null) return bad("Missing fields");
        if (password.length() < 6) return bad("Password must be at least 6 characters.");
        if (passwords.tooLong(password)) return bad("Password is too long (at most 72 bytes).");
        int rows = employeeDAO.setEmployeeCredentials(employeeId, username, passwords.hash(password));
        if (rows == 0) return ResponseEntity.notFound().build();
        audit.record("CREDENTIALS_SET", "employees", employeeId,
                "Login credentials set for employee #" + employeeId + " (username " + username + ")");
        return ResponseEntity.ok("Credentials set");
    }

    // ═════════════ employee app version (unchanged) ═════════════
    private static final String EMPLOYEE_LATEST_VERSION = "1.1.1";
    private static final String EMPLOYEE_CHANGELOG = "Initial release of VaultDesk Employee";

    @GetMapping("/version")
    public ResponseEntity<?> getEmployeeVersion() {
        return ResponseEntity.ok(Map.of(
                "version", EMPLOYEE_LATEST_VERSION,
                "downloadUrl", "/api/employee/version/download",
                "changelog", EMPLOYEE_CHANGELOG));
    }

    @GetMapping("/version/download")
    public ResponseEntity<org.springframework.core.io.Resource> downloadEmployeeJar() {
        java.io.File jar = new java.io.File("vaultdesk-employee-fat.jar");
        if (!jar.exists()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=vaultdesk-employee-fat.jar")
                .header("Content-Type", "application/java-archive")
                .body(new org.springframework.core.io.FileSystemResource(jar));
    }
}