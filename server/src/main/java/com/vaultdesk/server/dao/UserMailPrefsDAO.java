package com.vaultdesk.server.dao;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class UserMailPrefsDAO {

    /** Every event a user can choose, in display order. */
    public static final Map<String, String> EVENTS = new LinkedHashMap<>();
    static {
        EVENTS.put("TICKET_CREATED",            "Ticket Created");
        EVENTS.put("TICKET_ASSIGNED",           "Ticket Assigned to Engineer");
        EVENTS.put("TICKET_STATUS_CHANGED",     "Ticket Status Changed");
        EVENTS.put("TICKET_CLOSED",             "Ticket Closed (manual or 3-day auto-close)");
        EVENTS.put("TICKET_COMMENT",            "New Comment on a Ticket");
        EVENTS.put("TICKET_SLA_BREACH",         "Ticket Past Its SLA");
        EVENTS.put("DAILY_SUMMARY",             "Daily Summary (8:00 AM)");
        EVENTS.put("PASSWORD_RESET_REQUESTED",  "Password Reset Requested");
        EVENTS.put("PASSWORD_RESET_COMPLETED",  "Password Reset Completed");
    }

    public static boolean isTicketEvent(String eventKey) {
        return eventKey != null && eventKey.startsWith("TICKET_");
    }

    private final JdbcTemplate jdbc;

    public UserMailPrefsDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** event_key -> scope (ALL or ASSIGNED) for one user. */
    public Map<String, String> getPrefs(int userId) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT event_key, scope FROM user_mail_prefs WHERE user_id = ? ORDER BY event_key", userId)) {
            result.put((String) r.get("event_key"), (String) r.get("scope"));
        }
        return result;
    }

    /** Replaces ALL of this user's prefs in one go. */
    @Transactional
    public void setPrefs(int userId, Map<String, String> prefs) {
        jdbc.update("DELETE FROM user_mail_prefs WHERE user_id = ?", userId);
        for (Map.Entry<String, String> e : prefs.entrySet()) {
            jdbc.update("INSERT INTO user_mail_prefs (user_id, event_key, scope) VALUES (?, ?, ?)",
                    userId, e.getKey(), e.getValue());
        }
    }

    /** Active users + how many events each one has chosen. Feeds the picker. */
    public List<Map<String, Object>> listActiveUsers() {
        return jdbc.queryForList(
                "SELECT u.id, u.username, u.full_name, u.role, u.email, " +
                        "(SELECT COUNT(*) FROM user_mail_prefs p WHERE p.user_id = u.id) AS pref_count " +
                        "FROM users u WHERE u.active = 1 ORDER BY u.full_name, u.username");
    }
}