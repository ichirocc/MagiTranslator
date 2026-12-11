package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;

/** magi.240 (plain Java, run by the release workflow): names favoured in Parakeet's decoding */
public class ParakeetHotwordsTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    public static void main(String[] args) {
        //0 <unk>, 1 ▁, 2 り, 3 な, 4 ちゃん, 5 ▁り, 6 は, 7 い, 8 古, 9 田, 10 古田
        String[] vocab = {"<unk>", "▁", "り", "な", "ちゃん", "▁り", "は", "い", "古", "田", "古田"};
        ParakeetHotwords h = new ParakeetHotwords(Arrays.asList("りなちゃん", "古田", "は", "Zed"), vocab);
        yes(h.size() == 2, "one-character and unknown names left out: " + h.size());
        int n = vocab.length + 1;   //blank last
        float[] flat = new float[n];
        float[] b = h.boosted(flat, n);
        yes(b[2] == ParakeetHotwords.START && b[5] == ParakeetHotwords.START, "first piece (and its word-start form) +START");
        yes(b[10] == ParakeetHotwords.START && b[8] == 0, "longest piece: 古田 is one piece");
        yes(flat[2] == 0, "the model's logits untouched (the score stays its own)");
        h.emitted(5);   //▁り
        b = h.boosted(flat, n);
        yes(b[3] == ParakeetHotwords.CONTINUE, "after り: な +CONTINUE");
        h.emitted(6);   //は: the name broken off
        b = h.boosted(flat, n);
        yes(b[3] == 0 && b[2] == ParakeetHotwords.START, "broken off: back to the start");
        h.emitted(2); h.emitted(3); h.emitted(4);   //りなちゃん complete
        b = h.boosted(flat, n);
        yes(b[4] == 0 && b[2] == ParakeetHotwords.START, "complete: starts again");
        //a near tie is decided by the name, a clear choice is not
        float[] near = new float[n]; near[6] = 0.5f; near[2] = 0f;
        float[] nb = h.boosted(near, n);
        yes(nb[2] > nb[6], "near tie (0.5): the name's piece wins");
        float[] clear = new float[n]; clear[6] = 3f;
        float[] cb = h.boosted(clear, n);
        yes(cb[6] > cb[2], "clear choice (3.0): kept");
        // ---- magi.242: terms, continued only ----
        //11 褥, 12 瘡, 13 ▁褥
        String[] v2 = {"<unk>", "\u2581", "り", "な", "ちゃん", "\u2581り", "は", "い", "古", "田", "古田", "褥", "瘡", "\u2581褥"};
        ParakeetHotwords t = new ParakeetHotwords(java.util.Collections.<String>emptyList(), Arrays.asList("褥瘡", "は", "古田"), v2);
        yes(t.terms() == 1, "terms of one piece or one character left out: " + t.terms());
        int n2 = v2.length + 1;
        float[] f2 = new float[n2];
        yes(t.boosted(f2, n2) == f2, "a term's first piece is not pushed");
        t.emitted(13);   //▁褥
        yes(t.boosted(f2, n2)[12] == ParakeetHotwords.CONTINUE, "begun (word-start form): 瘡 +CONTINUE");
        t.emitted(12);
        yes(t.boosted(f2, n2) == f2, "complete: nothing pushed");
        t.emitted(11); t.emitted(6);
        yes(t.boosted(f2, n2) == f2, "broken off: nothing pushed");
        java.util.List<String> many = new java.util.ArrayList<>();
        for (int i = 0; i < 900; i++) many.add("褥瘡" + "褥瘡".substring(0, i % 2 + 1) + i);
        yes(new ParakeetHotwords(java.util.Collections.<String>emptyList(), many, v2).terms() <= ParakeetHotwords.MAX_TERMS, "at most " + ParakeetHotwords.MAX_TERMS + " terms");
        // ---- magi.266: one bonus per piece, not one per name / term ----
        ParakeetHotwords same = new ParakeetHotwords(Arrays.asList("りな", "りい", "りは"), vocab);
        yes(same.boosted(flat, n)[2] == ParakeetHotwords.START, "three names sharing り: +START once, not 3x: " + same.boosted(flat, n)[2]);
        ParakeetHotwords st = new ParakeetHotwords(java.util.Collections.<String>emptyList(), Arrays.asList("褥瘡い", "褥瘡な", "褥瘡は"), v2);
        st.emitted(11);
        yes(st.boosted(f2, n2)[12] == ParakeetHotwords.CONTINUE, "three terms continuing with 瘡: +CONTINUE once: " + st.boosted(f2, n2)[12]);
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
