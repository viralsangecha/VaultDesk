package com.vaultdesk.server.service;

/** Everything a ticket mail needs. Built by the controllers/scheduler; EmailService turns it into per-person mails. */
public class TicketMail {

    public enum Kind { CREATED, ASSIGNED, STATUS, DENIED, CLOSED, AUTO_CLOSED, COMMENT, REMINDER, SLA_BREACH }

    public final Kind kind;
    public final String ticketNo;
    public final String title;
    public String description, category, priority, status, department;
    public String reporterName, reporterEmail, engineerName;
    public String resolution, note, actorName;
    public String excludeEmail;          // never mail this person (the author of a comment)
    public String age;                   // "11h", "2d 3h" — used by SLA alerts
    public int slaHours;
    public int assignedToUserId;

    private TicketMail(Kind kind, String ticketNo, String title) {
        this.kind = kind; this.ticketNo = ticketNo; this.title = title;
    }

    public static TicketMail of(Kind kind, String ticketNo, String title) {
        return new TicketMail(kind, ticketNo, title);
    }

    public TicketMail description(String v) { this.description = v; return this; }
    public TicketMail category(String v)    { this.category = v;    return this; }
    public TicketMail priority(String v)    { this.priority = v;    return this; }
    public TicketMail status(String v)      { this.status = v;      return this; }
    public TicketMail department(String v)  { this.department = v;  return this; }
    public TicketMail resolution(String v)  { this.resolution = v;  return this; }
    public TicketMail note(String v)        { this.note = v;        return this; }
    public TicketMail actor(String v)       { this.actorName = v;   return this; }
    public TicketMail sla(int hours, String age) { this.slaHours = hours; this.age = age; return this; }
    public TicketMail reporter(String name, String email) { this.reporterName = name; this.reporterEmail = email; return this; }
    public TicketMail engineer(int userId, String name)   { this.assignedToUserId = userId; this.engineerName = name; return this; }

    /** Which event key the router uses for this mail. */
    public String eventKey() {
        return switch (kind) {
            case CREATED -> NotificationRouter.TICKET_CREATED;
            case ASSIGNED -> NotificationRouter.TICKET_ASSIGNED;
            case STATUS, DENIED -> NotificationRouter.TICKET_STATUS_CHANGED;
            case CLOSED, AUTO_CLOSED -> NotificationRouter.TICKET_CLOSED;
            case COMMENT -> NotificationRouter.TICKET_COMMENT;
            case REMINDER -> NotificationRouter.TICKET_REMINDER;
            case SLA_BREACH -> NotificationRouter.TICKET_SLA_BREACH;
        };
    }
}