package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.Locale;

/**
 * Vietnamese speech recognition by VietASR (zzasdf/viet_iter3_pseudo_label on Hugging Face, Apache-2.0): a Zipformer
 * transducer of 68 million weights, trained further on medical talk (ColabMagi asr/vi_train.py) and run by the native code
 * (rtranslator-native src/zipformer.rs) from files/VietASR_v2/VietASR/,
 * or while that is not there the version before that training from files/VietASR/ (deleting the new one goes back to it).
 * Word errors on read speech, medical talk and dialects: 6 / 12 / 8%, before that training 8 / 14 / 10%, the built-in
 * Whisper 21 / 39 / 27%.
 *
 * Used for Vietnamese parts in place of the built-in Whisper once it is downloaded and the setting is on. A Japanese and
 * Vietnamese part the Japanese model is not sure of is heard by this model before Whisper (vietAsrFirstDual); in the other
 * two-language parts Whisper decides the language as before, and a part it gives to Vietnamese gets this model's text.
 * Off, not downloaded or not loadable: Whisper as before.
 *
 * It writes capitals only, no punctuation, and numbers as words: {@link #written} makes small letters of them, and the
 * numbers become digits before the translation as those Whisper writes as words do (ViNormalizer).
 */
final class VietAsr {
    static final String TAG = "viet_asr";
    /** setting (on by default): Vietnamese parts are recognised by this model once it is downloaded */
    static final String KEY = "vietAsr";
    /** setting (on by default, works with the Japanese model first, parakeetFirstDual): it hears a Japanese and Vietnamese
     *  part that is not clearly Japanese before the built-in Whisper (Recognizer.vietnameseFirstInDual) */
    static final String KEY_FIRST_DUAL = "vietAsrFirstDual";
    /** there, a text of at least this many words scored at least TAKE_FROM is Vietnamese speech. Fitted on one half of 2,108
     *  parts and checked on the other (ColabMagi asr/lang_vi.py), Whisper alone -> with this: Vietnamese speech told to be
     *  Vietnamese 91 -> 95%, its words wrong 31 -> 11%, Japanese speech taken for Vietnamese 0 of 471 before and after */
    static final int TAKE_WORDS = 3;
    static final double TAKE_FROM = -0.3;
    /** the same over a sure Japanese text of a part that sounds Vietnamese: more of it, because staff speak Japanese with a
     *  Vietnamese accent too. ColabMagi asr/vi_accent.py, 297 such sure Japanese texts (synthetic voices): with TAKE_FROM 10
     *  became Vietnamese, with this 3; of 345 Vietnamese parts of 1 to 4 s, 12 instead of 21 are taken for Japanese */
    static final double TAKE_OVER_SURE = -0.2;
    /** the version before, and the folder in the zip of the version trained further, which unpacks into DIR_NEW */
    static final String DIR = "VietASR";
    static final String DIR_NEW = "VietASR_v2";
    /** what the names of its files start with (kept from the first version, one download per file) */
    static final String PREFIX = "VietASR_";
    static final String[] FILES = {"encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"};

    static final class Result {
        final String text;
        /** average log probability of the written tokens (like Whisper's score: 0 sure, negative less so); 0 when empty */
        final double score;
        final long featMs, encMs, decMs;
        final int tokens;

        Result(String text, double score, long featMs, long encMs, long decMs, int tokens) {
            this.text = text; this.score = score; this.featMs = featMs; this.encMs = encMs; this.decMs = decMs; this.tokens = tokens;
        }

        /** enough of it, and sure enough, to be Vietnamese speech (it writes some words for Japanese speech too) */
        boolean clear(double from) {
            return score >= from && text.split(" ").length >= TAKE_WORDS;
        }
    }

    private volatile long handle;

    /** the folder it was loaded from */
    final File from;

    private VietAsr(long handle, File from) {
        this.handle = handle;
        this.from = from;
    }

    static File dir(Context c) {
        return dir(c.getFilesDir());
    }

    /** the version trained further once it is complete, else the version before */
    static File dir(File files) {
        File v2 = new File(new File(files, DIR_NEW), DIR);
        return installed(v2) ? v2 : new File(files, DIR);
    }

    /** whether the model is downloaded (all files, no unpack in progress) */
    static boolean installed(File d) {
        if (new File(d, nie.translator.rtranslator.downloader.Downloader.UNPACKING).exists()) return false;
        for (String f : FILES) if (!new File(d, PREFIX + f).isFile()) return false;
        return true;
    }

    static boolean enabled(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, true) && installed(dir(c));
    }

    static boolean firstInDual(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_FIRST_DUAL, true) && enabled(c);
    }

    /** null when it cannot be loaded (logged) */
    @Nullable
    static VietAsr load(Context c) {
        long t0 = System.currentTimeMillis(), h = 0;
        File d = dir(c);
        try {
            if (nie.translator.rtranslator.tools.NativeLibs.isRust()) h = nativeLoad(d.getPath(), PREFIX);
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "not in the native library");
        }
        if (h == 0) { Log.w(TAG, "not loaded"); return null; }
        Log.i(TAG, "loaded in " + (System.currentTimeMillis() - t0) + " ms, " + (d.getParentFile() != null && DIR_NEW.equals(d.getParentFile().getName()) ? "v2" : "v1"));
        return new VietAsr(h, d);
    }

    /** recognises 16 kHz mono audio; null on an error (logged) */
    @Nullable
    Result transcribe(float[] pcm) {
        double[] st = new double[6];
        String text = nativeTranscribe(handle, pcm, st);
        if (text == null) { Log.w(TAG, "native decoding failed"); return null; }
        if (st[5] > 0) Log.i(TAG, "one word on a sound without a voice: dropped");
        return new Result(written(text), st[0], (long) st[1], (long) st[2], (long) st[3], (int) st[4]);
    }

    /** the model's capitals as a sentence: small letters, the first one a capital */
    static String written(String s) {
        String t = s.trim().toLowerCase(Locale.ROOT);
        return t.isEmpty() ? "" : t.substring(0, 1).toUpperCase(Locale.ROOT) + t.substring(1);
    }

    void close() {
        nativeFree(handle);
        handle = 0;
    }

    private static native long nativeLoad(String dir, String prefix);
    private static native String nativeTranscribe(long handle, float[] pcm, double[] stats);
    private static native void nativeFree(long handle);
}
