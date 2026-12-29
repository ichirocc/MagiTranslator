package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** Runs without Android: when the TPU may tell the voices (setting speakerTpu). */
public class SpeakerTpuTrustTest {
    private static int failed = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        check(SpeakerTpuTrust.chip("Google", "Tensor G5"), "the chip the file is for");
        check(!SpeakerTpuTrust.chip("Google", "Tensor G4") && !SpeakerTpuTrust.chip("QTI", "SM8750") && !SpeakerTpuTrust.chip("unknown", null), "no other chip");

        SpeakerTpuTrust t = new SpeakerTpuTrust();
        check(!t.off() && !t.compared(), "not compared at the start");
        check(t.compared(0.9996f) && t.compared() && !t.off(), "near to the CPU: used");
        t = new SpeakerTpuTrust();
        check(!t.compared(0.98f) && t.off(), "unlike the CPU: not used again");
        t = new SpeakerTpuTrust();
        check(!t.compared(-2f) && !t.off() && !t.compared(), "not worked out: the next recording tries again");
        check(!t.compared(-2f) && t.off(), "not worked out twice: not used again");
        t = new SpeakerTpuTrust();
        check(!t.compared(Float.NaN) && !t.compared(), "not a number is not near");

        t = new SpeakerTpuTrust();
        t.worked(false); t.worked(true); t.worked(false);
        check(!t.off(), "one failure between good runs is let pass");
        t.worked(false);
        check(t.off(), "two failures in a row: the CPU from now on");
        if (failed > 0) { System.out.println(failed + " FAILED"); System.exit(1); }
        System.out.println("all ok");
    }
}
