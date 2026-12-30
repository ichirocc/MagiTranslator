package nie.translator.rtranslator.tools;

import java.io.File;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The finished rows of every conversation, and the translations of photos, kept until the user clears them (setting
 * talkStage). The files are encrypted as in {@link ScreenOffStore}. A conversation is written in files of
 * {@link #PER_FILE} rows, so that a new sentence in a long one writes a small file, not everything said that day.
 * Plain Java, used by one thread (TalkHistory).
 */
public final class TalkHistoryStore {
    static final int PER_FILE = 100;
    private static final String TALK = "h-%015d-t%04d", PHOTO = "h-%015d-p0000";

    /** a kept row, and where it is */
    public static final class Entry {
        public final ScreenOffStore.Row row;
        public final boolean photo;
        final String file;
        final int index;

        Entry(ScreenOffStore.Row row, boolean photo, String file, int index) {
            this.row = row; this.photo = photo; this.file = file; this.index = index;
        }
    }

    public static final class Read {
        /** oldest first */
        public final List<Entry> entries = new ArrayList<>();
        /** there are older ones */
        public boolean more = false;
        /** files that could not be read */
        public int lost = 0;
    }

    private final File dir;
    private final ScreenOffStore.NewKey key;
    private ScreenOffStore files;
    private long session = 0, clearedAt;
    /** what the files of this conversation hold */
    private final List<List<ScreenOffStore.Row>> written = new ArrayList<>();
    /** rows given another wording here while the conversation still shows the old one: written with the new one */
    private final Map<String, String> reworded = new java.util.HashMap<>();

    /**
     * @param key       reads the key of the folder, or makes it when there is none
     * @param clearedAt rows from before are not kept again
     */
    public TalkHistoryStore(File dir, ScreenOffStore.NewKey key, long clearedAt) {
        this.dir = dir;
        this.key = key;
        this.clearedAt = clearedAt;
        files = new ScreenOffStore(dir, key);
    }

    /** a conversation starts */
    public void begin(long now) {
        session = now;
        written.clear();
        reworded.clear();
    }

    /** All rows of the conversation as they are now; only files that change are written. @return how many */
    public int write(List<ScreenOffStore.Row> rows) throws IOException, GeneralSecurityException {
        List<ScreenOffStore.Row> kept = new ArrayList<>();
        for (ScreenOffStore.Row r : rows) if (keeps(r)) {
            for (String text; (text = reworded.get(id(r))) != null; ) r = new ScreenOffStore.Row(r.time, r.mine, true, r.from, r.to, r.source, text);
            kept.add(r);
        }
        int n = 0, parts = (kept.size() + PER_FILE - 1) / PER_FILE;
        for (int i = 0; i < parts; i++) {
            List<ScreenOffStore.Row> part = new ArrayList<>(kept.subList(i * PER_FILE, Math.min(kept.size(), (i + 1) * PER_FILE)));
            if (i < written.size() && same(written.get(i), part)) continue;
            files.seal(talk(i), ScreenOffStore.bytes(part));
            if (i < written.size()) written.set(i, part); else written.add(part);
            n++;
        }
        while (written.size() > parts) {
            new File(dir, talk(written.size() - 1)).delete();
            written.remove(written.size() - 1);
        }
        return n;
    }

    /** a photo's text and its translation; the picture is not kept */
    public void photo(ScreenOffStore.Row row) throws IOException, GeneralSecurityException {
        if (keeps(row)) files.seal(String.format(java.util.Locale.ROOT, PHOTO, row.time), ScreenOffStore.bytes(List.of(row)));
    }

    /** The newest rows, at least this many when there are as many. */
    public Read read(int atLeast) {
        Read read = new Read();
        String[] names = dir.list((d, n) -> n.startsWith("h-") && !n.endsWith(".tmp"));
        if (names == null) return read;
        Arrays.sort(names, Collections.reverseOrder());
        //a conversation read back after a fault is written again with the next one: shown once, the later writing
        Map<String, Entry> byRow = new LinkedHashMap<>();
        int i = 0;
        for (; i < names.length && byRow.size() < atLeast; i++) {
            try {
                List<ScreenOffStore.Row> rows = ScreenOffStore.rows(files.open(names[i]));
                boolean photo = names[i].endsWith("-p0000");
                for (int k = 0; k < rows.size(); k++) {
                    ScreenOffStore.Row r = rows.get(k);
                    byRow.putIfAbsent(r.time + " " + r.mine + " " + photo + " " + r.source, new Entry(r, photo, names[i], k));
                }
            } catch (IOException | GeneralSecurityException | RuntimeException damaged) {
                read.lost++;
            }
        }
        read.more = i < names.length;
        read.entries.addAll(byRow.values());
        read.entries.sort(Comparator.comparingLong(e -> e.row.time));
        return read;
    }

    /** Another wording for a kept row. @return false when the row is no longer there */
    public boolean replace(Entry e, String text) throws IOException, GeneralSecurityException {
        if (text == null || text.trim().isEmpty() || !new File(dir, e.file).exists()) return false;
        List<ScreenOffStore.Row> rows = ScreenOffStore.rows(files.open(e.file));
        if (e.index >= rows.size()) return false;
        ScreenOffStore.Row r = rows.get(e.index);
        if (r.time != e.row.time || !java.util.Objects.equals(r.source, e.row.source)) return false;
        rows.set(e.index, new ScreenOffStore.Row(r.time, r.mine, true, r.from, r.to, r.source, text));
        files.seal(e.file, ScreenOffStore.bytes(rows));
        if (!e.photo && !text.equals(r.text)) {
            reworded.put(id(r), text);
            reworded.remove(id(rows.get(e.index)));   //back to an earlier wording: that one is the last
        }
        return true;
    }

    /** Everything goes, also what the conversation shows now. @return false when a file is left */
    public boolean clear(long now) {
        clearedAt = now;
        written.clear();
        reworded.clear();
        boolean all = ScreenOffStore.clear(dir);
        files = new ScreenOffStore(dir, key);
        return all;
    }

    private boolean keeps(ScreenOffStore.Row r) {
        return r.done && r.time > clearedAt && filled(r.source) && filled(r.text);
    }

    /** with its wording: one changed again in the conversation itself is taken as it is there */
    private static String id(ScreenOffStore.Row r) { return r.time + " " + r.mine + " " + r.source + "\n" + r.text; }

    private static boolean filled(String s) { return s != null && !s.trim().isEmpty(); }

    private String talk(int part) { return String.format(java.util.Locale.ROOT, TALK, session, part); }

    private static boolean same(List<ScreenOffStore.Row> a, List<ScreenOffStore.Row> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            ScreenOffStore.Row x = a.get(i), y = b.get(i);
            if (x.time != y.time || x.mine != y.mine || !x.source.equals(y.source) || !x.text.equals(y.text)
                    || !x.from.equals(y.from) || !x.to.equals(y.to)) return false;
        }
        return true;
    }
}
