package nie.translator.rtranslator.tools;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Setting modelSwap (off by default): what is decided about the models in memory. The photo screen uses no speech model
 * and the conversation only those of its two languages. Plain Java, tested on the PC; {@link ModelMemory} does the rest.
 */
public final class MemoryPlan {
    /** Android's ApplicationExitInfo.REASON_LOW_MEMORY. 16 is an app update and 2 a signal: neither says memory was short */
    static final int LOW_MEMORY = 3;
    static final long RECENT_MS = 120_000L;

    private MemoryPlan() {}

    /** the languages whose own speech model a conversation keeps ("ne-NP" -> "ne"); the others are released */
    public static Set<String> keep(String first, String second) {
        Set<String> out = new TreeSet<>();
        for (String code : new String[]{first, second}) {
            if (code == null) continue;
            String l = code.split("[-_]", 2)[0].toLowerCase(Locale.ROOT);
            if (l.equals("ja") || l.equals("ne") || l.equals("vi")) out.add(l);
        }
        return out;
    }

    /**
     * Whether an earlier end of the app says to load the models one at a time as they are needed: the app's own process
     * ended for lack of memory in the last two minutes. An end of another process (":npuprobe" closes itself) does not count.
     */
    public static boolean endedForMemory(int reason, String process, String app, long agoMs) {
        return reason == LOW_MEMORY && app.equals(process) && agoMs >= 0 && agoMs <= RECENT_MS;
    }

    /** {all, anonymous, files} in MB from the text of /proc/self/status; -1 for a line that is not there */
    static int[] resident(String status) {
        int[] out = {-1, -1, -1};
        String[] keys = {"VmRSS:", "RssAnon:", "RssFile:"};
        for (String line : status.split("\n")) {
            for (int i = 0; i < keys.length; i++) {
                if (!line.startsWith(keys[i])) continue;
                try {
                    out[i] = Integer.parseInt(line.substring(keys[i].length()).replace("kB", "").trim()) / 1024;
                } catch (NumberFormatException ignored) { }
            }
        }
        return out;
    }

    /** the log line of one model coming or going; another model moving at the same time is in the figure too */
    static String line(String what, long ms, int[] before, int[] now) {
        String change = before[0] < 0 || now[0] < 0 ? "?" : String.format(Locale.ROOT, "%+d", now[0] - before[0]);
        return what + " in " + ms + " ms: " + change + " MB, now " + now[0] + " MB (anonymous " + now[1] + ", files " + now[2] + ")";
    }

    private static final String PLAMO = "PLaMo";

    /** keeps the names of the models in memory from the log lines ("VietASR loaded", "PLaMo released"); false: none came or went */
    static boolean moved(Set<String> held, String what) {
        if (what.startsWith("speech models released")) return held.removeIf(m -> !m.equals(PLAMO));
        if (what.endsWith(" not loaded")) return false;
        int end = what.lastIndexOf(' ');
        if (end < 0) return false;
        String model = what.substring(0, end);
        switch (what.substring(end + 1)) {
            case "loaded": case "opened": return held.add(model);
            case "released": return held.remove(model);
            default: return false;
        }
    }

    /** whether a speech model is among them */
    static boolean speech(Set<String> held) {
        for (String m : held) if (!m.equals(PLAMO)) return true;
        return false;
    }

    /** whether PLaMo is among them */
    static boolean translates(Set<String> held) { return held.contains(PLAMO); }

    /** the log line of the memory in use, some time after the last model came or went */
    static String settled(String held, int[] now) {
        return "in use " + held + ": " + now[0] + " MB (anonymous " + now[1] + ", files " + now[2] + ")";
    }
}
