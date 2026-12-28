package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Setting speakerColors (off by default): which of up to {@link #MOST} people said a sentence, told by the voice alone,
 * for the colour and the number of its row. People are numbers in the order of the colours: the first person heard in
 * the first language has 1 (that language's colour), the first in the second language 2, the others 3 and 4.
 *
 * The voices (vectors of SpeakerSplit.voice) are in this object only, in memory: never stored, logged, sent or given a
 * name. They are forgotten when the conversation is left ({@link #forget}) and after {@link #IDLE_MS} without a voice.
 *
 * A voice that is not surely one of the known ones, and an answer too short to tell, get no person (0): the row is
 * shown without a person's colour instead of in a wrong one. Plain Java, so the desk tests run it.
 */
public final class VoicePeople {
    public static final String KEY = "speakerColors";
    public static final int MOST = 4;
    /** speech a voice needs to be told among the known ones, and to be counted as a new person */
    static final int LEAST_MS = 1000, NEW_MS = 1500;
    /**
     * likeness from which on two voices are one person, below which they are two (between: not told), and how much nearer
     * than to the next person. Higher than src/speaker.rs's SAME, which looks for one change in one recording: with 0.3,
     * talks of four similar voices gave 57 % of the sentences to the wrong person, with these 13 % (docs/CONSULT.md, 22).
     */
    static final float SAME = 0.55f, OTHER = 0.5f, CLEARLY = 0.05f;
    /** a sentence weighs in its person's voice by its length, up to this */
    private static final int MOST_WEIGHT_MS = 6400;
    static final long IDLE_MS = 30 * 60_000L;
    private static final int KEEP = 32;

    private static final class Person { final float[] sum; int number; Person(int n) { sum = new float[n]; } }
    private static final class Said { Person person; boolean told; String[] texts = new String[0]; }

    private final List<Person> people = new ArrayList<>();
    private final LinkedHashMap<Integer, Said> said = new LinkedHashMap<>();
    private long lastVoice = 0;

    /** the voice of utterance {@code id} (UtteranceTimeline's number); null: it could not be told */
    public synchronized void heard(int id, float[] voice, int speechMs, long now) {
        if (id == 0) return;
        if (!people.isEmpty() && now - lastVoice > IDLE_MS) forget();
        Said s = of(id);
        s.told = true;
        if (voice == null || voice.length == 0 || speechMs < LEAST_MS) return;
        lastVoice = now;
        float best = -2, next = -2;
        Person who = null;
        for (Person p : people) {
            float like = likeness(p.sum, voice);
            if (like > best) { next = best; best = like; who = p; } else if (like > next) next = like;
        }
        if (who != null && best < SAME && best >= OTHER) return;
        if (who == null || best < OTHER) {
            if (speechMs < NEW_MS || people.size() >= MOST) return;
            people.add(who = new Person(voice.length));
        } else if (best - next < CLEARLY) return;
        s.person = who;
        if (speechMs >= NEW_MS) {
            int w = Math.min(speechMs, MOST_WEIGHT_MS);
            for (int i = 0; i < who.sum.length; i++) who.sum[i] += w * voice[i];
        }
    }

    /** what the recogniser heard in utterance {@code id}, to find the person of a sentence cut from it */
    public synchronized void recognised(int id, String... texts) {
        if (id == 0) return;
        List<String> kept = new ArrayList<>();
        for (String t : texts) if (!squash(t).isEmpty()) kept.add(squash(t));
        of(id).texts = kept.toArray(new String[0]);
    }

    /** the utterance {@code text} was said in: {@code id} itself when it is known here, else the one that shares most with it; 0: none */
    public synchronized int utteranceOf(int id, String text) {
        if (said.containsKey(id)) return id;
        String t = squash(text);
        int found = 0, most = 0;
        for (Map.Entry<Integer, Said> e : said.entrySet())
            for (String p : e.getValue().texts) {
                int shared = t.contains(p) ? p.length() : p.contains(t) ? t.length() : 0;
                if (shared > 0 && shared >= most) { most = shared; found = e.getKey(); }   //the newest of equal ones
            }
        return found;
    }

    /** the number 1..{@link #MOST} of the person who said utterance {@code id}, 0 when not known (yet) */
    public synchronized int number(int id, boolean firstLanguage) {
        Said s = said.get(id);
        if (s == null || s.person == null) return 0;
        if (s.person.number == 0) {
            boolean[] taken = new boolean[MOST + 1];
            for (Person p : people) taken[p.number] = true;
            for (int n : firstLanguage ? new int[]{1, 3, 4, 2} : new int[]{2, 3, 4, 1}) if (!taken[n]) { s.person.number = n; break; }
        }
        return s.person.number;
    }

    /** whether the voice of utterance {@code id} is still being looked at */
    public synchronized boolean pending(int id) {
        Said s = said.get(id);
        return s != null && !s.told;
    }

    /** the utterance was handed on and its voice will be told ({@link #heard}) */
    public synchronized void expected(int id) { if (id != 0) of(id); }

    /** the people heard so far (a count only, for the log) */
    public synchronized int count() { return people.size(); }

    /** every voice and sentence is dropped */
    public synchronized void forget() {
        for (Person p : people) Arrays.fill(p.sum, 0);
        people.clear();
        said.clear();
    }

    private Said of(int id) {
        Said s = said.get(id);
        if (s == null) {
            said.put(id, s = new Said());
            for (Iterator<Integer> it = said.keySet().iterator(); said.size() > KEEP; ) { it.next(); it.remove(); }
        }
        return s;
    }

    static float likeness(float[] a, float[] b) {
        if (a.length != b.length) return -1;
        double ab = 0, aa = 0, bb = 0;
        for (int i = 0; i < a.length; i++) { ab += a[i] * b[i]; aa += a[i] * a[i]; bb += b[i] * b[i]; }
        return aa == 0 || bb == 0 ? -1 : (float) (ab / Math.sqrt(aa * bb));
    }

    private static String squash(String s) { return s == null ? "" : s.replaceAll("[\\s、。,.!?！？「」।]", ""); }
}
