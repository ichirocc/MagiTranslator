package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A made-up record table as cards: each time with its own words, and no cards when that is not certain. */
public class PhotoCardsTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    private static final int W = 1200, H = 900, SIZE = 24;
    private static final int[] LEFT = {20, 160, 300, 420, 1040};

    /** Rows of a table; a cell may hold two lines ("a/b"); "" is an empty cell. */
    private static final class Table {
        final List<PhotoMarks.Row> rows = new ArrayList<>();
        final Map<Integer, int[]> cells = new HashMap<>();
        int block = 0, top = 40;

        Table entry(int number, String... texts) {
            int high = 1;
            for (int c = 0; c < texts.length; c++) {
                if (texts[c].isEmpty()) continue;
                block++;
                if (number >= 0) cells.put(block, new int[]{number, c});
                String[] lines = texts[c].split("/");
                high = Math.max(high, lines.length);
                for (int k = 0; k < lines.length; k++) row(lines[k], LEFT[c], top + k * 36);
            }
            top += high * 36 + 20;
            return this;
        }

        void row(String text, int left, int top) {
            List<PhotoFix.Char> chars = new ArrayList<>();
            for (int k = 0; k < text.length(); k++)
                chars.add(new PhotoFix.Char(text.substring(k, k + 1), 1, left + k * SIZE, top, left + (k + 1) * SIZE, top + SIZE, 0.9f));
            rows.add(new PhotoMarks.Row(block, new PhotoLines.Line(text, left, top, left + text.length() * SIZE, top + SIZE), chars));
        }

        List<PhotoCards.Card> cards(String untranslated) {
            List<PhotoOverlay.Piece> pieces = PhotoOverlay.pieces(rows);
            List<TextParts.Part> parts = TextParts.lines(PhotoLines.join(PhotoMarks.blocks(rows)));
            String[] results = new String[parts.size()];
            for (int i = 0; i < results.length; i++)
                results[i] = parts.get(i).copy || parts.get(i).text.equals(untranslated) ? parts.get(i).text : "<" + parts.get(i).text + ">";
            return PhotoCards.of(pieces, cells, parts, results, W, H);
        }
    }

    private static String show(List<PhotoCards.Card> cards) {
        if (cards == null) return "none";
        List<String> out = new ArrayList<>();
        for (PhotoCards.Card c : cards) {
            StringBuilder b = new StringBuilder(c.outside ? "outside" : c.time + "," + c.who + "," + c.kind);
            for (PhotoCards.Item i : c.items) b.append(";").append(i.heading.isEmpty() ? "" : i.heading + "=").append(i.source).append(i.missing ? "!" : "").append(i.cut ? "~" : "");
            out.add(b.toString());
        }
        return String.join("|", out);
    }

    private static Table table() {
        return new Table().entry(0, "時刻", "氏名", "項目", "内容", "担当")
                .entry(1, "10:30", "A様", "水分", "麦茶を150ml飲みました。", "山田")
                .entry(2, "11:15", "B様", "体温", "体温37.8℃でいつもより高めなのでこのあと/入浴を中止します。", "佐藤");
    }

    public static void main(String[] args) {
        String two = "10:30,A様,水分;麦茶を150ml飲みました。;担当=山田|11:15,B様,体温;体温37.8℃でいつもより高めなのでこのあと入浴を中止します。;担当=佐藤";
        eq(show(table().cards("")), two, "a card for each entry, the headings none of them");
        eq(show(table().entry(3, "12:30", "A様", "", "食後の薬を2錠飲みました。", "").cards("食後の薬を2錠飲みました。")), two + "|12:30,A様,;食後の薬を2錠飲みました。!", "a line without a translation");
        eq(show(table().entry(3, "", "C様", "皮膚", "かかとに赤みがあります。", "").cards("")), two + "|,C様,皮膚;かかとに赤みがあります。", "no time read: none is taken from the entry above");
        eq(show(table().entry(-1, "印刷する").cards("")), two + "|outside;印刷する", "what stands outside the table is the last card");

        Table noHeadings = new Table().entry(0, "10:30", "麦茶を飲みました。").entry(1, "11:15", "入浴を中止します。");
        eq(show(noHeadings.cards("")), "10:30,,;麦茶を飲みました。|11:15,,;入浴を中止します。", "no headings");

        Table edge = table();
        edge.block++;
        edge.cells.put(edge.block, new int[]{3, 0});
        edge.row("15:00", LEFT[0], 400);
        edge.block++;
        edge.cells.put(edge.block, new int[]{3, 3});
        edge.row("夕方にもう一度水分を", W - 10 * SIZE, 400);
        eq(show(edge.cards("")).endsWith("15:00,,;夕方にもう一度水分を~"), true, "a line that touches the edge of the photo");

        eq(show(table().entry(3, "12:30/13:30", "A様", "薬", "飲みました。", "").cards("")), "none", "two times in one entry: no cards");
        eq(show(table().entry(3, "12:30", "A様/C様", "薬", "飲みました。", "").cards("")), "none", "two names in one entry: no cards");
        eq(show(new Table().entry(0, "品名", "", "", "数", "").entry(1, "お茶", "", "", "三つ", "").entry(2, "お菓子", "", "", "二つ", "").cards("")), "none", "a table without times");
        eq(show(table().entry(3, "", "", "", "ア", "").entry(4, "", "", "", "イ", "").cards("")), "none", "too many entries without a time");
        Table none = table();
        none.cells.clear();
        eq(show(none.cards("")), "none", "no ruled lines");
        Table over = table();   //one block of two cells cannot come from PhotoGrid; were it to, there are no cards
        List<TextParts.Part> parts = TextParts.lines("ちがう文");
        eq(show(PhotoCards.of(PhotoOverlay.pieces(over.rows), over.cells, parts, new String[]{"x"}, W, H)), "none", "the text was changed to other lines");

        nie.translator.rtranslator.jane.ReviewMarks.record("<麦茶を150ml飲みました。>", true);
        List<PhotoCards.Card> cards = table().cards("");
        eq(cards.get(0).items.get(0).review, true, "a translation marked to be checked");
        eq(cards.get(1).items.get(0).review, false, "the next one is not");
        eq(PhotoCards.at(cards, LEFT[3] + 50, 40 + 56 + 10), 0, "a tap on a line opens its card");
        eq(PhotoCards.at(cards, LEFT[1] + 10, 40 + 2 * 56 + 10), 1, "a tap on a name");
        eq(PhotoCards.at(cards, 600, 800), -1, "a tap beside the table");
        System.out.println(failed == 0 ? "PhotoCardsTest: all passed" : "PhotoCardsTest: " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
