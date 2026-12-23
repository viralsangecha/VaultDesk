package com.vaultdesk.server.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/activity")
public class ActivityLogController {

    private final JdbcTemplate jdbc;

    public ActivityLogController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Administrators only (the permission guard denies every other staff user). Newest first. */
    @GetMapping
    public ResponseEntity<?> getActivityLog(
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String userId) {
        int cap = Math.min(Math.max(limit, 1), 500);
        try {
            String select =
                    "SELECT al.*, COALESCE(" +
                            "CASE WHEN al.actor_type = 'EMPLOYEE' THEN e.name ELSE u.full_name END, 'System') AS user_name " +
                            "FROM activity_log al " +
                            "LEFT JOIN users u ON COALESCE(al.actor_type,'USER') != 'EMPLOYEE' AND al.user_id = u.id " +
                            "LEFT JOIN employees e ON al.actor_type = 'EMPLOYEE' AND al.user_id = e.id ";

            List<Map<String, Object>> rows;
            if (userId != null && !userId.isEmpty()) {
                rows = jdbc.queryForList(select + "WHERE al.user_id = ? ORDER BY al.id DESC LIMIT ?",
                        Integer.parseInt(userId), cap);
            } else {
                rows = jdbc.queryForList(select + "ORDER BY al.id DESC LIMIT ?", cap);
            }
            return ResponseEntity.ok(rows);
        } catch (Exception e) {
            return ResponseEntity.ok(new ArrayList<>());
        }
    }
}