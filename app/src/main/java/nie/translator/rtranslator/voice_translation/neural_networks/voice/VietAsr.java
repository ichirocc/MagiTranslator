package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.Locale;

/**
 * Vietnamese speech recognition by VietASR (zzasdf/viet_iter3_pseudo_label on Hugging Face, Apache-2.0): a Zipformer
 * transducer of 68 million weights, trained further on medical talk (v2), YouTube talk with human subtitles too (v3) and
 * short replies of 1 to 3 words cut from that talk (v4, ColabMagi asr/vi_train.py), run by the native code (rtranslator-native
 * src/zipformer.rs) from files/VietASR_v4/VietASR/. v3 stays in files/VietASR_v3/VietASR/ (setting vietAsrV3 off), v2 in
 * files/VietASR_v2/VietASR/, the publisher's own files in files/VietASR/: used until
 * a further trained model is there, and again with the setting vietAsrV2 off.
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
public final class VietAsr {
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
    /** when Whisper gives a part to Vietnamese, VietASR's text of it is used only if scored at least this (else nothing): the
     *  further trained models write a few very unsure words for Japanese talk under loud voices. ColabMagi asr/lang_vi.py,
     *  2,059 parts: Japanese taken for Vietnamese with v4 9 -> 4 of 897 (v3 3 -> 3), Vietnamese told to be Vietnamese
     *  983 of 1,006 before and after, sounds without a voice that got a text 3 -> 2 of 156 (v3 and v4) */
    static final double ROW_FROM = -1.0;
    /** setting vietAsrScoreFloor (trial, off): a Vietnamese-only part scored under FLOOR is answered with nothing, not
     *  translated. ColabMagi run 52438593663, public voices: at -1.2 no sentence of 300 is lost
     *  at -20 to -45 dBFS; of 229 replies of 1 to 3 words 18 to 31 are dropped, 3 to 6 of them right */
    public static final String KEY_FLOOR = "vietAsrScoreFloor";
    static final double FLOOR = -1.2;
    /** setting (on by default): the further trained model is used; off: the publisher's own, on a phone that has it */
    public static final String KEY_V2 = "vietAsrV2";
    /** setting (on by default): the newest trained model there rather than the one before it, on a phone that has both. v3
     *  (also trained on 9.7 h of YouTube talk with human subtitles, CC BY) over v2: videos not used in its training, words
     *  wrong 16.9 -> 15.5% (ColabMagi asr/web_vi.py confirm). v4 (also 1,200 pieces of 1 to 3 words) over v3: 235 short
     *  pieces of read speech, 1 word and nothing written 25 -> 10 of 79, all words right 1 word 8 -> 29%, 2 words 31 -> 51% */
    public static final String KEY_V3 = "vietAsrV3";
    /** when the further trained model writes nothing, it is asked once more with this taken off the score of "nothing": it
     *  learned to stay silent on sounds without a voice and was then silent on some short replies too. 190 pieces of two
     *  words cut from read speech, nothing written: the earlier model 16, this one 42, asked again 17; 60 sounds without a
     *  voice that got a text: 41, 4 and 11. (Taken off for every part, the scores fall and Vietnamese is no longer told
     *  from Japanese by them.) */
    private static final float V2_BLANK_LESS = 1.5f;   //v3 and v4 too: measured with it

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

    /** the folder of the model in use */
    static File dir(Context c) {
        android.content.SharedPreferences sp = androidx.preference.PreferenceManager.getDefaultSharedPreferences(c);
        return VietAsrFiles.choose(c.getFilesDir(), sp.getBoolean(KEY_V2, true), sp.getBoolean(KEY_V3, true));
    }

    static boolean enabled(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, true) && VietAsrFiles.installed(dir(c));
    }

    static boolean firstInDual(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_FIRST_DUAL, true) && enabled(c);
    }

    /** null when it cannot be loaded (logged) */
    @Nullable
    static VietAsr load(Context c) {
        long t0 = System.currentTimeMillis(), h = 0;
        File from = dir(c);
        boolean v2 = VietAsrFiles.isTrained(c.getFilesDir(), from);
        try {
            if (nie.translator.rtranslator.tools.NativeLibs.isRust()) h = nativeLoad(from.getPath(), VietAsrFiles.PREFIX, v2 ? V2_BLANK_LESS : 0);
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "not in the native library");
        }
        if (h == 0) { Log.w(TAG, "not loaded"); return null; }
        Log.i(TAG, "loaded " + (from.equals(VietAsrFiles.v4(c.getFilesDir())) ? "v4" : from.equals(VietAsrFiles.v3(c.getFilesDir())) ? "v3" : v2 ? "v2" : "v1") + " in " + (System.currentTimeMillis() - t0) + " ms");
        return new VietAsr(h, from);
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

    private static native long nativeLoad(String dir, String prefix, float blankLess);
    private static native String nativeTranscribe(long handle, float[] pcm, double[] stats);
    private static native void nativeFree(long handle);
}
