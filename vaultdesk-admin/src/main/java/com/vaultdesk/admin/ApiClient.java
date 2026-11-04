package com.vaultdesk.admin;

import javafx.application.Platform;
import javafx.scene.control.Alert;

import java.net.ConnectException;
import java.net.URI;
import java.net.http.*;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;

public class ApiClient {
    private static final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(120);

    private static volatile boolean maintenanceDialogShowing = false;
    private static volatile boolean unauthorizedHandling = false;
    private static volatile Runnable onUnauthorized;

    /** Set once by the dashboard: what to do when the server says our session is no longer valid. */
    public static void setOnUnauthorized(Runnable handler) { onUnauthorized = handler; }

    public static HttpResponse<String> get(String url) throws Exception {
        return checkAndReturn(() -> client.send(base(url).GET().build(),
                HttpResponse.BodyHandlers.ofString()));
    }

    public static HttpResponse<String> post(String url, String body) throws Exception {
        return checkAndReturn(() -> client.send(base(url)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString()));
    }

    public static HttpResponse<String> put(String url, String body) throws Exception {
        return checkAndReturn(() -> client.send(base(url)
                        .header("Content-Type", "application/json")
                        .PUT(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString()));
    }

    public static HttpResponse<String> putNoBody(String url) throws Exception {
        return checkAndReturn(() -> client.send(base(url)
                        .PUT(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString()));
    }

    public static HttpResponse<String> delete(String url) throws Exception {
        return checkAndReturn(() -> client.send(base(url).DELETE().build(),
                HttpResponse.BodyHandlers.ofString()));
    }

    public static HttpResponse<byte[]> getBytes(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + SessionManager.get().getToken())
                .timeout(DOWNLOAD_TIMEOUT)
                .GET().build();
        return client.send(req, HttpResponse.BodyHandlers.ofByteArray());
    }

    private static HttpRequest.Builder base(String url) {
        return HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + SessionManager.get().getToken())
                .timeout(REQUEST_TIMEOUT);
    }

    private interface Call<T> { T run() throws Exception; }

    private static HttpResponse<String> checkAndReturn(Call<HttpResponse<String>> call) throws Exception {
        try {
            HttpResponse<String> resp = call.run();
            if (resp.statusCode() == 503) {
                showMaintenanceDialog(extractMessage(resp.body()));
            } else if (resp.statusCode() == 401 && resp.body() != null
                    && resp.body().contains("Not authenticated")) {
                handleUnauthorized();
            }
            return resp;
        } catch (ConnectException | HttpConnectTimeoutException ex) {
            showMaintenanceDialog("Cannot reach the VaultDesk server right now. It may be restarting. Please try again in a moment.");
            throw ex;
        }
    }

    private static void handleUnauthorized() {
        Runnable handler = onUnauthorized;
        if (handler == null || unauthorizedHandling) return;
        unauthorizedHandling = true;
        Platform.runLater(() -> {
            try { handler.run(); } finally { unauthorizedHandling = false; }
        });
    }

    private static String extractMessage(String body) {
        try {
            String search = "\"message\":\"";
            int start = body.indexOf(search);
            if (start == -1) return "VaultDesk is currently under maintenance.";
            start += search.length();
            return body.substring(start, body.indexOf("\"", start));
        } catch (Exception e) {
            return "VaultDesk is currently under maintenance.";
        }
    }

    private static void showMaintenanceDialog(String message) {
        if (maintenanceDialogShowing) return;
        maintenanceDialogShowing = true;
        Platform.runLater(() -> {
            Alert alert = new Alert(Alert.AlertType.WARNING);
            ThemeManager.applyToDialog(alert);
            alert.setTitle("Under Maintenance");
            alert.setHeaderText("VaultDesk is temporarily unavailable");
            alert.setContentText(message);
            alert.showAndWait();
            maintenanceDialogShowing = false;
        });
    }
}