package nie.translator.rtranslator.voice_translation.neural_networks.translation;

public class SpeedVsNanoTest {
    public static void main(String[] a) {
        SpeedVsNano.reset();
        String l = SpeedVsNano.add("ja->ne", "plamo", 3000, 20);
        if (!l.contains("plamo=150ms/char(n=1)") || !l.contains("no nano")) throw new AssertionError(l);
        l = SpeedVsNano.add("ja->ne", "nano", 2000, 20);
        if (!l.contains("ratio=1.50 slower_than_nano")) throw new AssertionError(l);
        l = SpeedVsNano.add("ja->ne", "plamo", 600, 20);   //plamo mean 3600/40 = 90 vs nano 100
        if (!l.contains("ratio=0.90 nano_level")) throw new AssertionError(l);
        System.out.println("ALL PASSED");
    }
}
