package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The previous text of a recording as Whisper's prompt for its next part. Plain Java. */
public class PromptContextTest {
    static int failures = 0;

    static void yes(boolean c, String what) {
        if (c) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    static List<Integer> out(int... t) {
        List<Integer> l = new ArrayList<>();
        for (int v : t) l.add(v);
        return l;
    }

    public static void main(String[] args) {
        //magi.212: a registered name said alone is not a copy of the prompt
        yes(PromptContext.nameOnly("ユマニチュード。", java.util.Arrays.asList("上條", "ユマニチュード")), "name alone");
        yes(!PromptContext.nameOnly("ユマニチュードで介助します。", java.util.Arrays.asList("ユマニチュード")), "a sentence is not");
        PromptContext c = new PromptContext();
        yes(c.promptFor(7, "ja") == null, "nothing kept: no prompt");
        // the first part of recording 7, ended by <|endoftext|>
        c.remember(7, "ja", out(100, 101, 102, 50257), -0.3);
        yes(Arrays.equals(c.promptFor(7, "ja"), new int[]{100, 101, 102}), "the next part of the recording: its text, special tokens left out");
        yes(c.promptFor(8, "ja") == null, "another recording: no prompt");
        yes(c.promptFor(7, "ne") == null, "another language: no prompt");
        yes(c.promptFor(0, "ja") == null, "no recording: no prompt");
        // the second part joins it
        c.remember(7, "ja", out(200, 201), -0.5);
        yes(Arrays.equals(c.promptFor(7, "ja"), new int[]{100, 101, 102, 200, 201}), "parts are joined in order");
        // a part Whisper was unsure of is not kept
        c.remember(7, "ja", out(300, 301), -1.4);
        yes(c.promptFor(7, "ja") == null, "an unsure part (score below Whisper's logprob threshold) resets the context");
        c.remember(7, "ja", out(100, 101, 102, 50257), -0.3);
        c.remember(7, "ja", out(200, 201), -0.5);
        c.forget(8);
        yes(Arrays.equals(c.promptFor(7, "ja"), new int[]{100, 101, 102, 200, 201}), "forgetting another recording keeps this one");
        c.forget(7);
        yes(c.promptFor(7, "ja") == null, "a failed part (loop, length limit) resets the context");
        // at most MAX_TOKENS, the latest kept
        List<Integer> longText = new ArrayList<>();
        for (int i = 0; i < 100; i++) longText.add(1000 + i);
        c.remember(7, "ja", longText, -0.2);
        int[] p = c.promptFor(7, "ja");
        yes(p.length == PromptContext.MAX_TOKENS && p[p.length - 1] == 1099 && p[0] == 1099 - PromptContext.MAX_TOKENS + 1, "at most " + PromptContext.MAX_TOKENS + " tokens, the latest");
        // a new recording replaces the context
        c.remember(9, "ja", out(400), -0.1);
        yes(c.promptFor(7, "ja") == null && Arrays.equals(c.promptFor(9, "ja"), new int[]{400}), "a new recording replaces the old context");
        c.clear();
        yes(c.promptFor(9, "ja") == null, "cleared");
        // the prompt copied out
        int[] prompt = {10, 11, 12, 13, 14, 15, 16};
        yes(PromptContext.copiesPrompt(prompt, out(12, 13, 14, 15, 50257)), "the prompt written out again is detected");
        yes(PromptContext.copiesPrompt(prompt, out(11, 12, 13, 14, 15, 90, 91)), "mostly the prompt: detected");
        yes(!PromptContext.copiesPrompt(prompt, out(12, 13, 14, 15, 90, 91, 92, 93, 94, 95)), "a few prompt tokens in a longer new text: not a copy");
        yes(!PromptContext.copiesPrompt(prompt, out(12, 13, 14)), "too short to call it a copy");
        yes(!PromptContext.copiesPrompt(null, out(12, 13, 14, 15)), "no prompt: no copy");
        yes(!PromptContext.copiesPrompt(prompt, out(13, 12, 15, 14, 50257)), "the same tokens, not in a row: not a copy");
        // magi.91: a sure copy that adds new tokens is kept; a whole copy or an unsure one is transcribed again
        yes(!PromptContext.retryCopy(prompt, out(11, 12, 13, 14, 15, 90, 91), -0.16), "sure and something new: kept");
        yes(PromptContext.retryCopy(prompt, out(11, 12, 13, 14, 15, 90, 91), -0.40), "unsure: transcribed again");
        yes(PromptContext.retryCopy(prompt, out(12, 13, 14, 15, 50257), -0.05), "only the prompt again, even sure: transcribed again");
        yes(PromptContext.copiesWhole(prompt, out(12, 13, 14, 15)) && !PromptContext.copiesWhole(prompt, out(12, 13, 14, 90)), "whole copy told apart");
        yes(!PromptContext.retryCopy(prompt, out(12, 13, 14, 15, 90, 91, 92, 93, 94, 95), -2.0), "not a copy: never retried");
        for (String t : new String[]{"お金、お金。", "ここ、お金。", "ここ、ここ、ここ、", "やだ。"})
            yes(PromptContext.fragmentsOnly(t), "magi.330: fragments only: " + t);
        for (String t : new String[]{"ちょっと待ってて。", "お金のまま。", "メダルに変えようね。", "Cảm ơn.", "Cái này, cái này.", "", "  "})
            yes(!PromptContext.fragmentsOnly(t), "magi.330: kept as context: " + t);
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
        System.out.println("all passed");
    }
}
