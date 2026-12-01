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
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
