package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.Objects;
import java.util.regex.Pattern;

import nie.translator.rtranslator.jane.SentenceEnd;

/**
 * A recognised part of a language-button recording before its translation: a Japanese part that stops in the middle of a
 * sentence waits for the next part of its recording (PhraseSplit.jaContinues: translated alone, 「窓を」 comes out as
 * nonsense), words heard twice are dropped, and a sentence ending alone says nothing. Decides only: WalkieTalkieService
 * does what comes back. Plain Java, every method synchronized. With the setting rustFlow
 * (always on) the answers of Rust (flow::held) are used; the same here is compared until the first difference, and answers
 * when Rust fails.
 */
public final class HeldPart {
    /** a held part is translated on its own this long after speech ended (the speaker stopped there) */
    public static final int MAX_MILLIS = 2000;   //6000 until magi.624 (user 12-29: a short held part kept its translation back for 6 s)
    /**
     * While the next part is being spoken the wait does not run out (device magi.137 13:22: the first sentence was
     * translated alone and its end dangled). It never goes past this from the first hold (TV sound speaks on).
     */
    static final int CAP_MILLIS = 15000;
    /** how often a held part looks whether the part being recognised after it has been answered */
    static final int LOOK_MILLIS = 200;
    /**
     * The wait ran out, but there is a sound as loud as a voice that the recorder's VAD does not take for one: it may be
     * the next part, missed (MissedVoice looks from 2.3 s after the last voice on). Waited for this much longer at most
     * (user 12-31; device magi.677: a part went alone, its next one had begun).
     */
    static final int MORE_MILLIS = 1000;
    /** a longer part is not held: it is no clipped phrase (device magi.137 12:38: 100 chars of TV advert held, then
     *  joined to what somebody else said 9 s later and translated as one 12 s sentence) */
    static final int MAX_CHARS = 60;

    /** what becomes of a text */
    public static final int NONE = 0, TRANSLATE = 1, NOTHING_SAID = 2, OTHER_LANGUAGE = 3, WAIT = 4;

    public static final class Out {
        /** the part held before goes on its own first: NONE, TRANSLATE, NOTHING_SAID or OTHER_LANGUAGE */
        public int alone;
        public String aloneText;
        public Object aloneLanguage;
        /** this part (heard only) */
        public int end;
        public String text;
        /** something of this part is held now, and it */
        public boolean held;
        /** characters of its lead-in heard twice */
        public int dropped;
        /** the sentence translated before, in the part cut before this one, that says the opposite of what was said; text has it right */
        public String wrong;
        /** due only: when to look again, 0: the wait is over */
        public long look;
    }

    /** a part that is only a sentence ending: no content of its own (device magi.150: a 2.9 s tail came back as 「です。」) */
    private static final Pattern BARE_ENDING = Pattern.compile("(です|ます|でした|ました|ございます)[。．.、]?");
    /** magi.197: a particle alone says nothing either. Only particles: はい / うん / いや / ね are answers and stay */
    private static final Pattern LONE_PARTICLE = Pattern.compile("(の|が|を|に|へ|と|で|は|や|から|まで|より)[。．.、]?");
    //magi.212: only text that is nothing but bracketed tags ([(und)], (笑), (ドアを開ける音)). A bracket within the first 3
    //characters dropped real speech (「1(いち)錠」, 「(注)…」); tags inside speech are removed before (JaCareAsrFix.stripCaptionTags)
    private static final Pattern META_ONLY = Pattern.compile("\\s*(?:[\\[(（][^\\])）]*[\\])）][\\s。、.,\\])）]*)+");

    private String text;
    private Object language;
    private boolean ja;
    private int recording;
    private long since;
    /** the held part waited for the answer of a later part at its last look */
    private boolean forPart;
    /** when the longer wait for a voice the VAD may have missed ends; 0: not begun */
    private long moreEnd;
    private boolean speaking;
    /** when speech last ended */
    private long speechEnded;
    /** the last recognised part: the next part's lead-in may repeat its last words */
    private String lastText;
    private Object lastLanguage;
    private int lastRecording;

    public HeldPart(boolean rust) { if (rust && !failed) start(); }

    public static boolean isMeta(String text) { return text == null || META_ONLY.matcher(text).matches(); }

    private static boolean saysNothing(String text) {
        return BARE_ENDING.matcher(text.trim()).matches() || LONE_PARTICLE.matcher(text.trim()).matches();
    }

    /** the text held now, or null */
    public synchronized String text() { return rust != 0 ? rustText : text; }
    public synchronized int recording() { return rust != 0 ? rustRecording : recording; }
    public synchronized Object language() { return rust != 0 ? rustLanguage : language; }

    /**
     * A part was recognised.
     *
     * @param language    any object with equals; {@code first} and {@code second}: the languages of the conversation
     * @param recording   the recording's id, minus the id for a part cut off while it goes on
     * @param capCut      cut at the length cap
     * @param leadSpoken  begins with speech the part before it held too
     * @param goesOn      its recording is still going on: a later part can come
     * @param capJoin     setting capPartJoin
     * @param wholeNow    setting capWholeNow
     */
    public synchronized Out heard(String heard, Object language, boolean ja, Object first, Object second, int recording, boolean capCut, boolean leadSpoken,
                                  boolean goesOn, boolean capJoin, boolean wholeNow, long now) {
        Out o = hear(heard, language, ja, first, second, recording, capCut, leadSpoken, goesOn, capJoin, wholeNow, now);
        return rust == 0 ? o : ask(0, heard, now, first, second, language, recording,
                (ja ? 1 : 0) | (capCut ? 2 : 0) | (leadSpoken ? 4 : 0) | (goesOn ? 8 : 0) | (capJoin ? 16 : 0) | (wholeNow ? 32 : 0), o);
    }

    private Out hear(String heard, Object language, boolean ja, Object first, Object second, int recording, boolean capCut, boolean leadSpoken,
                     boolean goesOn, boolean capJoin, boolean wholeNow, long now) {
        Out o = new Out();
        final int id = Math.abs(recording);
        String t = heard, whole = null;   //whole: the held part and this one, a denial cut between them put right
        if (!isMeta(t)) {
            boolean again = leadSpoken && lastText != null && lastRecording == id && language.equals(lastLanguage);
            boolean waits = text != null && this.recording == id && language.equals(this.language);
            String before = !again || !ja ? null : waits ? text : lastText.substring(CutDenial.lastSentence(lastText));
            int[] cut = before == null ? null : CutDenial.at(before, t);
            if (cut != null) {
                t = before.substring(0, cut[0]) + t.substring(cut[1]);
                if (waits) whole = t; else o.wrong = before;
            } else {
                //the lead-in of this part heard the end of the previous one again (device 12-16): the repeated start goes
                if (again) t = PhraseSplit.dropOverlap(lastText, t);
                o.dropped = heard.length() - t.length();
            }
            lastText = heard;
            lastLanguage = language;
            lastRecording = id;
        }
        long heldBefore = -1;   //when the part now joined in front was first held
        boolean noise = false;
        String joined = t;
        if (text != null) {
            if (this.recording == id && language.equals(this.language)) {
                heldBefore = since;
                noise = isMeta(t);
                joined = whole != null ? whole : noise ? text : !ja ? text + t : PhraseSplit.joinHeld(text, t, h -> SentenceEnd.complete(h, "ja"));
                clear();
            } else {
                alone(o, first, second);   //another recording or language: the held part goes on its own first
            }
        }
        o.text = joined;
        if (ja && saysNothing(joined)) {
            o.end = NOTHING_SAID;
            return o;
        }
        //held only while its recording goes on (a later part can still come)
        boolean mayWait = recording < 0 && goesOn && ja && !isMeta(joined);
        //magi.428 (setting capPartJoin): a part cut at the length cap stops inside its last sentence. The earlier
        //sentences go now; the last one (its 「。」 off) waits for the next part, whatever its length
        String[] cap = capCut && capJoin && mayWait ? PhraseSplit.capHold(joined, heldBefore >= 0, last -> wholeNow && SentenceEnd.complete(last, "ja"), wholeNow) : null;
        if (cap != null) {
            //the same sentence held again keeps its first time, so that CAP_MILLIS ends the wait
            hold(cap[1], language, ja, id, cap[0].isEmpty() && heldBefore >= 0 ? heldBefore : now);
            o.held = true;
            if (cap[0].isEmpty()) return waits(o);
            o.text = cap[0];
        } else if ((heldBefore < 0 || noise) && mayWait && joined.length() <= MAX_CHARS && PhraseSplit.jaContinues(joined)) {
            //a text that already waited once is not held again (user 12-29); a noise part between is no second hold and
            //keeps the first time
            hold(PhraseSplit.withoutCutPeriod(joined), language, ja, id, noise ? heldBefore : now);
            o.held = true;
            return waits(o);
        }
        //magi.212: the languages changed while the part was recognised: it was translated as the second into the first
        o.end = language.equals(first) || language.equals(second) ? TRANSLATE : OTHER_LANGUAGE;
        if (o.end == OTHER_LANGUAGE) o.text = joined;
        return o;
    }

    private static Out waits(Out o) {
        o.end = WAIT;
        o.text = null;
        return o;
    }

    private void hold(String t, Object l, boolean japanese, int id, long at) {
        text = t;
        language = l;
        ja = japanese;
        recording = id;
        since = at;
        forPart = false;
        moreEnd = 0;
    }

    private void clear() { hold(null, null, false, 0, 0); }

    private void alone(Out o, Object first, Object second) {
        if (text == null) return;
        //by value: the service gets new language objects when the screen comes back, and the held part was dropped by an
        //identity check (device log magi.131)
        o.alone = !language.equals(first) && !language.equals(second) ? OTHER_LANGUAGE : ja && saysNothing(text) ? NOTHING_SAID : TRANSLATE;
        o.aloneText = text;
        o.aloneLanguage = language;
        clear();
    }

    /** speech of a part started or ended: a held part waits while the next part is spoken */
    public synchronized void voice(boolean on, long now) {
        speaking = on;
        if (on && text != null && moreEnd != 0 && now <= moreEnd + LOOK_MILLIS) longer(0, 0, 1);
        if (!on) speechEnded = now;
        if (rust != 0) ask(1, null, now, null, null, null, 0, on ? 1 : 0, new Out());
    }

    /**
     * When the held part goes on its own; 0: nothing is held. Counted from the end of speech, not from the hold: the part
     * is held when it has been recognised, 0.5 to 1 s after its speaker stopped (device magi.638 12-30).
     */
    public synchronized long at(long now) {
        if (rust != 0) ask(4, null, now, null, null, null, 0, 0, new Out());
        return rust != 0 ? rustAt : javaAt(now);
    }

    private long javaAt(long now) {
        if (text == null) return 0;
        long cap = since + CAP_MILLIS;
        return speaking ? cap : Math.min(Math.max(now, speechEnded + MAX_MILLIS), cap);
    }

    /**
     * The wait ran out. A later part of the same recording still being recognised ({@code coming}) is waited for, up to
     * the cap: the clipped phrase would be translated alone and then the next part without it (desk review magi.144). It
     * may come back empty and never join (device magi.645: held 13.5 s), so this is asked again soon, and once more after
     * its answer: with text in it, it is about to be joined. {@code missing}: a sound as loud as a voice goes on that the
     * VAD takes for none ({@link #MORE_MILLIS}).
     */
    public synchronized Out due(boolean coming, boolean missing, Object first, Object second, long now) {
        Out o = new Out();
        long cap = since + CAP_MILLIS;
        if (text != null && (coming || forPart) && now < cap) {
            forPart = coming;
            o.look = Math.min(cap, now + LOOK_MILLIS);
        } else if (text != null && missing && now < cap && (moreEnd == 0 || now < moreEnd)) {
            boolean begins = moreEnd == 0;
            if (begins) moreEnd = now + MORE_MILLIS;
            o.look = Math.min(Math.min(cap, moreEnd), now + LOOK_MILLIS);
            longer(begins ? 1 : 0, o.look - now, 0);
        } else {
            alone(o, first, second);
        }
        return rust == 0 ? o : ask(2, null, now, first, second, null, 0, (coming ? 1 : 0) | (missing ? 2 : 0), o);
    }

    /** the held part goes on its own now (its recording ended) */
    public synchronized Out flush(Object first, Object second, long now) {
        Out o = new Out();
        alone(o, first, second);
        return rust == 0 ? o : ask(3, null, now, first, second, null, 0, 0, o);
    }

    // ---- the same in Rust

    private static boolean failed;
    private static long asked, different;
    private static String firstOne;

    private long rust;
    /** the part Rust holds after the last call */
    private String rustText;
    private Object rustLanguage;
    private int rustRecording;
    private long rustAt;
    /** Java was somewhere else once: it is not compared any more */
    private boolean apart;
    /** the numbers of the languages for Rust: their places here */
    private final ArrayList<Object> languages = new ArrayList<>();

    private void start() {
        try {
            rust = nativeNew();
        } catch (Throwable e) {   //a native library of before
            fail();
        }
    }

    private static synchronized void fail() { failed = true; }

    public synchronized void close() {
        long r = rust;
        rust = 0;
        if (r != 0) nativeFree(r);
    }

    private long number(Object l) {
        if (l == null) return -1;
        int i = languages.indexOf(l);
        if (i < 0) languages.add(l);
        return i < 0 ? languages.size() - 1 : i;
    }

    /** the same event in Rust. @return its answer, or {@code o}, Java's, when Rust failed */
    private Out ask(int what, String heard, long now, Object first, Object second, Object l, int id, int flags, Out o) {
        try {
            long[] r = new long[9];
            String[] t = nativeAsk(rust, what, heard == null ? null : heard.toCharArray(), new long[]{now, number(first), number(second), number(l), id, flags}, r);
            if (t == null) { close(); fail(); return o; }
            rustText = t[2];
            rustLanguage = t[2] == null ? null : languages.get((int) r[8]);
            rustRecording = t[2] == null ? 0 : what == 0 ? Math.abs(id) : rustRecording;
            rustAt = r[6];
            if (!apart) compare(what, flags, now, o, r, t);
            Out a = new Out();
            a.alone = (int) r[0];
            a.aloneText = t[0];
            a.aloneLanguage = r[0] == NONE ? null : languages.get((int) r[1]);
            a.end = (int) r[2];
            a.text = t[1];
            a.held = r[3] != 0;
            a.dropped = (int) r[4];
            a.look = r[5];
            a.wrong = t[3];
            return a;
        } catch (Throwable e) {
            close();
            fail();
            return o;
        }
    }

    private void compare(int what, int flags, long now, Out o, long[] r, String[] t) {
        long[] mine = {o.alone, o.aloneLanguage == null ? 0 : number(o.aloneLanguage), o.end, o.held ? 1 : 0, o.dropped, o.look, javaAt(now), text == null ? 0 : since,
                text == null ? 0 : number(language)};
        StringBuilder odd = new StringBuilder();   //numbers only, never a text
        for (int i = 0; i < r.length; i++) if (r[i] != mine[i]) odd.append(" n").append(i).append(' ').append(mine[i]).append('/').append(r[i]);
        String[] texts = {o.aloneText, o.text, text, o.wrong};
        for (int i = 0; i < 4; i++) {
            if (!Objects.equals(t[i], texts[i])) odd.append(" t").append(i).append(' ').append(texts[i] == null ? -1 : texts[i].length()).append('/').append(t[i] == null ? -1 : t[i].length());
        }
        synchronized (HeldPart.class) {
            asked++;
            if (odd.length() > 0) {
                different++;
                if (firstOne == null) firstOne = "what " + what + " flags " + Integer.toHexString(flags) + odd;
            }
        }
        apart = odd.length() > 0;
    }

    /** the longer waits: how many, their millis, and in how many the next voice began */
    private static long longer, longerMillis, longerVoices;

    private static synchronized void longer(int waits, long millis, int voices) {
        longer += waits;
        longerMillis += millis;
        longerVoices += voices;
    }

    /** for the log: the longer waits so far, "" before the first */
    public static synchronized String longerLine() {
        return longer == 0 ? "" : "held part waited longer=" + longer + " (" + longerMillis + " ms in all), a voice came in " + longerVoices;
    }

    static synchronized String line() {
        return asked == 0 && !failed ? "" : ", held parts asked=" + asked + " different=" + different + (firstOne == null ? "" : " (" + firstOne + ")") + (failed ? " off" : "");
    }

    static native long nativeNew();
    static native void nativeFree(long holder);
    /**
     * what: 0 heard, 1 voice, 2 due, 3 flush, 4 only {@link #at}; in: now, first, second, language, recording, flags (heard: ja, capCut,
     * leadSpoken, goesOn, capJoin, wholeNow; voice: on; due: coming, missing); out: alone, its language, end, held, dropped, look,
     * then the time, since and language of the part held now; back: the texts of alone, this part, the part held now and wrong
     */
    static native String[] nativeAsk(long holder, int what, char[] text, long[] in, long[] out);
}
