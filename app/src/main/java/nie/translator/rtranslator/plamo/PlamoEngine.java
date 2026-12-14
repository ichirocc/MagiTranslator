package nie.translator.rtranslator.plamo;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import nie.translator.rtranslator.jane.TextCompletion;

/**
 * PLaMo 3 Translate (GGUF) running on the CPU through llama.cpp ({@code libplamo_engine.so}).
 * One instance holds the model (memory-mapped) and one context; calls are serialised.
 */
public final class PlamoEngine implements TextCompletion, Closeable {
    private static volatile boolean libraryLoaded;

    /** Loads libplamo_engine.so; false when the library is missing or the CPU cannot run it. */
    public static synchronized boolean loadLibrary() {
        if (libraryLoaded) return true;
        if (!CpuFeatures.canRunEngine()) return false;
        try {
            // the Rust build (librtranslator_native.so) has the engine too; else the C++ libplamo_engine.so
            // (same rule as tools.NativeLibs, written out: this package is also compiled alone by the pure-Java tests)
            try {
                System.loadLibrary("rtranslator_native");
            } catch (UnsatisfiedLinkError notRust) {
                System.loadLibrary("plamo_engine");
            }
            libraryLoaded = true;
        } catch (UnsatisfiedLinkError e) {
            libraryLoaded = false;
        }
        return libraryLoaded;
    }

    /** Big and middle cores (the slowest cluster left out); the default thread count. */
    public static int performanceCores() {
        return loadLibrary() ? Math.max(1, nativePerformanceCores()) : 1;
    }

    private long handle;
    public final int contextTokens;

    private PlamoEngine(long handle, int contextTokens) {
        this.handle = handle;
        this.contextTokens = contextTokens;
    }

    /**
     * @param threads 0 = {@link #performanceCores()}
     * @param contextTokens prompt + translation budget (PFML3 header, history, glossary, text, output)
     */
    public static PlamoEngine open(File gguf, int threads, int contextTokens) throws IOException {
        if (!loadLibrary()) throw new IOException("PLaMo engine not available on this device");
        if (!gguf.isFile()) throw new IOException("model file missing");
        int t = threads > 0 ? threads : performanceCores();
        long h = nativeLoad(gguf.getAbsolutePath(), t, contextTokens);
        if (h == 0) throw new IOException("cannot load the PLaMo model");
        PlamoEngine e = new PlamoEngine(h, contextTokens);
        e.threads = t;
        e.threadsNow = t;
        return e;
    }

    /** the threads the engine was opened with (logged with each translation) */
    private int threads;
    /** magi.212: the threads set for the calls now (fewer while {@link #contention} says so) */
    private int threadsNow;
    /** magi.212: true while speech recognition runs (Translator sets it): calls then use fewer threads */
    public static volatile java.util.function.BooleanSupplier contention;
    /** magi.224: true while a translation generates (not a one-token warm-up): speech recognition waits for it */
    public static volatile boolean generating = false;
    public int threads() { return threads; }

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
        if (handle == 0) throw new IOException("engine closed");
        if (slot < 0 || slot >= SLOTS) throw new IllegalArgumentException("slot " + slot);
        byte[][] s = new byte[stops.length][];
        for (int i = 0; i < stops.length; i++) s[i] = stops[i].getBytes(StandardCharsets.UTF_8);
        java.util.function.BooleanSupplier cancel = cancelCheck;
        //magi.212: speech recognition running beside (5 workers on the same 6 cores): PLaMo takes 2 fewer threads for
        //this call (device magi.208: promptMs 220 alone, 648 with recognition overlapping at 6 threads)
        java.util.function.BooleanSupplier busy = contention;
        int want = busy != null && busy.getAsBoolean() ? Math.max(2, threads - 2) : threads;
        if (want != threadsNow) { nativeSetThreads(handle, want); threadsNow = want; }
        //magi.317: always a bridge, which also watches the text for a loop (device 12-14 11:12:08: 207 tokens in 13.9 s,
        //「किसिमको किसिमको」, then thrown away and translated again: 19.3 s)
        DraftBridge bridge = new DraftBridge(draft, cancel);
        long t0 = System.nanoTime();
        byte[] out;
        if (maxTokens > 1) generating = true;
        try {
            out = nativeComplete(handle, slot, prompt.getBytes(StandardCharsets.UTF_8), maxTokens, s, bridge);
        } finally {
            generating = false;
        }
        {   //every call, counts and times only (no text): a translation makes several calls (candidates, back-translation)
            //and Translator logs only the last one, so a 71 s translation on the device could not be broken down
            long[] st = nativeLastStats(handle);
            java.util.function.Consumer<String> log = callLog;
            if (log != null && st != null && st.length >= 5) log.accept("slot=" + slot + " prompt=" + st[0] + " reused=" + st[1]
                    + " generated=" + st[2] + " promptMs=" + st[3] / 1000 + " genMs=" + st[4] / 1000
                    + " wallMs=" + (System.nanoTime() - t0) / 1_000_000 + " threads=" + threadsNow
                    + (st.length >= 9 && st[8] != 0 ? " calls=" + st[5] + " drafted=" + st[6] + " accepted=" + st[7] : "")
                    + (out == null ? " failed" : ""));
        }
        if (out == null && bridge.loopAt >= 0) {
            String kept = bridge.last.substring(0, bridge.loopAt).trim();
            java.util.function.Consumer<String> log = callLog;
            if (log != null) log.accept("loop stopped: the same words 3 times, kept " + kept.length() + " chars");
            return kept;
        }
        if (out == null && cancel != null && cancel.getAsBoolean()) throw new IOException("PLaMo generation cancelled");
        if (out == null) throw new IOException("PLaMo generation failed (prompt too long or decode error)");
        return new String(out, 0, wholeUtf8(out), StandardCharsets.UTF_8);
    }

    /**
     * magi.317: where a loop at the end of {@code t} starts to repeat: the last complete words are one group of 1-4
     * words three times in a row (punctuation ignored). Returns the index after the first copy (the text to keep),
     * or -1. A word still being written (no space after it) is not counted.
     */
    public static int loopCut(String t) {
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
            if (m < 3 * g) break;
            boolean same = true;
            for (int k = 0; k < g && same; k++) {
                String a = key(t, w.get(m - 3 * g + k)), b = key(t, w.get(m - 2 * g + k)), c = key(t, w.get(m - g + k));
                same = a.length() >= 2 && a.equals(b) && a.equals(c);
            }
            if (same) return w.get(m - 2 * g - 1)[1];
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

    public synchronized long[] lastStats() {
        return handle == 0 ? new long[5] : nativeLastStats(handle);
    }

    @Override
    public synchronized void close() {
        if (handle != 0) { nativeFree(handle); handle = 0; }
    }

    private static native int nativePerformanceCores();
    private static native long nativeLoad(String path, int threads, int contextTokens);
    private static native void nativeSetThreads(long handle, int threads);
    private static native byte[] nativeComplete(long handle, int slot, byte[] prompt, int maxTokens, byte[][] stops, Object draftListener);

    /** Called from the native generation loop (plamo_engine.cpp looks up onPartial([B)V). */
    private static final class DraftBridge {
        private final java.util.function.Consumer<String> draft;
        private final java.util.function.BooleanSupplier cancel;

        volatile String last = "";
        volatile int loopAt = -1;

        DraftBridge(java.util.function.Consumer<String> draft, java.util.function.BooleanSupplier cancel) { this.draft = draft; this.cancel = cancel; }

        @SuppressWarnings("unused")
        void onPartial(byte[] utf8) {
            String t = new String(utf8, 0, wholeUtf8(utf8), StandardCharsets.UTF_8);
            last = t;
            if (loopAt < 0) loopAt = loopCut(t);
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
    private static native void nativeFree(long handle);
}
