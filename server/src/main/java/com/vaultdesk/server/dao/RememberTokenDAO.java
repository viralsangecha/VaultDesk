package com.vaultdesk.server.dao;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/** "Stay signed in" tokens for the admin app. Only the hash of a token is stored. */
@Component
public class RememberTokenDAO {
    private final JdbcTemplate jdbc;
    private final SecureRandom random = new SecureRandom();

    public RememberTokenDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Creates a token valid for 30 days and returns the raw value for the client. */
    public String issue(int userId) {
        jdbc.update("DELETE FROM remember_tokens WHERE expires_at <= datetime('now')");

        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        jdbc.update(
                "INSERT INTO remember_tokens (user_id, token_hash, expires_at) " +
                        "VALUES (?, ?, datetime('now','+30 days'))",
                userId, hash(token));
        return token;
    }

    /** Uses up a token. Returns the user id, or 0 if it is unknown, expired, already used or the user is inactive. */
    public int consume(String token) {
        if (token == null || token.isBlank()) return 0;
        String h = hash(token);

        List<Integer> ids = jdbc.query(
                "SELECT r.user_id FROM remember_tokens r JOIN users u ON u.id = r.user_id " +
                        "WHERE r.token_hash = ? AND r.expires_at > datetime('now') AND u.active = 1",
                (rs, i) -> rs.getInt(1), h);
        if (ids.isEmpty()) return 0;

        // only the request that actually deletes the row wins
        int deleted = jdbc.update("DELETE FROM remember_tokens WHERE token_hash = ?", h);
        return deleted == 1 ? ids.get(0) : 0;
    }

    /** Logout on one PC. */
    public void delete(String token) {
        if (token == null || token.isBlank()) return;
        jdbc.update("DELETE FROM remember_tokens WHERE token_hash = ?", hash(token));
    }

    /** Password change, password reset, deactivation. */
    public void deleteAllForUser(int userId) {
        jdbc.update("DELETE FROM remember_tokens WHERE user_id = ?", userId);
    }


    private static String hash(String token) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}