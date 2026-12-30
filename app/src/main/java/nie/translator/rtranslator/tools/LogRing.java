package nie.translator.rtranslator.tools;

import java.util.ArrayDeque;
import java.util.Set;

/**
 * A fixed-size ring of log lines: the newest {@code capacity} lines are kept, older ones dropped. Lines from
 * very frequent, low-value tags (the microphone level every 100 ms, audio buffer retries, keyboard insets) are
 * not stored, so they cannot push the useful lines (recognition / translation timings, errors) out.
 * Plain Java: unit-tested without Android.
 */
public final class LogRing {
    public static final Set<String> NOISY_TAGS = Set.of("volume", "AudioTrackShared", "InsetsController", "ImeTracker", "WindowOnBackDispatcher",
            // the AAC encoder of the saved recognition audio (AudioDump): about 150 lines per saved part
            "CCodec", "CCodecConfig", "CCodecBufferChannel", "CCodecResources", "ReflectedParamUpdater", "MPEG4Writer",
            "MediaWriter", "MediaCodec", "MediaCodecList", "AidlBufferPool", "AidlBufferPoolAcc", "libbinder.BpBinder");

    private final int capacity;
    private final ArrayDeque<String> lines;
    private long dropped;

    public LogRing(int capacity) {
        this.capacity = Math.max(1, capacity);
        this.lines = new ArrayDeque<>(this.capacity);
    }

    /** The tag of a `logcat -v threadtime` line ("12-01 15:00:18.412  pid  tid I tag     : msg"), or "". */
    static String tagOf(String line) {
        int colon = line.indexOf(": ", 31);
        if (colon < 0 || line.length() < 33) return "";
        // after date, time, pid, tid and the level letter
        String head = line.substring(0, colon).trim();
        int sp = head.lastIndexOf("  ");
        String[] parts = head.split("\\s+", 6);
        if (parts.length < 6) return sp >= 0 ? head.substring(sp).trim() : "";
        return parts[5].trim();
    }

    public synchronized void add(String line) {
        if (line == null || NOISY_TAGS.contains(tagOf(line)) || line.contains("AIBinder_linkToDeath is being called")) return;
        if (lines.size() == capacity) { lines.pollFirst(); dropped++; }
        lines.addLast(line);
    }

    public synchronized int size() { return lines.size(); }

    public synchronized void clear() { lines.clear(); }

    /** The kept lines, oldest first, preceded by a note when older lines were dropped. */
    public synchronized String dump() { return dump(capacity); }

    /** as {@link #dump()}, the newest {@code last} lines only */
    public synchronized String dump(int last) {
        StringBuilder sb = new StringBuilder();
        int skip = Math.max(0, lines.size() - last);
        if (dropped + skip > 0) sb.append("(older lines dropped: ").append(dropped + skip).append(")\n");
        for (String l : lines) if (skip-- <= 0) sb.append(l).append('\n');
        return sb.toString();
    }
}
