package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** Which recordings run the encoder over a shorter input, and the cut itself. Plain Java. */
public class EncoderLengthTest {
    static int failures = 0;

    static void eq(long got, long want, String what) {
        if (got == want) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what + ": " + got + " != " + want); }
    }

    public static void main(String[] args) {
        int s = 16000;
        eq(EncoderLength.frames(2 * s, "ja", null, false), 1000, "a 2 s Japanese sentence: the floor (10 s)");
        eq(EncoderLength.frames(16 * s, "ja", null, false), 1700, "16 s: its length + 1 s");
        eq(EncoderLength.frames(16 * s + 160 * 3, "ja", null, false), 1704, "odd frame counts are rounded up to even");
        eq(EncoderLength.frames(5 * s, "ne", null, true), EncoderLength.FULL_FRAMES, "Nepali with the base model: full");
        eq(EncoderLength.frames(5 * s, "ne", null, true, true), 1000, "Nepali Whisper taking any length: the spoken part (floor 10 s)");
        eq(EncoderLength.frames(16 * s, "ne", null, true, true), 1700, "... 16 s: + 1 s");
        eq(EncoderLength.frames(29 * s, "ja", null, false), 3000, "29 s: capped at 30 s");
        eq(EncoderLength.frames(2 * s, "ne", null, true), 3000, "Nepali: full");
        eq(EncoderLength.frames(2 * s, "ja", "ne", false), 3000, "two languages (shared with Nepali): full");
        eq(EncoderLength.frames(2 * s, "en", null, false), 3000, "other languages (not measured): full");
        eq(EncoderLength.frames(2 * s, "vi", null, false), 1000, "Vietnamese alone: cut");
        eq(EncoderLength.frames(2 * s, "ja", "vi", false), 1000, "Japanese + Vietnamese: cut");
        eq(EncoderLength.frames(2 * s, "ja", "vi-VN", false), 1000, "a region suffix on the second code");
        eq(EncoderLength.frames(2 * s, "vi", "ne", false), 3000, "Vietnamese + Nepali: full");
        eq(EncoderLength.spokenFrames(2 * s), 1000, "magi.202 spokenFrames: floor 10 s");
        eq(EncoderLength.spokenFrames(16 * s), 1700, "magi.202 spokenFrames: + 1 s");
        eq(EncoderLength.spokenFrames(40 * s), 3000, "magi.202 spokenFrames: capped at 30 s");
        float[] mel = new float[2 * 6];
        for (int i = 0; i < mel.length; i++) mel[i] = i;
        float[] c = EncoderLength.cut(mel, 2, 4);
        eq(c.length, 8, "cut length");
        eq((long) (c[3] * 10 + c[4]), 36, "rows keep their own frames (3 then 6)");
        eq(EncoderLength.cut(mel, 2, 6) == mel ? 1 : 0, 1, "full length: no copy");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
