package com.vaultdesk.server.service;

import com.vaultdesk.server.security.AuthContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Writes one line to activity_log. The actor comes from the logged-in token, never from the request body. */
@Service
public class AuditLog {

    private static final String IST_NOW = "datetime('now','+5 hours','+30 minutes')";

    private final JdbcTemplate jdbc;

    public AuditLog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The actor is the logged-in person (from the token). */
    public void record(String action, String tableName, int recordId, String details) {
        var info = AuthContext.get();
        int actorId = info != null ? info.subjectId() : 0;
        String actorType = info == null ? "SYSTEM"
                : ("EMPLOYEE".equals(info.subjectType()) ? "EMPLOYEE" : "USER");
        write(actorType, actorId, action, tableName, recordId, details);
    }

    /** For events with no logged-in person yet (login, failed login): the actor is given by the server code. */
    public void recordAs(String actorType, int actorId, String action, String tableName, int recordId, String details) {
        write(actorType, actorId, action, tableName, recordId, details);
    }

    private void write(String actorType, int actorId, String action, String tableName, int recordId, String details) {
        try {
            jdbc.update(
                    "INSERT INTO activity_log " +
                            "(user_id, actor_type, action, table_name, record_id, details, logged_at) " +
                            "VALUES (?, ?, ?, ?, ?, ?, " + IST_NOW + ")",
                    actorId, actorType, action, tableName, recordId, details);
        } catch (Exception e) {
            System.out.println("[Audit] could not write log line: " + e.getMessage());
        }
    }
}