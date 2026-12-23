package com.vaultdesk.server.controller;

import com.vaultdesk.server.service.AuditLog;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@RestController
@RequestMapping("/api/backup")
public class BackupController {

    private final JdbcTemplate jdbc;
    private final AuditLog audit;

    public BackupController(JdbcTemplate jdbc, AuditLog audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @GetMapping("/download")
    public ResponseEntity<StreamingResponseBody> downloadBackup() {
        File db = new File("vaultdesk.db");
        if (!db.exists()) return ResponseEntity.notFound().build();
        try {
            String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
            String name = "vaultdesk_backup_" + timestamp + ".db";
            File tmp = new File(System.getProperty("java.io.tmpdir"), name);
            if (tmp.exists()) tmp.delete();

            // consistent snapshot even while the server is writing
            jdbc.execute("VACUUM INTO '" + tmp.getAbsolutePath().replace("'", "''") + "'");
            audit.record("BACKUP", "database", 0, "Database backup downloaded");

            StreamingResponseBody body = out -> {
                try (InputStream in = Files.newInputStream(tmp.toPath())) {
                    in.transferTo(out);
                } finally {
                    tmp.delete();
                }
            };
            return ResponseEntity.ok()
                    .header("Content-Disposition", "attachment; filename=" + name)
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .contentLength(tmp.length())
                    .body(body);
        } catch (Exception e) {
            System.out.println("Backup failed: " + e.getMessage());
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping("/info")
    public ResponseEntity<?> getBackupInfo() {
        File db = new File("vaultdesk.db");
        if (!db.exists()) return ResponseEntity.notFound().build();

        long sizeKb = db.length() / 1024;
        String lastModified = LocalDateTime
                .ofInstant(java.time.Instant.ofEpochMilli(db.lastModified()), java.time.ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));

        return ResponseEntity.ok(java.util.Map.of(
                "sizeKb", sizeKb,
                "lastModified", lastModified,
                "filename", db.getName()
        ));
    }
}