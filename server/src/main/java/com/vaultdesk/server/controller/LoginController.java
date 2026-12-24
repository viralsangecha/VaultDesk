package com.vaultdesk.server.controller;

import com.vaultdesk.server.dao.RememberTokenDAO;
import com.vaultdesk.server.dao.UserDAO;
import com.vaultdesk.server.dao.UserPermissionDAO;
import com.vaultdesk.server.model.User;
import com.vaultdesk.server.security.LoginThrottle;
import com.vaultdesk.server.security.PasswordService;
import com.vaultdesk.server.security.TokenStore;
import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class LoginController {

    private final UserDAO userDAO;
    private final UserPermissionDAO permissionDAO;
    private final AuditLog audit;
    private final TokenStore tokenStore;
    private final LoginThrottle throttle;
    private final PasswordService passwords;
    private final RememberTokenDAO rememberTokens;

    public LoginController(UserDAO userDAO, UserPermissionDAO permissionDAO,
                           AuditLog audit, TokenStore tokenStore, LoginThrottle throttle,
                           PasswordService passwords, RememberTokenDAO rememberTokens) {
        this.userDAO        = userDAO;
        this.permissionDAO  = permissionDAO;
        this.audit          = audit;
        this.tokenStore     = tokenStore;
        this.throttle       = throttle;
        this.passwords      = passwords;
        this.rememberTokens = rememberTokens;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> request) {
        String username = request.get("username");
        String password = request.get("password");
        if (username == null || username.isBlank() || password == null || password.isEmpty())
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Missing fields"));

        String key = LoginThrottle.key("ADMIN", username);
        long locked = throttle.lockedSeconds(key);
        if (locked > 0) return EmployeeAuthController.tooMany(locked);

        User user = userDAO.getUserByUsername(username);
        String stored = (user != null && user.active() == 1) ? user.passwordHash() : null;

        if (passwords.verify(password, stored)) {
            throttle.success(key);
            upgradeHashIfOld(user, password);
            userDAO.updateLastLogin(user.id());
            audit.recordAs("USER", user.id(), "LOGIN", "users", user.id(), "Login: " + user.username());
            return ResponseEntity.ok(session(user));
        }

        throttle.fail(key);
        if (user != null)
            audit.recordAs("SYSTEM", 0, "LOGIN_FAILED", "users", user.id(),
                    "Failed login for account " + user.username());
        return ResponseEntity.status(401).body(Map.of(
                "success", false,
                "message", "Invalid credentials"
        ));
    }

    /** Admin-app auto-login. Takes a remember token; the passwordHash path goes away in step 3g. */
    @PostMapping("/validate")
    public ResponseEntity<?> validate(@RequestBody Map<String, String> body) {
        String rememberToken = body.get("rememberToken");
        if (rememberToken != null) {
            int userId = rememberTokens.consume(rememberToken);
            if (userId == 0) return ResponseEntity.status(401).build();
            User user = userDAO.getUserById(userId);
            userDAO.updateLastLogin(userId);
            return ResponseEntity.ok(session(user));
        }

        String username     = body.get("username");
        String passwordHash = body.get("passwordHash");
        if (username == null || username.isBlank() || passwordHash == null || passwordHash.isEmpty())
            return ResponseEntity.badRequest().build();

        String key = LoginThrottle.key("ADMIN", username);
        long locked = throttle.lockedSeconds(key);
        if (locked > 0) return EmployeeAuthController.tooMany(locked);

        if (userDAO.validateLogin(username, passwordHash)) {
            throttle.success(key);
            User user = userDAO.getUserByUsername(username);
            userDAO.updateLastLogin(user.id());
            return ResponseEntity.ok(session(user));
        }
        throttle.fail(key);
        return ResponseEntity.status(401).build();
    }

    /** Ends this PC's session and forgets its remember token. */
    @PostMapping("/logout")
    public ResponseEntity<?> logout(@RequestHeader(value = "Authorization", required = false) String auth,
                                    @RequestBody(required = false) Map<String, String> body) {
        if (auth != null && auth.startsWith("Bearer ")) tokenStore.invalidate(auth.substring(7));
        if (body != null) rememberTokens.delete(body.get("rememberToken"));
        return ResponseEntity.ok(Map.of("success", true));
    }

    /** A password saved the old way (SHA-256) is replaced by a BCrypt hash the first time it is typed correctly. */
    private void upgradeHashIfOld(User user, String password) {
        if (!passwords.isModern(user.passwordHash()) && !passwords.tooLong(password)) {
            userDAO.forceUpdatePassword(user.id(), passwords.hash(password));
            System.out.println("[Auth] Password hash upgraded for user " + user.username());
        }
    }

    private Map<String, Object> session(User user) {
        List<String> permissions = permissionDAO.getPermissions(user.id());
        String token = tokenStore.issue(user.id(), "ADMIN", user.role());
        return Map.of(
                "success",       true,
                "message",       "Login successful",
                "role",          user.role(),
                "fullName",      user.fullName(),
                "userId",        user.id(),
                "deptId",        user.deptId(),
                "permissions",   permissions,
                "token",         token,
                "rememberToken", rememberTokens.issue(user.id())
        );
    }
}