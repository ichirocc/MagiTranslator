package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.File;

/**
 * The model {@link ParakeetNe} was trained from (AI4Bharat's IndicConformer-120M, MIT), in the same file form. It keeps the
 * digits of a number said digit by digit, which the trained one leaves out (207 numbers read aloud: 74 right, 166 with it),
 * so it hears a part again when the trained one wrote three digits or more in a row (flow::ne_digits), and a short part
 * for which the trained one wrote nothing ({@link #sureOfEmpty}). Only then: other numbers it gets wrong more often, and for
 * Japanese and noise it writes something, so an unsure text of it is never taken. Without its files, memory or an answer the trained model's text stays.
 */
final class ParakeetNeBase {
    static final String TAG = "parakeet_ne_base";
    static final String DIR = "Parakeet_ne_base";

    private ParakeetNeBase() {}

    static File dir(Context c) { return new File(c.getFilesDir(), DIR); }

    static boolean installed(Context c) { return ParakeetNe.installed(dir(c)); }

    /** whether a part with this text is heard by it too */
    static boolean asks(Context c, String text) {
        try {
            return nativeDigits(text, null) && installed(c);
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    /** whether its text takes the place of {@code text}: more digits in it */
    static boolean better(String text, String base) { return nativeDigits(text, base); }

    /** a part up to this long, for which the trained model wrote nothing, is heard by it too */
    static final int EMPTY_MOST_MS = 5000;
    /** measured by the Nepali speech side: of 52 Nepali parts without a text 26 get one at -0.5 (17 all right) and 10 at -0.2
     *  (all right); 120 noises: none; 1,891 Japanese parts: 14 and none, so beside Japanese it is -0.2 */
    private static final double EMPTY_SCORE = -0.5, EMPTY_SURE = -0.5, EMPTY_SURE_TWO = -0.2;

    /** whether its text is taken where the trained model wrote nothing; {@code two}: Japanese is waited for as well */
    static boolean sureOfEmpty(boolean two, ParakeetJa.Result r) { return sureOfEmpty(two, r.text, r.score, r.ctcSure); }

    static boolean sureOfEmpty(boolean two, String text, double score, double ctcSure) {
        return !text.isEmpty() && score >= EMPTY_SCORE && ctcSure >= (two ? EMPTY_SURE_TWO : EMPTY_SURE);   //NaN: not sure
    }

    @Nullable
    static ParakeetJa load(Context c) { return ParakeetJa.loadNative(dir(c), TAG); }

    private static native boolean nativeDigits(String text, String base);
}
