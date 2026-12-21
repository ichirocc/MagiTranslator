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
 * its own, so a lost callback cannot keep the row.
 *
 * Plain Java (no Android). The service calls it on the main thread; the methods are synchronized all the same.
 * Every method returns what the screen must do: {@link Change#remove} (an ID, 0: nothing) first, then
 * {@link Change#show} (0: nothing).
 */
public final class InstantRow {
    /** an answer of the recogniser reaches translation (language detection in between) within this, or the row goes */
    public static final long GRACE_MS = 2_000;
    /** a voice that never ended (the recorder cuts a part well before this) */
    public static final long VOICE_MAX_MS = 60_000;
    /** recordings handed to the recogniser with no answer and no other progress for this long */
    public static final long PENDING_MAX_MS = 120_000;

    public static final class Change {
        public final long remove, show;
        Change(long remove, long show) { this.remove = remove; this.show = show; }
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
    private int pending;        //handed to the recogniser, not answered
    private long pendingChanged;
    private int resolving;      //answered, not yet at translation or dropped
    private long graceUntil;

    public InstantRow(Ids ids) { this.ids = ids; }

    public synchronized long id() { return id; }

    public synchronized boolean showsText() { return text; }

    /** a voice started: the row is made unless there is one */
    public synchronized Change voiceStarted(long now) {
        voice = true;
        voiceSince = now;
        if (id != 0) return NONE;
        id = ids.next();
        text = false;
        return new Change(0, id);
    }

    /** the voice ended (handed on or not) */
    public synchronized Change voiceEnded(long now) {
        voice = false;
        return settle(now);
    }

    /** a recording was handed to the recogniser */
    public synchronized void handed(long now) {
        pending++;
        pendingChanged = now;
    }

    /** the recogniser answered a recording: its result is on its way to translation, or to nothing */
    public synchronized void answered(long now) {
        if (pending > 0) pending--;
        pendingChanged = now;
        resolving++;
        graceUntil = now + GRACE_MS;
    }

    /** an answer came to nothing (noise, an unsure row, a held part...): the row goes unless more is expected */
    public synchronized Change dropped(long now) {
        if (resolving > 0) resolving--;
        return settle(now);
    }

    /**
     * A recognised sentence gets its bubble now.
     * @return the row's ID for the bubble to use (0: there is no row, the bubble takes an ID of its own). The row is
     *         the bubble's from here on; call {@link #afterTakeOver} next.
     */
    public synchronized long takeOver(long now) {
        if (resolving > 0) resolving--;
        long taken = id;
        id = 0;
        text = false;
        return taken;
    }

    /** after {@link #takeOver}: a new row when more speech is on its way (a voice going on, a recording not answered) */
    public synchronized Change afterTakeOver(long now) {
        expire(now);
        if (id != 0 || !(voice || pending > 0)) return NONE;
        id = ids.next();
        text = false;
        return new Change(0, id);
    }

    /**
     * Provisional text for the row: only for the voice going on with nothing else under way (otherwise the row
     * stands for an earlier recording too and its text would be another utterance's).
     * @return whether the row may show it
     */
    public synchronized boolean provisionalText(long now) {
        if (id == 0 || !voice || pending > 0 || resolving > 0) return false;
        text = true;
        return true;
    }

    /** nothing is expected any more (recording cancelled, languages changed, service stopped) */
    public synchronized Change reset() {
        voice = false;
        pending = 0;
        resolving = 0;
        graceUntil = 0;
        return removeRow();
    }

    /** the row alone is taken away; what is expected stays counted (the languages changed: its side may be wrong) */
    public synchronized Change removeOnly() {
        return removeRow();
    }

    /** called regularly while there is a row: the limits, then {@link #settle} */
    public synchronized Change tick(long now, boolean recorderHearsVoice) {
        if (voice && !recorderHearsVoice) voice = false;   //the recorder dropped the voice without saying so
        return settle(now);
    }

    public synchronized boolean expected(long now) {
        expire(now);
        return voice || pending > 0 || (resolving > 0 && now < graceUntil);
    }

    private void expire(long now) {
        if (voice && now - voiceSince > VOICE_MAX_MS) voice = false;
        if (pending > 0 && now - pendingChanged > PENDING_MAX_MS) pending = 0;
        if (resolving > 0 && now >= graceUntil) resolving = 0;
    }

    private Change settle(long now) {
        expire(now);
        if (id == 0 || voice || pending > 0 || resolving > 0) return NONE;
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
