package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * magi.369 (setting asrTopicTerms, off by default, pending measurement): the recognizer's term table (at most
 * ParakeetHotwords.MAX_TERMS) ordered by the topic of the last minutes. The built-in term lists are written in topic
 * sections (「# --- medical ---」, care, cooking, places ...); a section whose terms were said recently is put first,
 * so its terms stay in the table when the dictionary grows past the limit. Nothing is added or taken away: only the
 * order changes, and with no topic heard the order is the dictionary's own.
 */
public final class AsrTopicTerms {
    /** setting key */
    public static final String KEY = "asrTopicTerms";
    static final long TTL_MILLIS = 180_000;
    static final int MAX_TEXTS = 8;

    static volatile boolean enabled = false;
    private static volatile List<Section> sections = null;
    private static final ArrayDeque<Object[]> texts = new ArrayDeque<>();   // {Long at, String text}

    /** one topic section of a term list: its header and its Japanese terms */
    public static final class Section {
        public final String name;
        public final List<String> terms = new ArrayList<>();
        Section(String name) { this.name = name; }
    }

    private AsrTopicTerms() {}

    /** the sections of a built-in term list (ja in the first column; header lines 「# --- name ...」) */
    public static List<Section> parse(Reader r) throws IOException {
        List<Section> out = new ArrayList<>();
        Section cur = null;
        BufferedReader b = new BufferedReader(r);
        for (String line; (line = b.readLine()) != null; ) {
            if (line.startsWith("# ---")) {
                String n = line.substring(5).replaceAll("-+\\s*$", "").trim();
                int c = n.indexOf(':');
                if (c > 0) n = n.substring(0, c);
                cur = new Section(n.length() > 40 ? n.substring(0, 40) : n);
                out.add(cur);
                continue;
            }
            if (cur == null || line.startsWith("#") || line.trim().isEmpty()) continue;
            int tab = line.indexOf('\t');
            String ja = (tab < 0 ? line : line.substring(0, tab)).trim();
            if (ja.length() >= 2 && !cur.terms.contains(ja)) cur.terms.add(ja);
        }
        return out;
    }

    static void setSections(List<Section> s) { sections = s; }
    static boolean hasSections() { return sections != null; }

    /** a final Japanese result (the same texts as AsrContextTerms: kept by rememberContext) */
    static synchronized void add(String text, long nowMillis) {
        if (text == null || text.isEmpty()) return;
        texts.addLast(new Object[]{nowMillis, text});
        while (texts.size() > MAX_TEXTS) texts.pollFirst();
    }

    static synchronized void clear() { texts.clear(); }

    private static synchronized List<String> recent(long nowMillis) {
        List<String> out = new ArrayList<>();
        for (Iterator<Object[]> it = texts.iterator(); it.hasNext(); ) {
            Object[] e = it.next();
            if (nowMillis - (Long) e[0] > TTL_MILLIS) it.remove(); else out.add((String) e[1]);
        }
        return out;
    }

    /** {@link #table(List, List, List)} with the stored sections and texts; base itself when off */
    static List<String> order(List<String> base, long nowMillis) {
        List<Section> s = sections;
        if (!enabled || s == null) return base;
        return table(base, s, recent(nowMillis));
    }

    /**
     * The list Parakeet gets: the terms of the topics heard first, then the rest, both in the dictionary's own order.
     * The same topics then give the same list, and ParakeetJa.setNames (compared by content) does not rebuild its table
     * on every part while the topic stays (a reordering alone costs a rebuild and changes nothing in the decoding: the
     * table is looked up by first piece, not walked). magi.377 (re-check): nothing is cut here. The native table skips
     * terms it cannot use (one piece, too short, a name) without counting them, and fills its 800 from further down
     * the list; a list cut at 800 left it with fewer.
     */
    public static List<String> table(List<String> base, List<Section> sections, List<String> recentTexts) {
        List<Section> top = topics(sections, recentTexts);
        if (top.isEmpty()) return base;
        java.util.Set<String> heard = new java.util.HashSet<>();
        for (Section s : top) heard.addAll(s.terms);
        List<String> first = new ArrayList<>(), rest = new ArrayList<>();
        for (String t : base) (heard.contains(t) ? first : rest).add(t);
        first.addAll(rest);
        return first;
    }

    /** the sections whose terms were said, most distinct terms first (ties: the earlier section) */
    public static List<Section> topics(List<Section> sections, List<String> recentTexts) {
        List<Section> hit = new ArrayList<>();
        List<Integer> score = new ArrayList<>();
        for (Section s : sections) {
            int n = 0;
            for (String t : s.terms) for (String x : recentTexts) if (x.contains(t)) { n++; break; }
            if (n == 0) continue;
            int i = 0;
            while (i < hit.size() && score.get(i) >= n) i++;
            hit.add(i, s);
            score.add(i, n);
        }
        return hit;
    }

    /** base with the terms of the topics heard first (only terms base has: the dictionary decides what is in it) */
    public static List<String> order(List<String> base, List<Section> sections, List<String> recentTexts) {
        List<Section> top = topics(sections, recentTexts);
        if (top.isEmpty()) return base;
        java.util.Set<String> inBase = new java.util.HashSet<>(base);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (Section s : top) for (String t : s.terms) if (inBase.contains(t)) out.add(t);
        out.addAll(base);
        return new ArrayList<>(out);
    }
}
