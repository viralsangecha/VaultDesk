package com.vaultdesk.server;

import com.vaultdesk.server.dao.NotificationDAO;
import com.vaultdesk.server.dao.TicketDAO;
import com.vaultdesk.server.service.EmailService;
import com.vaultdesk.server.service.TicketMail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class TicketScheduler {

    private final JdbcTemplate jdbc;
    private final NotificationDAO notificationDAO;
    private final EmailService emailService;
    private final TicketDAO ticketDAO;

    public TicketScheduler(JdbcTemplate jdbc, NotificationDAO notificationDAO,
                           EmailService emailService, TicketDAO ticketDAO) {
        this.jdbc = jdbc;
        this.notificationDAO = notificationDAO;
        this.emailService = emailService;
        this.ticketDAO = ticketDAO;
    }

    // Runs every day at midnight
    @Scheduled(cron = "0 0 0 * * *")
    public void autoCloseResolvedTickets() {
        System.out.println("Running auto-close job...");

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT t.*, u.full_name AS engineer_name FROM tickets t " +
                        "LEFT JOIN users u ON u.id = t.assigned_to " +
                        "WHERE t.status = 'Resolved' " +
                        "AND t.closure_requested_at <= datetime('now','+5 hours','+30 minutes','-3 days')");

        for (Map<String, Object> row : rows) {
            int id = ((Number) row.get("id")).intValue();
            int reportedBy = row.get("reported_by") != null ? ((Number) row.get("reported_by")).intValue() : 0;
            int assignedTo = row.get("assigned_to") != null ? ((Number) row.get("assigned_to")).intValue() : 0;
            String title = (String) row.get("title");

            jdbc.update(
                    "UPDATE tickets SET status = 'Closed', " +
                            "updated_at = datetime('now','+5 hours','+30 minutes') WHERE id = ?", id);

            jdbc.update(
                    "INSERT INTO ticket_status_history (ticket_id, from_status, to_status, changed_by, changed_at, reason) " +
                            "VALUES (?, 'Resolved', 'Closed', 0, datetime('now','+5 hours','+30 minutes'), 'Auto-closed after 3 days')",
                    id);

            // in-app bells
            String msg = "Your ticket '" + title + "' was automatically closed after 3 days.";
            if (reportedBy > 0) {
                if ("USER".equals(ticketDAO.getReporterType(id))) {
                    notificationDAO.notifyUser(reportedBy, msg, "STATUS_CHANGED", id);
                } else {
                    notificationDAO.notifyEmployee(reportedBy, msg, "STATUS_CHANGED", id);
                }
            }
            if (assignedTo > 0) {
                notificationDAO.notifyUser(assignedTo,
                        "Ticket '" + title + "' was automatically closed after 3 days.",
                        "STATUS_CHANGED", id);
            }

            // mail: reporter + admins + assigned engineer, each with their own wording
            TicketDAO.ReporterContact rc = ticketDAO.getReporterContact(id);
            String engineerName = row.get("engineer_name") != null ? (String) row.get("engineer_name") : null;
            emailService.sendTicketMail(
                    TicketMail.of(TicketMail.Kind.AUTO_CLOSED, (String) row.get("ticket_no"), title)
                            .description((String) row.get("description"))
                            .category((String) row.get("category"))
                            .priority((String) row.get("priority"))
                            .status("Closed")
                            .department((String) row.get("department"))
                            .resolution((String) row.get("resolution"))
                            .reporter(rc.name(), rc.email())
                            .engineer(assignedTo, engineerName));

            System.out.println("Auto-closed ticket #" + id);
        }
        System.out.println("Auto-close job done. Closed " + rows.size() + " tickets.");
    }
}