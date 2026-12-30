package nie.translator.rtranslator.bigtr;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The last sentences of the conversation the large model translated itself, handed to it with the next one: who is
 *  spoken of is often said only there. In memory for a few minutes, never logged. Plain Java, tested. */
public final class Said {
    static final int TURNS = 3, LETTERS = 300;
    static final long KEEP_MS = 5 * 60_000;

    private static final class Turn {
        final String src, tgt, text, out;
        final long at;
        Turn(String src, String tgt, String text, String out, long at) { this.src = src; this.tgt = tgt; this.text = text; this.out = out; this.at = at; }
    }

    private final ArrayDeque<Turn> turns = new ArrayDeque<>();

    public synchronized void add(String src, String tgt, String text, String out, long now) {
        turns.addLast(new Turn(src, tgt, text, out, now));
        while (turns.size() > TURNS) turns.removeFirst();
    }

    /** oldest first, of the same two languages; the newest that fit into {@link #LETTERS}, both sides counted */
    public synchronized List<Map<String, Object>> rows(String src, String tgt, long now) {
        turns.removeIf(t -> now - t.at > KEEP_MS);
        List<Map<String, Object>> out = new ArrayList<>();
        int letters = 0;
        for (java.util.Iterator<Turn> i = turns.descendingIterator(); i.hasNext(); ) {
            Turn t = i.next();
            if (!(t.src.equals(src) && t.tgt.equals(tgt) || t.src.equals(tgt) && t.tgt.equals(src))) continue;
            letters += t.text.length() + t.out.length();
            if (letters > LETTERS) break;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("src", t.src);
            m.put("text", t.text);
            m.put("tgt", t.tgt);
            m.put("out", t.out);
            out.add(0, m);
        }
        return out;
    }

    public synchronized void clear() { turns.clear(); }
}
