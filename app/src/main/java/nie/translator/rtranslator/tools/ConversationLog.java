package nie.translator.rtranslator.tools;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * The conversation kept in a file of the app (recognised text of every language: Japanese, Vietnamese, Nepali...,
 * the name of its saved source audio, its score, the drops, and the translations), so it survives the 2000-line log ring and an app restart.
 * Filled from the same logcat reader as {@link LogRing}: only the "result" and "score" lines. Written only with
 * "write the conversation text in the log" on (PrivacyLog): with it off the lines carry no text and nothing is
 * kept. About 1 MB at most (the file is moved to ".old" when it grows past that; the older ".old" is deleted).
 * Plain Java: unit-tested without Android.
 */
public final class ConversationLog {
    static final String FILE = "conversation_log.txt";
    static final long MAX_BYTES = 1_000_000;
    private static final Set<String> TAGS = Set.of("result", "score");
    private static volatile File dir;

    private ConversationLog() {}

    public static void init(File filesDir) { dir = filesDir; }

    /** whether a logcat line belongs to the conversation: recognised text, its score, a drop, a translation */
    static boolean keep(String line) {
        if (line == null || line.contains("<redacted")) return false;
        String tag = LogRing.tagOf(line);
        if (!TAGS.contains(tag)) return false;
        String msg = message(line);
        if (tag.equals("score")) return true;
        return msg.startsWith("result") || msg.startsWith("audio:") || msg.startsWith("Translation output") || msg.startsWith("dropped:");
    }

    /** the text after "tag: " of a threadtime line */
    static String message(String line) {
        int colon = line.indexOf(": ", 31);
        return colon < 0 ? "" : line.substring(colon + 2);
    }

    /** called by the logcat reader for every line */
    public static synchronized void offer(String line, boolean textOn) {
        File d = dir;
        if (d == null || !textOn || !keep(line)) return;
        try {
            File f = new File(d, FILE);
            if (f.length() > MAX_BYTES) {
                File old = new File(d, FILE + ".old");
                //noinspection ResultOfMethodCallIgnored
                old.delete();
                //noinspection ResultOfMethodCallIgnored
                f.renameTo(old);
            }
            try (FileOutputStream out = new FileOutputStream(f, true)) {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
            // the log never breaks the app
        }
    }

    /** the last {@code n} kept lines (".old" first, then the current file) */
    public static synchronized String tail(int n) {
        File d = dir;
        if (d == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String name : new String[]{FILE + ".old", FILE}) {
            File f = new File(d, name);
            if (!f.isFile()) continue;
            try {
                sb.append(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            } catch (Exception e) {
                sb.append("(読めませんでした: ").append(e).append(")\n");
            }
        }
        String[] l = sb.toString().split("\n");
        StringBuilder t = new StringBuilder();
        for (int i = Math.max(0, l.length - n); i < l.length; i++) if (!l[i].isEmpty()) t.append(l[i]).append('\n');
        return t.toString();
    }

    public static synchronized void clear() {
        File d = dir;
        if (d == null) return;
        //noinspection ResultOfMethodCallIgnored
        new File(d, FILE).delete();
        //noinspection ResultOfMethodCallIgnored
        new File(d, FILE + ".old").delete();
    }
}
