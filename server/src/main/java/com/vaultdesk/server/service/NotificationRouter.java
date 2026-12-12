package com.vaultdesk.server.service;

import com.vaultdesk.server.dao.NotificationRuleDAO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

/**
 * The ONE place that decides who receives a mail for an event, and in which role.
 * It sends nothing. EmailService sends to whatever this returns.
 *
 *   REPORTER = the ticket reporter / account owner (if the event rule has "notify reporter" on)
 *   WATCHER  = user chose this event with scope ALL (every ticket)
 *   ASSIGNEE = user chose it with scope ASSIGNED and the ticket is assigned to them
 *              (a WATCHER who is also the assigned engineer is shown as ASSIGNEE)
 * De-duplicated by email: one mail per address, first role wins.
 */
@Service
public class NotificationRouter {

    public static final String TICKET_CREATED            = "TICKET_CREATED";
    public static final String TICKET_ASSIGNED           = "TICKET_ASSIGNED";
    public static final String TICKET_STATUS_CHANGED     = "TICKET_STATUS_CHANGED";
    public static final String TICKET_CLOSED             = "TICKET_CLOSED";
    public static final String PASSWORD_RESET_REQUESTED  = "PASSWORD_RESET_REQUESTED";
    public static final String PASSWORD_RESET_COMPLETED  = "PASSWORD_RESET_COMPLETED";
    public static final String TICKET_COMMENT            = "TICKET_COMMENT";
    public static final String TICKET_REMINDER           = "TICKET_REMINDER";
    public static final String TICKET_SLA_BREACH         = "TICKET_SLA_BREACH";
    public static final String DAILY_SUMMARY             = "DAILY_SUMMARY";

    public static final String SCOPE_ALL      = "ALL";
    public static final String SCOPE_ASSIGNED = "ASSIGNED";

    private static final Pattern EMAIL =
            Pattern.compile("^[\\w.+-]+@[\\w-]+(\\.[\\w-]+)*\\.[a-zA-Z]{2,}$");

    public enum Audience { REPORTER, ASSIGNEE, WATCHER }

    public record Recipient(String email, String reason, Audience audience) {}
    public record Result(String eventKey, List<Recipient> recipients, List<String> decisions) {}

    private final JdbcTemplate jdbc;
    private final NotificationRuleDAO ruleDAO;

    public NotificationRouter(JdbcTemplate jdbc, NotificationRuleDAO ruleDAO) {
        this.jdbc = jdbc;
        this.ruleDAO = ruleDAO;
    }

    public Result resolve(String eventKey, String subjectEmail, int assignedToUserId) {
        return resolve(eventKey, subjectEmail, assignedToUserId, null);
    }

    /** excludeEmail = the person who just did the action (e.g. wrote the comment). They are never mailed about their own action. */
    public Result resolve(String eventKey, String subjectEmail, int assignedToUserId, String excludeEmail) {
        List<Recipient> out = new ArrayList<>();
        List<String> log = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (isValid(excludeEmail)) {
            seen.add(excludeEmail.trim().toLowerCase());
            log.add("SKIP " + excludeEmail.trim() + ": performed this action themselves");
        }

        NotificationRuleDAO.Rule rule = ruleDAO.getRule(eventKey);
        if (!rule.enabled()) {
            log.add("SKIP everyone: this event is switched off in notification rules");
            return finish(eventKey, out, log);
        }

        // 1. reporter / account owner
        if (!rule.notifyReporter()) {
            log.add("SKIP reporter: reporter mail is off for this event");
        } else if (!isValid(subjectEmail)) {
            log.add("SKIP reporter: no valid email (" + subjectEmail + ")");
        } else {
            add(out, seen, log, subjectEmail, "REPORTER", Audience.REPORTER);
        }

        // 2 + 3. users who chose this event
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT u.id, u.username, u.email, p.scope " +
                        "FROM user_mail_prefs p JOIN users u ON u.id = p.user_id " +
                        "WHERE p.event_key = ? AND u.active = 1 ORDER BY u.username", eventKey);

        for (Map<String, Object> r : rows) {
            int userId      = ((Number) r.get("id")).intValue();
            String username = (String) r.get("username");
            String email    = (String) r.get("email");
            String scope    = (String) r.get("scope");
            boolean isAssignedEngineer = assignedToUserId > 0 && userId == assignedToUserId;

            if (!isValid(email)) {
                log.add("SKIP " + username + ": user has no valid email set");
                continue;
            }
            if (SCOPE_ALL.equals(scope)) {
                if (isAssignedEngineer) {
                    add(out, seen, log, email, "ASSIGNEE " + username + " (also watches all)", Audience.ASSIGNEE);
                } else {
                    add(out, seen, log, email, "WATCHER " + username + " (all tickets)", Audience.WATCHER);
                }
            } else if (SCOPE_ASSIGNED.equals(scope)) {
                if (isAssignedEngineer) {
                    add(out, seen, log, email, "ASSIGNEE " + username + " (ticket is assigned to them)", Audience.ASSIGNEE);
                } else {
                    log.add("SKIP " + username + " <" + email + ">: only wants tickets assigned to them, this one is not");
                }
            }
        }
        return finish(eventKey, out, log);
    }

    private void add(List<Recipient> out, Set<String> seen, List<String> log,
                     String email, String reason, Audience audience) {
        String clean = email.trim();
        if (seen.add(clean.toLowerCase())) {
            out.add(new Recipient(clean, reason, audience));
            log.add("SEND " + clean + "  <- " + reason);
        } else {
            log.add("SKIP " + clean + ": already included (" + reason + ")");
        }
    }

    public static boolean isValid(String email) {
        return email != null && EMAIL.matcher(email.trim()).matches();
    }

    private Result finish(String eventKey, List<Recipient> out, List<String> log) {
        System.out.println("[Mail] " + eventKey + " -> " + out.size() + " recipient(s)");
        for (String line : log) System.out.println("[Mail]    " + line);
        return new Result(eventKey, out, log);
    }
}