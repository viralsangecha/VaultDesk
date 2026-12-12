package com.vaultdesk.admin;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.net.http.HttpResponse;
import java.util.*;

/** The "Mail Events" dialog for one user. Used by Settings → Who Gets Mail and by Users → right-click. */
public class MailEventsDialog {

    private static final String SCOPE_ALL_TEXT      = "All tickets";
    private static final String SCOPE_ASSIGNED_TEXT = "Only tickets assigned to them";
    private static final Set<String> ENGINEER_EVENTS = Set.of(
            "TICKET_ASSIGNED", "TICKET_STATUS_CHANGED", "TICKET_CLOSED", "TICKET_COMMENT", "TICKET_SLA_BREACH");

    /** onSaved runs after a successful save (may be null). */
    public static void show(int userId, Runnable onSaved) {
        String display = null;
        String email = "";
        boolean emailOk = false;
        List<String[]> events = new ArrayList<>();   // [key, label, ticketEvent("1"/"0")]
        Map<String, String> current;

        try {
            HttpResponse<String> ur = ApiClient.get(ConfigManager.getBaseUrl() + "/api/mail-prefs/users");
            if (ur.statusCode() == 403) {
                alert("Not allowed", "Only administrators can change mail events.");
                return;
            }
            if (ur.statusCode() != 200) {
                alert("Error", "Could not load users (server returned " + ur.statusCode() + ").");
                return;
            }
            boolean found = false;
            for (String obj : jsonObjects(ur.body())) {
                if (!String.valueOf(userId).equals(extractValue(obj, "id").trim())) continue;
                String full = extractValue(obj, "fullName");
                display = full.isEmpty() ? extractValue(obj, "username") : full;
                email = extractValue(obj, "email");
                emailOk = obj.contains("\"emailOk\":true");
                found = true;
                break;
            }
            if (!found) {
                alert("Mail Events", "Only active users can receive mail.\nReactivate this user first.");
                return;
            }

            HttpResponse<String> er = ApiClient.get(ConfigManager.getBaseUrl() + "/api/mail-prefs/events");
            if (er.statusCode() != 200) {
                alert("Error", "Could not load events (server returned " + er.statusCode() + ").");
                return;
            }
            for (String obj : jsonObjects(er.body())) {
                events.add(new String[]{
                        extractValue(obj, "key"),
                        extractValue(obj, "label"),
                        obj.contains("\"ticketEvent\":true") ? "1" : "0"});
            }

            HttpResponse<String> pr = ApiClient.get(ConfigManager.getBaseUrl() + "/api/mail-prefs/users/" + userId);
            if (pr.statusCode() != 200) {
                alert("Error", "Could not load this person's events (server returned " + pr.statusCode() + ").");
                return;
            }
            current = parsePrefs(pr.body());
        } catch (Exception ex) {
            alert("Error", "Could not load mail events: " + ex.getMessage());
            return;
        }

        openDialog(userId, display, email, emailOk, events, current, onSaved);
    }

    private static void openDialog(int userId, String display, String email, boolean emailOk,
                                   List<String[]> events, Map<String, String> current, Runnable onSaved) {
        Dialog<ButtonType> dialog = new Dialog<>();
        ThemeManager.applyToDialog(dialog);
        dialog.setTitle("Mail Events");
        dialog.setHeaderText(display + (email.isEmpty() ? "" : "  —  " + email));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane().setPrefWidth(580);

        Label warn = new Label(emailOk ? "" :
                "⚠ This user has no valid email address. Set it in Users → Edit before choosing events.");
        warn.setStyle("-fx-text-fill: #d29922; -fx-font-size: 12px;");
        warn.setWrapText(true);
        warn.setManaged(!emailOk);
        warn.setVisible(!emailOk);

        ComboBox<String> preset = new ComboBox<>();
        preset.getItems().addAll(
                "Admin — everything, all tickets",
                "Engineer — their own tickets only",
                "Nobody — clear all");
        preset.setPromptText("Quick preset...");
        Label presetLabel = new Label("Preset:");
        presetLabel.getStyleClass().add("text-muted");
        HBox presetRow = new HBox(10, presetLabel, preset);
        presetRow.setAlignment(Pos.CENTER_LEFT);

        Map<String, CheckBox> checks = new LinkedHashMap<>();
        Map<String, ComboBox<String>> scopes = new HashMap<>();

        GridPane grid = new GridPane();
        grid.setHgap(14);
        grid.setVgap(8);
        grid.setPadding(new Insets(6, 4, 6, 4));
        ColumnConstraints c1 = new ColumnConstraints();
        c1.setMinWidth(290);
        ColumnConstraints c2 = new ColumnConstraints();
        c2.setHgrow(Priority.ALWAYS);
        grid.getColumnConstraints().addAll(c1, c2);

        String lastGroup = "";
        int r = 0;
        for (String[] ev : events) {
            String key = ev[0];
            boolean ticketEvent = "1".equals(ev[2]);
            String group = groupOf(key);
            if (!group.equals(lastGroup)) {
                Label gl = new Label(group);
                gl.setStyle("-fx-font-weight: bold; -fx-font-size: 12px; -fx-padding: " + (r == 0 ? "0" : "10") + " 0 2 0;");
                grid.add(gl, 0, r++, 2, 1);
                lastGroup = group;
            }
            CheckBox cb = new CheckBox(ev[1]);
            cb.setSelected(current.containsKey(key));
            checks.put(key, cb);
            if (ticketEvent) {
                ComboBox<String> sc = new ComboBox<>();
                sc.getItems().addAll(SCOPE_ALL_TEXT, SCOPE_ASSIGNED_TEXT);
                sc.setValue("ASSIGNED".equals(current.get(key)) ? SCOPE_ASSIGNED_TEXT : SCOPE_ALL_TEXT);
                sc.setDisable(!cb.isSelected());
                cb.selectedProperty().addListener((o, ov, nv) -> sc.setDisable(!nv));
                scopes.put(key, sc);
                grid.add(cb, 0, r);
                grid.add(sc, 1, r++);
            } else {
                grid.add(cb, 0, r++);
            }
        }

        preset.setOnAction(e -> {
            int idx = preset.getSelectionModel().getSelectedIndex();
            for (Map.Entry<String, CheckBox> entry : checks.entrySet()) {
                String key = entry.getKey();
                boolean on;
                boolean assignedOnly = false;
                if (idx == 0) { on = true; }
                else if (idx == 1) { on = ENGINEER_EVENTS.contains(key); assignedOnly = true; }
                else { on = false; }
                entry.getValue().setSelected(on);
                ComboBox<String> sc = scopes.get(key);
                if (sc != null) sc.setValue(assignedOnly ? SCOPE_ASSIGNED_TEXT : SCOPE_ALL_TEXT);
            }
        });

        ScrollPane scroll = new ScrollPane(grid);
        scroll.setFitToWidth(true);
        scroll.setPrefHeight(380);
        scroll.getStyleClass().add("content-scroll");
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");

        dialog.getDialogPane().setContent(new VBox(10, warn, presetRow, scroll));

        // no events can be saved for a user without a valid email
        Button okBtn = (Button) dialog.getDialogPane().lookupButton(ButtonType.OK);
        Runnable check = () -> okBtn.setDisable(
                !emailOk && checks.values().stream().anyMatch(CheckBox::isSelected));
        checks.values().forEach(cb -> cb.selectedProperty().addListener((o, ov, nv) -> check.run()));
        check.run();

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) return;

        StringBuilder json = new StringBuilder("{\"prefs\":{");
        boolean first = true;
        for (Map.Entry<String, CheckBox> entry : checks.entrySet()) {
            if (!entry.getValue().isSelected()) continue;
            ComboBox<String> sc = scopes.get(entry.getKey());
            String scope = (sc != null && SCOPE_ASSIGNED_TEXT.equals(sc.getValue())) ? "ASSIGNED" : "ALL";
            if (!first) json.append(",");
            first = false;
            json.append("\"").append(entry.getKey()).append("\":\"").append(scope).append("\"");
        }
        json.append("}}");

        try {
            HttpResponse<String> resp = ApiClient.put(
                    ConfigManager.getBaseUrl() + "/api/mail-prefs/users/" + userId, json.toString());
            if (resp.statusCode() == 200) {
                ToastUtil.success("Mail events saved for " + display);
                if (onSaved != null) onSaved.run();
            } else {
                alert("Error", "Server returned " + resp.statusCode() + ":\n" + resp.body());
            }
        } catch (Exception ex) {
            alert("Error", "Cannot connect: " + ex.getMessage());
        }
    }

    // ── helpers ───────────────────────────────────────────

    private static String groupOf(String eventKey) {
        if (eventKey.startsWith("PASSWORD_")) return "Security";
        if (eventKey.equals("TICKET_SLA_BREACH") || eventKey.equals("DAILY_SUMMARY")) return "Alerts & reports";
        return "Tickets";
    }

    private static List<String> jsonObjects(String body) {
        List<String> result = new ArrayList<>();
        if (body == null) return result;
        String b = body.trim();
        if (!b.startsWith("[") || b.length() < 2) return result;
        b = b.substring(1, b.length() - 1).trim();
        if (b.isEmpty()) return result;
        for (String obj : b.split("\\},\\s*\\{")) {
            result.add(obj.replace("{", "").replace("}", ""));
        }
        return result;
    }

    /** Reads {"userId":1,"prefs":{"EVENT":"ALL",...}} into event -> scope. */
    private static Map<String, String> parsePrefs(String json) {
        Map<String, String> m = new LinkedHashMap<>();
        String marker = "\"prefs\":{";
        int s = json.indexOf(marker);
        if (s == -1) return m;
        s += marker.length();
        int e = json.indexOf("}", s);
        if (e == -1) return m;
        String inner = json.substring(s, e).trim();
        if (inner.isEmpty()) return m;
        for (String pair : inner.split(",")) {
            String[] kv = pair.split(":", 2);
            if (kv.length == 2) m.put(kv[0].replace("\"", "").trim(), kv[1].replace("\"", "").trim());
        }
        return m;
    }

    private static String extractValue(String json, String key) {
        String search = "\"" + key + "\":\"";
        int start = json.indexOf(search);
        if (start == -1) {
            search = "\"" + key + "\":";
            start = json.indexOf(search);
            if (start == -1) return "";
            start += search.length();
            int end = json.indexOf(",", start);
            if (end == -1) end = json.indexOf("}", start);
            if (end == -1) end = json.length();
            return json.substring(start, end).trim();
        }
        start += search.length();
        int end = json.indexOf("\"", start);
        return end == -1 ? "" : json.substring(start, end);
    }

    private static void alert(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        ThemeManager.applyToDialog(alert);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }
}