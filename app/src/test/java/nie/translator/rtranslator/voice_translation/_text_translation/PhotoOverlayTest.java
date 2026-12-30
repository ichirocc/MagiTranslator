package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Where each translated line of a photo goes back on the photo. */
public class PhotoOverlayTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    /** a printed line of characters {@code size} pixels, {@code slope} pixels down for each pixel to the right */
    private static PhotoMarks.Row row(int block, String text, int left, int top, int size, double slope) {
        int right = left + text.length() * size;
        float[] c = {left, top, right, (float) (top + slope * (right - left)), right, (float) (top + size + slope * (right - left)), left, top + size};
        List<PhotoFix.Char> chars = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) chars.add(new PhotoFix.Char(text.substring(i, i + 1), 1, left + i * size, top, left + (i + 1) * size, top + size, 0.9f));
        int bottom = (int) Math.ceil(top + size + Math.max(0, slope * (right - left)));
        return new PhotoMarks.Row(block, new PhotoLines.Line(text, left, top, right, bottom), chars, c);
    }

    private static List<String> texts(List<PhotoOverlay.Placed> placed) {
        List<String> out = new ArrayList<>();
        for (PhotoOverlay.Placed p : placed) out.add(p.piece.text + "=" + p.translation);
        return out;
    }

    public static void main(String[] args) {
        //a notice: a heading, a sentence wrapped over two printed lines, a time
        List<PhotoMarks.Row> rows = Arrays.asList(
                row(0, "お知らせ", 0, 0, 30, 0),
                row(1, "明日の入浴は午後からになりますので", 0, 60, 24, 0), row(1, "よろしくお願いします。", 0, 90, 24, 0),
                row(2, "14:00", 0, 140, 24, 0));
        String text = PhotoLines.join(PhotoMarks.blocks(rows));
        List<PhotoOverlay.Piece> pieces = PhotoOverlay.pieces(rows);
        eq(pieces.size(), PhotoLines.split(text).size(), "one piece for each line of the text");
        eq(pieces.get(1).rows.size(), 2, "a wrapped sentence keeps both printed lines");
        List<TextParts.Part> parts = TextParts.lines(text);
        String[] results = {"Notice", "Bathing tomorrow is in the afternoon.", "14:00"};
        eq(texts(PhotoOverlay.place(pieces, parts, results)).toString(),
                "[お知らせ=Notice, 明日の入浴は午後からになりますのでよろしくお願いします。=Bathing tomorrow is in the afternoon.]",
                "a line without Japanese stays as it is");
        eq(PhotoOverlay.place(pieces, parts, new String[]{"Notice", "", "14:00"}).size(), 1, "a line not translated stays as it is");
        eq(PhotoOverlay.place(pieces, parts, new String[]{"Notice", "お知らせ"}).size(), 0, "nothing when the lines are no longer those read");
        String[] fixed = {"Notice", "Bathing tomorrow is in the afternoon.", "14:00"};
        eq(PhotoOverlay.place(pieces, TextParts.lines(text.replace("午後", "午前")), fixed).size(), 2, "a corrected line keeps its place");

        //the strip around two tilted printed lines follows their slant and holds all their corners
        double slope = Math.tan(Math.toRadians(3));
        List<PhotoMarks.Row> tilted = Arrays.asList(row(0, "明日の入浴は午後からになりますので", 0, 0, 24, slope), row(0, "よろしく。", 0, 30, 24, slope));
        float[] c = PhotoOverlay.around(tilted);
        eq(Math.round(Math.toDegrees(Math.atan2(c[3] - c[1], c[2] - c[0])) * 10) / 10.0, 3.0, "the strip has the slant of the lines");
        boolean inside = true;
        double ux = Math.cos(Math.toRadians(3)), uy = Math.sin(Math.toRadians(3));
        for (PhotoMarks.Row r : tilted)
            for (int i = 0; i < 8; i += 2) {
                double a = (r.corners[i] - c[0]) * ux + (r.corners[i + 1] - c[1]) * uy, n = -(r.corners[i] - c[0]) * uy + (r.corners[i + 1] - c[1]) * ux;
                double len = Math.hypot(c[2] - c[0], c[3] - c[1]), tall = Math.hypot(c[6] - c[0], c[7] - c[1]);
                inside &= a > -0.01 && a < len + 0.01 && n > -0.01 && n < tall + 0.01;
            }
        eq(inside, true, "every corner of the lines is inside the strip");
        eq(Math.round(Math.hypot(c[6] - c[0], c[7] - c[1])), 54L, "as high as both lines, not as their box on the photo");

        //a time stands before the first of two printed lines: the strip of the sentence would paint it over
        List<PhotoMarks.Row> beside = Arrays.asList(row(0, "20:30", 0, 0, 24, 0), row(1, "夕食のあとに痛みがあると話されたので、", 160, 0, 24, 0), row(1, "看護師に報告し、様子を見る。", 0, 30, 24, 0));
        String[] said = {"20:30", "Told the nurse."};
        eq(PhotoOverlay.pieces(beside).size(), 2, "a time and a wrapped sentence");
        eq(PhotoOverlay.place(PhotoOverlay.pieces(beside), TextParts.lines(PhotoLines.join(PhotoMarks.blocks(beside))), said).size(), 0, "a sentence whose strip holds a time stays as it is");
        List<PhotoMarks.Row> stay = new ArrayList<>();
        PhotoOverlay.place(PhotoOverlay.pieces(beside), TextParts.lines(PhotoLines.join(PhotoMarks.blocks(beside))), said, stay);
        eq(stay.size(), 2, "both its printed lines are framed, the time is not");
        stay.clear();
        PhotoOverlay.place(pieces, parts, new String[]{"Notice", "", "14:00"}, stay);
        eq(stay.size(), 2, "a sentence without a translation is framed");
        stay.clear();
        PhotoOverlay.place(pieces, parts, results, stay);
        eq(stay.size(), 0, "nothing is framed when every line has its translation");
        List<PhotoMarks.Row> apart = Arrays.asList(row(0, "20:30", 0, 0, 24, 0), row(1, "夕食のあとに痛みがあると話されたので、", 160, 0, 24, 0), row(1, "看護師に報告し、様子を見る。", 160, 30, 24, 0));
        eq(PhotoOverlay.place(PhotoOverlay.pieces(apart), TextParts.lines(PhotoLines.join(PhotoMarks.blocks(apart))), said).size(), 1, "a time in its own column hinders nothing");

        //a line that starts with a misread time is two parts: the lines after it keep their places
        List<PhotoMarks.Row> timed = Arrays.asList(row(0, "17:0口 入浴", 0, 0, 24, 0), row(1, "散歩の記録", 0, 60, 24, 0));
        eq(texts(PhotoOverlay.place(PhotoOverlay.pieces(timed), TextParts.lines("17:0口 入浴\n散歩の記録"), new String[]{"17:0口", "Bathing", "Walks"})).toString(), "[散歩の記録=Walks]", "a misread time on a line");

        //small words and vertical writing stay as they are
        List<PhotoMarks.Row> small = Arrays.asList(row(0, "小さな字です", 0, 0, 8, 0));
        eq(PhotoOverlay.place(PhotoOverlay.pieces(small), TextParts.lines("小さな字です"), new String[]{"Small letters"}).size(), 0, "words lower than " + PhotoOverlay.SMALLEST_WORDS + " px stay");
        List<PhotoFix.Char> none = new ArrayList<>();
        PhotoMarks.Row down = new PhotoMarks.Row(0, new PhotoLines.Line("縦書きの文", 0, 0, 30, 150), none);
        eq(PhotoOverlay.place(PhotoOverlay.pieces(Arrays.asList(down)), TextParts.lines("縦書きの文"), new String[]{"Vertical"}).size(), 0, "vertical writing stays");

        System.out.println(failed == 0 ? "all ok" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
