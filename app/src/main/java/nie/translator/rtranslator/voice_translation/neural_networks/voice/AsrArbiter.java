package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.List;

/**
 * Setting "compare Gemini and Whisper" (magi.166, Japanese): both recognise every part, this picks one. Gemini has
 * no score; so both texts are judged on the same points, after the care-word and name fixes:
 * <ul>
 * <li>registered names (Settings) +3 each: Gemini gets names right that Whisper breaks (伊藤美咲 / 糸を見下き);</li>
 * <li>a registered name that only the previous part had, and the other text lacks, -4: Whisper copies names from
 *     its prompt (device magi.162 194830: 田中 said, 鈴木 written after a 鈴木 part);</li>
 * <li>care words +1 each (移乗 vs Gemini's 移動), and words shared with the previous part +1 (the context);</li>
 * <li>Gemini: Latin letters -3 (「Then ちゃん」), a few characters from long audio -2 (「ピコ。」);</li>
 * <li>Whisper: its score below -0.5 -1, below -1 -3.</li>
 * </ul>
 * A tie goes to Gemini (no prompt to copy from). Plain Java, unit-tested (AsrArbiterTest).
 *
 * magi.184 (analysis of the rules above):
 * <ul>
 * <li>the context point (a care word the previous part had) is Gemini's only, and only for a word Whisper's text
 *     lacks: Whisper is given the previous part as its prompt, so a word shared with it is as likely copied as heard
 *     (names already counted a copy -4; care words counted it +1);</li>
 * <li>Whisper's text a near copy of the previous part (character pairs, Dice >= 0.8) while Gemini's is not: -4;</li>
 * <li>Whisper's known endings on silence (ご視聴ありがとうございました, チャンネル登録...): -5; a phrase of 3+ characters
 *     repeated 3+ times in a row (a decoding loop): -3; only when the other text has no such thing;</li>
 * <li>speaking rate, for both: more than 15 letters a second cannot have been said (-2); from 4 s of audio, under
 *     0.75 a second while the other text is at least twice as long, most was not heard (-2; Gemini's 「ピコ。」 rule
 *     stays as it was);</li>
 * <li>Latin letters: care abbreviations (SpO2, ADL, BMI, CT, MRI, OK, PT, OT, ST) are not counted.</li>
 * </ul>
 * Pick.why lists the rules that fired, for the asr_compare log line.
 */
public final class AsrArbiter {
    private AsrArbiter() {}

    /** preference key (Settings): on with geminiJaAsr, both recognise every Japanese part */
    public static final String KEY = "asrCompareJa";

    static final double TIE_WHISPER_SCORE = -0.35;

    /** magi.212: whether a Japanese text has a care word or a name in it (an anchor: not made up on Nepali sound) */
    public static boolean anchored(String text, List<String> names) {
        if (text == null) return false;
        for (String c : CARE_WORDS) if (text.contains(c)) return true;
        if (names != null) for (String n : names) if (!n.isEmpty() && text.contains(n)) return true;
        return false;
    }

    static final String[] CARE_WORDS = {"移乗", "介助", "誘導", "居室", "褥瘡", "車椅子", "排泄", "口腔", "誤嚥", "嚥下", "清拭",
            "更衣", "臥床", "体位変換", "服薬", "摘便", "端座位", "おむつ", "トイレ", "ベッド", "食堂", "入浴"};

    /** the verdict: which text, and both points for the log */
    public static final class Pick {
        /** gemini: Gemini's text; drop: neither (Whisper heard noise, Gemini's text looks like noise too) */
        public final boolean gemini, drop;
        public final int geminiPoints, whisperPoints;
        /** the rules that fired (magi.184), "" when none */
        public final String why;
        Pick(boolean gemini, boolean drop, int g, int w) { this(gemini, drop, g, w, ""); }
        Pick(boolean gemini, boolean drop, int g, int w, String why) { this.gemini = gemini; this.drop = drop; this.geminiPoints = g; this.whisperPoints = w; this.why = why; }
    }

    private static final String LATIN = "(?s).*[A-Za-zＡ-Ｚａ-ｚ].*";
    /** care abbreviations that are said as letters: not "Latin noise" */
    private static final java.util.regex.Pattern CARE_ABBREVIATIONS = java.util.regex.Pattern.compile("(?i)SpO2|ADL|BMI|MRI|CT|OK|PT|OT|ST|IVH|HOT|AED|LINE|WC|NG|ID|PC");   //magi.237: LINE..PC
    /** Whisper's known text on silence or noise (subtitles of its training videos) */
    static final String[] WHISPER_ENDINGS = {"ご視聴ありがとうございました", "チャンネル登録", "高評価", "字幕", "最後までご覧いただき"};
    /** a phrase of 3+ characters said 3+ times in a row */
    private static final java.util.regex.Pattern LOOP = java.util.regex.Pattern.compile("(.{3,}?)(?:[、。,\\s]*\\1){2,}");

    private static boolean anyLatin(String s) {
        return CARE_ABBREVIATIONS.matcher(s).replaceAll("").matches(LATIN);
    }

    /** magi.239: Latin noise only when the letters are mostly Latin ("Thank you."): a Japanese sentence with a model
     *  or a name in letters (device 12-10 13:46 「認められた特許技術 FTC 比例制御回路」, Whisper empty) was dropped */
    private static boolean latin(String s) {
        String t = CARE_ABBREVIATIONS.matcher(s).replaceAll("");
        if (!t.matches(LATIN)) return false;
        int latin = 0, ja = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= 'Ａ' && c <= 'Ｚ') || (c >= 'ａ' && c <= 'ｚ')) latin++;
            else if ((c >= '\u3040' && c <= '\u30FF') || Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN) ja++;
        }
        return latin >= ja;
    }

    private static boolean endingOrLoop(String s, StringBuilder kind) {
        for (String e : WHISPER_ENDINGS) if (s.contains(e)) { kind.append("ending"); return true; }
        if (LOOP.matcher(s).find()) { kind.append("loop"); return true; }
        return false;
    }

    /** Dice coefficient of the character pairs of the letters (0..1) */
    static double similar(String a, String b) {
        if (a == null || b == null) return 0;
        java.util.Map<String, Integer> pa = pairs(a);
        java.util.Map<String, Integer> pb = pairs(b);
        int na = 0, nb = 0, both = 0;
        for (int v : pa.values()) na += v;
        for (int v : pb.values()) nb += v;
        if (na + nb == 0) return 0;
        for (java.util.Map.Entry<String, Integer> e : pa.entrySet()) both += Math.min(e.getValue(), pb.getOrDefault(e.getKey(), 0));
        return 2.0 * both / (na + nb);
    }

    private static java.util.Map<String, Integer> pairs(String s) {
        StringBuilder l = new StringBuilder();
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) l.append(s.charAt(i));
        java.util.Map<String, Integer> m = new java.util.HashMap<>();
        for (int i = 0; i + 1 < l.length(); i++) m.merge(l.substring(i, i + 2), 1, Integer::sum);
        return m;
    }

    /**
     * @param gemini   Gemini's text, care- and name-fixed (not empty)
     * @param whisper  Whisper's text, fixed the same way, or null when Whisper kept nothing (noise, silence)
     * @param score    Whisper's score (average log probability)
     * @param audioMs  length of the part
     * @param names    the registered names (NameHints.name of each entry)
     * @param previous the last kept Japanese text, or null
     */
    public static Pick pick(String gemini, String whisper, double score, long audioMs, List<String> names, String previous) {
        return pick(gemini, whisper, score, audioMs, audioMs, names, previous);
    }

    /** @param voicedMs magi.212: the part's length with sound (PhraseSplit.voicedMillis): 「はい」 in 6 s of mostly
     *                  kept silence is not tiny */
    /** magi.219: with Whisper empty, a part whose most periodic frame is below this has no voice: Gemini's text dropped */
    static final double UNVOICED_PART = 0.3;

    public static Pick pick(String gemini, String whisper, double score, long audioMs, long voicedMs, List<String> names, String previous) {
        return pick(gemini, whisper, score, audioMs, voicedMs, names, previous, 0);
    }

    /** @param voicing magi.216: the part's pitch periodicity (Voicing, 0..1; 0 when not measured). With Whisper empty,
     *                 a short Gemini text from a long part was dropped as noise (g-tiny): right for a click in 6 s of
     *                 noise, wrong for 「いいえ」 after 4-5 s of kept silence (PhraseSplit.SILENCE_KEEP_MILLIS). A voiced
     *                 part keeps it */
    public static Pick pick(String gemini, String whisper, double score, long audioMs, long voicedMs, List<String> names, String previous, double voicing) {
        return pick(gemini, whisper, score, audioMs, voicedMs, names, previous, voicing, true);
    }

    /** @param prompted magi.240 (desk check): false when the second text is Parakeet's, which has no prompt: the
     *                  "copied the previous part" rules (w-copy, a name only the previous part had -4) are Whisper's */
    public static Pick pick(String gemini, String whisper, double score, long audioMs, long voicedMs, List<String> names, String previous, double voicing, boolean prompted) {
        boolean tiny = letters(gemini) <= 3 && audioMs >= 4000;   //「ピコ。」 from 6 s of sound
        if (whisper == null || whisper.trim().isEmpty()) {
            //Whisper judged it noise or silence: Gemini's text stands unless it looks like noise as well
            //magi.219: Whisper heard nothing and the part has no pitch period at all: Gemini's text is noise too, any
            //length (measured, voicing > 0, below 0.3: rustling 0.1, a voiced word 0.9)
            boolean unvoiced = voicing > 0 && voicing < UNVOICED_PART;
            boolean drop = (tiny && voicing < Voicing.VOICED) || latin(gemini) || unvoiced;
            return new Pick(!drop, drop, 0, 0, drop ? (tiny ? "g-tiny" : latin(gemini) ? "g-latin" : "g-unvoiced") : "");
        }
        StringBuilder why = new StringBuilder();
        int g = points(gemini, whisper, names, previous, true, true), w = points(whisper, gemini, names, previous, false, prompted);
        if (anyLatin(gemini) && !anyLatin(whisper)) { g -= 3; why.append(" g-latin"); }   //beside Whisper's text: any letters count (「Then ちゃん」)
        //magi.212: with Whisper's text there, by the length with sound (「はい」 in 6 s of kept silence is not tiny).
        //Whisper empty (above) stays on the clip length: a click in 6 s of noise has little sound too (desk check)
        if (tiny && voicedMs >= 4000 && letters(whisper) > letters(gemini)) { g -= 2; why.append(" g-tiny"); }
        if (score < -1.0) { w -= 3; why.append(" w-unsure"); } else if (score < -0.5) { w -= 1; why.append(" w-score"); }
        //magi.184: Whisper copied its prompt (the previous part) as a whole; Gemini has no prompt
        if (prompted && previous != null && similar(whisper, previous) >= 0.8 && similar(gemini, previous) < 0.5) { w -= 4; why.append(" w-copy"); }
        //magi.184: endings on silence and decoding loops, when only one text has them
        StringBuilder gk = new StringBuilder(), wk = new StringBuilder();
        boolean gBad = endingOrLoop(gemini, gk), wBad = endingOrLoop(whisper, wk);
        if (wBad && !gBad) { w -= wk.toString().equals("ending") ? 5 : 3; why.append(" w-").append(wk); }
        if (gBad && !wBad) { g -= gk.toString().equals("ending") ? 5 : 3; why.append(" g-").append(gk); }
        //magi.184: speaking rate
        if (audioMs > 0) {
            double sec = audioMs / 1000.0;
            int lg = letters(gemini), lw = letters(whisper);
            if (lw / sec > 15 && lg / sec <= 15) { w -= 2; why.append(" w-fast"); }
            if (lg / sec > 15 && lw / sec <= 15) { g -= 2; why.append(" g-fast"); }
            if (audioMs >= 4000 && lw / sec < 0.75 && lg >= 2 * Math.max(1, lw)) { w -= 2; why.append(" w-short"); }
            if (!tiny && audioMs >= 4000 && lg / sec < 0.75 && lw >= 2 * Math.max(1, lg)) { g -= 2; why.append(" g-short"); }
        }
        //magi.212: a tie goes to a sure Whisper (it was Gemini's always)
        boolean geminiWins = g > w || (g == w && score < TIE_WHISPER_SCORE);
        if (g == w && !geminiWins) why.append(" tie-w");
        return new Pick(geminiWins, false, g, w, why.toString().trim());
    }

    /** @param context whether a care word the previous part had counts +1 (Gemini only: Whisper's prompt is that part) */
    private static int points(String text, String other, List<String> names, String previous, boolean context, boolean prompted) {
        int p = 0;
        for (String n : names) {
            if (n.isEmpty()) continue;
            if (text.contains(n)) {
                p += 3;
                //copied from the previous part: the other recognizer heard no such name here. Whisper only (its prompt is
                //that part); magi.211: Gemini, which has no prompt, lost a name said twice in a row (+3 -4)
                if (!context && prompted && previous != null && previous.contains(n) && !other.contains(n)) p -= 4;
            }
        }
        for (String c : CARE_WORDS) {
            if (!text.contains(c)) continue;
            p += 1;
            if (context && previous != null && previous.contains(c) && !other.contains(c)) p += 1;   //only a word that tells the two apart
        }
        return p;
    }

    private static int letters(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) n++;
        return n;
    }
}
