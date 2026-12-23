package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * magi.443: whether a photo should be read again turned round (no Android class: tested on the desk). A sheet lying
 * upside down on the table is photographed upside down, and the phone cannot know it.
 */
final class PhotoTurn {
    /** below this average confidence the text may be the wrong way up; reading once more only costs time */
    static final float UNSURE = 0.65f;
    static final int FEW = 4;
    /** a character below this is a doubtful one; with this share of them the reading is a poor one, whatever the average */
    static final float DOUBTFUL = 0.5f;
    static final float DOUBTFUL_SHARE = 0.3f;

    private PhotoTurn() {}

    /** How much Japanese was read, each character counted by ML Kit's confidence. */
    static double score(List<PhotoFix.Char> chars) {
        double sum = 0;
        for (PhotoFix.Char c : chars) if (PhotoLines.hasJapanese(c.text)) sum += Math.max(0.01, c.sure);
        return sum;
    }

    /** Enough Japanese, and ML Kit is sure of it. */
    static boolean readsWell(List<PhotoFix.Char> chars) {
        int japanese = 0, doubtful = 0;
        for (PhotoFix.Char c : chars) if (PhotoLines.hasJapanese(c.text)) {
            japanese++;
            if (c.sure < DOUBTFUL) doubtful++;
        }
        return japanese >= FEW && score(chars) / japanese >= UNSURE && doubtful < japanese * DOUBTFUL_SHARE;
    }

    /** The middle slant of the lines, 0 (upright) to 180. */
    private static float slant(List<Float> lineAngles) {
        if (lineAngles.isEmpty()) return 0;
        List<Float> size = new ArrayList<>();
        for (float a : lineAngles) size.add(Math.abs(a));
        Collections.sort(size);
        return size.get(size.size() / 2);
    }

    /** The photo needs no other turn than this one. */
    static boolean settled(List<Float> lineAngles, List<PhotoFix.Char> chars) {
        return readsWell(chars) && slant(lineAngles) <= 45;
    }

    /**
     * The turns (degrees clockwise) to try after a first reading, the likely ones first, until one is settled(); none
     * for a photo that reads well as it is. Magi.444: the whole circle in steps of 30 degrees.
     */
    static List<Integer> others(List<Float> lineAngles, List<PhotoFix.Char> chars) {
        List<Integer> turns = new ArrayList<>();
        if (settled(lineAngles, chars)) return turns;
        float slant = slant(lineAngles);
        int[] order = slant > 45 && slant <= 135 ? new int[]{90, 270, 180} : new int[]{180, 90, 270};
        for (int t : order) turns.add(t);
        for (int t : new int[]{30, 330, 60, 300, 120, 240, 150, 210}) turns.add(t);
        return turns;
    }
}
