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
    /** why rustTextCompare is on but nothing is compared now (a warm phone, the noise reduction); null: not resting */
    private static volatile String resting;
    /** since the app started: rules asked of the Rust, those it had no output for, those compared, and the differences */
    private static final java.util.concurrent.atomic.AtomicLong ASKED = new java.util.concurrent.atomic.AtomicLong(),
            NONE = new java.util.concurrent.atomic.AtomicLong(), COMPARED = new java.util.concurrent.atomic.AtomicLong(),
            DIFFERENT = new java.util.concurrent.atomic.AtomicLong(), SENTENCES = new java.util.concurrent.atomic.AtomicLong();
    private static long comparedBefore = 0;

    /** kept over restarts for one version of the app (keepIn): the comparisons, the differences, and the differences of each kind */
    private static final java.util.concurrent.atomic.AtomicLong ALL_COMPARED = new java.util.concurrent.atomic.AtomicLong(),
            ALL_DIFFERENT = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong> ALL_KINDS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Object KEEP = new Object();
    private static java.io.File kept;
    private static String keptFor;
    /** comparisons between two writes of the file; a difference is written at once */
    private static final int KEEP_EVERY = 256;

    private MagiText() {}

    /**
     * Keeps the counts of the comparisons in {@code file} (numbers and kinds of rules, no text; a place outside the backup), so
     * that they outlive the app: what the file holds for this {@code version} is added, another version's is dropped (its
     * rules were others). A second call for the same file changes nothing.
     */
    public static void keepIn(java.io.File file, String version) {
        synchronized (KEEP) {
            if (file == null || version == null || file.equals(kept) && version.equals(keptFor)) return;
            kept = file;
            keptFor = version;
            try {
                java.util.List<String> l = java.nio.file.Files.readAllLines(file.toPath(), java.nio.charset.StandardCharsets.UTF_8);
                if (l.size() < 3 || !l.get(0).equals(version)) return;
                long compared = Long.parseLong(l.get(1)), different = Long.parseLong(l.get(2));
                java.util.Map<String, Long> kinds = new java.util.HashMap<>();
                for (String row : l.subList(3, l.size())) {
                    int tab = row.indexOf('\t');
                    if (tab > 0) kinds.put(row.substring(0, tab), Long.parseLong(row.substring(tab + 1)));
                }
                ALL_COMPARED.addAndGet(compared);
                ALL_DIFFERENT.addAndGet(different);
                for (java.util.Map.Entry<String, Long> k : kinds.entrySet()) kind(k.getKey()).addAndGet(k.getValue());
            } catch (java.io.IOException | RuntimeException e) {
                // no file yet, or one that cannot be read: counted from here
            }
        }
    }

    private static java.util.concurrent.atomic.AtomicLong kind(String kind) {
        return ALL_KINDS.computeIfAbsent(kind, k -> new java.util.concurrent.atomic.AtomicLong());
    }

    private static void keep() {
        synchronized (KEEP) {
            if (kept == null) return;
            StringBuilder b = new StringBuilder(keptFor).append('\n').append(ALL_COMPARED).append('\n').append(ALL_DIFFERENT).append('\n');
            for (java.util.Map.Entry<String, java.util.concurrent.atomic.AtomicLong> k : new java.util.TreeMap<>(ALL_KINDS).entrySet())
                b.append(k.getKey()).append('\t').append(k.getValue()).append('\n');
            try {
                java.io.File next = new java.io.File(kept.getPath() + ".next");
                java.nio.file.Files.write(next.toPath(), b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                java.nio.file.Files.move(next.toPath(), kept.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.io.IOException | RuntimeException e) {
                // not kept this time: the counts of this run stay in memory
            }
        }
    }

    /**
     * The comparisons of this version of the app, also from before a restart, as one line for the screen and the log (numbers
     * and kinds of rules, no text): 比べ 12,345 回、違い 2（finish_ne 1、tone 1）. Null before keepIn.
     */
    public static String totals() {
        synchronized (KEEP) {
            if (kept == null) return null;
            keep();
            StringBuilder b = new StringBuilder(keptFor).append("：比べ ").append(String.format(java.util.Locale.ROOT, "%,d", ALL_COMPARED.get()))
                    .append(" 回、違い ").append(String.format(java.util.Locale.ROOT, "%,d", ALL_DIFFERENT.get()));
            String between = "（";
            for (java.util.Map.Entry<String, java.util.concurrent.atomic.AtomicLong> k : new java.util.TreeMap<>(ALL_KINDS).entrySet()) {
                b.append(between).append(k.getKey()).append(' ').append(k.getValue());
                between = "、";
            }
            return between.equals("（") ? b.toString() : b.append('）').toString();
        }
    }

    /** for the tests: as before keepIn, nothing counted */
    static void forget() {
        synchronized (KEEP) {
            kept = null;
            keptFor = null;
            ALL_COMPARED.set(0);
            ALL_DIFFERENT.set(0);
            ALL_KINDS.clear();
        }
    }

    public interface Rule { String run(); }

    /** Sets the mode (OFF, COMPARE, ON), after the jane.* properties: any rule switched off keeps everything in Java. */
    public static void configure(int m) { configure(m, null); }

    /** as {@link #configure(int)}; {@code rest}: why the comparison the setting asks for is left out of {@code m} now */
    public static void configure(int m, String rest) {
        resting = rest;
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
        String rest = resting;
        if (m == OFF) return rest == null ? null : "not compared: " + rest;
        return "used=" + (m == COMPARE ? "java" : "rust") + " asked=" + ASKED + " no_output=" + NONE
                + (m == ON ? " not compared" + (rest == null ? "" : ": " + rest)
                        : " compared=" + COMPARED + " different=" + DIFFERENT + " sentences=" + SENTENCES);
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
        long all = ALL_COMPARED.incrementAndGet();
        if (java.util.Objects.equals(fromJava, fromRust)) {
            if (all % KEEP_EVERY == 0) keep();
            return;
        }
        DIFFERENT.incrementAndGet();
        ALL_DIFFERENT.incrementAndGet();
        kind(kind).incrementAndGet();
        keep();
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
    static void giveTables() throws java.io.IOException {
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

    /** {@link #pick} when the Rust has answered: {@code r}, null for none */
    static String chosen(String kind, String r, Rule jv) {
        int m = mode;
        if (m == ON && r != null) return r;
        String j = jv.run();
        if (m != OFF && m != ON) compared(kind, j, r, "");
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
