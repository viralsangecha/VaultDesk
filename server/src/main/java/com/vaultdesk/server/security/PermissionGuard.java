package com.vaultdesk.server.security;

import com.vaultdesk.server.dao.UserDAO;
import com.vaultdesk.server.dao.UserPermissionDAO;
import com.vaultdesk.server.model.User;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Server-side permission checks for staff tokens. ADMIN role always passes.
 * First matching rule wins; a rule with no permissions means "any logged-in staff".
 * A staff request that matches no rule is denied.
 */
@Component
public class PermissionGuard {

    /** false = log-only: nothing is blocked, would-be denials print as "[Guard] WOULD DENY". Set true after the click-through test. */
    private static final boolean ENFORCE = true;
    private static final long CACHE_MS = 10_000;

    private record Rule(Set<String> methods, Pattern path, String[] anyOf) {}
    private record CachedPerms(Set<String> perms, long at) {}
    private record CachedDept(int deptId, long at) {}

    private static final String[] T_VIEW = {"VIEW_ALL_TICKETS", "VIEW_ASSIGNED_TICKETS", "VIEW_TICKET_DETAILS"};
    private static final String[] A_VIEW = {"VIEW_ALL_ASSETS", "VIEW_DEPT_ASSETS"};

    private static final Pattern ASSIGNEE =
            Pattern.compile("^/api/tickets/assignee/(\\d+)(?:/department/\\d+)?$");
    private static final Pattern DEPT_PATH =
            Pattern.compile("^/api/(?:(?:tickets|assets|employees|maintenance)|dashboard/stats)/department/(\\d+)$");
    private static final Pattern NOTIF_USER =
            Pattern.compile("^/api/notifications/user/(\\d+)(?:/.*)?$");
    /** Unscoped "everything" lists a HOD must never read (the client uses the /department/ versions). */
    private static final Set<String> HOD_BLOCKED = Set.of(
            "GET /api/tickets", "GET /api/tickets/open", "GET /api/maintenance",
            "GET /api/dashboard/stats", "GET /api/dashboard/recent-activity");
    // routes that point at ONE department-bound record
    private static final Pattern ASSET_COMP   = Pattern.compile("^/api/assets/components/(\\d+)$");
    private static final Pattern ASSET_LINK   = Pattern.compile("^/api/assets/links/(\\d+)$");
    private static final Pattern ASSET_ID     = Pattern.compile("^/api/assets/(\\d+)(?:/.*)?$");
    private static final Pattern ASSET_OF     = Pattern.compile("^/api/(?:maintenance|tickets)/asset/(\\d+)$");
    private static final Pattern TICKET_ID    = Pattern.compile("^/api/tickets/(\\d+)(?:/.*)?$");
    private static final Pattern EMP_ID       = Pattern.compile("^/api/employees/(\\d+)(?:/reactivate)?$");
    private static final Pattern EMP_ASSETS   = Pattern.compile("^/api/(?:employee/assets-full|assets/employee)/(\\d+)$");
    private static final Pattern MAINT_ID     = Pattern.compile("^/api/maintenance/(\\d+)$");

    private static final String SQL_ASSET = "SELECT department_id FROM assets WHERE id = ?";
    private static final String SQL_COMP  = "SELECT a.department_id FROM components c JOIN assets a ON a.id = c.asset_id WHERE c.id = ?";
    private static final String SQL_LINK  = "SELECT a.department_id FROM asset_links l JOIN assets a ON a.id = l.asset_id WHERE l.id = ?";
    private static final String SQL_TICKET = "SELECT e.department_id FROM tickets t JOIN employees e ON t.reported_by = e.id WHERE t.id = ?";
    private static final String SQL_EMP   = "SELECT department_id FROM employees WHERE id = ?";
    private static final String SQL_MAINT = "SELECT a.department_id FROM maintenance_log m JOIN assets a ON a.id = m.asset_id WHERE m.id = ?";

    private final List<Rule> rules = new ArrayList<>();
    private final Map<Integer, CachedPerms> permCache = new ConcurrentHashMap<>();
    private final Map<Integer, CachedDept> deptCache = new ConcurrentHashMap<>();
    private final UserPermissionDAO permissionDAO;
    private final UserDAO userDAO;
    private final JdbcTemplate jdbc;

    public PermissionGuard(UserPermissionDAO permissionDAO, UserDAO userDAO, JdbcTemplate jdbc) {
        this.permissionDAO = permissionDAO;
        this.userDAO = userDAO;
        this.jdbc = jdbc;
        buildRules();
    }

    private void rule(String methods, String regex, String... anyOf) {
        rules.add(new Rule(Set.of(methods.split(",")), Pattern.compile("^" + regex + "$"), anyOf));
    }

    private void buildRules() {
        // ── Tickets ──
        rule("GET", "/api/tickets", "VIEW_ALL_TICKETS");
        rule("GET", "/api/tickets/open", "VIEW_ALL_TICKETS");
        rule("GET", "/api/tickets/export", "VIEW_ALL_TICKETS", "VIEW_ASSIGNED_TICKETS");
        rule("GET", "/api/tickets/assignee/\\d+(?:/department/\\d+)?", "VIEW_ALL_TICKETS", "VIEW_ASSIGNED_TICKETS");
        rule("GET", "/api/tickets/department/\\d+", "VIEW_ALL_TICKETS");
        rule("GET", "/api/tickets/asset/\\d+", "VIEW_ALL_TICKETS", "VIEW_ASSIGNED_TICKETS", "VIEW_ASSET_DETAILS");
        rule("GET", "/api/tickets/\\d+", T_VIEW);
        rule("GET", "/api/tickets/\\d+/history", T_VIEW);
        rule("GET,POST", "/api/tickets/\\d+/comments", T_VIEW);
        rule("POST", "/api/tickets");                                   // any staff may raise a ticket
        rule("PUT", "/api/tickets/\\d+/status", "UPDATE_TICKET_STATUS");
        rule("PUT", "/api/tickets/\\d+/assign", "ASSIGN_TICKET");

        // ── Assets ──
        rule("GET", "/api/assets", A_VIEW);
        rule("GET", "/api/assets/department/\\d+", A_VIEW);
        rule("GET", "/api/assets/employee/\\d+", "VIEW_ALL_ASSETS", "VIEW_DEPT_ASSETS", "VIEW_EMPLOYEES");
        rule("GET", "/api/assets/\\d+", "VIEW_ALL_ASSETS", "VIEW_DEPT_ASSETS", "VIEW_ASSET_DETAILS");
        rule("GET", "/api/assets/\\d+/(?:specs|components|history|links)", "VIEW_ASSET_DETAILS");
        rule("POST", "/api/assets", "ADD_ASSET", "IMPORT_ASSETS");
        rule("PUT", "/api/assets/\\d+(?:/status|/specs)?", "EDIT_ASSET");
        rule("DELETE", "/api/assets/\\d+/specs", "EDIT_ASSET");
        rule("POST", "/api/assets/\\d+/(?:components|links|history)", "EDIT_ASSET");
        rule("PUT,DELETE", "/api/assets/components/\\d+", "EDIT_ASSET");
        rule("DELETE", "/api/assets/links/\\d+", "EDIT_ASSET");

        // ── Employees (lookup list open to staff; scoping for HODs is done in the controller) ──
        rule("GET", "/api/employees(?:/\\d+)?");
        rule("GET", "/api/employees/department/\\d+", "VIEW_EMPLOYEES");
        rule("GET", "/api/employees/inactive", "VIEW_EMPLOYEES");
        rule("POST", "/api/employees", "ADD_EMPLOYEE", "IMPORT_EMPLOYEES");
        rule("PUT,DELETE", "/api/employees/\\d+", "EDIT_EMPLOYEE");
        rule("PUT", "/api/employees/\\d+/reactivate", "EDIT_EMPLOYEE");
        rule("GET", "/api/employee/assets-full/\\d+", "VIEW_EMPLOYEES");
        rule("PUT", "/api/employee/credentials/\\d+", "SET_LOGIN");

        // ── Departments, vendors, users (lookups) ──
        rule("GET", "/api/departments(?:/\\d+)?");
        rule("POST", "/api/departments", "ADD_DEPARTMENT");
        rule("PUT", "/api/departments/\\d+", "ADD_DEPARTMENT");
        rule("GET", "/api/vendors(?:/\\d+)?");
        rule("GET", "/api/vendors/all", "VIEW_VENDORS");
        rule("POST", "/api/vendors", "ADD_VENDOR");
        rule("PUT,DELETE", "/api/vendors/\\d+", "ADD_VENDOR");
        rule("PUT", "/api/vendors/\\d+/reactivate", "ADD_VENDOR");
        rule("GET", "/api/users(?:/all)?");

        // ── Licenses ──
        rule("GET", "/api/licenses(?:/expiring|/\\d+/assignments)?", "VIEW_LICENSES");
        rule("POST,PUT,DELETE", "/api/licenses(?:/\\d+(?:/seats|/assignments)?|/assignments/\\d+)?", "ADD_LICENSE");

        // ── Consumables ──
        rule("GET", "/api/consumables(?:/low-stock|/usage/all|/\\d+(?:/stock-history|/usage)?)?", "VIEW_CONSUMABLES");
        rule("POST", "/api/consumables", "ADD_CONSUMABLE");
        rule("PUT", "/api/consumables/\\d+(?:/quantity)?", "ADD_CONSUMABLE");
        rule("POST", "/api/consumables/\\d+/usage", "ADD_CONSUMABLE");

        // ── Maintenance ──
        rule("GET", "/api/maintenance", "VIEW_MAINTENANCE");
        rule("GET", "/api/maintenance/department/\\d+", "VIEW_MAINTENANCE");
        rule("GET", "/api/maintenance/asset/\\d+", "VIEW_MAINTENANCE", "VIEW_ASSET_DETAILS");
        rule("POST", "/api/maintenance", "ADD_MAINTENANCE");
        rule("PUT", "/api/maintenance/\\d+", "ADD_MAINTENANCE");

        // ── Dashboard, reports, own notifications ──
        rule("GET", "/api/dashboard/(?:stats|recent-activity)");
        rule("GET", "/api/dashboard/stats/department/\\d+");
        rule("GET", "/api/reports/(?:assets|tickets|licenses)", "VIEW_REPORTS");
        rule("GET", "/api/notifications/user/\\d+(?:/unread)?");
        rule("PUT", "/api/notifications/user/\\d+/readall");
        rule("PUT", "/api/notifications/\\d+/read");
    }

    // ═════════ entry point (called by TokenAuthFilter) ═════════

    public boolean allow(String method, String path, TokenStore.TokenInfo info) {
        String m = method == null ? "" : method.toUpperCase();
        boolean ok = decide(m, path, info);
        if (!ok) {
            System.out.println("[Guard] " + (ENFORCE ? "DENIED" : "WOULD DENY") + " " + m + " " + path
                    + "  (user " + info.subjectId() + ", " + info.role() + ")");
        }
        return ok || !ENFORCE;
    }

    /** Call when a user's permissions, role or active flag change, so the change applies immediately. */
    public void invalidate(int userId) {
        permCache.remove(userId);
        deptCache.remove(userId);
    }

    /** True if this staff user has the permission (the ADMIN role is checked by the caller). */
    public boolean has(int userId, String permission) {
        return permissions(userId).contains(permission);
    }

    // ═════════ internals ═════════

    private boolean decide(String method, String path, TokenStore.TokenInfo info) {
        if ("ADMIN".equals(info.role())) return true;

        Rule rule = null;
        for (Rule r : rules) {
            if (r.methods().contains(method) && r.path().matcher(path).matches()) { rule = r; break; }
        }
        if (rule == null) return false;                                   // default deny

        Set<String> perms = permissions(info.subjectId());
        if (rule.anyOf().length > 0 && Arrays.stream(rule.anyOf()).noneMatch(perms::contains)) return false;
        return scopeOk(method, path, info, perms);
    }

    private boolean scopeOk(String method, String path, TokenStore.TokenInfo info, Set<String> perms) {
        int me = info.subjectId();

        // an engineer may only list their own assigned tickets (unless they can view all)
        Matcher a = ASSIGNEE.matcher(path);
        if (a.matches() && !perms.contains("VIEW_ALL_TICKETS") && Integer.parseInt(a.group(1)) != me) return false;

        // notifications: own only
        Matcher n = NOTIF_USER.matcher(path);
        if (n.matches() && Integer.parseInt(n.group(1)) != me) return false;

        if ("DEPT_HOD".equals(info.role())) {
            if (HOD_BLOCKED.contains(method + " " + path)) return false;
            int dept = deptOf(me);
            Matcher d = DEPT_PATH.matcher(path);
            if (d.matches()) {
                if (dept == 0 || Integer.parseInt(d.group(1)) != dept) return false;
            }
            if (!resourceInDept(path, dept)) return false;
        }
        return true;
    }

    private Set<String> permissions(int userId) {
        long now = System.currentTimeMillis();
        CachedPerms c = permCache.get(userId);
        if (c != null && now - c.at() < CACHE_MS) return c.perms();
        Set<String> fresh = new HashSet<>(permissionDAO.getPermissions(userId));
        permCache.put(userId, new CachedPerms(fresh, now));
        return fresh;
    }

    /** The HOD's own department id (0 if none). */
    public int deptOf(int userId) {
        long now = System.currentTimeMillis();
        CachedDept c = deptCache.get(userId);
        if (c != null && now - c.at() < CACHE_MS) return c.deptId();
        User u = userDAO.getUserById(userId);
        int d = u != null ? u.deptId() : 0;
        deptCache.put(userId, new CachedDept(d, now));
        return d;
    }

    /** Department a department head is limited to. 0 = not limited. -1 = head with no department (sees nothing). */
    public int limitDept() {
        var info = AuthContext.get();
        if (info == null || !"DEPT_HOD".equals(info.role())) return 0;
        int d = deptOf(info.subjectId());
        return d > 0 ? d : -1;
    }

    /** For routes that point at one asset, ticket, employee or maintenance log: is it in the head's department? */
    private boolean resourceInDept(String path, int dept) {
        String sql = null;
        int id = 0;
        Matcher m;
        if ((m = ASSET_COMP.matcher(path)).matches())       { sql = SQL_COMP;   id = Integer.parseInt(m.group(1)); }
        else if ((m = ASSET_LINK.matcher(path)).matches())  { sql = SQL_LINK;   id = Integer.parseInt(m.group(1)); }
        else if ((m = ASSET_ID.matcher(path)).matches())    { sql = SQL_ASSET;  id = Integer.parseInt(m.group(1)); }
        else if ((m = ASSET_OF.matcher(path)).matches())    { sql = SQL_ASSET;  id = Integer.parseInt(m.group(1)); }
        else if ((m = TICKET_ID.matcher(path)).matches())   { sql = SQL_TICKET; id = Integer.parseInt(m.group(1)); }
        else if ((m = EMP_ID.matcher(path)).matches())      { sql = SQL_EMP;    id = Integer.parseInt(m.group(1)); }
        else if ((m = EMP_ASSETS.matcher(path)).matches())  { sql = SQL_EMP;    id = Integer.parseInt(m.group(1)); }
        else if ((m = MAINT_ID.matcher(path)).matches())    { sql = SQL_MAINT;  id = Integer.parseInt(m.group(1)); }

        if (sql == null) return true;                       // not a department-bound route
        return dept != 0 && deptOfRecord(sql, id) == dept;
    }

    /** Department of one record. 0 when the record has none or does not exist. */
    private int deptOfRecord(String sql, int id) {
        try {
            List<Integer> r = jdbc.query(sql, (rs, i) -> rs.getInt(1), id);
            return r.isEmpty() ? 0 : r.get(0);
        } catch (Exception e) {
            return 0;
        }
    }
}