package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.DepartmentDAO;
import com.vaultdesk.server.model.Department;
import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/departments")
public class DepartmentController {
    private final DepartmentDAO departmentDAO;
    private final AuditLog audit;

    public DepartmentController(DepartmentDAO departmentDAO, AuditLog audit) {
        this.departmentDAO = departmentDAO;
        this.audit = audit;
    }

    @GetMapping
    public ResponseEntity<?> getalldepartment() {
        return ResponseEntity.ok(departmentDAO.getAllDepartments());
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getdepartmentbyid(@PathVariable int id)
    {
        Department department  =departmentDAO.getDepartmentById(id);
        if (department == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(department);
    }

    @PostMapping
    public ResponseEntity<?> savedeprtment(@RequestBody Department department)
    {
        departmentDAO.saveDepartment(department);
        audit.record("CREATE", "departments", 0, "Department added: " + department.name());
        return ResponseEntity.status(201).body("Department added");
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateDepartment(
            @PathVariable int id,
            @RequestBody Department dept) {
        int rows = departmentDAO.updateDepartment(dept);
        if (rows == 0) return ResponseEntity.notFound().build();
        audit.record("UPDATE", "departments", id, "Department updated: " + dept.name());
        return ResponseEntity.ok("Department updated");
    }
}
