package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Simultaneous translation in the manual mode (a language button): while the speaker goes on talking, the
 * recording is cut at each pause and the part so far is recognised and translated at once; the recording itself
 * goes on. The recording still ends after {@link #END_PAUSE_MILLIS} of silence (or a tap).
 * <p>
 * A part ends at a pause of {@link #PAUSE_MILLIS} after near speech (a clause or a sentence; the pauses inside
 * a word or between quick words are shorter) once it holds {@link #MIN_PART_MILLIS} of audio (a short "はい、"
 * stays with what follows: a part translated alone loses its context). A part that reaches the length cap
 * without a pause is cut there too, so a long talk is no longer cut off at 29 s.
 * <p>
 * Times are milliseconds of System.currentTimeMillis; a "last speech" or "cut" of 0 means none. Plain Java.
 */
public final class PhraseSplit {
    /** silence after near speech that ends a part */
    static final int PAUSE_MILLIS = 1000;   // 0.8 s cut inside sentences where a soft syllable was not judged speech
    /** audio a part must hold (pre-roll included) before a pause ends it */
    static final int MIN_PART_MILLIS = 4000;   // 2 s parts (「古田さんを」「その後は」) were recognised without context and
    // came out garbled (device magi.35: 「…胃動産をブリッドブリッド」), while one 28 s talk came out right
    /** silence that ends the whole recording (the recorder's MANUAL_SILENCE_END_MILLIS) */
    static final int END_PAUSE_MILLIS = 1500;
    /** silence kept at the start of the next part (lead-in; the pause before it is at least PAUSE_MILLIS) */
    static final int LEAD_IN_MILLIS = 500;   // more of the boundary is heard again: a word cut at it is not lost

    /** conversation mode: a recording that has heard no speech for this long ends (the room is not recorded for hours) */
    static final int KEEP_LISTENING_IDLE_MILLIS = 10 * 60 * 1000;   //magi.292: 3 -> 10 min (in a pocket a quiet spell of a few minutes ended the conversation)
    /** parts recognised or translated but not yet shown, above which no new part is cut while the speaker goes on:
     *  the talk is held and handed on as one longer part, so the delay does not keep growing */
    static final int MAX_PARTS_IN_FLIGHT = 2;
    /** a count that has not moved for this long is not trusted (a result that never came must not hold every cut) */
    static final int IN_FLIGHT_STALE_MILLIS = 30_000;

    /** conversation mode, nobody speaking: silence kept in front of the next speech (the VAD confirms speech a
     *  little late); older silence is dropped instead of being recognised with the next part (device magi.30: a
     *  part of 24.6 s, mostly the silence since the previous one, took the encoder 4.5 s instead of 2) */
    static final int SILENCE_KEEP_MILLIS = 5000;   // 1 s dropped speech the VAD / noise gate had not judged near
    // speech yet (device magi.35: the first part was 2.4 s of a 4.2 s start, words lost); the encoder runs over 10 s at
    // least, so keeping up to 5 s costs nothing for a short part

    private PhraseSplit() {}

    /** magi.216: a part is not recognised when it had at most this many speech reads (~120 ms each)... */
    static final int UNVOICED_MAX_SPEECH_READS = 2;
    /** ...and at most this many voiced ones (Voicing.VOICED): rustling gave 0, 「はい」 is voiced through. magi.219: 0,
     *  not 1: in a loud room (gate threshold 1763-2673, 12-09 17:15-17:20) real 6 s sentences were counted with 1
     *  voiced read (the reads under the gate are not counted); one BGM part with 1 is recognised rather than lose those */
    static final int UNVOICED_MAX_VOICED_READS = 0;

    /** magi.242: device 12-10 20:57-02:49 (screen off, a room at night): parts of 3-7 speech reads with not one voiced
     *  read (doors, steps) were recognised, 3-5 s each in the background, into 「(ドアの音)」「(スタッフ)」「ビクラム」.
     *  With no voiced read at all, up to this many speech reads (~1 s) are not recognised either */
    static final int UNVOICED_ZERO_MAX_SPEECH_READS = 8;   //magi.246: not used (kept for the record)

    /** magi.399: a two-language part Parakeet left empty with at most this many speech reads (~120 ms each) */
    static final int DUAL_EMPTY_MAX_SPEECH_READS = 7;
    /** magi.399: Parakeet heard first in a two-language part wrote nothing and the part is short: nothing said (-1: unknown, no) */
    public static boolean emptyShortInDual(int speechReads) {
        return speechReads >= 0 && speechReads <= DUAL_EMPTY_MAX_SPEECH_READS;
    }

    /** a Japanese and Nepali part with at most this many speech reads (~120 ms each): one or two words */
    static final int DUAL_SHORT_MAX_SPEECH_READS = 10;
    /** the Japanese model writes one in six short Nepali replies and numbers as a short Japanese word and is sure of it. For
     *  most of them its score is below this, for Japanese only in a quarter of the short parts (ColabMagi asr/lang_app.py) */
    static final double DUAL_SHORT_ASK_BELOW = -0.06;
    /** the Nepali text of such a part is taken when it scores at most this much less than the Japanese one */
    static final double DUAL_SHORT_BEHIND = 0.25;
    /** whether the Nepali model hears a part the Japanese model is sure of too (speechReads -1: unknown, no) */
    public static boolean askNepaliWhenShort(int speechReads, double jaScore) {
        return speechReads >= 0 && speechReads <= DUAL_SHORT_MAX_SPEECH_READS && jaScore < DUAL_SHORT_ASK_BELOW;
    }

    /** a long part with this much Japanese written for it (letters a second; speech gives 5 to 8) is Japanese all through,
     *  or Nepali all through that the Japanese model wrote as Japanese: its start tells which */
    static final long NEPALI_START_FROM_MS = 12_000;
    static final int NEPALI_START_MS = 8_000, NEPALI_START_LETTERS = 3;
    /** the Japanese model is sure, yet the Nepali one is asked (ParakeetNe.ASK_BELOW): whether it hears the first
     *  NEPALI_START_MS first, and the whole part only when it writes something there. Device magi.602 12-29 04:51:52: 18.5 s
     *  of Japanese (-0.17), then 8.6 s for the Nepali model to write nothing */
    public static boolean askNepaliAtStart(boolean sureJapanese, long audioMs, int letters) {
        return sureJapanese && audioMs >= NEPALI_START_FROM_MS && letters * 1000L >= NEPALI_START_LETTERS * audioMs;
    }

    /** setting speakerLanguage, a part of somebody who has spoken only Japanese: this much of its start is enough. For the
     *  first 2.5 s of 164 Nepali sentences the Nepali model wrote something in 162, the other two were nothing to the
     *  Japanese model either (that hears the whole part). A shorter part is heard whole */
    static final int KNOWN_START_MS = 3_000;
    static final long KNOWN_START_FROM_MS = 5_000;

    /** magi.271: the recorder's voicing counts of the last parts it handed on, by identity (read by the recognizer) */
    private static final java.util.ArrayDeque<Object[]> partVoicing = new java.util.ArrayDeque<>();

    public static synchronized void putPartVoicing(float[] data, int voicedReads, double maxVoicing) {
        putPartVoicing(data, voicedReads, maxVoicing, -1);
    }

    /** magi.298: with the part's speech reads too (-1: unknown) */
    public static synchronized void putPartVoicing(float[] data, int voicedReads, double maxVoicing, int speechReads) {
        putPartVoicing(data, voicedReads, maxVoicing, speechReads, false);
    }

    /** magi.307: with whether the automatic mode (center button) recorded it */
    public static synchronized void putPartVoicing(float[] data, int voicedReads, double maxVoicing, int speechReads, boolean automatic) {
        if (data == null) return;
        partVoicing.addLast(new Object[]{data, voicedReads, maxVoicing, speechReads, automatic});
        while (partVoicing.size() > 32) partVoicing.pollFirst();   //magi.307: was 8; a jammed queue holds more parts
    }

    /** magi.307: an automatic-mode part the recorder heard no voiced read in (-1 voiced: unknown, false) */
    public static synchronized boolean automaticWithoutVoice(float[] data) {
        for (Object[] a : partVoicing) if (a[0] == data) return (Boolean) a[4] && (Integer) a[1] == 0;
        return false;
    }

    /** a part the automatic mode recorded (not known: false) */
    static synchronized boolean automatic(float[] data) {
        for (Object[] a : partVoicing) if (a[0] == data) return (Boolean) a[4];
        return false;
    }

    /** a part with at least this many voiced reads (~120 ms each), at least half of its speech reads, was somebody speaking */
    static final int SPOKEN_MIN_VOICED_READS = 4;

    /** Speech, not noise (real speech counted 6/6, 8/8, 12/12; rustling 0/10 to 3/64): what was said in it and not
     *  recognised is worth telling. Unknown counts (-1): no. */
    public static boolean spoken(int speechReads, int voicedReads) {
        return speechReads > 0 && voicedReads >= SPOKEN_MIN_VOICED_READS && voicedReads * 2 >= speechReads;
    }

    public static synchronized boolean spoken(float[] data) {
        for (Object[] a : partVoicing) if (a[0] == data) return spoken((Integer) a[3], (Integer) a[1]);
        return false;
    }

    /** magi.307: such a part is not recognised while other parts wait behind it or it has waited long: in a care room
     *  the automatic mode recorded rustling and beeps (voiced reads 0) every few seconds, Whisper took 8-11 s on each
     *  to write (音) or [(und)], and real speech waited up to 131 s (device 12-13). Quiet speech can also count 0 voiced
     *  reads (magi.246), so with nothing waiting such a part is still recognised */
    static final long NO_VOICE_MAX_WAIT_MILLIS = 4000;

    public static boolean skipWithoutVoice(boolean automaticWithoutVoice, int behind, long waitedMillis) {
        return automaticWithoutVoice && (behind > 0 || waitedMillis > NO_VOICE_MAX_WAIT_MILLIS);
    }

    /** magi.409: the recorder's voice token (its last voice time) of each automatic recording it handed on, by identity */
    private static final java.util.ArrayDeque<Object[]> speculationTokens = new java.util.ArrayDeque<>();

    public static synchronized void putSpeculationToken(float[] data, long token) {
        if (data == null) return;
        speculationTokens.addLast(new Object[]{data, token});
        while (speculationTokens.size() > 8) speculationTokens.pollFirst();
    }

    /** magi.642: the parts cut at the length cap while the speaker goes on, by identity, until {@link #takeCapCut}
     *  asks (the recogniser: such a part ends inside a word, CtcCheck.withoutTailAfterCut) */
    private static final java.util.ArrayDeque<Object[]> capCuts = new java.util.ArrayDeque<>();

    public static synchronized void putCapCut(float[] data) {
        if (data == null) return;
        capCuts.addLast(new Object[]{data});
        while (capCuts.size() > 8) capCuts.pollFirst();
    }

    public static synchronized boolean takeCapCut(Object data) {
        return capCuts.removeIf(a -> a[0] == data);
    }

    /** the audio waits as 16 bit: what is known of it goes to {@code to} (a stand-in, then the new array), and the
     *  old array is not held here any more */
    public static synchronized void rekey(Object from, Object to) {
        for (Object[] a : partVoicing) if (a[0] == from) a[0] = to;
        for (Object[] a : speculationTokens) if (a[0] == from) a[0] = to;
        for (Object[] a : capCuts) if (a[0] == from) a[0] = to;
    }

    /** the token the recorder gave this audio, 0 when none */
    public static synchronized long speculationToken(float[] data) {
        for (Object[] a : speculationTokens) if (a[0] == data) return (Long) a[1];
        return 0;
    }

    /** {voicedReads, maxVoicing} of this audio, or null when the recorder did not hand it on */
    public static synchronized double[] partVoicing(float[] data) {
        for (Object[] a : partVoicing) if (a[0] == data) return new double[]{(Integer) a[1], (Double) a[2]};
        return null;
    }

    /** magi.298: the speech reads the recorder counted in this part, or -1 when unknown */
    public static synchronized int partSpeechReads(float[] data) {
        for (Object[] a : partVoicing) if (a[0] == data) return (Integer) a[3];
        return -1;
    }

    /** magi.298: letters (no spaces or punctuation) a recognised text may have per speech read (~70 ms): about 57 a
     *  second, several times the fastest speech (Japanese ~12, Vietnamese ~20 letters a second); a quiet speaker the
     *  gate heard only in part still fits under it */
    static final double MAX_LETTERS_PER_SPEECH_READ = 4.0;
    /** ...checked only from this many letters (a short reply over one or two reads is left alone) */
    static final int MIN_LETTERS_CHECKED = 16;

    /** magi.298: far more text than the speech heard could hold (device 12-12 19:38: 25 letters over 3 speech reads,
     *  Whisper's 「1987年(昭和62年)4月1日 東京都交通局…」; a real sentence: 84 letters over 215 reads) */
    public static boolean tooMuchText(String text, int speechReads) {
        if (text == null || speechReads < 0) return false;
        int letters = 0;
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            if (Character.isLetterOrDigit(c)) letters++;
            i += Character.charCount(c);
        }
        return letters >= MIN_LETTERS_CHECKED && letters > MAX_LETTERS_PER_SPEECH_READ * Math.max(1, speechReads);
    }

    /** magi.426 (BUG-14, device magi.419: 36-41 correct letters from Parakeet dropped as "more than was said" with a
     *  background of 240-362, where the raised gate counted few speech reads): letters a second of the part that
     *  real speech still fits under (Japanese ~8 a second, fast ~12) */
    static final double MAX_LETTERS_PER_SECOND = 12.0;
    /** the same for Vietnamese, written with more letters: VietASR's texts of 1,017 real parts have 7 to 11 a second, 99%
     *  under 16 and none over 18.3 (ColabMagi asr/lang_vi.py) */
    static final double MAX_VI_LETTERS_PER_SECOND = 20.0;

    /** magi.426: the text fits the part's whole length at a speaking rate; false when unknown */
    public static boolean fitsPartLength(String text, int samples, int sampleRate) {
        return fitsPartLength(text, samples, sampleRate, MAX_LETTERS_PER_SECOND);
    }

    static boolean fitsPartLength(String text, int samples, int sampleRate, double lettersPerSecond) {
        if (text == null || samples <= 0 || sampleRate <= 0) return false;
        int letters = 0;
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            if (Character.isLetterOrDigit(c)) letters++;
            i += Character.charCount(c);
        }
        return letters <= lettersPerSecond * samples / sampleRate;
    }

    public static boolean unvoicedPart(int speechReads, int voicedReads) {
        //magi.246: off again (Ken 12-11: Japanese spoken quietly at the first press was not recognised); the night
        //noise it was for no longer comes: recording stops in the background (magi.244)
        return speechReads <= UNVOICED_MAX_SPEECH_READS && voicedReads <= UNVOICED_MAX_VOICED_READS;
    }

    /** magi.219: silence kept before a part's first speech read (the VAD judges speech up to ~1 s late, magi.35) */
    static final int LEAD_SILENCE_MILLIS = 1500;

    /** magi.219: the part without the silence more than LEAD_SILENCE_MILLIS before its first speech read
     *  ({@code speechMillisFromEnd} before the part's end; -1: unknown, kept whole) */
    public static float[] trimLead(float[] part, int sampleRate, long speechMillisFromEnd) {
        if (part == null || speechMillisFromEnd < 0 || sampleRate <= 0) return part;
        long keep = (speechMillisFromEnd + LEAD_SILENCE_MILLIS) * sampleRate / 1000;
        if (keep >= part.length) return part;
        return java.util.Arrays.copyOfRange(part, (int) (part.length - keep), part.length);
    }

    /** the noise reduction starts this much before where the recognition will hear the part from (trimLead), so that
     *  what it is handed later still begins inside what it worked on */
    static final int SO_FAR_MARGIN_MILLIS = 250;

    /** samples at the start of a part of {@code size} samples that the noise reduction leaves out: the silence kept before
     *  the speech (up to SILENCE_KEEP_MILLIS), as {@link #trimLead} with SO_FAR_MARGIN_MILLIS more; -1 speech: none */
    public static int soFarSkip(int size, int sampleRate, long speechMillisFromEnd) {
        if (speechMillisFromEnd < 0 || sampleRate <= 0) return 0;
        long keep = (speechMillisFromEnd + LEAD_SILENCE_MILLIS + SO_FAR_MARGIN_MILLIS) * sampleRate / 1000;
        return (int) Math.max(0, size - keep);
    }

    /** samples of SILENCE_KEEP_MILLIS */
    public static int silenceKeepSamples(int sampleRate) {
        return (int) ((long) SILENCE_KEEP_MILLIS * Math.max(0, sampleRate) / 1000);
    }

    // a Japanese part ending in a particle, a て/で form or a comma: the sentence goes on in the next part
    private static final java.util.regex.Pattern JA_CONTINUES = java.util.regex.Pattern.compile(
            "(を|に|が|は|で|と|へ|から|まで|より|の|も|や|て|って|けど|けれど|けれども|ので|のに|たら|なら|ながら|ように|ための|ため|という|"
            + "必要な|大切な|大事な|きれいな|簡単な|安全な|色々な|いろいろな|様々な|さまざまな|、|,)\\s*$");   // 必要な: a noun follows (device magi.30)
    private static final java.util.regex.Pattern JA_SENTENCE_END = java.util.regex.Pattern.compile("[。．.？?！!」』]\\s*$");

    /**
     * Whether a recognised Japanese part stops in the middle of a sentence (「古田さんを」 cut at a pause, device log
     * magi.29: translated alone as फिल्टरजीलाई): then its text waits and goes with the next part.
     */
    public static boolean jaContinues(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (JA_CUT_PERIOD.matcher(t).find()) return true;
        return !t.isEmpty() && !JA_SENTENCE_END.matcher(t).find() && JA_CONTINUES.matcher(t).find();
    }

    /**
     * A case particle with a full stop after it: the recogniser ends every part with 。, also one cut in the middle
     * of a sentence (device magi.345 12-16 15:08: 「古田さんを三人で。」 was translated alone as फुरुता जी त्रिजोडी मिलेर।,
     * its 「ベッドに移動します」 came in the next part). Not て (「待って。」 is a request) nor から / の / も (「だから。」
     * 「行くの。」 「私も。」 end a sentence).
     */
    private static final java.util.regex.Pattern JA_CUT_PERIOD = java.util.regex.Pattern.compile(
            "(を|に|が|で|と|へ|まで|けど|ので|のに|ながら|ように|ための|という)[。．.]\\s*$");

    /** the text without a full stop put at the cut after a case particle (see {@link #jaContinues}), to be joined */
    public static String withoutCutPeriod(String text) {
        if (text == null) return null;
        String t = text.trim();
        return JA_CUT_PERIOD.matcher(t).find() ? t.replaceAll("[。．.]\\s*$", "") : text;
    }

    /** magi.428 (setting capPartJoin, off by default): a Japanese part cut at the length cap (the speaker goes on)
     *  translates its earlier sentences now and holds its last one for the next part (the cut fell inside it) */
    public static final String CAP_PART_JOIN_KEY = "capPartJoin";

    /** magi.428: {earlier sentences, last sentence} of a part cut at the cap, a trailing 「。」 taken off the last
     *  sentence only; earlier is "" when there is one sentence; null when there is nothing to hold */
    public static String[] capSplit(String text) {
        if (text == null) return null;
        String t = text.trim();
        while (t.endsWith("。") || t.endsWith("．")) t = t.substring(0, t.length() - 1).trim();
        if (t.isEmpty()) return null;
        int i = t.length() - 1;
        while (i >= 0 && "。．？！?!".indexOf(t.charAt(i)) < 0) i--;
        String earlier = t.substring(0, i + 1).trim(), last = t.substring(i + 1).trim();
        if (last.isEmpty()) return null;   // ends with ？ or ！: a whole sentence, nothing held
        return new String[]{earlier, last};
    }

    /** a part cut at the cap that already holds an earlier one is held again only up to this length */
    static final int CAP_JOINED_MAX_CHARS = 60;

    /**
     * {@link #capSplit}, for a text that may begin with a part held before ({@code again}). One unbroken sentence that
     * long is not held a second time (null: translated now): a TV beside the phone joined five parts, and their
     * translation came more than 90 s late.
     */
    /** setting capWholeNow (off by default, with capPartJoin): a last sentence said to its end is not held */
    public static final String CAP_WHOLE_NOW_KEY = "capWholeNow";

    /**
     * As {@link #capHold(String, boolean)}; {@code whole} (jane.SentenceEnd): the last sentence is said to its end, so
     * the cap fell between two sentences and nothing is held. Device magi.581 12-28 20:32 (9 minutes of news): 15 of 23
     * holds were whole sentences; each waited for the next part (about 12 s) and went on joined to its first sentence,
     * 50 to 95 characters that took 3.5 to 9 s to translate, with the translations behind them waiting up to 9.8 s
     */
    public static String[] capHold(String text, boolean again, java.util.function.Predicate<String> whole) {
        return capHold(text, again, whole, false);
    }
    /** a part of one long sentence only is not held either ({@code wholeNow}, setting capWholeNow) */
    public static final int CAP_ONE_SENTENCE_NOW_CHARS = 20;
    /**
     * {@code wholeNow}: a part that is one sentence of {@link #CAP_ONE_SENTENCE_NOW_CHARS} characters or more goes now
     * as well (device magi.624 12-29: a list of names, 34 and 35 characters, no sentence-ending form, was held whole
     * twice and its first words were translated 26.6 s after they were said)
     */
    public static String[] capHold(String text, boolean again, java.util.function.Predicate<String> whole, boolean wholeNow) {
        String[] cap = capSplit(text);
        if (cap != null && (whole.test(cap[1]) || wholeNow && cap[0].isEmpty() && cap[1].length() >= CAP_ONE_SENTENCE_NOW_CHARS)) return null;
        return capHold(text, again);
    }

    public static String[] capHold(String text, boolean again) {
        String[] cap = capSplit(text);
        return cap != null && again && cap[0].isEmpty() && cap[1].length() > CAP_JOINED_MAX_CHARS ? null : cap;
    }

    /**
     * A held text and the next part, one text: the held text's 。 put back when it was said to its end ({@code whole}:
     * jane.SentenceEnd) and the next part does not go on with it. The recogniser ends every part with 。, so a part cut
     * at the cap between two sentences is held as well (device magi.581 12-28, 9 minutes of news: 15 of 23 holds were
     * whole sentences, joined without their 。 into the next). 「いいです」+「よね」 and 「ありがとう」+「ございます」 stay one.
     * 422,202 lines of everyday chat cut at every character: 97.4% of the sentence ends that {@code whole} takes get
     * their 。; of 184,222 cuts inside a sentence that it takes for an end, 29,185 get one, nearly all before another
     * sentence written without its own mark (「そうです」「そうですね」)
     */
    /** a held text of fewer characters is joined even when the next part begins with it (「ね」+「ねえ」) */
    static final int SAID_AGAIN_MIN_CHARS = 3;

    public static String joinHeld(String held, String next, java.util.function.Predicate<String> whole) {
        String n = next.trim();
        //the speaker said the held words again (nobody answered them for 2 s), or the lead-in heard them again: once
        String h = held.trim().replaceAll("[。．.！？!?、,，]+$", "");
        if (h.length() >= SAID_AGAIN_MIN_CHARS && n.startsWith(h)) return next;
        boolean stop = whole.test(held) && !n.isEmpty() && !JA_GOES_ON.matcher(n).lookingAt();
        return stop ? held + "。" + next : held + next;
    }

    /** the start of a part that goes on with the sentence before it (よね, けど, ございます, ように, かな, と思う, ...) */
    private static final java.util.regex.Pattern JA_GOES_ON = java.util.regex.Pattern.compile(
            "(よ|ね|けど|けれど|が[、,ね]|か[ねなー]|ござ|でし|です|っけ|もん|もの|から|ので|し[、,ね]|って|わ|な[ー、]|ー|ぞ|さ[、ー]|う[にながで]|らね|ら[、,]|と[思言か]|[、,，])");

    /** the shortest repeated start taken for the lead-in heard twice (two characters are often a real repetition) */
    static final int OVERLAP_MIN_CHARS = 3;
    /** the longest one looked for */
    static final int OVERLAP_MAX_CHARS = 10;
    /** the repeated words end at most this many characters before the end of the previous part (its cut syllable) */
    //magi.395: 4 -> 2 (device 12-19 06:57:24: 「…ベッド動きます。」 then 「ベッドは上に…」 lost its ベッド, 4 characters
    //after it were a whole word, not a cut syllable; the cut one of 「…中村さんめん」 is 2)
    static final int OVERLAP_END_SLACK = 2;

    /** speech this shortly before a cut can be inside the lead-in: its length and two reads of the microphone */
    static final long LEAD_SPEECH_MILLIS = LEAD_IN_MILLIS + 240;

    /**
     * Whether the part after a cut begins with speech the part before it held too. Not after a pause longer than the
     * lead-in: the same words at its start were then said again (device magi.638: the start of a care instruction was
     * dropped, 2.8 s after a short sentence with the same words).
     *
     * @param betweenSentences cut between two sentences: the next part gets no lead-in
     * @param quietMillis      from the last speech to the cut; negative: unknown
     */
    public static boolean leadInSpoken(boolean atCap, boolean betweenSentences, long quietMillis) {
        return !betweenSentences && (atCap || quietMillis >= 0 && quietMillis < LEAD_SPEECH_MILLIS);
    }

    /** the parts handed on that begin with such speech, until {@link #takeLeadSpoken} asks for them */
    private static final java.util.ArrayDeque<float[]> leadSpoken = new java.util.ArrayDeque<>();

    public static synchronized void putLeadSpoken(float[] data) {
        leadSpoken.addLast(data);
        while (leadSpoken.size() > 4) leadSpoken.pollFirst();
    }

    public static synchronized boolean takeLeadSpoken(float[] data) {
        return leadSpoken.removeIf(a -> a == data);
    }

    /**
     * The next part of a recording without the words it heard again: each part starts with the last 0.5 s before
     * its cut (the lead-in, so a word cut there is not lost), and when that was speech, its words come out twice.
     * Device 12-16 (TV voice, n to n): 「…中村さんめん」 then 「村さんですよろしくお願いいたします」 (shown and translated
     * as मुरा जी हुँ). The start of {@code next} is dropped when it is found at the end of {@code prev} (3 to 10
     * characters, ending within the last 2, which may be the cut syllable misheard). A repeated part as a whole is
     * kept (the speaker said it again).
     */
    public static String dropOverlap(String prev, String next) {
        if (prev == null || next == null) return next;
        String p = prev.trim().replaceAll("[。．.、，,！!？?\\s]+$", "");
        String n = next.trim();
        if (p.isEmpty() || n.isEmpty()) return next;
        String tail = p.length() > OVERLAP_MAX_CHARS + OVERLAP_END_SLACK ? p.substring(p.length() - OVERLAP_MAX_CHARS - OVERLAP_END_SLACK) : p;
        for (int k = Math.min(OVERLAP_MAX_CHARS, n.length()); k >= OVERLAP_MIN_CHARS; k--) {
            if (Character.isHighSurrogate(n.charAt(k - 1))) continue;   //not through the middle of a character
            String head = n.substring(0, k);
            if (!head.matches("[^。．.、，,！!？?\\s]+")) continue;
            int at = tail.lastIndexOf(head);
            if (at < 0 || at + k < tail.length() - OVERLAP_END_SLACK) continue;
            String rest = n.substring(k).replaceAll("^[。．.、，,\\s]+", "");
            return rest.isEmpty() ? next : rest;
        }
        return next;
    }

    /** a recognised text this short ... */
    static final int NOISE_MAX_CHARS = 4;
    /** ... with an average log-probability below this is a noise or a breath, not speech: 「おか」 (-0.85) and 「アクラル」
     *  (-1.33) were translated as ओका / अकुराल (device magi.30); real short replies come out near -0.1 to -0.4 */
    static final double NOISE_MAX_SCORE = -0.8;

    /** a text starting like a sound tag or a Whisper special token */
    private static final java.util.regex.Pattern NOISE_TAG = java.util.regex.Pattern.compile("[\\[(（【♪♫]|<\\|");

    private static final java.util.regex.Pattern TAGS = java.util.regex.Pattern.compile("[\\[(（【][^\\])）】]*[\\])）】]|<\\|[^|]*\\|>|[♪♫]");

    /** whether a recognition result is a noise read as a short word (dropped like silence) */
    public static boolean isNoise(String text, double avgLogProb) {
        if (text == null) return false;
        //a sound tag or a special token, whatever the score (「(拍手)」「[音楽]」「♪」「<|ja|>」), or no letter or digit
        //at all (「…」): never speech (idea from a fork's caption filter, reknottycat/RTranslator PR 3)
        String raw = text.trim();
        if (!raw.isEmpty() && NOISE_TAG.matcher(raw).lookingAt()) {
            if (raw.startsWith("♪") || raw.startsWith("♫") || raw.startsWith("<|")) return true;   //music / a special token
            //magi.326: only when nothing but tags: 「（笑）はい、そうです。」 is speech after its tag (the tag is removed later)
            raw = TAGS.matcher(raw).replaceAll("").trim();
            if (raw.isEmpty()) return true;
            text = raw;
        }
        if (!raw.isEmpty() && raw.codePoints().noneMatch(Character::isLetterOrDigit)) return true;
        String t = text.replaceAll("[\\s。、．，.,!?！？]", "");
        if (t.isEmpty() || t.length() > NOISE_MAX_CHARS || avgLogProb >= NOISE_MAX_SCORE) return false;
        //a common short reply said quietly or over a noise scores lower but is still speech: kept down to REPLY_MIN_SCORE
        return !(SHORT_REPLIES.contains(t) && avgLogProb >= REPLY_MIN_SCORE);
    }

    /** replies and calls that are words on their own (はい, うん, 待って): not taken as noise unless very unsure */
    //magi.288: the words are data (resources jane/short_replies.txt, one per line), not code
    static final java.util.Set<String> SHORT_REPLIES = loadWords("/jane/short_replies.txt");

    static java.util.Set<String> loadWords(String path) {
        java.util.Set<String> out = new java.util.HashSet<>();
        try (java.io.InputStream in = PhraseSplit.class.getResourceAsStream(path)) {
            if (in != null) {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
                for (String line; (line = r.readLine()) != null; ) {
                    line = line.trim();
                    if (!line.isEmpty() && !line.startsWith("#")) out.add(line);
                }
            }
        } catch (java.io.IOException ignored) { }
        return out;
    }
    /** ... down to this score (real ones were seen at -1.5; below -2.0 everything is dropped anyway) */
    static final double REPLY_MIN_SCORE = -1.6;

    /** whether a new part may be cut: few parts waiting, or the count has not moved for a long time */
    public static boolean mayCut(int partsInFlight, long lastChange, long now) {
        return partsInFlight < MAX_PARTS_IN_FLIGHT || now - lastChange > IN_FLIGHT_STALE_MILLIS;
    }

    /** conversation mode: nothing said for KEEP_LISTENING_IDLE_MILLIS since the last speech (or the start) */
    public static boolean idleTooLong(long now, long lastSpeech, long sessionStart) {
        return now - Math.max(lastSpeech, sessionStart) > KEEP_LISTENING_IDLE_MILLIS;
    }

    /** whether the recording is cut here: the speaker spoke since the last cut, then paused, and the part is long enough */
    public static boolean shouldCut(long now, long lastSpeech, long lastCut, int partSamples, int sampleRate) {
        if (lastSpeech == 0 || lastSpeech <= lastCut || sampleRate <= 0) return false;
        long pause = now - lastSpeech;
        return pause > PAUSE_MILLIS && pause <= END_PAUSE_MILLIS
                && (long) partSamples * 1000 >= (long) MIN_PART_MILLIS * sampleRate;
    }

    /** magi.212: as above, the minimum length counted from the first speech of the part (kept leading silence,
     *  up to SILENCE_KEEP_MILLIS, made a part "long enough" at the first short pause: 「〜と、」 cut off) */
    public static boolean shouldCut(long now, long lastSpeech, long lastCut, int partSamples, int sampleRate, long speechStart) {
        if (!shouldCut(now, lastSpeech, lastCut, partSamples, sampleRate)) return false;
        return speechStart <= 0 || now - speechStart >= MIN_PART_MILLIS;
    }

    /** magi.212: milliseconds of 20 ms frames with sound: RMS at least a tenth of the loudest frame and over an
     *  absolute floor (float samples in -1..1) */
    public static long voicedMillis(float[] data, int sampleRate) {
        if (data == null || sampleRate <= 0) return 0;
        int frame = Math.max(1, sampleRate / 50);
        int n = data.length / frame;
        double[] rms = new double[n];
        double max = 0;
        for (int f = 0; f < n; f++) {
            double s = 0;
            for (int i = f * frame; i < (f + 1) * frame; i++) s += data[i] * data[i];
            rms[f] = Math.sqrt(s / frame);
            max = Math.max(max, rms[f]);
        }
        double floor = Math.max(VOICED_FLOOR, max * 0.1);
        int voiced = 0;
        for (double r : rms) if (r >= floor) voiced++;
        return voiced * 20L;
    }
    static final double VOICED_FLOOR = 0.003;

    /** conversation mode with speculateAsr and endAtSentence: quiet after speech before the part so far is heard ahead */
    static final int HEAR_AHEAD_QUIET_MILLIS = 300;

    /**
     * Conversation mode (a language button), settings speculateAsr and endAtSentence both on: whether the part so far
     * is heard now, ahead of its cut. Device magi.581 12-28 19:28 (12 utterances): the cut came 1.0 to 1.6 s after the
     * last word, the longest wait between the end of speech and the translation; heard ahead, a part that is a whole
     * sentence is cut at once ({@link #cutAtSentence}) and its text is used. Once per quiet ({@code heardFor}).
     * The quiet counts from the last read the detector took for speech only: counting reads over 1.3 x the room's
     * level too (magi.593 to 613) lost no fewer characters at the end of quiet and far voices (desk test of the
     * voice-level thread 12-29 with the app's detector, 80 + 80 public sentences: 0.8 to 2.1% without, 0.6 to 1.8%
     * with) and held every cut back for 1.9 s when something made a noise right after the speech
     */
    public static boolean hearAhead(long now, long lastSpeech, long lastCut, long heardFor) {
        return lastSpeech != 0 && saidSinceCut(lastSpeech, lastCut) && heardFor != lastSpeech
                && now - lastSpeech >= HEAR_AHEAD_QUIET_MILLIS && now - lastSpeech <= END_PAUSE_MILLIS;
    }

    /** the part heard ahead at {@code aheadAt} (0: none) is a whole sentence ({@code sentenceFor}) and no speech came since */
    public static boolean cutAtSentence(long aheadAt, long sentenceFor, long lastSpeech) {
        return aheadAt != 0 && sentenceFor == aheadAt && lastSpeech <= aheadAt;
    }

    /** setting midSentenceCut (off by default): in conversation mode a Japanese part is heard while somebody goes on
     *  talking, and cut between two sentences once the second has begun */
    public static final String MID_SENTENCE_CUT_KEY = "midSentenceCut";
    /** a part is heard mid-speech from this length on, and again every MID_STEP_MILLIS (native flow::cut has the same) */
    static final int MID_MIN_PART_MILLIS = 4000, MID_STEP_MILLIS = 3000;
    /** nor this soon after the part so far was handed on to be heard ahead ({@code lastAhead}): it is nearly the same
     *  audio. Device magi.652 and 653, 12-30: of 33 hearings mid-speech 9 had less than 0.8 s of new audio, none of
     *  them found a cut; the 9 cuts found had 0.9 s or more of it */
    static final int MID_AFTER_AHEAD_MILLIS = 800;

    /**
     * Whether the part so far is heard now, while the speaker goes on: long enough, a step since the last time, and
     * the last such hearing has returned (they never queue up). Device magi.581 12-28 20:32 (9 minutes of long talk):
     * the parts ran to the length cap, 12.0 s (median) before any of it was heard. Desk tests 12-29 (40 synthetic
     * streams, 60 of public voices, about 30 s each, no pauses; error against the script): cut at the cap 12.1% / 9.9%,
     * cut between two sentences 8.1% / 6.5%; the first word waits 6.2 / 7.3 s instead of 13.0 s
     */
    /** no hearing mid-speech starts this close to the length cap: it would still run when the part is cut there, and
     *  the hearing of the cut part waits behind it for nothing (device magi.642 12-30: 0.9 s behind one of 12 s) */
    static final int MID_BEFORE_CAP_MILLIS = 2000;

    /** whether a part of {@code partSamples} is too close to {@link #PART_CAP_MILLIS} for a hearing mid-speech */
    public static boolean midTooLate(int partSamples, int sampleRate) {
        return sampleRate > 0 && (long) partSamples * 1000 > (long) (PART_CAP_MILLIS - MID_BEFORE_CAP_MILLIS) * sampleRate;
    }

    public static boolean hearMidSpeech(long now, long partStart, long lastMid, boolean busy, long lastAhead) {
        return !busy && now - lastAhead >= MID_AFTER_AHEAD_MILLIS && partStart != 0 && now - partStart >= MID_MIN_PART_MILLIS && (lastMid < partStart || now - lastMid >= MID_STEP_MILLIS);
    }

    private static final long[] midTokens = new long[8];
    private static int midTokenAt, midHeard, midCut, midUsed, midAgain;
    private static long midAudioMillis, midMillis;

    /** whether a part's token is that of a hearing mid-speech (and not of a part heard ahead after it went quiet) */
    public static synchronized boolean isMidToken(long token) {
        if (token != 0) for (long t : midTokens) if (t == token) return true;
        return false;
    }

    /** counts of the hearings mid-speech, for the log (numbers only). what: 0 heard (its token, audio and time), 1 a cut
     *  found, 2 its text used for the part, 3 the part heard again */
    public static synchronized String countMid(int what, long token, long audioMillis, long millis) {
        if (what == 0) { midHeard++; midAudioMillis += audioMillis; midMillis += millis; midTokens[midTokenAt++ % midTokens.length] = token; }
        else if (what == 1) midCut++; else if (what == 2) midUsed++; else midAgain++;
        return "heard mid-speech " + midHeard + " (" + midAudioMillis + " ms of audio in " + midMillis + " ms), cuts " + midCut + ", text used " + midUsed + ", heard again " + midAgain;
    }

    /** counts of the parts heard ahead in conversation mode, for the log (numbers only) */
    private static int aheadHeard, aheadUsed, aheadDropped;
    /** what: 0 heard ahead, 1 its text used for the part, 2 heard again (voice came after it, or another part) */
    public static synchronized String countAhead(int what) {
        if (what == 0) aheadHeard++; else if (what == 1) aheadUsed++; else aheadDropped++;
        return "heard ahead " + aheadHeard + ", used " + aheadUsed + ", heard again " + aheadDropped;
    }


    /** whether anything was said after the last cut (if not, the audio left at the end is silence and is not recognised) */
    public static boolean saidSinceCut(long lastSpeech, long lastCut) {
        return lastCut == 0 || lastSpeech > lastCut;
    }

    /** samples of the lead-in kept for the next part, at most what the part holds */
    public static int leadInSamples(int partSamples, int sampleRate) {
        return (int) Math.max(0, Math.min(partSamples, (long) LEAD_IN_MILLIS * sampleRate / 1000));
    }

    /**
     * magi.322 (device magi.320 16:36-16:46, a TV on): the TV kept "speech" going, so no pause came and parts of 26 s,
     * 22 s and 19 s held one short sentence each; the translation came 24-33 s after the speaker began. In manual
     * phrase splitting a part is handed on once it holds this much audio (cut at its quietest point, as at the 29 s cap).
     */
    public static final int PART_CAP_MILLIS = 15000;

    /** magi.322: whether a part of {@code partSamples} reached {@link #PART_CAP_MILLIS} */
    public static boolean partTooLong(int partSamples, int sampleRate) {
        return sampleRate > 0 && (long) partSamples * 1000 > (long) PART_CAP_MILLIS * sampleRate;
    }

    /** a part cut at the length cap is cut at the quietest point of its last this many milliseconds */
    static final int CAP_SEARCH_MILLIS = 3000;
    /** the loudness of a point: RMS over a window this long, tried every CAP_STEP_MILLIS */
    static final int CAP_WINDOW_MILLIS = 100;
    static final int CAP_STEP_MILLIS = 20;

    /**
     * Where to cut a part that reached the length cap while the speaker goes on: the middle of the quietest 100 ms
     * window in its last 3 s (a breath or a gap between words), not at the cap's own instant, which can fall inside a
     * word and leave half of it to each part (WhisperX cuts long speech at its least active point the same way).
     * The audio after the cut goes to the next part. Returns the length to hand on (the whole part when it is too
     * short to search).
     */
    public static int quietestCut(float[] part, int sampleRate) {
        int win = CAP_WINDOW_MILLIS * sampleRate / 1000, step = Math.max(1, CAP_STEP_MILLIS * sampleRate / 1000);
        int from = Math.max(0, part.length - CAP_SEARCH_MILLIS * sampleRate / 1000);
        from = Math.max(from, MIN_PART_MILLIS * sampleRate / 1000);   //the part handed on keeps its minimum length
        if (win <= 0 || part.length - from < win) return part.length;
        int best = -1;
        double bestEnergy = Double.MAX_VALUE;
        for (int s = from; s + win <= part.length; s += step) {
            double e = 0;
            for (int k = s; k < s + win; k++) e += (double) part[k] * part[k];
            if (e < bestEnergy) { bestEnergy = e; best = s; }   //the earliest of equal windows
        }
        return best < 0 ? part.length : best + win / 2;
    }
}
