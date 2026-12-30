package nie.translator.rtranslator.tools;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * magi.414: one log line per utterance, written when its row is final or it is discarded. Numbers and codes only (no
 * recognised or translated text is ever put in a line; the texts are held in memory only to find the utterance a
 * translation belongs to, and dropped with it).
 *
 * <pre>u=17 pair=ja-vi base=voice row=35 text=- end=2140 asr=3310 asr_engine=parakeet draft=3650 final=4480 end_to_final=2340 withdrawn=0 outcome=ok</pre>
 *
 * Every time is in milliseconds from the base (the voice start, or the first stage known when the voice start is
 * not); a stage that did not happen is "-", never 0. The fields are explained in docs/spec_v2/21_device_log_review_v2_5.md §127.
 *
 * Plain Java (no Android), every method synchronized: the recorder, recogniser and main threads call it. Memory is
 * bounded: at most {@link #MAX_ENTRIES} utterances are followed, and one that never finishes is written as
 * discarded:timeout by the next call after its time ran out.
 *
 * The recogniser tells each answer with the number its audio was handed on with (issue 445, 1-3). An answer without a
 * number is taken for the oldest audio not answered yet.
 */
public final class UtteranceTimeline {
    public static final int MAX_ENTRIES = 32;
    /** a voice that started and was never handed on or ended */
    static final long OPEN_MAX_MS = 120_000;
    /** handed to the recogniser, no answer (the recogniser's queue can be a minute behind) */
    static final long AWAITING_MAX_MS = 180_000;
    /** recognised and not translated: longer than a held part waits (15 s) for the part it joins */
    static final long RECOGNISED_MAX_MS = 30_000;
    /** in translation, no final result (a cancelled translation delivers nothing) */
    static final long TRANSLATING_MAX_MS = 300_000;

    /** answers still expected (finished utterances included, see Entry.done) */
    static final int MAX_AWAITING = 64;
    private static final int OPEN = 0, AWAITING = 1, RECOGNISED = 2, TRANSLATING = 3;
    private static final long NONE = Long.MIN_VALUE;

    private static final class Entry {
        final int id;
        int state;
        long voice = NONE, row = NONE, text = NONE, end = NONE, asr = NONE, draft = NONE, fin = NONE;
        long changed;
        String engine = "-", pair = "-";
        boolean withdrawn;
        boolean done;   //written already; kept in the answer queue so later answers still meet their own audio
        boolean stopped;   //dropped by reset/resetAll: the recogniser still answers the part it was running then
        String[] texts = new String[0];
        Entry(int id, int state, long now) { this.id = id; this.state = state; this.changed = now; }
    }

    private final Consumer<String> sink;
    private final List<Entry> entries = new ArrayList<>();
    private final ArrayDeque<Entry> awaiting = new ArrayDeque<>();
    private Entry open;
    private int nextId = 1;

    /** @param sink gets each finished line (the service logs it under the tag "timeline") */
    public UtteranceTimeline(Consumer<String> sink) { this.sink = sink; }

    /** voice started (recorder thread). A voice already open is kept. @return the utterance's id */
    public synchronized int voiceStart(long now) {
        sweep(now);
        if (open != null) return open.id;
        open = add(OPEN, now);
        open.voice = now;
        return open.id;
    }

    /** the listening row of the open utterance is on its way to the screen (first time only) */
    public synchronized void rowShown(long now) {
        if (open != null && open.row == NONE) open.row = now;
    }

    /** provisional recognised text was put in the open utterance's row (first time only) */
    public synchronized void provisionalText(long now) {
        if (open != null && open.text == NONE) open.text = now;
    }

    /** the end of speech was decided and the audio handed to the recogniser, which answers in the order handed */
    public synchronized int handedToRecogniser(long now) {
        sweep(now);
        Entry e = open != null ? open : add(OPEN, now);
        open = null;
        e.end = now;
        e.state = AWAITING;
        e.changed = now;
        awaiting.addLast(e);
        while (awaiting.size() > MAX_AWAITING) awaiting.pollFirst();
        FlowShadow.handed(e.id);
        return e.id;
    }

    /** one more part of a recording already handed on (cut where another person speaks): an utterance of its own; a
     *  voice that has started meanwhile is not touched */
    public synchronized int handedPart(long now) {
        Entry spoken = open;
        open = null;
        int id = handedToRecogniser(now);
        open = spoken;
        return id;
    }

    /** the same for the next part of the recording {@code after}: its answer comes right after that one's, before the
     *  answers for what was handed on while the recording was looked at (setting speakerSplit takes seconds) */
    public synchronized int handedPart(long now, int after) {
        int id = handedPart(now);
        Entry part = awaiting.peekLast();
        if (part == null || part.id != id) return id;
        List<Entry> order = new ArrayList<>(awaiting);
        order.remove(order.size() - 1);
        for (int i = 0; i < order.size(); i++) if (order.get(i).id == after) {
            order.add(i + 1, part);
            awaiting.clear();
            awaiting.addAll(order);
            break;
        }
        return id;
    }

    /** the voice ended with nothing handed on (dropped recording, silence after the last part, cancelled) */
    public synchronized void voiceDiscarded(long now, String reason) {
        if (open == null) return;
        Entry e = open;
        open = null;
        finish(e, now, "discarded:" + reason);
    }

    /**
     * The recogniser answered.
     * @param utterance the number the audio was handed on with; 0: not told, the oldest audio not answered yet
     * @param texts the texts that may be translated (no empty or meta text); none: nothing was recognised
     * @return the utterance's id, 0 when nothing of it goes on
     */
    public synchronized int recognised(long now, int utterance, String engine, String... texts) {
        sweep(now);
        Entry e = answered(utterance);
        if (e != null) FlowShadow.matched(e.id);
        //an answer for a part dropped by a stop is expected (the running part is not interrupted): counted apart
        if (e != null && e.done) FlowShadow.ended(e.id, e.stopped ? "answer_after_stop" : "answer_after_end");
        if (e == null || e.done) return 0;   //done: dropped meanwhile (cancelled, timed out), its answer is nothing
        e.asr = now;
        e.engine = engine == null || engine.isEmpty() ? "-" : engine;
        List<String> kept = new ArrayList<>();
        if (texts != null) for (String t : texts) if (!squash(t).isEmpty()) kept.add(squash(t));
        if (kept.isEmpty()) { finish(e, now, "discarded:empty"); return 0; }
        e.texts = kept.toArray(new String[0]);
        e.state = RECOGNISED;
        e.changed = now;
        return e.id;
    }

    /** the audio this answer is for, no longer awaited; null when none is (answered before, or timed out) */
    private Entry answered(int utterance) {
        if (utterance == 0) return awaiting.pollFirst();
        for (Entry e : awaiting) if (e.id == utterance) { awaiting.remove(e); return e; }
        return null;
    }

    /** the utterance of the voice going on now, 0: nobody speaks */
    public synchronized int openId() { return open == null ? 0 : open.id; }

    /** the recogniser answered with an error (as {@link #recognised}) */
    public synchronized void recognitionFailed(long now, int utterance) {
        Entry e = answered(utterance);
        if (e != null && !e.done) { e.asr = now; finish(e, now, "discarded:asr_error"); }
    }

    /** a recognised text is not translated (reason: a code, e.g. bare_ending, language, unsure) */
    public synchronized void notTranslated(String text, long now, String reason) {
        //every utterance the text was made of (a held part and the part joined to it are dropped together)
        String t = squash(text);
        for (Entry e : matching(t)) finish(e, now, "discarded:" + reason);
    }

    /**
     * A text goes to translation: the utterance it was recognised from (the others a joined sentence was made of are
     * written as outcome=joined), or a new one when none is known (a later piece of a long part, typed text).
     * @return the id for {@link #draftShown}, {@link #translated} and {@link #translationFailed}
     */
    public synchronized int translationStarts(String text, String pair, long now) {
        sweep(now);
        String t = squash(text);
        Entry first = null;
        for (Entry e : matching(t)) {
            if (first == null) first = e;
            else {
                //end_to_final counts from the last part's end: the speaker went on until then (device magi.642: 3 s too much)
                if (e.end > first.end) first.end = e.end;
                if (e.asr > first.asr) first.asr = e.asr;
                finish(e, now, "joined");
            }
        }
        if (first == null) first = add(TRANSLATING, now);
        first.state = TRANSLATING;
        first.changed = now;
        first.pair = pair == null || pair.isEmpty() ? "-" : pair;
        first.texts = new String[0];
        return first.id;
    }

    /** a translation draft reached the screen's listener (first time only) */
    public synchronized void draftShown(int id, long now) {
        Entry e = byId(id);
        if (e != null && e.draft == NONE) e.draft = now;
    }

    /** a draft was taken back (its answer was rejected and another engine translates) */
    public synchronized void draftWithdrawn(int id) {
        Entry e = byId(id);
        if (e != null) e.withdrawn = true;
    }

    /** the final translation: outcome ok, fallback (another engine than the first one tried) or discarded:empty_translation */
    public synchronized void translated(int id, long now, boolean empty, boolean fallback) {
        Entry e = byId(id);
        if (e == null) return;
        e.fin = now;
        finish(e, now, empty ? "discarded:empty_translation" : fallback ? "fallback" : "ok");
    }

    public synchronized void translationFailed(int id, long now) {
        Entry e = byId(id);
        if (e != null) finish(e, now, "discarded:translation_failed");
    }

    /** everything not yet translating is dropped (recording cancelled, service stopped): each is written. The
     *  recogniser still answers what it was handed (empty, in order), so the answer queue is kept */
    public synchronized void reset(long now, String reason) {
        if (open != null) { Entry e = open; open = null; finish(e, now, "discarded:" + reason); }
        for (Entry e : awaiting) if (!e.done) e.stopped = true;
        for (Entry e : new ArrayList<>(entries)) if (e.state != TRANSLATING) finish(e, now, "discarded:" + reason);
    }

    /** the service stops: as {@link #reset}, and what is in translation is written too (a cancelled translation
     *  delivers neither a result nor a failure, and nothing calls this object afterwards) */
    public synchronized void resetAll(long now, String reason) {
        if (open != null) { Entry e = open; open = null; finish(e, now, "discarded:" + reason); }
        for (Entry e : new ArrayList<>(entries)) finish(e, now, "discarded:" + reason);
        awaiting.clear();
    }

    /** utterances followed now (tests, bounded memory) */
    public synchronized int size() { return entries.size(); }

    // ---- internals (under the lock) ----

    private Entry add(int state, long now) {
        while (entries.size() >= MAX_ENTRIES) finish(entries.get(0), now, "discarded:overflow");
        Entry e = new Entry(nextId++, state, now);
        if (nextId == Integer.MAX_VALUE) nextId = 1;
        entries.add(e);
        return e;
    }

    private Entry byId(int id) {
        for (Entry e : entries) if (e.id == id) return e;
        return null;
    }

    /**
     * The recognised utterances a text stands for: the newest one with exactly that text when there is one (so 「はい」
     * never takes 「はい、わかりました」 recognised before it, magi.419), else every one that matches by containment.
     */
    private List<Entry> matching(String t) {
        List<Entry> found = new ArrayList<>();
        if (t.isEmpty()) return found;
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry e = entries.get(i);
            if (e.state != RECOGNISED) continue;
            for (String p : e.texts) if (t.equals(p)) {
                found.add(e);
                //a short part held before it and joined in front (the lead-in heard it again, so the text is this part's)
                for (int k = 0; k < i; k++) {
                    Entry h = entries.get(k);
                    if (h.state != RECOGNISED) continue;
                    for (String q : h.texts) if (heldStart(t, q)) { found.add(h); break; }
                }
                return found;
            }
        }
        for (Entry e : entries) if (e.state == RECOGNISED && matches(e, t)) found.add(e);
        return found;
    }

    /** the same text, the text a joined sentence contains, the text a piece was cut from, or a part whose start ends
     *  the text: a sentence held at the cap joined to the first sentence of the next part (device magi.581 12-28: 10
     *  of 60 utterances of a news talk written discarded:not_translated, their translation under a new id) */
    private static boolean matches(Entry e, String t) {
        if (t.isEmpty()) return false;
        for (String p : e.texts) if (t.equals(p) || t.contains(p) || p.contains(t) || joinedStart(t, p) || heldStart(t, p)) return true;
        return false;
    }

    /** a short held part (「お茶を。」) that starts the text it was joined into (「お茶を飲みたいです。」): the recogniser's
     *  mark at its end is off in the joined text (device magi.624 12-29: written discarded:not_translated 30 s later) */
    private static boolean heldStart(String t, String p) {
        String bare = p.replaceAll("[。．.！？!?、,，\\s]+$", "");
        return bare.length() >= 2 && t.length() > bare.length() && t.startsWith(bare);
    }

    /** characters of the start of a part, at least, to take a text ending with them for that part's piece */
    static final int JOINED_START_MIN = 6;

    private static boolean joinedStart(String t, String p) {
        for (int n = Math.min(t.length() - 1, p.length() - 1); n >= JOINED_START_MIN; n--)
            if (t.regionMatches(t.length() - n, p, 0, n)) return true;
        return false;
    }

    private void sweep(long now) {
        for (Entry e : new ArrayList<>(entries)) {
            long max = e.state == OPEN ? OPEN_MAX_MS : e.state == AWAITING ? AWAITING_MAX_MS
                    : e.state == RECOGNISED ? RECOGNISED_MAX_MS : TRANSLATING_MAX_MS;
            if (now - e.changed <= max) continue;
            //no answer in time: it is taken for lost, and leaves the answer queue so the answers after it meet their
            //own audio again (until then each answer was counted for the recording before its own)
            if (e.state == AWAITING) awaiting.remove(e);
            finish(e, now, e.state == RECOGNISED ? "discarded:not_translated" : "discarded:timeout");
        }
    }

    private void finish(Entry e, long now, String outcome) {
        FlowShadow.ended(e.id, outcome);
        entries.remove(e);
        e.done = true;
        if (open == e) open = null;
        e.texts = new String[0];
        if (sink != null) sink.accept(line(e, outcome, now));
    }

    private static String squash(String s) {
        return s == null ? "" : s.replaceAll("[\\s、。,.!?！？「」]", "");
    }

    /** {@code written}: ms from the base to this line, so the log's own time minus it is when the utterance began; lines
     *  come in the order utterances end, which is not the order they were said (a short noise ends before the
     *  sentence being translated beside it) */
    private static String line(Entry e, String outcome, long now) {
        long base = e.voice != NONE ? e.voice : e.end != NONE ? e.end : e.asr != NONE ? e.asr : e.changed;
        String baseName = e.voice != NONE ? "voice" : e.end != NONE ? "end" : e.asr != NONE ? "asr" : "translation";
        StringBuilder b = new StringBuilder();
        b.append("u=").append(e.id).append(" pair=").append(e.pair).append(" base=").append(baseName);
        b.append(" row=").append(ms(e.row, base)).append(" text=").append(ms(e.text, base));
        b.append(" end=").append(ms(e.end, base)).append(" asr=").append(ms(e.asr, base)).append(" asr_engine=").append(e.engine);
        b.append(" draft=").append(ms(e.draft, base)).append(" final=").append(ms(e.fin, base));
        b.append(" end_to_final=").append(e.end != NONE && e.fin != NONE ? String.valueOf(e.fin - e.end) : "-");
        b.append(" withdrawn=").append(e.withdrawn ? 1 : 0).append(" outcome=").append(outcome);
        b.append(" written=").append(Math.max(0, now - base));
        return b.toString();
    }

    private static String ms(long at, long base) {
        return at == NONE ? "-" : String.valueOf(Math.max(0, at - base));
    }
}
