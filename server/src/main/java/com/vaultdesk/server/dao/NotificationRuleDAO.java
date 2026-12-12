package com.vaultdesk.server.dao;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class NotificationRuleDAO {
    private final JdbcTemplate jdbc;

    public NotificationRuleDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** enabled = event can send at all. notifyReporter = the ticket reporter / account owner also gets it. */
    public record Rule(String eventKey, boolean enabled, boolean notifyReporter) {}

    private Rule mapRow(Map<String, Object> row) {
        return new Rule(
                (String) row.get("event_key"),
                ((Number) row.get("enabled")).intValue() == 1,
                ((Number) row.get("notify_reporter")).intValue() == 1
        );
    }

    public List<Rule> getAllRules() {
        List<Rule> result = new ArrayList<>();
        for (Map<String, Object> row : jdbc.queryForList("SELECT * FROM notification_rules")) {
            result.add(mapRow(row));
        }
        return result;
    }

    public Rule getRule(String eventKey) {
        try {
            return mapRow(jdbc.queryForMap("SELECT * FROM notification_rules WHERE event_key = ?", eventKey));
        } catch (Exception e) {
            return new Rule(eventKey, true, true);
        }
    }

    public void updateRule(String eventKey, boolean enabled, boolean notifyReporter) {
        int rows = jdbc.update(
                "UPDATE notification_rules SET enabled = ?, notify_reporter = ? WHERE event_key = ?",
                enabled ? 1 : 0, notifyReporter ? 1 : 0, eventKey);
        if (rows == 0) {
            jdbc.update("INSERT INTO notification_rules (event_key, enabled, notify_reporter) VALUES (?, ?, ?)",
                    eventKey, enabled ? 1 : 0, notifyReporter ? 1 : 0);
        }
    }
}