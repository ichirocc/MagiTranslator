package nie.translator.rtranslator.plamo;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import nie.translator.rtranslator.jane.TextCompletion;

/**
 * PLaMo 3 Translate (GGUF) running on the CPU in the Rust engine (rtranslator-native/src/plamo).
 * One instance holds the model (memory-mapped) and one context; calls are serialised.
 */
public final class PlamoEngine implements TextCompletion, Closeable {
    private static volatile boolean libraryLoaded;

    /** Loads the native library; false when the library is missing or the CPU cannot run it. */
    public static synchronized boolean loadLibrary() {
        if (libraryLoaded) return true;
        if (!CpuFeatures.canRunEngine()) return false;
        try {
            System.loadLibrary("rtranslator_native");
            libraryLoaded = true;
        } catch (UnsatisfiedLinkError e) {
            libraryLoaded = false;
        }
        return libraryLoaded;
    }

    /** Big and middle cores (the slowest cluster left out). */
    public static int performanceCores() {
        return loadLibrary() ? Math.max(1, nativePerformanceCores()) : 1;
    }

    /**
     * The threads of a translation unless told otherwise. Pixel 10 Pro XL, speed test of magi.691, cool phone, two
     * sentences: 3 threads 6232 ms, 4: 3953, 5: 3461, 6: 3296 (magi.581: 6 took 23% less than 4).
     */
    static final int MOST_THREADS = 6;
    /** the most of them while the noise reduction works, which falls behind when the cores are full (device magi.677), and
     *  while nobody watches the heat (setting thermalProfile off) */
    static final int BESIDE_THREADS = 4;

    static int defaultThreads(int cores) { return Math.max(1, Math.min(cores, MOST_THREADS)); }

    /** the cap for the native engine: {@code asked} with {@link #setThreadCap} (0: none), {@code reducing}: the noise reduction works */
    static int cap(int asked, boolean reducing) {
        int c = asked > 0 ? asked : BESIDE_THREADS;
        return reducing ? Math.min(c, BESIDE_THREADS) : c;
    }

    /** a translation of {@code threads} beside a recognition: two cores, or with cpuThreadBudget half of them, left free */
    static int threadsBeside(int threads, int cores, boolean budget) {
        return Math.min(threads, Math.max(2, budget ? cores / 2 : cores - 2));
    }

    private long handle;
    public final int contextTokens;

    private PlamoEngine(long handle, int contextTokens) {
        this.handle = handle;
        this.contextTokens = contextTokens;
    }

    /**
     * @param threads 0 = {@link #defaultThreads}
     * @param contextTokens prompt + translation budget (PFML3 header, history, glossary, text, output)
     */
    public static PlamoEngine open(File gguf, int threads, int contextTokens) throws IOException {
        if (!loadLibrary()) throw new IOException("PLaMo engine not available on this device");
        if (!gguf.isFile()) throw new IOException("model file missing");
        int t = threads > 0 ? threads : defaultThreads(performanceCores());
        long h = nativeLoad(gguf.getAbsolutePath(), t, contextTokens);
        if (h == 0) throw new IOException("cannot load the PLaMo model");
        PlamoEngine e = new PlamoEngine(h, contextTokens);
        e.threads = t;
        e.threadsNow = t;
        capToNative();
        return e;
    }

    /** magi.401: setting cpuThreadBudget (Translator sets it): recognition and translation at once use half the cores each */
    public static volatile boolean threadBudget = false;

    /** the threads the engine was opened with (logged with each translation) */
    private int threads;
    /** magi.212: the threads set for the calls now (fewer while {@link #contention} says so) */
    private int threadsNow;
    /** magi.212: true while speech recognition runs (Translator sets it): calls then use fewer threads */
    public static volatile java.util.function.BooleanSupplier contention;
    /** magi.224: true while a translation generates (not a one-token warm-up): speech recognition waits for it */
    public static volatile boolean generating = false;
    /** setting thermalProfile (CpuSplit sets it): told after {@link #generating} changed; null: nobody asks */
    public static volatile Runnable generatingChanged;
    private static void setGenerating(boolean now) {
        generating = now;
        Runnable r = generatingChanged;
        if (r != null) r.run();
    }
    public int threads() { return threads; }
    /** the threads of a translation that begins now */
    public int threadsAlone() { return under(threads, capNow); }
    /** magi.421 (BUG-10, log only): the threads set now, and whether a call since {@link #resetContended()} ran on fewer */
    public int threadsNow() { return threadsNow; }
    /** the threads of the last call that wrote a translation: threadsNow is also set by reading ahead and one-token calls after it */
    private volatile int genThreads;
    /** the cap the native engine has now ({@link #cap}), and the lowest one while the last translation was
     *  written: the engine computes on fewer threads than threadsNow under a cap, and the log said the larger count */
    private static volatile int capNow = BESIDE_THREADS, lowCap;
    private static int under(int threads, int cap) { return cap > 0 ? Math.min(threads, cap) : threads; }
    public int genThreads() { return genThreads > 0 ? genThreads : threadsNow; }
    private volatile boolean contended = false;
    public boolean contended() { return contended; }
    public void resetContended() { contended = false; }

    /** Slots of the context, each {@link #contextTokens} long: one per translation direction and one for retries
     *  without the conversation (engine.rs SLOTS) */
    public static final int SLOTS = 3;

    @Override
    public String complete(String prompt, int maxTokens, String... stops) throws IOException {
        return complete(0, prompt, maxTokens, stops);
    }

    /** Like {@link #complete(String, int, String...)} in the given slot (keeps that slot's prefix cache). */
    public synchronized String complete(int slot, String prompt, int maxTokens, String... stops) throws IOException {
        return complete(slot, prompt, maxTokens, (java.util.function.Consumer<String>) null, stops);
    }

    /** With drafts: {@code draft} gets the text so far after each generated token (complete characters, no stop string). */
    @Override
    public synchronized String complete(int slot, String prompt, int maxTokens, java.util.function.Consumer<String> draft, String... stops) throws IOException {
        return complete(slot, prompt, maxTokens, draft, 0, stops);
    }

    /** magi.337: with the number of times the source says one phrase in a row ({@link #loopCut(String, int)}) */
    @Override
    public synchronized String complete(int slot, String prompt, int maxTokens, java.util.function.Consumer<String> draft, int sourceRepeats, String... stops) throws IOException {
        if (handle == 0) throw new IOException("engine closed");
        if (slot < 0 || slot >= SLOTS) throw new IllegalArgumentException("slot " + slot);
        byte[][] s = new byte[stops.length][];
        for (int i = 0; i < stops.length; i++) s[i] = stops[i].getBytes(StandardCharsets.UTF_8);
        java.util.function.BooleanSupplier cancel = cancelCheck;
        setThreadsForNow();
        long elsewhere = System.nanoTime();
        float[][] toCompare = readElsewhere(slot, prompt, maxTokens, cancel);
        elsewhereUs = (System.nanoTime() - elsewhere) / 1000;
        //magi.317: always a bridge, which also watches the text for a loop (device 12-14 11:12:08: 207 tokens in 13.9 s,
        //「किसिमको किसिमको」, then thrown away and translated again: 19.3 s)
        DraftBridge bridge = new DraftBridge(draft, cancel, sourceRepeats);
        java.util.function.BooleanSupplier hearing = contention;
        boolean busy = hearing != null && hearing.getAsBoolean();
        long t0 = System.nanoTime();
        byte[] out;
        try {
            if (maxTokens > 1) { lowCap = measuring ? 0 : capNow; setGenerating(true); }
            out = nativeComplete(handle, slot, prompt.getBytes(StandardCharsets.UTF_8), maxTokens, s, bridge);
        } finally {
            setGenerating(false);
        }
        {   //every call, counts and times only (no text): a translation makes several calls (candidates, back-translation)
            //and Translator logs only the last one, so a 71 s translation on the device could not be broken down
            long[] st = nativeLastStats(handle);
            java.util.function.Consumer<String> log = callLog;
            if (st != null && st.length >= 5 && maxTokens > 1 && out != null && !handedOver) { slotReuse[slot][0] += st[0]; slotReuse[slot][1] += st[1]; }
            if (st != null && st.length >= 5 && maxTokens > 1) {
                genThreads = under(threadsNow, lowCap);
                if (out != null && !measuring) pace.cpuTook((int) (st[0] - st[1]), busy, st[3] / 1000);
                since[0]++; since[1] += st[0]; since[2] += st[1]; since[3] += st[2]; since[4] += st[3]; since[5] += st[4];
                //a cap below the full count makes the two counts the same one (thermalProfile: 4 and 3 threads both ran on 3)
                if (compareThreads && !measuring && !contended && under(threads, lowCap) == threads && out != null && st[2] > 0) compared(threadsNow, st[2], st[4], log);
            }
            if (log != null && st != null && st.length >= 5) log.accept("slot=" + slot + " prompt=" + st[0] + " reused=" + st[1]
                    + " generated=" + st[2] + "/" + maxTokens + (maxTokens > 1 && st[2] >= maxTokens ? " (hit the cap)" : "") + " promptMs=" + st[3] / 1000 + " genMs=" + st[4] / 1000
                    + " wallMs=" + (System.nanoTime() - t0) / 1_000_000 + " threads=" + threadsNow
                    + (maxTokens > 1 && under(threadsNow, lowCap) < threadsNow ? " cap=" + lowCap : "")
                    //over all the prompts of the slot this engine read itself: not on a line whose prompt the TPU read
                    + (handedOver ? " elsewhereMs=" + elsewhereUs / 1000 : maxTokens > 1 ? " slotReused=" + percent(slotReuse[slot]) + "%" : "")
                    + (st.length >= 9 && st[8] != 0 ? " calls=" + st[5] + " drafted=" + st[6] + " accepted=" + st[7] : "")
                    + (out != null ? "" : cancel != null && cancel.getAsBoolean() ? " stopped" : " failed"));
        }
        if (toCompare != null) compareReads(slot, prompt, toCompare);
        if (out == null && bridge.loopAt >= 0) {
            String kept = bridge.last.substring(0, bridge.loopAt).trim();
            java.util.function.Consumer<String> log = callLog;
            if (log != null) log.accept("loop stopped: the same words " + loopCopies(sourceRepeats) + " times, kept " + kept.length() + " chars");
            return kept;
        }
        if (out == null && cancel != null && cancel.getAsBoolean()) throw new IOException("PLaMo generation cancelled");
        if (out == null) throw new IOException("PLaMo generation failed (prompt too long or decode error)");
        return new String(out, 0, wholeUtf8(out), StandardCharsets.UTF_8);
    }

    /**
     * Setting plamoTpuRead: reads a prompt somewhere else than here (the TPU, plamo.tpu.PlamoTpuReader; an interface, as
     * this package is compiled without Android).
     */
    public interface PromptReader {
        /** open, and with the weights this engine has now (the same adapter, or none) */
        boolean ready();
        /** null: the sentence may be read there; else what in it keeps it here, whatever the times (StaleQueueDrop.kept) */
        String keptFor(String source);
        /** {@link #importPrefix}'s kv for these tokens; null: it could not, or {@code stop} said so between two chunks */
        float[][] read(int[] tokens, java.util.function.BooleanSupplier stop);
        /** its reading was found alike in an earlier run of the app, with the same weights on the same system */
        default boolean known() { return false; }
        /** kept over restarts for {@link #known} */
        default void known(boolean alike) { }
    }

    private volatile PromptReader reader;
    private final TpuRoute.Trust trust = new TpuRoute.Trust();
    private final TpuRoute.Pace pace = new TpuRoute.Pace();
    private boolean handedOver;
    /** the last call's {@link #readElsewhere}, which the engine's own times leave out */
    private long elsewhereUs;

    /** null: every prompt is read here, as without the setting */
    public void setReader(PromptReader r) {
        reader = r;
        trustAgain = true;
    }
    private volatile boolean trustAgain;

    /**
     * Setting plamoTpuRead: the prompt of a translation, with or without the conversation, read elsewhere when that is faster, and
     * put in the slot's cache; {@link #complete} then reads the last token alone. Whatever goes wrong, the cache is as it
     * was or empty and complete() reads the prompt itself: no exception leaves this. Returns the read when it was made
     * only to be compared with this engine's own (the first one), else null.
     */
    private float[][] readElsewhere(int slot, String prompt, int maxTokens, java.util.function.BooleanSupplier stop) {
        handedOver = false;
        PromptReader r = reader;
        if (r == null && !TpuRoute.wanted() || maxTokens <= 1) return null;
        if (trustAgain) { trustAgain = false; trust.again(); if (r != null && r.known()) trust.known(); }
        java.util.function.BooleanSupplier hearing = contention;
        boolean busy = hearing != null && hearing.getAsBoolean();
        int total = 0, fresh = 0;
        String why, estimate = null, rule;   //before this read has changed the pace
        long t0 = System.nanoTime();
        float[][] compare = null;
        try {
            if (trust.off()) why = "refused";
            else if (r == null || !r.ready()) why = "not_ready";
            else if ((rule = r.keptFor(nie.translator.rtranslator.jane.PlamoPrompt.source(prompt))) != null) why = "cpu_by_rule_" + rule;
            else {
                int[] ids = tokenize(prompt);
                total = ids == null ? 0 : ids.length;
                fresh = unread(slot, prompt);
                if (!TpuRoute.toTpu(total, fresh, busy, pace)) why = "slower";
                else if (!trust.compared() && !TpuRoute.comparable(total, fresh)) why = "not_compared";
                else {
                    int[] body = TpuRoute.body(ids);
                    estimate = " cpuEst=" + pace.cpuMs(fresh, busy) + " tpuEst=" + pace.tpuMs(total, busy) + " cpuAfterTpu=" + TpuRoute.TAIL_MS;
                    long read = System.nanoTime();
                    float[][] kv = r.read(body, stop);
                    if (stop != null && stop.getAsBoolean()) why = "stopped";
                    else if (kv == null || !TpuRoute.finite(kv)) { trust.worked(false); why = "failed"; }
                    else if (!trust.compared()) { compare = kv; why = "compare"; }
                    else if (importPrefix(slot, body, kv)) { trust.worked(true); handedOver = true; why = "ok"; }
                    else { trust.worked(false); why = "import"; }
                    if (compare != null || handedOver) pace.tpuTook(total, busy, (System.nanoTime() - read) / 1_000_000);
                }
            }
        } catch (Exception | LinkageError | OutOfMemoryError e) {   //the phone's library fails in ways of its own
            trust.worked(false);
            why = "failed:" + e.getClass().getSimpleName();
        }
        if (trust.off() && !"refused".equals(why) && r != null) r.known(false);
        TpuRoute.note(why);
        java.util.function.Consumer<String> log = callLog;
        if (log != null) log.accept("plamo_tpu: slot=" + slot + (total == 0 ? " not counted" : " total=" + total + " fresh=" + fresh) + " busy=" + busy
                + (total == 0 ? "" : estimate != null ? estimate : " cpuEst=" + pace.cpuMs(Math.max(0, fresh), busy) + " tpuEst=" + pace.tpuMs(total, busy) + " cpuAfterTpu=" + TpuRoute.TAIL_MS + " gainWanted=" + TpuRoute.GAIN_MS)
                + " route=" + (handedOver ? "tpu" : "cpu") + " reason=" + why + " " + TpuRoute.line() + " ms=" + (System.nanoTime() - t0) / 1_000_000);
        return compare;
    }

    /** the first read of the TPU against this engine's own of the same prompt, whose cells the slot still holds */
    private void compareReads(int slot, String prompt, float[][] other) {
        float near = Float.NaN;
        try {
            int[] ids = tokenize(prompt);
            if (ids != null) near = TpuRoute.likeness(exportPrefix(slot, ids.length - 1), other);
        } catch (Exception | LinkageError | OutOfMemoryError ignored) { }
        trust.compared(near);
        PromptReader r = reader;
        if (r != null && (trust.compared() || trust.off())) r.known(trust.compared() && !trust.off());
        java.util.function.Consumer<String> log = callLog;
        if (log != null) log.accept("plamo_tpu: likeness to the CPU's read " + near + (trust.off() ? ": not used" : trust.compared() ? ": used from now on" : ": compared again with the next one"));
    }

    private void setThreadsForNow() {
        //magi.212: speech recognition running beside (5 workers on the same 6 cores): PLaMo leaves 2 cores free for
        //this call (device magi.208: promptMs 220 alone, 648 with recognition overlapping at 6 threads)
        java.util.function.BooleanSupplier busy = contention;
        //magi.401 (setting cpuThreadBudget): half of the threads instead (recognition takes the other half)
        boolean beside = busy != null && busy.getAsBoolean();
        //with the budget the engine reads the cap before every forward pass (setThreadCap, set while recognition
        //runs and cleared when it ends), so the call keeps its threads: fixed at the start, a call begun 1.1 s before
        //recognition ended wrote 1.5 s more on 3 threads (device log magi.581, 51 ms a token instead of 32)
        boolean capped = threadBudget;
        int want = beside && !capped ? threadsBeside(threads, performanceCores(), threadBudget) : threads;
        //setting plamoThreadsCompare: every other call one thread fewer, so that one conversation's log compares the
        //two counts under the same load (threads= and genMs in plamo_call; the translation does not depend on it)
        //not while SpeedBench measures a thread count of its own (measure): half of its calls ran one thread short
        if (compareThreads && !measuring && want == threads && threads > 2 && (compareCalls++ & 1) == 1) want = threads - 1;
        if (want != threadsNow) { nativeSetThreads(handle, want); threadsNow = want; }
        if (beside) contended = true;
    }

    public static final String THREADS_COMPARE_KEY = "plamoThreadsCompare";
    private volatile boolean compareThreads;
    /** SpeedBench's own thread count is in use (measure) */
    private static volatile boolean measuring;
    private int compareCalls;
    public void setCompareThreads(boolean on) { compareThreads = on; }

    private boolean exactReads;

    /**
     * Setting plamoReadAhead: a prompt then reuses only what was read as a whole prompt would be, so that a translation
     * does not depend on how far {@link #readAhead} got. False when this library cannot.
     */
    public synchronized boolean setExactReads(boolean on) {
        if (handle == 0) return false;
        if (on == exactReads) return true;
        try { nativeSetExactReads(handle, on); } catch (UnsatisfiedLinkError e) { return false; }
        exactReads = on;
        return true;
    }

    /** the tokens read between two looks at {@code stop} (about 0.1 s on the phone) */
    private static final int READ_AHEAD_CHUNK = 32;

    /** Only with {@link #setExactReads} on. */
    @Override
    public synchronized boolean readAhead(int slot, String prefix, java.util.function.BooleanSupplier stop) throws IOException {
        if (handle == 0) throw new IOException("engine closed");
        if (!exactReads) return false;
        if (slot < 0 || slot >= SLOTS) throw new IllegalArgumentException("slot " + slot);
        setThreadsForNow();
        long t0 = System.nanoTime();
        boolean whole = nativeWarm(handle, slot, prefix.getBytes(StandardCharsets.UTF_8), READ_AHEAD_CHUNK, new DraftBridge(null, stop, 0));
        java.util.function.Consumer<String> log = callLog;
        if (log != null) log.accept("slot=" + slot + " read ahead " + (whole ? "whole" : "stopped") + " wallMs=" + (System.nanoTime() - t0) / 1_000_000 + " threads=" + threadsNow);
        return true;
    }

    @Override
    public synchronized int unread(int slot, String prefix) {
        if (handle == 0 || slot < 0 || slot >= SLOTS) return -1;
        try { return nativeUnread(handle, slot, prefix.getBytes(StandardCharsets.UTF_8)); } catch (UnsatisfiedLinkError e) { return -1; }
    }

    /** per slot, over the translations (not the one-token warm-ups): prompt tokens, and those the cache had */
    private final long[][] slotReuse = new long[SLOTS][2];

    /** the share of a slot's prompt tokens that came from its cache since the engine was opened, in percent */
    static int percent(long[] promptAndReused) {
        return promptAndReused[0] <= 0 ? 0 : (int) (100 * promptAndReused[1] / promptAndReused[0]);
    }

    /**
     * Another wording (jane.Alternatives): the text drawn at {@code temperature} with {@code seed} instead of the most
     * likely one; the calls after it are ordinary again. An engine library without it answers as {@link #complete}.
     */
    public synchronized String draw(int slot, String prompt, int maxTokens, float temperature, long seed, String... stops) throws IOException {
        if (handle == 0) throw new IOException("engine closed");
        try { nativeSetSampling(handle, temperature, seed); } catch (UnsatisfiedLinkError e) { return complete(slot, prompt, maxTokens, stops); }
        try {
            return complete(slot, prompt, maxTokens, stops);
        } finally {
            nativeSetSampling(handle, 0, 0);
        }
    }

    /** The mean log probability of {@code text} after {@code prompt}, or NaN (too long, not known). The slot's prefix cache is lost. */
    public synchronized float score(int slot, String prompt, String text) throws IOException {
        if (handle == 0) throw new IOException("engine closed");
        try {
            return nativeScore(handle, slot, prompt.getBytes(StandardCharsets.UTF_8), text.getBytes(StandardCharsets.UTF_8));
        } catch (UnsatisfiedLinkError e) { return Float.NaN; }
    }

    /**
     * magi.488 (SpeedBench): one call on {@code n} threads whatever the engine was opened with; the next calls run as
     * before. Returns {@link #lastStats()}, the prompt's time with what the TPU took for it, or null when speech
     * recognition ran beside it (fewer threads were used).
     */
    public synchronized long[] measure(int slot, String prompt, int maxTokens, int n, String... stops) throws IOException {
        int kept = threads;
        boolean before = contended;
        threads = Math.max(1, n);
        contended = false;
        measuring = true;
        try {
            capToNative();
            complete(slot, prompt, maxTokens, stops);
            if (contended) return null;
            long[] st = lastStats();
            if (st != null && st.length > 3) st[3] += elsewhereUs;
            return st;
        } finally {
            measuring = false;
            threads = kept;
            contended |= before;
            capToNative();
        }
    }

    /**
     * magi.317: where a loop at the end of {@code t} starts to repeat: the last complete words are one group of 1-4
     * words three times in a row (punctuation ignored). Returns the index after the first copy (the text to keep),
     * or -1. A word still being written (no space after it) is not counted.
     */
    public static int loopCut(String t) {
        return loopCut(t, 0);
    }

    /**
     * magi.337 (device 12-15 16:48: はい、走る、走る、走る、走る、走る。がんばって走ります。 -> 「हजुर, दौडिन्छु,।」): a source
     * that says one phrase {@code sourceRepeats} times in a row (3 or more) may be translated with it as often; a loop
     * is one copy more, and the copies the source has are kept. Less than 3: {@link #loopCut(String)}.
     */
    public static int loopCut(String t, int sourceRepeats) {
        int copies = loopCopies(sourceRepeats);
        return loopCut(t, copies, copies - 1 >= 3 ? copies - 1 : 1);
    }

    /** the copies in a row that make a loop: 3, or one more than the source has */
    static int loopCopies(int sourceRepeats) { return sourceRepeats >= 3 ? sourceRepeats + 1 : 3; }

    private static int loopCut(String t, int copies, int keep) {
        if (t == null) return -1;
        java.util.List<int[]> w = new java.util.ArrayList<>();   // [start, end] of each word
        int i = 0, n = t.length();
        while (i < n) {
            while (i < n && Character.isWhitespace(t.charAt(i))) i++;
            int b = i;
            while (i < n && !Character.isWhitespace(t.charAt(i))) i++;
            if (i > b) w.add(new int[]{b, i});
        }
        if (!w.isEmpty() && n > 0 && !Character.isWhitespace(t.charAt(n - 1))) w.remove(w.size() - 1);
        for (int g = 1; g <= 4; g++) {
            int m = w.size();
            if (m < copies * g) break;
            boolean same = true;
            for (int k = 0; k < g && same; k++) {
                String a = key(t, w.get(m - copies * g + k));
                same = a.length() >= 2;
                for (int c = 1; c < copies && same; c++) same = a.equals(key(t, w.get(m - copies * g + c * g + k)));
            }
            if (same) return w.get(m - copies * g + keep * g - 1)[1];
        }
        return -1;
    }

    private static String key(String t, int[] r) {
        return t.substring(r[0], r[1]).replaceAll("[\\p{P}।॥]", "");
    }

    /** Length without a last UTF-8 character cut by the token limit (it would show as U+FFFD), as the drafts. */
    static int wholeUtf8(byte[] b) {
        int n = b.length, i = n;
        while (i > 0 && (b[i - 1] & 0xC0) == 0x80) i--;   // back to the lead byte of the last character
        if (i == 0) return n;
        int lead = b[i - 1] & 0xFF;
        int need = lead < 0x80 ? 1 : (lead >> 5) == 0x6 ? 2 : (lead >> 4) == 0xE ? 3 : (lead >> 3) == 0x1E ? 4 : 1;
        return n - (i - 1) < need ? i - 1 : n;
    }

    /**
     * Applies a LoRA adapter trained for this model (GGUF), or removes it with {@code null}. The prefix
     * caches are dropped. False when the file is not an adapter for this model.
     */
    public synchronized boolean setAdapter(File adapter, float scale) throws IOException {
        if (handle == 0) throw new IOException("engine closed");
        return nativeSetAdapter(handle, adapter == null ? null : adapter.getAbsolutePath(), scale);
    }

    /**
     * Target-language texts that slot {@code slot} may draft from (the user's phrase book and terms): generation checks
     * the continuation of a matching n-gram along with each token and keeps what the model itself would have chosen
     * (REST, He et al. 2024), so the translation is unchanged; the engine drafts only while it is faster on this
     * device. Null or empty clears it. Contents are not logged.
     */
    public synchronized boolean setDatastore(int slot, java.util.List<String> texts) throws IOException {
        if (handle == 0) throw new IOException("engine closed");
        if (slot < 0 || slot >= SLOTS) throw new IllegalArgumentException("slot " + slot);
        return nativeSetDatastore(handle, slot, texts == null ? null : texts.toArray(new String[0]));
    }

    /** prompt tokens, of which reused from the cache, generated tokens, prompt microseconds, generation microseconds */
    /** Receives one line per generation call (counts and times only); set by the app to its log, null in tests. */
    public static volatile java.util.function.Consumer<String> callLog;

    /** generation calls since {@link #mark()}: calls, prompt tokens, reused, generated, prompt microseconds, generation microseconds */
    private final long[] since = new long[6];
    public synchronized void mark() { java.util.Arrays.fill(since, 0); }
    /** a translation made in several calls (a text by sentence): the sums since {@link #mark()}; {@link #lastStats()} is the last call's only */
    public synchronized long[] sinceMark() { return since.clone(); }

    /** setting plamoThreadsCompare: tokens and microseconds of generation at the full thread count [0] and at one fewer [1] */
    private final long[][] byThreads = new long[2][3];
    private void compared(int now, long tokens, long us, java.util.function.Consumer<String> log) {
        if (now != threads && now != threads - 1) return;   //another count (a cap, recognition beside): not one of the two compared
        long[] b = byThreads[now == threads ? 0 : 1];
        b[0]++; b[1] += tokens; b[2] += us;
        long n = byThreads[0][0] + byThreads[1][0];
        if (log == null || n % 10 != 0 || byThreads[0][1] == 0 || byThreads[1][1] == 0) return;
        log.accept("threads compare over " + n + " calls: " + threads + " threads " + byThreads[0][2] / byThreads[0][1] / 100 / 10.0 + " ms/token ("
                + byThreads[0][1] + " tokens), " + (threads - 1) + " threads " + byThreads[1][2] / byThreads[1][1] / 100 / 10.0 + " ms/token (" + byThreads[1][1] + " tokens)");
    }

    public synchronized long[] lastStats() {
        return handle == 0 ? new long[5] : nativeLastStats(handle);
    }

    /** The prompt's token ids (special tokens split first), as the engine reads it; null without the Rust build. */
    public synchronized int[] tokenize(String text) {
        try { return handle == 0 ? null : nativeTokenize(handle, text.getBytes(StandardCharsets.UTF_8)); } catch (UnsatisfiedLinkError e) { return null; }
    }

    public synchronized String detokenize(int[] ids) {
        byte[] b = handle == 0 ? null : nativeDetokenize(handle, ids);
        return b == null ? "" : new String(b, StandardCharsets.UTF_8);
    }

    /**
     * Keys then values of every layer of {@code slot}'s cached prompt, its first {@code n} positions (n x cache width
     * each, position-major; keys after RoPE); null when the slot holds fewer.
     */
    public synchronized float[][] exportPrefix(int slot, int n) {
        return handle == 0 ? null : nativeExportPrefix(handle, slot, n);
    }

    /**
     * A prompt read elsewhere (the TPU's prefill): {@code ids} = its tokens but the last, {@code kv} in
     * {@link #exportPrefix}'s form. A following {@link #complete} whose prompt starts with ids reads only the rest.
     */
    public synchronized boolean importPrefix(int slot, int[] ids, float[][] kv) {
        return handle != 0 && nativeImportPrefix(handle, slot, ids, kv);
    }

    @Override
    public synchronized void close() {
        if (handle != 0) { nativeFree(handle); handle = 0; }
    }

    private static native int[] nativeTokenize(long handle, byte[] text);
    private static native byte[] nativeDetokenize(long handle, int[] ids);
    private static native float[][] nativeExportPrefix(long handle, int slot, int n);
    private static native boolean nativeImportPrefix(long handle, int slot, int[] ids, float[][] kv);

    private static native void nativeSetExactReads(long handle, boolean on);
    private static native int nativeUnread(long handle, int slot, byte[] prefix);
    private static native boolean nativeWarm(long handle, int slot, byte[] prefix, int chunk, Object stop);
    private static native int nativePerformanceCores();
    private static native long nativeLoad(String path, int threads, int contextTokens);
    private static native void nativeSetThreads(long handle, int threads);
    private static native void nativeSetThreadCap(int cap);

    /**
     * magi.401 (setting cpuThreadBudget): caps the threads of the generation running now and of later ones (0 = as when
     * nobody watches the heat, {@link #BESIDE_THREADS}).
     * Read by the engine before every forward pass, so a call already generating gives cores up to recognition at once.
     */
    public static void setThreadCap(int cap) {
        synchronized (CAP) { asked = Math.max(0, cap); capAgain(); }
    }

    /** the noise reduction begins or ends a piece of sound: it needs a core of its own meanwhile */
    public static void noiseReduction(boolean works) {
        synchronized (CAP) { reducing = Math.max(0, reducing + (works ? 1 : -1)); capAgain(); }
    }

    private static int asked, reducing;

    private static void capAgain() {
        int c = cap(asked, reducing > 0);
        if (c == capNow) return;
        capNow = c;
        if (generating && !measuring && (lowCap == 0 || c < lowCap)) lowCap = c;
        capToNative();
    }

    /** none while {@link #measure} runs: with thermalProfile on (at most 4 threads) its 5 and 6 threads were measured on 4 */
    private static void capToNative() {
        synchronized (CAP) { if (loadLibrary()) nativeSetThreadCap(measuring ? 0 : capNow); }
    }
    private static final Object CAP = new Object();
    private static native byte[] nativeComplete(long handle, int slot, byte[] prompt, int maxTokens, byte[][] stops, Object draftListener);

    /** Called from the native generation loop (jni_plamo.rs looks up onPartial([B)V). */
    private static final class DraftBridge {
        private final java.util.function.Consumer<String> draft;
        private final java.util.function.BooleanSupplier cancel;

        private final int sourceRepeats;
        volatile String last = "";
        volatile int loopAt = -1;

        DraftBridge(java.util.function.Consumer<String> draft, java.util.function.BooleanSupplier cancel, int sourceRepeats) {
            this.draft = draft; this.cancel = cancel; this.sourceRepeats = sourceRepeats;
        }

        @SuppressWarnings("unused")
        void onPartial(byte[] utf8) {
            String t = new String(utf8, 0, wholeUtf8(utf8), StandardCharsets.UTF_8);
            last = t;
            if (loopAt < 0) loopAt = loopCut(t, sourceRepeats);
            if (draft != null) draft.accept(t);   //magi.212: as the final text (the native side trims too)
        }

        @SuppressWarnings("unused")
        boolean isCancelled() {   //polled by the native loop before each token
            return loopAt >= 0 || cancel != null && cancel.getAsBoolean();
        }
    }

    private volatile java.util.function.BooleanSupplier cancelCheck;

    /** A check the generation loop polls before each token; true stops it (complete() then throws). */
    public void setCancelCheck(java.util.function.BooleanSupplier check) { cancelCheck = check; }
    private static native long[] nativeLastStats(long handle);
    private static native boolean nativeSetDatastore(long handle, int slot, String[] texts);
    private static native boolean nativeSetAdapter(long handle, String path, float scale);
    private static native void nativeSetSampling(long handle, float temperature, long seed);
    private static native float nativeScore(long handle, int slot, byte[] prompt, byte[] text);
    private static native void nativeFree(long handle);
}
