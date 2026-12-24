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

    /** Latin letters half as wide as high, others (kana, kanji) square */
    private static final PhotoFit.Measure M = (text, size) -> {
        float w = 0;
        for (char c : text.toCharArray()) w += c < 0x3000 ? 0.5f : 1f;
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
        eq(Math.round(cut.size), 11, "cut at the smallest size");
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
        //a cell that had to be cut does not pull the others down to the smallest size
        eq(PhotoFit.tall(3, 10), 33.0f, "three lines are 1 + 2 x 1.15 sizes high");
        if (failed > 0) {
            System.out.println(failed + " FAILED");
            System.exit(1);
        }
        System.out.println("all ok");
    }
}
