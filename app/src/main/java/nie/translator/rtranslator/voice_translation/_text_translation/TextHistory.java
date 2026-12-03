package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/**
 * The text screen's recent translations (newest first, at most {@link #MAX}), kept on this device only as one
 * string: entries separated by a record separator, source and translation by a unit separator (neither occurs in
 * typed text). Pure Java: the screen stores {@link #serialize()} in its preferences.
 */
public final class TextHistory {
    public static final int MAX = 30;
    private static final char REC = '\u001E', UNIT = '\u001F';

    public static final class Entry {
        public final String source, translation;
        Entry(String source, String translation) { this.source = source; this.translation = translation; }
    }

    private final List<Entry> entries = new ArrayList<>();

    public static TextHistory parse(String stored) {
        TextHistory h = new TextHistory();
        if (stored == null || stored.isEmpty()) return h;
        for (String rec : stored.split(String.valueOf(REC))) {
            int u = rec.indexOf(UNIT);
            if (u > 0 && u < rec.length() - 1 && h.entries.size() < MAX) h.entries.add(new Entry(rec.substring(0, u), rec.substring(u + 1)));
        }
        return h;
    }

    /** Adds a translation at the top; the same source again moves to the top with its new translation. */
    public void add(String source, String translation) {
        if (source == null || translation == null) return;
        String s = clean(source), t = clean(translation);
        if (s.isEmpty() || t.isEmpty()) return;
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).source.equals(s)) { entries.remove(i); break; }
        entries.add(0, new Entry(s, t));
        while (entries.size() > MAX) entries.remove(entries.size() - 1);
    }

    public List<Entry> entries() { return new ArrayList<>(entries); }

    /** Removes the entry of this source text (sources are unique); false when there is none. */
    public boolean remove(String source) {
        if (source == null) return false;
        String s = clean(source);
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).source.equals(s)) { entries.remove(i); return true; }
        return false;
    }

    public void clear() { entries.clear(); }

    public String serialize() {
        StringBuilder b = new StringBuilder();
        for (Entry e : entries) {
            if (b.length() > 0) b.append(REC);
            b.append(e.source).append(UNIT).append(e.translation);
        }
        return b.toString();
    }

    private static String clean(String s) { return s.replace(REC, ' ').replace(UNIT, ' ').trim(); }
}
