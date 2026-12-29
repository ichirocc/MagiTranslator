package nie.translator.rtranslator.settings;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/** switches that are on and do nothing (plain Java, run by the release workflow from the repository root) */
public class TrialOverlapTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }
    static Predicate<String> on(String... keys) { Set<String> s = new HashSet<>(Arrays.asList(keys)); return s::contains; }

    public static void main(String[] args) throws Exception {
        yes("micBeamform".equals(TrialOverlap.blockedBy("rustMic", on("rustMic", "micBeamform")))
                && TrialOverlap.blockedByOn("rustMic", on("rustMic", "micBeamform")), "two microphones: the Rust microphone is not used");
        yes(TrialOverlap.blockedBy("rustMic", on("rustMic")) == null, "alone it works");
        yes(TrialOverlap.blockedBy("rustMic", on("micBeamform")) == null, "off: nothing to say");
        yes("rustMic".equals(TrialOverlap.blockedBy("rustMicUnprocessed", on("rustMicUnprocessed")))
                && !TrialOverlap.blockedByOn("rustMicUnprocessed", on("rustMicUnprocessed")), "its parent is off");
        yes("tvSkip".equals(TrialOverlap.blockedBy("rustMicUnprocessed", on("rustMicUnprocessed", "rustMic", "tvSkip"))), "and beside the TV trial");
        yes(TrialOverlap.line(on("rustMic", "parakeetCtcCheck", "ctcDigitFill", "speculateAsr", "endAtSentence")) == null, "all at work: no line");
        yes("rustMic(micBeamform on) rustMicUnprocessed(micBeamform on) capWholeNow(capPartJoin off)".equals(
                TrialOverlap.line(on("rustMic", "rustMicUnprocessed", "micBeamform", "capWholeNow"))), "the line for the log");

        yes(!TrialOverlap.geminiHearsJapanese(on("geminiJaAsr", "parakeetJa")), "Parakeet hears Japanese: Gemini is not loaded");
        yes(TrialOverlap.geminiHearsJapanese(on("geminiJaAsr", "parakeetJa", "asrCompareJa"))
                && TrialOverlap.geminiHearsJapanese(on("geminiJaAsr")) && !TrialOverlap.geminiHearsJapanese(on("asrCompareJa")), "compared, or Gemini alone: loaded");

        String xml = new String(Files.readAllBytes(Paths.get("app/src/main/res/xml/preferences_trials.xml")), StandardCharsets.UTF_8);
        boolean rows = true;
        for (String[] r : TrialOverlap.RULES)
            for (String k : new String[]{r[0], r[2]})
                if (!xml.contains("android:key=\"" + k + "\"")) { rows = false; System.out.println("not on the trial screen: " + k); }
        yes(rows, "every switch of the rules is a row of the trial screen (its title is shown)");
        yes(TrialOverlap.about("micBeamform") && !TrialOverlap.about("numberRepair") && !TrialOverlap.about(null), "which changes matter");
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
