package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.Arrays;
import java.util.List;

/** The numbered list under a photo, and which words its edge cuts. */
public class PhotoListTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    private static final PhotoFit.Measure M = (text, size) -> text.length() * 0.5f * size;

    private static String show(List<PhotoList.Entry> entries) {
        StringBuilder sb = new StringBuilder();
        for (PhotoList.Entry e : entries) sb.append(e.number).append(':').append(String.join("/", e.lines)).append(' ');
        return sb.toString().trim();
    }

    /** a line from (x, y), {@code len} long and {@code high} high, at {@code degrees} */
    private static float[] line(double x, double y, double len, double high, double degrees) {
        double a = Math.toRadians(degrees), ux = Math.cos(a), uy = Math.sin(a);
        return new float[]{(float) x, (float) y, (float) (x + len * ux), (float) (y + len * uy),
                (float) (x + len * ux - high * uy), (float) (y + len * uy + high * ux), (float) (x - high * uy), (float) (y + high * ux)};
    }

    public static void main(String[] args) {
        List<String> texts = Arrays.asList("walks with a cane", "do not give the medicine\n(cut)", "sleeps");
        eq(show(PhotoList.entries(texts, 100, 1000, 10, M)), "1:walks with a cane 2:do not give the/medicine/(cut) 3:sleeps", "numbered in order, whole, the note on its own line");
        //10+7, then 10+2*11.5+7
        eq(show(PhotoList.entries(texts, 100, 57, 10, M)), "1:walks with a cane 2:do not give the/medicine/(cut)", "what does not fit is left out whole");
        eq(show(PhotoList.entries(texts, 100, 50, 10, M)), "1:walks with a cane", "never a part of a translation");
        eq(show(PhotoList.entries(texts, 100, 5, 10, M)), "", "no room at all");
        eq(show(PhotoList.entries(Arrays.<String>asList(), 100, 500, 10, M)), "", "nothing to list");

        eq(PhotoList.cutByEdge(line(100, 100, 500, 20, 0), 20, 1000, 800), false, "words inside the photo");
        eq(PhotoList.cutByEdge(line(100, 100, 897, 20, 0), 20, 1000, 800), true, "the end at the right edge");
        eq(PhotoList.cutByEdge(line(2, 100, 500, 20, 0), 20, 1000, 800), true, "the start at the left edge");
        eq(PhotoList.cutByEdge(line(20, 100, 960, 20, 0), 20, 1000, 800), false, "a margin of one letter is no cut");
        eq(PhotoList.cutByEdge(line(100, 1, 500, 20, 0), 20, 1000, 800), false, "a whole line along the top edge");
        eq(PhotoList.cutByEdge(line(100, 100, 700, 20, 90), 20, 1000, 800), true, "a line running down to the bottom edge");
        eq(PhotoList.cutByEdge(line(500, 400, 496, 20, 3), 20, 1000, 800), true, "a slanting line that ends at the right edge");
        eq(PhotoList.cutByEdge(line(998, 400, 500, 20, 180), 20, 1000, 800), true, "upside down: its start at the right edge");
        if (failed > 0) throw new AssertionError(failed + " failed");
        System.out.println("PhotoListTest passed");
    }
}
