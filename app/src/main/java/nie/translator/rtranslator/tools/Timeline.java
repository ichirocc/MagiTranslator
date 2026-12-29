package nie.translator.rtranslator.tools;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * magi.220: one log line per translated sentence with its timeline: when the speaker started, when the part was cut,
 * when it was recognised, when the translation started and ended (all wall clock, as the log's own times).
 * An answer is found by the number of its utterance (the oldest handed part when it has none); the translation finds its recognised text (or the parts a joined sentence was made of).
 * Logging only: a part it cannot match is logged with the times it knows.
 */
public final class Timeline {
    /** a part older than this is not matched any more (a lost answer, a stopped recognizer) */
    static final long MAX_AGE_MILLIS = 120_000;
    private static final int MAX_ENTRIES = 32;

    public static final class Entry {
        public final long speechStart, cut;
        /** the last moment a voice was heard before the cut (0: unknown); the cut itself comes after the quiet that decided it */
        public final long lastVoice;
        public long recognised;
        public String[] texts = new String[0];
        int utterance;
        Entry(long speechStart, long lastVoice, long cut) {
            this.speechStart = speechStart;
            this.lastVoice = lastVoice >= speechStart && lastVoice <= cut ? lastVoice : 0;
            this.cut = cut;
        }
    }

    private static final ArrayDeque<Entry> handed = new ArrayDeque<>();
    private static final List<Entry> recognisedParts = new ArrayList<>();

    private Timeline() {}

    /** audio the recorder handed on, by identity, with its times (the service may not recognise it: a cancelled
     *  recording), until the recognizer takes it */
    private static final ArrayDeque<Object[]> audio = new ArrayDeque<>();

    /** the recorder handed a part on: its first speech and its last voice (0: unknown) and the cut, wall clock */
    public static synchronized void audio(float[] data, long speechStart, long lastVoice, long cut) {
        if (data == null) return;
        audio.addLast(new Object[]{data, new Entry(speechStart, lastVoice, cut)});
        while (audio.size() > 8) audio.pollFirst();
    }

    /** a recording cut into parts (SpeakerSplit): each part gets the recording's times */
    public static synchronized void split(float[] whole, float[][] parts) {
        for (Object[] a : audio) {
            if (a[0] != whole) continue;
            Entry e = (Entry) a[1];
            audio.remove(a);
            for (float[] p : parts) audio(p, e.speechStart, e.lastVoice, e.cut);
            return;
        }
    }

    /** desk check magi.221: the recognizer queued this audio (one answer will come for it): its times, or unknown
     *  ones (the order of the answers is kept either way) */
    public static synchronized void queued(float[] data, long now, int utterance) {
        Entry e = null;
        for (Iterator<Object[]> it = audio.iterator(); it.hasNext(); ) {
            Object[] a = it.next();
            if (a[0] == data) { e = (Entry) a[1]; it.remove(); break; }
        }
        if (e == null) e = new Entry(0, 0, now);
        e.utterance = utterance;
        handed(e);
    }

    /** a part queued for recognition (tests: without audio) */
    public static synchronized void handed(long speechStart, long cut) {
        handed(new Entry(speechStart, 0, cut));
    }

    private static void handed(Entry e) {
        handed.addLast(e);
        while (handed.size() > MAX_ENTRIES) handed.pollFirst();
    }

    /** the recognizer answered the part of this utterance (0: the oldest one): its text(s) (one per language row; none: nothing recognised) */
    public static synchronized void recognised(long now, int utterance, String... texts) {
        Entry e = null;
        if (utterance != 0) {
            for (Entry h : handed) if (h.utterance == utterance) { e = h; break; }
            if (e != null) handed.remove(e);
        } else do { e = handed.pollFirst(); } while (e != null && now - e.cut > MAX_AGE_MILLIS);
        List<String> kept = new ArrayList<>();
        if (texts != null) for (String t : texts) if (!squash(t).isEmpty() && !t.startsWith("[(")) kept.add(t);
        if (e == null || kept.isEmpty()) return;
        e.recognised = now;
        e.texts = kept.toArray(new String[0]);
        recognisedParts.add(e);
        while (recognisedParts.size() > MAX_ENTRIES) recognisedParts.remove(0);
    }

    /** the recognizer was stopped: what it had not answered will not be */
    public static synchronized void clear() {
        handed.clear();
    }

    /**
     * The recognised parts the sentence to translate was made of (taken away), earliest first: the part with the same
     * text, or the parts a joined sentence contains. Empty when none is known.
     */
    public static synchronized List<Entry> take(String text, long now) {
        List<Entry> out = new ArrayList<>();
        if (text == null) return out;
        String t = squash(text);
        for (Iterator<Entry> it = recognisedParts.iterator(); it.hasNext(); ) {
            Entry e = it.next();
            if (now - e.recognised > MAX_AGE_MILLIS) { it.remove(); continue; }
            for (String x : e.texts) {
                String p = squash(x);
                if (!p.isEmpty() && (t.equals(p) || t.contains(p))) { out.add(e); it.remove(); break; }
            }
        }
        //magi.421 (BUG-11): a sentence cut out of a recognised part (the part held more): the newest part containing it,
        //kept for the rest of its sentences
        if (out.isEmpty() && t.length() >= 2) {
            for (int i = recognisedParts.size() - 1; i >= 0 && out.isEmpty(); i--) {
                Entry e = recognisedParts.get(i);
                for (String x : e.texts) if (squash(x).contains(t)) { out.add(e); break; }
            }
        }
        return out;
    }

    private static String squash(String s) {
        return s == null ? "" : s.replaceAll("[\\s、。,.!?！？「」]", "");
    }

    /** the log line: times and the seconds from the first speech (or from the cut when the speech start is unknown) */
    public static String line(List<Entry> parts, long translationStart, long translationEnd) {
        StringBuilder b = new StringBuilder("timeline:");
        if (parts == null || parts.isEmpty()) {
            b.append(" speech start ?, recognised ?");
        } else {
            Entry first = parts.get(0);
            long zero = first.speechStart > 0 ? first.speechStart : first.cut;
            b.append(" speech start ").append(first.speechStart > 0 ? clock(first.speechStart) : "?");
            Entry last = parts.get(parts.size() - 1);
            //magi.531: of the last part, where the wait for the translation begins for the listener
            if (last.lastVoice > 0) b.append(", last voice ").append(clock(last.lastVoice)).append(" (").append(sec(last.lastVoice - zero)).append(")");
            b.append(", cut ").append(clock(first.cut)).append(" (").append(sec(first.cut - zero)).append(")");
            if (parts.size() > 1) b.append(", ").append(parts.size()).append(" parts, last cut ").append(clock(last.cut)).append(" (").append(sec(last.cut - zero)).append(")");
            b.append(", recognised ").append(clock(last.recognised)).append(" (").append(sec(last.recognised - zero)).append(")");
            b.append(", translation start ").append(clock(translationStart)).append(" (").append(sec(translationStart - zero)).append(")");
            b.append(", translation end ").append(clock(translationEnd)).append(" (").append(sec(translationEnd - zero)).append(")");
            return b.toString();
        }
        b.append(", translation start ").append(clock(translationStart)).append(", translation end ").append(clock(translationEnd))
                .append(" (").append(sec(translationEnd - translationStart)).append(")");
        return b.toString();
    }

    static String clock(long millis) {
        return new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date(millis));
    }

    static String sec(long millis) {
        return String.format(Locale.ROOT, "+%.1f s", millis / 1000.0);
    }
}
