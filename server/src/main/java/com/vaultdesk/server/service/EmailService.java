package com.vaultdesk.server.service;

import com.vaultdesk.server.dao.EmailSettingsDAO;
import com.vaultdesk.server.security.AuthContext;
import com.vaultdesk.server.service.TicketMail.Kind;
import jakarta.mail.internet.MimeMessage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.vaultdesk.server.service.NotificationRouter.*;

/** Templates + sending. WHO gets a mail, and in which role, is decided by NotificationRouter. */
@Service
public class EmailService {

    private static final String NAVY  = "#1e3a5f";
    private static final String BLUE  = "#2980b9";
    private static final String GREEN = "#27ae60";
    private static final String AMBER = "#e67e22";
    private static final String RED   = "#c0392b";
    private static final String GREY  = "#6b7d8c";
    private static final String INK   = "#1e2b38";

    private record Rendered(String subject, String html) {}
    private record Copy(String subject, String headline, String intro) {}

    /** Numbers + oldest tickets for the 8:00 AM admin summary. oldest rows: ticketNo, title, priority, age, engineer. */
    public record DailySummary(String date, int openTotal, int unassigned, int inProgress,
                               int awaitingApproval, int slaBreached, int createdYesterday,
                               int closedYesterday, List<Map<String, String>> oldest) {}

    private final EmailSettingsDAO settingsDAO;
    private final NotificationRouter router;
    private final JdbcTemplate jdbc;
    private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "mail-sender");
        t.setDaemon(true);
        return t;
    });

    public EmailService(EmailSettingsDAO settingsDAO, NotificationRouter router, JdbcTemplate jdbc) {
        this.settingsDAO = settingsDAO;
        this.router = router;
        this.jdbc = jdbc;
    }

    // ═════════════════════════════════════════════════════
    //  TICKET MAIL — main entry point
    // ═════════════════════════════════════════════════════

    public void sendTicketMail(TicketMail m) {
        // capture "who did this" NOW, while the request's login is still available
        boolean userAction = m.kind == Kind.ASSIGNED || m.kind == Kind.STATUS || m.kind == Kind.DENIED
                || m.kind == Kind.CLOSED || m.kind == Kind.COMMENT;
        if (userAction && m.actorName == null) m.actorName = currentActorName();
        if (m.kind == Kind.COMMENT && m.excludeEmail == null) m.excludeEmail = currentActorEmail();

        pool.execute(() -> {
            try {
                deliver(m);
            } catch (Exception e) {
                System.out.println("[Mail] ERROR " + m.eventKey() + ": " + e.getMessage());
            }
        });
    }

    private List<String> deliver(TicketMail m) {
        List<String> sent = new ArrayList<>();
        for (Recipient r : router.resolve(m.eventKey(), m.reporterEmail, m.assignedToUserId, m.excludeEmail).recipients()) {
            Rendered x = renderTicket(m, r.audience());
            if (smtpSend(r.email(), x.subject(), x.html(), m.eventKey())) sent.add(r.email());
        }
        return sent;
    }

    // ═════════════════════════════════════════════════════
    //  DAILY SUMMARY
    // ═════════════════════════════════════════════════════

    public void sendDailySummary(DailySummary s) {
        pool.execute(() -> {
            try {
                Rendered x = renderSummary(s);
                for (Recipient r : router.resolve(DAILY_SUMMARY, null, 0).recipients()) {
                    smtpSend(r.email(), x.subject(), x.html(), DAILY_SUMMARY);
                }
            } catch (Exception e) {
                System.out.println("[Mail] ERROR " + DAILY_SUMMARY + ": " + e.getMessage());
            }
        });
    }

    // ═════════════════════════════════════════════════════
    //  PASSWORD MAIL
    // ═════════════════════════════════════════════════════

    /** Direct mail to the person who asked for the reset. Not routed. */
    public void sendPasswordResetLink(String toEmail, String name, String resetLink) {
        pool.execute(() -> {
            Rendered x = renderResetLink(name, resetLink);
            smtpSend(toEmail, x.subject(), x.html(), "PASSWORD_RESET_LINK");
        });
    }

    public void sendPasswordResetRequestedToAdmins(String username, String userType) {
        pool.execute(() -> deliverPassword(PASSWORD_RESET_REQUESTED, null, username, userType));
    }

    public void notifyAllAboutSuccessfulReset(String userEmail, String username) {
        pool.execute(() -> deliverPassword(PASSWORD_RESET_COMPLETED, userEmail, username, null));
    }

    private void deliverPassword(String event, String ownerEmail, String username, String type) {
        try {
            for (Recipient r : router.resolve(event, ownerEmail, 0).recipients()) {
                Rendered x = renderPassword(event, r.audience(), username, type);
                smtpSend(r.email(), x.subject(), x.html(), event);
            }
        } catch (Exception e) {
            System.out.println("[Mail] ERROR " + event + ": " + e.getMessage());
        }
    }

    // ═════════════════════════════════════════════════════
    //  WORDING — one place for every sentence a person reads
    // ═════════════════════════════════════════════════════

    private Copy copy(TicketMail m, Audience a) {
        String no  = nz(m.ticketNo, "");
        String eng = nz(m.engineerName, "an engineer");
        String rep = nz(m.reporterName, "The reporter");
        String by  = blank(m.actorName) ? "" : " by " + m.actorName;
        String st  = nz(m.status, "updated");

        return switch (m.kind) {
            case CREATED -> a == Audience.REPORTER
                    ? new Copy("Your ticket " + no + " has been created",
                    "Your ticket has been created",
                    "We have received your request. Our IT team will review it and get back to you shortly.")
                    : new Copy("New ticket " + no + " - " + nz(m.title, ""),
                    "New ticket raised",
                    rep + " has raised a new support ticket.");

            case ASSIGNED -> switch (a) {
                case REPORTER -> new Copy("Your ticket " + no + " has been assigned to " + eng,
                        "Your ticket has been assigned",
                        eng + " will be working on your request.");
                case ASSIGNEE -> new Copy("Ticket " + no + " has been assigned to you",
                        "A ticket has been assigned to you",
                        "A ticket has been assigned to you" + by + ". Please review the details below and start working on it.");
                case WATCHER -> new Copy("Ticket " + no + " assigned to " + eng,
                        "Ticket assigned",
                        (blank(m.actorName) ? "This ticket" : m.actorName) + " assigned this ticket to " + eng + ".");
            };

            case STATUS -> switch (a) {
                case REPORTER -> switch (st) {
                    case "Resolved" -> new Copy("Your ticket " + no + " has been resolved",
                            "Your ticket has been resolved",
                            "Our team has marked your ticket as resolved. Please open VaultDesk and approve the closure, " +
                                    "or deny it if the problem is still there. It closes automatically after 3 days without a response.");
                    case "In Progress" -> new Copy("Your ticket " + no + " is now in progress",
                            "Work has started on your ticket",
                            eng + " is working on your request.");
                    default -> new Copy("Your ticket " + no + " is now " + st,
                            "Your ticket status was updated",
                            "The status of your ticket is now " + st + ".");
                };
                case ASSIGNEE -> new Copy("Ticket " + no + " is now " + st,
                        "Ticket status updated",
                        "The status of a ticket assigned to you was changed to " + st + by + ".");
                case WATCHER -> new Copy("Ticket " + no + " is now " + st,
                        "Ticket status updated",
                        "The status of this ticket was changed to " + st + by + ".");
            };

            case DENIED -> switch (a) {
                case REPORTER -> new Copy("Your ticket " + no + " has been reopened",
                        "Your ticket has been reopened",
                        "You denied the closure, so the ticket was sent back to " + eng + " to continue working on it.");
                case ASSIGNEE -> new Copy("Ticket " + no + " reopened - closure denied",
                        "Closure denied - ticket reopened",
                        rep + " denied the closure of this ticket. Please read the reason below and continue working on it.");
                case WATCHER -> new Copy("Ticket " + no + " reopened",
                        "Ticket reopened",
                        rep + " denied the closure of this ticket and it is back In Progress.");
            };

            case CLOSED -> switch (a) {
                case REPORTER -> new Copy("Your ticket " + no + " has been closed",
                        "Your ticket has been closed",
                        "This ticket is now closed. If the problem comes back, please raise a new ticket.");
                case ASSIGNEE -> new Copy("Ticket " + no + " assigned to you was closed",
                        "Ticket closed",
                        "A ticket assigned to you was closed" + by + ".");
                case WATCHER -> new Copy("Ticket " + no + " closed",
                        "Ticket closed",
                        "This ticket was closed" + by + ".");
            };

            case AUTO_CLOSED -> switch (a) {
                case REPORTER -> new Copy("Your ticket " + no + " was closed automatically",
                        "Your ticket was closed automatically",
                        "We closed this ticket because it was resolved and we did not receive a response within 3 days. " +
                                "If the problem is still there, please raise a new ticket.");
                case ASSIGNEE -> new Copy("Ticket " + no + " assigned to you was auto-closed",
                        "Ticket closed automatically",
                        "A ticket assigned to you was closed automatically by the system after 3 days without a response from the reporter.");
                case WATCHER -> new Copy("Ticket " + no + " auto-closed",
                        "Ticket closed automatically",
                        "The system closed this ticket automatically after 3 days without a response from the reporter.");
            };

            case COMMENT -> {
                String who = blank(m.actorName) ? "Someone" : m.actorName;
                yield switch (a) {
                    case REPORTER -> new Copy("New comment on your ticket " + no,
                            "New comment on your ticket", who + " commented on your ticket.");
                    case ASSIGNEE -> new Copy("New comment on ticket " + no,
                            "New comment on a ticket assigned to you", who + " commented on this ticket.");
                    case WATCHER -> new Copy("New comment on ticket " + no,
                            "New comment on a ticket", who + " commented on this ticket.");
                };
            }

            case REMINDER -> a == Audience.REPORTER
                    ? new Copy("Reminder: your ticket " + no + " closes automatically tomorrow",
                    "Your ticket will close automatically tomorrow",
                    "Your ticket was marked as resolved and we are still waiting for your response. " +
                            "If you do nothing, it will close automatically in about 24 hours. " +
                            "Please open VaultDesk and approve the closure, or deny it if the problem is still there.")
                    : new Copy("Ticket " + no + " will auto-close tomorrow",
                    "Ticket will auto-close tomorrow",
                    "This ticket is waiting for the reporter's approval and will close automatically in about 24 hours.");

            case SLA_BREACH -> {
                String target = m.slaHours + " hours for " + nz(m.priority, "this") + " priority";
                yield switch (a) {
                    case ASSIGNEE -> new Copy("SLA breached: ticket " + no + " assigned to you",
                            "A ticket assigned to you is past its SLA",
                            "This ticket has been open longer than its target (" + target + "). Please prioritise it.");
                    case WATCHER -> new Copy("SLA breached: ticket " + no,
                            "Ticket past its SLA",
                            "This ticket has been open longer than its target (" + target + "). "
                                    + (m.assignedToUserId > 0 ? "It is assigned to " + eng + "." : "It is still unassigned."));
                    case REPORTER -> new Copy("Update on your ticket " + no,
                            "We are working on your ticket",
                            "Your ticket is taking longer than expected. Our team has been alerted and will follow up soon.");
                };
            }
        };
    }

    // ═════════════════════════════════════════════════════
    //  RENDERING
    // ═════════════════════════════════════════════════════

    private Rendered renderTicket(TicketMail m, Audience a) {
        Copy c = copy(m, a);
        String chipText = switch (m.kind) {
            case REMINDER   -> "Reminder";
            case SLA_BREACH -> "SLA breached";
            case COMMENT    -> "Comment";
            default         -> m.status != null ? m.status : (m.kind == Kind.ASSIGNED ? "Assigned" : "Update");
        };
        String accent = switch (m.kind) {
            case REMINDER   -> AMBER;
            case SLA_BREACH -> RED;
            case COMMENT    -> BLUE;
            default         -> m.status != null ? statusColor(m.status) : BLUE;
        };

        StringBuilder rows = new StringBuilder();
        rows.append(textRow("Ticket No", m.ticketNo))
                .append(textRow("Title", m.title))
                .append(textRow("Description", m.description))
                .append(textRow("Category", m.category));
        if (!blank(m.priority)) rows.append(row("Priority", chip(m.priority, priorityColor(m.priority))));
        rows.append(textRow("Department", m.department));
        if (m.kind == Kind.SLA_BREACH) {
            rows.append(textRow("Open for", m.age)).append(textRow("SLA target", m.slaHours + " hours"));
        }
        if (a != Audience.REPORTER) rows.append(textRow("Reporter", m.reporterName));
        if (a != Audience.ASSIGNEE) rows.append(textRow("Assigned to", m.engineerName));
        switch (m.kind) {
            case ASSIGNED    -> rows.append(textRow("Assigned by", m.actorName));
            case STATUS      -> rows.append(textRow("Updated by", m.actorName));
            case DENIED      -> rows.append(textRow("Reopened by", m.actorName));
            case CLOSED      -> rows.append(textRow("Closed by", m.actorName));
            case AUTO_CLOSED -> rows.append(textRow("Closed by", "System (automatic)"));
            default          -> { }
        }

        String body = (m.status != null ? tracker(m.status, accent) : "") + table(rows.toString());
        if (m.kind == Kind.DENIED) {
            body += callout("Reason for denial", blank(m.note) ? m.resolution : m.note, AMBER);
        } else if (m.kind == Kind.COMMENT) {
            body += callout("Comment", m.note, BLUE);
        } else if (!blank(m.resolution)) {
            body += callout("Resolution", m.resolution, GREEN);
        }

        String cta = (a == Audience.REPORTER)
                ? button(m.kind == Kind.REMINDER ? "Approve or deny" : "Open VaultDesk",
                portalUrl() + "/portal/index.html", accent)
                : "<p style='margin:8px 0 0 0;font-size:13px;color:" + GREY + ";'>Open the VaultDesk Admin app to take action.</p>";

        String why = switch (a) {
            case REPORTER -> "You are receiving this because you raised this ticket.";
            case ASSIGNEE -> "You are receiving this because this ticket is assigned to you.";
            case WATCHER  -> "You are receiving this because you are set to receive ticket notifications.";
        };

        return new Rendered(c.subject(),
                shell(c.headline() + " - " + nz(m.ticketNo, ""), accent, chipText, c.headline(), c.intro(), body, cta, why));
    }

    private Rendered renderSummary(DailySummary s) {
        String stats = table(
                statRow("Open tickets", s.openTotal(), false) +
                        statRow("Unassigned", s.unassigned(), s.unassigned() > 0) +
                        statRow("In progress", s.inProgress(), false) +
                        statRow("Waiting for reporter approval", s.awaitingApproval(), false) +
                        statRow("Past SLA", s.slaBreached(), s.slaBreached() > 0) +
                        statRow("Raised yesterday", s.createdYesterday(), false) +
                        statRow("Closed yesterday", s.closedYesterday(), false));

        StringBuilder oldest = new StringBuilder();
        if (s.oldest() != null && !s.oldest().isEmpty()) {
            oldest.append("<div style='margin:20px 0 6px 0;font-size:11px;font-weight:700;letter-spacing:0.8px;color:")
                    .append(GREY).append(";text-transform:uppercase;'>Oldest open tickets</div>")
                    .append("<table role='presentation' width='100%' cellpadding='0' cellspacing='0'>");
            for (Map<String, String> t : s.oldest()) {
                oldest.append("<tr><td style='padding:10px 0;border-bottom:1px solid #eef2f6;'>")
                        .append("<div style='font-size:13px;font-weight:700;color:").append(INK).append(";'>")
                        .append(esc(t.get("ticketNo"))).append(" &middot; ").append(esc(t.get("title"))).append("</div>")
                        .append("<div style='font-size:12px;color:").append(GREY).append(";margin-top:4px;'>")
                        .append(chip(nz(t.get("priority"), "-"), priorityColor(t.get("priority"))))
                        .append(" &nbsp;open for ").append(esc(nz(t.get("age"), "-")))
                        .append(" &middot; ").append(esc(nz(t.get("engineer"), "Unassigned"))).append("</div></td></tr>");
            }
            oldest.append("</table>");
        }

        String accent = s.slaBreached() > 0 ? RED : (s.unassigned() > 0 ? AMBER : BLUE);
        String subject = "Daily summary " + s.date() + " - " + s.openTotal() + " open"
                + (s.slaBreached() > 0 ? ", " + s.slaBreached() + " past SLA" : "");
        return new Rendered(subject, shell(subject, accent, "Daily summary", "Daily helpdesk summary",
                "Here is where things stand on " + s.date() + ".",
                stats + oldest,
                "<p style='margin:8px 0 0 0;font-size:13px;color:" + GREY + ";'>Open the VaultDesk Admin app to take action.</p>",
                "You are receiving this because you are set to receive the daily summary."));
    }

    private Rendered renderPassword(String event, Audience a, String username, String type) {
        if (PASSWORD_RESET_REQUESTED.equals(event)) {
            String body = table(textRow("Username", username) + textRow("Account type", type));
            return new Rendered("Password reset requested - " + nz(username, ""),
                    shell("A password reset was requested for " + nz(username, ""), AMBER, "Security",
                            "Password reset requested",
                            "A password reset was requested for the account below. If this was not expected, please investigate.",
                            body, "", "You are receiving this because you are set to receive security notifications."));
        }
        if (a == Audience.REPORTER) {
            return new Rendered("Your VaultDesk password was changed",
                    shell("Your VaultDesk password was changed", GREEN, "Security",
                            "Your password was changed",
                            "Your VaultDesk password was just reset successfully. If you did not do this, contact the IT department immediately.",
                            table(textRow("Username", username)), "",
                            "You are receiving this because this is your account."));
        }
        return new Rendered("Password reset completed - " + nz(username, ""),
                shell("Password reset completed for " + nz(username, ""), GREEN, "Security",
                        "Password reset completed",
                        "The password for the account below was just reset successfully.",
                        table(textRow("Username", username)), "",
                        "You are receiving this because you are set to receive security notifications."));
    }

    private Rendered renderResetLink(String name, String link) {
        return new Rendered("Reset your VaultDesk password",
                shell("Reset your VaultDesk password", BLUE, "Security",
                        "Reset your password",
                        "Hi " + nz(name, "there") + ", we received a request to reset your VaultDesk password. This link expires in 30 minutes.",
                        "", button("Reset my password", link, BLUE),
                        "If you did not request this, you can safely ignore this email. Your password will not change."));
    }

    // ═════════════════════════════════════════════════════
    //  HTML BUILDING BLOCKS
    // ═════════════════════════════════════════════════════

    private String shell(String preheader, String accent, String chipText, String headline,
                         String intro, String body, String cta, String why) {
        return "<!DOCTYPE html><html><head><meta charset='UTF-8'>" +
                "<meta name='viewport' content='width=device-width,initial-scale=1'></head>" +
                "<body style='margin:0;padding:0;background:#eef2f6;'>" +
                "<div style='display:none;max-height:0;overflow:hidden;opacity:0;color:#eef2f6;'>" + esc(preheader) + "</div>" +
                "<table role='presentation' width='100%' cellpadding='0' cellspacing='0' " +
                "style='background:#eef2f6;padding:28px 12px;font-family:Segoe UI,Arial,Helvetica,sans-serif;'>" +
                "<tr><td align='center'>" +
                "<table role='presentation' width='600' cellpadding='0' cellspacing='0' " +
                "style='max-width:600px;width:100%;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #dde4ec;'>" +
                "<tr><td style='background:" + NAVY + ";padding:20px 28px;'>" +
                "<table role='presentation' width='100%' cellpadding='0' cellspacing='0'><tr>" +
                "<td><span style='color:#ffffff;font-size:20px;font-weight:700;letter-spacing:0.3px;'>VaultDesk</span>" +
                "<div style='color:#9db4d0;font-size:11px;letter-spacing:1.5px;margin-top:3px;'>IT HELPDESK &amp; ASSET MANAGEMENT</div></td>" +
                "<td align='right'>" + chip(chipText, accent) + "</td></tr></table></td></tr>" +
                "<tr><td style='height:4px;background:" + accent + ";font-size:0;line-height:0;'>&nbsp;</td></tr>" +
                "<tr><td style='padding:28px 28px 6px 28px;'>" +
                "<h1 style='margin:0 0 10px 0;font-size:22px;line-height:1.3;color:" + INK + ";'>" + esc(headline) + "</h1>" +
                "<p style='margin:0;font-size:14px;line-height:1.6;color:#44546a;'>" + esc(intro) + "</p></td></tr>" +
                (blank(body) ? "" : "<tr><td style='padding:18px 28px 6px 28px;'>" + body + "</td></tr>") +
                (blank(cta) ? "" : "<tr><td style='padding:6px 28px 8px 28px;'>" + cta + "</td></tr>") +
                "<tr><td style='padding:22px 28px 26px 28px;border-top:1px solid #eef2f6;'>" +
                "<p style='margin:0 0 6px 0;font-size:12px;color:" + GREY + ";'>" + esc(why) + "</p>" +
                "<p style='margin:0;font-size:11px;color:#9aa7b4;'>Saurashtra Cement Ltd &middot; IT Department &middot; " +
                "This is an automated message, please do not reply.</p></td></tr>" +
                "</table></td></tr></table></body></html>";
    }

    private String tracker(String status, String accent) {
        String[] steps = {"Open", "In Progress", "Resolved", "Closed"};
        int cur = -1;
        for (int i = 0; i < steps.length; i++) if (steps[i].equalsIgnoreCase(status)) cur = i;
        if (cur < 0) return "";
        StringBuilder sb = new StringBuilder(
                "<table role='presentation' width='100%' cellpadding='0' cellspacing='0' style='margin:4px 0 18px 0;'><tr>");
        for (int i = 0; i < steps.length; i++) {
            String bar = i <= cur ? accent : "#dde4ec";
            sb.append("<td width='25%' style='padding-right:").append(i < 3 ? "6px" : "0").append(";'>")
                    .append("<div style='height:5px;background:").append(bar)
                    .append(";border-radius:3px;font-size:0;line-height:0;'>&nbsp;</div>")
                    .append("<div style='font-size:11px;margin-top:6px;font-weight:").append(i == cur ? "700" : "400")
                    .append(";color:").append(i == cur ? INK : "#9aa7b4").append(";'>").append(steps[i]).append("</div></td>");
        }
        return sb.append("</tr></table>").toString();
    }

    private String table(String rows) {
        return blank(rows) ? "" :
                "<table role='presentation' width='100%' cellpadding='0' cellspacing='0' style='border-top:1px solid #eef2f6;'>" + rows + "</table>";
    }

    private String row(String label, String valueHtml) {
        if (blank(valueHtml)) return "";
        return "<tr><td style='padding:9px 12px 9px 0;border-bottom:1px solid #eef2f6;color:" + GREY +
                ";font-size:13px;width:150px;vertical-align:top;'>" + esc(label) + "</td>" +
                "<td style='padding:9px 0;border-bottom:1px solid #eef2f6;color:" + INK +
                ";font-size:13px;font-weight:600;'>" + valueHtml + "</td></tr>";
    }

    private String textRow(String label, String value) {
        return blank(value) ? "" : row(label, esc(value));
    }

    private String statRow(String label, int n, boolean warn) {
        return row(label, "<span style='color:" + (warn ? RED : INK) + ";font-size:15px;'>" + n + "</span>");
    }

    private String callout(String label, String text, String color) {
        if (blank(text)) return "";
        return "<table role='presentation' width='100%' cellpadding='0' cellspacing='0' style='margin:16px 0 4px 0;'><tr>" +
                "<td style='background:#f7f9fb;border-left:4px solid " + color + ";border-radius:6px;padding:12px 14px;'>" +
                "<div style='font-size:11px;font-weight:700;letter-spacing:0.8px;color:" + color +
                ";text-transform:uppercase;margin-bottom:4px;'>" + esc(label) + "</div>" +
                "<div style='font-size:13px;line-height:1.6;color:" + INK + ";'>" + esc(text) + "</div></td></tr></table>";
    }

    private String button(String text, String url, String color) {
        return "<table role='presentation' cellpadding='0' cellspacing='0' style='margin:10px 0 4px 0;'><tr>" +
                "<td style='background:" + color + ";border-radius:8px;'>" +
                "<a href='" + esc(url) + "' style='display:inline-block;padding:11px 26px;color:#ffffff;" +
                "font-size:14px;font-weight:600;text-decoration:none;'>" + esc(text) + "</a></td></tr></table>";
    }

    private String chip(String text, String color) {
        return "<span style='display:inline-block;padding:3px 11px;border-radius:12px;font-size:11px;font-weight:700;" +
                "color:#ffffff;background:" + color + ";'>" + esc(text) + "</span>";
    }

    private String statusColor(String s) {
        return switch (s == null ? "" : s) {
            case "Open"        -> RED;
            case "In Progress" -> BLUE;
            case "Resolved"    -> GREEN;
            case "Closed"      -> GREY;
            default            -> AMBER;
        };
    }

    private String priorityColor(String p) {
        return switch (p == null ? "" : p.toLowerCase()) {
            case "critical" -> RED;
            case "high"     -> AMBER;
            case "medium"   -> BLUE;
            default         -> GREY;
        };
    }

    // ═════════════════════════════════════════════════════
    //  SMTP + SMALL HELPERS
    // ═════════════════════════════════════════════════════

    private boolean smtpSend(String toEmail, String subject, String htmlBody, String eventKey) {
        EmailSettingsDAO.EmailSettings s = settingsDAO.getSettings();
        if (s == null || !s.enabled()) {
            System.out.println("[Mail] NOT SENT to " + toEmail + " (" + eventKey + "): email is not configured/enabled in Settings");
            return false;
        }
        try {
            sendOrThrow(s, toEmail, subject, htmlBody);
            System.out.println("[Mail] SENT   to " + toEmail + " (" + eventKey + ")");
            return true;
        } catch (Exception e) {
            System.out.println("[Mail] FAILED to " + toEmail + " (" + eventKey + "): " + e.getMessage());
            return false;
        }
    }

    private void sendOrThrow(EmailSettingsDAO.EmailSettings s, String toEmail, String subject, String htmlBody) throws Exception {
        JavaMailSenderImpl sender = buildSender(s);
        MimeMessage message = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
        helper.setFrom(s.username(), s.fromName() != null ? s.fromName() : "VaultDesk");
        helper.setTo(toEmail);
        helper.setSubject(subject);
        helper.setText(htmlBody, true);
        sender.send(message);
    }

    /** Sends a real test mail with the SAVED SMTP settings. Returns null on success, otherwise the reason it failed. */
    public String sendTestMail(String toEmail) {
        EmailSettingsDAO.EmailSettings s = settingsDAO.getSettings();
        if (s == null || blank(s.smtpHost()))
            return "Email is not configured yet. Fill in the SMTP settings and click Save.";
        if (!s.enabled())
            return "Email sending is switched off. Tick 'Enable email sending' and click Save.";
        try {
            String html = shell("Your VaultDesk email settings work", GREEN, "Test", "Your email settings work",
                    "This is a test message from VaultDesk. If you can read it, VaultDesk can send mail with the saved SMTP settings.",
                    table(textRow("SMTP host", s.smtpHost())
                            + textRow("Port", String.valueOf(s.smtpPort()))
                            + textRow("Sent from", s.username())),
                    "", "You are receiving this because an administrator clicked Send Test Mail.");
            sendOrThrow(s, toEmail, "VaultDesk test mail", html);
            System.out.println("[Mail] SENT   to " + toEmail + " (TEST)");
            return null;
        } catch (Exception e) {
            System.out.println("[Mail] FAILED to " + toEmail + " (TEST): " + e.getMessage());
            return e.getMessage() == null ? e.toString() : e.getMessage();
        }
    }

    private JavaMailSenderImpl buildSender(EmailSettingsDAO.EmailSettings s) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(s.smtpHost());
        sender.setPort(s.smtpPort());
        sender.setUsername(s.username());
        sender.setPassword(s.password());
        Properties props = sender.getJavaMailProperties();
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "15000");
        props.put("mail.smtp.writetimeout", "15000");
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.ssl.trust", s.smtpHost());
        return sender;
    }

    /** Name of the person who triggered this request (staff user or employee), or null. */
    private String currentActorName() {
        return actorColumn("name", "full_name");
    }

    private String currentActorEmail() {
        return actorColumn("email", "email");
    }

    private String actorColumn(String employeeColumn, String userColumn) {
        try {
            var info = AuthContext.get();
            if (info == null) return null;
            String sql = "EMPLOYEE".equals(info.subjectType())
                    ? "SELECT " + employeeColumn + " FROM employees WHERE id = ?"
                    : "SELECT " + userColumn + " FROM users WHERE id = ?";
            List<String> r = jdbc.query(sql, (rs, i) -> rs.getString(1), info.subjectId());
            return r.isEmpty() ? null : r.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    private String portalUrl() {
        String u = settingsDAO.getPublicUrl();
        return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String nz(String s, String fallback) { return blank(s) ? fallback : s.trim(); }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}