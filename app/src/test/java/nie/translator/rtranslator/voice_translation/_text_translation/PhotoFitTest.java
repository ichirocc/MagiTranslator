package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.Arrays;
import java.util.List;

/** A translation put in the place of the words it translates on a photo: kept as high, smaller, wrapped, or cut. */
public class PhotoFitTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    /** Latin letters half as wide as high, others (kana, kanji) square, Devanagari signs and virama no width */
    private static final PhotoFit.Measure M = (text, size) -> {
        float w = 0;
        for (char c : text.toCharArray()) {
            int t = Character.getType(c);
            w += t == Character.NON_SPACING_MARK || t == Character.COMBINING_SPACING_MARK ? 0 : c < 0x3000 ? 0.5f : 1f;
        }
        return w * size;
    };

    public static void main(String[] args) {
        //fits at the height of the words: kept
        eq(PhotoFit.fit("rice 7:30", 200, 30, 20, M).toString(), "20:rice 7:30", "a short translation keeps the height");
        //a little too long: smaller on one line
        eq(PhotoFit.fit("blood pressure", 120, 24, 20, M).toString(), "17:blood pressure", "a little too long: smaller, one line");
        //much too long for one line: wrapped at spaces, as large as the box allows
        eq(PhotoFit.fit("walks to the washroom with a cane", 160, 60, 20, M).toString(), "18:walks to the/washroom with a/cane", "wrapped at spaces");
        //no room: cut with … at the smallest size
        PhotoFit.Fit cut = PhotoFit.fit("the family asked for no further treatment of the illness", 120, 20, 20, M);
        eq(cut.cut, true, "too long for the box: marked as cut");
        eq(cut.lines.size(), 1, "only the lines the box holds");
        eq(cut.lines.get(0).endsWith(PhotoFit.CUT), true, "the last line ends in …");
        eq(Math.round(cut.size), 14, "cut at the smallest size");
        //Japanese is wrapped between characters, a closing mark not at the start of a line
        eq(PhotoFit.fit("口の中を確認する。", 80, 50, 20, M).toString(), "16:口の中を確/認する。", "Japanese between characters");
        //a closing mark is not put at the start of a line: the character before it goes down with it
        eq(PhotoFit.wrap("確認する。", 80, 20, M).toString(), "[確認す, る。]", "。 not at the start of a line");
        //a word longer than the box is cut between characters rather than lost
        eq(PhotoFit.fit("supercalifragilistic", 40, 12, 20, M).cut, true, "a long word is cut, not lost");
        //empty
        eq(PhotoFit.fit("  ", 100, 20, 20, M).lines.isEmpty(), true, "nothing to draw");
        //a table column: all cells at the smallest size any needed
        List<PhotoFit.Fit> col = PhotoFit.sameSize(Arrays.asList("rice", "blood pressure", "pulse"), new float[]{120, 120, 120}, new float[]{24, 24, 24}, 20, M);
        eq(col.toString(), "[17:rice, 17:blood pressure, 17:pulse]", "one size in a table column");
        eq(PhotoFit.tall(3, 10), 33.0f, "three lines are 1 + 2 x 1.15 sizes high");

        // ===== the desk check of the app (docs/CONSULT.md 7) =====
        //1. what does not fit is marked cut (not drawn on the photo), and is never cut inside a number
        eq(PhotoFit.fit("今夜は服用せず。", 70, 12, 20, M).cut, true, "a ban too long for the box: cut, so not drawn");
        eq(PhotoFit.fit("औषधि खानु हुँदैन", 50, 12, 20, M).cut, true, "a Nepali ban too long: cut, so not drawn");
        PhotoFit.Fit ml = PhotoFit.fit("150ml", 20, 12, 20, M);
        eq(ml.cut + " " + ml.lines.get(0).contains("15"), "true false", "150ml is not cut to 15");
        PhotoFit.Fit bp = PhotoFit.fit("138/84", 24, 12, 20, M);
        eq(bp.cut + " " + bp.lines.get(0).contains("138"), "true false", "138/84 is not cut to 138");
        //2. a number stays with its / . and unit on one line
        PhotoFit.Fit bp2 = PhotoFit.fit("血圧は138/84mmHgです。", 60, 48, 20, M);
        eq(String.join("|", bp2.lines).contains("138/84mmHg"), true, "138/84mmHg on one line: " + bp2);
        eq(PhotoFit.fit("朝に10錠を飲む。", 70, 60, 20, M).toString(), "18:朝に/10錠を/飲む。", "10錠 on one line");
        eq(PhotoFit.pieces("3〜5日後に2時間半").toString(), "[3〜5日後, に, 2時間半]", "a number and its Japanese unit are one piece");
        eq(PhotoFit.pieces("0.25mgと7:30").toString(), "[0.25mg, と, 7:30]", "numbers with their point, colon and unit are one piece");
        //3. a Devanagari letter made of several characters is not broken
        PhotoFit.Fit conj = PhotoFit.fit("कार्यक्रमहरूसम्बन्धी", 40, 60, 20, M);
        boolean whole = !conj.cut;
        for (String line : conj.lines) if (line.endsWith("्") || (!line.isEmpty() && Character.getType(line.charAt(0)) == Character.NON_SPACING_MARK)
                || (!line.isEmpty() && Character.getType(line.charAt(0)) == Character.COMBINING_SPACING_MARK)) whole = false;
        eq(whole, true, "no line starts with a vowel sign or ends in a virama: " + conj);
        eq(PhotoFit.pieces("क्रम").toString(), "[क्र, म]", "a conjunct joined by its virama is one piece");
        //4. a cell that had to be cut does not pull the others down to the smallest size
        List<PhotoFit.Fit> col2 = PhotoFit.sameSize(Arrays.asList("rice", "the family asked for no further treatment of the illness", "pulse"),
                new float[]{120, 120, 120}, new float[]{24, 24, 24}, 20, M);
        eq(col2.get(1).cut + " " + Math.round(col2.get(0).size) + " " + Math.round(col2.get(2).size), "true 20 20", "a cut cell keeps the others large: " + col2);
        //5. a word too long for a line is broken between its letters and the sizes between are tried
        PhotoFit.Fit sp = PhotoFit.fit("見本 花子さんは今夜薬を飲んでいません。", 120, 72, 20, M);
        eq(sp.cut + " " + (sp.size >= 17 - 1e-3f), "false true", "a long word among spaces: " + sp);
        //6. a box lower than the smallest size: does not fit
        eq(PhotoFit.fit("飲む", 80, 8, 20, M).cut, true, "a box lower than the smallest size: cut");
        //closing marks, small kana and the long vowel are not put at the start of a line; an opening mark not at the end
        eq(PhotoFit.wrap("あいうえっか", 80, 20, M).toString(), "[あいう, えっか]", "small っ not at the start of a line");
        eq(PhotoFit.wrap("あいう「え」", 80, 20, M).toString(), "[あいう, 「え」]", "「 not at the end of a line");
        //a line break of the translation starts a new line, each part wrapped on its own (CONSULT 7, before step 3)
        eq(PhotoFit.fit("朝の薬\n昼の薬", 200, 60, 20, M).toString(), "20:朝の薬/昼の薬", "a line break is a new line");
        PhotoFit.Fit vi = PhotoFit.fit("Uống sáng\nUống tối", 70, 60, 20, M);
        eq(vi.toString(), "17:Uống/sáng/Uống tối", "words are not broken, and not joined across a line break");
        //a number and its unit stay on one line also where a space stands between them
        eq(PhotoFit.wrap("Sốt 38,5 độ", 85, 20, M).toString(), "[Sốt, 38,5 độ]", "38,5 độ on one line");
        eq(PhotoFit.wrap("Uống 10 viên thuốc", 100, 20, M).toString(), "[Uống, 10 viên, thuốc]", "10 viên on one line");
        eq(PhotoFit.wrap("Sốt 38,5 độ", 50, 20, M).toString(), "[Sốt, 38,5, độ]", "in a box too narrow for both they part");
        if (failed > 0) {
            System.out.println(failed + " FAILED");
            System.exit(1);
        }
        System.out.println("all ok");
    }
}
