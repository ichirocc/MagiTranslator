package nie.translator.rtranslator.tools;

public class ConversationLogTest {
    static int failures = 0;
    static void check(boolean ok, String what) { if (!ok) { failures++; System.out.println("FAIL " + what); } else System.out.println("ok   " + what); }

    public static void main(String[] a) throws Exception {
        String vi = "12-06 19:06:11.287 12328 12429 I result  : result: Cho người khác chi đầy người một cân";
        String sc = "12-06 19:06:11.287 12328 12429 I score   : score: -0.6177153941440973";
        String ja = "12-06 19:06:11.287 12328 12429 I result  : result (gemini): 入浴の介助をお願いします";
        String tr = "12-06 19:06:19.664 12328 12595 I result  : Translation output (vi->ja): 他人に  <= input: Cho";
        String dr = "12-06 19:10:13.730 12328 12429 I result  : dropped: too unsure (score -2.0 < -2.0)";
        String in = "12-06 19:06:11.292 12328 12595 I result  : Translation input: Cho người";
        String pr = "12-06 19:06:23.149 12328 12429 I result  : prompted with 11 tokens (names and previous part)";
        String perf = "12-06 19:06:11.291 12328 12429 I performance: SPEECH RECOGNITION DONE IN: 724ms";
        String red = "12-06 19:06:11.287 12328 12429 I result  : result: <redacted 36 chars>";
        check(ConversationLog.keep(vi), "vi recognition kept");
        check(ConversationLog.keep("12-06 19:06:11.287 12328 12429 I result  : audio: Download/MagiTranslator/asr_x_vi.m4a"), "audio name kept");
        check(ConversationLog.keep(ja), "gemini ja kept");
        check(ConversationLog.keep(sc), "score kept");
        check(ConversationLog.keep(tr), "translation kept");
        check(ConversationLog.keep(dr), "drop kept");
        check(!ConversationLog.keep(in) && !ConversationLog.keep(pr) && !ConversationLog.keep(perf), "other lines not kept");
        check(!ConversationLog.keep(red), "redacted not kept");
        java.io.File d = java.nio.file.Files.createTempDirectory("conv").toFile();
        ConversationLog.init(d);
        ConversationLog.offer(vi, false);
        check(ConversationLog.tail(10).isEmpty(), "nothing saved with text off");
        ConversationLog.offer(vi, true); ConversationLog.offer(perf, true); ConversationLog.offer(tr, true);
        String t = ConversationLog.tail(10);
        check(t.contains("Cho người khác") && t.contains("他人に") && !t.contains("SPEECH"), "saved in order: " + t);
        StringBuilder big = new StringBuilder(vi);
        while (big.length() < 2000) big.append('x');
        for (int i = 0; i < 600; i++) ConversationLog.offer(big + " " + i, true);
        check(new java.io.File(d, ConversationLog.FILE + ".old").isFile(), "rotated past 1 MB");
        check(ConversationLog.tail(1).contains(" 599"), "newest last");
        ConversationLog.clear();
        check(ConversationLog.tail(10).isEmpty(), "cleared");
        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
