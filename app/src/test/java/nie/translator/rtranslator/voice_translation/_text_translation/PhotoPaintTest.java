package nie.translator.rtranslator.voice_translation._text_translation;

/** The words in a box of a photo covered with their background: shade kept, ruled lines kept, light writing on dark. */
public class PhotoPaintTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    private static int grey(int v) {
        return 0xFF000000 | v << 16 | v << 8 | v;
    }

    private static String hex(int c) {
        return String.format("%06X", c & 0xFFFFFF);
    }

    /** a box w x h of paper {@code paper} with a block of writing {@code ink} in the middle */
    private static int[] page(int w, int h, int paper, int ink) {
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            boolean letter = y >= h / 4 && y < h * 3 / 4 && x >= w / 5 && x < w * 4 / 5 && (x / 3) % 2 == 0;
            px[y * w + x] = letter ? ink : paper;
        }
        return px;
    }

    private static int inkLeft(int[] px, int paper) {
        int n = 0;
        for (int c : px) if (Math.abs(((c >> 8) & 255) - ((paper >> 8) & 255)) > 24) n++;
        return n;
    }

    public static void main(String[] args) {
        int w = 60, h = 20;
        //dark writing on light paper: the colours, and nothing of the writing left
        int[] px = page(w, h, grey(240), grey(30));
        PhotoPaint.Colours c = PhotoPaint.colours(px, w, h);
        eq(hex(c.paper) + " " + hex(c.ink), "F0F0F0 1E1E1E", "paper and writing told apart");
        eq(hex(c.text()), "1E1E1E", "the translation in the colour of the writing");
        eq(inkLeft(PhotoPaint.cover(px, w, h), grey(240)), 0, "the writing is covered");
        eq(px[h / 2 * w + w / 2 - 1 - (w / 2 - 1) % 6], grey(30), "the photo itself is not changed");

        //light writing on a dark screen: the larger share is the background
        px = page(w, h, grey(20), grey(250));
        c = PhotoPaint.colours(px, w, h);
        eq(hex(c.paper) + " " + hex(c.ink), "141414 FAFAFA", "light writing on a dark screen");
        eq(inkLeft(PhotoPaint.cover(px, w, h), grey(20)), 0, "light writing covered with the dark background");

        //paper that gets darker from top to bottom: each row keeps its shade
        px = page(w, h, grey(240), grey(30));
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (px[y * w + x] != grey(30)) px[y * w + x] = grey(240 - 2 * y);
        int[] out = PhotoPaint.cover(px, w, h);
        int topShade = out[w / 2] & 255, bottomShade = out[(h - 1) * w + w / 2] & 255;
        eq(topShade > bottomShade + 25, true, "shade kept from top to bottom (" + topShade + " > " + bottomShade + ")");

        //a ruled line through the box and a ruled line down its side stay
        px = page(w, h, grey(240), grey(30));
        for (int x = 0; x < w; x++) px[(h - 2) * w + x] = grey(60);
        for (int y = 0; y < h; y++) px[y * w + 1] = grey(60);
        out = PhotoPaint.cover(px, w, h);
        eq(hex(out[(h - 2) * w + w / 2]), "3C3C3C", "a ruled line across the box stays");
        eq(hex(out[(h / 2) * w + 1]), "3C3C3C", "a ruled line down the box stays");
        int left = 0;
        for (int y = 0; y < h - 2; y++) for (int x = 2; x < w; x++) if ((out[y * w + x] & 255) < 200) left++;
        eq(left, 0, "the writing between the lines is covered");

        //one colour: nothing to cover
        px = page(w, h, grey(200), grey(200));
        eq(PhotoPaint.ink(px, w, h)[h / 2 * w + w / 2], false, "a plain box has no writing");

        //writing too close to its background: the translation in black or white
        eq(hex(new PhotoPaint.Colours(grey(240), grey(200)).text()), "000000", "faint writing on light paper: black");
        eq(hex(new PhotoPaint.Colours(grey(40), grey(70)).text()), "FFFFFF", "faint writing on dark: white");

        //a yellow band (a marked row) stays yellow
        int yellow = 0xFFF5E27A;
        px = page(w, h, yellow, grey(30));
        out = PhotoPaint.cover(px, w, h);
        eq(hex(out[h / 2 * w + w / 2]), hex(yellow), "a yellow band stays yellow");

        //the room to the right: blank paper up to a ruled line, and up to the next words
        w = 100; h = 20;
        px = new int[w * h];
        java.util.Arrays.fill(px, grey(240));
        for (int y = 0; y < h; y++) px[y * w + 70] = grey(60);
        px[5 * w + 40] = grey(60);   //a speck
        eq(PhotoPaint.room(px, w, h, 20, grey(240)), 70, "room up to a ruled line, a speck does not stop it");
        for (int y = 5; y < 15; y++) for (int x = 50; x < 55; x++) px[y * w + x] = grey(30);
        eq(PhotoPaint.room(px, w, h, 20, grey(240)), 50, "room up to the next words");
        java.util.Arrays.fill(px, grey(240));
        eq(PhotoPaint.room(px, w, h, 20, grey(240)), 100, "blank to the end");

        //the shadow of a hand over the right half: all the writing is covered, the light half stays light, the shadow dark
        w = 240; h = 40;
        px = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            boolean stroke = y > 8 && y < 32 && x % 20 < 4 || y > 18 && y < 22 && x % 20 < 14;
            px[y * w + x] = grey((int) ((stroke ? 35 : 238) * (x < 120 ? 1 : 0.55)));
        }
        out = PhotoPaint.cover(px, w, h);
        int wrong = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (Math.abs(x - 120) > 8 && Math.abs((out[y * w + x] & 255) - (x < 120 ? 238 : 130)) > 6) wrong++;
        eq(wrong, 0, "writing half in a shadow is covered, the shadow stays");
        eq(PhotoPaint.lightness(PhotoPaint.colours(px, w, h).text()) < 0.1f, true, "its translation is dark, as the writing");

        //thin strokes with soft edges: the translation in the colour of the pen, not of the edges
        px = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = grey(y < 8 || y > 32 || x % 12 > 2 ? 240 : x % 12 == 1 ? 40 : 110);
        eq(hex(PhotoPaint.colours(px, w, h).text()), "282828", "the colour of the middle of a thin stroke");

        System.out.println(failed == 0 ? "PhotoPaintTest: all ok" : "PhotoPaintTest: " + failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
