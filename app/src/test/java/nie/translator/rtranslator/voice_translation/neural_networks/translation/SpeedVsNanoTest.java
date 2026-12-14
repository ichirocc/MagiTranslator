package nie.translator.rtranslator.voice_translation.neural_networks.translation;

public class SpeedVsNanoTest {
    static void is(boolean ok, String l) { if (!ok) throw new AssertionError(l); System.out.println("ok   " + l); }

    public static void main(String[] a) {
        SpeedVsNano.reset();
        String l = SpeedVsNano.add("ja->ne", "plamo", 3000, 20);
        is(l.contains("plamo=150ms/char(n=1)") && l.contains("no nano"), l);
        l = SpeedVsNano.add("ja->ne", "nano", 2000, 20);
        is(!l.contains("ratio"), l);
        l = SpeedVsNano.add("ja->ne", "plamo", 600, 20);   //plamo 3600/40 = 90 ms/char vs nano 100
        is(l.contains("ratio=0.90 nano_level"), l);
        l = SpeedVsNano.asr("ja", "parakeet", 1500, 5000);
        is(l.contains("this=parakeet 30rtf%") && l.contains("no gemini"), l);
        SpeedVsNano.asr("ja", "gemini", 1000, 5000);
        l = SpeedVsNano.asr("ja", "parakeet", 1500, 5000);
        is(l.contains("ratio=1.50 slower_than_nano") && !l.contains("ms/char"), l);
        System.out.println("ALL PASSED");
    }
}
