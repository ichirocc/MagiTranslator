package nie.translator.rtranslator.tools;

/**
 * magi.414 (setting instantRow): the state of the one "listening" row shown from the start of a voice until the
 * recognised sentence takes the row over (the early bubble uses the row's ID, so it is the same row) or nothing comes
 * of the voice and the row is taken away.
 *
 * A stuck row is the risk, so the row is not counted in and out by events alone. It is made at two moments only (a
 * voice starts; a row was taken over while more speech is on its way) and it is kept only while something is still
 * expected: a voice going on, a recording not yet answered by the recogniser, or an answer on its way to translation
 * (a short grace). {@link #tick} drops it as soon as nothing is expected, and each of the three has a time limit of
 * its own, so a lost callback cannot keep the row. Each recording handed to the recogniser ages on its own: one
 * that is never answered stops counting {@link #PENDING_MAX_MS} after it was handed over, however much is said
 * after it (until then a listening row can stand between utterances).
 *
 * Plain Java (no Android), every method synchronized. The counters ({@link #handed}, {@link #answered}) are called
 * on the recorder's and recogniser's threads at the moment it happens (not posted: a tick between the end of the
 * recording and a posted count took the row away); everything that changes the screen is called on the main thread.
 * Every such method returns what the screen must do: {@link Change#remove} (an ID, 0: nothing) first, then
 * {@link Change#show} (0: nothing; with {@link Change#again} the row is there already and is set back to the
 * listening state).
 */
public final class InstantRow {
    /** an answer of the recogniser reaches translation (language detection in between) within this, or the row goes */
    public static final long GRACE_MS = 2_000;
    /** a voice that never ended (the recorder cuts a part well before this) */
    public static final long VOICE_MAX_MS = 60_000;
    /** a voice just started is not ended by {@link #tick} reading the recorder */
    public static final long VOICE_SETTLE_MS = 300;
    /** a recording handed to the recogniser and not answered counts for this long */
    public static final long PENDING_MAX_MS = 120_000;

    public static final class Change {
        public final long remove, show;
        /** show is a row on screen already: its text heard ahead is another utterance's now, back to "listening" */
        public final boolean again;
        Change(long remove, long show) { this(remove, show, false); }
        Change(long remove, long show, boolean again) { this.remove = remove; this.show = show; this.again = again; }
        public boolean none() { return remove == 0 && show == 0; }
    }

    private static final Change NONE = new Change(0, 0);

    /** IDs of rows: negative, counting down (the caller's counter, shared with the early bubbles) */
    public interface Ids { long next(); }

    private final Ids ids;
    private long id;            //0: no row
    private boolean text;       //the row shows provisional text
    private boolean voice;
    private long voiceSince;
    /** when each recording not yet answered was handed to the recogniser, oldest first */
    private final java.util.ArrayDeque<Long> pending = new java.util.ArrayDeque<>();
    private static final int PENDING_MAX = 64;
    private int resolving;      //answered, not yet at translation or dropped
    private long graceUntil;

    public InstantRow(Ids ids) { this.ids = ids; }

    /** the number of the next row, taken before it is known whether there will be one: 0, taken anew */
    private long spare;
    private long spareId() { return spare != 0 ? spare : (spare = ids.next()); }

    // ---- setting rustFlow: the same in Rust (RustTwin), whose answers are used; the numbers are flow::row's calls
    private RustTwin twin;
    /** what the row is after the last call */
    private long rowId;
    private boolean rowText;

    /** from now on, in its first state only */
    public synchronized void withRust(boolean on) {
        if (twin != null) twin.close();
        twin = on ? RustTwin.create(RustTwin.ROW) : null;
    }

    /** the answer besides a Change */
    private long said;

    private Change settled(int what, long now, long arg, Change c, long answer) {
        long[] r = {c.remove, c.show, c.again ? 1 : 0, answer, id, text ? 1 : 0, 0, 0};
        if (twin != null) r = twin.ask(what, now, arg, 0, 0, r);
        said = r[3];
        rowId = r[4];
        rowText = r[5] != 0;
        if (rowId == spare || id == spare) spare = 0;
        return r[0] == 0 && r[1] == 0 ? NONE : new Change(r[0], r[1], r[2] != 0);
    }

    public synchronized long id() { return rowId; }

    public synchronized boolean showsText() { return rowText; }

    /** a voice started: the row is made unless there is one */
    public synchronized Change voiceStarted(long now) {
        long number = spareId();
        return settled(0, now, number, inVoiceStarted(now), 0);
    }

    private Change inVoiceStarted(long now) {
        voice = true;
        voiceSince = now;
        if (id != 0) return NONE;
        id = spareId();
        text = false;
        return new Change(0, id);
    }

    /** the voice ended (handed on or not) */
    public synchronized Change voiceEnded(long now) {
        return settled(1, now, 0, inVoiceEnded(now), 0);
    }

    private Change inVoiceEnded(long now) {
        voice = false;
        return settle(now);
    }

    /** a recording was handed to the recogniser */
    public synchronized void handed(long now) {
        inHanded(now);
        settled(2, now, 0, NONE, 0);
    }

    private void inHanded(long now) {
        expire(now);
        pending.addLast(now);
        while (pending.size() > PENDING_MAX) pending.pollFirst();
    }

    /** the recogniser answered a recording: its result is on its way to translation, or to nothing */
    public synchronized void answered(long now) {
        inAnswered(now);
        settled(3, now, 0, NONE, 0);
    }

    private void inAnswered(long now) {
        //the newest goes: it is not known which recording an answer is for when one was lost, and this way the lost
        //one keeps its own (old) time and runs out, instead of every later recording renewing it
        pending.pollLast();
        resolving++;
        graceUntil = now + GRACE_MS;
    }

    /** an answer came to nothing (noise, an unsure row, a held part...): the row goes unless more is expected */
    public synchronized Change dropped(long now) {
        return settled(4, now, 0, inDropped(now), 0);
    }

    private Change inDropped(long now) {
        if (resolving > 0) resolving--;
        Change c = settle(now);
        if (!c.none() || id == 0 || !text) return c;
        //the row stays for the speech after it, and the text heard ahead in it was of the answer just dropped
        text = false;
        return new Change(0, id, true);
    }

    /**
     * A recognised sentence gets its bubble now.
     * @return the row's ID for the bubble to use (0: there is no row, the bubble takes an ID of its own). The row is
     *         the bubble's from here on; call {@link #afterTakeOver} next.
     */
    public synchronized long takeOver(long now) {
        long taken = inTakeOver(now);
        settled(5, now, 0, NONE, taken);
        return said;
    }

    private long inTakeOver(long now) {
        if (resolving > 0) resolving--;
        long taken = id;
        id = 0;
        text = false;
        return taken;
    }

    /** after {@link #takeOver}: a new row when more speech is on its way (a voice going on, a recording not answered) */
    public synchronized Change afterTakeOver(long now) {
        long number = spareId();
        return settled(6, now, number, inAfterTakeOver(now), 0);
    }

    private Change inAfterTakeOver(long now) {
        expire(now);
        if (id != 0 || !(voice || !pending.isEmpty())) return NONE;
        id = spareId();
        text = false;
        return new Change(0, id);
    }

    /**
     * Provisional text for the row: only for the voice going on with nothing else under way (otherwise the row
     * stands for an earlier recording too and its text would be another utterance's).
     * @return whether the row may show it
     */
    public synchronized boolean provisionalText(long now) {
        boolean yes = inProvisionalText(now);
        settled(7, now, 0, NONE, yes ? 1 : 0);
        return said != 0;
    }

    private boolean inProvisionalText(long now) {
        if (id == 0 || !voice || !pending.isEmpty() || resolving > 0) return false;
        text = true;
        return true;
    }

    /** nothing is expected any more (recording cancelled, languages changed, service stopped) */
    public synchronized Change reset() {
        return settled(8, 0, 0, inReset(), 0);
    }

    private Change inReset() {
        voice = false;
        pending.clear();
        resolving = 0;
        graceUntil = 0;
        return removeRow();
    }

    /** the row alone is taken away; what is expected stays counted (the languages changed: its side may be wrong) */
    public synchronized Change removeOnly() {
        return settled(9, 0, 0, inRemoveOnly(), 0);
    }

    private Change inRemoveOnly() {
        return removeRow();
    }

    /** called regularly while there is a row: the limits, then {@link #settle} */
    public synchronized Change tick(long now, boolean recorderHearsVoice) {
        return settled(10, now, recorderHearsVoice ? 1 : 0, inTick(now, recorderHearsVoice), 0);
    }

    private Change inTick(long now, boolean recorderHearsVoice) {
        //the recorder dropped the voice without saying so. A voice that just started is kept: the recorder's own
        //state is read on another thread and may be a moment behind the start
        if (voice && !recorderHearsVoice && now - voiceSince > VOICE_SETTLE_MS) voice = false;
        return settle(now);
    }

    public synchronized boolean expected(long now) {
        boolean yes = inExpected(now);
        settled(11, now, 0, NONE, yes ? 1 : 0);
        return said != 0;
    }

    private boolean inExpected(long now) {
        expire(now);
        return voice || !pending.isEmpty() || (resolving > 0 && now < graceUntil);
    }

    private void expire(long now) {
        if (voice && now - voiceSince > VOICE_MAX_MS) voice = false;
        while (!pending.isEmpty() && now - pending.peekFirst() > PENDING_MAX_MS) pending.pollFirst();
        if (resolving > 0 && now >= graceUntil) resolving = 0;
    }

    private Change settle(long now) {
        expire(now);
        if (id == 0 || voice || !pending.isEmpty() || resolving > 0) return NONE;
        return removeRow();
    }

    private Change removeRow() {
        if (id == 0) return NONE;
        long gone = id;
        id = 0;
        text = false;
        return new Change(gone, 0);
    }
}
