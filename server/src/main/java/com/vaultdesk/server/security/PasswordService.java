package com.vaultdesk.server.security;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** The one place that hashes and checks passwords. */
@Service
public class PasswordService {

    /** BCrypt only reads the first 72 bytes of a password, so longer ones are refused. */
    public static final int MAX_BYTES = 72;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(10);
    /** Lets "no such account" cost the same time as a real check, so timing does not reveal which usernames exist. */
    private final String dummyHash = encoder.encode("not-a-real-password");

    public boolean tooLong(String raw) {
        return raw != null && raw.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES;
    }

    /** New salted hash, for storing. */
    public String hash(String raw) {
        return encoder.encode(raw);
    }

    /** True for BCrypt hashes ($2a$, $2b$, $2y$); false for the old 64-character SHA-256 hashes. */
    public boolean isModern(String stored) {
        return stored != null && stored.startsWith("$2");
    }

    /** Checks a typed password against the stored value. Old SHA-256 values still match until they are upgraded. */
    public boolean matches(String raw, String stored) {
        if (raw == null || stored == null || stored.isEmpty()) return false;
        if (isModern(stored)) return !tooLong(raw) && encoder.matches(raw, stored);
        return MessageDigest.isEqual(
                legacySha256(raw).getBytes(StandardCharsets.UTF_8),
                stored.getBytes(StandardCharsets.UTF_8));
    }

    /** Like matches(), but stored == null means "no such account": it still spends the BCrypt time and returns false. */
    public boolean verify(String raw, String stored) {
        if (stored == null) {
            String safe = (raw == null || tooLong(raw)) ? "" : raw;
            encoder.matches(safe, dummyHash);
            return false;
        }
        return matches(raw, stored);
    }

    /** The old unsalted hash. Kept only to recognise passwords saved before step 3. */
    public static String legacySha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}