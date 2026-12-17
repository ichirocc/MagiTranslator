package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** magi.372: plain-Java checks of SceneControl (run by CI) */
public class SceneControlTest {
    private static int failed = 0;

    private static void eq(Object want, Object got, String what) {
        if (want == null ? got != null : !want.equals(got)) { failed++; System.out.println("FAIL " + what + ": " + got + " (want " + want + ")"); }
        else System.out.println("ok " + what);
    }

    public static void main(String[] a) {
        SceneControl c = new SceneControlProbe().c;
        eq(false, c.update("vehicle"), "one vehicle part: not yet");
        eq(true, c.update("vehicle"), "two in a row: vehicle");
        eq(150.0, c.highPassHz(), "vehicle high-pass");
        eq(Double.POSITIVE_INFINITY, c.gateCap(), "no gate cap in a vehicle");
        eq(false, c.update("noisy"), "less rumble after the filter: one part does not leave");
        eq(false, c.update("vehicle"), "back to vehicle: stays");
        eq(false, c.update("noisy"), "1 against");
        eq(false, c.update("quiet"), "2 against");
        eq(true, c.update("noisy"), "3 against: back to the default");
        eq(80.0, c.highPassHz(), "default high-pass");
        c.update("voices");
        eq("voices", c.update("voices") ? c.active() : "none", "voices after two parts");
        eq(1200.0, c.gateCap(), "voices gate cap");
        c.update("vehicle"); c.update("vehicle");
        eq("voices", c.active(), "two other parts: still voices");
        eq(true, c.update("vehicle"), "third: straight to vehicle (it had two in a row)");
        eq("vehicle", c.active(), "vehicle");
        int v = c.version();
        c.reset();
        eq("default", c.active(), "reset");
        eq(v + 1, c.version(), "reset counted as a change");
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
    }

    /** a fresh instance (the app uses get()) */
    static final class SceneControlProbe {
        final SceneControl c;
        SceneControlProbe() {
            try {
                java.lang.reflect.Constructor<SceneControl> k = SceneControl.class.getDeclaredConstructor();
                k.setAccessible(true);
                c = k.newInstance();
            } catch (Exception e) { throw new RuntimeException(e); }
        }
    }
}
