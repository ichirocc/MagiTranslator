package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.List;

/**
 * The previous text of a recording, given to Whisper as its prompt ({@code <|startofprev|>} + tokens) when the
 * next part of the same recording is transcribed: Whisper's own long-form transcription conditions each 30 s
 * window on the text before it, and a part cut at a pause lost that context (a 2 s part alone was misheard).
 * Only text Whisper was sure of is kept, and an unsure part resets it (as Whisper conditions only on windows
 * decoded without fallback and resets its prompt after one), at most
 * {@link #MAX_TOKENS} tokens, for one recording at a time. Pure Java: unit-tested on the JVM.
 */
public final class PromptContext {
    /** tokens of previous text given to the decoder (Whisper allows up to 223; a sentence or two is enough) */
    public static final int MAX_TOKENS = 64;
    /** text tokens are below Whisper's first special token (<|endoftext|>) */
    static final int FIRST_SPECIAL_TOKEN = 50257;
    /** an average log-probability below this is not kept (Whisper's logprob_threshold) */
    public static final double MIN_SCORE = -1.0;
    /** an output that repeats this many prompt tokens or more in a row is the prompt copied, not speech */
    static final int COPY_MIN_TOKENS = 4;

    private int key = 0;
    private String language = null;
    private int[] tokens = new int[0];

    /** The prompt for the next part of recording {@code key} in {@code language}, or null (nothing kept). */
    public synchronized int[] promptFor(int key, String language) {
        if (key == 0 || key != this.key || language == null || !language.equals(this.language) || tokens.length == 0) return null;
        return tokens.clone();
    }

    /**
     * Keeps the text tokens of a part that was accepted (not silence, noise, cut at the length limit, and scored at
     * least {@link #MIN_SCORE}) as the context of its recording; another recording's context is dropped.
     */
    public synchronized void remember(int key, String language, List<Integer> output, double score) {
        if (key == 0 || language == null) return;
        if (score < MIN_SCORE) { forget(key); return; }   //an unsure part: the context is not carried past it
        int[] text = textTokens(output);
        if (text.length == 0) return;
        int[] previous = key == this.key && language.equals(this.language) ? tokens : new int[0];
        int n = Math.min(MAX_TOKENS, previous.length + text.length);
        int[] joined = new int[n];
        int fromText = Math.min(n, text.length);
        int fromPrevious = n - fromText;
        System.arraycopy(previous, previous.length - fromPrevious, joined, 0, fromPrevious);
        System.arraycopy(text, text.length - fromText, joined, fromPrevious, fromText);
        this.key = key;
        this.language = language;
        this.tokens = joined;
    }

    /** magi.330: the longest piece (between 、。 and other marks) a text of fragments only has */
    static final int FRAGMENT_MAX_CHARS = 3;

    /**
     * magi.330 (device 12-14 20:29-20:46, ja+vi, children and a mother): 「お金、お金。」 (-0.72) and 「ここ、お金。」 (-0.98)
     * were kept as the next part's prompt, and Whisper then wrote 「ここ、お金。」 again on 21 parts, each heard a second
     * time without the prompt (+1.2-1.8 s). A text of short pieces only is not carried as context: it holds no sentence
     * to help the next part and is the form Whisper copies.
     */
    public static boolean fragmentsOnly(String text) {
        if (text == null) return false;
        boolean any = false;
        for (String raw : text.split("[、。，．,.!?！？…]+")) {
            String piece = raw.trim();
            if (piece.isEmpty()) continue;
            any = true;
            if (piece.codePointCount(0, piece.length()) > FRAGMENT_MAX_CHARS) return false;
        }
        return any;
    }

    /**
     * Forgets the context of recording {@code key}: after a part Whisper was unsure of, cut in a loop or at the length
     * limit, as Whisper resets its prompt after a window that needed a fallback (an error in the prompt is otherwise
     * carried into every later part: openai/whisper discussion #679, "Investigation of Whisper ASR Hallucinations").
     */
    public synchronized void forget(int key) {
        if (key == this.key) clear();
    }

    /** Forgets the context (the recording ended or the languages changed). */
    public synchronized void clear() {
        key = 0;
        language = null;
        tokens = new int[0];
    }

    /** The text tokens of a decoder output (special tokens such as <|endoftext|> and timestamps left out). */
    static int[] textTokens(List<Integer> output) {
        List<Integer> t = new ArrayList<>();
        for (Integer v : output) if (v != null && v >= 0 && v < FIRST_SPECIAL_TOKEN) t.add(v);
        int[] a = new int[t.size()];
        for (int i = 0; i < a.length; i++) a[i] = t.get(i);
        return a;
    }

    /**
     * Whether a part's output repeats the prompt: {@link #COPY_MIN_TOKENS} or more of its text tokens (at least half
     * of them) appear in a row in the prompt. A prompt can be written out again on silence or noise (the known
     * failure of prompting Whisper); the part is then transcribed again without one.
     */
    public static boolean copiesPrompt(int[] prompt, List<Integer> output) {
        if (prompt == null || prompt.length == 0) return false;
        int[] out = textTokens(output);
        if (out.length < COPY_MIN_TOKENS) return false;
        int longest = 0;
        for (int i = 0; i < out.length; i++) {
            for (int p = 0; p < prompt.length; p++) {
                int k = 0;
                while (i + k < out.length && p + k < prompt.length && out[i + k] == prompt[p + k]) k++;
                if (k > longest) longest = k;
            }
        }
        return longest >= COPY_MIN_TOKENS && longest * 2 >= out.length;
    }

    /** Above this Whisper score a likely copy that also says something new is kept (device magi.86: the speaker
     *  said a similar sentence again, -0.16 / -0.07, and the retry gave the same text, 2.1 s lost; the copies of
     *  the care words on noise scored -0.40 to -0.95). */
    public static final double KEEP_COPY_SCORE = -0.3;

    /** true when the output is only a part of the prompt written out again: no token beyond the copied run. */
    public static boolean copiesWhole(int[] prompt, List<Integer> output) {
        if (prompt == null || prompt.length == 0) return false;
        int[] out = textTokens(output);
        if (out.length == 0) return false;
        for (int p = 0; p < prompt.length; p++) {
            int k = 0;
            while (k < out.length && p + k < prompt.length && out[k] == prompt[p + k]) k++;
            if (k == out.length) return true;
        }
        return false;
    }

    /** magi.212: the text is one of the names (a hint, so in the prompt): said alone, not a copy */
    public static boolean nameOnly(String text, List<String> names) {
        if (text == null || names == null) return false;
        String t = text.replaceAll("[\\s、。,.!?！？「」]", "");
        for (String n : names) if (!n.isEmpty() && t.equals(n.replaceAll("\\s", ""))) return true;
        return false;
    }

    /** A copy of the prompt (see {@link #copiesPrompt}) to transcribe again: not when Whisper was sure and the text
     *  adds tokens of its own (a repeated similar sentence, not the prompt on noise). */
    public static boolean retryCopy(int[] prompt, List<Integer> output, double score) {
        if (!copiesPrompt(prompt, output)) return false;
        return !(score > KEEP_COPY_SCORE && !copiesWhole(prompt, output));
    }
}
