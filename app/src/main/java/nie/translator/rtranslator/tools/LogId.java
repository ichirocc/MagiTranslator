package nie.translator.rtranslator.tools;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * magi.531: the tag that joins a recognition to its translation in the "metrics" lines. It was a plain hash of the
 * text, so a short set phrase could be found again from a log by hashing a list of phrases. Now a random salt goes in
 * first: made at each start of the app, never written anywhere, so tags can be compared only within one run.
 */
public final class LogId {
    private static final byte[] SALT = newSalt();

    private LogId() {}

    static byte[] newSalt() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        return b;
    }

    public static String of(String text) { return of(text, SALT); }

    /** six hex digits; "-" without a text */
    static String of(String text, byte[] salt) {
        if (text == null) return "-";
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            d.update(salt);
            byte[] h = d.digest(text.trim().getBytes(StandardCharsets.UTF_8));
            return String.format(java.util.Locale.ROOT, "%02x%02x%02x", h[0], h[1], h[2]);
        } catch (NoSuchAlgorithmException e) {
            return "-";   //every Android has SHA-256; never fall back to an unsalted tag
        }
    }
}
