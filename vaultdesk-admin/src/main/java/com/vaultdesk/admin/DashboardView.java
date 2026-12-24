package com.vaultdesk.admin;

import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;

import java.net.http.HttpResponse;


public class DashboardView {

    private javafx.animation.Timeline sessionTimer;
    private long lastActivityTime = System.currentTimeMillis();
    private static final long TIMEOUT_MS = 30 * 60 * 1000;
    private javafx.animation.Timeline permissionPoller;

    private String fullName;
    private String role;
    private Button activeBtn = null;
    private VBox contentArea;
    private String currentView = "dashboard";

    private Button btnAssets;
    private Button btnTickets;
    private Button btnLicenses;
    private Button btnEmployees;
    private Button btnDashboard;

    private AssetView currentAssetView       = null;
    private TicketView currentTicketView     = null;
    private EmployeeView currentEmployeeView = null;

    private TextField searchField;
    private Runnable sidebarRebuild;
    private String menuSignature = "";

    public DashboardView(String fullName, String role) {
        this.fullName = fullName;
        this.role     = role;
    }

    public Scene getScene(Stage stage) {

        // ── Sidebar header ────────────────────────────────
        Label sideTitle = new Label("VaultDesk");
        sideTitle.getStyleClass().add("sidebar-title");
        Label sideSub = new Label("IT Management");
        sideSub.getStyleClass().add("sidebar-subtitle");
        Label versionLabel = new Label(
                "v" + VersionChecker.getCurrentVersion());
        versionLabel.setStyle(
                "-fx-text-fill: #484f58; -fx-font-size: 10px;");
        VBox sideHeader = new VBox(2, sideTitle, sideSub, versionLabel);
        sideHeader.getStyleClass().add("sidebar-header");

        // ── User card ─────────────────────────────────────
        Label nameLabel = new Label(fullName);
        nameLabel.getStyleClass().add("sidebar-user-name");
        Label roleLabel = new Label(role);
        roleLabel.getStyleClass().add("sidebar-user-role");
        VBox userCard = new VBox(3, nameLabel, roleLabel);
        userCard.getStyleClass().add("sidebar-user-card");

        // ── Nav buttons ───────────────────────────────────
        btnDashboard         = sidebarBtn("⊞  Dashboard");
        Button btnTickets2   = sidebarBtn("✉  Tickets");
        btnTickets           = btnTickets2;
        Button btnAssets2    = sidebarBtn("▣  Assets");
        btnAssets            = btnAssets2;
        Button btnEmployees2 = sidebarBtn("👤  Employees");
        btnEmployees         = btnEmployees2;
        Button btnDepartments = sidebarBtn("🏢  Departments");
        btnLicenses          = sidebarBtn("🔑  Licenses");
        Button btnConsumables = sidebarBtn("📦  Consumables");
        Button btnUsageLog = sidebarBtn("📋  Usage Log");
        Button btnMaintenance = sidebarBtn("🔧  Maintenance");
        Button btnVendors     = sidebarBtn("🤝  Vendors");
        Button btnUsers       = sidebarBtn("👥  Users");
        Button btnSettings    = sidebarBtn("⚙  Settings");
        Button btnSupport     = sidebarBtn("？  Support");
        Button btnTheme       = sidebarBtn("☀  Light Mode");
        Button btnLogout = new Button("→  Logout");
        btnLogout.getStyleClass().add("sidebar-logout");


        // ── Sidebar ───────────────────────────────────────────
        VBox sidebar = new VBox();
        sidebar.getStyleClass().add("sidebar");

        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);

        // Built from the user's current rights. Runs at login and again whenever the rights change.
        sidebarRebuild = () -> {
            sidebar.getChildren().setAll(sideHeader, userCard, btnDashboard);

            if (PermissionManager.canViewAllTickets()
                    || PermissionManager.canViewAssignedTickets())
                sidebar.getChildren().add(btnTickets);

            if (PermissionManager.canViewAllAssets()
                    || PermissionManager.has("VIEW_DEPT_ASSETS"))
                sidebar.getChildren().add(btnAssets);

            if (PermissionManager.canViewEmployees())
                sidebar.getChildren().add(btnEmployees);

            if (PermissionManager.canViewDepartments())
                sidebar.getChildren().add(btnDepartments);

            if (PermissionManager.canViewLicenses())
                sidebar.getChildren().add(btnLicenses);

            if (PermissionManager.canViewConsumables()) {
                sidebar.getChildren().add(btnConsumables);
                sidebar.getChildren().add(btnUsageLog);
            }

            if (PermissionManager.canViewMaintenance())
                sidebar.getChildren().add(btnMaintenance);

            if (PermissionManager.canViewVendors())
                sidebar.getChildren().add(btnVendors);

            if (PermissionManager.canManageUsers())
                sidebar.getChildren().add(btnUsers);

            sidebar.getChildren().add(spacer);

            if (PermissionManager.canManageSettings())
                sidebar.getChildren().addAll(btnSettings, btnSupport);

            sidebar.getChildren().addAll(btnTheme, btnLogout);
        };
        sidebarRebuild.run();
        menuSignature = menuSig();

        // ── Top bar ───────────────────────────────────────
        searchField = new TextField();
        searchField.setPromptText(
                "Search assets, tickets, or employees...");
        HBox searchBarBox = UIComponents.searchBar(searchField);
        HBox.setHgrow(searchBarBox, Priority.ALWAYS);

        NotificationBell bell = new NotificationBell();
        StackPane bellView = bell.getView();

        HBox topBar = new HBox(searchBarBox, bellView);
        topBar.getStyleClass().add("top-bar");
        topBar.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(searchField, Priority.ALWAYS);

        stage.setOnCloseRequest(e -> bell.stopPolling());
        if (permissionPoller != null) permissionPoller.stop();

        // ── Search listener ───────────────────────────────
        searchField.textProperty().addListener((obs, oldVal, newVal) -> {
            String keyword = newVal.trim().toLowerCase();
            switch (currentView) {
                case "assets"    -> searchField.setPromptText(
                        "🔍  Search by name, tag, category, brand...");
                case "tickets"   -> searchField.setPromptText(
                        "🔍  Search by title, ticket no, status...");
                case "employees" -> searchField.setPromptText(
                        "🔍  Search by name, code, email...");
                default          -> searchField.setPromptText(
                        "🔍  Go to Assets, Tickets or Employees to search");
            }
            switch (currentView) {
                case "assets" -> {
                    if (currentAssetView != null)
                        currentAssetView.search(keyword);
                }
                case "tickets" -> {
                    if (currentTicketView != null)
                        currentTicketView.search(keyword);
                }
                case "employees" -> {
                    if (currentEmployeeView != null)
                        currentEmployeeView.search(keyword);
                }
            }
        });

        // ── Content area ──────────────────────────────────
        contentArea = new VBox(10);
        contentArea.getStyleClass().add("content-area");

        ScrollPane scrollPane = new ScrollPane(contentArea);
        scrollPane.setFitToWidth(true);
        scrollPane.setFitToHeight(true);
        scrollPane.getStyleClass().add("content-scroll");
        scrollPane.setStyle(
                "-fx-background-color: #0d1117; -fx-background: #0d1117;");
        HBox.setHgrow(scrollPane, Priority.ALWAYS);

        VBox rightSide = new VBox(topBar, scrollPane);
        VBox.setVgrow(scrollPane, Priority.ALWAYS);

        HBox mainLayout = new HBox(sidebar, rightSide);
        HBox.setHgrow(rightSide, Priority.ALWAYS);

        // ── Default view ──────────────────────────────────
        setActive(btnDashboard);
        if (!PermissionManager.canViewAllTickets()
                && PermissionManager.canViewAssignedTickets()) {
            currentView = "tickets";
            currentTicketView = new TicketView();
            setActive(btnTickets);
            contentArea.getChildren().setAll(currentTicketView.getEngineerView(SessionManager.get().getUserId()));
        } else {
            showDashboard();
        }

        // ── Nav actions ───────────────────────────────────
        btnDashboard.setOnAction(e -> {
            searchField.clear();
            currentView = "dashboard";
            currentAssetView = null;
            currentTicketView = null;
            currentEmployeeView = null;
            setActive(btnDashboard);
            showDashboard();
        });

        btnAssets.setOnAction(e -> {
            searchField.clear();
            setActive(btnAssets);
            currentView = "assets";
            currentTicketView = null;
            currentEmployeeView = null;
            currentAssetView = new AssetView();
            contentArea.getChildren().setAll(currentAssetView.getView());
        });

        btnTickets.setOnAction(e -> {
            searchField.clear();
            setActive(btnTickets);
            currentView = "tickets";
            currentAssetView = null;
            currentEmployeeView = null;
            currentTicketView = new TicketView();

            // ── Filter based on permissions ───────────────────
            if (PermissionManager.canViewAllTickets()) {
                contentArea.getChildren().setAll(
                        currentTicketView.getView());
            } else {
                contentArea.getChildren().setAll(
                        currentTicketView.getEngineerView(
                                SessionManager.get().getUserId()));
            }
        });

        btnEmployees.setOnAction(e -> {
            searchField.clear();
            setActive(btnEmployees);
            currentView = "employees";
            currentAssetView = null;
            currentTicketView = null;
            currentEmployeeView = new EmployeeView();
            contentArea.getChildren().setAll(
                    currentEmployeeView.getView());
        });

        btnDepartments.setOnAction(e -> {
            searchField.clear();
            currentView = "departments";
            currentAssetView = null;
            currentTicketView = null;
            currentEmployeeView = null;
            setActive(btnDepartments);
            contentArea.getChildren().setAll(
                    new DepartmentView().getView());
        });

        btnLicenses.setOnAction(e -> {
            searchField.clear();
            currentView = "licenses";
            currentAssetView = null;
            currentTicketView = null;
            currentEmployeeView = null;
            setActive(btnLicenses);
            contentArea.getChildren().setAll(
                    new LicenseView().getView());
        });

        btnConsumables.setOnAction(e -> {
            searchField.clear();
            currentView = "consumables";
            currentAssetView = null;
            currentTicketView = null;
            currentEmployeeView = null;
            setActive(btnConsumables);
            contentArea.getChildren().setAll(
                    new ConsumableView().getView());
        });

        btnUsageLog.setOnAction(e -> {
            searchField.clear();
            currentView = "usagelog";
            currentAssetView = null;
            currentTicketView = null;
            currentEmployeeView = null;
            setActive(btnUsageLog);
            contentArea.getChildren().setAll(
                    new ConsumableUsageView().getView());
        });

        btnMaintenance.setOnAction(e -> {
            searchField.clear();
            currentView = "maintenance";
            currentAssetView = null;
            currentTicketView = null;
            currentEmployeeView = null;
            setActive(btnMaintenance);
            contentArea.getChildren().setAll(
                    new MaintenanceView().getView());
        });

        btnVendors.setOnAction(e -> {
            searchField.clear();
            currentView = "vendors";
            currentAssetView = null;
            currentTicketView = null;
            currentEmployeeView = null;
            setActive(btnVendors);
            contentArea.getChildren().setAll(
                    new VendorView().getView());
        });


        btnUsers.setOnAction(e -> {
            searchField.clear();
            currentView = "users";
            currentAssetView = null;
            currentTicketView = null;
            currentEmployeeView = null;
            setActive(btnUsers);
            contentArea.getChildren().setAll(
                    new UserManagementView().getView());
        });

        btnSettings.setOnAction(e -> {
            searchField.clear();
            currentView = "settings";
            currentAssetView = null;
            currentTicketView = null;
            currentEmployeeView = null;
            setActive(btnSettings);
            contentArea.getChildren().setAll(
                    new SettingsView().getView());
        });

        btnSupport.setOnAction(e -> {
            searchField.clear();
            currentView = "support";
            currentAssetView = null;
            currentTicketView = null;
            currentEmployeeView = null;
            setActive(btnSupport);
            contentArea.getChildren().setAll(buildSupportView());
        });

        btnTheme.setOnAction(e -> {
            ThemeManager.toggle();
            Scene s = stage.getScene();
            ThemeManager.apply(s);
            btnTheme.setText(ThemeManager.getCurrent() ==
                    ThemeManager.Theme.DARK
                    ? "☀  Light Mode" : "🌙  Dark Mode");
        });

        btnLogout.setOnAction(e -> {
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
            ThemeManager.applyToDialog(confirm);
            confirm.setTitle("Log Out");
            confirm.setHeaderText(null);
            confirm.setContentText("Are you sure you want to log out?");
            java.util.Optional<ButtonType> result = confirm.showAndWait();
            if (result.isPresent() && result.get() == ButtonType.OK) {
                bell.stopPolling();
                serverLogout();
                SessionStore.clear();
                SessionManager.get().logout();
                Scene loginScene = new LoginView().getScene(stage);
                ThemeManager.apply(loginScene);
                if (permissionPoller != null) permissionPoller.stop();
                stage.setScene(loginScene);
            }
        });
        ApiClient.setOnUnauthorized(() -> {
            if (permissionPoller != null) permissionPoller.stop();
            if (sessionTimer != null) sessionTimer.stop();
            bell.stopPolling();
            SessionManager.get().logout();   // keep the saved remember token
            Scene loginScene = new LoginView().getScene(stage);
            ThemeManager.apply(loginScene);
            stage.setScene(loginScene);
            Alert expired = new Alert(Alert.AlertType.INFORMATION);
            ThemeManager.applyToDialog(expired);
            expired.setTitle("Session Ended");
            expired.setHeaderText(null);
            expired.setContentText("Your session is no longer valid (the server may have restarted). Please sign in again.");
            expired.show();
        });

        Scene scene = new Scene(mainLayout, 1200, 800);
        ThemeManager.apply(scene);

        // ── Track user activity ───────────────────────────────
        scene.setOnMouseMoved(e ->
                lastActivityTime = System.currentTimeMillis());
        scene.setOnKeyPressed(e ->
                lastActivityTime = System.currentTimeMillis());
        scene.setOnMouseClicked(e ->
                lastActivityTime = System.currentTimeMillis());

        // ── Start session timer ───────────────────────────────
        startSessionTimer(stage);
        startPermissionPoller();

        // ── Stop timer on close ───────────────────────────────
        stage.setOnCloseRequest(e -> {
            if (sessionTimer != null) sessionTimer.stop();
            if (permissionPoller != null) permissionPoller.stop();
            bell.stopPolling();
        });

        return scene;
    }

    // ── Show dashboard with navigation callback ───────────
    private void showDashboard() {
        DashboardStatsView dashView = new DashboardStatsView();
        dashView.setOnNavigate(view -> {
            searchField.clear();
            switch (view) {
                case "assets" -> {
                    setActive(btnAssets);
                    currentView = "assets";
                    currentAssetView = new AssetView();
                    currentTicketView = null;
                    currentEmployeeView = null;
                    contentArea.getChildren().setAll(
                            currentAssetView.getView());
                }
                case "tickets" -> {
                    setActive(btnTickets);
                    currentView = "tickets";
                    currentTicketView = new TicketView();
                    currentAssetView = null;
                    currentEmployeeView = null;
                    if (PermissionManager.canViewAllTickets()) {
                        contentArea.getChildren().setAll(
                                currentTicketView.getView());
                    } else {
                        contentArea.getChildren().setAll(
                                currentTicketView.getEngineerView(
                                        SessionManager.get().getUserId()));
                    }
                }
                case "licenses" -> {
                    setActive(btnLicenses);
                    currentView = "licenses";
                    currentAssetView = null;
                    currentTicketView = null;
                    currentEmployeeView = null;
                    contentArea.getChildren().setAll(
                            new LicenseView().getView());
                }
                case "employees" -> {
                    setActive(btnEmployees);
                    currentView = "employees";
                    currentEmployeeView = new EmployeeView();
                    currentAssetView = null;
                    currentTicketView = null;
                    contentArea.getChildren().setAll(
                            currentEmployeeView.getView());
                }
            }
        });
        contentArea.getChildren().setAll(dashView.getView());
    }

    private Button sidebarBtn(String text) {
        Button btn = new Button(text);
        btn.getStyleClass().add("sidebar-btn");
        return btn;
    }
    private void setContent(javafx.scene.Node view) {
        contentArea.getChildren().setAll(view);
        AnimationUtil.fadeIn(view);
    }

    private void setActive(Button btn) {
        if (activeBtn != null)
            activeBtn.getStyleClass().setAll("sidebar-btn");
        btn.getStyleClass().setAll("sidebar-btn-active");
        activeBtn = btn;
    }

    private VBox buildSupportView() {
        Label title = new Label("Support");
        title.getStyleClass().add("page-title");
        Label sub = new Label("Need help? Here are your options.");
        sub.getStyleClass().add("page-subtitle");

        VBox card1 = supportCard("📧  Email Support",
                "IT Department internal support",
                "it-support@mehtagroup.com", "#58a6ff");
        VBox card2 = supportCard("📞  Phone Support",
                "Call the IT helpdesk directly",
                "Ext. 4404 & 4237  |  Mon–Sat 9AM–6PM", "#3fb950");
        VBox card3 = supportCard("📋  Raise a Ticket",
                "Create a formal support ticket",
                "Go to Tickets → New Ticket", "#d29922");
        VBox card4 = supportCard("ℹ  About VaultDesk",
                "Version 1.0.0  |  Built by Viral Sangecha",
                "IT Helpdesk & Asset Management Platform", "#a371f7");

        HBox row1 = new HBox(16, card1, card2);
        HBox row2 = new HBox(16, card3, card4);
        HBox.setHgrow(card1, Priority.ALWAYS);
        HBox.setHgrow(card2, Priority.ALWAYS);
        HBox.setHgrow(card3, Priority.ALWAYS);
        HBox.setHgrow(card4, Priority.ALWAYS);

        return new VBox(16, title, sub, row1, row2);
    }
    private void startSessionTimer(Stage stage) {
        sessionTimer = new javafx.animation.Timeline(
                new javafx.animation.KeyFrame(
                        javafx.util.Duration.seconds(60),
                        e -> checkSessionTimeout(stage)));
        sessionTimer.setCycleCount(
                javafx.animation.Timeline.INDEFINITE);
        sessionTimer.play();
    }

    /** A short text that changes only when something in the left menu would change. */
    private String menuSig() {
        boolean[] v = {
                PermissionManager.canViewAllTickets() || PermissionManager.canViewAssignedTickets(),
                PermissionManager.canViewAllAssets() || PermissionManager.has("VIEW_DEPT_ASSETS"),
                PermissionManager.canViewEmployees(),
                PermissionManager.canViewDepartments(),
                PermissionManager.canViewLicenses(),
                PermissionManager.canViewConsumables(),
                PermissionManager.canViewMaintenance(),
                PermissionManager.canViewVendors(),
                PermissionManager.canManageUsers(),
                PermissionManager.canManageSettings()
        };
        StringBuilder sb = new StringBuilder();
        for (boolean b : v) sb.append(b ? 'T' : 'F');
        return sb.toString();
    }

    /** Called after the rights were reloaded. Rebuilds the menu only if it would look different. */
    private void applyPermissionChange() {
        String now = menuSig();
        if (now.equals(menuSignature)) return;
        menuSignature = now;
        if (sidebarRebuild != null) sidebarRebuild.run();

        boolean stillAllowed = switch (currentView) {
            case "tickets"     -> PermissionManager.canViewAllTickets() || PermissionManager.canViewAssignedTickets();
            case "assets"      -> PermissionManager.canViewAllAssets() || PermissionManager.has("VIEW_DEPT_ASSETS");
            case "employees"   -> PermissionManager.canViewEmployees();
            case "departments" -> PermissionManager.canViewDepartments();
            case "licenses"    -> PermissionManager.canViewLicenses();
            case "consumables",
                 "usagelog"    -> PermissionManager.canViewConsumables();
            case "maintenance" -> PermissionManager.canViewMaintenance();
            case "vendors"     -> PermissionManager.canViewVendors();
            case "users"       -> PermissionManager.canManageUsers();
            case "settings",
                 "support"     -> PermissionManager.canManageSettings();
            default            -> true;
        };

        if (!stillAllowed) {
            btnDashboard.fire();   // leave the screen the user can no longer use
            ToastUtil.success("Your access was changed by an administrator.");
        } else if ("dashboard".equals(currentView)) {
            showDashboard();       // the dashboard cards depend on rights too
        }
    }

    private void startPermissionPoller() {
        permissionPoller = new javafx.animation.Timeline(
                new javafx.animation.KeyFrame(javafx.util.Duration.seconds(30), e -> refreshPermissions()));
        permissionPoller.setCycleCount(javafx.animation.Timeline.INDEFINITE);
        permissionPoller.play();
    }

    private void refreshPermissions() {
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws Exception {
                HttpResponse<String> resp = ApiClient.get(
                        ConfigManager.getBaseUrl() + "/api/users/" + SessionManager.get().getUserId() + "/permissions");
                if (resp.statusCode() != 200) return null;      // keep what we already have
                String body = resp.body();
                String search = "\"permissions\":[";
                int start = body.indexOf(search);
                if (start == -1) return null;                    // unexpected body: not the same as "no permissions"
                start += search.length();
                int end = body.indexOf("]", start);
                if (end == -1) return null;
                java.util.List<String> perms = new java.util.ArrayList<>();
                for (String item : body.substring(start, end).split(",")) {
                    String cleaned = item.trim().replace("\"", "").trim();
                    if (!cleaned.isEmpty()) perms.add(cleaned);
                }
                javafx.application.Platform.runLater(() -> {
                    PermissionManager.load(perms);
                    applyPermissionChange();
                });
                return null;
            }
        };
        Thread t = new Thread(task);
        t.setDaemon(true);
        t.start();
    }
    private void checkSessionTimeout(Stage stage) {
        long elapsed = System.currentTimeMillis() - lastActivityTime;
        if (elapsed >= TIMEOUT_MS) {
            sessionTimer.stop();
            javafx.application.Platform.runLater(() -> {
                Alert alert = new Alert(Alert.AlertType.WARNING);
                ThemeManager.applyToDialog(alert);
                alert.setTitle("Session Expired");
                alert.setHeaderText(null);
                alert.setContentText(
                        "Your session has expired due to inactivity.\n" +
                                "Please log in again.");
                alert.showAndWait();
                SessionStore.clear();
                SessionManager.get().logout();
                PermissionManager.clear();
                Scene loginScene = new LoginView().getScene(stage);
                ThemeManager.apply(loginScene);
                stage.setScene(loginScene);
            });
        }
    }

    /** Ends the session on the server too. Call this before clearing the local session. */
    private void serverLogout() {
        try {
            java.util.Properties session = SessionStore.load();
            String remember = session == null ? "" : session.getProperty("rememberToken", "");

            var req = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(ConfigManager.getBaseUrl() + "/api/auth/logout"))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + SessionManager.get().getToken())
                    .timeout(java.time.Duration.ofSeconds(3))
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                            "{\"rememberToken\":\"" + remember + "\"}"))
                    .build();
            java.net.http.HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(3))
                    .build()
                    .send(req, HttpResponse.BodyHandlers.discarding());
        } catch (Exception ex) {
            System.out.println("Server logout failed: " + ex.getMessage());
        }
    }

    private VBox supportCard(String heading, String desc,
                             String detail, String color) {
        Label h = new Label(heading);
        h.setStyle("-fx-text-fill: " + color + ";" +
                "-fx-font-size: 14px; -fx-font-weight: bold;");
        Label d = new Label(desc);
        d.getStyleClass().add("page-subtitle");
        Label dt = new Label(detail);
        dt.getStyleClass().add("section-title");
        dt.setWrapText(true);
        VBox card = new VBox(8, h, d, dt);
        card.getStyleClass().add("settings-card");
        card.setStyle("-fx-border-color: " + color + ";" +
                "-fx-border-width: 0 0 0 3;" +
                "-fx-border-radius: 6;" +
                "-fx-background-radius: 6;" +
                "-fx-padding: 20;");
        return card;
    }
}