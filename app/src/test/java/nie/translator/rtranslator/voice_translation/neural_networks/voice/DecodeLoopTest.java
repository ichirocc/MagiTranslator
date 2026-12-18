package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Loops are cut at the first copy; normal text, short repeats (はいはい) and the prefix are left alone. */
public class DecodeLoopTest {
    static int failures = 0;

    static void eq(int want, int got, String what) {
        if (want == got) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what + ": want " + want + ", got " + got); }
    }

    static List<Integer> of(Integer... t) { return new ArrayList<>(Arrays.asList(t)); }

    static final int EOS = 50257, VOCAB = 51865;

    /** The tokens of whisper_decode.rs tests::ne_case: both decoders must pick the same tokens. */
    static byte[] bytes;
    static int[] ends;

    static void neCase() {
        // token: 0 "क" whole, 1 E0, 2 A4, 3 "A4 95", 4 0x95, 5 " ", 6 "95 " (end of a letter, then a space),
        // 7 E0 A4, 8 "E0 AB A7" (Gujarati), 9 "क" again (another id)
        int[][] pieces = {{0xE0, 0xA4, 0x95}, {0xE0}, {0xA4}, {0xA4, 0x95}, {0x95}, {' '}, {0x95, ' '}, {0xE0, 0xA4},
                {0xE0, 0xAB, 0xA7}, {0xE0, 0xA4, 0x95}};
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        ends = new int[VOCAB];
        for (int t = 0; t < VOCAB; t++) {
            if (t < pieces.length) for (int b : pieces[t]) out.write(b);
            ends[t] = out.size();
        }
        bytes = out.toByteArray();
    }

    /** logits with the given tokens best first (10, 9, 8 ...), every other token -5 */
    static float[] logits(int... order) {
        float[] l = new float[VOCAB];
        Arrays.fill(l, -5f);
        for (int k = 0; k < order.length; k++) l[order[k]] = 10f - k;
        return l;
    }

    /** the 3 recorded prefix outputs (not content), then the content */
    static List<Integer> seq(Integer... content) {
        List<Integer> v = of(50258, 50313, 50359);
        v.addAll(Arrays.asList(content));
        return v;
    }

    static int pick(float[] l, List<Integer> generated) {
        DecodeLoop.keepUtf8Whole(l, bytes, ends, generated, Math.min(3, generated.size()), EOS);
        return DecodeLoop.indexOfLargest(l);
    }

    static byte[] b(int... x) {
        byte[] r = new byte[x.length];
        for (int i = 0; i < x.length; i++) r[i] = (byte) x[i];
        return r;
    }

    static int adv(int s, byte[] x) { return DecodeLoop.neUtf8Advance(s, x, 0, x.length); }

    static void nepaliUtf8() {
        byte[] text = "नमस्ते 12.".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        eq(0, adv(0, text), "Devanagari and ASCII text is whole");
        eq(1, adv(0, b(0xE0)), "after E0");
        eq(2, adv(1, b(0xA5)), "after E0 A5");
        eq(0, adv(2, b(0xBF)), "a letter finished");
        eq(-1, adv(0, b(0x95)), "a continuation byte cannot start a character");
        eq(-1, adv(1, b(0xAB)), "E0 AB is Gujarati");
        eq(-1, adv(1, b(' ')), "a space inside a letter (after E0)");
        eq(-1, adv(2, b(' ')), "a space inside a letter (after E0 A4)");
        eq(-1, adv(0, "日".getBytes(java.nio.charset.StandardCharsets.UTF_8)), "not Devanagari");
        eq(0, adv(0, b()), "no bytes");
        neCase();
        eq(0, pick(logits(4, 6, 0), seq()), "at a character start: not a lone continuation byte");
        eq(3, pick(logits(5, 8, 3), seq(1)), "after E0: A4 95 finishes the letter");
        eq(2, pick(logits(0, 2), seq(1)), "after E0: A4 alone");
        eq(6, pick(logits(5, 0, 6), seq(7)), "after E0 A4: 95 + space");
        eq(6, pick(logits(5, 0, 6), seq(1, 2)), "after E0, A4: 95 + space");
        eq(EOS, pick(logits(EOS, 4), seq(1)), "EOS may end the transcript inside a letter");
        float[] l = logits(4, 0);
        DecodeLoop.keepUtf8Whole(l, null, null, seq(), 3, EOS);
        eq(4, DecodeLoop.indexOfLargest(l), "without bytes: the best token, whole or not");
        eq(6, pick(logits(6, 0), seq(4)), "a transcript already broken: not checked");
    }

    public static void main(String[] args) {
        eq(0, DecodeLoop.repeatedTail(of(1, 2, 3, 4, 5, 6, 7, 8), 0), "ordinary text");
        eq(0, DecodeLoop.repeatedTail(of(9, 9, 9, 9, 9), 0), "one token 5 times: not yet a loop");
        eq(5, DecodeLoop.repeatedTail(of(1, 9, 9, 9, 9, 9, 9), 0), "one token 6 times: keep one");
        eq(0, DecodeLoop.repeatedTail(of(1, 2, 3, 2, 3), 0), "a pair twice (はいはい): not a loop");
        eq(6, DecodeLoop.repeatedTail(of(7, 2, 3, 2, 3, 2, 3, 2, 3), 0), "a pair 4 times: keep one");
        eq(10, DecodeLoop.repeatedTail(of(1, 4, 5, 6, 7, 8, 4, 5, 6, 7, 8, 4, 5, 6, 7, 8), 0), "5 tokens 3 times: keep one");
        eq(0, DecodeLoop.repeatedTail(of(9, 9, 9, 9, 9, 9, 1), 0), "a loop that ended: no cut");
        eq(0, DecodeLoop.repeatedTail(of(9, 9, 9, 9, 9, 9), 3), "the prefix does not count");
        List<Integer> sentence = new ArrayList<>();
        for (int i = 0; i < 30; i++) sentence.add(100 + i);   // a 30-token sentence
        List<Integer> loop = new ArrayList<>(of(1, 2));
        for (int r = 0; r < 3; r++) loop.addAll(sentence);
        eq(60, DecodeLoop.repeatedTail(loop, 0), "a 30-token sentence 3 times: keep one");
        List<Integer> twice = new ArrayList<>(of(1, 2));
        twice.addAll(sentence); twice.addAll(sentence);
        eq(0, DecodeLoop.repeatedTail(twice, 0), "a 30-token sentence twice: not yet a loop");
        nepaliUtf8();
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
