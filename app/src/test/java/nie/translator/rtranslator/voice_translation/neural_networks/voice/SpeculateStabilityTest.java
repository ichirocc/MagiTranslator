package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** magi.413: the agreement of a text heard ahead with the final text (numbers for the log, nothing shown) */
public class SpeculateStabilityTest {
    static int failed = 0;
    static void eq(Object want, Object got, String what) {
        if (want == null ? got != null : !want.equals(got)) { System.out.println("FAIL " + what + ": " + got + " (want " + want + ")"); failed++; }
        else System.out.println("ok " + what);
    }

    static String r(String spec, String fin) {
        SpeculateStability.Result x = SpeculateStability.compare(spec, fin);
        return SpeculateStability.three(x.half()) + " " + SpeculateStability.three(x.full()) + " " + x.commonPrefix
                + " " + x.specLen + "/" + x.halfLen + "/" + x.finalLen;
    }

    public static void main(String[] a) {
        // half full lcp spec/half/final
        eq("1.000 1.000 8 8/4/8", r("今日は寒いですね", "今日は寒いですね"), "the same text");
        eq("1.000 1.000 7 7/4/15", r("今日は寒いです", "今日は寒いですね。明日も寒いです。"), "the final text goes on: all of it stays");
        eq("1.000 0.714 5 7/4/11", r("今日は寒いです", "今日は寒いので、帰ります。"), "the end is rewritten, the first half stays");
        eq("0.750 0.857 0 7/4/7", r("教室に行きます", "居室に行きます"), "one character of the first half replaced");
        eq("0.000 0.000 0 4/2/4", r("あいうえ", "かきくけ"), "nothing in common");
        eq("1.000 0.500 4 8/4/4", r("今日は寒いですね", "今日は寒"), "heard ahead longer than the final text");
        // anchored at the start: text added in front of the final text counts as edits (on screen the text would shift)
        eq("0.250 0.571 0 7/4/10", r("今日は寒いです", "えーと今日は寒いです"), "a filler in front of the final text lowers the half");
        eq("0.500 0.750 0 4/2/5", r("abcd", "xabcd"), "one character in front");
        // empty sides
        eq("-1 -1 0 0/0/5", r("", "こんにちは"), "nothing heard ahead: not defined");
        eq("-1 -1 0 0/0/0", r(null, null), "null on both sides");
        eq("-1 -1 0 0/0/2", r("。、 ！", "はい"), "punctuation only is nothing");
        eq("-1 -1 0 0/0/1", r("\u0301\u0301", "a"), "combining marks only is nothing");
        eq("0.000 0.000 0 2/1/0", r("はい", ""), "final text empty: all of it rewritten");
        eq("0.000 0.000 0 2/1/0", r("はい", null), "final text null");
        // normalisation
        eq("1.000 1.000 6 6/3/6", r("はい、 そうです。", "はい　そうです"), "punctuation, space, full-width space ignored");
        eq("1.000 1.000 5 5/3/5", r("ＡＢＣ１５", "abc15"), "full-width letters and digits, case");
        eq("1.000 1.000 4 4/2/4", r("ﾃｽﾄ1", "テスト１"), "half-width katakana");
        eq("1.000 1.000 5 5/3/5", r("cảm ơn", "ca\u0309m o\u031Bn"), "Vietnamese accents composed or not");
        // surrogate pairs: 𠮷 (U+20BB7) is one character, and is not cut in two
        eq("1.000 1.000 3 3/2/5", r("𠮷野家", "𠮷野家です"), "a surrogate pair counts once");
        eq("0.500 0.667 0 3/2/3", r("𠮷野家", "吉野家"), "a surrogate pair replaced is one edit");
        // Devanagari: नमस्ते = न म स ् त े (6 code points); the half (3) would end before the virama and is moved past it
        eq(6, SpeculateStability.normalise("नमस्ते").length, "Devanagari counted in code points, marks kept");
        eq(4, SpeculateStability.halfLength(SpeculateStability.normalise("नमस्ते")), "the half does not end between स and its virama");
        eq("1.000 1.000 6 6/4/6", r("नमस्ते", "नमस्ते।"), "Devanagari, danda ignored");
        eq("0.750 0.833 3 6/4/6", r("नमस्ते", "नमस्ते".replace('\u094D', '\u093F')), "a mark replaced is one edit");
        eq("1.000 1.000 4 4/4/4", r("क\u200Dष\u093E\u0902", "कषां"), "ZWJ dropped; the half moves past both marks");
        eq(1, SpeculateStability.halfLength(SpeculateStability.normalise("a")), "one character: the half is it");
        eq(0, SpeculateStability.halfLength(new int[0]), "empty: half 0");
        // long texts are bounded
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5000; i++) sb.append('あ');
        eq(SpeculateStability.MAX_CHARS, SpeculateStability.compare(sb.toString(), sb.toString()).specLen, "long text cut at the bound");
        // the log's numbers
        eq("half=1.000 full=0.714 lcp=5 spec_len=7 half_len=4 final_len=11",
                SpeculateStability.compare("今日は寒いです", "今日は寒いので、帰ります。").numbers(), "numbers of the log line");
        eq("half=-1 full=-1 lcp=0 spec_len=0 half_len=0 final_len=2", SpeculateStability.compare("", "はい").numbers(), "not defined is -1");
        // the same audio at the start
        float[] whole = new float[1000];
        for (int i = 0; i < whole.length; i++) whole[i] = (float) Math.sin(i * 0.37) * 0.5f;
        float[] ahead = java.util.Arrays.copyOf(whole, 600);
        float[] p = SpeculateStability.probes(ahead);
        eq(true, SpeculateStability.startsWith(whole, ahead.length, p), "the recording starts with the audio heard ahead");
        eq(true, SpeculateStability.startsWith(ahead, ahead.length, p), "the same length");
        float[] other = new float[1000];
        for (int i = 0; i < other.length; i++) other[i] = (float) Math.cos(i * 0.11) * 0.5f;
        eq(false, SpeculateStability.startsWith(other, ahead.length, p), "another recording");
        eq(false, SpeculateStability.startsWith(java.util.Arrays.copyOf(whole, 300), ahead.length, p), "a shorter recording");
        eq(false, SpeculateStability.startsWith(null, 600, p), "no audio");
        eq(false, SpeculateStability.startsWith(whole, 0, SpeculateStability.probes(new float[0])), "nothing heard ahead");
        eq(true, SpeculateStability.startsWith(new float[]{0.25f}, 1, SpeculateStability.probes(new float[]{0.25f})), "one sample");
        if (failed > 0) { System.out.println(failed + " FAILED"); System.exit(1); }
        System.out.println("SpeculateStabilityTest passed");
    }
}
