import java.io.File;
import java.util.*;
import nie.translator.rtranslator.jane.*;
import nie.translator.rtranslator.plamo.PlamoEngine;

/**
 * Setting plamoTpuRead on the desk: PlamoEngine with a second CPU engine in the TPU's place. Whatever the reader does
 * (right, null, an exception, broken numbers, other weights, a stop), the translation is the one without it.
 * Usage: java -Djava.library.path=rtranslator-native/target/release -cp ... ReaderCheck model.gguf [threads]
 */
public class ReaderCheck {
    static int failures = 0;
    static final List<String> log = new ArrayList<>();
    static final String LONG = "昨日の夜は少し熱がありましたので、今朝の朝ご飯は半分くらいしか食べていませんでしたが、お昼の前に測ったら三十六度五分まで下がっていて、本人もお腹が空いたと話していますから、お昼ご飯はいつもどおりに出してください。",
            SHORT = "お茶をください。";

    public static void main(String[] a) throws Exception {
        int threads = a.length > 1 ? Integer.parseInt(a[1]) : 4;
        PlamoEngine other = PlamoEngine.open(new File(a[0]), threads, 1024);
        PlamoEngine e = PlamoEngine.open(new File(a[0]), threads, 1024);
        PlamoEngine.contention = () -> true;   //as beside a recognition: 62 tokens are then enough to go to the TPU
        PlamoEngine.callLog = l -> { if (l.startsWith("plamo_tpu")) { log.add(l); System.out.println("    " + l); } };
        String plain = run(e, LONG), plainShort = run(e, SHORT);
        System.out.println(plain);
        int[] mode = {0};
        PlamoEngine.PromptReader r = new PlamoEngine.PromptReader() {
            public boolean ready() { return mode[0] != 1; }
            public boolean takes(String source) { return mode[0] != 7; }
            public float[][] read(int[] ids, java.util.function.BooleanSupplier stop) {
                if (mode[0] == 2) return null;
                if (mode[0] == 3) throw new UnsatisfiedLinkError("made up");
                //the prompt itself: only LONG is long enough to come here
                try { other.complete(2, PlamoPrompt.build("ja", "ne", LONG, null, null, false), 1, PlamoPrompt.STOPS); } catch (Exception x) { throw new RuntimeException(x); }
                float[][] kv = other.exportPrefix(2, ids.length);
                if (mode[0] == 4) kv[3][5] = Float.NaN;
                if (mode[0] == 5) for (float[] x : kv) for (int i = 0; i < x.length; i += 2) x[i] = -x[i];
                if (mode[0] == 6) kv = Arrays.copyOf(kv, kv.length - 1);
                return kv;
            }
        };
        e.setReader(r);
        step(e, "short stays", SHORT, plainShort, "slower");
        step(e, "first is compared", LONG, plain, "compare");
        step(e, "then used", LONG, plain, "reason=ok");
        mode[0] = 1; step(e, "not open", LONG, plain, "not_ready");
        mode[0] = 2; step(e, "null", LONG, plain, "failed");
        mode[0] = 0; step(e, "works again", LONG, plain, "reason=ok");
        mode[0] = 7; step(e, "a sentence that stays here", LONG, plain, "kept");
        mode[0] = 6; step(e, "a layer short", LONG, plain, "import");
        mode[0] = 0; step(e, "works again", LONG, plain, "reason=ok");
        mode[0] = 4; step(e, "NaN", LONG, plain, "failed");
        mode[0] = 3; step(e, "library error", LONG, plain, "failed:UnsatisfiedLinkError");
        mode[0] = 0; step(e, "two in a row: off", LONG, plain, "refused");
        PlamoEngine f = PlamoEngine.open(new File(a[0]), threads, 1024);
        f.setReader(r);
        mode[0] = 5; step(f, "other weights", LONG, plain, "compare");
        step(f, "other weights: off", LONG, plain, "refused");
        PlamoEngine g = PlamoEngine.open(new File(a[0]), threads, 1024);
        g.setReader(r);
        mode[0] = 0;
        log.clear();
        g.complete(0, PlamoPrompt.build("ja", "ne", LONG, null, null, false), 8, PlamoPrompt.STOPS);
        check(log.isEmpty(), "the conversation's slot is left alone");
        g.close(); f.close(); e.close(); other.close();
        System.out.println(failures == 0 ? "ReaderCheck ok" : failures + " failures");
        if (failures > 0) System.exit(1);
    }

    static void step(PlamoEngine e, String what, String text, String want, String reason) throws Exception {
        e.complete(2, PlamoPrompt.build("ja", "vi", "はい。", null, null, false), 1, PlamoPrompt.STOPS);   //so that the text is not in the cache
        log.clear();
        String got = run(e, text);
        check(want.equals(got), what + ": " + got);
        check(!log.isEmpty() && log.get(0).contains(reason), what + ": reason " + reason);
        System.out.println("  " + what);
    }
    static String run(PlamoEngine e, String text) throws Exception {
        return e.complete(2, PlamoPrompt.build("ja", "ne", text, null, null, false), 24, PlamoPrompt.STOPS);
    }
    static void check(boolean ok, String what) { if (!ok) { failures++; System.out.println("FAIL " + what); } }
}
