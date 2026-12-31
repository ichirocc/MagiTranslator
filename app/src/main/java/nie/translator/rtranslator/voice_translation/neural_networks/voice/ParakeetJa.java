package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * magi.240 (Ken 12-10: 「Parakeet 0.6B ja を私のスマホ特化して、アプリで動くようにする」): Japanese speech recognition
 * with DeNA's Parakeet TDT-CTC 0.6B ja dialogue model (CC BY 4.0, nvidia/parakeet-tdt_ctc-0.6b-ja fine-tuned against
 * noise and for spoken dialogue), exported by tools/parakeet_ja (Parakeet_ja_v2.zip -> files/Parakeet_ja/).
 *
 * Measured before it came here: on the 20 FLEURS utterances whisper-small got most wrong, CER 10.6% (int8, the
 * shipped files) against about 23% for whisper-small; on Ken's recordings of 12-10 (TV news, a cooking show) 2-21%
 * against Whisper's 14-24%. Quiet speech far behind other sound may come back empty (trained to give nothing for
 * noise): Gemini's text is then used, where it is on.
 *
 * Pipeline, the same as tools/parakeet_ja/reference_decode.py (which matched NeMo's own transcription on all 20):
 * preemphasis 0.97, 512-point STFT (hop 160, Hann 400 centred, zero padding), power, 80 mel (the model's own
 * filterbank, mel_fb.bin), log(x + 2^-24), per-feature normalisation; the int8 FastConformer encoder; greedy TDT
 * decoding one frame at a time. All of it in one native call (rtranslator-native src/parakeet.rs), the encoder on the
 * CPU or on the TPU (ParakeetTpu); without the native library nothing is recognised here.
 */
final class ParakeetJa {
    private static final String TAG = "parakeet_ja";
    /** the log tag of this model: the Nepali one is read by the same class */
    private String tag = TAG;
    /** setting (on by default): Japanese parts are recognised by Parakeet once its model is downloaded */
    static final String KEY = "parakeetJa";
    static final String DIR = "Parakeet_ja";
    private static final String[] FILES = {"encoder.int8.onnx", "vocab.txt", "mel_fb.bin", "window.bin", "config.json"};
    /** magi.248 (Parakeet_ja_v3): the prediction network and the joint apart: the LSTM runs once per emitted token
     *  instead of on every frame. v2's one decoder_joint file is not read any more: it is downloaded anew */
    private static final String[] SPLIT = {"decoder.int8.onnx", "joint.int8.onnx"};

    static final class Result {
        final String text;
        /** average log probability of the chosen tokens (0 sure, negative less so); 0 when empty */
        final double score;
        final long featMs, encMs, decMs;
        final int frames, tokens;
        /** the noise reducer found no voice in it (a noisy place): nothing was recognised */
        boolean noVoice = false;

        /** magi.365 (setting parakeetCtcCheck): the CTC head's text, and what it wrote after the transducer's last
         *  piece; null / "" with the check off */
        String ctcText = null, ctcTail = "";

        /** the frames (80 ms) of the transducer's last piece and of the CTC tail's first; -1 without a tail */
        int lastFrame = -1, tailFrame = -1;

        /** what the transducer wrote when it heard the sound of the CTC tail again on its own; null: not heard again */
        @Nullable String tailAgain = null;

        /** above 0: the sound of the part is Vietnamese whatever the text says (native sound_language.rs); NaN: not known */
        double vietnamese = Double.NaN;

        /** how sure the CTC head was for each piece written (native Output.ctc_sure, 0 sure); NaN: not known */
        double ctcSure = Double.NaN;

        /** native flow::cut: the part can be cut between two sentences, here in the audio and here in the text; -1: no */
        long cutMillis = -1;
        int cutChars = -1;

        /** the same result with another text (the CTC tail added) */
        Result withText(String t) { return withText(t, score); }

        Result withText(String t, double score) {
            Result r = new Result(t, score, featMs, encMs, decMs, frames, tokens);
            r.ctcText = ctcText;
            r.ctcTail = ctcTail;
            r.vietnamese = vietnamese;
            r.ctcSure = ctcSure;
            r.lastFrame = lastFrame;
            r.tailFrame = tailFrame;
            r.tailAgain = tailAgain;
            return r;
        }

        Result(String text, double score, long featMs, long encMs, long decMs, int frames, int tokens) {
            this.text = text; this.score = score; this.featMs = featMs; this.encMs = encMs; this.decMs = decMs; this.frames = frames; this.tokens = tokens;
        }
    }

    /** set for the Japanese model: the sound goes through {@link NoiseReducer} first */
    @Nullable private Context noiseReduced;

    private ParakeetJa() {}

    static File dir(Context c) {
        return new File(c.getFilesDir(), DIR);
    }

    /** whether the model is downloaded (all files, no unpack in progress) */
    static boolean installed(Context c) {
        File d = dir(c);
        if (new File(d, nie.translator.rtranslator.downloader.Downloader.UNPACKING).exists()) return false;
        for (String f : FILES) if (!new File(d, f).isFile()) return false;
        return split(d);
    }

    /** setting (on by default): the names in Settings favoured while decoding (parakeet.rs Hotwords) */
    static final String KEY_NAMES = "parakeetNameBoost";

    /** magi.259 setting (on by default): silence added after the part before decoding. The 12-11 log: 「はい、足をね」
     *  ended 0.4 s before the part's end and was left out; a transducer needs frames after the last word to write it */
    static final String KEY_TAIL_PAD = "parakeetTailPad";
    static final int TAIL_PAD_MILLIS = 500;   //magi.267: 1.0 s / zero-fill (transcribe(pcm, valid)) pending measurement

    static boolean tailPad(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_TAIL_PAD, true);
    }

    /** magi.428 (setting parakeetValidLength, off by default): with the tail padding, the real length goes with the
     *  audio (transcribe(pcm, valid)), so the normalisation's statistics leave out the padded zero frames */
    static final String KEY_VALID_LENGTH = "parakeetValidLength";

    static boolean validLength(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_VALID_LENGTH, false);
    }

    /** magi.428: pcm recognised, padded with {@link #TAIL_PAD_MILLIS} when {@code pad}; with {@code valid} the speech's
     *  sample count is passed (frames valid / hop + 1, as without the padding), otherwise -1 as before */
    @Nullable
    Result transcribeTail(float[] pcm, boolean pad, boolean valid) {
        if (noiseReduced != null) {
            float[] reduced = NoiseReducer.heard(noiseReduced, pcm);
            if (reduced == null && !speaksAnyway(pcm)) {
                //both detectors miss soft voices (device magi.653: four parts of 6 to 9 s with 12 to 32 voiced reads were dropped
                //so): what has a pitch is heard as it came, and only a text that was surely spoken is taken
                Result r = Voicing.periodicity(pcm, 16000) < Voicing.VOICED ? null
                        : pad ? transcribe(padded(pcm, TAIL_PAD_MILLIS), valid ? pcm.length : -1) : transcribe(pcm);
                boolean said = r != null && AsrDoubt.wellHeard(r.text, r.score, r.ctcSure);
                if (r != null) android.util.Log.i("part_voice", "a pitch without a voice, heard as it came: " + (said ? "sure, taken" : r.text.isEmpty() ? "nothing written" : "not sure, left out"));
                if (said) return r;
                Result nobody = new Result("", 0, r == null ? 0 : r.featMs, r == null ? 0 : r.encMs, r == null ? 0 : r.decMs, 0, 0);
                nobody.noVoice = true;
                return nobody;
            }
            if (reduced != null) pcm = reduced;   //otherwise the sound as it came
        }
        Result r = pad ? transcribe(padded(pcm, TAIL_PAD_MILLIS), valid ? pcm.length : -1) : transcribe(pcm);
        if (r != null && r.tailFrame > 0 && !r.text.isEmpty() && CtcCheck.tailToAdd(r.text, r.ctcTail) != null) {
            float[] rest = java.util.Arrays.copyOfRange(pcm, CtcCheck.quietStart(pcm, r.lastFrame, r.tailFrame), pcm.length);
            Result again = rest.length < CtcCheck.AGAIN_MIN ? null
                    : pad ? transcribe(padded(rest, TAIL_PAD_MILLIS), valid ? rest.length : -1) : transcribe(rest);
            r.tailAgain = again == null ? "" : again.text;
        }
        return r;
    }

    /**
     * Asked only when the noise reducer found no voice: device log magi.638, in a car two parts of 8 and 9 s with 7 and 33
     * voiced reads (0.76 here) were dropped on its word alone. False when it cannot be checked.
     */
    static boolean speaksAnyway(float[] pcm) {
        try {
            float p = PartVoice.highest(pcm);
            android.util.Log.i("part_voice", "the noise reducer found no voice, highest voice " + Math.round(p * 100) / 100.0
                    + (p >= PartVoice.SPEAKS ? ": heard as it came" : ": noise"));
            return p >= PartVoice.SPEAKS;
        } catch (java.io.IOException | ai.onnxruntime.OrtException | RuntimeException | LinkageError e) {
            android.util.Log.w("part_voice", "not checked: " + e);
            return false;
        }
    }

    /** pcm followed by millis of silence (16 kHz) */
    static float[] padded(float[] pcm, int millis) {
        float[] out = new float[pcm.length + millis * 16];
        System.arraycopy(pcm, 0, out, 0, pcm.length);
        return out;
    }

    /** true when the last 300 ms still holds speech (RMS at least a tenth of the loudest 20 ms frame): the parts where
     *  the padding can change the text, so the comparison is only run for them */
    static boolean speechAtEnd(float[] pcm) {
        int frame = 320, n = pcm.length / frame;
        if (n < 15) return false;
        double peak = 0, tail = 0;
        for (int f = 0; f < n; f++) {
            double e = 0;
            for (int i = f * frame; i < (f + 1) * frame; i++) e += pcm[i] * pcm[i];
            e = Math.sqrt(e / frame);
            if (e > peak) peak = e;
            if (f >= n - 15 && e > tail) tail = e;
        }
        return peak > 0 && tail >= peak * 0.1;
    }

    /** magi.264 setting (on by default, owner 12-11 "parallel multithreading first"): Parakeet starts at once while
     *  a translation generates, instead of waiting for it (magi.224, up to 6 s: device 12-11 16:45-16:47 waited
     *  4704-6017 ms). Measured with metrics overlap=1 (Parakeet's rtf, PLaMo's genMs) against off */
    static final String KEY_PARALLEL = "parakeetParallel";
    /**
     * magi.397 setting parakeetFirstDual (off by default, to be measured): a two-language part with Japanese (ja+ne,
     * the centre mic) is heard by Parakeet first; a sure Japanese text is taken at once.
     * Device 12-19 06:52-06:55: Whisper's two rows took 4-6 s a 3 s part (3000 frames), Parakeet 1.1 s, and the
     * counting (「十八」「二十九」) lost to the Nepali row and was translated as made-up Japanese.
     */
    static final String KEY_FIRST_DUAL = "parakeetFirstDual";
    /** a Parakeet text at least this sure (average log-probability) is Japanese speech at once */
    static final double FIRST_DUAL_MIN_SCORE = -0.3;

    /** magi.406 setting dualGuard (off by default, to be measured): see Recognizer.sparse and DUAL_LOW_SCORE */
    static final String KEY_DUAL_GUARD = "dualGuard";

    static boolean dualGuard(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_DUAL_GUARD, false);
    }

    /** magi.413 setting speculateStabilityLog (off by default, log only): with speculateAsr, how much of a text heard
     *  ahead is still in the text of the whole recording (Recognizer.logHeardAheadStability, SpeculateStability) */
    static final String KEY_SPECULATE_STABILITY_LOG = "speculateStabilityLog";

    static boolean speculateStabilityLog(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_SPECULATE_STABILITY_LOG, false);
    }

    static boolean firstInDual(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_FIRST_DUAL, false);
    }

    static boolean parallel(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_PARALLEL, true);
    }

    private static native long nativeLoad(String dir);
    private static native long nativeLoadNoEncoder(String dir);
    private static native long nativeSetNames(long handle, String[] names, String[] terms);
    private static native String nativeTranscribe(long handle, float[] pcm, int valid, double[] stats);
    private static native void nativeSetCtcCheck(boolean on);
    private static native void nativeSetCtcSure(boolean on);
    private static native void nativeStopHearing(boolean on);

    private static volatile boolean stopAsked;

    /** true: the hearing that runs now (one ahead of the cut) ends at the decoder's next frame and gives null; the
     *  caller sets false again before anything else is heard. No effect with a native library of before */
    static void stopHearing(boolean on) {
        stopAsked = on;
        try { nativeStopHearing(on); } catch (UnsatisfiedLinkError ignored) { stopAsked = false; }
    }

    /** magi.365 setting (off by default): the CTC head of the same encoder as a second opinion on each part (native only) */
    static final String KEY_CTC_CHECK = "parakeetCtcCheck";

    static boolean ctcCheck(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_CTC_CHECK, false);
    }

    /** passes the setting to the native decoder before a part; no effect without the native library */
    static void setCtcCheck(boolean on) {
        try { nativeSetCtcCheck(on); } catch (UnsatisfiedLinkError ignored) { }
    }

    /** Result.ctcSure is worked out without the check; an older native library leaves it NaN */
    static void setCtcSure(boolean on) {
        try { nativeSetCtcSure(on); } catch (UnsatisfiedLinkError ignored) { }
    }

    /**
     * setting parakeetSoundTerms (on by default, native only): care terms written as another word of the same or nearly
     * the same sound (体交 as 太鼓, 誤嚥 as ご縁) are put right after the decoding, when both the CTC head and the sound
     * agree (rtranslator-native src/sound_repair.rs). The tables are data: resources jane/asr_sound_terms.tsv (the
     * terms), asr_sound_guard.txt (everyday words left alone), asr_sound_context.tsv (what follows a term, never the
     * everyday word). Measured in ColabMagi (asr/app_terms).
     */
    static final String KEY_SOUND_TERMS = "parakeetSoundTerms";
    private static native int nativeSetSoundTerms(long handle, String terms, String guard, String cues);
    private static native String nativeSoundFixes(long handle);
    private boolean soundTerms;

    static boolean soundTerms(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_SOUND_TERMS, true);
    }

    /** turns the repair on or off for the loaded model; the tables are read when it is turned on */
    void setSoundTerms(boolean on) {
        long h = nativeHandle;
        if (h == 0 || on == soundTerms) return;
        try {
            int n = on ? nativeSetSoundTerms(h, resource("/jane/asr_sound_terms.tsv"), resource("/jane/asr_sound_guard.txt"), resource("/jane/asr_sound_context.tsv"))
                    : nativeSetSoundTerms(h, "", "", "");
            if (!on || n > 0) soundTerms = on;   //magi.431: tables not read: tried again at the next call
            Log.i(TAG, "terms put right by their sound: " + n);
        } catch (UnsatisfiedLinkError ignored) { }   //a native library of before
    }

    /**
     * setting parakeetSentenceTerms (native only, with parakeetSoundTerms): the care term is chosen by the sentence
     * around it and by the sounds that were said as well, and one the model never thought of (顔面 written for 軟便) is
     * found too (rtranslator-native src/sentence_repair.rs). Its file, resources jane/asr_sentence_terms.bin, holds the
     * weights, a small network that reads the sounds, and how usual Japanese characters are one after another. Off, not
     * read or too little free memory: the repair by sound as before. Measured in ColabMagi (asr/app_context).
     */
    static final String KEY_SENTENCE_TERMS = "parakeetSentenceTerms";
    /** while it is read: the file (13 MB) and the tables made from it (14 MB), which stay */
    private static final long SENTENCE_TERMS_BYTES = 27L << 20, SENTENCE_TERMS_RETRY_MS = 60_000;
    private static native int nativeSentenceTerms(long handle, byte[] piece, int n);
    private boolean sentenceTerms;
    private long sentenceTermsNoRoomAt = -SENTENCE_TERMS_RETRY_MS;
    /** the file or the native library of this version is of no use: not read again until the app is started anew */
    private static volatile boolean sentenceTermsBroken;

    static boolean sentenceTerms(Context c) {
        return soundTerms(c) && androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_SENTENCE_TERMS, true);
    }

    /** as the setting says, for the loaded model; the file is read when it is turned on (on the recognition thread) */
    void setSentenceTerms(Context c) {
        long h = nativeHandle, t0 = android.os.SystemClock.elapsedRealtime();
        boolean on = sentenceTerms(c);
        if (h == 0 || on == sentenceTerms || on && (sentenceTermsBroken || t0 - sentenceTermsNoRoomAt < SENTENCE_TERMS_RETRY_MS)) return;
        boolean room = on && nie.translator.rtranslator.tools.MemoryGuard.hasRoomFor(c, SENTENCE_TERMS_BYTES);
        try {
            sentenceTerms = room && readSentenceTerms(h);
            if (!sentenceTerms) nativeSentenceTerms(h, null, 0);
        } catch (IOException | UnsatisfiedLinkError e) {   //the file cut short, or a native library of before
            sentenceTerms = false;
        }
        if (on && !room) sentenceTermsNoRoomAt = t0;
        if (room && !sentenceTerms) sentenceTermsBroken = true;
        Log.i(TAG, "terms chosen by the sentence: " + (sentenceTerms ? "ready in " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms" : room ? "file not readable" : on ? "not now (memory)" : "off"));
    }

    /** hands the file over in pieces: it is never whole in the Java memory */
    private static boolean readSentenceTerms(long h) throws IOException {
        try (java.io.InputStream in = ParakeetJa.class.getResourceAsStream("/jane/asr_sentence_terms.bin")) {
            if (in == null) return false;
            nativeSentenceTerms(h, null, 0);
            byte[] piece = new byte[1 << 16];
            for (int n; (n = in.read(piece)) > 0; ) nativeSentenceTerms(h, piece, n);
            return nativeSentenceTerms(h, piece, 0) == 1;
        }
    }

    /**
     * setting myWordsSound (on by default, native only): the words of the user's own table (UserGlossary) that have a
     * reading are put right after the decoding, before the care terms (斎藤 as 斉藤, 軽ナール as カロナール;
     * rtranslator-native src/my_words.rs). asr_katakana_guard.txt: everyday words in katakana left alone, besides those
     * of the care terms.
     */
    static final String KEY_MY_WORDS_SOUND = "myWordsSound";
    private static native int nativeSetMyWords(long handle, String rows, String guard);
    /** the rows handed over, null: none yet */
    private String myWords;
    private int myWordCount;

    /** as the setting and the table say, for the loaded model */
    void setMyWords(Context c) {
        long h = nativeHandle;
        boolean on = androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_MY_WORDS_SOUND, true);
        String rows = on ? nie.translator.rtranslator.jane.UserGlossary.readings() + tableNames(androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getString(NameHints.KEY, ""),
                androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getString(AsrReplacements.KEY, "")) : "";
        if (h == 0 || rows.equals(myWords)) return;
        if (rows.isEmpty() && myWords == null) {
            //said once: without a word with a reading in the glossary nothing is put right (device magi.581)
            myWords = rows;
            Log.i(TAG, "the user's words put right by their sound: 0 (" + (on ? "no word with a reading" : "off") + ")");
            return;
        }
        myWords = rows;
        try {
            myWordCount = Math.max(0, nativeSetMyWords(h, rows, rows.isEmpty() ? "" : resource("/jane/asr_sound_guard.txt") + "\n" + resource("/jane/asr_katakana_guard.txt")));
            Log.i(TAG, "the user's words put right by their sound: " + myWordCount);
        } catch (UnsatisfiedLinkError ignored) { }   //a native library of before
    }

    /** family names of the user's own: the rows added or changed in "聞き取った名字を漢字にする" and "名字の読み方", and the
     *  words of the glossary without a reading, of the user's dictionaries and of the setting "名前・よく使う言葉"
     *  ({@code names}; a form after = in katakana is its reading) and what "聞きまちがいを直す" writes ({@code replaced})
     *  that the table of surnames reads. Taken by
     *  sound only with a title or a given name after them (device magi.624: a full name left as it was although the user had
     *  entered the name). Not the whole built-in tables: they hold one spelling a reading, and 中嶋 is not 中島 */
    static String tableNames(String names, String replaced) {
        StringBuilder sb = new StringBuilder();
        for (String e : NameHints.entries(names)) {
            String n = NameHints.name(e), said = null;
            if (n.length() < e.length()) for (String v : e.substring(e.indexOf(n) + n.length()).replaceFirst("^\\s*[=＝]", "").split("[/／]"))
                if (said == null && nie.translator.rtranslator.jane.DictOverlay.katakana(v.trim())) said = v.trim();
            if (said == null) said = nie.translator.rtranslator.jane.JapaneseSurnames.reading(n);
            if (said != null && n.length() <= 3 && n.codePoints().allMatch(ch -> Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN)) tableName(sb, n, said);
        }
        for (String row : nie.translator.rtranslator.jane.DictOverlay.read(nie.translator.rtranslator.jane.DictOverlay.NAME_KANJI).values()) {
            String[] c = row == null ? null : row.split("\t", -1);
            if (c != null && c.length >= 2) tableName(sb, c[1], c[0]);
        }
        for (String row : nie.translator.rtranslator.jane.DictOverlay.read(nie.translator.rtranslator.jane.DictOverlay.SURNAMES).values()) {
            int eq = row == null ? -1 : row.indexOf('=');
            if (eq > 0) tableName(sb, row.substring(0, eq), row.substring(eq + 1));
        }
        java.util.Set<String> words = new java.util.LinkedHashSet<>(nie.translator.rtranslator.jane.UserGlossary.withoutReading());
        for (String[] pair : AsrReplacements.parse(replaced)) words.add(pair[1]);
        words.addAll(nie.translator.rtranslator.jane.UserDictionary.dictionaryJapanese());
        for (String w : words) {
            String k = w.trim();
            if (k.isEmpty() || k.length() > 3 || !k.codePoints().allMatch(ch -> Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN)) continue;
            String r = nie.translator.rtranslator.jane.JapaneseSurnames.reading(k);
            if (r != null) tableName(sb, k, r);
        }
        //the places of "聞き取った地名を漢字にする" (built in, with the user's changes): before 市, 町, 村 and the like
        //only, of the very sound (device magi.638: a town written with other kanji, a character the model lacks)
        for (String[] p : NameHints.builtInPlaces()) sb.append(p[0]).append('\t').append(p[1]).append("\tplace\n");
        return sb.toString();
    }

    private static void tableName(StringBuilder sb, String kanji, String reading) {
        kanji = kanji.trim();
        reading = reading.trim();
        if (!kanji.isEmpty() && nie.translator.rtranslator.jane.DictOverlay.katakana(reading)) sb.append(kanji).append('\t').append(reading).append("\ttitle\n");
    }

    private static String resource(String path) {
        try (java.io.InputStream in = ParakeetJa.class.getResourceAsStream(path)) {
            return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static native void nativeFree(long handle);
    /** the part's features [t][80] and mask [t] for an encoder of mask.length frames; the frames, or -1 (too long: as before) */
    private static native int nativeFeaturesFixed(long handle, float[] pcm, int valid, float[] features, float[] mask);
    /** nativeTranscribe from an encoder output [len][d] computed elsewhere; stats null: the plain decoding (no names, no repairs) */
    private static native String nativeTranscribeEncoded(long handle, float[] enc, int d, int len, double[] stats);

    /**
     * Trial screens only (the encoder on the TPU): the text the installed model's decoder writes from encoder outputs
     * computed elsewhere, each [frames][d] frame-major with its valid frames. Plain decoding: no names, no repairs.
     * Null when the model or the native library is not there; a null entry where one output could not be decoded.
     */
    @Nullable
    static String[] textsFromEncoded(Context c, float[][] enc, int d, int[] frames) {
        File dir = dir(c);
        if (!split(dir) || !nie.translator.rtranslator.tools.NativeLibs.available()) return null;
        long handle;
        try {
            handle = nativeLoad(dir.getPath());
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
        if (handle == 0) return null;
        try {
            String[] out = new String[enc.length];
            for (int i = 0; i < enc.length; i++) out[i] = nativeTranscribeEncoded(handle, enc[i], d, frames[i], null);
            return out;
        } catch (UnsatisfiedLinkError e) {   //a native library of before
            return null;
        } finally {
            nativeFree(handle);
        }
    }
    private volatile long nativeHandle = 0;
    /** the encoder on the TPU (Tensor G5, once its file is there); null: every part as before */
    @Nullable
    private volatile ParakeetTpu tpu;
    /** whether a part of so many samples goes through the TPU's encoder in one window: hearing it costs the CPU little */
    boolean encodesOnTpu(int samples) {
        ParakeetTpu t = tpu;
        return t != null && t.trusted() && samples / 160 + 1 <= TpuWindows.T;
    }
    private boolean released;

    /** the encoder for the TPU is opened when the translation model is in (seen twice in a row), and after this long in any case */
    private static final long TPU_AFTER_MS = 15_000, TPU_LOOK_MS = 1_000;

    /** lets go of the CPU encoder's weights (load false, about 640 MB) or reads them now; a part for the CPU reads them by itself */
    private static native boolean nativeCpuEncoder(long handle, boolean load);
    /** once a part needed the CPU encoder it stays this long (letting it go each time leaves the process 20-60 MB larger) */
    private static final long CPU_ENCODER_KEPT_MS = 10 * 60_000;
    /** while the TPU does the encoding: when the CPU encoder was last needed, 0: let go */
    private long cpuEncoderAt;
    /** let go and not read since */
    private volatile boolean cpuEncoderGone;

    /** only while the TPU does the encoding: true = a part needed it, false = a part went through the TPU */
    private void cpuEncoder(boolean needed) {
        long h = nativeHandle, now = android.os.SystemClock.elapsedRealtime();
        synchronized (this) {   //not around the native call: reading takes seconds, and short parts go on meanwhile
            if (h == 0 || tpu == null || tpu.longest <= TpuWindows.T) return;   //the Nepali one stays: every part over 10 s needs it
            if (needed) cpuEncoderAt = now;
            else if (cpuEncoderAt == 0 || now - cpuEncoderAt < CPU_ENCODER_KEPT_MS) return;
            else cpuEncoderAt = 0;
        }
        try {
            boolean done = nativeCpuEncoder(h, needed);
            if (done) cpuEncoderGone = !needed;
            if (done) Log.i(tag, needed ? "CPU encoder read again in " + (android.os.SystemClock.elapsedRealtime() - now) + " ms"
                    : "CPU encoder let go: the TPU does the encoding");
        } catch (UnsatisfiedLinkError ignored) { }   //a native library of before: it stays
    }

    /** loaded without the CPU encoder, and the TPU's is not open yet */
    boolean waitsForTpu() { return cpuEncoderGone && tpu == null; }

    /** left out when loading, and the TPU's did not open: read now, not when somebody has spoken */
    private void readCpuEncoder() {
        long h = nativeHandle;
        if (h == 0 || !cpuEncoderGone) return;
        try {
            if (nativeCpuEncoder(h, true)) cpuEncoderGone = false;
        } catch (UnsatisfiedLinkError ignored) { }
    }

    /** before the first part, which looks again (cpuEncoderAt stays): one begun on the CPU just now may read it back */
    private void letCpuEncoderGo(ParakeetTpu t) {
        long h = nativeHandle;
        if (h == 0 || t.longest <= TpuWindows.T) return;   //the Nepali one stays, as in cpuEncoder
        try {
            if (!nativeCpuEncoder(h, false)) return;
            cpuEncoderGone = true;
            Log.i(tag, "CPU encoder let go: the TPU's is open and was found alike before");
        } catch (UnsatisfiedLinkError ignored) { }
    }

    /** opened after the translation model: the parts before it is open are recognised as before */
    void openTpu(Context app, boolean nepali) {
        if (!SpeakerTpu.chip() || !androidx.preference.PreferenceManager.getDefaultSharedPreferences(app).getBoolean(ParakeetTpu.KEY, false)) return;
        new Thread(() -> {
            //the translation model loads at the same moment and each asks for memory alone: this one asks when they are in
            long last = android.os.SystemClock.elapsedRealtime() + TPU_AFTER_MS;
            for (int in = 0; in < 2 && android.os.SystemClock.elapsedRealtime() < last; ) {
                android.os.SystemClock.sleep(TPU_LOOK_MS);
                in = nie.translator.rtranslator.tools.ModelMemory.translates() && !nie.translator.rtranslator.plamo.TpuRoute.opening() ? in + 1 : 0;
                synchronized (this) { if (released) return; }
            }
            ParakeetTpu t = ParakeetTpu.open(app, nepali);
            if (t == null) {
                readCpuEncoder();
                return;
            }
            Boolean alike = nepali && !t.trusted() ? writesSamples(t) : null;
            if (alike != null) t.judged(alike);
            boolean used = false;
            synchronized (this) {
                if (!released && (alike == null || alike)) {
                    tpu = t;
                    cpuEncoderAt = 1;   //let go at the first part the TPU has done, not before it proved itself
                    used = true;
                }
            }
            if (used) {
                //proved in an earlier run, and it ran just now: until somebody spoke both encoders stayed (device 12-30: 18 minutes, 968 MB free)
                if (t.trusted()) letCpuEncoderGo(t);
                return;
            }
            t.close();
        }, "parakeetTpu").start();
    }

    /** whether this model writes the sample sentences from the TPU's encoder; null: could not be tried, the first parts tell it then */
    @Nullable
    private Boolean writesSamples(ParakeetTpu t) {
        try {
            for (TpuSample s : TpuSample.nepali()) {
                float[] enc = t.run(s.features, s.mask, s.frames / 100.0);
                long h = nativeHandle;
                String text = enc == null || h == 0 ? null : nativeTranscribeEncoded(h, enc, t.d, TpuWindows.outFrames(s.frames, t.step), null);
                if (text == null) return null;
                if (!s.alike(text)) return false;
            }
            return true;
        } catch (IOException | RuntimeException | UnsatisfiedLinkError e) {
            Log.w(tag, "sample sentences not tried", e);
            return null;
        }
    }

    /**
     * The part through the TPU's encoder: features and decoding native as ever, the encoder between them on the TPU,
     * in overlapping windows for a part over 10 s (TpuWindows). Null when the part is too long for it or anything failed: the caller recognises as before.
     */
    @Nullable
    private String transcribeOnTpu(long h, ParakeetTpu t, float[] pcm, int valid, double[] st) {
        try {
            long t0 = android.os.SystemClock.elapsedRealtime();
            int most = Math.max(TpuWindows.T, pcm.length / 160 + 1);
            if (most > t.longest) return null;
            float[] x = new float[most * ParakeetTpu.MELS], mask = new float[most];
            int frames = nativeFeaturesFixed(h, pcm, valid, x, mask);
            if (frames <= 0) return null;
            long t1 = android.os.SystemClock.elapsedRealtime();
            float[] enc = TpuWindows.encode(x, frames, ParakeetTpu.MELS, t.d, t.step, (w, m, n) -> t.run(w, m, n / 100.0));
            if (enc == null) {   //failed, or closed by the switch: its memory is given back now, not at the next loading
                synchronized (this) {
                    if (tpu == t) tpu = null;
                }
                t.close();
                Log.i(tag, "the encoder on the TPU is let go: parts are recognised on the CPU from here");
                return null;
            }
            long t2 = android.os.SystemClock.elapsedRealtime();
            String text = nativeTranscribeEncoded(h, enc, t.d, TpuWindows.outFrames(frames, t.step), st);
            if (text == null) return null;
            st[1] = t1 - t0;
            st[2] = t2 - t1;
            return text;
        } catch (UnsatisfiedLinkError e) {   //a native library of before
            return null;
        }
    }

    static boolean nameBoost(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY_NAMES, true);
    }

    /** characters that differ between two texts (edit distance), punctuation and spaces left out */
    static int difference(String a, String b) { return ParakeetTextDistance.of(a, b); }

    private static boolean split(File d) {
        for (String f : SPLIT) if (!new File(d, f).isFile()) return false;
        return true;
    }

    static boolean enabled(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, true) && installed(c);
    }

    /** magi.284: which download the files are (the log shows it): v4 has the CTC head (name spotting), v3 not */
    /** v5 (Parakeet_ja_v5.zip) is told from v4 by its encoder's size: they hold the same files */
    static boolean isV5(File d) { return new File(d, "encoder.int8.onnx").length() == V5_ENCODER; }
    private static final long V5_ENCODER = 623_795_248L;

    /** whether the installed model is the one whose encoder the TPU file holds: another one's decoder writes other words from it */
    static boolean fitsTpu(Context c) { return isV5(dir(c)); }

    static String modelVersion(File d) {
        if (new File(d, "ctc_w.bin").isFile() && new File(d, "ctc_b.bin").isFile()) return (isV5(d) ? "model v5" : "model v4") + " (CTC head: name spotting on)";
        return "model v3 (no CTC head: name spotting off, re-download for v5)";
    }

    /** A model of the same file form in another folder ({@link ParakeetNe}): no names, no CTC check. null when it cannot
     *  be loaded (logged) */
    @Nullable
    static ParakeetJa loadNative(File d, String tag) { return loadNative(d, tag, true); }

    /** {@code encoder} false: without the CPU encoder (about 640 MB), which the first part that needs it reads */
    @Nullable
    private static ParakeetJa loadNative(File d, String tag, boolean encoder) {
        long t0 = System.currentTimeMillis();
        ParakeetJa p = new ParakeetJa();
        p.tag = tag;
        try {
            if (split(d) && nie.translator.rtranslator.tools.NativeLibs.available()) p.nativeHandle = encoder ? nativeLoad(d.getPath()) : nativeLoadNoEncoder(d.getPath());
        } catch (UnsatisfiedLinkError e) {
            p.nativeHandle = 0;
        }
        if (p.nativeHandle == 0) { Log.w(tag, "not loaded (native decoder)"); return null; }
        p.cpuEncoderGone = !encoder;
        Log.i(tag, "loaded in " + (System.currentTimeMillis() - t0) + " ms (native: features, encoder and decoding in one call"
                + (encoder ? ")" : "; CPU encoder left out: the TPU's was found alike before)"));
        return p;
    }

    @Nullable
    static ParakeetJa load(Context c) {
        File d = dir(c);
        ParakeetJa p = loadNative(d, TAG, !(SpeakerTpu.chip() && ParakeetTpu.proved(c)));
        if (p == null) return null;
        p.noiseReduced = c.getApplicationContext();
        Log.i(TAG, modelVersion(d));
        p.setSoundTerms(soundTerms(c));
        p.setSentenceTerms(c);
        p.setMyWords(c);
        p.openTpu(c.getApplicationContext(), false);
        return p;
    }

    void close() {
        if (noiseReduced != null) NoiseReducer.close();
        ParakeetTpu t;
        synchronized (this) {
            released = true;
            t = tpu;
            tpu = null;
        }
        if (t != null) t.close();
        if (nativeHandle != 0) { nativeFree(nativeHandle); nativeHandle = 0; }
    }

    // ------------------------------------------------------------------ recognition

    private java.util.List<String> hotwordNames = java.util.Collections.emptyList();
    private java.util.List<String> hotwordTerms = java.util.Collections.emptyList();

    /** magi.240: the names to favour (Settings, NameHints); magi.242: and the dictionary terms (continued only);
     *  rebuilt only when a list changed */
    void setNames(java.util.List<String> names, java.util.List<String> terms) {
        if (names == null) names = java.util.Collections.emptyList();
        if (terms == null) terms = java.util.Collections.emptyList();
        //magi.272: compared by content (a list changed in place was missed), remembered only once set (a native
        //failure was taken as set and never sent again)
        if (names.equals(hotwordNames) && terms.equals(hotwordTerms)) return;
        long h = nativeHandle;
        if (h == 0) return;
        long t0 = android.os.SystemClock.elapsedRealtime();
        long r = nativeSetNames(h, names.toArray(new String[0]), terms.toArray(new String[0]));
        Log.i(TAG, "favoured table rebuilt in " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms");   //magi.369
        if (r < 0) { Log.w(TAG, "favoured names not set (native " + r + ")"); return; }
        hotwordNames = new java.util.ArrayList<>(names);
        hotwordTerms = new java.util.ArrayList<>(terms);
        Log.i(TAG, "favoured: names " + Math.max(0, r / 100000) + " of " + names.size() + ", terms " + Math.max(0, r % 100000) + " of " + terms.size());
    }

    /** recognises 16 kHz mono audio; null on an error (logged) */
    @Nullable
    Result transcribe(float[] pcm) { return transcribe(pcm, -1); }

    @Nullable
    Result transcribe(float[] pcm, int valid) {
        long h = nativeHandle;   //magi.272: read once (the idle close could set it to 0 between the check and the call)
        if (h == 0) { Log.w(tag, "transcribe after close"); return null; }   //magi.266
        double[] st = new double[16];
        st[14] = st[15] = -1;   //a native library of before leaves them
        ParakeetTpu t = tpu;
        String text = t == null ? null : transcribeOnTpu(h, t, pcm, valid, st);
        if (text != null && !t.trusted()) {   //the first parts: the CPU's text is used, the TPU's only compared with it
            String byTpu = text;
            java.util.Arrays.fill(st, 0);
            st[14] = st[15] = -1;
            text = nativeTranscribe(h, pcm, valid, st);
            if (text != null && !t.compared(text.split("\u001f", -1)[0], byTpu.split("\u001f", -1)[0])) {
                synchronized (this) {
                    if (tpu == t) tpu = null;
                }
                t.close();
            }
            t = null;
        }
        if (text == null && stopAsked) return null;   //stopped, not failed: no second try on the CPU
        boolean viaTpu = t != null && text != null;
        if (t != null) cpuEncoder(!viaTpu);
        if (text == null) {
            boolean gone = cpuEncoderGone;
            long asked = android.os.SystemClock.elapsedRealtime();
            text = nativeTranscribe(h, pcm, valid, st);
            if (text == null && stopAsked) return null;
            if (text == null && gone) {   //its weights could not be read again (memory): the sentence is not given up at once
                Log.w(tag, "the CPU encoder did not come back: tried once more");
                android.os.SystemClock.sleep(1000);
                text = nativeTranscribe(h, pcm, valid, st);
            }
            if (text != null) cpuEncoderGone = false;
            if (gone) Log.i(tag, "a part of " + pcm.length / 16 + " ms needed the CPU encoder, which had been let go: "
                    + (text == null ? "lost" : "recognised") + " in " + (android.os.SystemClock.elapsedRealtime() - asked) + " ms with the reading");
        }
        if (text == null) { Log.w(tag, "native decoding failed"); return null; }
        String ctcText = null, ctcTail = "";
        int sep = text.indexOf('\u001f');
        if (sep >= 0) {   //magi.365: text US ctc US tail
            String[] f = text.split("\u001f", -1);
            text = f[0];
            ctcText = f.length > 1 ? f[1] : "";
            ctcTail = f.length > 2 ? f[2] : "";
        }
        Log.i(tag, "decoding: " + (long) st[6] + " prediction runs, " + (long) st[7] + " joint runs for " + (long) st[4]
                + " frames (native" + (viaTpu ? ", encoder on the TPU " + (long) st[2] + " ms" + (pcm.length / 160 + 1 > TpuWindows.T ? " in " + TpuWindows.starts(pcm.length / 160 + 1).length + " windows" : "") : "") + ")" + (st[8] > 0 ? ", " + (long) st[8] + " name(s) by CTC spotting" : "")
                + (st[5] > 0 && !Double.isNaN(st[13]) ? ", ctc_sure=" + Math.round(st[13] * 100) / 100.0 : "")
                + (soundTerms || myWordCount > 0 ? ", terms looked for in " + Math.round(st[9]) + " ms" : ""));
        String fixes = soundTerms || myWordCount > 0 ? nativeSoundFixes(h) : null;   //written, term, log-probability difference, distance in sound, "ear"
        if (fixes != null && !fixes.isEmpty()) {
            String[] f = fixes.trim().split("\n");
            int ear = 0;
            for (String line : f) if (line.endsWith("\tear")) ear++;
            Log.i(tag, f.length + " term(s) by sound" + (sentenceTerms ? " and sentence, " + ear + " found by ear" : "") + (nie.translator.rtranslator.tools.PrivacyLog.textOn() ? ": " + String.join("; ", f).replace('\t', ' ') : ""));
        }
        Result res = new Result(text, st[0], (long) st[1], (long) st[2], (long) st[3], (int) st[4], (int) st[5]);
        res.ctcText = ctcText;
        res.ctcTail = ctcTail;
        res.vietnamese = st[10];
        res.ctcSure = st[13];
        res.lastFrame = (int) st[11];
        res.tailFrame = (int) st[12];
        res.cutMillis = (long) st[14];
        res.cutChars = (int) st[15];
        return res;
    }
}
