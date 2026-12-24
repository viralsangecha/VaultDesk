package com.vaultdesk.admin;

import atlantafx.base.theme.PrimerDark;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

import java.net.URI;
import java.net.http.*;
import java.util.List;
import java.util.Properties;

public class AdminApp extends Application {

    @Override
    public void start(Stage stage) throws Exception {

        loadFonts();
        Application.setUserAgentStylesheet(
                new PrimerDark().getUserAgentStylesheet());

        stage.setTitle("VaultDesk Admin v"
                + VersionChecker.getCurrentVersion());
        stage.setWidth(1200);
        stage.setHeight(800);

        // Step 1 — server not configured yet
        if (!ConfigManager.isConfigured()) {
            Scene scene = new ServerConfigView().getScene(stage);
            stage.setScene(scene);
            stage.show();
            return;
        }

        // Step 2 — check session
        Properties session = SessionStore.load();
        Scene initialScene;
        if (session != null) {
            initialScene = tryAutoLogin(stage, session);
        } else {
            initialScene = new LoginView().getScene(stage);
            ThemeManager.apply(initialScene);
        }

        stage.setScene(initialScene);
        stage.show();

        // Step 3 — check for update in background
        // Don't block startup — check after window is shown
        Thread updateThread = new Thread(() -> {
            VersionChecker.UpdateInfo info =
                    VersionChecker.checkForUpdate();
            if (info != null) {
                javafx.application.Platform.runLater(() ->
                        UpdateDialog.show(stage, info, null));
            }
        });
        updateThread.setDaemon(true);
        updateThread.start();
    }

    private Scene tryAutoLogin(Stage stage, Properties session) {
        String rememberToken = session.getProperty("rememberToken", "");
        if (rememberToken.isEmpty()) {
            SessionStore.clear();   // old-style session file
            return loginScene(stage);
        }

        try {
            String body = "{\"rememberToken\":\"" + rememberToken + "\"}";

            HttpClient client = HttpClient.newHttpClient();
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(ConfigManager.getBaseUrl()
                            + "/api/auth/validate"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = client.send(req,
                    HttpResponse.BodyHandlers.ofString());

            if (resp.statusCode() == 200) {
                String rb       = resp.body();
                String fullName = extractValue(rb, "fullName");
                String role     = extractValue(rb, "role");
                int userId      = Integer.parseInt(session.getProperty("userId", "0"));
                int deptId      = Integer.parseInt(session.getProperty("deptId", "0"));

                // the old token is used up, so save the new one first
                SessionStore.save(userId, fullName, role,
                        session.getProperty("username", ""),
                        extractValue(rb, "rememberToken"), deptId);

                SessionManager.get().login(userId, fullName, role,
                        extractList(rb, "permissions"));
                SessionManager.get().setDeptId(deptId);
                SessionManager.get().setToken(extractValue(rb, "token"));

                Scene dash = new DashboardView(fullName, role).getScene(stage);
                ThemeManager.apply(dash);
                return dash;
            }
            if (resp.statusCode() == 401) SessionStore.clear();   // rejected for good
        } catch (Exception ex) {
            // server unreachable: keep the token and try again next time
            System.out.println("Auto-login failed: " + ex.getMessage());
        }
        return loginScene(stage);
    }

    private Scene loginScene(Stage stage) {
        Scene scene = new LoginView().getScene(stage);
        ThemeManager.apply(scene);
        return scene;
    }
    private void loadFonts() {
        javafx.scene.text.Font.loadFont(getClass().getResourceAsStream("/fonts/Oswald-SemiBold.ttf"), 12);
        javafx.scene.text.Font.loadFont(getClass().getResourceAsStream("/fonts/Oswald-Medium.ttf"), 12);
        javafx.scene.text.Font.loadFont(getClass().getResourceAsStream("/fonts/Inter_18pt-Regular.ttf"), 12);
        javafx.scene.text.Font.loadFont(getClass().getResourceAsStream("/fonts/Inter_18pt-Medium.ttf"), 12);
        javafx.scene.text.Font.loadFont(getClass().getResourceAsStream("/fonts/JetBrainsMonoNL-Regular.ttf"), 12);
        javafx.scene.text.Font.loadFont(getClass().getResourceAsStream("/fonts/JetBrainsMono-Medium.ttf"), 12);
    }

    private String extractValue(String json, String key) {
        String search = "\"" + key + "\":\"";
        int start = json.indexOf(search);
        if (start == -1) return "";
        start += search.length();
        int end = json.indexOf("\"", start);
        if (end == -1) return "";
        return json.substring(start, end);
    }
    private List<String> extractList(String json, String key) {
        List<String> result = new java.util.ArrayList<>();
        String search = "\"" + key + "\":[";
        int start = json.indexOf(search);
        if (start == -1) return result;
        start += search.length();
        int end = json.indexOf("]", start);
        if (end == -1) return result;
        String array = json.substring(start, end);
        if (array.trim().isEmpty()) return result;
        for (String item : array.split(",")) {
            String cleaned = item.trim()
                    .replace("\"", "").trim();
            if (!cleaned.isEmpty()) result.add(cleaned);
        }
        return result;
    }

    public static void main(String[] args) {
        launch(args);
    }
}