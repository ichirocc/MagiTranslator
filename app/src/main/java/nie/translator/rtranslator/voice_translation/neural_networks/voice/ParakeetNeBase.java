package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.File;

/**
 * The model {@link ParakeetNe} was trained from (AI4Bharat's IndicConformer-120M, MIT), in the same file form. It keeps the
 * digits of a number said digit by digit, which the trained one leaves out (207 numbers read aloud: 74 right, 166 with it),
 * so it hears a part again when the trained one wrote three digits or more in a row (flow::ne_digits). Only then: other
 * numbers it gets wrong more often, and for Japanese and noise it writes something, so it never says which language a part
 * is in. Without its files, memory or an answer the trained model's text stays.
 */
final class ParakeetNeBase {
    static final String TAG = "parakeet_ne_base";
    static final String DIR = "Parakeet_ne_base";

    private ParakeetNeBase() {}

    static File dir(Context c) { return new File(c.getFilesDir(), DIR); }

    /** whether a part with this text is heard by it too */
    static boolean asks(Context c, String text) {
        try {
            return nativeDigits(text, null) && ParakeetNe.installed(dir(c));
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    /** whether its text takes the place of {@code text}: more digits in it */
    static boolean better(String text, String base) { return nativeDigits(text, base); }

    @Nullable
    static ParakeetJa load(Context c) { return ParakeetJa.loadNative(dir(c), TAG); }

    private static native boolean nativeDigits(String text, String base);
}
