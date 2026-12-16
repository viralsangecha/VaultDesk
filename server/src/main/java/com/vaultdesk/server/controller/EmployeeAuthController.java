package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.EmployeeDAO;
import com.vaultdesk.server.model.Employee;
import com.vaultdesk.server.security.LoginThrottle;
import com.vaultdesk.server.security.TokenStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.MessageDigest;
import java.util.Map;

@RestController
@RequestMapping("/api/employee/auth")
public class EmployeeAuthController {

    private final EmployeeDAO employeeDAO;
    private final TokenStore tokenStore;
    private final LoginThrottle throttle;

    public EmployeeAuthController(EmployeeDAO employeeDAO, TokenStore tokenStore, LoginThrottle throttle) {
        this.employeeDAO = employeeDAO;
        this.tokenStore = tokenStore;
        this.throttle = throttle;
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

        if (employeeDAO.validateEmployeeLogin(username, sha256(password))) {
            throttle.success(key);
            return ResponseEntity.ok(session(employeeDAO.getEmployeeByUsername(username)));
        }
        throttle.fail(key);
        return ResponseEntity.status(401).body(Map.of(
                "success", false,
                "message", "Invalid username or password"
        ));
    }

    /** Used by the older employee desktop app (stored password hash). */
    @PostMapping("/validate")
    public ResponseEntity<?> validate(@RequestBody Map<String, String> body) {
        String username     = body.get("username");
        String passwordHash = body.get("passwordHash");
        if (username == null || username.isBlank() || passwordHash == null || passwordHash.isEmpty())
            return ResponseEntity.badRequest().build();

        String key = LoginThrottle.key("EMPLOYEE", username);
        long locked = throttle.lockedSeconds(key);
        if (locked > 0) return tooMany(locked);

        if (employeeDAO.validateEmployeeLogin(username, passwordHash)) {
            throttle.success(key);
            return ResponseEntity.ok(session(employeeDAO.getEmployeeByUsername(username)));
        }
        throttle.fail(key);
        return ResponseEntity.status(401).build();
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

    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }
}