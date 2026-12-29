package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.File;

import ai.onnxruntime.OrtEnvironment;

/**
 * Nepali speech recognition with a model of the same file form as Parakeet ja (files/Parakeet_ne/), decoded by the same
 * native code (rtranslator-native src/parakeet.rs): the Nepali part of AI4Bharat's IndicConformer-120M (MIT), trained
 * further on care words, numbers, everyday talk and on writing nothing for Japanese speech and noise (ColabMagi, asr/). A
 * plain transducer with 40 ms frames: no duration outputs.
 *
 * The only model that hears Nepali: not downloaded or not loadable, Nepali is not recognised and the screen says so. Which
 * language a two-language part is in is decided by what this model and the other language's write (Recognizer, TwoLanguageRule).
 */
final class ParakeetNe {
    static final String TAG = "parakeet_ne";
    /** setting (on by default): Nepali parts are recognised by this model once it is downloaded */
    static final String KEY = "parakeetNe";
    /** setting (on by default, works with the Japanese model first, parakeetFirstDual): it hears a Japanese and Nepali part
     *  that is not clearly Japanese at once (Recognizer.nepaliFirstInDual) */
    static final String KEY_FIRST_DUAL = "parakeetNeFirstDual";
    /** a part whose Japanese text scores below this is heard by the Nepali model too: for Nepali speech the Japanese model
     *  also writes Japanese, scored -0.30 to -0.16 for 5% of the read sentences and 10% of the care sentences; for Japanese
     *  speech the score is below this in 0 to 5% of the parts, 19 to 41% with loud noise (ColabMagi asr/lang_app.py) */
    static final double ASK_BELOW = -0.16;
    /** there, a text of its own scored below this is not taken at once: 4 to 6 of 10 letters of such texts are wrong, and faint
     *  Japanese talk can give one. The part goes on as without this model */
    static final double TAKE_FROM = -0.5;
    /** heard before the Japanese model (setting speakerLanguage) its text is the result only from this many words and this
     *  score on: for Japanese speech of 2.5 s it wrote a word or two scored -0.5 or more in 7 of 74 parts */
    static final int CLEAR_WORDS = 3;
    static final double CLEAR_FROM = -0.3;
    static boolean clear(String text, double score) {
        return text != null && score >= CLEAR_FROM && text.trim().split("\\s+").length >= CLEAR_WORDS;
    }
    static final String DIR = "Parakeet_ne";
    static final String[] FILES = {"encoder.int8.onnx", "decoder.int8.onnx", "joint.int8.onnx", "vocab.txt", "mel_fb.bin",
            "window.bin", "config.json"};

    private ParakeetNe() {}

    static File dir(Context c) {
        return new File(c.getFilesDir(), DIR);
    }

    /** whether the model is downloaded (all files, no unpack in progress) */
    static boolean installed(File d) {
        if (new File(d, nie.translator.rtranslator.downloader.Downloader.UNPACKING).exists()) return false;
        for (String f : FILES) if (!new File(d, f).isFile()) return false;
        return true;
    }

    static boolean enabled(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, true) && installed(dir(c));
    }

    static boolean firstInDual(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_FIRST_DUAL, true) && enabled(c);
    }

    /** v2, whose encoder ParakeetTpu's file holds, told by its size */
    static boolean fitsTpu(Context c) { return new File(dir(c), "encoder.int8.onnx").length() == 137_803_425L; }

    @Nullable
    static ParakeetJa load(Context c, OrtEnvironment env) {
        ParakeetJa p = ParakeetJa.loadNative(dir(c), TAG, env);
        if (p != null) p.openTpu(c.getApplicationContext(), true);
        return p;
    }
}
