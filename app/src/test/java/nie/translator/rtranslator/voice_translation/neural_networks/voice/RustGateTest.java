package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Random;

/** the gate of Rust (flow::gate) against NoiseGate + GateRelief: java RustGateTest [path of the native library] */
public class RustGateTest {
    public static void main(String[] a) {
        if (RustGate.create(false, 2.5) != null) throw new AssertionError("off: none");
        if (a.length == 0) {
            if (RustGate.create(true, 2.5) != null) throw new AssertionError("no native library: none");
            System.out.println("ALL PASSED (without the native library)");
            return;
        }
        System.load(a[0]);
        Random r = new Random(7);
        int blocks = 0, different = 0, relieved = 0, near = 0;
        for (int room = 0; room < 1500; room++) {
            double ratio = r.nextBoolean() ? NoiseGate.NEAR_SPEECH_RATIO : NoiseGate.GROUP_SPEECH_RATIO;
            boolean button = r.nextInt(4) != 0;
            NoiseGate gate = new NoiseGate(ratio);
            GateRelief relief = new GateRelief();
            RustGate rust = RustGate.create(true, ratio);
            double level = 0, voice = 0, swing = 0, talk = 0;
            for (int i = 0; i < 1200; i++) {
                if (i % 300 == 0) { level = Math.exp(3 + r.nextDouble() * 5); voice = 1 + r.nextDouble() * 2; swing = r.nextDouble() * r.nextDouble(); talk = r.nextDouble(); }
                if (r.nextInt(900) == 0) { gate.reset(); relief.reset(); rust.reset(); }
                if (r.nextInt(900) == 0) { double cap = r.nextBoolean() ? Double.POSITIVE_INFINITY : 200 + r.nextInt(1500); gate.setMaxThreshold(cap); rust.setCap(cap); }
                boolean v = r.nextDouble() < talk;
                double x = level * (v ? voice : 1) * (1 + swing * (r.nextDouble() - .5));
                if (r.nextInt(200) == 0) x = 0;
                boolean java = button ? relief.near(x, gate) : gate.isNear(x), answer = rust.near(x, button, java);
                blocks++;
                if (java != answer) different++;
                if (java) near++;
                if (relief.active()) relieved++;
                if (r.nextInt(20) == 0) continue;
                if (button) { gate.observe(x, v); relief.read(x, v, java, gate); } else gate.observe(x);
                rust.observe(x, button && v, java, button);
            }
            rust.release();
            rust.observe(1, true, true, true);
            if (!rust.near(1, true, true)) throw new AssertionError("released: the answer of Java");
        }
        System.out.println("blocks " + blocks + ", near " + near + ", with relief " + relieved + ", different " + different + RustGate.line());
        if (different != 0 || relieved == 0) throw new AssertionError("different");
        System.out.println("ALL PASSED");
    }
}
