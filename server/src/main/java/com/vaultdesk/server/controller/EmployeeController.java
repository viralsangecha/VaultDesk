package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.EmployeeDAO;
import com.vaultdesk.server.model.Employee;
import com.vaultdesk.server.security.PermissionGuard;
import com.vaultdesk.server.security.TokenStore;
import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/employees")
public class EmployeeController {

    private final EmployeeDAO employeeDAO;
    private final TokenStore tokenStore;
    private final PermissionGuard guard;
    private final AuditLog audit;

    public EmployeeController(EmployeeDAO employeeDAO, TokenStore tokenStore,
                              PermissionGuard guard, AuditLog audit) {
        this.employeeDAO = employeeDAO;
        this.tokenStore  = tokenStore;
        this.guard       = guard;
        this.audit       = audit;
    }

    // ── Department-head helpers ───────────────────────────
    /** Same employee with its department replaced. */
    private Employee inDept(Employee e, int dept) {
        return new Employee(e.id(), e.name(), e.empCode(), dept, e.designation(), e.email(),
                e.phone(), e.joinDate(), e.leaveDate(), e.active(), e.notes());
    }

    /** True when a department head is asking about an employee outside their department. */
    private boolean outsideScope(Employee e) {
        int lim = guard.limitDept();
        return lim != 0 && (e == null || e.departmentId() != lim);
    }

    // ── Reads ─────────────────────────────────────────────
    @GetMapping
    public ResponseEntity<?> getallemployes() {
        List<Employee> list = employeeDAO.getAllEmployees();
        int lim = guard.limitDept();
        if (lim != 0 && list != null)
            list = list.stream().filter(e -> e.departmentId() == lim).toList();
        return ResponseEntity.ok(list);
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getempbyid(@PathVariable int id) {
        Employee e = employeeDAO.getEmployeeById(id);
        if (e == null || outsideScope(e)) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(e);
    }

    @GetMapping("/department/{deptId}")
    public ResponseEntity<?> getByDept(@PathVariable int deptId) {
        int lim = guard.limitDept();
        if (lim != 0 && deptId != lim)
            return ResponseEntity.status(403).body("You can only see your own department.");
        return ResponseEntity.ok(
                employeeDAO.getEmployeesByDept(deptId));
    }

    @GetMapping("/inactive")
    public ResponseEntity<?> getInactiveEmployees() {
        List<Employee> list = employeeDAO.getInactiveEmployees();
        int lim = guard.limitDept();
        if (lim != 0 && list != null)
            list = list.stream().filter(e -> e.departmentId() == lim).toList();
        return ResponseEntity.ok(list);
    }

    // ── Create ────────────────────────────────────────────
    @PostMapping
    public ResponseEntity<?> saveemp(@RequestBody Employee emp) {
        // a department head can only add to their own department (empty department = their own)
        int lim = guard.limitDept();
        if (lim != 0) {
            if (lim < 0 || (emp.departmentId() != 0 && emp.departmentId() != lim))
                return ResponseEntity.status(403).body("You can only add employees to your own department.");
            emp = inDept(emp, lim);
        }
        employeeDAO.saveEmployee(emp);
        audit.record("CREATE", "employees", 0,
                "Employee added: " + emp.name() + " [" + emp.empCode() + "]");
        return ResponseEntity.status(201).body("Employee added");
    }

    // ── Update ────────────────────────────────────────────
    @PutMapping("/{id}")
    public ResponseEntity<?> updateempbyid(
            @PathVariable int id,
            @RequestBody Employee emp) {
        // the URL and the body must point at the same employee
        if (emp.id() != id)
            return ResponseEntity.badRequest().body("Employee id in the body does not match the URL.");

        int lim = guard.limitDept();
        if (lim != 0) {
            if (outsideScope(employeeDAO.getEmployeeById(id)))
                return ResponseEntity.status(403).body("This employee is not in your department.");
            if (emp.departmentId() != lim)
                return ResponseEntity.status(403).body("You cannot move an employee to another department.");
        }

        int rows = employeeDAO.updateEmployee(emp);
        if (rows == 0) return ResponseEntity.notFound().build();
        audit.record("UPDATE", "employees", id,
                "Employee updated: " + emp.name());
        return ResponseEntity.ok("Employee updated");
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteempbyid(@PathVariable int id) {
        if (guard.limitDept() != 0 && outsideScope(employeeDAO.getEmployeeById(id)))
            return ResponseEntity.status(403).body("This employee is not in your department.");

        int rows = employeeDAO.deactivateEmployee(id);
        if (rows == 0) return ResponseEntity.notFound().build();
        tokenStore.invalidateSubject(id, "EMPLOYEE");
        audit.record("DELETE", "employees", id,
                "Employee deactivated #" + id);
        return ResponseEntity.ok("Employee deactivated");
    }

    @PutMapping("/{id}/reactivate")
    public ResponseEntity<?> reactivate(@PathVariable int id) {
        if (guard.limitDept() != 0 && outsideScope(employeeDAO.getEmployeeById(id)))
            return ResponseEntity.status(403).body("This employee is not in your department.");

        int rows = employeeDAO.reactivateEmployee(id);
        if (rows == 0) return ResponseEntity.notFound().build();
        audit.record("UPDATE", "employees", id,
                "Employee reactivated #" + id);
        return ResponseEntity.ok("Employee reactivated");
    }
}