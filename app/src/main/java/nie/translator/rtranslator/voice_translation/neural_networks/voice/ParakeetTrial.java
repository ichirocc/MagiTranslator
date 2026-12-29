package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;

import androidx.annotation.Nullable;

/** The door the trial screens (another package) use into the installed Japanese speech model. */
public final class ParakeetTrial {
    private ParakeetTrial() {}

    /** see {@link ParakeetJa#fitsTpu} */
    public static boolean fitsTpu(Context c) { return ParakeetJa.fitsTpu(c); }

    /** see {@link ParakeetJa#textsFromEncoded} */
    @Nullable
    public static String[] textsFromEncoded(Context c, float[][] enc, int d, int[] frames) {
        return ParakeetJa.textsFromEncoded(c, enc, d, frames);
    }
}
