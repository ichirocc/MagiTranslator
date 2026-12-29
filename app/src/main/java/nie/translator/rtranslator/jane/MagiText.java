package nie.translator.rtranslator.jane;

/**
 * Settings rustText / rustTextCompare (trials, off): the rules of this package through the shared Rust crate magi-text (the
 * Windows version's rules, one copy for both apps), one function at a time by its Parity kind (tools/Parity.java).
 * compare: the Java's output is used, the Rust's computed beside it and a difference reported (kind only, no text);
 * on: the Rust's output is used, the Java's when Rust has none; both switches on: the same, compared as well.
 * {@link #line} says what ran, also when nothing differed. A switched-off rule (a jane.* property set to false)
 * always runs in Java: the Rust has no such switches.
 */
public final class MagiText {
    public static final int OFF = 0, COMPARE = 1, ON = 2, ON_COMPARE = 3;
    private static volatile int mode = OFF;
    /** a difference in compare mode: (kind, the input) for the caller's log; null: not reported */
    public static volatile java.util.function.BiConsumer<String, String> onDiff;
    private static volatile boolean loaded;
    /** why the mode asked for is not used, null when it is */
    private static volatile String javaOnly;
    /** since the app started: rules asked of the Rust, those it had no output for, those compared, and the differences */
    private static final java.util.concurrent.atomic.AtomicLong ASKED = new java.util.concurrent.atomic.AtomicLong(),
            NONE = new java.util.concurrent.atomic.AtomicLong(), COMPARED = new java.util.concurrent.atomic.AtomicLong(),
            DIFFERENT = new java.util.concurrent.atomic.AtomicLong(), SENTENCES = new java.util.concurrent.atomic.AtomicLong();
    private static long comparedBefore = 0;

    private MagiText() {}

    public interface Rule { String run(); }

    /** Sets the mode (OFF, COMPARE, ON), after the jane.* properties: any rule switched off keeps everything in Java. */
    public static void configure(int m) {
        String off = null;
        for (String k : System.getProperties().stringPropertyNames())
            if (k.startsWith("jane.") && "false".equals(System.getProperty(k))) off = k;
        if (m != OFF && off == null && !loaded) {
            try {
                System.loadLibrary("rtranslator_native");
                loaded = true;
            } catch (Throwable e) {
                loaded = false;
            }
        }
        mode = off == null && loaded ? m : OFF;
        javaOnly = m == OFF || mode != OFF ? null : off != null ? off + " is switched off" : "no Rust library";
    }

    /** the settings rustText and rustTextCompare as a mode */
    public static int wanted(boolean rust, boolean compare) {
        return rust ? compare ? ON_COMPARE : ON : compare ? COMPARE : OFF;
    }

    /** what the trial did since the app started, as one line for the log (numbers only, no text); null when it is off */
    public static String line() {
        String why = javaOnly;
        if (why != null) return "java only: " + why;
        int m = mode;
        if (m == OFF) return null;
        return "used=" + (m == COMPARE ? "java" : "rust") + " asked=" + ASKED + " no_output=" + NONE
                + (m == ON ? " not compared" : " compared=" + COMPARED + " different=" + DIFFERENT + " sentences=" + SENTENCES);
    }

    /** a translation ended: counted when rules were compared since the last one (#338 asks for 1,000 sentences without a
     *  difference; compared= counts the rules, many to a sentence) */
    public static synchronized void sentenceDone() {
        long c = COMPARED.get();
        if (c != comparedBefore) SENTENCES.incrementAndGet();
        comparedBefore = c;
    }
    public static long sentences() { return SENTENCES.get(); }
    public static long differences() { return DIFFERENT.get(); }

    /** whether the Rust's output {@code r} is the one to use */
    static boolean usesRust(int m, Object r) { return r != null && (m == ON || m == ON_COMPARE); }

    /** counts one comparison and reports a difference */
    static void compared(String kind, Object fromJava, Object fromRust, String text) {
        COMPARED.incrementAndGet();
        if (java.util.Objects.equals(fromJava, fromRust)) return;
        DIFFERENT.incrementAndGet();
        java.util.function.BiConsumer<String, String> d = onDiff;
        if (d != null) d.accept(kind, text);
    }

    public static int mode() { return mode; }

    private static native String nativeRun(String kind, String[] fields);

    /** the dictionary {@code id} as the user changed it, whole; null: the built-in one. False: not one the Rust reads */
    static native boolean nativeTable(String id, String text);

    /** the dictionaries of the rules called here that the user can change in Settings; all are class-path resources */
    private static final DictOverlay.Dict[] TABLES = {DictOverlay.ASR_CARE_FIX, DictOverlay.NAME_KANJI, DictOverlay.PLACE_KANJI,
            DictOverlay.NAME_FIX, DictOverlay.ASR_HINT_WORDS, DictOverlay.HINT_WORDS, DictOverlay.PERSON_NAMES, DictOverlay.SURNAMES,
            DictOverlay.GIVEN_NAMES};
    private static volatile long tablesOf = -1;

    /** gives the Rust the user's dictionaries, again after each change (DictOverlay.generation) */
    private static void giveTables() throws java.io.IOException {
        if (tablesOf == DictOverlay.generation()) return;
        synchronized (MagiText.class) {
            long g = DictOverlay.generation();
            if (tablesOf == g) return;
            for (DictOverlay.Dict d : TABLES) {
                String text = null;
                if (!DictOverlay.read(d).isEmpty())
                    try (java.io.BufferedReader r = new java.io.BufferedReader(DictOverlay.open(d.id, MagiText.class.getResourceAsStream("/" + d.path)))) {
                        text = r.lines().collect(java.util.stream.Collectors.joining("\n"));
                    }
                if (!nativeTable(d.id, text)) throw new java.io.IOException(d.id);
            }
            tablesOf = g;
        }
    }

    /** the Rust's output, null when it has none or fails */
    static String rust(String kind, String... fields) {
        for (String f : fields) if (f == null) return null;
        String r;
        try {
            giveTables();
            r = nativeRun(kind, fields);
        } catch (Throwable e) {
            r = null;
        }
        ASKED.incrementAndGet();
        if (r == null) NONE.incrementAndGet();
        return r;
    }

    /** `jv`'s output, or the Rust's for kind `kind` with `fields`, by the mode */
    public static String pick(String kind, Rule jv, String... fields) {
        int m = mode;
        if (m == OFF || java.util.Arrays.asList(fields).contains(null)) return jv.run();   //a null has no form in Rust: nothing to compare
        String r = rust(kind, fields);
        if (m == ON && r != null) return r;
        String j = jv.run();
        if (m != ON) compared(kind, j, r, fields.length > 0 ? fields[0] : "");
        return usesRust(m, r) ? r : j;
    }

    /** {@link #pick} for a rule that says yes ("1") or no */
    static boolean test(String kind, java.util.function.BooleanSupplier jv, String... fields) {
        return mode == OFF ? jv.getAsBoolean() : "1".equals(pick(kind, () -> jv.getAsBoolean() ? "1" : "", fields));
    }

    /** {@link #pick} for a rule whose "no result" is null in Java and "-" in Parity */
    static String pickOrNull(String kind, Rule jv, String... fields) {
        String s = pick(kind, () -> { String v = jv.run(); return v == null ? "-" : v; }, fields);
        return "-".equals(s) ? null : s;
    }
}
