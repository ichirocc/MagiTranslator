package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import nie.translator.rtranslator.jane.ReviewMarks;

/**
 * The record table of a photo as cards, one for each entry: its time, whose it is, what was written and the translation (no
 * Android class: tested on the desk). Only from the cells of the ruled lines (PhotoGrid). When it is not certain that every
 * time stands with its own words there are no cards: a record of another person under a name would be worse than none.
 */
final class PhotoCards {
    private PhotoCards() {}

    /** the setting, off by default until it has been seen on the phone; it reads the table cell by cell too */
    static final String KEY = "recordCards";

    /** One line of the text in a card, with its translation. */
    static final class Item {
        /** the heading of its column ("" when there is none) */
        final String heading;
        final String source;
        /** "" when it has none, "" too for what is not translated (a number) */
        final String translation;
        /** the part of the text it is (TextParts), -1 when it is two parts and cannot be translated again by itself */
        final int part;
        /** there should be a translation and there is none */
        final boolean missing;
        /** the translation is to be checked (ReviewMarks) */
        final boolean review;
        /** its words touch the edge of the photo */
        final boolean cut;
        final PhotoOverlay.Piece piece;

        Item(String heading, String source, String translation, int part, boolean missing, boolean review, boolean cut, PhotoOverlay.Piece piece) {
            this.heading = heading;
            this.source = source;
            this.translation = translation;
            this.part = part;
            this.missing = missing;
            this.review = review;
            this.cut = cut;
            this.piece = piece;
        }
    }

    static final class Card {
        /** "" when the entry has none: it is never taken from the entry above */
        String time = "", who = "", kind = "", kindTranslation = "";
        /** written outside the table (a title, a note): the last card */
        boolean outside = false;
        final List<Item> items = new ArrayList<>();
        /** every line of it, the time and the name too: which card a place in the photo belongs to */
        final List<PhotoOverlay.Piece> pieces = new ArrayList<>();
    }

    private static final String TIMES = "時刻|時間|日時|月日時刻", NAMES = "氏名|名前|お名前|利用者|利用者名|ご利用者|入居者|入居者名|入所者|患者名",
            KINDS = "項目|種別|種類|分類|区分", STAFF = "担当|担当者|記録者|記入者|記載者|職員|サイン|署名",
            TEXTS = "内容|記録|記録内容|記事|備考|特記事項|ケア内容|様子|状態|日付|居室|部屋|部屋番号";

    /** A cell's lines. */
    private static final class Cell {
        final List<Item> items = new ArrayList<>();

        String text() {
            StringBuilder b = new StringBuilder();
            for (Item i : items) b.append(i.source.trim());
            return b.toString().replaceAll("[ 　]", "");
        }

        int rows() {
            int n = 0;
            for (Item i : items) n += i.piece.rows.size();
            return n;
        }
    }

    /**
     * The cards from the top, or null when the photo has no table that is certain.
     * @param cells the entry and the column of each block of rows (PhotoGrid.order)
     * @param results the translation of each part, as for PhotoOverlay.place
     */
    static List<Card> of(List<PhotoOverlay.Piece> pieces, Map<Integer, int[]> cells, List<TextParts.Part> parts, String[] results, int width, int height) {
        if (cells == null || cells.isEmpty() || results == null || results.length != parts.size()) return null;
        List<Item> items = items(pieces, parts, results, width, height);
        if (items == null) return null;
        TreeMap<Integer, TreeMap<Integer, Cell>> entries = new TreeMap<>();
        List<Item> outside = new ArrayList<>();
        for (Item i : items) {
            int[] at = null;
            for (PhotoMarks.Row r : i.piece.rows) {
                int[] of = cells.get(r.block);
                if (at != null && (of == null || of[0] != at[0] || of[1] != at[1])) return null;   //a line of two cells
                at = of;
            }
            if (at == null) outside.add(i);
            else entries.computeIfAbsent(at[0], k -> new TreeMap<>()).computeIfAbsent(at[1], k -> new Cell()).items.add(i);
        }
        TreeMap<Integer, String> headings = headings(entries);
        int times = -1, most = 0;
        TreeMap<Integer, Integer> of = new TreeMap<>();
        for (TreeMap<Integer, Cell> entry : entries.values())
            for (Map.Entry<Integer, Cell> c : entry.entrySet())
                if (time(c.getValue().text())) of.merge(c.getKey(), 1, Integer::sum);
        for (Map.Entry<Integer, Integer> e : of.entrySet())
            if (e.getValue() > most || e.getValue() == most && headings.getOrDefault(e.getKey(), "").matches(TIMES)) {
                times = e.getKey();
                most = e.getValue();
            }
        if (most < 2 || most * 5 < entries.size() * 3) return null;
        List<Card> out = new ArrayList<>();
        for (TreeMap<Integer, Cell> entry : entries.values()) {
            Card card = new Card();
            for (Map.Entry<Integer, Cell> c : entry.entrySet()) {
                Cell cell = c.getValue();
                String heading = headings.getOrDefault(c.getKey(), ""), text = cell.text();
                for (Item i : cell.items) card.pieces.add(i.piece);
                if (c.getKey() == times) {
                    if (cell.rows() > 1 && !time(text)) return null;   //two entries that were not told apart
                    card.time = text;
                } else if (heading.matches(NAMES)) {
                    if (names(cell) > 1) return null;
                    card.who = text;
                } else if (heading.matches(KINDS) && cell.items.size() == 1) {
                    card.kind = cell.items.get(0).source.trim();
                    card.kindTranslation = cell.items.get(0).review ? "" : cell.items.get(0).translation;   //the original alone is right
                } else for (Item i : cell.items) card.items.add(new Item(heading.matches(TEXTS) ? "" : heading, i.source, i.translation, i.part,
                            i.missing && !heading.matches(STAFF), i.review, i.cut, i.piece));
            }
            out.add(card);
        }
        if (!outside.isEmpty()) {   //nothing that was read is left out
            Card card = new Card();
            card.outside = true;
            card.items.addAll(outside);
            for (Item i : outside) card.pieces.add(i.piece);
            out.add(card);
        }
        return out;
    }

    /** The heading of each column; its entry is taken out of the entries. */
    private static TreeMap<Integer, String> headings(TreeMap<Integer, TreeMap<Integer, Cell>> entries) {
        TreeMap<Integer, String> out = new TreeMap<>();
        for (Map.Entry<Integer, TreeMap<Integer, Cell>> e : entries.entrySet()) {
            int known = 0;
            for (Cell c : e.getValue().values()) if (c.text().matches(TIMES + "|" + NAMES + "|" + KINDS + "|" + STAFF + "|" + TEXTS)) known++;
            if (known < 2 || known * 2 < e.getValue().size()) continue;
            for (Map.Entry<Integer, Cell> c : e.getValue().entrySet()) out.put(c.getKey(), c.getValue().text());
            entries.remove(e.getKey());
            return out;
        }
        return out;
    }

    private static boolean time(String text) {
        return text.matches(PhotoGrid.TIME);
    }

    /** the lines of the cell that end as a name does */
    private static int names(Cell cell) {
        int n = 0;
        for (Item i : cell.items)
            for (PhotoMarks.Row r : i.piece.rows) if (r.line.text.trim().matches(".*(?:様|さん|さま|氏)")) n++;
        return n;
    }

    /** The lines of the text with their translations; null when they are no longer those read (as PhotoOverlay.place). */
    private static List<Item> items(List<PhotoOverlay.Piece> pieces, List<TextParts.Part> parts, String[] results, int width, int height) {
        List<Item> out = new ArrayList<>();
        int at = 0;
        for (PhotoOverlay.Piece p : pieces) {
            if (p.text.trim().isEmpty()) continue;
            if (at >= parts.size() || p.rows.isEmpty()) return null;
            int first = at++;
            while (at < parts.size() && parts.get(at).lead.equals(" ")) at++;
            StringBuilder source = new StringBuilder(), translation = new StringBuilder();
            boolean missing = false, any = false, review = false;
            for (int i = first; i < at; i++) {
                TextParts.Part part = parts.get(i);
                String r = results[i] == null ? "" : results[i].trim();
                source.append(i > first ? " " : "").append(part.text);
                boolean none = !part.copy && (r.isEmpty() || r.equals(part.text.trim()));
                missing |= none;
                review |= !none && !part.copy && ReviewMarks.isMarked(results[i]);
                any |= !part.copy && !none;
                translation.append(i > first ? " " : "").append(part.copy ? part.text : r);
            }
            out.add(new Item("", source.toString(), any && !missing ? translation.toString() : "", at - first == 1 && !parts.get(first).copy ? first : -1,
                    missing, review && !missing, cut(p, width, height), p));
        }
        return at == parts.size() ? out : null;
    }

    /** a line of it reaches the edge of the photo: the rest of it may be outside */
    private static boolean cut(PhotoOverlay.Piece p, int width, int height) {
        if (width <= 0 || height <= 0) return false;
        for (PhotoMarks.Row r : p.rows) {
            int size = Math.max(2, r.size() / 5);
            if (r.line.left < size || r.line.top < size || r.line.right > width - size || r.line.bottom > height - size) return true;
        }
        return false;
    }

    /** The card a place in the photo belongs to, -1 for none. */
    static int at(List<Card> cards, float x, float y) {
        for (int i = 0; i < cards.size(); i++)
            for (PhotoOverlay.Piece p : cards.get(i).pieces) {
                float[] b = p.box();
                float room = p.wordHeight / 2;
                if (x >= b[0] - room && x <= b[2] + room && y >= b[1] - room && y <= b[3] + room) return i;
            }
        return -1;
    }
}
