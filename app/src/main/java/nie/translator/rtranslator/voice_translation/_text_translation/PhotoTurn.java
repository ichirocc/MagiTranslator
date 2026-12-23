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

    private PhotoTurn() {}

    /** How much Japanese was read, each character counted by ML Kit's confidence. */
    static double score(List<PhotoFix.Char> chars) {
        double sum = 0;
        for (PhotoFix.Char c : chars) if (PhotoLines.hasJapanese(c.text)) sum += Math.max(0.01, c.sure);
        return sum;
    }

    /** The turns (degrees clockwise) worth trying after a first reading; none for a photo that reads well as it is. */
    static List<Integer> others(List<Float> lineAngles, List<PhotoFix.Char> chars) {
        List<Integer> turns = new ArrayList<>();
        if (!lineAngles.isEmpty()) {
            List<Float> size = new ArrayList<>();
            for (float a : lineAngles) size.add(Math.abs(a));
            Collections.sort(size);
            float middle = size.get(size.size() / 2);
            if (middle > 135) { turns.add(180); return turns; }
            if (middle > 45) { turns.add(90); turns.add(270); return turns; }
        }
        int japanese = 0;
        for (PhotoFix.Char c : chars) if (PhotoLines.hasJapanese(c.text)) japanese++;
        if (japanese < FEW || score(chars) / japanese < UNSURE) { turns.add(180); turns.add(90); turns.add(270); }
        return turns;
    }
}
