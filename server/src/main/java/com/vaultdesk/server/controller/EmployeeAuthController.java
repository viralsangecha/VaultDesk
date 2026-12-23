package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.EmployeeDAO;
import com.vaultdesk.server.model.Employee;
import com.vaultdesk.server.security.LoginThrottle;
import com.vaultdesk.server.security.PasswordService;
import com.vaultdesk.server.security.TokenStore;
import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/employee/auth")
public class EmployeeAuthController {

    private final EmployeeDAO employeeDAO;
    private final TokenStore tokenStore;
    private final LoginThrottle throttle;
    private final AuditLog audit;
    private final PasswordService passwords;

    public EmployeeAuthController(EmployeeDAO employeeDAO, TokenStore tokenStore, LoginThrottle throttle,
                                  AuditLog audit, PasswordService passwords) {
        this.employeeDAO = employeeDAO;
        this.tokenStore = tokenStore;
        this.throttle = throttle;
        this.audit = audit;
        this.passwords = passwords;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> body) {
        String username = body.get("username");
        String password = body.get("password");
        if (username == null || username.isBlank() || password == null || password.isEmpty())
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Missing fields"));

        String key = LoginThrottle.key("EMPLOYEE", username);
        long locked = throttle.lockedSeconds(key);
        if (locked > 0) return tooMany(locked);

        String stored = employeeDAO.getPasswordHashByUsername(username);   // null = no active account
        if (passwords.verify(password, stored)) {
            throttle.success(key);
            Employee emp = employeeDAO.getEmployeeByUsername(username);
            if (!passwords.isModern(stored) && !passwords.tooLong(password)) {
                employeeDAO.upgradePasswordHash(emp.id(), passwords.hash(password));
                System.out.println("[Auth] Password hash upgraded for employee " + emp.name());
            }
            audit.recordAs("EMPLOYEE", emp.id(), "LOGIN", "employees", emp.id(), "Portal login: " + emp.name());
            return ResponseEntity.ok(session(emp));
        }

        throttle.fail(key);
        Employee known = employeeDAO.getEmployeeByUsername(username);
        if (known != null)
            audit.recordAs("SYSTEM", 0, "LOGIN_FAILED", "employees", known.id(),
                    "Failed portal login for " + known.name());
        return ResponseEntity.status(401).body(Map.of(
                "success", false,
                "message", "Invalid username or password"
        ));
    }

    private Map<String, Object> session(Employee emp) {
        String token = tokenStore.issue(emp.id(), "EMPLOYEE", "EMPLOYEE");
        return Map.of(
                "success",            true,
                "message",            "Login successful",
                "employeeId",         emp.id(),
                "name",               emp.name(),
                "empCode",            emp.empCode() != null ? emp.empCode() : "",
                "designation",        emp.designation() != null ? emp.designation() : "",
                "departmentId",       emp.departmentId(),
                "email",              emp.email() != null ? emp.email() : "",
                "token",              token,
                "mustChangePassword", employeeDAO.mustChangePassword(emp.id())
        );
    }

    static ResponseEntity<?> tooMany(long seconds) {
        long minutes = (seconds + 59) / 60;
        return ResponseEntity.status(429)
                .header("Retry-After", String.valueOf(seconds))
                .body(Map.of("success", false,
                        "message", "Too many failed attempts. Please try again in " + minutes + " minute(s)."));
    }
}