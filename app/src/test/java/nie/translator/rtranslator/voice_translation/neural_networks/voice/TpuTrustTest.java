package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** Runs without Android: when the text from the TPU's encoder is used. */
public class TpuTrustTest {
    private static int failed;

    public static void main(String[] args) throws Exception {
        String a = "お茶を二百ミリ飲みました。", b = "お茶を二百ミリ飲みましたね";
        int s = 0;
        for (int i = 0; i < TpuTrust.NEEDED; i++) { check(!TpuTrust.trusted(s), "not used after " + i + " parts"); s = TpuTrust.next(s, a, b); }
        check(TpuTrust.trusted(s), "used after three parts with nearly the same words");
        check(TpuTrust.next(s, a, "") == s, "decided once");
        s = TpuTrust.next(0, a, "");
        check(!TpuTrust.trusted(s) && !TpuTrust.refused(s), "one part lost: not decided");
        check(TpuTrust.refused(TpuTrust.next(s, a, "全部ちがう言葉がここに並びました")), "two parts that differ: refused");
        for (int i = 0; i < TpuTrust.NEEDED; i++) s = TpuTrust.next(s, a, a);
        check(TpuTrust.trusted(s), "one part that differed, then three the same: used");
        check(TpuTrust.next(0, "", "") == 0 && TpuTrust.next(1, "はい", "はい") == 1, "nothing heard, or two characters, tells nothing");
        check(TpuTrust.refused(TpuTrust.next(TpuTrust.next(0, "", "ありがとうございました"), "", "ご視聴ありがとうございました")), "words where the CPU hears none: refused");
        s = TpuTrust.strike(TpuTrust.NEEDED);
        check(TpuTrust.trusted(s) && TpuTrust.refused(TpuTrust.strike(s)), "the app ended while opening: once goes on, twice refused");
        check(TpuTrust.opened(s) == TpuTrust.NEEDED && TpuTrust.opened(TpuTrust.ONE_BAD + 1) == TpuTrust.ONE_BAD + 1 && TpuTrust.refused(TpuTrust.opened(TpuTrust.REFUSED)),
                "opened well: the ending before is forgotten; a part that differed, or a refusal, is not");

        java.io.File dir = java.nio.file.Files.createTempDirectory("trust").toFile(), f = new java.io.File(dir, "m.same");
        check(TpuTrust.read(f) == 0, "no file: nothing known");
        Thread[] two = new Thread[2];   //the model before a reload and the new one, both still recognising
        for (int i = 0; i < 2; i++) (two[i] = new Thread(() -> { for (int n = 0; n < 200; n++) TpuTrust.update(f, x -> x + 1); })).start();
        for (Thread t : two) t.join();
        check(TpuTrust.read(f) == 400, "two models of one file: no step lost, " + TpuTrust.read(f));
        TpuTrust.update(f, x -> TpuTrust.REFUSED);
        check(TpuTrust.refused(TpuTrust.update(f, x -> TpuTrust.next(x, a, a))), "refused by one, the other does not bring it back");
        check(dir.list().length == 1, "nothing left beside it");
        java.nio.file.Files.write(f.toPath(), new byte[0]);
        check(TpuTrust.read(f) == 0, "an empty file is read as nothing known");
        if (failed > 0) System.exit(1);
    }

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }
}
