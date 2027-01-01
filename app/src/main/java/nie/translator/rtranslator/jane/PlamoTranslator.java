package nie.translator.rtranslator.jane;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Japanese <-> Nepali with PLaMo 3 Translate (on device), using what the model takes natively:
 * <ul>
 *   <li>the user's phrase book first: an exact hit is the official translation and needs no model call;</li>
 *   <li>dictionary terms found in the text go into the PFML3 glossary (longest match, so 車椅子 is not
 *       also given as 椅子): measured, this fixed 移乗 / 賞味期限 / 速達 that the bare model mistranslated;</li>
 *   <li>the previous turns of the conversation go in as translation history (both speakers, turned into
 *       the direction of the request), so a short or ambiguous utterance is read in context;</li>
 *   <li>Japanese output in polite style (the bare model answered a clinic visitor in plain style).</li>
 * </ul>
 * The result is checked by {@link TranslationValidator} (numbers, negation, required terms, script ...);
 * when it has a hard problem and history was used, the sentence is translated once more without history
 * and the better of the two is kept. A translation that still has a hard problem is marked for review.
 * <p>
 * Not thread-safe: the caller serialises translations (Translator's translation lock).
 */
public final class PlamoTranslator {
    /** cache slots of the model (one per direction, see {@link TextCompletion#complete(int, String, int, String...)}) */
    public static final int SLOT_JA_NE = 0;
    public static final int SLOT_NE_JA = 1;
    /** retries without the conversation (both directions). Device log (magi.56): the retry in the direction's slot
     *  evicted its cached history, and the next sentence read 557-765 prompt tokens again (7.8-14.3 s). */
    public static final int SLOT_RETRY = 2;
    /** true while the calls after the first (history) one run: they go to {@link #SLOT_RETRY} */
    private boolean retrying;
    /** why the call goes to the retry slot, for the parts log line (no text of the conversation in it) */
    private String slotWhy = "";
    /** turns of the conversation at the head of a retry-slot prompt (the turn just before, magi.348): counted as conversation, not as examples, in the parts log line */
    private int retryTurns;
    static final int MAX_TERMS = 24;
    /** longest input sent in one piece; longer texts are translated sentence by sentence. About 2.9 Nepali tokens
     *  per Japanese char, so 150 chars stay under maxTokens' 512 (device magi.90: 170 chars hit 509 tokens, cut off,
     *  retried: 25 s lost); the conversation prefix is the same for each piece, so its cache is reused */
    static final int MAX_PIECE_CHARS = 150;

    /** the clock; made up in the comparison of tools/plamo_parity.sh */
    static java.util.function.LongSupplier clock = System::currentTimeMillis;

    private final TextCompletion model;
    private final Glossary glossary;
    private volatile PhraseBook phrases = new PhraseBook();
    private boolean polite = true;
    //magi.222: 500 characters (was 900). Device 12-09 18:12-18:14: when the history was cut back the cache held only
    //the system prompt (reused 12 of 291 / 374 tokens) and reading the rest took 2.8 / 4.0 s, warm-up up to 7.1 s
    private int historyTurns = 3, historyMaxTurns = 6, historyMaxChars = 500;

    /** conversation turns, oldest first: {japanese, nepali} */
    private final List<String[]> turns = new ArrayList<>();

    public PlamoTranslator(TextCompletion model, Glossary glossary) {
        this.model = model;
        this.glossary = glossary == null ? Glossary.withDefaults() : glossary;
    }

    /** magi.263: the next translation is a fallback after Nano (set by Translator, cleared when read) */
    private volatile boolean noHistoryNext;
    /** magi.348: this translation has the conversation's last turn only */
    private boolean lastTurnOnly;
    public void fallbackAfterNano() { noHistoryNext = true; lastTurnNext = false; nanoHandlesJaNe = true; }

    /** magi.317 (device 12-14 11:11-11:12, TV speech): with sentences waiting or a long one, the history (near 500
     *  tokens, its start cut each turn) was read again from token 12: 4.3-5.2 s per prompt and 15.5 s in the queue.
     *  Such a sentence is translated without it, in the retry slot, so the history slot stays warm. */
    static final int BUSY_WAIT_MS = 1500, LONG_CHARS = 40;

    /** true when the next translation should skip the history: it waited {@code waitedMs}, {@code behind} wait after it */
    public static boolean busy(long waitedMs, int behind, String text) {
        return busy(waitedMs, behind, text, false);
    }

    /** setting (off by default): a long sentence that did not wait keeps the conversation. The rule above dates from
     *  when reading it cost seconds; read ahead it costs about 50 ms a sentence (ARM, 12-28), and on 27 long
     *  sentences that came out differently the meaning was lost 3 times either way (docs/spec_v2/21) */
    public static final String LONG_HISTORY_KEY = "plamoLongHistory";

    /** {@link #busy(long, int, String)}; with {@code longKeepsHistory} length alone does not make a sentence busy */
    public static boolean busy(long waitedMs, int behind, String text, boolean longKeepsHistory) {
        return waitedMs >= BUSY_WAIT_MS || behind > 0 || (!longKeepsHistory && text != null && text.length() >= LONG_CHARS);
    }

    /** magi.348 (device 12-16 10:36:21: 数十キロ after 一度に使用するのは… waited 2 s, lost the history and became km):
     *  setting plamoBusyLastTurn, off by default */
    public static final String BUSY_LAST_TURN_KEY = "plamoBusyLastTurn";

    /** magi.422 (setting plamoBusyNoExamples, off by default): a sentence translated while busy (2 or more waiting
     *  after it, or 10 s waited) gets no phrase-book examples either: the plamo+examples prompt is not built */
    public static final String BUSY_NO_EXAMPLES_KEY = "plamoBusyNoExamples";
    static final int BUSY_NO_EXAMPLES_BEHIND = 2;
    static final long BUSY_NO_EXAMPLES_WAIT_MS = 10_000;

    /** true when a busy sentence should go without examples: {@code behind} wait after it, it waited {@code waitedMs} */
    public static boolean busyNoExamples(long waitedMs, int behind) {
        return behind >= BUSY_NO_EXAMPLES_BEHIND || waitedMs >= BUSY_NO_EXAMPLES_WAIT_MS;
    }

    /** magi.351: the setting for a tighter output cap into Japanese, off by default */
    public static final String TIGHT_JA_CAP_KEY = "plamoTightJaCap";
    private volatile boolean tightJaCap;
    public void setTightJaCap(boolean on) { tightJaCap = on; }

    /** setting (off by default): the conversation is read ahead in small pieces that give way at once, instead of a turn at a time */
    public static final String READ_AHEAD_KEY = "plamoReadAhead";
    private volatile boolean readAhead;
    public void setReadAhead(boolean on) { readAhead = on; }
    public boolean readsAhead() { return readAhead; }

    /** setting (off by default): after sentences without the conversation (busy ones), when it is no longer read ahead
     *  ({@link #UNUSED_BEFORE_NO_WARM}), the next sentence goes without it too instead of reading it all while someone
     *  waits (device magi.601: 130-200 tokens, 1.1-2.0 s), and it is read ahead again after that one.
     *  The same for any sentence whose conversation has more than {@link #UNREAD_MAX} tokens not in the cache: no idle
     *  time between two sentences, the conversation just cut, the phone hot (its reading ahead rests,
     *  {@link #restsWhenHot()}). Shorter than {@link #LONG_CHARS} it still gets the turn just before it. A direction not
     *  spoken in the last {@link #OTHER_WAY_MAX} translations is not read ahead */
    public static final String COLD_NO_HISTORY_KEY = "plamoColdNoHistory";
    private volatile boolean coldNoHistory;
    public void setColdNoHistory(boolean on) { coldNoHistory = on; }
    /** one or two turns are read with the sentence (about 0.3 s on the phone), more are not waited for */
    public static final int UNREAD_MAX = 64;
    public static final int OTHER_WAY_MAX = 4;
    /** the translations the other way since the last one from Japanese / from Nepali */
    private volatile int sinceJaNe, sinceNeJa;
    /** the tokens of the conversation this translation did not wait for, -1: it was not left out for that (for the log) */
    public volatile int historyUnread = -1;
    /** the model can say what its cache holds ({@link TextCompletion#unread}): without that, resting would only move
     *  the reading to where someone waits */
    private volatile boolean countsUnread;
    /** true when the conversation is not to be read ahead on a hot phone (the next sentence copes, see above) */
    public boolean restsWhenHot() { return coldNoHistory && countsUnread; }

    /** set while rustTextCompare is on: what is asked of the clock and the models, for {@link RustPlamo} beside this */
    private RustPlamo.Tape tape;

    private long now() {
        long t = clock.getAsLong();
        RustPlamo.Tape to = tape;
        if (to != null && Thread.currentThread() == taping) to.add("=" + t, "now");
        return t;
    }
    private Thread taping;

    private int unread(int slot, String prefix) {
        int n = model.unread(slot, prefix);
        if (tape != null) tape.add("=" + n, "unread", String.valueOf(slot), prefix);
        return n;
    }

    private int unread(String src) {
        List<PlamoPrompt.Turn> h = history(src);
        if (h.isEmpty()) return 0;
        boolean ja = "ja".equals(src);
        int n = unread(ja ? SLOT_JA_NE : SLOT_NE_JA, PlamoPrompt.prefix(src, ja ? "ne" : "ja", h));
        countsUnread = n >= 0;
        return n;
    }

    /** what the retry slot would read of its turn before the glossary and input (0 when it has none or cannot say):
     *  device magi.638 11:01, a hot phone: 86 tokens unread in the conversation's slot, 163 read in the retry slot
     *  with the turn before it (llama.cpp's server picks the slot by the longest common prefix the same way) */
    private int retryUnread(String src, String tgt, boolean lastOnly) {
        if (!lastOnly || !recentTurn(now(), lastTurnAt)) return 0;
        List<PlamoPrompt.Turn> h = history(src);
        if (h.isEmpty()) return 0;
        return Math.max(0, unread(SLOT_RETRY, PlamoPrompt.prefix(src, tgt, h.subList(h.size() - 1, h.size()))));
    }

    /** magi.363 (pending item B): the setting for a shorter conversation history, off by default. Device logs put
     *  2.6-3.1 s of each plamo+history call in reading the prompt; with it on the history keeps the last turn, is cut
     *  back after 2 turns and holds at most 200 characters (off: 3 / 6 / 500). Measured on the device first:
     *  promptMs and the translations with it on and off. */
    public static final String SHORT_HISTORY_KEY = "plamoShortHistory";
    /** magi.403: counting fixes (the next number in hiragana; counting kept Japanese in two languages) */
    public static final String COUNTING_FIX_KEY = "countingFix";
    static final long COUNT_FOLLOW_MS = 10_000;
    private volatile boolean countingFix = false;
    private int lastCount = -1;
    private long lastCountAt = 0;
    public void setCountingFix(boolean on) { countingFix = on; }
    /** magi.421 (setting numberRepair): a number written with zeros too many or too few put back as said */
    private volatile boolean numberRepair = false;
    public void setNumberRepair(boolean on) { numberRepair = on; }
    /** set when the last ja->ne translation's number was put back: "lost<-added" (read by Translator for the log) */
    public volatile String numberRepaired;
    public synchronized void setShortHistory(boolean on) {
        if (on == (historyMaxChars == 200)) return;   // unchanged: read before every translation
        if (on) { historyTurns = 1; historyMaxTurns = 2; historyMaxChars = 200; }
        else { historyTurns = 3; historyMaxTurns = 6; historyMaxChars = 500; }
        // turned on mid-conversation: the longer history goes now, not at the next turn. magi.379 (desk check): by its
        // 200 characters too (two long turns stayed whole for one more translation: only the turn count was checked)
        cutHistoryIfOver();
    }
    /** magi.349: the last turn is given only when it was kept this recently */
    static final long LAST_TURN_RECENT_MS = 30_000L;
    public static boolean recentTurn(long now, long lastTurnAt) { return lastTurnAt > 0 && now - lastTurnAt <= LAST_TURN_RECENT_MS; }

    /** true when a sentence skipped from the history as busy still gets the turn just before it: under {@link #LONG_CHARS}
     *  and not very busy ({@link #busyNoExamples(long, int)}). It was 10 characters and nothing behind; without any turn
     *  "higher than usual" of a blood pressure became "more expensive" (public model, tools/plamo_cold) */
    public static boolean keepLastTurn(long waitedMs, int behind, String text) {
        return text != null && text.trim().length() < LONG_CHARS && !busyNoExamples(waitedMs, behind);
    }

    /** the next translation, skipped from the history as busy, gets the last turn only (as an example, retry slot) */
    private volatile boolean lastTurnNext;
    public void lastTurnNext() { noHistoryNext = true; lastTurnNext = true; }

    /** magi.318: a translation of only punctuation (device 12-14 13:27 「。」 for misheard Nepali): nothing to say */
    public static boolean punctOnly(String t) {
        return t != null && !t.trim().isEmpty() && t.replaceAll("[\\p{P}\\p{S}\\s।॥]", "").isEmpty();
    }

    private static final java.util.regex.Pattern JA_HUM = Patterns.of("(?![\\s\\S]*[んン][ー〜～っ]*[んン])[\\s、。…・]*(?:(?:[うふむ]?[ー〜～]+[んンー〜～]*|[んン]+[ー〜～っ]*[んン]*|は[ぁあー]+|ふ[ぅうー]+|(?:ううん)?うっうん|ううんうん)[\\s、。…・]*)+");

    /** んー。 うーん。 ふーん。 alone: a hum or a sigh, no word (device, 2026-12-31); うっうん, ううんうん: a cleared throat (public recordings). うん, ううん, んーん (no), え?, えー (how ええ is often heard) and はい answer: translated */
    public static boolean humOnly(String t) { return t != null && !t.trim().isEmpty() && JA_HUM.matcher(t).matches(); }

    /** magi.318: text with Latin letters and no Japanese (kana/kanji) or Devanagari: e.g. English heard as Japanese
     *  (device 12-14 13:29 「I know you love them…」). Shown as it is, not translated. */
    public static boolean latinOnly(String t) {
        if (t == null) return false;
        boolean latin = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '\uFF21' && c <= '\uFF3A') || (c >= '\uFF41' && c <= '\uFF5A')) latin = true;
            else if ((c >= '\u3040' && c <= '\u30FF') || (c >= '\u3400' && c <= '\u9FFF') || (c >= '\uFF66' && c <= '\uFF9F') || (c >= '\u0900' && c <= '\u097F')) return false;
        }
        return latin;
    }

    /** the next translation is a line read off a photo: neither read with the conversation nor kept in it (after "とろみなし"
     *  a level とろみA came out as "not thickened A": PC version, 2026-12-30), and it does not use up the question just asked */
    private volatile boolean apartNext;
    private boolean apart;
    public void apartNext() { noHistoryNext(); apartNext = true; }
    public void noHistoryNext() { noHistoryNext = true; lastTurnNext = false; }   //magi.348: no turn at all
    /** magi.272 (device 12-12 06:44-06:51): Gemini Nano translates ja -> ne and its fallback runs without the
     *  conversation in the retry slot, so the ja -> ne history slot warmed after each turn (up to 5 steps, 1-2 s of
     *  CPU) was never read. Set by a fallback after Nano, cleared by a ja -> ne translation PLaMo makes on its own */
    private volatile boolean nanoHandlesJaNe;
    private boolean skipConversation;
    /** skipConversation set here because the conversation was not read ahead, not by the caller (busy, long, after Nano) */
    private boolean coldSkip;
    /** magi.422: no examples for the next translation / this one (as noHistoryNext / skipConversation) */
    private volatile boolean noExamplesNext;
    private boolean skipExamples;
    public void noExamplesNext() { noExamplesNext = true; }

    public void setPhraseBook(PhraseBook p) { phrases = p == null ? new PhraseBook() : p; }

    /** examples given after the conversation history: at most this many, at least this similar (Dice on character bigrams) */
    // 3 examples at 0.3 similarity: the only setting up on all of dev/A/B (2026-11-28, ja->ne chrF++ dev 53.2->54.8,
    // A 49.2->49.8, B 53.3->53.5; 4 at 0.3 lowered B, 3 at 0.4 lowered A), about +70 ms to the first draft on a PC
    static final int MAX_EXAMPLES = 3;
    static final double MIN_EXAMPLE_SIMILARITY = 0.3;
    private volatile boolean useExamples = true;
    /** magi.428 (setting plamoOneExample, off by default; training thread: 1 example as good as 3, chrF++ +0.57 n.s.,
     *  ~39% fewer newly read prompt tokens on sentences with examples): at most one example, same 0.3 minimum */
    public static final String ONE_EXAMPLE_KEY = "plamoOneExample";
    static final int ONE_EXAMPLE_MAX = 1;
    private volatile boolean oneExample;
    public void setOneExample(boolean on) { oneExample = on; }

    /** the most examples given: {@link #MAX_EXAMPLES}, or 1 with plamoOneExample //magi.428 */
    static int maxExamples(boolean one) { return one ? ONE_EXAMPLE_MAX : MAX_EXAMPLES; }
    private volatile double minExampleSimilarity = MIN_EXAMPLE_SIMILARITY;

    /** How similar an example must be (0..1, Dice on character bigrams). */
    public void setExampleSimilarity(double min) { minExampleSimilarity = min; }

    /** Similar phrase-book sentences as examples for the model (default on). */
    public void setExamples(boolean on) { useExamples = on; }

    private List<PlamoPrompt.Turn> examples(String src, String text) {
        //ja -> ne only: for ne -> ja the examples brought in medical words the Nepali does not say (MPtranslation's
        //measurement, the same model, 2026-12-19)
        if (!useExamples || skipExamples || !"ja".equals(src)) return Collections.emptyList();
        List<PlamoPrompt.Turn> out = new ArrayList<>();
        for (String[] e : phrases.examples().similar(text, src, maxExamples(oneExample), minExampleSimilarity))
            out.add(0, new PlamoPrompt.Turn(e[0], e[1]));   // the closest one last, next to the input
        return out;
    }

    /** Japanese output in polite style (default true). */
    public void setPolite(boolean on) { polite = on; }

    /**
     * Conversation history given to the model. It grows to {@code max} turns and is then cut back to the
     * last {@code keep}: between cuts every prompt of a direction starts with the previous one, so the model
     * reuses what it computed instead of reading the whole history again on each turn.
     */
    public void setHistory(int keep, int max) {
        historyTurns = Math.max(0, keep);
        historyMaxTurns = Math.max(historyTurns, max);
    }

    /** true while two or more translations wait (set by Translator); null = never */
    private volatile java.util.function.BooleanSupplier backlog;
    /** set when the last translation kept its first result for {@link #skipRetry} (read by Translator for the log) */
    public volatile boolean retrySkipped;
    /** magi.309: the last translation with the conversation repeated an earlier turn and was made again without it */
    public volatile boolean historyCopied;
    public void setBacklog(java.util.function.BooleanSupplier b) { backlog = b; }

    /** only NUMBER_LOST: on distant TV speech it was a false alarm each time (device magi.90: 12月 -> डिसेम्बर) and its
     *  retry cost 3-9 s while the queue grew to 9; the first translation is kept then (still marked for review) */
    //magi.237: TERM_MISSING too (device 12-10 12:06-12:07: translations waited 12-14 s behind such retries); kept marked
    private boolean skipRetry(JaNeTranslator.Candidate first) {
        java.util.function.BooleanSupplier b = backlog;
        boolean waits = b != null && b.getAsBoolean();
        if (tape != null && b != null) tape.add(waits ? "=" : "-", "backlog");
        if (!waits) return false;
        for (TranslationValidator.Issue i : first.issues) if (i.hard && i.kind != TranslationValidator.Kind.NUMBER_LOST && i.kind != TranslationValidator.Kind.TERM_MISSING) return false;
        // magi.419 (device 12-21 16:41:44): 8億5000万 came out a hundred times too large and the retry was skipped.
        // A lost number of 5 digits or more is retried even when the queue is backed up
        for (TranslationValidator.Issue i : first.issues) if (i.hard && i.kind == TranslationValidator.Kind.NUMBER_LOST && bigNumber(i.detail)) return false;
        retrySkipped = true;
        return true;
    }

    /** true when the number has 5 digits or more before any decimal point (85000 and above) */
    static boolean bigNumber(String n) {
        if (n == null) return false;
        int digits = 0;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c == '.') break;
            if (c >= '0' && c <= '9') digits++;
        }
        return digits >= 5;
    }

    /** Receives the translation as it is generated (first model call of each translation only); null = none. */
    private volatile java.util.function.Consumer<String> draftListener;
    /** set while the first candidate of a translation is generated: drafts are reported then only */
    private java.util.function.Consumer<String> activeDraft;
    private final StringBuilder draftPrefix = new StringBuilder();
    /** the first sentences of {@link #leadOf} as the phrase book has them: the start of the first answer to it, not of a retry */
    private String lead, leadOf;

    /** Draft listener for the following translations (null: none). Drafts are raw model text, before checks. */
    public void setDraftListener(java.util.function.Consumer<String> listener) { draftListener = listener; }

    /** Forgets the conversation (new conversation, language change). */
    public synchronized void clearConversation() { turns.clear(); lastQuestionJa = null; usedJaNe = false; usedNeJa = false; unusedJaNe = 0; unusedNeJa = 0; cachedTurnsJaNe = 0; cachedTurnsNeJa = 0; conversation++; }

    /** changed by clearConversation(); the value when the running translation started (they run one at a time) */
    private long conversation = 0;
    private volatile long conversationAtStart;

    /** the Japanese of the other speaker's question just translated (ne -> ja), read by a short answer (JaAnswer) */
    private volatile String lastQuestionJa;

    public synchronized int historySize() { return turns.size(); }

    /** magi.315 (device 12-14: TV speech at 09:55 was still the history of 10:15, 19 minutes later): after this
     *  long without a turn the conversation is over and its turns are dropped before the next translation */
    public static final long HISTORY_IDLE_MS = 5 * 60 * 1000L;
    private long lastTurnAt = 0;
    /** set when the history was dropped as too old for this translation (read by Translator for the log) */
    public volatile int historyExpired;

    /** drops the turns when the last one is older than HISTORY_IDLE_MS at {@code now}; how many were dropped */
    synchronized int expireHistory(long now) {
        if (turns.isEmpty() || now - lastTurnAt <= HISTORY_IDLE_MS) return 0;
        int n = turns.size();
        turns.clear(); lastQuestionJa = null; cachedTurnsJaNe = 0; cachedTurnsNeJa = 0;
        return n;
    }

    public JaNeTranslator.Result translate(String text, String src, String tgt) throws Exception {
        int m = MagiText.mode();
        if (m == MagiText.OFF || text == null || !("ja".equals(src) && "ne".equals(tgt) || "ne".equals(src) && "ja".equals(tgt))) return translateJava(text, src, tgt);
        if (RustPlamo.on && (m == MagiText.ON || m == MagiText.ON_COMPARE)) {
            JaNeTranslator.Result r = translateRust(text, src);
            if (r != null) return r;
        }
        return m == MagiText.ON ? translateJava(text, src, tgt) : translateBoth(text, src, tgt);
    }

    /** the setting rustPlamo, with rustText: the whole way of a sentence in Rust */
    public static final String RUST_KEY = RustPlamo.KEY;
    public static void setRust(boolean on) { RustPlamo.on = on; }
    /** for the log: null when off, else how many sentences the Rust left to the Java */
    public static String rustLine() { return RustPlamo.on ? "whole sentences, left to java=" + RustPlamo.LEFT : null; }

    /** the conversation and what is logged of the last sentence, as the Rust's State::parts names them */
    private synchronized List<String> conversationFields() {
        List<String> f = new ArrayList<>();
        for (String[] t : turns) Collections.addAll(f, "turn", t[0] + RustPlamo.BETWEEN + t[1]);
        Collections.addAll(f, "last_turn_at", String.valueOf(lastTurnAt),
                "ja", (usedJaNe ? 1 : 0) + " " + unusedJaNe + " " + sinceJaNe + " " + cachedTurnsJaNe,
                "ne", (usedNeJa ? 1 : 0) + " " + unusedNeJa + " " + sinceNeJa + " " + cachedTurnsNeJa,
                "nano", flag(nanoHandlesJaNe), "read_ahead", flag(readAhead), "counts_unread", flag(countsUnread),
                "counted", lastCount + " " + lastCountAt,
                "history_expired", String.valueOf(historyExpired), "history_unread", String.valueOf(historyUnread),
                "retry_skipped", flag(retrySkipped), "history_copied", flag(historyCopied));
        if (lastQuestionJa != null) Collections.addAll(f, "question", lastQuestionJa);
        if (numberRepaired != null) Collections.addAll(f, "number_repaired", numberRepaired);
        return f;
    }

    private static String flag(boolean b) { return b ? "1" : ""; }

    /** the conversation, the settings and the glossaries for the Rust; {@code log}: the parts log line is asked for */
    private synchronized List<String> rustFields(boolean log) {
        List<String> f = conversationFields();
        Collections.addAll(f, "books", glossary.given() + " " + phrases.given() + " " + UserGlossary.given(),
                "history", historyTurns + " " + historyMaxTurns + " " + historyMaxChars,
                "tight_ja_cap", flag(tightJaCap), "cold_no_history", flag(coldNoHistory), "counting_fix", flag(countingFix),
                "number_repair", flag(numberRepair), "polite", flag(polite), "examples", flag(useExamples),
                "most_examples", String.valueOf(maxExamples(oneExample)), "example_similarity", String.valueOf(minExampleSimilarity),
                "below_zero", flag(JaBelowZero.enabled), "user_names", namesSetting, "parts", flag(log && partsLog != null));
        return f;
    }

    /** rustFields and the next sentence with how it is translated ({@link #noHistoryNext()} ...) */
    private List<String> sentenceFields(String text, String src, boolean log) {
        List<String> f = rustFields(log);
        Collections.addAll(f, "text", text, "from", src);
        if (noHistoryNext) Collections.addAll(f, "no_history", "1");
        if (lastTurnNext) Collections.addAll(f, "last_turn", "1");
        if (noExamplesNext) Collections.addAll(f, "no_examples", "1");
        if (apartNext) Collections.addAll(f, "apart", "1");
        if (only.get() != null) Collections.addAll(f, "alone", "1");
        if (draftListener != null) Collections.addAll(f, "draft", "1");
        return f;
    }

    private synchronized void take(List<String> conversationAfter, long started, List<String[]> turnsBefore) {
        List<String[]> after = new ArrayList<>();
        String question = null, repaired = null;
        boolean same = conversation == started && turns.equals(turnsBefore);   //not forgotten, no other turn added meanwhile
        for (int i = 0; i + 1 < conversationAfter.size(); i += 2) {
            String v = conversationAfter.get(i + 1);
            switch (conversationAfter.get(i)) {
                case "history_expired": historyExpired = Integer.parseInt(v); break;
                case "history_unread": historyUnread = Integer.parseInt(v); break;
                case "retry_skipped": retrySkipped = !v.isEmpty(); break;
                case "history_copied": historyCopied = !v.isEmpty(); break;
                case "number_repaired": repaired = v; break;
                case "read_ahead": readAhead = !v.isEmpty(); break;
                case "counts_unread": countsUnread = !v.isEmpty(); break;
                case "nano": nanoHandlesJaNe = !v.isEmpty(); break;
                case "counted": lastCount = Integer.parseInt(v.split(" ")[0]); lastCountAt = Long.parseLong(v.split(" ")[1]); break;
                case "turn": after.add(v.split(RustPlamo.BETWEEN, -1)); break;
                case "question": question = v; break;
                case "last_turn_at": if (same) lastTurnAt = Long.parseLong(v); break;
                case "ja": if (same) {
                    String[] n = v.split(" ");
                    usedJaNe = n[0].equals("1"); unusedJaNe = Integer.parseInt(n[1]); sinceJaNe = Integer.parseInt(n[2]); cachedTurnsJaNe = Integer.parseInt(n[3]);
                } break;
                case "ne": if (same) {
                    String[] n = v.split(" ");
                    usedNeJa = n[0].equals("1"); unusedNeJa = Integer.parseInt(n[1]); sinceNeJa = Integer.parseInt(n[2]); cachedTurnsNeJa = Integer.parseInt(n[3]);
                } break;
                default:
            }
        }
        numberRepaired = repaired;
        if (!same) return;
        turns.clear();
        turns.addAll(after);
        lastQuestionJa = question;
    }

    private static String[] farFields(String src, String tgt, String text, List<PlamoPrompt.Turn> conversation) {
        List<String> f = new ArrayList<>(Arrays.asList(src, tgt, text));
        if (conversation != null) for (PlamoPrompt.Turn t : conversation) Collections.addAll(f, t.source, t.translation);
        return f.toArray(new String[0]);
    }

    /** What the Rust asks while it translates or reads ahead, answered by this translator's models. */
    private final class Asked implements RustPlamo.Asked {
        final java.util.function.BooleanSupplier stop;
        final java.util.function.Consumer<String> draft = draftListener;
        final Remote alone = only.get(), far = remote;
        Exception thrown;

        Asked(java.util.function.BooleanSupplier stop) { this.stop = stop; }

        @Override public String ask(String what, String[] a) {
            try {
                String r = answer(what, a);
                return r == null ? "-" : "=" + r;
            } catch (Exception e) {
                thrown = e;
                return RustPlamo.failed(e);
            }
        }

        private String answer(String what, String[] a) throws Exception {
            switch (what) {
                case "now": return String.valueOf(clock.getAsLong());
                case "complete": {
                    int slot = Integer.parseInt(a[0]), most = Integer.parseInt(a[2]);
                    if (stop != null) return model.complete(slot, a[1], most, PlamoPrompt.STOPS);   // reading ahead
                    String before = a[4].isEmpty() ? null : a[4].substring(1);
                    return model.complete(slot, a[1], most, before == null || draft == null ? null
                            : part -> draft.accept(before + PlamoPrompt.clean(Normalizer.normalize(part, Normalizer.Form.NFC))), Integer.parseInt(a[3]), PlamoPrompt.STOPS);
                }
                case "unread": return String.valueOf(model.unread(Integer.parseInt(a[0]), a[1]));
                case "backlog": { java.util.function.BooleanSupplier b = backlog; return b != null && b.getAsBoolean() ? "" : null; }
                case "far": {
                    if (far == null) return null;
                    List<PlamoPrompt.Turn> turnsOf = new ArrayList<>();
                    for (int i = 3; i + 1 < a.length; i += 2) turnsOf.add(new PlamoPrompt.Turn(a[i], a[i + 1]));
                    try { return far.complete(a[0], a[1], a[2], turnsOf); } catch (RuntimeException e) { return null; }   //the mode never stops a translation
                }
                case "alone": return alone.complete(a[0], a[1], a[2], null);
                case "rescue": { Rescue r = rescue; return r == null ? null : r.translate(a[0], a[1], a[2]); }
                case "parts": {
                    java.util.function.Consumer<String> parts = partsLog;
                    if (parts != null) parts.accept(a[0]);
                    return null;
                }
                case "read_ahead": return model.readAhead(Integer.parseInt(a[0]), a[1], stop) ? "" : null;
                case "stop": return stop.getAsBoolean() ? "" : null;
                default: throw new IllegalArgumentException(what);
            }
        }
    }

    /** the way of {@link #translateJava} in Rust; null: not by it, nothing of the conversation changed */
    private JaNeTranslator.Result translateRust(String text, String src) throws Exception {
        Asked asked = new Asked(null);
        List<String> fields;
        List<String[]> before;
        long started;
        synchronized (this) { fields = sentenceFields(text, src, true); before = new ArrayList<>(turns); started = conversation; }
        RustPlamo.Done done = RustPlamo.run(asked, fields);
        if (done == null) return null;
        noHistoryNext = lastTurnNext = noExamplesNext = apartNext = false;
        take(done.conversation, started, before);
        if (done.how.equals("=")) return done.result();
        throw asked.thrown != null ? asked.thrown : new IllegalStateException(done.how.substring(1));
    }

    /** the Java's way, and the Rust's beside it with the same answers of the models: compared as the rules are ({@link MagiText#compared}) */
    private JaNeTranslator.Result translateBoth(String text, String src, String tgt) throws Exception {
        List<String> fields, none = new ArrayList<>();
        long started;
        synchronized (this) { fields = sentenceFields(text, src, false); started = conversation; }
        if (remote == null) none.add("far");
        if (rescue == null) none.add("rescue");
        if (backlog == null) none.add("backlog");
        RustPlamo.Tape t = new RustPlamo.Tape(none);
        JaNeTranslator.Result r = null;
        String how = "=";
        taping = Thread.currentThread();
        tape = t;
        try {
            return r = translateJava(text, src, tgt);
        } catch (Exception e) {
            how = RustPlamo.failed(e);
            throw e;
        } finally {
            tape = null;
            List<String> after = conversationFields();
            if (conversation == started) {   //forgotten meanwhile: another conversation than the Rust's
                RustPlamo.Done done = RustPlamo.run(t, fields);
                String java = RustPlamo.describe(how, r, after), rust = done == null ? null : done + (t.over() ? "" : "\nasked otherwise: " + t.other);
                MagiText.compared("plamo", java, rust, text);
            }
        }
    }

    private JaNeTranslator.Result translateJava(String text, String src, String tgt) throws Exception {
        answeredFar.clear();
        historyExpired = expireHistory(now());
        // a conversation cleared (language change) while this runs: its turn is not added to the new one
        synchronized (this) { conversationAtStart = conversation; }
        int coldAt = "ja".equals(src) ? unusedJaNe : unusedNeJa;
        skipConversation = noHistoryNext;   //magi.263: for this translation only (a phrase hit does not leave it set)
        noHistoryNext = false;
        skipExamples = noExamplesNext;   //magi.422: for this translation only
        noExamplesNext = false;
        apart = apartNext;
        apartNext = false;
        lastTurnOnly = skipConversation && lastTurnNext;
        lastTurnNext = false;
        boolean aside = only.get() != null;   //a kept sentence: the conversation's own counts stay as they are
        if (!aside) noteHistoryUse("ja".equals(src), skipConversation);
        if (aside) { } else if ("ja".equals(src)) { sinceJaNe = 0; sinceNeJa++; } else { sinceNeJa = 0; sinceJaNe++; }
        historyUnread = -1;
        coldSkip = false;
        if (coldNoHistory && !skipConversation) {   //counted as a use: read ahead again from here
            int unread = unread(src);
            boolean lastOnly = text.length() < LONG_CHARS;   //with nothing before it "has the medicine been taken?" became "forgotten?" (tools/plamo_cold)
            if (unread < 0 ? coldAt >= UNUSED_BEFORE_NO_WARM : unread > UNREAD_MAX && unread > retryUnread(src, tgt, lastOnly)) {   //-1: not known, by the busy ones before it
                skipConversation = true;
                coldSkip = true;
                lastTurnOnly = lastOnly;
                historyUnread = Math.max(0, unread);
            }
        }
        boolean fromJa = "ja".equals(src) && "ne".equals(tgt);
        if (!fromJa && !("ne".equals(src) && "ja".equals(tgt))) throw new IllegalArgumentException("PLaMo path is for ja <-> ne only: " + src + " -> " + tgt);
        String asked = lastQuestionJa;
        if (apart) lastQuestionJa = null;
        try {
            List<TextLines.Line> lines = TextLines.split(text, src);
            if (lines != null) return byLine(text, lines, fromJa);
            return fromJa ? jaToNe(text) : neToJa(text);
        } finally {
            if (apart) synchronized (this) { lastQuestionJa = conversationAtStart == conversation ? asked : null; }
            apart = false;   //only this sentence: a turn of Nano's after it was not kept
        }
    }

    /** true while the lines of one text are translated: the text is one turn of the conversation, not one per line */
    private boolean inLines;
    /** what stands before the line in the text shown */
    private String linesBefore = "";

    /** Each line on its own (rules, hints and checks too), with its mark and line break put back as they were. */
    private JaNeTranslator.Result byLine(String text, List<TextLines.Line> lines, boolean fromJa) throws Exception {
        StringBuilder out = new StringBuilder();
        List<TranslationValidator.Issue> issues = new ArrayList<>();
        java.util.function.Consumer<String> whole = draftListener;
        inLines = true;
        try {
            for (TextLines.Line l : lines) {
                out.append(l.mark);
                if (!l.text.isEmpty()) {
                    String before = out.toString();
                    linesBefore = before;
                    draftListener = whole == null ? null : part -> whole.accept(before + part);
                    JaNeTranslator.Result r = fromJa ? jaToNe(l.text) : neToJa(l.text);
                    boolean fillers = fromJa && JaNormalizer.normalize(l.text).isEmpty();
                    if (r.text.trim().isEmpty() && !fillers) return new JaNeTranslator.Result("", Collections.emptyList());   //never a text with a line silently missing
                    out.append(r.text);
                    issues.addAll(r.issues);
                }
                out.append(l.end);
            }
        } finally {
            inLines = false;
            linesBefore = "";
            draftListener = whole;
        }
        String t = out.toString();
        JaNeTranslator.Candidate c = new JaNeTranslator.Candidate("plamo-by-line", text, t, null, Double.NaN, issues);
        JaNeTranslator.Result r = new JaNeTranslator.Result(t, Collections.singletonList(c), issues);
        String from = text.trim().replaceAll("\\s+", " "), to = t.trim().replaceAll("\\s+", " ");
        return fromJa ? remember(from, to, r) : remember(to, from, r);
    }

    private JaNeTranslator.Result jaToNe(String raw) throws Exception {
        String norm = JaNormalizer.normalize(raw);
        if (norm.isEmpty()) return new JaNeTranslator.Result("", Collections.emptyList());
        // the question just asked is used up by this utterance, whatever path translates it (a phrase-book hit
        // too: otherwise a later 「はい」 was read against an older question)
        String q = historyTurns > 0 ? lastQuestionJa : null;
        lastQuestionJa = null;
        //magi.403 (setting countingFix): 「に。」「さん。」 right after counting: the next number (before the phrase book)
        long now = now();
        int before = countingFix && now - lastCountAt <= COUNT_FOLLOW_MS ? lastCount : -1;
        lastCount = -1;
        String follow = CountingNumbers.followNe(norm, before);
        if (follow != null) {
            lastCount = before + 1;
            lastCountAt = now;
            return remember(norm, follow, phraseResult(norm, follow, "ne"));
        }
        // 大丈夫です after 袋は要りますか is "no, thank you": not the phrase book's ठिक छ (Issue 195)
        String phrase = q == null || JaAnswer.clarify(q, norm).equals(norm) ? phrases.lookupJaNe(norm) : null;
        if (phrase == null && NamedPhrase.may(norm))
            phrase = NamedPhrase.ne(norm, phrases::lookupJaNe, PersonNames.add("ja", "ne", norm, withSurnames(norm, withUserNames(norm, Collections.emptyList()))), terms("ja", norm));
        if (phrase != null) {
            String out = JaNeTranslator.finishNe(phrase, norm);
            if (!out.isEmpty()) return remember(norm, out, phraseResult(norm, out, "ne"));
        }
        //magi.399: counting aloud (十五十六十七) in Nepali digits, not by PLaMo (it lost and added numbers)
        String counted = CountingNumbers.toNe(norm);
        if (counted != null) {
            lastCount = CountingNumbers.last(norm);
            lastCountAt = now;
            return remember(norm, counted, phraseResult(norm, counted, "ne"));
        }
        // a short answer (はい, 結構です ...) means what the question just asked decides: written out in full;
        // then older forms in today's Japanese, and subjectless set phrases (手が離せない, お待たせしました) with
        // the subject stated. What the model reads; the history keeps what was said
        String m = JaIdioms.rewrite(JaNormalizer.modernize(JaAnswer.declines(q == null ? norm : JaAnswer.clarify(q, norm))));
        m = JaBelowZero.apply(m);   //magi.422 (setting jaBelowZero): 氷点下5度 -> -5度, the sign kept and checked
        m = JaNumberPhrases.forNepali(m);   //8時10分前 -> 7時50分, 再来週 -> 2週間後: misread as they are
        m = JaNumberPhrases.closed(m);
        String said = m;
        m = JaSubject.withoutBack(m);   //元気です。あなたは？ came out as "where are you?": the model translates the rest, "and you?" is written after it
        boolean back = m.length() < said.length();
        synchronized (this) { m = JaSubject.add(m, q, apart ? Collections.emptyList() : turns); }   //担々麺を食べました after 何を食べましたか？ came out as "you ate"
        //magi.273 (desk check of magi.272): PLaMo translates ja -> ne with the conversation again: its history slot is
        //warmed again. Not on a phrase-book hit (「はい」 came between Nano's turns and turned the warm-up back on)
        if (!skipConversation) nanoHandlesJaNe = false;
        List<Glossary.Term> terms = terms("ja", m);
        lead = q == null && !m.contains("\n") ? phrases.leading(norm) : null;
        leadOf = m;
        JaNeTranslator.Candidate best;
        try {
            best = run("ja", "ne", m, terms);
        } finally {
            lead = null;
        }
        JaPerson.Person who = JaPerson.of(m);
        if (JaPerson.contradicts(who, best.output)) best = withJaSubject(m, who, terms, best);
        best = rescued(best, m, "ja", "ne");
        numberRepaired = null;
        {   //magi.421 (BUG-04): ८५००००००००० for 850000000: the zeros put back as said; magi.503: from five digits on without the setting
            String fixed = NumberRepair.repair(best.output, best.issues, numberRepair);
            if (fixed != null) {
                List<String> required = new ArrayList<>();
                for (Glossary.Term g : terms) if (g.required && !required.contains(g.target)) required.add(g.target);
                JaNeTranslator.Candidate c = new JaNeTranslator.Candidate(best.label + "+num-repair", best.input, fixed, best.backTranslation,
                        best.score, JaNeTranslator.validate(m, fixed, required, "ne"));
                if (c.hard() == 0) {
                    for (TranslationValidator.Issue i : best.issues) if (i.kind == TranslationValidator.Kind.NUMBER_LOST) numberRepaired = i.detail;
                    best = c;
                }
            }
        }
        //the negation put at the end as the particle न (माफी माग्नुहोला न -> माफी नमाग्नुहोस्), from MPtranslation
        String repaired = NegRequest.repair(m, best.output);
        if (repaired != null) {
            List<String> required = new ArrayList<>();
            for (Glossary.Term g : terms) if (g.required && !required.contains(g.target)) required.add(g.target);
            best = new JaNeTranslator.Candidate(best.label + "+neg-repair", best.input, repaired, best.backTranslation,
                    best.score, JaNeTranslator.validate(m, repaired, required, "ne"));
        }
        if (back) best = new JaNeTranslator.Candidate(best.label, best.input, JaSubject.withBack(best.output), best.backTranslation, best.score, best.issues);
        return remember(norm, best.output, new JaNeTranslator.Result(best.output, Collections.singletonList(best), best.issues));
    }

    /** the hints a sentence is translated with (between Japanese and Nepali), read as the model is given it */
    public List<Glossary.Term> terms(String src, String read) {
        return "ja".equals(src) ? FixedTerms.add("ja", "ne", read, withSurnames(read, withUserNames(read, commonDropped(glossary.termsJaNe(read, null, MAX_TERMS)))))
                : FixedTerms.add("ne", "ja", read, glossary.termsNeJa(read, MAX_TERMS));
    }

    /** the names the user registered with a reading (名前・よく使う言葉: 漢字=カナ), {written, katakana} */
    private volatile List<String[]> userNames = Collections.emptyList();
    private volatile String namesSetting = "";

    /** magi.642: the registered names reached only Nano; a one-kanji given name (not in the tables, as it is a word
     *  too) before さん lost its hint, the model read it as a word and the name was gone from the Nepali */
    public void setUserNames(String setting) {
        namesSetting = setting == null ? "" : setting;
        List<String[]> out = new ArrayList<>();
        if (setting != null) {
            for (String e : setting.split("[,，、・\\n\\s]+")) {
                int eq = Math.max(e.indexOf('='), e.indexOf('＝'));
                if (eq <= 0) continue;
                String ja = e.substring(0, eq).trim(), r = e.substring(eq + 1).split("[/／]")[0].trim();
                StringBuilder k = new StringBuilder();
                for (char c : r.toCharArray()) k.append(c >= 'ぁ' && c <= 'ゖ' ? (char) (c + 0x60) : c);
                if (!ja.isEmpty() && k.length() > 0) out.add(new String[]{ja, k.toString()});
                if (out.size() >= 32) break;
            }
        }
        userNames = out;
    }

    /** a registered name said before an honorific, with its reading in Devanagari, as a hint (a dictionary entry wins) */
    List<Glossary.Term> withUserNames(String ja, List<Glossary.Term> terms) {
        List<String[]> names = userNames;
        if (names.isEmpty() || ja == null) return terms;
        List<Glossary.Term> out = null;
        outer:
        for (String[] n : names) {
            if (!ja.matches("(?s).*" + java.util.regex.Pattern.quote(n[0]) + "(?:さん|様|さま|くん|君|ちゃん|氏|先生).*")) continue;
            for (Glossary.Term t : terms) if (t.source.contains(n[0])) continue outer;
            String ne = KanaDevanagari.transliterate(n[1]);
            if (ne == null || ne.isEmpty()) continue;
            if (out == null) out = new ArrayList<>(terms);
            out.add(new Glossary.Term(n[0], ne, false));
        }
        return out == null ? terms : out;
    }

    /**
     * Known kanji surnames before an honorific, read the usual way (征矢さん: ソヤ -> सोया) and given to the model as
     * hints: without one it guessed a reading (device magi.98: 征矢 -> सेइया). Not required (a reading may be
     * another one); a dictionary entry for the same kanji is kept instead.
     */
    static List<Glossary.Term> withSurnames(String ja, List<Glossary.Term> terms) {
        return MagiTerms.pick("surnames", () -> withSurnamesJava(ja, terms), terms, ja);
    }

    private static List<Glossary.Term> withSurnamesJava(String ja, List<Glossary.Term> terms) {
        List<Glossary.Term> out = null;
        outer:
        for (String k : JapaneseSurnames.found(ja)) {
            for (Glossary.Term t : terms) if (t.source.contains(k)) continue outer;
            String ne = KanaDevanagari.transliterate(JapaneseSurnames.reading(k));
            if (ne == null || ne.isEmpty()) continue;
            if (out == null) out = new java.util.ArrayList<>(terms);
            out.add(new Glossary.Term(k, ne, false));
        }
        return out == null ? terms : out;
    }

    /** whether a Japanese translation asks something (a short answer to it is then read against it) */
    static boolean isQuestionJa(String ja) {
        return ja != null && MagiText.test("asks_ja", () -> ja.matches("(?s).*([？?]|か。?)\\s*$"), ja);
    }

    /**
     * Nepali as the model knows it: the usual spelling (हिड्ने -> हिँड्ने, तपाई -> तपाईं) and the final mark, which speech
     * recognition leaves out (parakeet-ne-v1 writes none at all: a question came out as a statement).
     * -Djane.neSpelling=false / -Djane.nePunct=false turn them off.
     */
    static String written(String ne) {
        String t = NeCalls.withoutLast(NeSpelling.usual(ne));
        return Boolean.parseBoolean(System.getProperty("jane.nePunct", "true")) ? NePunctuation.restore(t) : t;
    }

    private JaNeTranslator.Result neToJa(String raw) throws Exception {
        String t = JaIdioms.hindiToNe(Normalizer.normalize(raw == null ? "" : raw, Normalizer.Form.NFC).replace('|', '।').trim());
        // number words -> digits as in JaNeTranslator.neToJa (सत्तरी -> 70, सवा दुई बजे -> 2:15 बजे): the phrase book,
        // the glossary, the model and the checks (TranslationValidator numbers) all read this text. -Djane.neNumbers=false turns it off
        // the phrase book is looked up as said first (an entry may be written with the number words)
        String said = t, written = written(t);
        t = NeNumberNormalizer.forNeJa(written);
        if (t.isEmpty()) return new JaNeTranslator.Result("", Collections.emptyList());
        String phrase = phrases.lookupNeJa(said);
        if (phrase == null && !written.equals(said)) phrase = phrases.lookupNeJa(written);
        if (phrase == null && !t.equals(written)) phrase = phrases.lookupNeJa(t);
        if (phrase != null) {
            String out = JaNeTranslator.finishJa(phrase);
            if (!out.isEmpty()) {
                lastQuestionJa = isQuestionJa(out) ? out : null;   // a question from the phrase book is a question too
                return remember(out, t, phraseResult(t, out, "ja"));   // checked against the digits, as the model's output is
            }
        }
        // what the model reads; the history keeps what was said
        String[] spokenTo = NeCalls.split(t);
        String call = spokenTo[0], q = spokenTo[1];
        if (!call.isEmpty()) {   // only a call (दिदी!), or a set phrase after it
            String known = q.isEmpty() ? "" : phrases.lookupNeJa(q), out = known == null ? "" : JaNeTranslator.finishJa(q.isEmpty() ? call.replace('、', '。') : call + known);
            if (!out.isEmpty()) {
                lastQuestionJa = isQuestionJa(out) ? out : null;
                return remember(out, t, phraseResult(t, out, "ja"));
            }
        }
        q = NeQuotes.mark(SourceWords.neInput(deliberative(q)));   //खोलिदिनु पर्‍यो = 開けてください: read as something past; सिद्धियो = सकियो
        List<Glossary.Term> terms = terms("ne", q);   //पर्सि = あさって, आधा चक्की = 半錠
        JaNeTranslator.Candidate best = run("ne", "ja", q, terms);
        if (firstPersonPastWithoutSubject(q) && tenseLost(q, best.output)) best = withSubject(q, terms, best);
        if (NePieces.lost(q, best.output) != null) best = withPieces(q, terms, best);   //magi.506
        //magi.212: the rescue first (it translates q, without the call: a rescued sentence lost 「すみません、」), then the
        //call in front, checked with the required terms (an empty list hid a missing term)
        best = rescued(best, q, "ne", "ja");
        if (!call.isEmpty() && !best.output.startsWith(call)) {
            String out = call + best.output;
            List<String> required = new ArrayList<>();
            for (Glossary.Term g : terms) if (g.required && !required.contains(g.target)) required.add(g.target);
            best = new JaNeTranslator.Candidate(best.label, t, out, null, Double.NaN, JaNeTranslator.validate(NeRequests.notWithout(t), out, required, "ja"));
        }
        lastQuestionJa = isQuestionJa(best.output) ? best.output : null;
        return remember(best.output, t, new JaNeTranslator.Result(best.output, Collections.singletonList(best), best.issues));
    }

    /**
     * A report in the first person past with the subject left out (ब्रेक लगाउन बिर्सें "I forgot the brake",
     * दिसा जाँच तालिकामा लेखें "I wrote it in the bowel chart") was read by the model as a request or an
     * invitation (忘れないでください, 書きましょう) or in the present (忘れます). With the subject written out (मैले ...)
     * it gets the tense right; the 私は it then adds is dropped, as Japanese leaves it out. Kept only when the
     * tense is then right.
     */
    private JaNeTranslator.Candidate withSubject(String t, List<Glossary.Term> terms, JaNeTranslator.Candidate first) throws Exception {
        List<String> required = new ArrayList<>();
        for (Glossary.Term g : terms) if (g.required && !required.contains(g.target)) required.add(g.target);
        //magi.212: in the retry slot (a call without history in the direction's slot dropped its cached conversation)
        JaNeTranslator.Candidate c;
        retrying = true;
        slotWhy = "subject";
        try { c = candidate("plamo+subject", "ne", "ja", "मैले " + t, Collections.emptyList(), terms, required); } finally { retrying = false; }
        String out = JaNeTranslator.finishJa(LEADING_WATASHI.matcher(c.output).replaceFirst(""));
        if (out.isEmpty() || tenseLost(t, out)) return first;
        JaNeTranslator.Candidate fixed = new JaNeTranslator.Candidate("plamo+subject", t, out, null, Double.NaN,
                JaNeTranslator.validate(t, out, required, "ja"));
        return JaNeTranslator.better(first, fixed) ? first : fixed;
    }

    /** magi.506: दुईवटा (two of them) came out as two days or two times: once more with the count written as a figure; kept only when it is then right. */
    private JaNeTranslator.Candidate withPieces(String t, List<Glossary.Term> terms, JaNeTranslator.Candidate first) throws Exception {
        String written = NePieces.forModel(t);
        if (written.equals(t)) return first;
        List<String> required = new ArrayList<>();
        for (Glossary.Term g : terms) if (g.required && !required.contains(g.target)) required.add(g.target);
        JaNeTranslator.Candidate c;
        retrying = true;   //in the retry slot, as withSubject
        slotWhy = "pieces";
        try { c = candidate("plamo+pieces", "ne", "ja", written, Collections.emptyList(), terms, required); } finally { retrying = false; }
        String out = NePieces.unnamed(t, c.output);
        if (out.isEmpty() || NePieces.lost(t, out) != null) return first;
        JaNeTranslator.Candidate fixed = new JaNeTranslator.Candidate("plamo+pieces", t, out, null, Double.NaN,
                JaNeTranslator.validate(t, out, required, "ja"));
        return JaNeTranslator.better(first, fixed) ? first : fixed;
    }

    /**
     * The Japanese ending fixes who acts (お薬を飲んでいただけますか: the listener) but the Nepali says someone else
     * (के म औषधि सेवन गर्न सक्छु? "may I take the medicine?"). Translated once more with the subject written out
     * (あなたが / 私が), which Japanese leaves unsaid but a translation needs; kept only when it then agrees.
     */
    private JaNeTranslator.Candidate withJaSubject(String ja, JaPerson.Person who, List<Glossary.Term> terms, JaNeTranslator.Candidate first) throws Exception {
        String explicit = JaPerson.withSubject(ja, who);
        if (explicit.equals(ja)) return first;
        List<String> required = new ArrayList<>();
        for (Glossary.Term g : terms) if (g.required && !required.contains(g.target)) required.add(g.target);
        //magi.212: in the retry slot (a call without history in the direction's slot dropped its cached conversation)
        JaNeTranslator.Candidate c;
        retrying = true;
        slotWhy = "subject";
        try { c = candidate("plamo+subject", "ja", "ne", explicit, Collections.emptyList(), terms, required); } finally { retrying = false; }
        if (c.output.isEmpty() || JaPerson.contradicts(who, c.output)) return first;
        JaNeTranslator.Candidate fixed = new JaNeTranslator.Candidate("plamo+subject", ja, c.output, null, Double.NaN,
                JaNeTranslator.validate(ja, c.output, required, "ne"));
        return JaNeTranslator.better(first, fixed) ? first : fixed;
    }

    private static final java.util.regex.Pattern LEADING_WATASHI = Patterns.of("^(私|わたし)(は|が)、?");
    // last word of the text: a first person past (बिर्सें, लेखिसकें, भएँ) or its negative (बुझिनँ, गरिनँ)
    private static final java.util.regex.Pattern NE_FIRST_PERSON_PAST = Patterns.of("(ें|ेँ|एँ|िनँ|इनँ)[।?!\\s]*$");
    private static final java.util.regex.Pattern NE_SUBJECT = Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])(म|मैले|हामी|हामीले)(?![\\u0900-\\u0963\\u0966-\\u097F])");
    // Japanese ending in a request or an invitation, with no past tense
    private static final java.util.regex.Pattern JA_REQUEST_END = Patterns.of("(ください|下さい|ましょう|ましょうか|なさい|しよう)[。！？!?]*$");

    static boolean firstPersonPastWithoutSubject(String ne) {
        return ne != null && MagiText.test("first_past", () -> NE_FIRST_PERSON_PAST.matcher(ne).find() && !NE_SUBJECT.matcher(ne).find(), ne);
    }

    // a positive first person past (not बुझिनँ: わかりません is a right reading of "I did not understand")
    private static final java.util.regex.Pattern NE_POSITIVE_PAST = Patterns.of("(ें|ेँ|एँ)[।?!\\s]*$");
    private static final java.util.regex.Pattern JA_PAST_END = Patterns.of("(た|だ|ました|でした|ませんでした|かった)(よ|ね|けど)?[。！？!?]*$");

    /** The Japanese of a first person past report reads as a request, or (for a positive past) not as past. */
    static boolean tenseLost(String ne, String ja) {
        return ja != null && MagiText.test("tense_lost", () -> tenseLostJava(ne, ja), ne, ja);
    }

    private static boolean tenseLostJava(String ne, String ja) {
        if (requestOrVolitional(ja)) return true;
        return NE_POSITIVE_PAST.matcher(ne).find() && !JA_PAST_END.matcher(ja.trim()).find();
    }

    /**
     * "What should I ...?" asked with the bare -ने form (के हेर्ने? कहाँ लेख्ने?) was read as a plain question
     * about someone else (何を見るのですか); with -नुपर्छ ("must") the model asks what to do (何を見ればいいですか).
     * Only a short question with a question word and no second person (तपाईं जाने? is "are you going?").
     */
    static String deliberative(String ne) {
        if (ne == null || ne.length() > 80) return ne;
        return MagiText.pick("deliberative", () -> deliberativeJava(ne), ne);
    }

    private static String deliberativeJava(String ne) {
        java.util.regex.Matcher m = NE_DELIBERATIVE.matcher(ne);
        if (!m.find() || !NE_QUESTION_WORD.matcher(ne).find() || NE_SECOND_PERSON.matcher(ne).find()) return ne;
        return ne.substring(0, m.start(1)) + "नुपर्छ" + ne.substring(m.end(1));
    }

    private static final java.util.regex.Pattern NE_DELIBERATIVE = Patterns.of("[\\u0915-\\u0939\\u094D\\u093E-\\u094C](ने)\\s*\\?\\s*$");
    private static final java.util.regex.Pattern NE_QUESTION_WORD = Patterns.of(
            "(?<![\\u0900-\\u0963\\u0966-\\u097F])(के|कहाँ|कहां|कति|कसरी|कुन|कहिले|किन|कसलाई|कसले)(?![\\u0900-\\u0963\\u0966-\\u097F])");
    private static final java.util.regex.Pattern NE_SECOND_PERSON = Patterns.of("तपाई|तपाइ|तिमी|तँ|हजुर");

    static boolean requestOrVolitional(String ja) {
        return ja != null && JA_REQUEST_END.matcher(ja.trim()).find();
    }

    /** A second translator (the app gives Madlad 3B int4), asked only to rescue a translation with a critical problem. */
    public interface Rescue {
        /** the translation, or null when it cannot translate now (not installed, no memory) */
        String translate(String text, String src, String tgt) throws Exception;
    }

    private volatile Rescue rescue;

    /** Sets the second translator for translations with a critical problem (null: none). */
    public void setRescue(Rescue r) { rescue = r; }

    /** hard problems at least this severe are critical (a wrong number, a lost negation, an empty output) */
    static final int RESCUE_SEVERITY = 250;

    /**
     * PLaMo's translation unless it has a critical problem (a lost / changed number, a lost negation: severity
     * RESCUE_SEVERITY or more) and the second translator's has no hard problem at all; then that one. Madlad is far
     * behind PLaMo in general (chrF 24.9 / 15.1 against 53.1 / 44.4, REMAINING #20), so it never replaces a
     * translation the checks pass, only a critical error (a ne->ja test: तीसवटा "thirty" became 33個).
     */
    private JaNeTranslator.Candidate rescued(JaNeTranslator.Candidate best, String source, String src, String tgt) throws Exception {
        Rescue r = rescue;
        if (r == null || best.hard() == 0 || JaNeTranslator.worst(best.issues) < RESCUE_SEVERITY) return best;   // one critical problem, not a sum (magi.454: a long text added up 5 x 60)
        String alt;
        try {
            alt = r.translate(source, src, tgt);
            if (tape != null) tape.add(alt == null ? "-" : "=" + alt, "rescue", source, src, tgt);
        } catch (java.io.IOException e) {
            if (tape != null) tape.add(RustPlamo.failed(e), "rescue", source, src, tgt);
            String why = e.getMessage();
            if (why != null && why.contains("cancel")) throw e;   // a cancelled request stays cancelled
            return best;
        } catch (RuntimeException e) {
            if (tape != null) tape.add(RustPlamo.failed(e), "rescue", source, src, tgt);
            return best;
        }
        if (alt == null || alt.trim().isEmpty()) return best;
        String out = "ne".equals(tgt) ? JaNeTranslator.finishNe(alt.trim(), source) : JaNeTranslator.finishJa(alt.trim(), source);
        // Madlad also writes unrelated text (60 test sentences: 14 with hard problems, some about a magazine or rugby);
        // such text can pass the checks when it happens to keep the number. Two translations of one sentence that
        // differ in a number share most of their text (the तीसवटा case: Dice 0.62; unrelated output: 0.00)
        if (dice(best.output, out) < RESCUE_MIN_OVERLAP) return best;
        JaNeTranslator.Candidate c = new JaNeTranslator.Candidate("madlad-rescue", source, out, null, Double.NaN,
                JaNeTranslator.validate(source, out, Collections.emptyList(), tgt));
        return c.hard() == 0 ? c : best;
    }

    /** how much of PLaMo's text a rescue must share (Dice on character bigrams; the median of the 60 test pairs: 0.27) */
    static final double RESCUE_MIN_OVERLAP = 0.3;

    /** magi.309: an output this close to an earlier translation is a copy of it, when the inputs are this far apart */
    static final double COPY_MIN_OUTPUT_OVERLAP = 0.85;
    static final double COPY_MAX_INPUT_OVERLAP = 0.5;

    /** the index of the conversation turn whose translation the output repeats for a different input, or null */
    static Integer copiedTurn(String input, String output, List<PlamoPrompt.Turn> conversation) {
        if (input == null || output == null || output.trim().length() < 5 || conversation == null) return null;   //short replies (はい。) repeat honestly
        String at = MagiText.pickOrNull("copied", () -> {
            Integer i = copiedTurnJava(input, output, conversation);
            return i == null ? null : i.toString();
        }, turnFields(input, output, conversation));
        return at == null ? null : Integer.valueOf(at);
    }

    /** the input, the output, then the source and translation of each turn; an unfinished turn has neither */
    private static String[] turnFields(String input, String output, List<PlamoPrompt.Turn> conversation) {
        if (MagiText.mode() == MagiText.OFF) return new String[0];
        List<String> f = new ArrayList<>(java.util.Arrays.asList(input, output));
        for (PlamoPrompt.Turn t : conversation) {
            boolean whole = t.source != null && t.translation != null;
            f.add(whole ? t.source : "");
            f.add(whole ? t.translation : "");
        }
        return f.toArray(new String[0]);
    }

    private static Integer copiedTurnJava(String input, String output, List<PlamoPrompt.Turn> conversation) {
        if (soundOfInput(input, output)) return null;
        for (int i = conversation.size() - 1; i >= 0; i--) {
            PlamoPrompt.Turn t = conversation.get(i);
            if (t.translation == null || t.source == null) continue;
            if (dice(output, t.translation) >= COPY_MIN_OUTPUT_OVERLAP && dice(input, t.source) < COPY_MAX_INPUT_OVERLAP) return i;
        }
        return null;
    }

    /** magi.319 (device 12-14 13:57-13:58): なぜ。-> किन? then four other sentences (ユーロビジョン。...) all came back as
     *  किन?, too short for copiedTurn. A short output equal to the last turn's translation, for an input of at least
     *  4 letters unlike that turn's, is a copy too; a short input (はい。 after はい。) repeats honestly */
    public static boolean repeatsLastShort(String input, String output, List<PlamoPrompt.Turn> conversation) {
        if (input == null || output == null || conversation == null || conversation.isEmpty()) return false;
        PlamoPrompt.Turn t = conversation.get(conversation.size() - 1);
        if (t.translation == null || t.source == null) return false;
        return MagiText.test("copied_short", () -> repeatsJava(input, output, t), turnFields(input, output, List.of(t)));
    }

    private static boolean repeatsJava(String input, String output, PlamoPrompt.Turn t) {
        if (!output.trim().equals(t.translation.trim())) return false;
        if (letters(input) < 4) return false;
        if (soundOfInput(input, output)) return false;
        return dice(input, t.source) < COPY_MAX_INPUT_OVERLAP;
    }

    /** magi.638: a kana input whose output is its own sound in Devanagari (a place name read the same as the turn
     *  before, written in kanji there) is translated right whatever the earlier turn gave; the retry wrote it wrong */
    static boolean soundOfInput(String input, String output) {
        String k = input.replaceAll("[\\p{P}\\p{S}\\s]", "");
        if (k.length() < 2) return false;
        StringBuilder kata = new StringBuilder();
        for (char c : k.toCharArray()) {
            if (c >= 'ぁ' && c <= 'ゖ') kata.append((char) (c + 0x60));
            else if (KanaDevanagari.isKatakana(c)) kata.append(c);
            else return false;
        }
        String sound = KanaDevanagari.transliterate(kata.toString());
        return sound != null && dice(sound, output.replaceAll("[\\p{P}\\p{S}\\s]", "")) >= COPY_MIN_OUTPUT_OVERLAP;
    }

    private static int letters(String s) {
        String t = s.replaceAll("[\\p{P}\\p{S}\\s]", "");
        return t.codePointCount(0, t.length());
    }

    /** magi.319 (device 12-14 14:00): the cut piece 以上の。 became यत्ति नै (that is all) and the next piece
     *  以上のアルバムを。 took it over. A Japanese piece ending in a particle (not a question) is translated but not kept
     *  in the history */
    public static boolean fragmentJa(String ja) {
        return ja != null && MagiText.test("fragment", () -> fragmentJava(ja), ja);
    }

    private static boolean fragmentJava(String ja) {
        String t = ja.trim().replaceAll("[。．.、，,\\s]+$", "");
        if (t.isEmpty() || t.endsWith("?") || t.endsWith("？")) return false;
        if (t.endsWith("こんにちは") || t.endsWith("こんばんは") || t.endsWith("では") || t.endsWith("それでは")) return false;
        char c = t.charAt(t.length() - 1);
        return "のをはがにへとも".indexOf(c) >= 0;
    }

    /** Dice coefficient of the character bigrams (spaces left out, counted with repeats) of two texts. */
    static double dice(String a, String b) {
        java.util.Map<String, Integer> ca = bigrams(a), cb = bigrams(b);
        int na = 0, nb = 0, both = 0;
        for (int v : ca.values()) na += v;
        for (int v : cb.values()) nb += v;
        if (na == 0 || nb == 0) return 0;
        for (java.util.Map.Entry<String, Integer> e : ca.entrySet()) both += Math.min(e.getValue(), cb.getOrDefault(e.getKey(), 0));
        return 2.0 * both / (na + nb);
    }

    private static java.util.Map<String, Integer> bigrams(String s) {
        java.util.Map<String, Integer> m = new java.util.HashMap<>();
        if (s == null) return m;
        int[] cp = s.codePoints().filter(c -> !Character.isWhitespace(c)).toArray();
        for (int i = 0; i + 1 < cp.length; i++) m.merge(new String(cp, i, 2), 1, Integer::sum);
        return m;
    }

    private static JaNeTranslator.Result phraseResult(String source, String out, String outLang) {
        List<TranslationValidator.Issue> iss = JaNeTranslator.validate(source, out, Collections.emptyList(), outLang);
        JaNeTranslator.Candidate c = new JaNeTranslator.Candidate("phrase", source, out, null, Double.NaN, iss);
        return new JaNeTranslator.Result(out, Collections.singletonList(c), iss);
    }

    /**
     * From MPtranslation (2026-12-19): the examples can carry the model away from the input. A ja -> ne translation
     * made with them that has a hard problem, or that no longer asks not to do what 〜ないでください asks not to
     * ({@link NegRequest}), is made once more without them, in the retry slot. The request kept decides; otherwise
     * the better one, the one with the examples when they are as good. Measured there (ja -> ne, chrF++, no
     * phrase-book answer): requests not to lost in 98 sentences, examples off -> on with this check 7 -> 3, and 4 -> 1
     * with {@link NegRequest#repair} as well.
     */
    private JaNeTranslator.Candidate run(String src, String tgt, String text, List<Glossary.Term> terms) throws Exception {
        JaNeTranslator.Candidate c = listItemsKept(src, tgt, text, terms, runOnce(src, tgt, text, terms));
        if (!"ja".equals(src)) return c;
        boolean lostEx = NegRequest.lost(text, c.output);
        if ((c.hard() == 0 && !lostEx) || examples(src, text).isEmpty() || answeredFar.contains(text)) return c;
        List<String> required = new ArrayList<>();
        for (Glossary.Term g : terms) if (g.required && !required.contains(g.target)) required.add(g.target);
        JaNeTranslator.Candidate no;
        retrying = true;
        slotWhy = "noExamples";
        try {
            no = retry(src, tgt, text, terms, required, Collections.emptyList(), null);
        } catch (java.io.IOException tooLong) {
            if (String.valueOf(tooLong.getMessage()).contains("cancel")) throw tooLong;
            return c;
        } finally {
            retrying = false;
        }
        boolean lostNo = NegRequest.lost(text, no.output);
        boolean take = lostEx != lostNo ? !lostNo && !no.output.trim().isEmpty() : JaNeTranslator.better(no, c);
        if (!take) return c;
        return new JaNeTranslator.Candidate(no.label + "+examples-dropped", no.input, no.output, no.backTranslation,
                no.score, no.issues);
    }

    /** magi.642: a list sentence that lost an item: once more, taken only when it has every item and no hard problem. One
     *  call at most: without the conversation (examples and hints kept); made without it already, without the examples
     *  (the same prompt would give the same answer); none when there were none. The hints always stay: without them a
     *  walking stick in a list came out as an indecent word, and only the number of items is compared here */
    private JaNeTranslator.Candidate listItemsKept(String src, String tgt, String text, List<Glossary.Term> terms,
                                                   JaNeTranslator.Candidate c) throws Exception {
        if (!"ja".equals(src) || c.hard() > 0 || !ListItems.dropped(text, c.output, "ne")) return c;
        boolean hadConversation = c.label.startsWith("plamo+history");
        List<PlamoPrompt.Turn> ex = hadConversation ? examples(src, text) : Collections.emptyList();
        if (!hadConversation && examples(src, text).isEmpty()) return c;
        List<String> required = new ArrayList<>();
        for (Glossary.Term g : terms) if (g.required && !required.contains(g.target)) required.add(g.target);
        retrying = true;
        slotWhy = "listItem";
        try {
            JaNeTranslator.Candidate again = candidate("plamo+list", src, tgt, text, ex, terms, required);
            return again.hard() == 0 && !ListItems.dropped(text, again.output, "ne") ? again : c;
        } catch (java.io.IOException e) {
            if (String.valueOf(e.getMessage()).contains("cancel")) throw e;
            return c;
        } finally {
            retrying = false;
            activeDraft = null;
        }
    }

    // the model with history, and once more without it when the first translation has a hard problem
    private JaNeTranslator.Candidate runOnce(String src, String tgt, String text, List<Glossary.Term> terms) throws Exception {
        List<String> required = new ArrayList<>();
        for (Glossary.Term g : terms) if (g.required && !required.contains(g.target)) required.add(g.target);
        //magi.263 (device 12-11 16:45-16:47): after Nano's answer was rejected, the conversation's cache was cold (Nano's
        //turns had grown it without PLaMo reading them): prompt 371-597 tokens, reused 12, 9-16 s per sentence while
        //the queue grew. Such a fallback is translated without the conversation, in the retry slot
        List<PlamoPrompt.Turn> ex = examples(src, text), conversation = skipConversation ? new ArrayList<>() : history(src);
        // conversation first, examples after: the examples are picked for each sentence, so placed first they changed
        // the prompt right after its header and PLaMo's cached prefix was lost on every turn (device 2026-12-02:
        // prompt 131 reused 6, 289 reused 146); the conversation only grows at its end, so its prefix is reused
        List<PlamoPrompt.Turn> history = new ArrayList<>(conversation);
        history.addAll(ex);
        JaNeTranslator.Candidate first = null;
        retrySkipped = false;
        historyCopied = false;
        activeDraft = draftListener;   // drafts during the first model call only: a retry is not shown half-done
        draftPrefix.setLength(0);
        if (!conversation.isEmpty()) {   // with no conversation the call below is the same prompt
            try {
                first = candidate("plamo+history", src, tgt, text, history, terms, required);
                activeDraft = null;
                //magi.309: a garbled short input (खैला, बाचु) gave back an earlier turn's translation word for word
                //(device 12-13 13:17-13:19: もう眠くなります。/ 開いてます。); clean text, so no issue caught it
                Integer copied = copiedTurn(text, first.output, conversation);
                if (copied == null && repeatsLastShort(text, first.output, conversation)) copied = conversation.size() - 1;
                if (copied != null) {
                    historyCopied = true;
                    first = null;
                } else {
                    //magi.337 (device 12-15 16:53: サンタさんからのプレゼント、届きましたか?まだです。 -> only the question): the
                    //dropped-sentence check ran on the retry only, and this translation had no hard problem to be retried
                    first = bySentenceIfDropped("plamo+history-by-sentence", src, tgt, text, history, terms, required, first);
                    if (first.hard() == 0 || skipRetry(first) || answeredFar.contains(text)) return first;
                }
            } catch (java.io.IOException tooLong) {
                //magi.212: a cancelled request is not "too long": no retry for it
                if (String.valueOf(tooLong.getMessage()).contains("cancelled")) throw tooLong;
                first = null;   // prompt over the context budget: translate without history below
                draftPrefix.setLength(0);
            }
        }
        retrying = !conversation.isEmpty() || skipConversation;   // the direction's slot keeps the conversation for the next sentence
        //a true retry (the first translation had a problem, copied a turn, or was too long), or a first call sent here
        slotWhy = first != null ? "hard" + first.hard() : historyCopied ? "copied" : !conversation.isEmpty() ? "tooLong"
                : coldSkip ? "notReadAhead" : text.length() >= LONG_CHARS ? "long" : "noHistory";
        try {
            List<PlamoPrompt.Turn> last = lastTurn(src);
            if (last.isEmpty()) return retry(src, tgt, text, terms, required, ex, first);
            //magi.348: the turn just before, ahead of the examples, in the retry slot (a few tokens, not the history)
            List<PlamoPrompt.Turn> withLast = new ArrayList<>(last);
            withLast.addAll(ex);
            retryTurns = last.size();
            JaNeTranslator.Candidate c;
            try { c = retry(src, tgt, text, terms, required, withLast, first); } finally { retryTurns = 0; }
            //magi.309: a short input can give back the turn's translation word for word: then without it
            if (copiedTurn(text, c.output, last) == null && !repeatsLastShort(text, c.output, last)) return c;
            return retry(src, tgt, text, terms, required, ex, first);
        } finally {
            retrying = false;
        }
    }

    /** magi.638 log: the turn just before at the head of {@code ex} is not an example; the name tells it apart */
    static String retryLabel(int turns, int lastTurns) {
        int examples = turns - Math.max(0, Math.min(lastTurns, turns));
        String last = turns > examples ? "+last" : "";
        return "plamo" + last + (examples > 0 ? "+examples" : "");
    }

    private JaNeTranslator.Candidate retry(String src, String tgt, String text, List<Glossary.Term> terms, List<String> required,
                                           List<PlamoPrompt.Turn> ex, JaNeTranslator.Candidate first) throws Exception {
        JaNeTranslator.Candidate plain;
        //magi.399 (device 12-19 13:26:45): a 60-letter turn of 4 sentences looped twice as a whole (the same words 3
        //times, 9 s and 1 s) before it was translated by sentence: 23 s, 4 turns waited 20 s behind it. A long turn of
        //several sentences, not given the conversation, goes by sentence first
        if (first == null && longTurn(src, text)) {
            JaNeTranslator.Candidate split = bySentence("plamo-by-sentence", src, tgt, text, ex, terms, required);
            if (split != null && split.hard() == 0) return split;
        }
        try {
            try {
                plain = candidate(retryLabel(ex.size(), retryTurns), src, tgt, text, ex, terms, required);
            } catch (java.io.IOException tooLong) {
                // examples can take the prompt over the context budget: then without them (a cancel is passed on)
                String why = tooLong.getMessage();
                if (ex.isEmpty() || (why != null && why.contains("cancel"))) throw tooLong;
                draftPrefix.setLength(0);
                plain = candidate("plamo", src, tgt, text, Collections.emptyList(), terms, required);
            }
        } catch (java.io.IOException tooLong) {
            // a long input with many glossary terms can still be over the budget: then without the terms
            // (as MPtranslation does); a cancel is passed on
            String why = tooLong.getMessage();
            if (terms.isEmpty() || (why != null && why.contains("cancel"))) throw tooLong;
            draftPrefix.setLength(0);
            plain = candidate("plamo-noterms", src, tgt, text, Collections.emptyList(), Collections.emptyList(), required);
        } finally {
            activeDraft = null;
        }
        plain = bySentenceIfDropped("plamo-by-sentence", src, tgt, text, ex, terms, required, plain);
        if (!terms.isEmpty() && loops(plain)) {
            // a glossary hint can start the model on a loop (पहिलो पहिलो पहिलो ...): once more without it
            JaNeTranslator.Candidate bare = candidate("plamo-noterms", src, tgt, text, Collections.emptyList(), Collections.emptyList(), required);
            if (JaNeTranslator.better(bare, plain)) plain = bare;
        }
        if (first == null) return plain;
        return JaNeTranslator.better(plain, first) ? plain : first;
    }

    /**
     * The model sometimes stops after the first sentence (ありがとうございました。…できました。 -> only the thanks): then each
     * sentence on its own, with the same history as {@code c}, kept unless it is worse. An empty sentence makes it
     * unusable (joining the rest would silently drop it): {@code c} then. Japanese source only.
     */
    private JaNeTranslator.Candidate bySentenceIfDropped(String label, String src, String tgt, String text, List<PlamoPrompt.Turn> history,
                                                          List<Glossary.Term> terms, List<String> required, JaNeTranslator.Candidate c) throws Exception {
        //magi.337: both directions (ne -> ja too: the Nepali's sentences against the Japanese's)
        boolean ja = "ja".equals(src);
        if (!droppedSentence(text, c.output, ja)) return c;
        JaNeTranslator.Candidate split = bySentence(label, src, tgt, text, history, terms, required);
        if (split == null) return c;
        return JaNeTranslator.better(c, split) ? c : split;
    }

    /** each sentence translated alone and joined; null when one came back empty */
    private JaNeTranslator.Candidate bySentence(String label, String src, String tgt, String text, List<PlamoPrompt.Turn> history,
                                                List<Glossary.Term> terms, List<String> required) throws Exception {
        boolean ja = "ja".equals(src);
        StringBuilder joined = new StringBuilder();
        //magi.414: while drafts are shown (a long turn going by sentence first, retry), the sentences already written
        //stay in the draft: each sentence's text was sent as the whole draft, so the bubble showed the latest sentence
        //only and what was being read disappeared. As translatePieces does. The prefix is emptied on every way out
        //(a sentence left empty, an exception, the normal end): the caller's next call draws its own draft
        try {
            for (String sentence : (ja ? JA_SENTENCE : NE_SENTENCE).split(text)) {
                if (sentence.trim().isEmpty()) continue;
                if (punctOnly(sentence)) {   //a closing bracket or ``` after the last full stop: not a sentence for the model
                    if (!ja) joined.append(sentence.trim());
                    else joined.append(Normalizer.normalize(sentence.trim().replaceAll("[」』】〉》、。・]", ""), Normalizer.Form.NFKC));
                    continue;
                }
                String o = complete(src, tgt, sentence.trim(), history, terms).trim();
                if (o.isEmpty()) return null;
                joined.append(joined.length() > 0 && ja ? " " : "").append(o);
                if (activeDraft != null) { draftPrefix.setLength(0); draftPrefix.append(joined).append(ja ? " " : ""); }
            }
        } finally {
            draftPrefix.setLength(0);
        }
        String out = ja ? CareRegister.fix(text, JaIdioms.neParticles(text, JaNeTranslator.finishNe(joined.toString(), text)))
                : JaNeTranslator.finishJa(joined.toString(), text);
        return new JaNeTranslator.Candidate(label, text, out, null, Double.NaN, JaNeTranslator.validate(text, out, required, tgt));
    }

    /** magi.399: a Japanese turn of at least LONG_TURN_CHARS letters in at least LONG_TURN_SENTENCES sentences */
    static final int LONG_TURN_CHARS = 50, LONG_TURN_SENTENCES = 3;
    static boolean longTurn(String src, String text) {
        if (!"ja".equals(src) || text == null || text.codePointCount(0, text.length()) < LONG_TURN_CHARS) return false;
        int n = 0;
        for (String s : JA_SENTENCE.split(text)) if (!s.trim().isEmpty()) n++;
        return n >= LONG_TURN_SENTENCES;
    }

    /** Glossary hints for everyday words (in more than 0.5% of the phrase-book sentences: これ, 少し, 確認 ...)
     *  are dropped: the model knows them, ignored them, and one started a loop. Measured 2026-11-28 with the
     *  examples on: ja->ne chrF++ dev 53.1->53.2, A 48.7->49.2, B 52.5->53.3. */
    static final double COMMON_TERM_SHARE = 0.005;

    private List<Glossary.Term> commonDropped(List<Glossary.Term> terms) {
        PhraseBook b = phrases;
        if (b.size() < 200) return terms;   // too small a book to tell everyday words
        List<Glossary.Term> out = new ArrayList<>();
        for (Glossary.Term t : terms) if (b.jaShare(t.source) <= COMMON_TERM_SHARE) out.add(t);
        return out;
    }

    /** magi.320 (device 12-14 14:44:36): a 116-character utterance took 17.6 s in one piece (253 tokens) and the
     *  parts after it waited 7.1 s; translated sentence by sentence the first one shows after a few seconds. A long
     *  Japanese text (at least PIECES_FROM_CHARS) is cut after 。！？; a piece shorter than PIECE_CHARS goes with the next
     *  one (the last with the one before). One piece: the text as it is. */
    public static final int PIECES_FROM_CHARS = 50;
    public static final int PIECE_CHARS = 15;

    public static List<String> sentencePieces(String ja) {
        return ja == null ? new ArrayList<>() : pieces("show_pieces", () -> piecesJava(ja), ja);
    }

    private interface Cut { List<String> run(); }

    /** `jv`'s pieces, or the Rust's (MagiText) */
    private static List<String> pieces(String kind, Cut jv, String... fields) {
        if (MagiText.mode() == MagiText.OFF) return jv.run();
        String all = MagiText.pick(kind, () -> String.join("\u001f", jv.run()), fields);
        return all.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(all.split("\u001f")));
    }

    private static List<String> piecesJava(String ja) {
        List<String> out = new java.util.ArrayList<>();
        String t = ja.trim();
        if (t.length() < PIECES_FROM_CHARS) { out.add(t); return out; }
        StringBuilder cur = new StringBuilder();
        for (String s : JA_SENTENCE.split(t)) {
            if (s.trim().isEmpty()) continue;
            cur.append(s.trim());
            if (cur.length() >= PIECE_CHARS) { out.add(cur.toString()); cur.setLength(0); }
        }
        if (cur.length() > 0) {
            if (out.isEmpty()) out.add(cur.toString());
            else out.set(out.size() - 1, out.get(out.size() - 1) + cur);
        }
        if (out.size() < 2) { out.clear(); out.add(t); }
        return out;
    }

    private static final java.util.regex.Pattern JA_SENTENCE = Patterns.of("(?<=[。！？!?])");
    private static final java.util.regex.Pattern NE_SENTENCE = Patterns.of("(?<=[।!?？])");

    /** The Japanese has two or more sentences and the Nepali fewer (measured: 1 of 29 such inputs). */
    static boolean droppedSentence(String ja, String ne) { return droppedSentence(ja, ne, true); }

    /** magi.337: source and output in either direction ({@code jaSource}: Japanese to Nepali) */
    static boolean droppedSentence(String source, String output, boolean jaSource) {
        if (source == null || output == null) return droppedJava(source, output, jaSource);
        return MagiText.test("dropped", () -> droppedJava(source, output, jaSource), source, output, jaSource ? "ja" : "ne");
    }

    private static boolean droppedJava(String source, String output, boolean jaSource) {
        if (!jaSource) { int n = countIn(NE_SENTENCE, source); return n >= 2 && countIn(JA_SENTENCE, output) < n; }
        String ja = source, ne = output;
        int j = 0, n = 0;
        for (String x : JA_SENTENCE.split(ja)) if (!x.trim().isEmpty()) j++;
        for (String x : NE_SENTENCE.split(ne == null ? "" : ne)) if (!x.trim().isEmpty()) n++;
        return j >= 2 && n < j;
    }

    private static int countIn(java.util.regex.Pattern p, String t) {
        int k = 0;
        for (String x : p.split(t == null ? "" : t)) if (!x.trim().isEmpty()) k++;
        return k;
    }

    private static boolean loops(JaNeTranslator.Candidate c) {
        for (TranslationValidator.Issue i : c.issues) if (i.kind == TranslationValidator.Kind.REPETITION) return true;
        return false;
    }

    private JaNeTranslator.Candidate candidate(String label, String src, String tgt, String text, List<PlamoPrompt.Turn> history,
                                               List<Glossary.Term> terms, List<String> required) throws Exception {
        farAnswer = false;
        JaNeTranslator.Candidate c = asked(label, src, tgt, text, history, terms, required);
        return farAnswer ? secondLook(c, src, tgt, text, terms, required) : c;
    }

    /** The larger model's answer has a hard problem (a lost "not", a changed number): the phone's own model translates the
     *  sentence too, and its answer is taken only when it has fewer problems. */
    private JaNeTranslator.Candidate secondLook(JaNeTranslator.Candidate c, String src, String tgt, String text,
                                                List<Glossary.Term> terms, List<String> required) throws Exception {
        boolean ja = "ja".equals(src);
        String fixed = ja ? NegRequest.repair(text, c.output) : null;
        if (fixed != null) c = new JaNeTranslator.Candidate(c.label + "+neg-repair", c.input, fixed, c.backTranslation, c.score, JaNeTranslator.validate(text, fixed, required, tgt));
        boolean lost = ja && NegRequest.lost(text, c.output);
        if (c.hard() == 0 && !lost || skipRetry(c)) return c;
        java.util.function.Consumer<String> draft = activeDraft;
        boolean was = retrying;
        String why = slotWhy;
        activeDraft = null;
        retrying = true;
        slotWhy = "second";
        try {
            List<PlamoPrompt.Turn> ex = examples(src, text);
            JaNeTranslator.Candidate own = asked(retryLabel(ex.size(), 0) + "+own", src, tgt, text, ex, terms, required);
            boolean ownLost = ja && NegRequest.lost(text, own.output);
            return (lost != ownLost ? !ownLost && !own.output.trim().isEmpty() : JaNeTranslator.better(own, c)) ? own : c;
        } catch (java.io.IOException e) {
            if (String.valueOf(e.getMessage()).contains("cancel")) throw e;
            return c;
        } finally {
            activeDraft = draft;
            retrying = was;
            slotWhy = why;
        }
    }

    private JaNeTranslator.Candidate asked(String label, String src, String tgt, String text, List<PlamoPrompt.Turn> history,
                                           List<Glossary.Term> terms, List<String> required) throws Exception {
        String out = "ne".equals(tgt) ? CareRegister.fix(text, JaIdioms.neParticles(text, JaNeTranslator.finishNe(translatePieces(src, tgt, text, history, terms), text)))
                : JaNeTranslator.finishJa(translatePieces(src, tgt, text, history, terms), text);
        List<TranslationValidator.Issue> iss = JaNeTranslator.validate(text, out, required, tgt);
        return new JaNeTranslator.Candidate(label, text, out, null, Double.NaN, iss);
    }

    private String translatePieces(String src, String tgt, String text, List<PlamoPrompt.Turn> history, List<Glossary.Term> terms) throws Exception {
        if (text.length() <= MAX_PIECE_CHARS) return complete(src, tgt, text, history, terms);
        List<String> pieces = modelPieces(src, text);
        StringBuilder out = new StringBuilder();
        for (String piece : pieces) {
            String o = complete(src, tgt, piece, history, terms);
            // a piece the model left empty would silently drop that part of a long text: the candidate is empty
            // (rejected) instead, as JaNeTranslator.translateSegments does
            if (o == null || o.trim().isEmpty()) return "";
            if (out.length() > 0 && "ne".equals(tgt)) out.append(' ');
            out.append(o);
            if (activeDraft != null) { draftPrefix.setLength(0); draftPrefix.append(out).append("ne".equals(tgt) ? " " : ""); }
        }
        return out.toString();
    }

    static List<String> modelPieces(String src, String text) {
        return pieces("model_pieces", () -> capLength("ja".equals(src) ? JaSegmenter.split(text) : splitNepali(text)), text, src);
    }

    private static List<String> splitNepali(String text) {
        List<String> out = new ArrayList<>();
        for (String s : text.split("(?<=[।॥?!？！])")) if (!s.trim().isEmpty()) out.add(s.trim());
        return out;
    }

    /**
     * A sentence with no full stop can still be longer than MAX_PIECE_CHARS (a long spoken utterance): cut it
     * at the last comma or space before the limit, else at the limit, so no piece exceeds the context budget.
     */
    static List<String> capLength(List<String> pieces) {
        List<String> out = new ArrayList<>();
        for (String p : pieces) {
            String rest = p;
            while (rest.length() > MAX_PIECE_CHARS) {
                int cut = -1;
                for (int i = MAX_PIECE_CHARS; i > MAX_PIECE_CHARS / 2; i--) {
                    char c = rest.charAt(i - 1);
                    if ("、，,;；".indexOf(c) >= 0) { cut = i; break; }
                    if (cut < 0 && Character.isWhitespace(c)) cut = i;   //a space is the fallback; keep looking for a comma
                }
                if (cut < 0) cut = MAX_PIECE_CHARS;
                //never inside a syllable: not after a virama (्) nor before a vowel sign / nukta / nasal mark
                while (cut > 1 && (rest.charAt(cut - 1) == '\u094D' || Character.getType(rest.charAt(cut)) == Character.NON_SPACING_MARK
                        || Character.getType(rest.charAt(cut)) == Character.COMBINING_SPACING_MARK || Character.isLowSurrogate(rest.charAt(cut)))) cut--;
                String head = rest.substring(0, cut).trim();
                if (!head.isEmpty()) out.add(head);
                rest = rest.substring(cut).trim();
            }
            if (!rest.isEmpty()) out.add(rest);
        }
        return out;
    }

    /** directions translated in this conversation (warm-up reads only those: device magi.35, reading the unused
     *  ne -> ja slot took 2.5 s of CPU each time, beside the speech recognition) */
    private volatile boolean usedJaNe = false, usedNeJa = false;

    /**
     * per slot: how many turns of the conversation (from the first) the cache holds as its prompt's prefix, so that
     * warm-up reads only the turns after them. Device log (magi.50): warm-up read the whole history again after every
     * translation (85, 142, 200, 263, 333 tokens: 2.3 s of CPU by the fifth turn), because its first one-token step
     * cut the cache back to the first turn. Only a hint: the engine reuses whatever prefix matches in any case.
     */
    private volatile int cachedTurnsJaNe = 0, cachedTurnsNeJa = 0;

    private void setCachedTurns(String src, int n) { if ("ja".equals(src)) cachedTurnsJaNe = n; else cachedTurnsNeJa = n; }

    /** The number of conversation turns {@code history} is (0 when it is not the conversation's first turns). */
    private synchronized int conversationTurns(String src, List<PlamoPrompt.Turn> history) {
        if (history == null || history.isEmpty()) return 0;
        List<PlamoPrompt.Turn> h = history(src);
        //magi.212: the turns of the conversation the prompt starts with. The examples follow them (run()), so the list
        //was always longer than the conversation and this gave 0 on every turn: warmUp read the whole history again
        int n = 0;
        while (n < history.size() && n < h.size()
                && h.get(n).source.equals(history.get(n).source) && h.get(n).translation.equals(history.get(n).translation)) n++;
        return n;
    }

    /** High-accuracy mode: a larger model outside the phone is asked first. It gets the sentence as prepared here and
     *  the turns of the conversation (no examples; of the hints only those of SharedHints, which it looks up itself: the
     *  user's own words stay on the phone); null from it,
     *  or no remote at all (the default), and the phone's own model translates as before. The rules after a
     *  translation run on its answer as on the phone's own. */
    public interface Remote {
        String complete(String src, String tgt, String text, List<PlamoPrompt.Turn> conversation);
    }

    public static volatile Remote remote;

    /** set for one sentence on its own thread (Translator.throughRules): it stands in the place of the model, and what it
     *  has no answer for is not written by the phone's own */
    public static final ThreadLocal<Remote> only = new ThreadLocal<>();

    /** what the larger model has answered for the sentence being translated: it says the same again, so whatever is asked
     *  once more (a check found a problem) is asked of the phone's own model */
    private final java.util.Set<String> answeredFar = new java.util.HashSet<>();
    private boolean farAnswer;

    private String complete(String src, String tgt, String text, List<PlamoPrompt.Turn> history, List<Glossary.Term> terms) throws Exception {
        if ("ja".equals(src)) usedJaNe = true; else usedNeJa = true;
        Remote alone = only.get();
        if (alone != null) {
            String got = alone.complete(src, tgt, text, null);
            if (tape != null) tape.add(got == null ? "-" : "=" + got, "alone", src, tgt, text);
            if (got == null || got.trim().isEmpty()) throw new IllegalStateException("no answer");
            return PlamoPrompt.clean(Normalizer.normalize(got, Normalizer.Form.NFC));
        }
        Remote far = remote;
        if (far != null && !answeredFar.contains(text)) {
            String got = null;
            List<PlamoPrompt.Turn> turnsOf = history == null ? null : history.subList(0, conversationTurns(src, history));
            try {
                got = far.complete(src, tgt, text, turnsOf);
            } catch (RuntimeException ignored) {   //the mode never stops a translation
            }
            if (tape != null) tape.add(got == null ? "-" : "=" + got, "far", farFields(src, tgt, text, turnsOf));
            if (got != null && !got.trim().isEmpty()) {
                answeredFar.add(text);
                farAnswer = true;
                return PlamoPrompt.clean(Normalizer.normalize(got, Normalizer.Form.NFC));
            }
        }
        if (!retrying) setCachedTurns(src, conversationTurns(src, history));   // the prompt starts with these turns
        String prompt = PlamoPrompt.build(src, tgt, text, history, terms, polite);
        String begun = "";
        if (lead != null && text.equals(leadOf)) {
            begun = lead + " ";
            lead = null;
            prompt += begun;
        }
        java.util.function.Consumer<String> draft = activeDraft;
        String prefix = draftPrefix + begun;
        int slot = retrying ? SLOT_RETRY : "ja".equals(src) ? SLOT_JA_NE : SLOT_NE_JA;
        //magi.337: the times the Japanese says one phrase in a row, for the engine's loop guard (as the validator's REPETITION)
        int repeats = "ja".equals(src) ? nie.translator.rtranslator.jane.ir.Traps.jaRepeats(text) : 0;
        java.util.function.Consumer<String> parts = partsLog;
        if (parts != null) {
            //magi.428: the log line never stops a translation; the retry slot holds no conversation
            try {
                String line = partsLine(slot, history, slot == SLOT_RETRY ? retryTurns : conversationTurns(src, history), terms, text, prompt);
                parts.accept(slot == SLOT_RETRY ? line + " retrySlot=1 why=" + slotWhy : line);
            } catch (RuntimeException ignored) {
            }
        }
        int most = maxTokens(text, "ja".equals(tgt), tightJaCap);
        String[] taped = {String.valueOf(slot), prompt, String.valueOf(most), String.valueOf(repeats), draft == null ? "" : "=" + linesBefore + prefix};
        String out;
        try {
            out = model.complete(slot, prompt, most, draft == null ? null
                    : part -> draft.accept(prefix + PlamoPrompt.clean(Normalizer.normalize(part, Normalizer.Form.NFC))), repeats, PlamoPrompt.STOPS);
        } catch (Exception e) {
            if (tape != null) tape.add(RustPlamo.failed(e), "complete", taped);
            throw e;
        }
        if (tape != null) tape.add("=" + (out == null ? "" : out), "complete", taped);
        return PlamoPrompt.clean(Normalizer.normalize(begun + (out == null ? "" : out), Normalizer.Form.NFC));
    }

    /** magi.427 (prefill ~half of a translation, device 12-21): one line per call with the size of each prompt part
     *  (characters, no text), so the log tells the conversation (cacheable) from the examples, glossary and sentence
     *  (new every call). Set by the app to its log, null in tests. */
    public static volatile java.util.function.Consumer<String> partsLog;

    static String partsLine(int slot, List<PlamoPrompt.Turn> history, int conversation, List<Glossary.Term> terms, String text, String prompt) {
        int n = history == null ? 0 : history.size();
        int conv = Math.max(0, Math.min(conversation, n));
        int convChars = 0, exChars = 0;
        for (int i = 0; i < n; i++) {
            PlamoPrompt.Turn t = history.get(i);
            int c = t == null ? 0 : len(t.source) + len(t.translation);   //magi.428: null-safe
            if (i < conv) convChars += c; else exChars += c;
        }
        int termChars = 0;
        if (terms != null) for (Glossary.Term g : terms) if (g != null) termChars += len(g.source) + len(g.target);
        return "parts slot=" + slot + " conversation=" + conv + "/" + convChars + "c examples=" + (n - conv) + "/" + exChars
                + "c glossary=" + (terms == null ? 0 : terms.size()) + "/" + termChars + "c input=" + (text == null ? 0 : text.length())
                + "c prompt=" + (prompt == null ? 0 : prompt.length()) + "c";
    }

    private static int len(String s) { return s == null ? 0 : s.length(); }

    /** generous for Nepali written from short Japanese (more tokens per meaning); bounds a looping output */
    static int maxTokens(String text) { return Math.min(512, 48 + 3 * text.length()); }

    /**
     * magi.351: into Japanese the output is short. Estimated with PLaMo's vocabulary on train.jsonl (3,224 ne->ja) and
     * 110 vi->ja pairs: at most 1.00 token per source character and 40 tokens in all, so 48 + 1 per character cuts none
     * and stops a loop at a third of the old cap. With {@code tight} off (the default) the old cap.
     */
    public static int maxTokens(String text, boolean intoJapanese, boolean tight) {
        //a cell of a record (times, figures, medicines) takes more tokens per character than speech: 48 characters met the
        //cap of 192 and were cut off (photo, magi.606). Loops are stopped by PlamoEngine.loopCut.
        if (!intoJapanese) return Math.min(512, 48 + 5 * (text == null ? 0 : text.length()));
        if (!tight) return maxTokens(text);
        return Math.min(512, 48 + (text == null ? 0 : text.length()));
    }

    // ---------------- conversation history ----------------

    /**
     * Reads the conversation so far into the model's cache, in both directions, so that the next translation only
     * reads its examples, glossary and sentence. Device log (magi.30, 2026-12-02): the second turn's prompt (129
     * tokens) reused 6 and took 2.0 s of a 5.1 s translation, because the turn just translated was not in the cached
     * prefix yet. Meant for the idle time after a translation (the speaker is talking); a one-token completion.
     */
    public void warmUp() throws Exception { warmUp(() -> false); }

    /** device log magi.581 (12-28, a talk of long sentences): 37 of 48 translations skipped the conversation as busy
     *  (retry slot) while each warm-up still read it into the direction's slot, 1.0-1.6 s that nothing used and that
     *  ran beside the recognition. After this many translations in a row without the conversation, a direction is
     *  not warmed until one uses it again. */
    static final int UNUSED_BEFORE_NO_WARM = 2;
    private volatile int unusedJaNe, unusedNeJa;

    private void noteHistoryUse(boolean fromJa, boolean skipped) {
        if (fromJa) unusedJaNe = skipped ? unusedJaNe + 1 : 0; else unusedNeJa = skipped ? unusedNeJa + 1 : 0;
    }

    private boolean warmsJaNe() { return usedJaNe && !nanoHandlesJaNe && unusedJaNe < UNUSED_BEFORE_NO_WARM && !(coldNoHistory && sinceJaNe >= OTHER_WAY_MAX); }
    private boolean warmsNeJa() { return usedNeJa && unusedNeJa < UNUSED_BEFORE_NO_WARM && !(coldNoHistory && sinceNeJa >= OTHER_WAY_MAX); }

    /** for the log: the directions the next warm-up leaves out and their count of translations without the
     *  conversation (numbers only), null when none */
    public String warmSkips() {
        int a = unusedJaNe, b = unusedNeJa;
        boolean ja = usedJaNe && !nanoHandlesJaNe && a >= UNUSED_BEFORE_NO_WARM, ne = usedNeJa && b >= UNUSED_BEFORE_NO_WARM;
        if (!ja && !ne) return null;
        return (ja ? "ja-ne unused=" + a : "") + (ja && ne ? " " : "") + (ne ? "ne-ja unused=" + b : "");
    }

    /**
     * Reads the fixed start of the ja->ne prompt (no history): pages the weights in and builds the cache's first
     * tokens, so the first translation after the app starts does not pay for a cold model (device magi.86: 5.4 s,
     * of which 2.3 s for a 41-token prompt). For the idle time after the model is opened.
     */
    public void warmHeader() throws Exception {
        model.complete(SLOT_JA_NE, PlamoPrompt.prefix("ja", "ne", new ArrayList<>()), 1, PlamoPrompt.STOPS);
    }

    /**
     * As {@link #warmUp()}, one turn at a time (each step reuses the one before), stopping as soon as {@code stop}
     * says a translation is waiting: read in one go it took 4-8 s (device magi.35) and a new translation waited
     * behind it.
     */
    public void warmUp(java.util.function.BooleanSupplier stop) throws Exception {
        if (RustPlamo.on && (MagiText.mode() == MagiText.ON || MagiText.mode() == MagiText.ON_COMPARE)) {
            Asked asked = new Asked(stop);
            List<String> fields;
            List<String[]> before;
            long started;
            synchronized (this) { fields = rustFields(false); before = new ArrayList<>(turns); started = conversation; }
            fields.addAll(Arrays.asList("warm", ""));
            RustPlamo.Done done = RustPlamo.run(asked, fields);
            if (done != null) {
                take(done.conversation, started, before);
                if (asked.thrown != null) throw asked.thrown;
                return;
            }
        }
        List<PlamoPrompt.Turn> ja, ne;
        synchronized (this) { ja = history("ja"); ne = history("ne"); }   //magi.212: one snapshot (a turn added between made ne shorter: subList threw)
        if (historyTurns == 0 || ja.isEmpty()) return;
        if (readAhead) {
            if (warmsJaNe() && !stop.getAsBoolean()
                    && !model.readAhead(SLOT_JA_NE, PlamoPrompt.prefix("ja", "ne", ja), stop)) readAhead = false;   //not this library: as before
            if (readAhead && warmsNeJa() && !stop.getAsBoolean()) model.readAhead(SLOT_NE_JA, PlamoPrompt.prefix("ne", "ja", ne), stop);
            if (readAhead) return;
        }
        // each slot from the first turn its cache does not hold yet (a one-token step cuts the cache back to its
        // prompt, so stepping again from the first turn read the whole history every time)
        for (int k = 1; k <= ja.size(); k++) {
            if (warmsJaNe() && k > cachedTurnsJaNe) {
                if (stop.getAsBoolean()) return;
                model.complete(SLOT_JA_NE, PlamoPrompt.prefix("ja", "ne", ja.subList(0, k)), 1, PlamoPrompt.STOPS);
                cachedTurnsJaNe = k;
            }
            if (warmsNeJa() && k > cachedTurnsNeJa) {
                if (stop.getAsBoolean()) return;
                model.complete(SLOT_NE_JA, PlamoPrompt.prefix("ne", "ja", ne.subList(0, k)), 1, PlamoPrompt.STOPS);
                cachedTurnsNeJa = k;
            }
        }
    }

    /** magi.348: the conversation's last turn when this translation has it only (else empty) */
    private synchronized List<PlamoPrompt.Turn> lastTurn(String src) {
        //magi.349 (desk check): a turn marked for review is not remembered, so the last turn kept can be an older
        //talk: only one said just before
        if (!lastTurnOnly || !recentTurn(now(), lastTurnAt)) return Collections.emptyList();
        List<PlamoPrompt.Turn> h = history(src);
        return h.isEmpty() ? Collections.<PlamoPrompt.Turn>emptyList() : Collections.singletonList(h.get(h.size() - 1));
    }

    private synchronized List<PlamoPrompt.Turn> history(String src) {
        List<PlamoPrompt.Turn> h = new ArrayList<>();
        for (String[] t : turns) h.add("ja".equals(src) ? new PlamoPrompt.Turn(t[0], t[1]) : new PlamoPrompt.Turn(t[1], t[0]));
        return h;
    }

    /**
     * A ja -> ne turn translated elsewhere (Gemini Nano, setting nanoJaNe) joins the history, so the reply that
     * PLaMo translates next sees what was said, and a question is known as the question (desk review magi.155)
     */
    public synchronized void addTurnJaNe(String ja, String ne) {
        if (historyTurns == 0 || ja == null || ne == null || ja.isEmpty() || ne.isEmpty()) return;
        long kept = conversationAtStart;   //magi.212: restored (a translation's own clear check was overwritten here)
        conversationAtStart = conversation;
        remember(ja, ne, new JaNeTranslator.Result(ne, Collections.emptyList(), Collections.emptyList()));
        conversationAtStart = kept;
        lastQuestionJa = isQuestionJa(ja) ? ja : null;
    }

    private synchronized JaNeTranslator.Result remember(String ja, String ne, JaNeTranslator.Result r) {
        // a translation marked for review is not fed back: a wrong rendering would steer the next turns
        if (apart || inLines || historyTurns == 0 || r.needsReview() || ja.isEmpty() || ne.isEmpty() || conversationAtStart != conversation) return r;
        if (fragmentJa(ja)) return r;   //magi.319: a cut piece is not kept as context
        turns.add(new String[]{ja, ne});
        lastTurnAt = now();
        cutHistoryIfOver();
        return r;
    }

    /** over its turns or characters, the history is cut back to the last historyTurns turns (and characters). Locked */
    private void cutHistoryIfOver() {
        int chars = 0;
        for (String[] t : turns) chars += t[0].length() + t[1].length();
        if (turns.size() > historyMaxTurns || chars > historyMaxChars) {
            cachedTurnsJaNe = 0; cachedTurnsNeJa = 0;   // the turns move: no cached prefix holds them
            while (turns.size() > historyTurns) turns.remove(0);
            chars = 0;
            for (String[] t : turns) chars += t[0].length() + t[1].length();
            while (!turns.isEmpty() && chars > historyMaxChars) { String[] t = turns.remove(0); chars -= t[0].length() + t[1].length(); }
        }
    }
}
