package com.vaultdesk.admin;

import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.net.http.*;
import java.util.*;
import java.util.prefs.Preferences;

public class SettingsView {

    private static final Preferences prefs =
            Preferences.userNodeForPackage(SettingsView.class);

    private static final Map<String, String> RULE_LABELS = new LinkedHashMap<>();
    static {
        RULE_LABELS.put("TICKET_CREATED",           "Ticket Created");
        RULE_LABELS.put("TICKET_ASSIGNED",          "Ticket Assigned to Engineer");
        RULE_LABELS.put("TICKET_STATUS_CHANGED",    "Ticket Status Changed");
        RULE_LABELS.put("TICKET_CLOSED",            "Ticket Closed (manual or auto)");
        RULE_LABELS.put("TICKET_COMMENT",           "New Comment (OFF by default)");
        RULE_LABELS.put("TICKET_REMINDER",          "Closure Reminder (day 2)");
        RULE_LABELS.put("TICKET_SLA_BREACH",        "Ticket Past Its SLA");
        RULE_LABELS.put("DAILY_SUMMARY",            "Daily Summary (8:00 AM)");
        RULE_LABELS.put("PASSWORD_RESET_REQUESTED", "Password Reset Requested");
        RULE_LABELS.put("PASSWORD_RESET_COMPLETED", "Password Reset Completed");
    }
    /** Events where "also mail the reporter / account owner" makes sense. */
    private static final Set<String> REPORTER_EVENTS = Set.of(
            "TICKET_CREATED", "TICKET_ASSIGNED", "TICKET_STATUS_CHANGED", "TICKET_CLOSED",
            "TICKET_COMMENT", "PASSWORD_RESET_COMPLETED");

    public VBox getView() {

        Label bcRoot = new Label("SYSTEM");
        bcRoot.getStyleClass().add("breadcrumb-root");
        Label bcSep = new Label("  /  ");
        bcSep.getStyleClass().add("breadcrumb-sep");
        Label bcCurrent = new Label("SETTINGS");
        bcCurrent.getStyleClass().add("breadcrumb-current");
        HBox breadcrumb = new HBox(bcRoot, bcSep, bcCurrent);

        Label pageTitle = new Label("Settings");
        pageTitle.getStyleClass().add("page-title");
        Label pageSub = new Label("Configure application preferences.");
        pageSub.getStyleClass().add("page-subtitle");

        // ── Left nav ──────────────────────────────────────
        VBox nav = new VBox(2);
        nav.getStyleClass().add("table-wrapper");
        nav.setPadding(new Insets(8));
        nav.setPrefWidth(200);
        nav.setMinWidth(200);

        // ── Right content, swapped on nav click ────────────
        VBox contentHolder = new VBox(20);
        ScrollPane contentScroll = new ScrollPane(contentHolder);
        contentScroll.setFitToWidth(true);
        contentScroll.getStyleClass().add("content-scroll");
        contentScroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        HBox.setHgrow(contentScroll, Priority.ALWAYS);

        Map<String, java.util.function.Supplier<javafx.scene.Node>> categories = new LinkedHashMap<>();
        categories.put("🎨  General", this::buildGeneralPanel);
        categories.put("🖥  Server", this::buildServerPanel);
        if (SessionManager.get().isAdmin())
            categories.put("📧  Email & Notifications", this::buildEmailPanel);
        categories.put("🔒  Security", this::buildSecurityPanel);
        categories.put("💾  Data & Backup", this::buildDataBackupPanel);
        categories.put("ℹ  About", this::buildAboutPanel);

        List<Button> navButtons = new ArrayList<>();
        for (Map.Entry<String, java.util.function.Supplier<javafx.scene.Node>> entry : categories.entrySet()) {
            Button navBtn = new Button(entry.getKey());
            navBtn.getStyleClass().add("sidebar-btn");
            navBtn.setMaxWidth(Double.MAX_VALUE);
            navBtn.setAlignment(Pos.CENTER_LEFT);
            navBtn.setOnAction(e -> {
                contentHolder.getChildren().setAll(entry.getValue().get()); // rebuilt fresh from the server every click
                navButtons.forEach(b -> b.getStyleClass().remove("sidebar-btn-active"));
                navBtn.getStyleClass().add("sidebar-btn-active");
            });
            navButtons.add(navBtn);
            nav.getChildren().add(navBtn);
        }

        if (!navButtons.isEmpty()) {
            navButtons.get(0).getStyleClass().add("sidebar-btn-active");
            contentHolder.getChildren().setAll(categories.values().iterator().next().get());
        }

        HBox body = new HBox(20, nav, contentScroll);
        VBox.setVgrow(body, Priority.ALWAYS);

        VBox root = new VBox(16, breadcrumb, pageTitle, pageSub, body);
        VBox.setVgrow(root, Priority.ALWAYS);
        return root;
    }

// ── Category panels — group existing sections, unchanged internally ──

    private VBox buildGeneralPanel() {
        return new VBox(16, panelHeader("Appearance"), buildAppearanceSection());
    }

    private VBox buildServerPanel() {
        VBox panel = new VBox(24, panelHeader("Server Configuration"), buildServerSection());
        if (SessionManager.get().isAdmin()) {   // maintenance scheduling is administrator-only
            panel.getChildren().addAll(new Separator(),
                    panelHeader("Maintenance Mode"), buildMaintenanceSection());
        }
        return panel;
    }

    private VBox buildEmailPanel() {
        return new VBox(24,
                panelHeader("Email Server (SMTP)"), buildEmailSection(),
                new Separator(),
                panelHeader("Notification Rules"),
                subLabel("Switch each event on or off. Comment mail is OFF by default: switch it on here, then each person chooses it below."),
                buildNotificationRulesSection(),
                new Separator(),
                panelHeader("Who Gets Mail"),
                subLabel("People come straight from your users list, using their own email. " +
                        "Right-click a person to choose which events they receive. Engineers can be limited to tickets assigned to them."),
                buildPeopleSection());
    }

    private VBox buildSecurityPanel() {
        return new VBox(16, panelHeader("Change Password"), buildPasswordSection());
    }

    private VBox buildDataBackupPanel() {
        VBox panel = new VBox(24);
        if (SessionManager.get().isAdmin()) {   // backups are administrator-only
            panel.getChildren().addAll(panelHeader("Database Backup"), buildBackupSection(), new Separator());
        }
        panel.getChildren().addAll(panelHeader("Data & Import"), buildDataSection());
        return panel;
    }

    private VBox buildAboutPanel() {
        return new VBox(16, panelHeader("About VaultDesk"), buildAboutSection());
    }

    private Label panelHeader(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size: 16px; -fx-font-weight: bold;");
        return l;
    }

    private Label subLabel(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("text-muted");
        l.setStyle("-fx-font-size: 12px;");
        l.setWrapText(true);
        return l;
    }

    private ColumnConstraints[] labelValueCols(double minWidth) {
        ColumnConstraints labelCol = new ColumnConstraints();
        labelCol.setMinWidth(minWidth);
        ColumnConstraints valueCol = new ColumnConstraints();
        valueCol.setHgrow(Priority.ALWAYS);
        return new ColumnConstraints[]{labelCol, valueCol};
    }

    // ── Server section ────────────────────────────────────
    private VBox buildServerSection() {
        Label hostLabel = new Label("Server Host");
        hostLabel.getStyleClass().add("login-label");

        TextField hostField = new TextField(
                prefs.get("server.host", "localhost"));
        hostField.setPromptText("e.g. localhost or 192.168.1.100");
        hostField.setPrefWidth(320);

        Label portLabel = new Label("Server Port");
        portLabel.getStyleClass().add("login-label");

        NumberField portField = new NumberField();
        portField.setText(prefs.get("server.port", "2008"));
        portField.setPromptText("e.g. 2008");
        portField.setPrefWidth(120);

        Label statusLabel = new Label("");
        statusLabel.setStyle("-fx-font-size: 12px;");

        Button testBtn = new Button("Test Connection");
        testBtn.getStyleClass().add("btn-primary");
        AnimationUtil.addHoverScale(testBtn);
        testBtn.setOnAction(e -> {
            String url = "http://" + hostField.getText().trim()
                    + ":" + portField.getText().trim()
                    + "/api/health";
            try {
                HttpResponse<String> resp = ApiClient.get(url);
                if (resp.statusCode() == 200) {
                    statusLabel.setText("✔ Connected successfully.");
                    statusLabel.setStyle(
                            "-fx-text-fill: #3fb950; -fx-font-size: 12px;");
                } else {
                    statusLabel.setText("⚠ Server returned: "
                            + resp.statusCode());
                    statusLabel.setStyle(
                            "-fx-text-fill: #d29922; -fx-font-size: 12px;");
                }
            } catch (Exception ex) {
                statusLabel.setText("✘ Cannot connect: " + ex.getMessage());
                statusLabel.setStyle(
                        "-fx-text-fill: #f85149; -fx-font-size: 12px;");
            }
        });

        Button saveBtn = new Button("Save");
        saveBtn.getStyleClass().add("btn-primary");
        AnimationUtil.addHoverScale(saveBtn);
        saveBtn.setOnAction(e -> {
            ConfigManager.setHost(hostField.getText().trim());
            ConfigManager.setPort(portField.getText().trim());
            ConfigManager.save();
            statusLabel.setText("✔ Server settings saved.");
            statusLabel.setStyle("-fx-text-fill: #3fb950; -fx-font-size: 12px;");
        });

        Label note = new Label(
                "Changes take effect after restarting the application.");
        note.getStyleClass().add("text-muted");
        note.setStyle("-fx-font-size: 11px;");

        GridPane grid = new GridPane();
        grid.setHgap(12); grid.setVgap(10);
        grid.getColumnConstraints().addAll(labelValueCols(120));
        grid.add(hostLabel,  0, 0); grid.add(hostField, 1, 0);
        grid.add(portLabel,  0, 1); grid.add(portField, 1, 1);
        grid.add(note,       1, 2);
        grid.add(statusLabel,1, 3);

        HBox btnRow = new HBox(10, testBtn, saveBtn);
        return new VBox(12, grid, btnRow);
    }

    private VBox buildEmailSection() {
        Label statusLabel = new Label("");
        statusLabel.setStyle("-fx-font-size: 12px;");

        TextField hostField = new TextField();
        hostField.setPromptText("e.g. smtp.zoho.in");
        hostField.setPrefWidth(280);

        NumberField portField = new NumberField();
        portField.setText("587");
        portField.setPrefWidth(100);

        TextField usernameField = new TextField();
        usernameField.setPromptText("SMTP login email");
        usernameField.setPrefWidth(280);

        PasswordField passwordField = new PasswordField();
        passwordField.setPromptText("Leave blank to keep current password / write to add/update password");
        passwordField.setPrefWidth(280);

        TextField fromNameField = new TextField("VaultDesk");
        fromNameField.setPrefWidth(280);

        TextField publicUrlField = new TextField();
        publicUrlField.setPromptText("e.g. http://192.168.1.50:2008");
        publicUrlField.setPrefWidth(280);

        CheckBox enabledBox = new CheckBox("Enable email sending");

        Button suggestBtn = new Button("Suggest this machine's LAN address");
        suggestBtn.getStyleClass().add("btn-link-blue");
        suggestBtn.setOnAction(e -> {
            try {
                String ip = java.net.InetAddress.getLocalHost().getHostAddress();
                publicUrlField.setText("http://" + ip + ":2008");
            } catch (Exception ex) {
                statusLabel.setText("Could not detect local IP.");
                statusLabel.setStyle("-fx-text-fill: #f85149; -fx-font-size: 12px;");
            }
        });

        try {
            HttpResponse<String> resp = ApiClient.get(ConfigManager.getBaseUrl() + "/api/email-settings");
            String body = resp.body();
            if (extractValue(body, "configured").equals("true") || body.contains("\"configured\":true")) {
                hostField.setText(extractValue(body, "smtpHost"));
                String port = extractValue(body, "smtpPort");
                if (!port.isEmpty()) portField.setText(port);
                usernameField.setText(extractValue(body, "username"));
                String fromName = extractValue(body, "fromName");
                if (!fromName.isEmpty()) fromNameField.setText(fromName);
                publicUrlField.setText(extractValue(body, "publicUrl"));
                enabledBox.setSelected(body.contains("\"enabled\":true"));
            }
        } catch (Exception ex) {
            statusLabel.setText("Could not load current email settings.");
            statusLabel.setStyle("-fx-text-fill: #d29922; -fx-font-size: 12px;");
        }

        Button saveBtn = new Button("Save Email Settings");
        saveBtn.getStyleClass().add("btn-primary");
        AnimationUtil.addHoverScale(saveBtn);
        saveBtn.setOnAction(e -> {
            try {
                String body = "{" +
                        "\"smtpHost\":\"" + escapeJson(hostField.getText().trim()) + "\"," +
                        "\"smtpPort\":" + portField.getIntValue() + "," +
                        "\"username\":\"" + escapeJson(usernameField.getText().trim()) + "\"," +
                        "\"password\":\"" + jsonEscape(passwordField.getText()) + "\"," +
                        "\"fromName\":\"" + escapeJson(fromNameField.getText().trim()) + "\"," +
                        "\"enabled\":" + enabledBox.isSelected() + "," +
                        "\"publicUrl\":\"" + escapeJson(publicUrlField.getText().trim()) + "\"" +
                        "}";
                HttpResponse<String> resp = ApiClient.put(ConfigManager.getBaseUrl() + "/api/email-settings", body);
                if (resp.statusCode() == 200) {
                    statusLabel.setText("✔ Email settings saved.");
                    statusLabel.setStyle("-fx-text-fill: #3fb950; -fx-font-size: 12px;");
                    passwordField.clear();
                } else {
                    statusLabel.setText("Error: " + resp.statusCode());
                    statusLabel.setStyle("-fx-text-fill: #f85149; -fx-font-size: 12px;");
                }
            } catch (Exception ex) {
                statusLabel.setText("Cannot connect: " + ex.getMessage());
                statusLabel.setStyle("-fx-text-fill: #f85149; -fx-font-size: 12px;");
            }
        });

        Label note = new Label(
                "Public URL is where reset-password links point — since this app runs on your " +
                        "company's private network only, use this machine's LAN address (e.g. http://192.168.x.x:2008), not localhost.");
        note.getStyleClass().add("text-muted");
        note.setStyle("-fx-font-size: 11px;");
        note.setWrapText(true);
        note.setMaxWidth(400);

        GridPane grid = new GridPane();
        grid.setHgap(12); grid.setVgap(10);
        grid.getColumnConstraints().addAll(labelValueCols(120));
        grid.add(new Label("SMTP Host:"), 0, 0);     grid.add(hostField, 1, 0);
        grid.add(new Label("SMTP Port:"), 0, 1);     grid.add(portField, 1, 1);
        grid.add(new Label("Username:"), 0, 2);      grid.add(usernameField, 1, 2);
        grid.add(new Label("Password:"), 0, 3);      grid.add(passwordField, 1, 3);
        grid.add(new Label("From Name:"), 0, 4);     grid.add(fromNameField, 1, 4);
        grid.add(new Label("Public URL:"), 0, 5);    grid.add(publicUrlField, 1, 5);
        grid.add(suggestBtn, 1, 6);
        grid.add(note, 1, 7);
        grid.add(enabledBox, 1, 8);
        grid.add(statusLabel, 1, 9);

        Button testBtn = new Button("✉ Send Test Mail");
        testBtn.getStyleClass().add("btn-export");
        AnimationUtil.addHoverScale(testBtn);
        testBtn.setOnAction(e -> {
            TextInputDialog ask = new TextInputDialog();
            ThemeManager.applyToDialog(ask);
            ask.setTitle("Send Test Mail");
            ask.setHeaderText("Sends a real test mail using the SAVED email settings.\nClick Save first if you just changed them.");
            ask.setContentText("Send to:");
            ask.showAndWait().ifPresent(addr -> {
                String to = addr.trim();
                if (!ValidationUtil.isValidEmail(to)) {
                    showAlert("Send Test Mail", "Please enter a valid email address.");
                    return;
                }
                testBtn.setDisable(true);
                javafx.concurrent.Task<HttpResponse<String>> task = new javafx.concurrent.Task<>() {
                    @Override
                    protected HttpResponse<String> call() throws Exception {
                        return ApiClient.post(ConfigManager.getBaseUrl() + "/api/email-settings/test",
                                "{\"to\":\"" + escapeJson(to) + "\"}");
                    }
                };
                task.setOnSucceeded(ev -> {
                    testBtn.setDisable(false);
                    HttpResponse<String> resp = task.getValue();
                    if (resp.statusCode() == 200) {
                        ToastUtil.success("Test mail sent to " + to);
                    } else {
                        String msg = extractValue(resp.body(), "message");
                        showAlert("Test mail failed", msg.isEmpty() ? "Server returned " + resp.statusCode() : msg);
                    }
                });
                task.setOnFailed(ev -> {
                    testBtn.setDisable(false);
                    showAlert("Test mail failed", "Cannot connect: " + task.getException().getMessage());
                });
                Thread t = new Thread(task);
                t.setDaemon(true);
                t.start();
            });
        });

        return new VBox(14, grid, new HBox(10, saveBtn, testBtn));
    }

    private int extractIntVal(String json, String key) {
        String search = "\"" + key + "\":";
        int start = json.indexOf(search);
        if (start == -1) return 0;
        start += search.length();
        int end = json.indexOf(",", start);
        if (end == -1) end = json.length();
        try { return Integer.parseInt(json.substring(start, end).trim().replace("}", "")); }
        catch (Exception e) { return 0; }
    }

    private VBox buildNotificationRulesSection() {
        VBox container = new VBox(10);
        Map<String, boolean[]> rules = new HashMap<>(); // eventKey -> [enabled, notifyReporter]
        try {
            HttpResponse<String> resp = ApiClient.get(ConfigManager.getBaseUrl() + "/api/notification-rules");
            if (resp.statusCode() != 200) {
                container.getChildren().add(new Label("Could not load notification rules (server returned " + resp.statusCode() + ")."));
                return container;
            }
            for (String obj : jsonObjects(resp.body())) {
                rules.put(extractValue(obj, "eventKey"), new boolean[]{
                        obj.contains("\"enabled\":true"),
                        obj.contains("\"notifyReporter\":true")});
            }
        } catch (Exception ex) {
            container.getChildren().add(new Label("Could not load notification rules: " + ex.getMessage()));
            return container;
        }

        for (Map.Entry<String, String> entry : RULE_LABELS.entrySet()) {
            String key = entry.getKey();
            boolean[] st = rules.getOrDefault(key,
                    new boolean[]{!key.equals("TICKET_COMMENT"), REPORTER_EVENTS.contains(key) || key.equals("TICKET_REMINDER")});
            container.getChildren().add(buildRuleRow(key, entry.getValue(), st[0], st[1]));
        }
        return container;
    }

    private HBox buildRuleRow(String eventKey, String label, boolean enabled, boolean notifyReporter) {
        Label title = new Label(label);
        title.setStyle("-fx-font-weight: bold; -fx-font-size: 13px;");
        title.setPrefWidth(250);
        title.setMinWidth(250);

        CheckBox enabledBox = new CheckBox("Send this email");
        enabledBox.setSelected(enabled);

        boolean reporterOnly = eventKey.equals("TICKET_REMINDER");
        CheckBox reporterBox = null;
        Node reporterNode;
        if (reporterOnly) {
            Label l = new Label("Only the reporter receives this");
            l.getStyleClass().add("text-muted");
            reporterNode = l;
        } else if (REPORTER_EVENTS.contains(eventKey)) {
            reporterBox = new CheckBox(eventKey.equals("PASSWORD_RESET_COMPLETED")
                    ? "Notify the account owner" : "Notify the reporter");
            reporterBox.setSelected(notifyReporter);
            reporterNode = reporterBox;
        } else {
            Label l = new Label("People only (choose below)");
            l.getStyleClass().add("text-muted");
            reporterNode = l;
        }
        reporterNode.setStyle(reporterNode.getStyle() + "-fx-min-width: 200;");

        final CheckBox reporterBoxFinal = reporterBox;
        Button saveBtn = new Button("Save");
        saveBtn.getStyleClass().add("btn-primary");
        AnimationUtil.addHoverScale(saveBtn);
        saveBtn.setOnAction(e -> {
            boolean reporter = reporterOnly || (reporterBoxFinal != null && reporterBoxFinal.isSelected());
            String json = "{\"enabled\":" + enabledBox.isSelected() + ",\"notifyReporter\":" + reporter + "}";
            try {
                HttpResponse<String> resp = ApiClient.put(
                        ConfigManager.getBaseUrl() + "/api/notification-rules/" + eventKey, json);
                if (resp.statusCode() == 200) {
                    ToastUtil.success("Saved: " + label);
                } else {
                    showAlert("Error", "Server returned " + resp.statusCode() + ":\n" + resp.body());
                }
            } catch (Exception ex) {
                showAlert("Error", "Cannot connect: " + ex.getMessage());
            }
        });

        HBox row = new HBox(16, title, enabledBox, reporterNode, saveBtn);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("surface-card");
        row.setStyle("-fx-padding: 10 14; -fx-background-radius: 8;");
        return row;
    }


    private String extractInt(String json, String key) {
        String search = "\"" + key + "\":";
        int start = json.indexOf(search);
        if (start == -1) return "0";
        start += search.length();
        int end = json.indexOf(",", start);
        if (end == -1) end = json.indexOf("}", start);
        if (end == -1) end = json.length();
        return json.substring(start, end).trim();
    }

    private String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "'");
    }

    /** Real JSON-string escaping — preserves the exact characters (used for passwords, where substituting quotes would silently change the actual value being sent). */
    private String jsonEscape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    // ═════════════════════════════════════════════════════
    //  WHO GETS MAIL — users straight from the users table
    // ═════════════════════════════════════════════════════

    /** Splits a JSON array of flat objects into their inner text. Returns an empty list for anything that is not an array. */
    private List<String> jsonObjects(String body) {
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

    private VBox buildPeopleSection() {
        // row = [id, fullName, username, role, email, emailOk("1"/"0"), prefCount]
        TableView<String[]> table = new TableView<>();
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        table.setPrefHeight(280);

        TableColumn<String[], String> nameCol = new TableColumn<>("Name");
        nameCol.setCellValueFactory(d -> new SimpleStringProperty(
                d.getValue()[1].isEmpty() ? d.getValue()[2] : d.getValue()[1]));

        TableColumn<String[], String> userCol = new TableColumn<>("Username");
        userCol.setCellValueFactory(d -> new SimpleStringProperty(d.getValue()[2]));

        TableColumn<String[], String> roleCol = new TableColumn<>("Role");
        roleCol.setCellValueFactory(d -> new SimpleStringProperty(d.getValue()[3]));

        TableColumn<String[], String> emailCol = new TableColumn<>("Email");
        emailCol.setCellValueFactory(d -> {
            String[] r = d.getValue();
            if (r[4].isEmpty()) return new SimpleStringProperty("— no email —");
            return new SimpleStringProperty("1".equals(r[5]) ? r[4] : r[4] + "  (invalid)");
        });
        emailCol.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) { setText(null); setStyle(""); return; }
                setText(item);
                setStyle(item.startsWith("—") || item.endsWith("(invalid)")
                        ? "-fx-text-fill: #f85149; -fx-font-weight: bold;" : "");
            }
        });

        TableColumn<String[], String> eventsCol = new TableColumn<>("Mail Events");
        eventsCol.setCellValueFactory(d -> {
            int n = 0;
            try { n = Integer.parseInt(d.getValue()[6].trim()); } catch (Exception ignored) {}
            return new SimpleStringProperty(n == 0 ? "None" : n + (n == 1 ? " event" : " events"));
        });
        eventsCol.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) { setText(null); setStyle(""); return; }
                setText(item);
                setStyle("None".equals(item) ? "-fx-text-fill: #8b949e;" : "-fx-text-fill: #3fb950; -fx-font-weight: bold;");
            }
        });

        table.getColumns().addAll(nameCol, userCol, roleCol, emailCol, eventsCol);

        table.setRowFactory(tv -> {
            TableRow<String[]> row = new TableRow<>();
            ContextMenu menu = new ContextMenu();
            MenuItem editItem = new MenuItem("✉ Edit Mail Events");
            editItem.setOnAction(e -> showMailEventsDialog(row.getItem(), table));
            MenuItem clearItem = new MenuItem("🚫 Remove All Mail Events");
            clearItem.setOnAction(e -> clearMailEvents(row.getItem(), table));
            MenuItem refreshItem = new MenuItem("↻ Refresh");
            refreshItem.setOnAction(e -> loadPeople(table));
            menu.getItems().addAll(editItem, clearItem, new SeparatorMenuItem(), refreshItem);
            row.contextMenuProperty().bind(
                    javafx.beans.binding.Bindings.when(row.emptyProperty())
                            .then((ContextMenu) null)
                            .otherwise(menu));
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) showMailEventsDialog(row.getItem(), table);
            });
            return row;
        });

        ContextMenu tableMenu = new ContextMenu();
        MenuItem refreshAll = new MenuItem("↻ Refresh");
        refreshAll.setOnAction(e -> loadPeople(table));
        tableMenu.getItems().add(refreshAll);
        table.setContextMenu(tableMenu);

        Label hint = new Label("Right-click a person (or double-click) to choose their mail events. " +
                "To change someone's email address, edit the user in Users.");
        hint.getStyleClass().add("text-muted");
        hint.setStyle("-fx-font-size: 11px;");
        hint.setWrapText(true);

        loadPeople(table);

        VBox wrapper = new VBox(table);
        wrapper.getStyleClass().add("table-wrapper");
        VBox.setVgrow(table, Priority.ALWAYS);
        return new VBox(8, hint, wrapper);
    }

    private void loadPeople(TableView<String[]> table) {
        table.getItems().clear();
        try {
            HttpResponse<String> resp = ApiClient.get(ConfigManager.getBaseUrl() + "/api/mail-prefs/users");
            if (resp.statusCode() == 403) {
                table.setPlaceholder(new Label("Only administrators can manage who receives mail."));
                return;
            }
            if (resp.statusCode() != 200) {
                table.setPlaceholder(new Label("Could not load users (server returned " + resp.statusCode() + ")."));
                return;
            }
            for (String obj : jsonObjects(resp.body())) {
                table.getItems().add(new String[]{
                        extractValue(obj, "id"),
                        extractValue(obj, "fullName"),
                        extractValue(obj, "username"),
                        extractValue(obj, "role"),
                        extractValue(obj, "email"),
                        obj.contains("\"emailOk\":true") ? "1" : "0",
                        extractValue(obj, "prefCount")
                });
            }
            if (table.getItems().isEmpty()) table.setPlaceholder(new Label("No active users."));
        } catch (Exception ex) {
            table.setPlaceholder(new Label("Could not load users: " + ex.getMessage()));
        }
    }

    private void clearMailEvents(String[] person, TableView<String[]> table) {
        if (person == null) return;
        String display = person[1].isEmpty() ? person[2] : person[1];
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        ThemeManager.applyToDialog(confirm);
        confirm.setTitle("Remove Mail Events");
        confirm.setHeaderText(null);
        confirm.setContentText("Remove all mail events for " + display + "?\nThey will stop receiving VaultDesk emails.");
        confirm.showAndWait().ifPresent(btn -> {
            if (btn != ButtonType.OK) return;
            try {
                HttpResponse<String> resp = ApiClient.put(
                        ConfigManager.getBaseUrl() + "/api/mail-prefs/users/" + person[0], "{\"prefs\":{}}");
                if (resp.statusCode() == 200) {
                    ToastUtil.success("Mail events removed for " + display);
                    loadPeople(table);
                } else {
                    showAlert("Error", "Server returned " + resp.statusCode() + ":\n" + resp.body());
                }
            } catch (Exception ex) {
                showAlert("Error", "Cannot connect: " + ex.getMessage());
            }
        });
    }

    private void showMailEventsDialog(String[] person, TableView<String[]> peopleTable) {
        if (person == null) return;
        MailEventsDialog.show(Integer.parseInt(person[0].trim()), () -> loadPeople(peopleTable));
    }

    // ── Appearance section ────────────────────────────────
    private VBox buildAppearanceSection() {

        Label themeLabel = new Label("Theme");
        themeLabel.getStyleClass().add("login-label");

        ToggleGroup themeGroup = new ToggleGroup();
        RadioButton darkBtn  = new RadioButton("Dark Mode");
        RadioButton lightBtn = new RadioButton("Light Mode");
        darkBtn.setToggleGroup(themeGroup);
        lightBtn.setToggleGroup(themeGroup);

        if (ThemeManager.getCurrent() == ThemeManager.Theme.DARK)
            darkBtn.setSelected(true);
        else
            lightBtn.setSelected(true);

        Label themeStatus = new Label("");
        themeStatus.setStyle("-fx-font-size: 12px;");

        themeGroup.selectedToggleProperty().addListener((obs, ov, nv) -> {
            if (nv == darkBtn) {
                if (ThemeManager.getCurrent() != ThemeManager.Theme.DARK) {
                    ThemeManager.toggle();
                    applyThemeToAll();
                    themeStatus.setText("✔ Dark mode applied.");
                    themeStatus.setStyle(
                            "-fx-text-fill: #3fb950; -fx-font-size: 12px;");
                }
            } else {
                if (ThemeManager.getCurrent() != ThemeManager.Theme.LIGHT) {
                    ThemeManager.toggle();
                    applyThemeToAll();
                    themeStatus.setText("✔ Light mode applied.");
                    themeStatus.setStyle(
                            "-fx-text-fill: #3fb950; -fx-font-size: 12px;");
                }
            }
        });

        Label fontLabel = new Label("Font Size");
        fontLabel.getStyleClass().add("login-label");

        ComboBox<String> fontBox = new ComboBox<>();
        fontBox.getItems().addAll("Small (12px)", "Medium (13px)", "Large (15px)");
        fontBox.setValue(prefs.get("font.size", "Medium (13px)"));
        fontBox.setPrefWidth(200);

        Button saveFontBtn = new Button("Apply Font Size");
        saveFontBtn.getStyleClass().add("btn-primary");
        AnimationUtil.addHoverScale(saveFontBtn);
        saveFontBtn.setOnAction(e -> {
            prefs.put("font.size", fontBox.getValue());
            String size = fontBox.getValue().contains("12") ? "12px"
                    : fontBox.getValue().contains("15") ? "15px" : "13px";

            javafx.stage.Stage stage =
                    (javafx.stage.Stage) javafx.stage.Window.getWindows()
                            .stream()
                            .filter(w -> w instanceof javafx.stage.Stage)
                            .findFirst().orElse(null);
            if (stage != null && stage.getScene() != null) {
                stage.getScene().getRoot().setStyle(
                        "-fx-font-size: " + size + ";");
            }
            themeStatus.setText("✔ Font size applied: " + size);
            themeStatus.setStyle(
                    "-fx-text-fill: #3fb950; -fx-font-size: 12px;");
        });

        HBox themeRow = new HBox(16, darkBtn, lightBtn);
        themeRow.setAlignment(Pos.CENTER_LEFT);

        GridPane grid = new GridPane();
        grid.setHgap(12); grid.setVgap(10);
        grid.getColumnConstraints().addAll(labelValueCols(100));
        grid.add(themeLabel, 0, 0); grid.add(themeRow,   1, 0);
        grid.add(fontLabel,  0, 1); grid.add(fontBox,    1, 1);
        grid.add(themeStatus,1, 2);

        return new VBox(12, grid, saveFontBtn);
    }

    // ── Password section ──────────────────────────────────
    private VBox buildPasswordSection() {

        Label currentLabel = new Label("Current Password");
        currentLabel.getStyleClass().add("login-label");
        PasswordField currentField = new PasswordField();
        currentField.setPromptText("Enter current password");
        currentField.setPrefWidth(280);

        Label newLabel = new Label("New Password");
        newLabel.getStyleClass().add("login-label");
        PasswordField newField = new PasswordField();
        newField.setPromptText("Minimum 6 characters");
        newField.setPrefWidth(280);

        Label confirmLabel = new Label("Confirm New Password");
        confirmLabel.getStyleClass().add("login-label");
        PasswordField confirmField = new PasswordField();
        confirmField.setPromptText("Re-enter new password");
        confirmField.setPrefWidth(280);

        Label statusLabel = new Label("");
        statusLabel.setStyle("-fx-font-size: 12px;");

        Button changeBtn = new Button("Change Password");
        changeBtn.getStyleClass().add("btn-warning");
        AnimationUtil.addHoverScale(changeBtn);
        changeBtn.setOnAction(e -> {
            String current = currentField.getText();
            String newPwd  = newField.getText();
            String confirm = confirmField.getText();

            if (current.isEmpty() || newPwd.isEmpty()) {
                statusLabel.setText("All fields are required.");
                statusLabel.setStyle(
                        "-fx-text-fill: #f85149; -fx-font-size: 12px;");
                return;
            }
            if (newPwd.length() < 6) {
                statusLabel.setText("New password must be at least 6 characters.");
                statusLabel.setStyle(
                        "-fx-text-fill: #f85149; -fx-font-size: 12px;");
                return;
            }
            if (!newPwd.equals(confirm)) {
                statusLabel.setText("Passwords do not match.");
                statusLabel.setStyle(
                        "-fx-text-fill: #f85149; -fx-font-size: 12px;");
                return;
            }

            try {
                int userId = SessionManager.get().getUserId();
                String body = "{" +
                        "\"currentPassword\":\"" + jsonEscape(current) + "\"," +
                        "\"newPassword\":\"" + jsonEscape(newPwd) + "\"" +
                        "}";
                HttpResponse<String> resp = ApiClient.put(
                        ConfigManager.getBaseUrl() + "/api/users/" + userId + "/password", body);
                if (resp.statusCode() == 200) {
                    statusLabel.setText("✔ Password changed successfully.");
                    statusLabel.setStyle(
                            "-fx-text-fill: #3fb950; -fx-font-size: 12px;");
                    currentField.clear();
                    newField.clear();
                    confirmField.clear();
                } else if (resp.statusCode() == 401) {
                    statusLabel.setText("✘ Current password is incorrect.");
                    statusLabel.setStyle(
                            "-fx-text-fill: #f85149; -fx-font-size: 12px;");
                } else {
                    statusLabel.setText("Error: " + resp.statusCode());
                    statusLabel.setStyle(
                            "-fx-text-fill: #f85149; -fx-font-size: 12px;");
                }
            } catch (Exception ex) {
                statusLabel.setText("Cannot connect: " + ex.getMessage());
                statusLabel.setStyle(
                        "-fx-text-fill: #f85149; -fx-font-size: 12px;");
            }
        });

        GridPane grid = new GridPane();
        grid.setHgap(12); grid.setVgap(10);
        grid.getColumnConstraints().addAll(labelValueCols(160));
        grid.add(currentLabel, 0, 0); grid.add(currentField, 1, 0);
        grid.add(newLabel,     0, 1); grid.add(newField,     1, 1);
        grid.add(confirmLabel, 0, 2); grid.add(confirmField, 1, 2);
        grid.add(statusLabel,  1, 3);

        return new VBox(12, grid, changeBtn);
    }

    // ── Data section ──────────────────────────────────────
    private VBox buildDataSection() {

        Label infoLabel = new Label(
                "Use the Import CSV buttons in Employees and Departments views to bulk import data.\n" +
                        "Use the Export buttons in each screen to download Excel files.\n" +
                        "(Assets import/export is on hold pending final field list.)");
        infoLabel.getStyleClass().add("text-muted");
        infoLabel.setStyle("-fx-font-size: 12px;");
        infoLabel.setWrapText(true);

        Label formatTitle = new Label("CSV Format Reference");
        formatTitle.setStyle("-fx-font-weight: bold; -fx-font-size: 13px;");

        TextArea formatArea = new TextArea(
                "EMPLOYEES (8 columns):\n" +
                        "name, empCode, departmentId, designation,\n" +
                        "email, phone, joinDate (dd-MM-yyyy), notes\n\n" +
                        "DEPARTMENTS (2 columns):\n" +
                        "name, location\n\n" +
                        "VENDORS (7 columns):\n" +
                        "name, contactPerson, phone, email,\n" +
                        "category, address, notes\n\n" +
                        "LICENSES (9 columns):\n" +
                        "softwareName, licenseType, licenseKey,\n" +
                        "seatsTotal, vendor, purchaseDate (dd-MM-yyyy),\n" +
                        "expiryDate (dd-MM-yyyy), cost, notes\n\n" +
                        "CONSUMABLES (8 columns):\n" +
                        "name, category, compatibleModels,\n" +
                        "quantityInStock, reorderLevel, unit,\n" +
                        "unitCost, storageLocation\n\n" +
                        "NOTES:\n" +
                        "- First row is header (skipped)\n" +
                        "- Wrap values containing commas in double quotes\n" +
                        "- Dates must be dd-MM-yyyy format (e.g. 18-07-2026)\n" +
                        "- IDs must match existing records in the database\n\n" +
                        "ASSETS: format not finalized yet — Assets import/export is currently on hold."
        );
        formatArea.setEditable(false);
        formatArea.setWrapText(false);
        formatArea.setPrefRowCount(16);
        formatArea.setPrefHeight(340);
        formatArea.setMinHeight(340);
        formatArea.setStyle(
                "-fx-font-family: monospace; -fx-font-size: 12px;");

        return new VBox(12, infoLabel, formatTitle, formatArea);
    }

    // ── About section ─────────────────────────────────────
    private VBox buildAboutSection() {

        Label appName = new Label("VaultDesk Admin");
        appName.setStyle("-fx-font-size: 18px; -fx-font-weight: bold;");

        Label version = new Label("Version 1.0.0  —  Phase 10e");
        version.getStyleClass().add("text-muted");
        version.setStyle("-fx-font-size: 12px;");

        Label desc = new Label(
                "IT Helpdesk & Asset Management Platform\n" +
                        "Built for Saurashtra Cement Ltd IT Department\n" +
                        "Developed by Viral Sangecha");
        desc.setStyle("-fx-font-size: 13px;");
        desc.setWrapText(true);

        Separator sep = new Separator();

        Label techTitle = new Label("Technology Stack");
        techTitle.getStyleClass().add("text-muted");
        techTitle.setStyle("-fx-font-size: 11px; -fx-font-weight: bold;");

        Label tech = new Label(
                "Backend  :  Java 21  •  Spring Boot 3.5  •  SQLite\n" +
                        "Frontend :  JavaFX 21  •  AtlantaFX PrimerDark\n" +
                        "Reports  :  Apache POI 5.2.3\n" +
                        "Styling  :  Custom CSS + Light/Dark theme");
        tech.getStyleClass().add("text-muted");
        tech.setStyle("-fx-font-size: 12px; -fx-font-family: monospace;");

        Separator sep2 = new Separator();

        Label loggedIn = new Label(
                "Logged in as: " + SessionManager.get().getFullName()
                        + "  |  Role: " + SessionManager.get().getRole()
                        + "  |  User ID: " + SessionManager.get().getUserId());
        loggedIn.getStyleClass().add("breadcrumb-current");
        loggedIn.setStyle("-fx-font-size: 11px;");

        return new VBox(10,
                appName, version, desc, sep,
                techTitle, tech, sep2, loggedIn);
    }

    private VBox buildMaintenanceSection() {
        Label warningLabel = new Label(
                "⚠ Stop/Resume only work when this Admin app is running on the actual VaultDesk server machine.");
        warningLabel.setStyle("-fx-text-fill: #d29922; -fx-font-size: 11px; -fx-font-weight: bold;");
        warningLabel.setWrapText(true);

        // ── Advance warning (banner shown to everyone, server stays up) ──
        Label scheduleLabel = new Label("Schedule advance warning:");
        scheduleLabel.getStyleClass().add("login-label");
        NumberField minutesField = new NumberField();
        minutesField.setPromptText("Minutes from now, e.g. 10");
        TextField messageField = new TextField("Scheduled maintenance is starting soon. Please save your work.");
        messageField.setPrefWidth(320);

        Label statusLabel = new Label("");
        statusLabel.setStyle("-fx-font-size: 12px;");

        Button scheduleBtn = new Button("Schedule Warning");
        scheduleBtn.getStyleClass().add("btn-primary");
        AnimationUtil.addHoverScale(scheduleBtn);
        scheduleBtn.setOnAction(e -> {
            try {
                int mins = minutesField.getIntValue();
                String scheduledAt = java.time.LocalDateTime.now().plusMinutes(mins).toString();
                String body = "{\"scheduledAt\":\"" + scheduledAt + "\",\"message\":\""
                        + messageField.getText().replace("\"", "'") + "\"}";
                HttpResponse<String> resp = ApiClient.put(ConfigManager.getBaseUrl() + "/api/system-status/schedule", body);
                statusLabel.setText(resp.statusCode() == 200
                        ? "✔ Warning scheduled — banner will show for everyone." : "Error: " + resp.statusCode());
                statusLabel.setStyle("-fx-text-fill: " + (resp.statusCode() == 200 ? "#3fb950" : "#f85149") + "; -fx-font-size: 12px;");
            } catch (Exception ex) {
                statusLabel.setText("Cannot connect: " + ex.getMessage());
                statusLabel.setStyle("-fx-text-fill: #f85149; -fx-font-size: 12px;");
            }
        });

        Button cancelBtn = new Button("Cancel Warning");
        cancelBtn.getStyleClass().add("btn-link-red");
        cancelBtn.setOnAction(e -> {
            try {
                ApiClient.delete(ConfigManager.getBaseUrl() + "/api/system-status/schedule");
                statusLabel.setText("✔ Warning cancelled.");
                statusLabel.setStyle("-fx-text-fill: #3fb950; -fx-font-size: 12px;");
            } catch (Exception ex) {
                showAlert("Error", ex.getMessage());
            }
        });

        // ── Actual stop / resume (real OS action, this machine only) ──
        Button stopBtn = new Button("🛑 Start Maintenance Now (Stop Server)");
        stopBtn.getStyleClass().add("btn-danger");
        AnimationUtil.addHoverScale(stopBtn);
        stopBtn.setOnAction(e -> {
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
            ThemeManager.applyToDialog(confirm);
            confirm.setContentText("This will stop the real VaultDesk server for everyone right now. Continue?");
            confirm.showAndWait().ifPresent(btn -> {
                if (btn == ButtonType.OK) {
                    stopBtn.setDisable(true);
                    statusLabel.setText("Working — stopping server, please wait...");
                    statusLabel.setStyle("-fx-text-fill: #d29922; -fx-font-size: 12px;");
                    MaintenanceControlUtil.startMaintenance(
                            () -> javafx.application.Platform.runLater(() -> {
                                statusLabel.setText("✔ Maintenance started — server is stopped.");
                                statusLabel.setStyle("-fx-text-fill: #d29922; -fx-font-size: 12px;");
                                stopBtn.setDisable(false);
                            }),
                            err -> javafx.application.Platform.runLater(() -> {
                                stopBtn.setDisable(false);
                                showAlert("Error", "Could not start maintenance: " + err);
                            })
                    );
                }
            });
        });
        Button resumeBtn = new Button("✔ Resume Server");
        resumeBtn.getStyleClass().add("btn-primary");
        AnimationUtil.addHoverScale(resumeBtn);
        resumeBtn.setOnAction(e -> {
            resumeBtn.setDisable(true);
            statusLabel.setText("Working — resuming server, please wait...");
            statusLabel.setStyle("-fx-text-fill: #d29922; -fx-font-size: 12px;");
            MaintenanceControlUtil.resumeServer(
                    () -> javafx.application.Platform.runLater(() -> {
                        statusLabel.setText("✔ Server resumed successfully.");
                        statusLabel.setStyle("-fx-text-fill: #3fb950; -fx-font-size: 12px;");
                        resumeBtn.setDisable(false);
                    }),
                    err -> javafx.application.Platform.runLater(() -> {
                        resumeBtn.setDisable(false);
                        showAlert("Error", "Could not resume: " + err);
                    })
            );
        });

        GridPane grid = new GridPane();
        grid.setHgap(12); grid.setVgap(10);
        grid.getColumnConstraints().addAll(labelValueCols(160));
        grid.add(scheduleLabel, 0, 0);   grid.add(minutesField, 1, 0);
        grid.add(new Label("Message:"), 0, 1); grid.add(messageField, 1, 1);

        HBox scheduleBtns = new HBox(10, scheduleBtn, cancelBtn);
        HBox controlBtns = new HBox(10, stopBtn, resumeBtn);

        return new VBox(12, warningLabel, grid, scheduleBtns, new Separator(), controlBtns, statusLabel);
    }

    private VBox buildBackupSection() {
        Label infoLabel = new Label("Loading database info...");
        infoLabel.getStyleClass().add("text-muted");
        infoLabel.setStyle("-fx-font-size: 12px;");

        Label statusLabel = new Label("");
        statusLabel.setStyle("-fx-font-size: 12px;");

        try {
            HttpResponse<String> resp = ApiClient.get(ConfigManager.getBaseUrl() + "/api/backup/info");
            if (resp.statusCode() == 200) {
                String body = resp.body();
                String size = extractValue(body, "sizeKb");
                String modified = extractValue(body, "lastModified");
                infoLabel.setText(
                        "Database size: " + size + " KB" +
                                "  •  Last modified: " + modified);
            }
        } catch (Exception ex) {
            infoLabel.setText("Could not load database info.");
        }

        Button backupBtn = new Button("⬇  Download Backup");
        backupBtn.getStyleClass().add("btn-primary");
        AnimationUtil.addHoverScale(backupBtn);

        backupBtn.setOnAction(e -> {
            LoadingUtil.setButtonLoading(backupBtn, "Downloading...");
            Thread t = new Thread(() -> {
                try {
                    HttpResponse<byte[]> resp = ApiClient.getBytes(ConfigManager.getBaseUrl() + "/api/backup/download");

                    if (resp.statusCode() == 200) {
                        String home = System.getProperty("user.home");
                        String timestamp = java.time.LocalDateTime
                                .now().format(java.time.format
                                        .DateTimeFormatter.ofPattern(
                                                "yyyyMMdd_HHmmss"));
                        java.io.File out = new java.io.File(
                                home + "\\Downloads\\vaultdesk_backup_"
                                        + timestamp + ".db");
                        java.nio.file.Files.write(
                                out.toPath(), resp.body());

                        javafx.application.Platform.runLater(() -> {
                            statusLabel.setText(
                                    "✔ Backup saved to Downloads: "
                                            + out.getName());
                            statusLabel.setStyle(
                                    "-fx-text-fill: #3fb950;" +
                                            "-fx-font-size: 12px;");
                            LoadingUtil.resetButton(
                                    backupBtn, "⬇  Download Backup");
                        });
                    } else {
                        javafx.application.Platform.runLater(() -> {
                            statusLabel.setText(
                                    "✘ Backup failed: "
                                            + resp.statusCode());
                            statusLabel.setStyle(
                                    "-fx-text-fill: #f85149;" +
                                            "-fx-font-size: 12px;");
                            LoadingUtil.resetButton(
                                    backupBtn, "⬇  Download Backup");
                        });
                    }
                } catch (Exception ex) {
                    javafx.application.Platform.runLater(() -> {
                        statusLabel.setText(
                                "✘ Error: " + ex.getMessage());
                        statusLabel.setStyle(
                                "-fx-text-fill: #f85149;" +
                                        "-fx-font-size: 12px;");
                        LoadingUtil.resetButton(
                                backupBtn, "⬇  Download Backup");
                    });
                }
            });
            t.setDaemon(true);
            t.start();
        });

        Label noteLabel = new Label(
                "Backup is saved to your Downloads folder.\n" +
                        "Keep backups regularly — recommended weekly.");
        noteLabel.getStyleClass().add("text-muted");
        noteLabel.setStyle("-fx-font-size: 11px;");
        noteLabel.setWrapText(true);

        return new VBox(10, infoLabel, backupBtn,
                statusLabel, noteLabel);
    }

    private String extractValue(String json, String key) {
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
        return json.substring(start, json.indexOf("\"", start));
    }

    private VBox sectionCard(String heading, VBox content) {
        Label headLabel = new Label(heading);
        headLabel.getStyleClass().add("section-title");

        Separator sep = new Separator();

        VBox card = new VBox(12, headLabel, sep, content);
        card.getStyleClass().add("settings-card");
        return card;
    }
    private void showAlert(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        ThemeManager.applyToDialog(alert);
        alert.showAndWait();
    }

    private void applyThemeToAll() {
        javafx.stage.Stage stage =
                (javafx.stage.Stage) javafx.stage.Window.getWindows()
                        .stream()
                        .filter(w -> w instanceof javafx.stage.Stage)
                        .findFirst().orElse(null);
        if (stage != null && stage.getScene() != null)
            ThemeManager.apply(stage.getScene());
    }
}