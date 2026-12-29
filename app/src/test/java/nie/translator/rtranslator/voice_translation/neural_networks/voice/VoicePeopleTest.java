package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** Who said a sentence, by made-up voices (plain Java, run by the release workflow). */
public class VoicePeopleTest {
    static int fail = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fail++;
    }

    /** a voice in direction {@code who}, a little to the side */
    static float[] voice(int who, float side) {
        float[] v = new float[8];
        v[who] = 1;
        v[7] = side;
        return v;
    }

    /** setting speakerLanguage: who has spoken one language only */
    static void languages() {
        VoicePeople p = new VoicePeople();
        float[] a = voice(0, 0.1f), b = voice(1, 0f);
        check(p.onlyLanguage(a, 3000, 0) == null && !p.speaksOnly("ja", 0), "nobody heard yet: nothing rests");
        p.heard(1, a, 3000, 0);
        p.spoke(1, "ja");
        p.spoke(1, "ja");
        check(p.onlyLanguage(a, 3000, 0) == null, "one utterance is not enough, also when it had two sentences");
        p.expected(2);
        p.spoke(2, "ja");
        check(p.onlyLanguage(a, 3000, 0) == null, "the voice of the second one is not told yet");
        p.heard(2, a, 3000, 0);
        check("ja".equals(p.onlyLanguage(a, 3000, 0)) && p.speaksOnly("ja", 0) && !p.speaksOnly("ne", 0), "two in a row: only Japanese");
        check(p.onlyLanguage(b, 3000, 0) == null, "the first words of a new person, whose turn it is now: both languages are heard");
        check(p.onlyLanguage(a, 1400, 0) == null && p.onlyLanguage(null, 0, 0) == null, "a short answer or no voice: both");
        float[] between = voice(0, 0f);
        between[1] = 1;
        p.heard(3, b, 3000, 0);
        p.spoke(3, "ne");
        check(p.onlyLanguage(b, 3000, 0) == null && p.onlyLanguage(between, 3000, 0) == null, "one Nepali sentence, or a voice between two people: both");
        p.heard(4, b, 3000, 0);
        p.spoke(4, "ne");
        check("ne".equals(p.onlyLanguage(b, 3000, 0)) && "ja".equals(p.onlyLanguage(a, 3000, 0)), "each person has a language of their own");
        p.heard(5, a, 3000, 0);
        p.spoke(5, "ne");
        check(p.onlyLanguage(a, 3000, 0) == null, "the Japanese speaker says something in Nepali: both from now on");
        for (int i = 0; i < VoicePeople.AFTER_ANOTHER; i++) {
            check(p.onlyLanguage(a, 3000, 0) == null, "not yet one language again: " + i);
            p.heard(10 + i, a, 3000, 0);
            p.spoke(10 + i, "ja");
        }
        check("ja".equals(p.onlyLanguage(a, 3000, 0)), "a long run of one language after it");
        p.spoke(99, "ja");
        check(p.utteranceOf(99, "x") == 0, "an unknown utterance adds nothing");
        check(p.onlyLanguage(a, 3000, VoicePeople.IDLE_MS + 1) == null && !p.speaksOnly("ja", VoicePeople.IDLE_MS + 1), "after a long silence nobody is known");
        p.forget();
        check(p.onlyLanguage(a, 3000, 0) == null, "the conversation is left: nothing is kept");
    }

    public static void main(String[] args) {
        VoicePeople p = new VoicePeople();
        p.heard(1, voice(0, 0.1f), 3000, 0);
        p.heard(2, voice(1, 0f), 3000, 1000);
        p.heard(3, voice(2, 0f), 3000, 2000);
        p.heard(4, voice(0, -0.2f), 1200, 3000);
        check(p.number(1, true) == 1 && p.number(2, false) == 2, "the first person of each language keeps that language's colour");
        check(p.number(3, true) == 3, "another person of the first language is the third");
        check(p.number(4, true) == 1, "the same voice again: the same person, a short sentence too");
        check(p.number(4, false) == 1, "a number once given stays, in the other language too");

        p.heard(5, voice(3, 0f), 1200, 4000);
        check(p.number(5, true) == 0 && p.count() == 3, "a short unknown voice is no new person");
        p.heard(6, voice(0, 0f), 500, 5000);
        check(p.number(6, true) == 0, "too short to tell: nobody, even with a known voice");
        p.heard(7, voice(3, 0f), 3000, 6000);
        check(p.number(7, false) == 4, "the fourth person");
        p.heard(8, voice(4, 0f), 3000, 7000);
        check(p.number(8, true) == 0 && p.count() == 4, "a fifth person has no colour and takes nobody's");
        float[] between = voice(0, 0f);
        between[1] = 1;
        p.heard(9, between, 3000, 8000);
        check(p.number(9, true) == 0, "as near to two people: nobody");
        p.heard(10, null, 0, 9000);
        check(p.number(10, true) == 0 && !p.pending(10), "no voice told: nobody, and nothing more is expected");

        p.expected(20);
        check(p.pending(20) && p.number(20, true) == 0, "its voice is still looked at");
        p.recognised(20, "薬を飲みました。ごはんも食べました。", "");
        check(p.utteranceOf(99, "ごはんも食べました。") == 20, "a sentence cut from an utterance finds it");
        p.expected(21);
        p.recognised(21, "ごはんも食べました。");
        check(p.utteranceOf(99, "ごはんも食べました") == 21, "the newest of equal ones");
        check(p.utteranceOf(20, "何か") == 20 && p.utteranceOf(99, "ちがう文") == 0 && p.utteranceOf(99, "") == 0, "by its number first; nothing shared: none");
        p.heard(20, voice(1, 0f), 2000, 10_000);
        check(p.number(20, true) == 2, "told after the sentence was recognised");

        VoicePeople four = new VoicePeople();
        for (int i = 0; i < 4; i++) four.heard(i + 1, voice(i, 0f), 3000, 0);
        check(four.number(1, true) == 1 && four.number(2, true) == 3 && four.number(3, true) == 4 && four.number(4, true) == 2, "four people of one language: four colours");

        for (int i = 100; i < 200; i++) p.expected(i);
        check(p.utteranceOf(20, "x") == 0, "only the last utterances are kept");
        p.heard(300, voice(5, 0f), 3000, 10_000 + VoicePeople.IDLE_MS + 1);
        check(p.count() == 1 && p.number(300, true) == 1, "after a long silence the voices are forgotten");
        p.forget();
        check(p.count() == 0 && p.number(300, true) == 0, "the conversation is left: nothing is kept");

        languages();

        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("VoicePeopleTest: all passed");
    }
}
