// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
/*
 * Copyright (C) 2017 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copyFile of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;

import ai.onnxruntime.OrtEnvironment;
import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import androidx.annotation.Nullable;
import nie.translator.rtranslator.voice_translation.neural_networks.NeuralNetworkApi;


public class Recognizer extends NeuralNetworkApi {
    public static final String UNDEFINED_TEXT = "[(und)]";
    /** the score reported with the empty result of a recording judged singing */
    private static final double SINGING_SCORE = -10;
    //added / removed on the main thread, walked on the recognizer thread: a copy-on-write list never changes under the walk
    private final java.util.List<RecognizerListener> callbacks = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final java.util.List<RecognizerMultiListener> multiCallbacks = new java.util.concurrent.CopyOnWriteArrayList<>();
    private boolean recognizing = false;
    /** true while any recognizer transcribes: PLaMo's warm-up waits, so it does not slow the next recognition */
    private static volatile boolean active = false;
    /** magi.224: the longest a part waits for a translation generating (a long one goes on beside after it) */
    private static final long TRANSLATION_WAIT_MS = 6000;
    public static boolean isActive() { return active; }
    /** recognitions begun so far: one that began and ended while a translation was written shows as a change (the translation's log line, asrOverlap) */
    private static volatile int started;
    public static int startedCount() { return started; }
    private ArrayDeque<DataContainer> dataToRecognize = new ArrayDeque<>();
    private final Object lock = new Object();
    private OrtEnvironment onnxEnv;


    public Recognizer(Global global, final boolean returnResultOnlyAtTheEnd, final NeuralNetworkApi.InitListener initListener) {
        nie.translator.rtranslator.tools.FlowShadow.set(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                .getBoolean(nie.translator.rtranslator.tools.FlowShadow.KEY, false) && nie.translator.rtranslator.tools.NativeLibs.available());
        this.global = global;
        //onnxEnv = OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_VERBOSE);
        onnxEnv = nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.getEnvironment();

        //the speech models are opened on the recognizer thread, before any part; nothing here can fail the start
        new Thread(() -> {
            if (destroyed) return;
            initListener.onInitializationFinished();
            enqueue(Recognizer.this::preloadParakeet);   //magi.240: not on the first Japanese part
        }).start();
    }

    // ===== setting modelSwap: the speech models leave while a photo is read, and come back for the conversation =====
    /** the languages of the open conversation: their models are kept however long one of them is silent; null: as without the setting */
    @Nullable
    private volatile java.util.Set<String> conversation;
    /** when the models were asked back (0: not since the last part), for the log line of the first part after it */
    private long askedBackAt = 0, cameBackAt = 0;

    public boolean inConversation() { return conversation != null; }

    private boolean kept(String language) {
        java.util.Set<String> c = conversation;
        return c != null && c.contains(language) && nie.translator.rtranslator.tools.ModelMemory.swaps(global);
    }

    /** A photo is read next: every speech model is released once the parts handed in are done. Never waits. */
    public void releaseForPhoto() {
        conversation = null;
        enqueue(() -> {
            synchronized (lock) {
                if (destroyed || recognizing || !dataToRecognize.isEmpty() || handedIn.get() > 0) return;
                nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
                releaseIdleNeModelNow("photo");
                SpeakerSplit.close();
                nie.translator.rtranslator.tools.CpuSplit.trimMemory();
                memory.done("speech models released for a photo");
                memory.doneLater("speech models released for a photo, 3 s later");
            }
        });
    }

    /**
     * The conversation opens, or its languages change: the models of other languages are released and those of these two
     * loaded, before the first part comes (one that comes earlier waits behind this). Never waits.
     */
    public void prepareConversation(String first, String second) {
        final java.util.Set<String> keep = nie.translator.rtranslator.tools.MemoryPlan.keep(first, second);
        conversation = keep;
        final long asked = SystemClock.elapsedRealtime();
        enqueue(() -> {
            synchronized (lock) {
                if (destroyed || conversation != keep) return;   //a photo or another pair since
                if (!keep.contains("ja")) closeParakeet("not in the conversation");
                if (!keep.contains("ne")) closeParakeetNe("not in the conversation");
                if (!keep.contains("vi")) closeVietAsr("not in the conversation");
                if (nie.translator.rtranslator.tools.ModelMemory.safeStart(global)) return;   //each at its first part
                boolean loads = false;
                if (keep.contains("ja") && ParakeetJa.enabled(global)) { loads |= parakeet == null; ensureParakeet(); }
                if (keep.contains("ne") && ParakeetNe.enabled(global)) { loads |= parakeetNe == null; ensureParakeetNe(); }
                if (keep.contains("vi") && VietAsr.enabled(global)) { loads |= vietAsr == null; ensureVietAsr(); }
                if (!loads) return;
                askedBackAt = asked;
                cameBackAt = SystemClock.elapsedRealtime();
                android.util.Log.i("model_memory", "ready for the conversation " + keep + " in " + (cameBackAt - asked) + " ms");
            }
        });
    }

    /** magi.240: Parakeet loaded and run once on 1 s of silence at the start (on the recognizer thread,
     *  under {@code lock} as recognize() runs), so the first Japanese part does not pay the load (logged "warm-up") */
    private void preloadParakeet() {
        synchronized (lock) {
            if (destroyed || !ParakeetJa.enabled(global) || nie.translator.rtranslator.tools.ModelMemory.safeStart(global) || !ensureParakeet()) return;
            if (parakeet.waitsForTpu()) return;   //the silence would read the CPU encoder that was left out
            long t0 = SystemClock.elapsedRealtime();
            ParakeetJa.Result r = parakeet.transcribe(new float[Recorder.SAMPLE_RATE_CANDIDATES[0]]);
            android.util.Log.i("parakeet_ja", "warm-up " + (r == null ? "failed" : "done") + " in " + (SystemClock.elapsedRealtime() - t0) + " ms");
        }
    }

    /**
     * Recognizes the speech audio. This method should be called every time a chunk of byte buffer
     * is returned from onVoice.
     *
     * @param data The audio data.
     */
    // one thread takes the chunks in the order they arrive: a new thread per chunk could take the lock out of order
    // (and costs a thread per utterance); recognition itself still runs under lock as before
    private final java.util.concurrent.ExecutorService enqueueExecutor = java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "recognizer"));

    // bumped by stop() on the caller's thread: chunks handed in before it are dropped even if still queued in the executor
    private final java.util.concurrent.atomic.AtomicInteger generation = new java.util.concurrent.atomic.AtomicInteger();

    /** set by destroy(); read under {@code lock} where sessions are published */
    private volatile boolean destroyed = false;

    /**
     * magi.396: parts handed in whose task has not run yet. They wait in the executor while a part is recognised (it
     * holds lock), not in dataToRecognize: device 12-19 06:52-06:55 (ja+ne, 5-6 s per 3 s part) logged "0 behind" and
     * a wait of 43 ms while the parts were recognised 100-120 s after they were said.
     */
    private final java.util.concurrent.atomic.AtomicInteger handedIn = new java.util.concurrent.atomic.AtomicInteger();

    /** the sound of those parts: at most an hour of speech, the oldest given up past it */
    private final nie.translator.rtranslator.tools.WaitingParts waiting = new nie.translator.rtranslator.tools.WaitingParts();
    /** told the seconds of speech given up unheard (recorder's thread) */
    private volatile java.util.function.DoubleConsumer lostListener;

    public void setLostListener(@Nullable java.util.function.DoubleConsumer listener) { lostListener = listener; }

    /** a part handed on; kept as 16 bit when others wait before it. Null for no audio */
    private nie.translator.rtranslator.tools.HeardPart waits(float[] data, String language1, String language2, int contextKey, boolean voiced, int utterance) {
        if (data == null) return null;
        final nie.translator.rtranslator.tools.HeardPart part = new nie.translator.rtranslator.tools.HeardPart(
                data, language1, language2, contextKey, System.currentTimeMillis());
        part.flowPart = nie.translator.rtranslator.tools.FlowShadow.cut();
        part.utterance = utterance;
        double lost = 0;
        for (nie.translator.rtranslator.tools.HeardPart p : waiting.add(part)) {
            nie.translator.rtranslator.tools.ScreenOffKeeper.done(p);
            nie.translator.rtranslator.tools.FlowShadow.givenUp(p.flowPart);
            lost += p.samples / 16000.0;
        }
        java.util.function.DoubleConsumer l = lostListener;
        if (lost > 0) {
            android.util.Log.w("queue", "an hour of speech waits: the oldest " + Math.round(lost) + " s given up");
            if (l != null) l.accept(lost);
        }
        if (waiting.crowded()) {
            PhraseSplit.rekey(data, part);
            part.pack();
        }
        if (voiced) nie.translator.rtranslator.tools.ScreenOffKeeper.handed(part);
        return part;
    }

    /** its turn: the sound, null when it had been given up */
    private float[] turnOf(nie.translator.rtranslator.tools.HeardPart part) {
        if (!waiting.take(part)) return null;
        float[] sound = part.sound();
        if (part.isPacked()) PhraseSplit.rekey(part, sound);
        return sound;
    }

    /** as {@link #enqueue(Runnable)}; the part is no longer kept once the task has run, or never will */
    private boolean enqueue(nie.translator.rtranslator.tools.HeardPart part, Runnable task) {
        boolean taken = enqueue(() -> { try { task.run(); } finally { notWaiting(part); } });
        if (!taken) notWaiting(part);
        return taken;
    }

    private void notWaiting(nie.translator.rtranslator.tools.HeardPart part) {
        if (part == null) return;
        waiting.take(part);
        nie.translator.rtranslator.tools.ScreenOffKeeper.done(part);
    }

    /** hands a task to the recognizer thread; false once it is shut down (destroy() may run between any check and this) */
    private boolean enqueue(Runnable task) {
        try {
            enqueueExecutor.execute(task);
            return true;
        } catch (java.util.concurrent.RejectedExecutionException destroyedMeanwhile) {
            return false;   //a late chunk from an old reference is dropped
        }
    }

    /** "ne-NP" / "ja_JP" -> "ne" / "ja"; the reported code stays as given */
    private static String bareLanguage(String code) {
        if (code == null) return null;
        int cut = code.indexOf('-'); if (cut < 0) cut = code.indexOf('_');
        return (cut > 0 ? code.substring(0, cut) : code).toLowerCase(java.util.Locale.ROOT);
    }

    public void recognize(final float[] data, int beamSize, final String languageCode) {
        recognize(data, beamSize, languageCode, 0, 0);
    }

    /**
     * @param contextKey the recording this audio belongs to (its parts share one), 0 for none
     * @param utterance the number told with the answer ({@link #answeredUtterance}), 0 for none
     */
    public void recognize(final float[] data, int beamSize, final String languageCode, final int contextKey, final int utterance) {
        recognize(data, beamSize, languageCode, contextKey, generation.get(), utterance);
    }

    /** @param gen the generation the audio belongs to: after a stop() since, it is answered with nothing */
    public void recognize(final float[] data, int beamSize, final String languageCode, final int contextKey, final int gen, final int utterance) {
        if (enqueueExecutor.isShutdown()) return;   //destroyed: a late chunk from an old reference is dropped
        nie.translator.rtranslator.tools.Timeline.queued(data, System.currentTimeMillis(), utterance);   //desk check magi.221: one answer comes for it
        //adversarial desk review magi.161: started here, on the caller's thread. Started inside the queued task it
        //waited on the single "recognizer" thread until the part before was recognised , so
        //Gemini never ran beside our own model as magi.149 meant
        //magi.169: Android's own recognition (setting androidJaAsr) takes Gemini's place for Japanese when on
        final boolean androidAsr = data != null && AndroidJaAsr.enabled(global, bareLanguage(languageCode));
        //magi.263 (owner 12-11 "AICore congestion and duplicates"): Parakeet recognises Japanese since magi.240, but
        //Gemini was still started for every Japanese part: with compare off it was even taken first (Parakeet never
        //ran), with compare on it held AICore while Nano waited to translate (device 12-11 16:47: nano-jane waited
        //918-2888 ms for recognition). Gemini now runs for Japanese only to be compared (setting asrCompareJa)
        final boolean parakeetAlone = data != null && "ja".equals(bareLanguage(languageCode)) && !androidAsr
                && ParakeetJa.enabled(global)
                && !androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(AsrArbiter.KEY, false);
        final java.util.concurrent.Future<String> geminiJob = data == null || parakeetAlone ? null
                : androidAsr ? AndroidJaAsr.start(global, data)
                : GeminiJaAsr.enabled(global, bareLanguage(languageCode)) ? GeminiJaAsr.start(data, bareLanguage(languageCode),
                        "ja".equals(bareLanguage(languageCode)) && ParakeetJa.enabled(global)) : null;   //ja, vi (magi.163); magi.263: ja beside Parakeet only compares
        //magi.212: the recognizer was destroyed meanwhile: the job started above is not left running on AICore
        if (enqueueExecutor.isShutdown()) { if (geminiJob != null) geminiJob.cancel(true); return; }
        final long handedAt = SystemClock.elapsedRealtime();
        final nie.translator.rtranslator.tools.HeardPart part = waits(data, languageCode, null, contextKey, true, utterance);
        if (part != null) handedIn.incrementAndGet();
        stopOtherSpeculation(data);
        if (!enqueue(part, new Runnable() {
            @Override
            public void run() {
                if (part != null) handedIn.decrementAndGet();
                final float[] sound = part == null ? null : turnOf(part);
                if (gen != generation.get() || (part != null && sound == null)) {
                    if (geminiJob != null) geminiJob.cancel(true);
                    //dropped by stop(): still answered (empty), as every chunk is: the caller waits for it
                    //under its number (HandedParts)
                    flowPart = part == null ? 0 : part.flowPart;
                    answering = utterance;
                    notifyResult(UNDEFINED_TEXT, languageCode, 0, true);
                    return;
                }
                synchronized (lock) {
                    Log.d("recognizer","recognizingCalled");
                    if (sound != null) {
                        DataContainer one = new DataContainer(sound, languageCode);
                        one.flowPart = part.flowPart;
                        one.utterance = utterance;
                        one.gemini = geminiJob;
                        one.androidAsr = androidAsr;
                        one.gen = gen;
                        one.queuedAtMs = handedAt;
                        dataToRecognize.addLast(one);
                        if (dataToRecognize.size() >= 1 && !recognizing) {
                            recognize();
                        }
                    }
                }
            }
        })) { if (part != null) handedIn.decrementAndGet(); }
    }

    public void recognize(final float[] data, int beamSize, final String languageCode1, final String languageCode2) {
        recognize(data, beamSize, languageCode1, languageCode2, false, 0);
    }

    /** @param unvoiced magi.217: the recorder heard almost no voiced speech in it (BGM singing, knocks): answered in
     *                  turn with nothing, not recognised */
    public void recognize(final float[] data, int beamSize, final String languageCode1, final String languageCode2, final boolean unvoiced, final int utterance) {
        recognize(data, beamSize, languageCode1, languageCode2, unvoiced, generation.get(), utterance);
    }

    /** what stop() changes: read when a recording ends, and handed to {@link #recognize} with it when that is called later */
    public int generation() {
        return generation.get();
    }

    /** @param gen the generation the audio belongs to: after a stop() since, it is answered with nothing */
    public void recognize(final float[] data, int beamSize, final String languageCode1, final String languageCode2, final boolean unvoiced, final int gen, final int utterance) {
        if (enqueueExecutor.isShutdown()) return;   //destroyed: a late chunk from an old reference is dropped
        nie.translator.rtranslator.tools.Timeline.queued(data, System.currentTimeMillis(), utterance);   //desk check magi.221
        final long handedAt = SystemClock.elapsedRealtime();
        final nie.translator.rtranslator.tools.HeardPart part = waits(data, languageCode1, languageCode2, 0, !unvoiced, utterance);
        if (part != null) handedIn.incrementAndGet();
        stopOtherSpeculation(data);
        if (!enqueue(part, new Runnable() {
            @Override
            public void run() {
                if (part != null) handedIn.decrementAndGet();
                final float[] sound = part == null ? null : turnOf(part);
                if (gen != generation.get() || (part != null && sound == null)) {
                    flowPart = part == null ? 0 : part.flowPart;
                    answering = utterance;
                    notifyMultiResult(UNDEFINED_TEXT, languageCode1, 0, UNDEFINED_TEXT, languageCode2, 0);   //see above
                    return;
                }
                synchronized (lock) {
                    Log.d("recognizer","recognizingCalled");
                    if (sound != null) {
                        DataContainer two = new DataContainer(sound, languageCode1, languageCode2);
                        two.gen = gen;
                        two.flowPart = part.flowPart;
                        two.utterance = utterance;
                        two.unvoiced = unvoiced;
                        two.queuedAtMs = handedAt;
                        dataToRecognize.addLast(two);
                        if (dataToRecognize.size() >= 1 && !recognizing) {
                            recognize();
                        }
                    }
                }
            }
        })) { if (part != null) handedIn.decrementAndGet(); }
    }

    private void recognize() {
        recognizing = true;
        active = true; started++;
        DataContainer polled = dataToRecognize.pollFirst();
        if (polled != null) { flowPart = polled.flowPart; answering = polled.utterance; }
        if (polled != compareData) clearCompare();   //magi.166: a comparison belongs to one part (its re-pass included)
        if (polled != null) {   //how long the audio waited for the recognizer, and how many wait behind it
            if (askedBackAt > 0) {
                android.util.Log.i("model_memory", "first part after the models came back: waited " + (SystemClock.elapsedRealtime() - polled.queuedAtMs)
                        + " ms, of it for the models " + Math.max(0, cameBackAt - Math.max(askedBackAt, polled.queuedAtMs)) + " ms");
                askedBackAt = 0;
            }
            android.util.Log.i("queue", "recognition waited " + (SystemClock.elapsedRealtime() - polled.queuedAtMs) + "ms, " + (dataToRecognize.size() + handedIn.get()) + " behind");
        }
        if (polled != null && polled.second != null) {
            answerSecond(polled);
            polled = null;
        }
        if (polled != null && !polled.unvoiced) {   //magi.307
            long waited = SystemClock.elapsedRealtime() - polled.queuedAtMs;
            //the screen being off no longer drops a part (user 12-28: quiet and whispered speech is translated then too):
            //a whisper has no voiced reads at all
            boolean noVoice = PhraseSplit.automaticWithoutVoice(polled.data);
            if (PhraseSplit.skipWithoutVoice(noVoice, (dataToRecognize.size() + handedIn.get()), waited)) {
                android.util.Log.i("result", "no voiced speech while busy: not transcribed (" + (dataToRecognize.size() + handedIn.get()) + " behind, waited " + waited + " ms)");
                polled.unvoiced = true;   //answered with nothing just below, as a part the recorder marked
            }
        }
        //MagiTranslator: a song (someone singing nearby, a radio, a recreation session) is not translated
        if (polled != null && polled.unvoiced) {   //magi.217
            android.util.Log.i("result", "almost no voiced speech: not transcribed (" + (polled.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0]) + " ms)");
            dumpNoise(polled.data);
            notifyMultiResult(UNDEFINED_TEXT, polled.languageCode, 0, UNDEFINED_TEXT, polled.languageCode2, 0);
            polled = null;
        }
        if (polled != null && noiseOnly(polled.data) && !wellHeardAhead(polled)) {
            dumpNoise(polled.data);
            answerDropped(polled);
            polled = null;
        }
        if (polled != null && SingingDetector.isSinging(polled.data, Recorder.SAMPLE_RATE_CANDIDATES[0])) {
            android.util.Log.i("result", "singing: not transcribed");
            if (polled.gemini != null) { polled.gemini.cancel(true); polled.gemini = null; }
            if (polled.languageCode2 != null) {
                notifyMultiResult(UNDEFINED_TEXT, polled.languageCode, SINGING_SCORE, UNDEFINED_TEXT, polled.languageCode2, SINGING_SCORE);
            } else {
                notifyResult(UNDEFINED_TEXT, polled.languageCode, SINGING_SCORE, true);
            }
            polled = null;
        }
        //one-language parts by on-device Gemini speech recognition (the TPU instead of the CPU), where it is on; our own model
        //below when it gives nothing
        //magi.190: compare mode does not wait for Gemini first: its answer is taken when our model's result is ready (the same
        //wait limit, counted from here), then checked and arbitrated (resolveCompareGemini, notifyResult)
        if (polled != null && polled.gemini != null && compareMode(polled)) {
            compareData = polled;
            compareGeminiJob = polled.gemini;
            compareGeminiAndroid = polled.androidAsr;
            compareGeminiDeadline = SystemClock.elapsedRealtime() + (polled.androidAsr ? AndroidJaAsr.waitMs(polled.data) : GeminiJaAsr.waitMs(polled.data));
            compareGen = polled.gen;
            compareAudioMs = polled.data == null ? 0 : polled.data.length / 16L;
            synchronized (this) { comparePrevious = recentJa.peekLast(); }
            polled.gemini = null;
            android.util.Log.i("asr_compare", (polled.androidAsr ? "android" : "gemini") + " still running: Parakeet at once (in parallel)");
        }
        if (polled != null && polled.gemini != null) {
            String g = null;
            try {
                g = polled.gemini.get(polled.androidAsr ? AndroidJaAsr.waitMs(polled.data) : GeminiJaAsr.waitMs(polled.data), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                polled.gemini.cancel(true);
                android.util.Log.w(polled.androidAsr ? "android_asr" : "gemini_asr", "no answer in time (" + e.getClass().getSimpleName() + "): our own model used");
            }
            polled.gemini = null;
            //desk review magi.152: stopped meanwhile (screen left): answered empty like any dropped part, not shown
            if (polled.gen != generation.get()) {
                android.util.Log.i("gemini_asr", "stopped meanwhile: result dropped");
                notifyResult(UNDEFINED_TEXT, polled.languageCode, 0, true);
                polled = null;
                g = null;
            }
            //a sound tag or no letter at all (「[音楽]」「…」) is not speech: the same rule as for our own models
            final boolean compare = g != null && "ja".equals(bareLanguage(polled.languageCode))
                    && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(AsrArbiter.KEY, false);
            if (compare && PhraseSplit.isNoise(g, 0)) {
                android.util.Log.i("asr_compare", "gemini noise (" + g.length() + " chars): Parakeet alone");
                g = null;
            }
            if (g != null && PhraseSplit.isNoise(g, 0)) {
                android.util.Log.i("result", "dropped as noise (gemini): " + g.length() + " chars");
                notifyResult(UNDEFINED_TEXT, polled.languageCode, 0, true);
                polled = null;
                g = null;
            }
            //magi.299: the made-up checks
            if (g != null && madeUpAnyEngine(polled.androidAsr ? "android" : "gemini", g, polled.data)) {
                notifyResult(UNDEFINED_TEXT, polled.languageCode, 0, true);
                polled = null;
                g = null;
            }
            //magi.163 desk review: a letter outside the language's scripts (vi: Latin only) -> our own model recognises it
            if (g != null && isWrongScript(g, bareLanguage(polled.languageCode))) {
                android.util.Log.i("gemini_asr", "wrong script: our own model used");
                g = null;
            }
            if (g != null && compare) {
                //magi.166 compare mode: Parakeet recognises this part too; notifyResult picks one (AsrArbiter)
                android.util.Log.i("asr_compare", "gemini: " + nie.translator.rtranslator.tools.PrivacyLog.text(g) + " (Parakeet next)");
                compareData = polled;
                compareGemini = g;
                compareGen = polled.gen;
                compareAudioMs = polled.data == null ? 0 : polled.data.length / 16L;
                synchronized (this) { comparePrevious = recentJa.peekLast(); }
                g = null;
            }
            if (g != null) {
                dumpAudio(polled);
                android.util.Log.i("result", "result (" + (polled.androidAsr ? "android" : "gemini") + "): " + nie.translator.rtranslator.tools.PrivacyLog.text(g));
                if ("ja".equals(bareLanguage(polled.languageCode))) rememberJa(JaCareAsrFix.fix(g));   //Japanese only: magi.163 desk review
                answerEngine = polled.androidAsr ? "android" : "gemini";   //magi.414
                notifyResult(g, polled.languageCode, 0, true);
                polled = null;
            }
        }
        DataContainer data = polled;
        //magi.240 (desk check): the setting turned off: Parakeet's memory (about 0.6 GB) is given back.
        //magi.242: unused for PARAKEET_IDLE_MS (loaded all the time, it left no room for the translation): released too
        if (parakeet != null) {
            boolean off = !ParakeetJa.enabled(global);
            boolean jaPart = data != null && ("ja".equals(bareLanguage(data.languageCode))
                    || (data.languageCode2 != null && "ja".equals(bareLanguage(data.languageCode2))));   //about to use it (magi.245: two languages too)
            boolean idle = !jaPart && !kept("ja") && SystemClock.elapsedRealtime() - parakeetUsedAt > PARAKEET_IDLE_MS;
            if (off || idle) {
                closeParakeet(off ? "setting off" : "unused for " + PARAKEET_IDLE_MS / 60000 + " min");
            }
        }
        if (parakeetNe != null) {   //setting off, or unused for PARAKEET_IDLE_MS: its memory is given back, as Parakeet ja's
            boolean off = !ParakeetNe.enabled(global);
            boolean nePart = data != null && ("ne".equals(bareLanguage(data.languageCode))
                    || (data.languageCode2 != null && "ne".equals(bareLanguage(data.languageCode2))));
            if (off || (!nePart && !kept("ne") && SystemClock.elapsedRealtime() - parakeetNeUsedAt > PARAKEET_IDLE_MS)) {
                closeParakeetNe(off ? "setting off" : "unused for " + PARAKEET_IDLE_MS / 60000 + " min");
            }
        }
        if (vietAsr != null) {   //as the Nepali model
            boolean off = !VietAsr.enabled(global);
            boolean viPart = data != null && ("vi".equals(bareLanguage(data.languageCode))
                    || (data.languageCode2 != null && "vi".equals(bareLanguage(data.languageCode2))));
            boolean other = !off && !vietAsr.from.equals(VietAsr.dir(global));   //the setting vietAsrV2 was changed, or v2 has just come
            if (off || other || (!viPart && !kept("vi") && SystemClock.elapsedRealtime() - vietAsrUsedAt > PARAKEET_IDLE_MS)) {
                closeVietAsr(off ? "setting off" : other ? "another model chosen" : "unused for " + PARAKEET_IDLE_MS / 60000 + " min");
            }
        }
        if (data != null) hear(data);
        if (!dataToRecognize.isEmpty()){
            recognize();
        }else {
            recognizing = false;
            active = false;
        }
    }

    /**
     * One part heard by our own models and answered, always once: a missing answer would shift all later ones (results are
     * matched to requests in order). Each language has its model (Parakeet ja, Parakeet ne, VietASR); a part none of them can
     * hear is answered with nothing, and the user is told why.
     */
    private void hear(DataContainer data) {
        answered = false;
        japaneseAnswer = null;
        vietnameseAnswer = false;
        hearing.clear();
        hearing.add(bareLanguage(data.languageCode));
        if (data.languageCode2 != null) hearing.add(bareLanguage(data.languageCode2));
        try {
            if (data.languageCode2 != null ? hearTwo(data) : hearOne(data)) {
                lookForSecondLater(data);
                return;
            }
            //stopped meanwhile is no fault of a model
            if (data.gen == generation.get()) tellUnheard();
        } catch (RuntimeException e) {
            if (answered) throw e;   //the fault was in a listener, after the answer
            android.util.Log.w("recognizer", "part not recognised: " + e);
        }
        if (compareData == data) clearCompare();
        answerDropped(data);
    }

    // ---- the voice left out where two people speak at once (SecondVoice), and the language left out (LostLanguage) ----
    /** told on the recognizer thread; without one no second voice is looked for */
    public interface SecondVoiceListener {
        /** whether the phone has nothing else to do: nobody speaks and nothing is translated */
        boolean free();
        /** another voice was heard in the part {@code utterance}: to be handed back with {@link #answerSecond} under a number of its own */
        void heard(HeardSecond second);
    }

    public static final class HeardSecond {
        /** the part it was heard in */
        public final int utterance;
        public final String language1, language2;
        private final int gen;
        private final float[] sound;
        /** one of them is set: the language of the voice */
        private final ParakeetJa.Result japanese;
        private final VietAsr.Result vietnamese;
        /** the lost language is a sentence of its own and marked as any other; a second voice always */
        private final boolean whole;

        private HeardSecond(DataContainer d, float[] sound, ParakeetJa.Result japanese, VietAsr.Result vietnamese, boolean whole) {
            utterance = d.utterance; language1 = d.languageCode; language2 = d.languageCode2; gen = d.gen;
            this.sound = sound; this.japanese = japanese; this.vietnamese = vietnamese; this.whole = whole;
        }
    }

    private static final class Look {
        final DataContainer data;
        /** the Japanese text it was answered with, null: a Vietnamese one */
        final String whole;
        final long since = SystemClock.elapsedRealtime();
        /** the language that may be lost in it (LostLanguage) */
        int lost;
        /** where the windows begin, what each was, and how many are heard: it goes on here after an interruption */
        int[] windows, kinds;
        int next;
        long ms;
        final java.util.List<String> added = new java.util.ArrayList<>();
        final java.util.List<HeardSecond> found = new java.util.ArrayList<>();
        Look(DataContainer data, String whole, int lost) { this.data = data; this.whole = whole; this.lost = lost; }
    }

    private volatile SecondVoiceListener secondVoices;
    /** the Japanese text the part was answered with, null: another language, nothing, or no marks on doubtful rows (setting asrDoubt) */
    private String japaneseAnswer;
    /** the part was answered in Vietnamese; not without marks on doubtful rows either */
    private boolean vietnameseAnswer;
    private final java.util.ArrayDeque<Look> looks = new java.util.ArrayDeque<>();
    /** parts kept for a moment without work, at most; given up after so long; how often the moment is looked for */
    private static final int LOOKS = 3;
    private static final long LOOK_WITHIN_MS = 20_000, LOOK_EVERY_MS = 500;
    private final android.os.Handler lookTimer = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable lookAgain = () -> enqueue(this::lookForSecond);

    public void setSecondVoiceListener(SecondVoiceListener l) { secondVoices = l; }

    public void clearSecondVoiceListener(SecondVoiceListener l) { if (secondVoices == l) secondVoices = null; }

    /** the part is answered: looked at again once the phone has nothing else to do */
    private void lookForSecondLater(DataContainer d) {
        boolean japanese = japaneseAnswer != null && !japaneseAnswer.isEmpty();
        int lost = !japaneseAndVietnamese(d) ? LostLanguage.NONE : japanese ? LostLanguage.VI : vietnameseAnswer ? LostLanguage.JA : LostLanguage.NONE;
        if (secondVoices == null || !japanese && lost == LostLanguage.NONE || d.utterance == 0
                || d.gen != generation.get() || d.data.length <= SecondVoice.WINDOW) return;
        synchronized (looks) {
            while (looks.size() >= LOOKS) looks.pollFirst();
            looks.addLast(new Look(d, japanese ? japaneseAnswer : null, lost));
        }
        lookTimer.removeCallbacks(lookAgain);
        lookTimer.postDelayed(lookAgain, LOOK_EVERY_MS);
    }

    private boolean japaneseAndVietnamese(DataContainer d) {
        String one = bareLanguage(d.languageCode), two = d.languageCode2 == null ? "" : bareLanguage(d.languageCode2);
        return "ja".equals(one) && "vi".equals(two) || "vi".equals(one) && "ja".equals(two);
    }

    private boolean freeForSecond(SecondVoiceListener l, Look k) {
        return !destroyed && handedIn.get() == 0 && dataToRecognize.isEmpty() && k.data.gen == generation.get()
                && !nie.translator.rtranslator.plamo.PlamoEngine.generating && l.free();
    }

    /** recognizer thread: one part, its windows one by one; whatever comes meanwhile is heard first */
    private void lookForSecond() {
        SecondVoiceListener l = secondVoices;
        Look k;
        boolean done = false;
        synchronized (lock) {
            synchronized (looks) {
                looks.removeIf(o -> l == null || o.data.gen != generation.get() || SystemClock.elapsedRealtime() - o.since > LOOK_WITHIN_MS);
                k = looks.peekFirst();
            }
            if (k == null || l == null || parakeet == null) {
                synchronized (looks) { looks.clear(); }
                return;
            }
            if (freeForSecond(l, k)) {
                long t0 = SystemClock.elapsedRealtime();
                done = hearWindows(l, k);
                k.ms += SystemClock.elapsedRealtime() - t0;
                if (done) {
                    synchronized (looks) { looks.remove(k); }
                    android.util.Log.i("second_voice", k.found.size() + " rows added, " + k.next + " windows, " + k.ms + " ms"
                            + (k.lost == LostLanguage.NONE ? "" : ", lost " + (k.lost == LostLanguage.JA ? "ja" : "vi") + " in " + java.util.Arrays.toString(k.kinds)));
                }
            }
        }
        if (done) for (HeardSecond h : k.found) l.heard(h);
        synchronized (looks) { if (looks.isEmpty()) return; }
        lookTimer.removeCallbacks(lookAgain);
        lookTimer.postDelayed(lookAgain, LOOK_EVERY_MS);
    }

    /** the windows not heard yet, and then the stretch of the lost language; false: something else came, it goes on later */
    private boolean hearWindows(SecondVoiceListener l, Look k) {
        float[] audio = k.data.data;
        //only a model that is in memory already: loading one would hold up whoever speaks next
        if (k.lost != LostLanguage.NONE && vietAsr == null) k.lost = LostLanguage.NONE;
        if (k.lost == LostLanguage.NONE && k.whole == null) return true;
        if (k.lost != LostLanguage.NONE) vietAsrUsedAt = SystemClock.elapsedRealtime();
        if (k.windows == null) {
            if (k.lost == LostLanguage.VI) {
                VietAsr.Result r = k.data.vietnameseFirst != null ? k.data.vietnameseFirst : vietAsr.transcribe(audio);
                if (r == null || !LostLanguage.worthLooking(r.text, r.score)) k.lost = LostLanguage.NONE;
            }
            k.windows = k.lost != LostLanguage.NONE ? LostLanguage.windows(audio.length) : SecondVoice.windows(audio);
            k.kinds = new int[k.windows.length];
        }
        int[] loudest = k.whole == null ? new int[0] : SecondVoice.windows(audio);
        while (k.next < k.windows.length) {
            if (!freeForSecond(l, k)) return false;
            int at = k.next++, start = k.windows[at];
            float[] sound = SecondVoice.cut(audio, start);
            ParakeetJa.Result r = transcribeJapanesePart(sound);
            if (r == null) continue;
            if (k.lost != LostLanguage.NONE) {
                if (japaneseScript(r.text) && LostLanguage.japanese(r.text, r.ctcSure, r.vietnamese)) k.kinds[at] = LostLanguage.JA;
                else if (LostLanguage.soundsVietnamese(r.vietnamese)) {
                    VietAsr.Result v = vietAsr.transcribe(sound);
                    if (v != null && LostLanguage.vietnamese(v.text, v.score)) k.kinds[at] = LostLanguage.VI;
                }
            }
            if (java.util.Arrays.stream(loudest).noneMatch(x -> x == start) || !japaneseScript(r.text) || !SecondVoice.adds(r.text, r.ctcSure, k.whole, k.added)) continue;
            k.added.add(r.text);
            k.found.add(new HeardSecond(k.data, sound, r, null, false));
        }
        if (k.lost == LostLanguage.NONE) return true;
        int[] at = LostLanguage.stretch(k.kinds, k.lost, audio);
        if (at == null) return true;
        if (!freeForSecond(l, k)) return false;
        float[] sound = java.util.Arrays.copyOfRange(audio, at[0], at[1]);
        if (k.lost == LostLanguage.VI) {
            VietAsr.Result r = vietAsr.transcribe(sound);
            if (r != null && LostLanguage.worthLooking(r.text, r.score)) k.found.add(new HeardSecond(k.data, sound, null, r, true));
        } else {
            ParakeetJa.Result r = transcribeJapanesePart(sound);
            if (r != null && japaneseScript(r.text) && r.ctcSure >= LostLanguage.JA_ROW) k.found.add(new HeardSecond(k.data, sound, r, null, true));
        }
        return true;
    }

    /** any thread: answered in its turn as a part of its own, without being heard again; always once */
    public void answerSecond(final HeardSecond h, final int utterance) {
        enqueue(() -> {
            synchronized (lock) {
                DataContainer d = h.language2 == null ? new DataContainer(h.sound, h.language1) : new DataContainer(h.sound, h.language1, h.language2);
                d.gen = h.gen;
                d.utterance = utterance;
                d.second = h;
                dataToRecognize.addLast(d);
                if (!recognizing) recognize();
            }
        });
    }

    private void answerSecond(DataContainer d) {
        if (d.gen != generation.get()) { answerDropped(d); return; }
        ParakeetJa.Result ja = d.second.japanese;
        VietAsr.Result vi = d.second.vietnamese;
        String text = ja != null ? ja.text : vi.text;
        double score = ja != null ? ja.score : vi.score;
        if (!d.second.whole) AsrDoubt.record(text, true);
        else if (ja != null) weighDoubt(ja);
        else weighVietnamese(vi);
        answerEngine = ja != null ? "parakeet" : "vietasr";
        if (d.languageCode2 == null) notifyResult(text, d.languageCode, score, true);
        else if ((ja != null ? "ja" : "vi").equals(bareLanguage(d.languageCode))) notifyMultiResult(text, d.languageCode, score, UNDEFINED_TEXT, d.languageCode2, 0);
        else notifyMultiResult(UNDEFINED_TEXT, d.languageCode, 0, text, d.languageCode2, score);
    }

    /** set by every answer (recognizer thread) */
    private boolean answered = false;
    /** the languages of the part being heard: their models stay when memory is short (recognizer thread) */
    private final java.util.Set<String> hearing = new java.util.HashSet<>();

    private boolean hearOne(DataContainer data) {
        switch (String.valueOf(bareLanguage(data.languageCode))) {
            case "ja": return ParakeetJa.enabled(global) && ensureParakeet() && recognizeWithParakeet(data);
            case "ne": return ParakeetNe.enabled(global) && ensureParakeetNe() && recognizeNepali(data);
            case "vi": return VietAsr.enabled(global) && ensureVietAsr() && recognizeVietnamese(data);
            default: return false;
        }
    }

    /** a part heard in two languages (the centre mic): the Japanese model first; what neither model is sure of: decideTwo */
    private boolean hearTwo(DataContainer data) {
        boolean ja = "ja".equals(bareLanguage(data.languageCode)) || "ja".equals(bareLanguage(data.languageCode2));
        data.choice = RustChoice.create(CutRule.on());
        final boolean ahead = speculated != null;
        if (data.choice != null && RustChoice.leads()) {
            Boolean answered = leadTwo(data, ahead);
            if (answered != null) return answered;
            //Rust failed: Java's way from the beginning, as if the part had not been heard
            data.choice = null;
            data.parakeetFirst = data.nepaliFirst = null;
            data.vietnameseFirst = null;
            data.japaneseFailed = false;
            data.neBaseAsked = false;
        }
        boolean done = ja && ParakeetJa.enabled(global) && ensureParakeet() && parakeetFirstInDual(data) || data.gen == generation.get() && decideTwo(data);
        if (data.choice != null && done && data.gen == generation.get()) compareChoice(data, ahead);
        return done;
    }

    /** the models of the part's languages that are on are loaded */
    private boolean loaded(DataContainer d) {
        for (String l : new String[]{bareLanguage(d.languageCode), bareLanguage(d.languageCode2)}) {
            if ("ja".equals(l) && ParakeetJa.enabled(global) && parakeet == null || "ne".equals(l) && ParakeetNe.enabled(global) && parakeetNe == null
                    || "vi".equals(l) && VietAsr.enabled(global) && vietAsr == null) return false;
        }
        return true;
    }

    private void describe(DataContainer d, boolean ahead) {
        int models = (ParakeetJa.enabled(global) ? 1 : 0) | (ParakeetNe.enabled(global) ? 2 : 0) | (VietAsr.enabled(global) ? 4 : 0);
        d.choice.part(RustChoice.of(bareLanguage(d.languageCode)), RustChoice.of(bareLanguage(d.languageCode2)), d.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0],
                PhraseSplit.partSpeechReads(d.data), models, (ParakeetNe.firstInDual(global) ? 2 : 0) | (VietAsr.firstInDual(global) ? 4 : 0), ParakeetJa.dualGuard(global), ahead);
    }

    /** setting rustFlow: the same part decided by Rust from the same facts */
    private void compareChoice(DataContainer d, boolean ahead) {
        if (!loaded(d) || d.neBaseAsked) return;   //the Nepali text of the base model came later: Rust would weigh it from the start
        describe(d, ahead);
        d.choice.compare();
        d.choice = null;
    }

    /** setting rustFlow: Rust says what is found out next, and the answer. Null: Java goes on */
    private Boolean leadTwo(DataContainer d, boolean ahead) {
        describe(d, ahead);
        for (int step = 0; step < 20; step++) {
            if (d.gen != generation.get()) return false;
            int need = d.choice.next();
            if (need < 0) return null;
            if (need < RustChoice.NEED) {
                ParakeetJa.Result base = need == RustChoice.NOTHING ? d.nepaliFirst : orNeBase(d, d.nepaliFirst);   //not for noise without a voice
                if (base == d.nepaliFirst) return give(d, need);
                noteHeard(d, d.nepaliFirst = base, RustChoice.NE);   //the base model wrote something: weighed anew
                continue;
            }
            switch (need - RustChoice.NEED) {
                case 0:
                    if (!ensureParakeet()) { d.choice.skip(RustChoice.JA); d.japaneseFailed = true; break; }
                    long t0 = SystemClock.elapsedRealtime(), audioMs = d.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
                    noteHeard(d, d.parakeetFirst = hearJapaneseInDual(d), RustChoice.JA);
                    d.japaneseFailed = d.parakeetFirst == null;
                    long ms = SystemClock.elapsedRealtime() - t0;
                    //the line of parakeetFirstInDual; what is taken is said by the line of give
                    if (d.parakeetFirst != null) android.util.Log.i("metrics", "asr engine=parakeet lang=ja first=1 audio_ms=" + audioMs + " ms=" + ms + " rtf="
                            + (audioMs == 0 ? 0 : Math.round(ms * 100.0 / audioMs) / 100.0) + " p_score=" + Math.round(d.parakeetFirst.score * 100) / 100.0 + " taken=by_rust");
                    break;
                case 1: noteHeard(d, d.nepaliFirst = ensureParakeetNe() ? hearNepali(d.data) : null, RustChoice.NE); break;
                case 2: d.vietnameseFirst = noted(d, ensureVietAsr() ? hearVietnamese(d) : null); break;
                case 3:
                    ParakeetJa.Result start = ensureParakeetNe() ? hearNepali(java.util.Arrays.copyOf(d.data, d.choice.startMs * (Recorder.SAMPLE_RATE_CANDIDATES[0] / 1000))) : null;
                    d.choice.fact(RustChoice.NEPALI_START, start == null || !start.text.isEmpty());
                    break;
                case 4: speaksOnly(d, "ja"); break;
                case 5: speaksOnly(d, "ne"); break;
                case 6: speaksOnly(d, "vi"); break;
                case 7: d.choice.fact(RustChoice.VOICED, Voicing.periodicity(d.data, Recorder.SAMPLE_RATE_CANDIDATES[0]) >= Voicing.VOICED); break;
                case 8: d.choice.fact(RustChoice.ANY_VOICE, anyVoice(d.data)); break;
                case 9: d.choice.fact(RustChoice.MADE_UP, madeUpAnyEngine("parakeet", d.parakeetFirst.text, d.data)); break;
                case 10: d.choice.fact(RustChoice.MADE_UP + RustChoice.NE, madeUpAnyEngine("parakeet ne", d.nepaliFirst.text, d.data)); break;
                case 11: d.choice.fact(RustChoice.MADE_UP + RustChoice.VI, madeUpAnyEngine("vietasr", d.vietnameseFirst.text, d.data)); break;
                case 12: d.choice.loud(TwoLanguageRule.loudSeconds(d.data)); break;
                default: return null;
            }
        }
        return null;
    }

    /** the answer of Rust told to the listeners, as the ways of Java below do */
    private boolean give(DataContainer d, int answer) {
        boolean weighed = d.choice.weighed(), first = answer == RustChoice.of(bareLanguage(d.languageCode));
        android.util.Log.i("result", "two languages (rust): answer " + answer + (weighed ? ", weighed" : ""));
        if (heardAhead != null) heardAhead.clear();
        speculated = null;
        aheadToLog = null;
        switch (answer) {
            case RustChoice.JA: {
                dumpAudio(d);
                if (!weighed) d.parakeetFirst = ctcChecked(d.parakeetFirst, d);
                weighDoubt(d.parakeetFirst);
                rememberJa(JaCareAsrFix.fix(d.parakeetFirst.text));
                answerEngine = "parakeet";
                double other = weighed ? d.parakeetFirst.score - 1 : 0;
                if (first) notifyMultiResult(d.parakeetFirst.text, d.languageCode, d.parakeetFirst.score, UNDEFINED_TEXT, d.languageCode2, other);
                else notifyMultiResult(UNDEFINED_TEXT, d.languageCode, other, d.parakeetFirst.text, d.languageCode2, d.parakeetFirst.score);
                return true;
            }
            case RustChoice.NE: takeNepali(d, d.nepaliFirst, first); return true;
            case RustChoice.VI:
                dumpAudio(d);
                answerEngine = "vietasr";
                weighVietnamese(d.vietnameseFirst);
                if (first) notifyMultiResult(d.vietnameseFirst.text, d.languageCode, d.vietnameseFirst.score, UNDEFINED_TEXT, d.languageCode2, d.vietnameseFirst.score - 1);
                else notifyMultiResult(UNDEFINED_TEXT, d.languageCode, d.vietnameseFirst.score - 1, d.vietnameseFirst.text, d.languageCode2, d.vietnameseFirst.score);
                return true;
            case RustChoice.UNHEARD:
                if (weighed) dumpAudio(d);
                answerUnheard(d, 0);
                return true;
            case RustChoice.NOTHING:
                dumpNoise(d.data);
                notifyMultiResult(UNDEFINED_TEXT, d.languageCode, 0, UNDEFINED_TEXT, d.languageCode2, 0);
                return true;
            default: return false;
        }
    }

    /**
     * The part neither model took at once: the texts the two models wrote for it are weighed (TwoLanguageRule); the other row is
     * left empty, or both. A model that has not heard it yet hears it now. False when neither model can be used.
     */
    private boolean decideTwo(DataContainer d) {
        String one = bareLanguage(d.languageCode), two = bareLanguage(d.languageCode2);
        Heard a = heardAs(d, one), b = heardAs(d, two);
        if (a == null && b == null) return false;
        if (d.gen != generation.get()) return false;
        long audioMs = d.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
        String ta = usable(d, one, a, audioMs, b), tb = usable(d, two, b, audioMs, a);
        double sa = a == null ? 0 : a.score, sb = b == null ? 0 : b.score;
        double loud = TwoLanguageRule.loudSeconds(d.data);
        if (d.choice != null) d.choice.loud(loud);
        int pick = TwoLanguageRule.pick(one, ta, sa, two, tb, sb, loud);
        if (pick != 0) {
            boolean voice = anyVoice(d.data);
            if (d.choice != null) d.choice.fact(RustChoice.ANY_VOICE, voice);
            if (!voice) pick = 0;
        }
        android.util.Log.i("result", "two languages, neither sure: " + one + " " + Heard.numbers(a) + ", " + two + " " + Heard.numbers(b)
                + ", loud for " + Math.round(loud * 10) / 10.0 + " s"
                + " -> " + (pick == 0 ? "nothing" : pick == 1 ? one : two));
        String language = pick == 1 ? one : two;
        if (d.choice != null) d.choice.answer(pick == 0 ? RustChoice.UNHEARD : RustChoice.of(language));
        if (pick != 0 && "ne".equals(language)) {
            takeNepali(d, d.nepaliFirst, pick == 1);
            return true;
        }
        dumpAudio(d);
        if (pick == 0) {
            answerUnheard(d, 0);
            return true;
        }
        if ("ja".equals(language)) {
            weighDoubt(d.parakeetFirst);
            rememberJa(JaCareAsrFix.fix(pick == 1 ? ta : tb));
        }
        if ("vi".equals(language)) weighVietnamese(d.vietnameseFirst);
        answerEngine = "ja".equals(language) ? "parakeet" : "vietasr";
        //the row left out scores lower, so that the service takes the other one
        notifyMultiResult(pick == 1 ? ta : UNDEFINED_TEXT, d.languageCode, pick == 1 ? sa : sb - 1,
                pick == 2 ? tb : UNDEFINED_TEXT, d.languageCode2, pick == 2 ? sb : sa - 1);
        return true;
    }

    /** what one model wrote for a two-language part */
    private static final class Heard {
        final String text;
        final double score;

        Heard(String text, double score) {
            this.text = text == null ? "" : text;
            this.score = score;
        }

        /** for the log: no text */
        static String numbers(@Nullable Heard h) {
            return h == null ? "not heard" : h.text.isEmpty() ? "nothing" : letters(h.text) + " letters " + Math.round(h.score * 100) / 100.0;
        }
    }

    /** the part as the model of the language wrote it, heard now if it was not yet; null when that model cannot be used */
    @Nullable
    private Heard heardAs(DataContainer d, String language) {
        if (d.gen != generation.get()) return null;
        switch (String.valueOf(language)) {
            case "ja":
                if (d.parakeetFirst == null && !d.japaneseFailed && ParakeetJa.enabled(global) && ensureParakeet()) noteHeard(d, d.parakeetFirst = transcribeJapanesePart(d.data), RustChoice.JA);
                return d.parakeetFirst == null ? null : new Heard(d.parakeetFirst.text, d.parakeetFirst.score);
            case "ne":
                if (d.nepaliFirst == null) d.nepaliFirst = d.nepaliEarly;
                if (d.nepaliFirst == null && ParakeetNe.enabled(global) && ensureParakeetNe()) noteHeard(d, d.nepaliFirst = hearNepali(d.data), RustChoice.NE);
                ParakeetJa.Result base = orNeBase(d, d.nepaliFirst);
                if (base != d.nepaliFirst) noteHeard(d, d.nepaliFirst = base, RustChoice.NE);
                return d.nepaliFirst == null ? null : new Heard(d.nepaliFirst.text, d.nepaliFirst.score);
            case "vi":
                if (d.vietnameseFirst == null) d.vietnameseFirst = d.vietnameseEarly;
                if (d.vietnameseFirst == null && VietAsr.enabled(global) && ensureVietAsr()) d.vietnameseFirst = noted(d, hearVietnamese(d));
                return d.vietnameseFirst == null ? null : new Heard(d.vietnameseFirst.text, d.vietnameseFirst.score);
            default:
                return null;
        }
    }

    /** the text, or nothing when it cannot be speech of the language: noise, made up, a few letters of Japanese for a long part
     *  the other model wrote something for (setting dualGuard) */
    private String usable(DataContainer d, String language, @Nullable Heard h, long audioMs, @Nullable Heard other) {
        if (h == null || h.text.isEmpty()) return "";
        boolean ja = "ja".equals(language);
        if (ja && (!japaneseScript(h.text) || PhraseSplit.isNoise(h.text, h.score))) return "";
        if (ja && ParakeetJa.dualGuard(global) && sparse(h.text, audioMs) && other != null && !other.text.isEmpty()) return "";
        //L-04: a few letters the Japanese model is not sure of are a misheard word, not speech (TwoLanguageRule.shortUnsure)
        if (ja && ParakeetJa.dualGuard(global) && TwoLanguageRule.shortUnsure(h.text, h.score)) {
            android.util.Log.i("result", "two languages: short Japanese at " + Math.round(h.score * 100) / 100.0 + ": not taken");
            return "";
        }
        boolean madeUp = madeUpAnyEngine(ja ? "parakeet" : "vi".equals(language) ? "vietasr" : "parakeet ne", h.text, d.data);
        if (d.choice != null) d.choice.fact(RustChoice.MADE_UP + Math.max(0, RustChoice.of(language)), madeUp);
        return madeUp ? "" : h.text;
    }

    /** for {@link RustChoice}: what a model wrote for the part; null: it failed */
    private static void noteHeard(DataContainer d, @Nullable ParakeetJa.Result r, int language) {
        if (d.choice == null) return;
        if (r == null) d.choice.skip(language);
        else if (language == RustChoice.JA) d.choice.japanese(r.text, r.score, r.noVoice, r.vietnamese);
        else d.choice.heard(language, r.text, r.score);
    }

    private static VietAsr.Result noted(DataContainer d, @Nullable VietAsr.Result r) {
        if (d.choice != null) { if (r == null) d.choice.skip(RustChoice.VI); else d.choice.heard(RustChoice.VI, r.text, r.score); }
        return r;
    }

    /** the Japanese model is downloaded (Global: an app updated from a version that used Whisper) */
    public static boolean japaneseModelThere(Context context) { return ParakeetJa.installed(context); }

    private long toldUnheardAt = 0;
    private static final long TELL_UNHEARD_EVERY_MS = 60_000L;

    /** speech came and the model of its language is not there, or was not loaded: said on the screen, once a minute at most */
    private void tellUnheard() {
        boolean missing = false;
        for (String l : hearing) {
            missing |= "ja".equals(l) ? !ParakeetJa.enabled(global) : "ne".equals(l) ? !ParakeetNe.enabled(global) : "vi".equals(l) && !VietAsr.enabled(global);
        }
        android.util.Log.w("recognizer", "part not recognised: " + (missing ? "a speech model is not downloaded " : "the speech model was not loaded or failed ") + hearing);
        long now = SystemClock.elapsedRealtime();
        if (toldUnheardAt != 0 && now - toldUnheardAt < TELL_UNHEARD_EVERY_MS) return;
        toldUnheardAt = now;
        final int message = missing ? R.string.speech_model_missing : R.string.speech_model_not_loaded;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                android.widget.Toast.makeText(global, message, android.widget.Toast.LENGTH_LONG).show());
    }

    /** whether a model fits in memory; when not, the models of the languages not spoken now are released first */
    private boolean roomFor(java.io.File dir) {
        long size = nie.translator.rtranslator.tools.MemoryGuard.sizeOf(dir);
        if (nie.translator.rtranslator.tools.MemoryGuard.hasRoomFor(global, size)) return true;
        if (!dir.equals(ParakeetNeBase.dir(global))) closeParakeetNeBase();   //only a second hearing: first to go
        if (!hearing.contains("ja")) closeParakeet("memory short");
        if (!hearing.contains("ne")) closeParakeetNe("memory short");
        if (!hearing.contains("vi")) closeVietAsr("memory short");
        return nie.translator.rtranslator.tools.MemoryGuard.hasRoomFor(global, size);
    }

    /**
     * Whether a recognised text has a letter outside the scripts of its language (ja: kanji, kana, Latin;
     * vi: Latin). Other languages are not checked. Logged when it drops.
     */
    static boolean isWrongScript(String text, String language) {
        if (text == null || UNDEFINED_TEXT.equals(text)) return false;
        boolean ja = "ja".equals(language), vi = "vi".equals(language);
        if (!ja && !vi) return false;
        java.util.Optional<Character.UnicodeScript> bad = text.codePoints().filter(Character::isLetter)
                .mapToObj(Character.UnicodeScript::of)
                .filter(s -> s != Character.UnicodeScript.LATIN && s != Character.UnicodeScript.COMMON
                        && s != Character.UnicodeScript.INHERITED
                        && !(ja && (s == Character.UnicodeScript.HAN || s == Character.UnicodeScript.HIRAGANA
                                || s == Character.UnicodeScript.KATAKANA)))
                .findFirst();
        if (!bad.isPresent()) return false;
        android.util.Log.i("result", "dropped: " + bad.get() + " letters in a " + language + " row");
        return true;
    }

    /** below this average log-probability a one-language result is dropped (real speech scored above -1.9 on the device) */
    static final double MIN_SCORE = -2.0;
    /** the last accepted Japanese results, read by the context rules (careFixed) */
    private final java.util.ArrayDeque<String> recentJa = new java.util.ArrayDeque<>();
    private static final int RECENT_JA_RESULTS = 10;

    /** magi.344: the Japanese texts of the last parts that the context rules look at */
    private static final int CONTEXT_TEXTS = 3;

    private synchronized String recentJaTail(int n) {
        java.util.List<String> all = new java.util.ArrayList<>(recentJa);
        return String.join("\n", all.subList(Math.max(0, all.size() - n), all.size()));
    }

    private synchronized void rememberJa(String text) {
        recentJa.addLast(text);
        while (recentJa.size() > RECENT_JA_RESULTS) recentJa.removeFirst();
    }

    /**
     * magi.299: the made-up checks (whisper_made_up.txt, magi.296; more text than the speech heard,
     * magi.298), applied to every engine and language: true when this text is to be dropped
     */
    private static boolean madeUpAnyEngine(String engine, String text, @Nullable float[] audio) {
        if (text == null || text.isEmpty() || UNDEFINED_TEXT.equals(text)) return false;
        if (WhisperQuirks.madeUpText(text)) {
            android.util.Log.i("result", "dropped (" + engine + "): a made-up form (whisper_made_up.txt)");
            return true;
        }
        int reads = audio == null ? -1 : PhraseSplit.partSpeechReads(audio);
        if (PhraseSplit.tooMuchText(text, reads)) {
            //magi.426 (BUG-14): Parakeet does not make up long text; in loud noise the gate counts few speech reads,
            //so its text is kept when it fits the part's whole length at a speaking rate. The same for VietASR, a transducer too
            boolean vi = "vietasr".equals(engine);
            if ((vi || engine.startsWith("parakeet")) && audio != null && PhraseSplit.fitsPartLength(text, audio.length, Recorder.SAMPLE_RATE_CANDIDATES[0],
                    vi ? PhraseSplit.MAX_VI_LETTERS_PER_SECOND : PhraseSplit.MAX_LETTERS_PER_SECOND)) {
                android.util.Log.i("result", "kept (" + engine + "): " + text.length() + " chars over " + reads
                        + " speech reads, but it fits the part's " + (audio.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0]) + " ms");
                return false;
            }
            android.util.Log.i("result", "dropped (" + engine + "): " + text.length() + " chars over " + reads + " speech reads (more than was said)");
            return true;
        }
        return false;
    }

    private void emitNeResult(DataContainer data, String text, double score) {
        final String engine = "parakeet_ne";
        if (madeUpAnyEngine(engine.replace('_', ' '), text, data.data)) text = UNDEFINED_TEXT;   //magi.299
        answerEngine = engine;   //magi.414
        //not for a part stopped meanwhile: it is answered with nothing whatever was said
        if (nothing(text)) markUnheard(data, "ne");
        try {
            reportNe(data, text, score);
        } finally {
            unheard = null;
        }
    }

    /** the part's languages ("ja", "ja vi"), while its empty result is reported and somebody spoke in it */
    @Nullable
    private volatile String unheard = null;

    /** inside a result callback: the languages of a part somebody spoke in and nothing was recognised of, else null (noise,
     *  singing, a stopped part) */
    @Nullable
    public String unheardIn() { return unheard; }

    private void markUnheard(DataContainer d, String languages) {
        unheard = d.gen == generation.get() && PhraseSplit.spoken(d.data) ? languages : null;
        if (unheard != null) android.util.Log.i("result", "speech (" + languages + "), nothing recognised");
    }

    /** the empty result of a part the models could not make out */
    private void answerUnheard(DataContainer d, double score) {
        boolean two = d.languageCode2 != null;
        markUnheard(d, two ? bareLanguage(d.languageCode) + " " + bareLanguage(d.languageCode2) : bareLanguage(d.languageCode));
        try {
            if (two) notifyMultiResult(UNDEFINED_TEXT, d.languageCode, 0, UNDEFINED_TEXT, d.languageCode2, 0);
            else notifyResult(UNDEFINED_TEXT, d.languageCode, score, true);
        } finally {
            unheard = null;
        }
    }

    private void reportNe(DataContainer data, String text, double score) {
        if (data.reportAsMulti) {
            //magi.218: the recognizer chose Nepali, so the other row is not reported: the service's language detection
            //could not place a short Nepali text and translated the other row, the low-confidence Japanese the Nepali
            //model had replaced (device 12-09 16:36:55 「エネーオ」 -1.59 over केनियो -0.31; 16:39:37 「おにそりを」)
            String other = UNDEFINED_TEXT;
            if (data.neFirst) notifyMultiResult(text, "ne", data.neScore, other, data.otherCode, data.otherScore);
            else notifyMultiResult(other, data.otherCode, data.otherScore, text, "ne", data.neScore);
        } else {
            notifyResult(text, data.languageCode, score, true);
        }
    }

    /** magi.212: Gemini's wait after our own model heard nothing in the part */
    static final long NOTHING_GEMINI_WAIT_MS = 2000;

    // ===== magi.240: Parakeet ja =====
    @Nullable
    private ParakeetJa parakeet;
    private long parakeetRetryAt = 0;   //after a failed load: not tried again before then
    /** when Parakeet last recognised (or was loaded): released after PARAKEET_IDLE_MS without use */
    private long parakeetUsedAt = 0;
    private static final long PARAKEET_IDLE_MS = 10 * 60_000L;

    /** loads Parakeet (on the recognizer thread); false when it cannot be used */
    private boolean ensureParakeet() {
        if (parakeet != null) return true;
        if (SystemClock.elapsedRealtime() < parakeetRetryAt) return false;
        if (!roomFor(ParakeetJa.dir(global))) {
            android.util.Log.w("parakeet_ja", "not enough free memory");
            return false;   //tried again at the next part
        }
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        parakeet = ParakeetJa.load(global);
        memory.done("Parakeet ja " + (parakeet == null ? "not loaded" : "loaded"));
        parakeetUsedAt = SystemClock.elapsedRealtime();
        if (parakeet == null) parakeetRetryAt = parakeetUsedAt + 5 * 60_000L;
        return parakeet != null;
    }

    private void closeParakeet(String why) {
        if (parakeet == null) return;
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        parakeet.close();
        parakeet = null;   //loaded again by the next Japanese part that uses it
        android.util.Log.i("parakeet_ja", why + ": released");
        memory.done("Parakeet ja released");
    }

    /** the names in Settings (with the built-in ones, as the comparison with Gemini uses them) */
    private java.util.List<String> parakeetNames() {
        java.util.List<String> names = new java.util.ArrayList<>();
        for (String e : NameHints.entries(NameHints.withDefaults(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getString(NameHints.KEY, ""))))
            names.add(NameHints.name(e));
        return names;
    }

    /** recognises a Japanese part with Parakeet and reports it; false on an error */
    private boolean recognizeWithParakeet(DataContainer data) {
        return recognizeWithParakeetNow(data);
    }

    /** for the log, a number only: how sure the CTC head was for each piece (ParakeetJa.Result.ctcSure) */
    private static String ctcSure(ParakeetJa.Result r) {
        return " ctc_sure=" + (Double.isNaN(r.ctcSure) ? "?" : String.valueOf(Math.round(r.ctcSure * 100) / 100.0));
    }

    private boolean doubtOn() {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(AsrDoubt.KEY, false);
    }

    /** setting asrDoubt: the same for a Nepali text; one or two words far under the line are not translated either */
    private void weighNepali(String text, ParakeetJa.Result r) {
        if (!doubtOn()) {
            AsrDoubt.clear();
            return;
        }
        AsrDoubt.recordNepali(text, r.score, r.ctcSure);
        android.util.Log.i("asr_doubt", "ne p_score=" + Math.round(r.score * 100) / 100.0 + ctcSure(r) + " words=" + AsrDoubt.words(text)
                + " doubtful=" + AsrDoubt.marksNepali(text, r.score, r.ctcSure) + " translated=" + !AsrDoubt.skipsNepali(text, r.score, r.ctcSure));
    }

    /** setting asrDoubt: the same for a Vietnamese text, by its score alone; it is translated as before */
    private void weighVietnamese(@Nullable VietAsr.Result r) {
        if (r == null || r.text.isEmpty()) return;
        if (!doubtOn()) {
            AsrDoubt.clear();
            return;
        }
        vietnameseAnswer = true;
        AsrDoubt.recordVietnamese(r.text, r.score);
        android.util.Log.i("asr_doubt", "vi score=" + Math.round(r.score * 100) / 100.0 + " words=" + AsrDoubt.words(r.text)
                + " doubtful=" + AsrDoubt.marksVietnamese(r.text, r.score));
    }

    /** setting asrDoubt: a Japanese text about to be shown that is probably misheard gets a line under it (AsrDoubt) */
    private void weighDoubt(ParakeetJa.Result r) {
        if (!doubtOn()) {
            AsrDoubt.clear();
            return;
        }
        japaneseAnswer = r.text;
        boolean doubtful = AsrDoubt.marks(r.text, r.score, r.ctcSure);
        AsrDoubt.record(r.text, doubtful);
        android.util.Log.i("asr_doubt", "p_score=" + Math.round(r.score * 100) / 100.0 + ctcSure(r)
                + " letters=" + letters(r.text) + " doubtful=" + doubtful);
    }

    /** the transducer's Japanese text corrected by the CTC head's, both hearings of one part */
    private ParakeetJa.Result ctcChecked(ParakeetJa.Result r, DataContainer data) {
        //magi.365 (setting parakeetCtcCheck): the CTC head's opinion. A second sentence the transducer stopped before is
        //added from it; numbers that differ between the two heads are logged (the text keeps the transducer's).
        //When the transducer wrote nothing, a CTC text long enough is the result (CtcCheck.whole); a shorter one goes the
        //noise way below
        if (r.ctcText != null) {
            //magi.428 (setting ctcOneCharTail): a sentence-final kana (よ ね た す か な の) the CTC text ends with is taken too
            boolean oneChar = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(CtcCheck.ONE_CHAR_KEY, false);
            String add = r.text.isEmpty() ? null : CtcCheck.tailToAdd(r.text, r.ctcTail, r.ctcText, oneChar);
            boolean endTrim = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(CtcCheck.END_TRIM_KEY, false);
            boolean capCut = PhraseSplit.takeCapCut(data.data);   //magi.642: cut at the length cap, the speaker goes on
            if (add != null && r.tailAgain != null) {   //the transducer's own words for the tail
                String again = CtcCheck.heardAgain(r.text, r.tailAgain);
                //setting ctcEndTrim (device magi.642): not when they are other words than the CTC tail
                add = endTrim ? CtcCheck.heardAgain(r.text, r.tailAgain, r.ctcTail) : again;
                if (add == null && again != null) android.util.Log.i("asr_ctc", "heard again: " + again.length() + " chars not added, other words than the CTC tail");
            }
            boolean numbers = CtcCheck.numbersDiffer(r.text, r.ctcText, r.ctcTail);
            android.util.Log.i("asr_ctc", "tail=" + (add == null ? "none" : add.length() + " chars added")
                    + (r.tailAgain == null ? "" : " heard again: " + nie.translator.rtranslator.tools.PrivacyLog.text(r.tailAgain.isEmpty() ? "(none)" : r.tailAgain))
                    + (numbers ? " numbers differ "
                    + CtcCheck.numbers(r.text) + " / ctc " + CtcCheck.numbers(r.ctcText) : "")
                    + " | tdt: " + nie.translator.rtranslator.tools.PrivacyLog.text(r.text.isEmpty() ? "(none)" : r.text)
                    + " / ctc: " + nie.translator.rtranslator.tools.PrivacyLog.text(r.ctcText.isEmpty() ? "(none)" : r.ctcText));
            if (add != null) r = r.withText(CtcCheck.withTail(r.text, add));
            //setting ctcEndTrim (device magi.624): a doubtful text whose last clause the CTC head has no letter of loses that
            //clause. Not when a CTC tail was just added: that text ends with the CTC head's own words
            boolean trimmed = false;
            if (add == null && !r.text.isEmpty() && endTrim && CtcCheck.trimsTail(capCut, r.ctcSure)) {
                //the same setting (device magi.642): a part cut at the cap stops inside a word, and the transducer finishes
                //the word and the sentence on its own. Whatever its score: the next part hears those sounds again.
                //Also a part that seemed to end in a pause (device magi.677: the voice was lost, not over)
                String kept = CtcCheck.withoutTailAfterCut(r.text, r.ctcText);
                if (!kept.equals(r.text)) {
                    android.util.Log.i("asr_ctc", (capCut ? "cap cut: " : "end cut: ") + (r.text.length() - kept.length()) + " chars only the transducer wrote taken off");
                    r = r.withText(kept);
                    trimmed = true;
                }
            }
            if (!trimmed && !capCut && add == null && !r.text.isEmpty() && endTrim && AsrDoubt.doubtful(r.text, r.score, r.ctcSure)) {
                String kept = CtcCheck.withoutUnheardEnd(r.text, r.ctcText);
                if (!kept.equals(r.text)) {
                    android.util.Log.i("asr_ctc", "end trimmed: " + (r.text.length() - kept.length()) + " chars only the transducer wrote");
                    r = r.withText(kept);
                }
            }
            String whole = CtcCheck.whole(r.text, r.ctcText);
            if (whole != null) {
                android.util.Log.i("asr_ctc", "the transducer wrote nothing: the CTC head's text used (" + whole.length() + " chars)");
                r = r.withText(whole, CtcCheck.WHOLE_SCORE);
            }
            //magi.423 (setting ctcDigitFill, device magi.419: tdt 一二三五。 / ctc 一二三4五。): one number the transducer
            //left out between two tokens, put back from the CTC head when nothing else differs
            if (!r.text.isEmpty() && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                    .getBoolean(nie.translator.rtranslator.jane.CtcDigitFill.KEY, false)) {
                String f = nie.translator.rtranslator.jane.CtcDigitFill.fill(r.text, r.ctcText);
                if (f != null) {
                    android.util.Log.i("asr_ctc", "digit filled " + nie.translator.rtranslator.jane.CtcDigitFill.inserted(r.text, f));
                    r = r.withText(f);
                }
            }
            if (androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                    .getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.COUNTING_FIX_KEY, false)) {
                String c = nie.translator.rtranslator.jane.CountingNumbers.fromCtc(r.text, r.ctcText);   //magi.406
                if (c != null) {
                    android.util.Log.i("asr_ctc", "counting: the CTC head's numerals used (" + c.length() + " chars)");
                    r = r.withText(c);
                }
            }
        }
        return r;
    }

    private boolean recognizeWithParakeetNow(DataContainer data) {
        //a translation generating on the same cores: waited for (magi.224); magi.264: not when parallel
        final boolean overlap = nie.translator.rtranslator.plamo.PlamoEngine.generating;
        if (overlap && ParakeetJa.parallel(global)) android.util.Log.i("queue", "recognition beside the translation generating (parallel)");
        if (overlap && !ParakeetJa.parallel(global)) {
            active = false;
            long w0 = SystemClock.elapsedRealtime();
            while (nie.translator.rtranslator.plamo.PlamoEngine.generating && SystemClock.elapsedRealtime() - w0 < TRANSLATION_WAIT_MS
                    && data.gen == generation.get()) {
                try { Thread.sleep(20); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
            active = true; started++;
            android.util.Log.i("queue", "recognition waited " + (SystemClock.elapsedRealtime() - w0) + " ms for the translation generating");
        }
        long t0 = SystemClock.elapsedRealtime();
        //conversation mode: heard already while the recorder waited, and nobody spoke after it
        long token = PhraseSplit.speculationToken(data.data);
        //a hearing ahead that began after the one mid-speech does not take its place: the part cut there was heard again, without
        //what follows, and the end was made up (device magi.652)
        boolean mid = midResult != null && token != 0 && token == midResultToken && midResultGen == data.gen;
        ParakeetJa.Result ahead = mid ? midResult : aheadResult;
        if (mid) midResult = null; else aheadResult = null;
        ParakeetJa.Result r;
        boolean ours = ahead != null && !ahead.text.isEmpty() && (mid || token != 0 && token == aheadToken && aheadGen == data.gen);
        if (ours && !mid && goesOnAfter(data.data, aheadSamples)) ours = false;
        //nothing written ahead: the whole part is heard, nobody waits for a text that is not there
        if (ours) {
            r = ahead;
            android.util.Log.i("speculate", PhraseSplit.isMidToken(token) ? "mid-speech: the text heard is used; " + PhraseSplit.countMid(2, token, 0, 0) : "conversation: the text heard ahead is used; " + PhraseSplit.countAhead(1));
        } else {
            if (PhraseSplit.isMidToken(token)) android.util.Log.i("speculate", "mid-speech: heard again; " + PhraseSplit.countMid(3, token, 0, 0));
            else if (ahead != null) android.util.Log.i("speculate", "conversation: heard again; " + PhraseSplit.countAhead(2));
            r = transcribeJapanesePart(data.data);
        }
        if (r == null) return false;   //logged
        r = ctcChecked(r, data);
        //magi.293: the padded / unpadded comparison (parakeet_tail, magi.259-290) removed: the padding was measured, the
        //second encoder run only cost CPU
        if (madeUpAnyEngine("parakeet", r.text, data.data)) {   //magi.299
            if (data.gemini != null) { data.gemini.cancel(true); data.gemini = null; }
            notifyResult(UNDEFINED_TEXT, data.languageCode, 0, true);
            return true;
        }
        //nothing written, or too unsure: answered with nothing. The model leaves out noise, and speech far behind louder sound
        if (r.text.isEmpty() || r.score < MIN_SCORE) {
            //magi.428 (music, log only): the part's voicing beside the empty result, to tell singing from quiet speech
            String sound = "";
            if (r.text.isEmpty()) {
                double[] pv = PhraseSplit.partVoicing(data.data);
                sound = " (voiced reads " + (pv == null ? "-" : String.valueOf((int) pv[0])) + ", max voicing "
                        + (pv == null ? "-" : String.valueOf(Math.round(pv[1] * 100) / 100.0)) + ", speech reads "
                        + PhraseSplit.partSpeechReads(data.data) + ", part " + data.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0] + " ms)";
            }
            android.util.Log.i("parakeet_ja", (r.text.isEmpty() ? "nothing written" : "unsure (" + r.score + ")")
                    + " in " + (SystemClock.elapsedRealtime() - t0) + " ms" + sound + ": not recognised");
            //magi.378 (desk check of the A/B): the parts Parakeet is unsure of are compared too (kept=0); only the sure
            //ones were, so Gemini was never measured on the hard parts
            AbCompare.asr(global, data.data, r.text, SystemClock.elapsedRealtime() - t0, false);
            answerUnheard(data, r.score);
            return true;
        }
        long ms = SystemClock.elapsedRealtime() - t0;
        long audioMs = data.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
        dumpAudio(data);
        String text = r.text.isEmpty() ? UNDEFINED_TEXT : r.text;
        android.util.Log.i("result", "result: " + nie.translator.rtranslator.tools.PrivacyLog.text(text));
        android.util.Log.i("score", "score: " + r.score);
        android.util.Log.i("parakeet_ja", "ok in " + ms + " ms (features " + r.featMs + ", encoder " + r.encMs + ", decoding " + r.decMs
                + " ms; " + r.frames + " frames, " + r.tokens + " tokens) for " + audioMs + " ms of audio");
        android.util.Log.i("metrics", "asr engine=parakeet lang=ja overlap=" + (overlap ? 1 : 0) + " audio_ms=" + audioMs + " ms=" + ms + " rtf="
                + (audioMs == 0 ? 0 : Math.round(ms * 100.0 / audioMs) / 100.0) + " enc_ms=" + r.encMs + " dec_ms=" + r.decMs
                + " frames=" + r.frames + " tokens=" + r.tokens);
        nie.translator.rtranslator.tools.AsrDeviceLog.log(global, "parakeet_ja", r.encMs, ms, audioMs);
        android.util.Log.i("metrics", nie.translator.rtranslator.voice_translation.neural_networks.translation.SpeedVsNano.asr("ja", "parakeet", ms, audioMs));   //magi.320
        AbCompare.asr(global, data.data, text, ms, true);   //magi.320: A/B, Gemini on the same audio (log only)
        if (data.gen != generation.get()) {
            notifyResult(UNDEFINED_TEXT, data.languageCode, 0, true);
            return true;
        }
        weighDoubt(r);
        if (!UNDEFINED_TEXT.equals(text)) {
            rememberJa(JaCareAsrFix.fix(text));
            if (data.audioName != null) lastKeptAudio = data.audioName;
        }
        answerEngine = "parakeet";   //magi.414
        notifyResult(text, data.languageCode, r.score, true);
        return true;
    }

    // ===== the Nepali model of Parakeet's form (ParakeetNe) =====
    @Nullable
    private ParakeetJa parakeetNe;
    private boolean parakeetNeTried = false;
    private long parakeetNeRetryAt = 0;   //magi.435: > 0 after a failed load; ensureParakeetNe() tries again from then 
    private long parakeetNeUsedAt = 0;

    /** loads it once (on the recognizer thread); false when it cannot be used */
    private boolean ensureParakeetNe() {
        if (parakeetNe != null) return true;
        //magi.435: a failed load (memory, not downloaded yet, a later download) is tried again after a delay, not only after a restart
        if (parakeetNeTried && parakeetNeRetryAt > 0 && System.currentTimeMillis() >= parakeetNeRetryAt) { parakeetNeTried = false; parakeetNeRetryAt = 0; }
        if (parakeetNeTried) return false;
        if (!roomFor(ParakeetNe.dir(global))) {
            android.util.Log.w(ParakeetNe.TAG, "not enough free memory");
            return false;   //tried again at the next part
        }
        parakeetNeTried = true;
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        parakeetNe = ParakeetNe.load(global);
        memory.done("Parakeet ne " + (parakeetNe == null ? "not loaded" : "loaded"));
        parakeetNeUsedAt = SystemClock.elapsedRealtime();
        if (parakeetNe == null) parakeetNeRetryAt = System.currentTimeMillis() + 5 * 60_000L;   //magi.435
        return parakeetNe != null;
    }

    private void closeParakeetNe(String why) {
        closeParakeetNeBase();
        if (parakeetNe == null) return;
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        parakeetNe.close();
        parakeetNe = null;
        parakeetNeTried = false;   //loaded again by the next Nepali part
        android.util.Log.i(ParakeetNe.TAG, why + ": released");
        memory.done("Parakeet ne released");
    }

    /**
     * Setting parakeetNeFirstDual: the Nepali model hears a Japanese and Nepali part the Japanese model is not sure of
     * (ParakeetNe.ASK_BELOW; a short part: PhraseSplit.askNepaliWhenShort).
     * It is trained to write nothing for Japanese speech and noise, so what it writes is Nepali speech and is the result; when
     * it writes nothing the part is not Nepali (notNepali). A text that scores below takeFrom is not taken here: it is weighed
     * against the Japanese one at the end (decideTwo). Only beside Japanese: what it writes for speech in a third language is
     * not known.
     * startMs above 0: only so much of the start is heard, and the rest when something is written for it
     * (PhraseSplit.askNepaliAtStart, KNOWN_START_MS).
     * @return whether the part is answered
     */
    private boolean nepaliFirstInDual(DataContainer d, double takeFrom, int startMs) {
        if (d.nepaliFirst != null || d.languageCode2 == null || d.gen != generation.get()) return false;
        String one = bareLanguage(d.languageCode), two = bareLanguage(d.languageCode2);
        boolean first = "ne".equals(one) && "ja".equals(two);
        if (!first && !("ja".equals(one) && "ne".equals(two)) || !ParakeetNe.firstInDual(global) || !ensureParakeetNe()) return false;
        if (startMs > 0 && d.nepaliEarly == null) {
            ParakeetJa.Result start = hearNepali(java.util.Arrays.copyOf(d.data, startMs * (Recorder.SAMPLE_RATE_CANDIDATES[0] / 1000)));
            if (d.choice != null) d.choice.fact(RustChoice.NEPALI_START, start == null || !start.text.isEmpty());
            if (start != null && start.text.isEmpty()) {
                android.util.Log.i(ParakeetNe.TAG, "first (two languages): nothing in the first " + startMs + " ms of a long Japanese part: not Nepali");
                return false;
            }
        }
        ParakeetJa.Result r = orNeBase(d, d.nepaliEarly != null ? d.nepaliEarly : hearNepali(d.data));
        noteHeard(d, r, RustChoice.NE);
        if (r == null) return false;
        d.nepaliFirst = r;
        if (r.text.isEmpty()) return false;
        if (r.score < takeFrom) {
            android.util.Log.i(ParakeetNe.TAG, "first (two languages): unsure, not taken at once");
            return false;
        }
        android.util.Log.i(ParakeetNe.TAG, "first (two languages): Nepali taken");
        if (d.choice != null) d.choice.answer(RustChoice.NE);
        takeNepali(d, r, first);
        return true;
    }

    /** the two-language part is Nepali: the other row is left empty */
    private void takeNepali(DataContainer d, ParakeetJa.Result r, boolean first) {
        d.reportAsMulti = true;
        d.neFirst = first;
        d.neScore = r.score;
        d.otherCode = first ? d.languageCode2 : d.languageCode;
        d.otherScore = r.score - 1;   //the row left out
        reportNepali(d, r);
    }

    /** recognises a Nepali part and reports it; false on an error. Nothing written is an answer too: the model is trained to
     *  write nothing for noise and Japanese speech */
    private boolean recognizeNepali(DataContainer data) {
        ParakeetJa.Result r = orNeBase(data, hearNepali(data.data));
        if (r != null) reportNepali(data, r);
        return r != null;
    }

    /** the model of ParakeetNeBase, loaded when first needed (a long number, a short part without a text) and given back with parakeetNe */
    @Nullable
    private ParakeetJa parakeetNeBase;
    private long parakeetNeBaseRetryAt = 0;

    /** a number said digit by digit: the text of the base model when it has more digits, else {@code text} */
    private String withAllDigits(DataContainer data, String text) {
        if (text.isEmpty() || data.neBaseAsked || data.gen != generation.get() || !ParakeetNeBase.asks(global, text)) return text;
        ParakeetJa.Result r = hearByNeBase(data, "digits", false, b -> ParakeetNeBase.better(text, b.text));
        return r != null ? r.text : text;
    }

    /** the trained Nepali model wrote nothing for a short part: what the base model is sure of, else {@code r}. Beside
     *  Japanese only once the Japanese model has heard the part and is not sure of it. */
    private ParakeetJa.Result orNeBase(DataContainer d, @Nullable ParakeetJa.Result r) {
        if (r == null || !r.text.isEmpty() || d.neBaseAsked || d.gen != generation.get()
                || d.data.length > ParakeetNeBase.EMPTY_MOST_MS * (Recorder.SAMPLE_RATE_CANDIDATES[0] / 1000) || !ParakeetNeBase.installed(global)) return r;
        boolean two = d.languageCode2 != null;
        if (two) {
            if (!"ja".equals(bareLanguage(d.languageCode)) && !"ja".equals(bareLanguage(d.languageCode2))) return r;   //not measured beside another language
            ParakeetJa.Result ja = d.parakeetFirst;
            if (ja == null || !ja.text.isEmpty() && ja.score >= ParakeetNe.ASK_BELOW) return r;
        }
        d.neBaseAsked = true;
        ParakeetJa.Result b = hearByNeBase(d, "empty", true, x -> ParakeetNeBase.sureOfEmpty(two, x));
        return b != null ? b : r;
    }

    /** the part by the base model, when {@code takes} says so; null: not taken, or it cannot be used */
    @Nullable
    private ParakeetJa.Result hearByNeBase(DataContainer data, String why, boolean sure, java.util.function.Predicate<ParakeetJa.Result> takes) {
        try {
            long t0 = SystemClock.elapsedRealtime();
            if (parakeetNeBase == null) {
                if (t0 < parakeetNeBaseRetryAt) return null;
                if (!roomFor(ParakeetNeBase.dir(global))) {
                    android.util.Log.w(ParakeetNeBase.TAG, "not enough free memory");
                    return null;
                }
                nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
                parakeetNeBase = ParakeetNeBase.load(global);
                memory.done("Parakeet ne base " + (parakeetNeBase == null ? "not loaded" : "loaded"));
                if (parakeetNeBase == null) {
                    parakeetNeBaseRetryAt = SystemClock.elapsedRealtime() + 5 * 60_000L;
                    return null;
                }
            }
            long t1 = SystemClock.elapsedRealtime();
            ParakeetJa.Result r = hearNepaliWith(parakeetNeBase, data.data, sure);
            boolean taken = r != null && data.gen == generation.get() && takes.test(r);
            long ms = SystemClock.elapsedRealtime() - t1, audioMs = data.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
            android.util.Log.i("metrics", "asr engine=parakeet_ne_base why=" + why + " lang=ne audio_ms=" + audioMs + " ms=" + ms + " load_ms=" + (t1 - t0) + " taken=" + (taken ? 1 : 0)
                    + (sure && r != null ? " p_score=" + Math.round(r.score * 100) / 100.0 + ctcSure(r) : ""));
            return taken ? r : null;
        } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
            android.util.Log.w(ParakeetNeBase.TAG, why + ", not heard again: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private void closeParakeetNeBase() {
        if (parakeetNeBase == null) return;
        parakeetNeBase.close();
        parakeetNeBase = null;
        android.util.Log.i(ParakeetNeBase.TAG, "released");
    }

    private void reportNepali(DataContainer data, ParakeetJa.Result r) {
        dumpAudio(data);
        String text = withAllDigits(data, r.text);
        if (!text.isEmpty() && data.gen == generation.get()) weighNepali(text, r);
        //stopped meanwhile: still answered, with nothing
        emitNeResult(data, text.isEmpty() || data.gen != generation.get() ? UNDEFINED_TEXT : text, r.score);
    }

    @Nullable
    private ParakeetJa.Result hearNepaliWith(ParakeetJa model, float[] data, boolean sure) {
        ParakeetJa.setCtcCheck(false);   //one switch for both models; the check is made for Japanese
        ParakeetJa.setCtcSure(sure);
        boolean budget = nie.translator.rtranslator.tools.CpuSplit.budget();
        if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionStarts(nie.translator.rtranslator.plamo.PlamoEngine.generating);
        ParakeetJa.Result r;
        try {
            r = model.transcribeTail(data, ParakeetJa.tailPad(global), ParakeetJa.validLength(global));
        } finally {
            if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionEnds();
            //magi.435: the switch is static and shared; Japanese paths that do not set it again ran without the check after one Nepali part
            ParakeetJa.setCtcCheck(ParakeetJa.ctcCheck(global));
            ParakeetJa.setCtcSure(false);
        }
        return r;
    }

    /** what the Nepali model writes for the part, null on an error */
    @Nullable
    private ParakeetJa.Result hearNepali(float[] data) {
        long t0 = SystemClock.elapsedRealtime();
        parakeetNeUsedAt = t0;
        ParakeetJa.Result r = hearNepaliWith(parakeetNe, data, doubtOn());
        if (r == null) return null;
        long ms = SystemClock.elapsedRealtime() - t0, audioMs = data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
        android.util.Log.i("result", "result: " + nie.translator.rtranslator.tools.PrivacyLog.text(r.text.isEmpty() ? UNDEFINED_TEXT : r.text));
        android.util.Log.i("score", "score: " + r.score);
        android.util.Log.i("metrics", "asr engine=parakeet_ne lang=ne audio_ms=" + audioMs + " ms=" + ms + " rtf="
                + (audioMs == 0 ? 0 : Math.round(ms * 100.0 / audioMs) / 100.0) + " enc_ms=" + r.encMs + " dec_ms=" + r.decMs
                + " frames=" + r.frames + " tokens=" + r.tokens);
        nie.translator.rtranslator.tools.AsrDeviceLog.log(global, "parakeet_ne", r.encMs, ms, audioMs);
        return r;
    }

    // ===== Vietnamese by VietASR (VietAsr) =====
    @Nullable
    private VietAsr vietAsr;
    private long vietAsrRetryAt = 0;   //after a failed load: not tried again before then
    private long vietAsrUsedAt = 0;

    /** loads it (on the recognizer thread); false when it cannot be used */
    private boolean ensureVietAsr() {
        if (vietAsr != null) return true;
        if (SystemClock.elapsedRealtime() < vietAsrRetryAt) return false;
        if (!roomFor(VietAsr.dir(global))) {
            android.util.Log.w(VietAsr.TAG, "not enough free memory");
            return false;   //tried again at the next part
        }
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        vietAsr = VietAsr.load(global);
        memory.done("VietASR " + (vietAsr == null ? "not loaded" : "loaded"));
        vietAsrUsedAt = SystemClock.elapsedRealtime();
        if (vietAsr == null) vietAsrRetryAt = vietAsrUsedAt + 5 * 60_000L;
        return vietAsr != null;
    }

    private void closeVietAsr(String why) {
        if (vietAsr == null) return;
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        vietAsr.close();
        vietAsr = null;   //loaded again by the next Vietnamese part
        android.util.Log.i(VietAsr.TAG, why + ": released");
        memory.done("VietASR released");
    }

    /** recognises a Vietnamese part and reports it; false on an error. Nothing written is an answer too */
    private boolean recognizeVietnamese(DataContainer data) {
        VietAsr.Result r = hearVietnamese(data);
        if (r == null) return false;
        dumpAudio(data);
        //stopped meanwhile: still answered, with nothing
        String text = r.text.isEmpty() || data.gen != generation.get() || madeUpAnyEngine("vietasr", r.text, data.data) ? UNDEFINED_TEXT : r.text;
        if (!UNDEFINED_TEXT.equals(text) && r.score < VietAsr.FLOOR && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(VietAsr.KEY_FLOOR, false)) {
            android.util.Log.i(VietAsr.TAG, "score " + r.score + " under " + VietAsr.FLOOR + ": not translated (vietAsrScoreFloor)");
            text = UNDEFINED_TEXT;
        }
        answerEngine = "vietasr";
        if (UNDEFINED_TEXT.equals(text)) answerUnheard(data, r.score);
        else {
            weighVietnamese(r);
            notifyResult(text, data.languageCode, r.score, true);
        }
        return true;
    }

    /**
     * Setting vietAsrFirstDual: VietASR hears a Japanese and Vietnamese part the Japanese model is not sure of. It writes Vietnamese for Japanese speech too, but few words or unsure ones:
     * at least VietAsr.TAKE_WORDS words scored VietAsr.TAKE_FROM or more are Vietnamese speech, and the result. Otherwise the
     * text is weighed against the Japanese one at the end (decideTwo); when it writes nothing and the Japanese model
     * wrote nothing either, nobody spoke (parakeetFirstInDual). A part of sure Japanese comes here only when it sounds
     * Vietnamese, and stays Japanese unless VietASR is surer than that (VietAsr.TAKE_OVER_SURE).
     * @param sounds the Japanese model wrote something, but the part sounds Vietnamese
     * @param sure the Japanese text is sure; if not, one word of VietASR is enough for a part that sounds Vietnamese
     * @return whether the part is answered
     */
    private boolean vietnameseFirstInDual(DataContainer d, boolean sounds, boolean sure) {
        if (d.vietnameseFirst != null || d.languageCode2 == null || d.gen != generation.get()) return false;
        String one = bareLanguage(d.languageCode), two = bareLanguage(d.languageCode2);
        boolean first = "vi".equals(one) && "ja".equals(two);
        if (!first && !("ja".equals(one) && "vi".equals(two)) || !VietAsr.firstInDual(global) || !ensureVietAsr()) return false;
        VietAsr.Result r = noted(d, d.vietnameseEarly != null ? d.vietnameseEarly : hearVietnamese(d));
        if (r == null) return false;
        d.vietnameseFirst = r;
        if (r.text.isEmpty()) return false;
        boolean enough = sure ? r.clear(VietAsr.TAKE_OVER_SURE) : sounds || r.clear(VietAsr.TAKE_FROM);
        boolean madeUp = enough && madeUpAnyEngine("vietasr", r.text, d.data);
        if (enough && d.choice != null) d.choice.fact(RustChoice.MADE_UP + RustChoice.VI, madeUp);
        if (!enough || madeUp) {
            android.util.Log.i(VietAsr.TAG, "first (two languages): unsure, not taken at once");
            return false;
        }
        android.util.Log.i(VietAsr.TAG, "first (two languages): Vietnamese taken" + (sounds ? " by its sound" : ""));
        if (d.choice != null) d.choice.answer(RustChoice.VI);
        dumpAudio(d);
        answerEngine = "vietasr";
        String text = d.gen != generation.get() ? UNDEFINED_TEXT : r.text;   //stopped meanwhile: still answered, with nothing
        weighVietnamese(r);
        if (first) notifyMultiResult(text, d.languageCode, r.score, UNDEFINED_TEXT, d.languageCode2, r.score - 1);
        else notifyMultiResult(UNDEFINED_TEXT, d.languageCode, r.score - 1, text, d.languageCode2, r.score);
        return true;
    }

    /** what VietASR writes for the part, null on an error */
    @Nullable
    private VietAsr.Result hearVietnamese(DataContainer data) {
        long t0 = SystemClock.elapsedRealtime();
        vietAsrUsedAt = t0;
        boolean budget = nie.translator.rtranslator.tools.CpuSplit.budget();
        if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionStarts(nie.translator.rtranslator.plamo.PlamoEngine.generating);
        VietAsr.Result r;
        try {
            r = vietAsr.transcribe(data.data);
        } finally {
            if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionEnds();
        }
        if (r == null) return null;
        long ms = SystemClock.elapsedRealtime() - t0, audioMs = data.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
        android.util.Log.i("result", "result: " + nie.translator.rtranslator.tools.PrivacyLog.text(r.text.isEmpty() ? UNDEFINED_TEXT : r.text));
        android.util.Log.i("score", "score: " + r.score);
        android.util.Log.i("metrics", "asr engine=vietasr lang=vi audio_ms=" + audioMs + " ms=" + ms + " rtf="
                + (audioMs == 0 ? 0 : Math.round(ms * 100.0 / audioMs) / 100.0) + " enc_ms=" + r.encMs + " dec_ms=" + r.decMs + " tokens=" + r.tokens);
        nie.translator.rtranslator.tools.AsrDeviceLog.log(global, "vietasr", r.encMs, ms, audioMs);
        return r;
    }

    /**
     * Drops the chunks waiting for recognition. The queue is only touched under {@code lock}, which recognition holds
     * for a whole utterance, so the clear runs on the recognizer's own thread (callers are on the main thread): chunks
     * handed in before stop() are dropped, chunks handed in after it are kept. The utterance in progress finishes.
     */
    public void stop(){
        generation.incrementAndGet();   // chunks still waiting in the executor are skipped
        if (enqueueExecutor.isShutdown()) return;
        enqueue(() -> {
            synchronized (lock) {
                //each dropped chunk is answered (empty): results are matched to requests in order by the caller
                for (DataContainer d; (d = dataToRecognize.pollFirst()) != null; ) answerDropped(d);
            }
        });
    }

    /** setting partVoiceCheck (trial, off): a part without a voice in it; when the check cannot run, false.
     *  Listening with a button too (device magi.629: its parts went on unchecked), but only a part the recorder did not
     *  count as spoken: on the device (magi.627) none of the 46 parts the check stopped was one, and speech does not wait */
    private boolean noiseOnly(float[] audio) {
        if (audio == null || !androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(PartVoice.KEY, false)) return false;
        if (!PhraseSplit.automatic(audio) && (PhraseSplit.partVoicing(audio) == null || PhraseSplit.spoken(audio))) return false;
        synchronized (noiseAskedLock) {
            //the reducer's word counts too: of 683 public voices in noise as loud as them (desk) the check alone took 42 for noise, both
            //together 7; of 240 noises 4 more go on to the recogniser, which wrote nothing for them
            if (audio != noiseAsked) { noiseAnswer = !anyVoice(audio) && !reducerHearsVoice(audio); noiseAsked = audio; }
            return noiseAnswer;
        }
    }

    private boolean reducerHearsVoice(float[] audio) {
        boolean voice = false;
        try {
            voice = NoiseReducer.leavesVoice(global, audio);
        } catch (RuntimeException | LinkageError e) {
            android.util.Log.w("part_voice", "the noise reducer was not asked: " + e);
        }
        if (voice) android.util.Log.i("part_voice", "noise to the check, but a voice was left by the noise reduction: heard");
        return voice;
    }

    /** the text heard ahead of this part was surely spoken: it stays, although the part check found no voice (device magi.653: three
     *  sentences of a soft radio were on the screen already and were taken away) */
    private boolean wellHeardAhead(DataContainer d) {
        long token = PhraseSplit.speculationToken(d.data);
        ParakeetJa.Result r = token == 0 ? null : token == midResultToken && midResultGen == d.gen ? midResult
                : token == aheadToken && aheadGen == d.gen ? aheadResult
                //an automatic recording (speculate): its result was not looked at here, a sure sentence was dropped (device magi.677)
                : token == speculatedToken && speculatedGen == d.gen ? speculated : null;
        if (r == null || !AsrDoubt.wellHeard(r.text, r.score, r.ctcSure)) return false;
        android.util.Log.i("part_voice", "no voice, but the text heard ahead is sure (" + Math.round(r.ctcSure * 100) / 100.0 + "): it stays");
        return true;
    }

    /** any thread, before the recording is looked at for another speaker (SpeakerSplit): the same answer as the
     *  recogniser will get for it, heard once. A recording of noise is not cut: its parts would not be checked */
    public boolean noiseOnlyAhead(float[] audio) {
        return noiseOnly(audio);
    }

    private final Object noiseAskedLock = new Object();
    private float[] noiseAsked;   //the last sound asked about, by identity
    private boolean noiseAnswer;

    /** whether somebody speaks in this sound (PartVoice); true when that cannot be checked */
    private boolean anyVoice(float[] audio) {
        synchronized (noiseAskedLock) {   //asked from two threads since noiseOnlyAhead: one at a time, so the kept answer belongs to its sound
            return anyVoiceOnce(audio);
        }
    }

    private boolean anyVoiceOnce(float[] audio) {
        if (partVoiceFailed) return true;
        if (audio == partVoiceAudio) return partVoiceAny;   //the same part asked again (device magi.627: twice for one part)
        try {
            long t0 = SystemClock.elapsedRealtime();
            float p = PartVoice.highest(PartVoice.forCheck(audio));
            boolean noise = p < PartVoice.VOICE;
            partVoiceAudio = audio;
            partVoiceAny = !noise;
            android.util.Log.i("part_voice", "highest voice " + Math.round(p * 100) / 100.0 + " in " + (audio.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0])
                    + " ms of audio, " + (SystemClock.elapsedRealtime() - t0) + " ms" + (noise ? ": noise" : ""));
            return !noise;
        } catch (Exception | LinkageError e) {
            partVoiceFailed = true;   //until the next start of the recognizer
            android.util.Log.w("part_voice", "not checked: " + e);
            return true;
        }
    }

    private boolean partVoiceFailed = false;
    /** the part last checked by anyVoice and its answer (under noiseAskedLock) */
    private float[] partVoiceAudio = null;
    private boolean partVoiceAny = true;

    /** an empty result for a chunk that is not transcribed (stop()), in the form its request expects */
    private void answerDropped(DataContainer d) {
        //magi.179: its Gemini job is not wanted any more (the gate's count is released by the job's done())
        if (d.gemini != null) { d.gemini.cancel(true); d.gemini = null; }
        answering = d.utterance;
        if (d.languageCode2 != null) {
            notifyMultiResult(UNDEFINED_TEXT, d.languageCode, 0, UNDEFINED_TEXT, d.languageCode2, 0);
        } else {
            notifyResult(UNDEFINED_TEXT, d.languageCode, 0, true);
        }
    }

    /**
     * Releases the sessions and the recognizer thread (Global.deleteSpeechRecognizer, e.g. after a failed load, before
     * the next load creates a new Recognizer). Queued chunks are dropped; an utterance in progress finishes first,
     * because the close runs on the recognizer's own thread under {@code lock}.
     */
    public void destroy() {
        destroyed = true;   //set before the close is queued: a load finishing after it closes its own sessions
        generation.incrementAndGet();
        try {
            enqueueExecutor.execute(() -> {
                synchronized (lock) {
                    //magi.381 (desk check): each queued chunk is answered (empty), as stop() does: cleared unanswered,
                    //the service's count of parts being recognised never went back down (the status stayed 「認識中」
                    //and turned into the stuck warning) and its manual results were matched to the wrong requests
                    for (DataContainer d; (d = dataToRecognize.pollFirst()) != null; ) answerDropped(d);
                    if (parakeet != null) { parakeet.close(); parakeet = null; }   //magi.240
                    if (parakeetNe != null) { parakeetNe.close(); parakeetNe = null; }
                    closeParakeetNeBase();
                    if (vietAsr != null) { vietAsr.close(); vietAsr = null; }
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException alreadyDestroyed) {
            return;
        }
        enqueueExecutor.shutdown();   //the thread ends after the close above
    }

    public void addCallback(final RecognizerListener callback) {
        callbacks.add(callback);
    }

    public void removeCallback(RecognizerListener callback) {
        callbacks.remove(callback);
    }

    public void addMultiCallback(final RecognizerMultiListener callback) {
        multiCallbacks.add(callback);
    }

    public void removeMultiCallback(RecognizerMultiListener callback) {
        multiCallbacks.remove(callback);
    }

    /** magi.332: a final Japanese text for the context words (setting asrContextTerms, off by default) */
    private void rememberContext(String text, String languageCode, double score) {
        rememberTopic(text, languageCode, score);   //magi.369
        boolean on = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(AsrContextTerms.KEY, false);
        AsrContextTerms.enabled = on;
        if (!on) { AsrContextTerms.get().clear(); return; }
        if (text == null || UNDEFINED_TEXT.equals(text) || !"ja".equals(bareLanguage(languageCode))) return;
        long now = System.currentTimeMillis();
        java.util.List<String> dict = AsrTerms.dictionary();
        //magi.338: counts only (no words): how many favoured context words this text holds, then the new total
        int hits = AsrContextTerms.get().hits(text, now, dict);
        AsrContextTerms.get().add(text, score, now);
        android.util.Log.i("result", "context words: " + AsrContextTerms.get().terms(now, dict).size() + " (hits in this text: " + hits + ")");
    }

    /** magi.369 (setting asrTopicTerms, off by default): the texts the topic of the last minutes is read from */
    private void rememberTopic(String text, String languageCode, double score) {
        boolean on = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(AsrTopicTerms.KEY, false);
        AsrTopicTerms.enabled = on;
        if (!on) { AsrTopicTerms.clear(); return; }
        if (!AsrTopicTerms.hasSections()) {
            java.util.List<AsrTopicTerms.Section> all = new java.util.ArrayList<>();
            //the user's changes to these (Settings, DictOverlay) are read here once: a change shows after a restart
            for (nie.translator.rtranslator.jane.DictOverlay.Dict d : new nie.translator.rtranslator.jane.DictOverlay.Dict[]{
                    nie.translator.rtranslator.jane.DictOverlay.TERMS_JA_NE, nie.translator.rtranslator.jane.DictOverlay.TERMS_JA_VI}) {
                String f = d.path;
                try (java.io.Reader r = nie.translator.rtranslator.jane.DictOverlay.open(d.id, global.getAssets().open(f))) {
                    if (r != null) all.addAll(AsrTopicTerms.parse(r));
                } catch (java.io.IOException e) {
                    android.util.Log.w("asr_topic", f + " not read: " + e.getClass().getSimpleName());
                }
            }
            AsrTopicTerms.setSections(all);
            android.util.Log.i("asr_topic", all.size() + " topic sections");
        }
        if (text == null || UNDEFINED_TEXT.equals(text) || !"ja".equals(bareLanguage(languageCode)) || score < PromptContext.MIN_SCORE) return;
        AsrTopicTerms.add(text, System.currentTimeMillis());
    }

    /** Japanese care words misheard as homophones (ベッドに異常して -> 移乗して), fixed before anyone sees the text */
    private String careFixed(String text, String languageCode) {
        if (!"ja".equals(bareLanguage(languageCode)) || text == null || text.equals(UNDEFINED_TEXT)) return text;
        //then the misheard forms of names the user listed (古田=フルタ/フルッタ, Settings)
        //magi.173: one asr_fix line when anything changed: which step, the frame changes (care words, shown only with
        //conversation-text logging on), names only counted (a registered name is personal)
        String rules = JaCareAsrFix.fixRules(text);
        //magi.344 (setting jaTransferContext, on by default since 12-24): care words told by the last Japanese texts
        boolean contextChanged = false;
        String contextLines = "";
        if (androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(JaCareAsrFix.CONTEXT_KEY, true)) {
            String recent = recentJaTail(CONTEXT_TEXTS);
            String withContext = JaCareAsrFix.fixWithContext(rules, recent);
            contextChanged = !withContext.equals(rules);
            if (contextChanged) contextLines = JaCareAsrFix.firedContextLines(rules, recent);
            rules = withContext;
        }
        java.util.List<String> frame = new java.util.ArrayList<>();
        String care = CareFrameFix.fix(rules, frame);
        String fixed = NameHints.fix(care,
                NameHints.withDefaults(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getString(NameHints.KEY, "")));
        //magi.242: the user's own replacements (Settings), after the built-in fixes
        String named = fixed;
        fixed = AsrReplacements.apply(named, AsrReplacements.parse(
                androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getString(AsrReplacements.KEY, "")));
        //the user's words in Latin letters written with their capitals (adl -> ADL): the model has small letters only
        fixed = nie.translator.rtranslator.jane.LatinCase.restore(fixed);
        boolean ruleChanged = !text.equals(rules), nameChanged = !care.equals(named), userChanged = !named.equals(fixed);
        if (ruleChanged || !frame.isEmpty() || nameChanged || userChanged) {
            //12-29: which table lines did it (asr_care_fix.tsv / asr_care_context.tsv), numbers only
            android.util.Log.i("asr_fix", "rules=" + (ruleChanged ? 1 : 0) + (ruleChanged ? " lines=" + JaCareAsrFix.firedLines(text) : "")
                    + (contextChanged ? " context=1 context_lines=" + contextLines : "") + " frame=" + frame.size() + " names=" + (nameChanged ? 1 : 0) + " user=" + (userChanged ? 1 : 0)
                    + (frame.isEmpty() ? "" : " " + nie.translator.rtranslator.tools.PrivacyLog.text(String.join(", ", frame))));
        }
        return fixed;
    }

    /** Settings "save the recognition audio": an m4a copy of every language's source audio (Japanese, Vietnamese,
     *  Nepali...), whose name is logged before the result lines (and kept in the conversation log) */
    private static void dumpAudio(DataContainer data) {
        //magi.362: the scene of the part (setting sceneLog, off by default), once per part
        if (data != null) nie.translator.rtranslator.tools.SceneLog.log(data.data, Recorder.SAMPLE_RATE_CANDIDATES[0], "part");
        if (data == null || !nie.translator.rtranslator.tools.AudioDump.enabled()) return;
        String name = nie.translator.rtranslator.tools.AudioDump.save(data.data, Recorder.SAMPLE_RATE_CANDIDATES[0],
                bareLanguage(data.languageCode) + (data.languageCode2 != null ? "+" + bareLanguage(data.languageCode2) : ""));
        if (name != null) android.util.Log.i("result", "audio: Download/MagiTranslator/" + name);
        data.audioName = name;
    }

    /** magi.307: a part not transcribed as noise (rustling, beeps) is saved too, as asr_..._noise.m4a with its recorder
     *  counts in the log, to build a noise filter from (setting "save the recognition audio") */
    private static void dumpNoise(float[] audio) {
        nie.translator.rtranslator.tools.SceneLog.log(audio, Recorder.SAMPLE_RATE_CANDIDATES[0], "noise");   //magi.362
        if (audio == null || !nie.translator.rtranslator.tools.AudioDump.enabled()) return;
        String name = nie.translator.rtranslator.tools.AudioDump.save(audio, Recorder.SAMPLE_RATE_CANDIDATES[0], "noise");
        if (name == null) return;
        double[] v = PhraseSplit.partVoicing(audio);
        android.util.Log.i("result", "noise audio: Download/MagiTranslator/" + name + ", " + (audio.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0]) + " ms"
                + (v != null ? ", speech reads " + PhraseSplit.partSpeechReads(audio) + ", voiced reads " + (int) v[0] + ", max voicing " + Math.round(v[1] * 100) / 100.0 : ""));
    }

    /** compare mode (setting asrCompareJa) for a Japanese part */
    private boolean compareMode(DataContainer d) {
        return "ja".equals(bareLanguage(d.languageCode))
                && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(AsrArbiter.KEY, false);
    }

    /**
     * magi.190: Gemini's answer for the part Parakeet has just recognised (it ran beside it), with what was left of
     * its wait, and the same checks as when it was taken first: noise or a wrong script -> Parakeet alone.
     */
    /** @return false when listening was stopped meanwhile (the part is then dropped, as before magi.190) */
    private boolean resolveCompareGemini() { return resolveCompareGemini(false); }

    /** @param heardNothing Parakeet found no speech (silence, noise, a caption): Gemini waited for at most
     *                        {@link #NOTHING_GEMINI_WAIT_MS} more (magi.212) */
    private boolean resolveCompareGemini(boolean heardNothing) {
        java.util.concurrent.Future<String> job = compareGeminiJob;
        if (job == null) return true;
        compareGeminiJob = null;
        //stopped meanwhile: no wait, and the part is dropped. magi.197: it was not (compareGemini stayed null, so
        //arbitrate never ran)
        if (compareGen != generation.get()) { job.cancel(true); return false; }
        String tag = compareGeminiAndroid ? "android_asr" : "gemini_asr";
        String g = null;
        long left = Math.max(0, compareGeminiDeadline - SystemClock.elapsedRealtime());
        //magi.212: nothing heard by our own model: Gemini gets 2 s more, not its whole wait (the microphone is off meanwhile)
        if (heardNothing) left = Math.min(left, NOTHING_GEMINI_WAIT_MS);
        try {
            g = job.get(left, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            job.cancel(true);
            android.util.Log.w(tag, "no answer in time (" + e.getClass().getSimpleName() + ", " + left + " ms left): Parakeet used");
        }
        DataContainer d = compareData;
        if (g != null && PhraseSplit.isNoise(g, 0)) {
            android.util.Log.i("asr_compare", "gemini noise (" + g.length() + " chars): Parakeet alone");
            g = null;
        }
        if (g != null && d != null && isWrongScript(g, bareLanguage(d.languageCode))) {
            android.util.Log.i(tag, "wrong script: Parakeet used");
            g = null;
        }
        if (g != null) android.util.Log.i("asr_compare", "gemini: " + nie.translator.rtranslator.tools.PrivacyLog.text(g) + " (" + left + " ms were left)");
        compareGemini = g;
        return true;
    }

    private void notifyResult(String text, String languageCode, double confidenceScore, boolean isFinal) {
        notifyResultChecked(text, languageCode, confidenceScore, isFinal);
    }

    // magi.409: the result heard ahead (recognizer thread)
    @Nullable
    private ParakeetJa.Result speculated;
    private long speculatedToken, speculatedAt, speculatedMs;
    private int speculatedGen, speculatedSamples;
    /** magi.413 (setting speculateStabilityLog, log only): the texts heard ahead since the last recording handed on;
     *  null until the setting is first on, emptied without a log once it is off (recognizer thread) */
    @Nullable
    private java.util.ArrayList<HeardAhead> heardAhead;
    private static final int HEARD_AHEAD_MAX = 8;

    private static final class HeardAhead {
        final ParakeetJa.Result result;
        final int samples;
        final float[] probes;
        /** recognition time; from the recorder's last voice to the text (the recorder's clock); when the text was there */
        final long asrMs, afterVoiceMs, at;

        HeardAhead(ParakeetJa.Result result, float[] data, long asrMs, long afterVoiceMs, long at) {
            this.result = result;
            this.samples = data.length;
            this.probes = SpeculateStability.probes(data);
            this.asrMs = asrMs;
            this.afterVoiceMs = afterVoiceMs;
            this.at = at;
        }
    }

    /**
     * magi.413: one line of numbers for each text heard ahead of this recording (no text): how much of it, and of its
     * first half, is still in Parakeet's text of the whole recording (see SpeculateStability), and when it was there.
     * Nothing is recognised for it and nothing shown changes.
     */
    private void logHeardAheadStability(java.util.ArrayList<HeardAhead> ahead, DataContainer d, ParakeetJa.Result r, boolean taken) {
        long now = SystemClock.elapsedRealtime();
        int rate = Recorder.SAMPLE_RATE_CANDIDATES[0];
        String tail = " final_audio_ms=" + d.data.length * 1000L / rate + " pair=" + bareLanguage(d.languageCode) + "+" + bareLanguage(d.languageCode2) + " taken=" + taken;
        for (int i = 0; i < ahead.size(); i++) {
            HeardAhead h = ahead.get(i);
            boolean hit = h.result == r;
            String n = "stability: n=" + (i + 1) + "/" + ahead.size() + " hit=" + (hit ? 1 : 0);
            if (!hit && !SpeculateStability.startsWith(d.data, h.samples, h.probes)) {
                android.util.Log.i("speculate", n + " other audio, not compared");
                continue;
            }
            android.util.Log.i("speculate", n + " " + SpeculateStability.compare(h.result.text, r.text).numbers()
                    + " spec_audio_ms=" + h.samples * 1000L / rate + " asr_ms=" + h.asrMs + " after_voice_ms=" + h.afterVoiceMs
                    + " lead_ms=" + (now - h.at) + tail);
        }
    }

    // ---- magi.414: for the screen's listening row and the "timeline" log line ----
    /** magi.414: Japanese heard ahead of the end of speech (speculate), when Parakeet is as sure of it as it must be
     *  to be taken first; called on the recognizer thread. The text goes to the screen only, never to the log */
    public interface HeardAheadListener { void onHeardAhead(String text, long token); }

    private volatile HeardAheadListener heardAheadListener;

    public void setHeardAheadListener(HeardAheadListener l) { heardAheadListener = l; }

    public void clearHeardAheadListener(HeardAheadListener l) { if (heardAheadListener == l) heardAheadListener = null; }

    /** magi.414: the engine whose text the answer being given carries (recognizer thread, set just before an answer) */
    private String answerEngine = null;
    private volatile String lastAnswerEngine = "-";

    /**
     * magi.414: which recogniser wrote the answer being delivered: parakeet, parakeet_ne (the Nepali model),
     * vietasr, gemini, android, or none (nothing recognised). For the
     * listeners, inside their callback. With the comparison settings on (asrCompareJa) it names the engine that ran
     * last, not the one the comparison chose.
     */
    public String lastAnswerEngine() { return lastAnswerEngine; }

    private static boolean nothing(String text) { return text == null || UNDEFINED_TEXT.equals(text); }

    /**
     * magi.409 (setting speculateAsr): an automatic two-language recording (Japanese and another language) heard by
     * Parakeet as soon as it went quiet, while the recorder waits for its end. Run only with nothing else to recognise,
     * and only while no voice came after (current: the recorder's voice time). parakeetFirstInDual uses it when the
     * recording handed on carries the same token. {@code brake}: why it is not heard now (HearBrake), null: it is.
     */
    public void speculate(final float[] data, final long token, final java.util.function.LongSupplier current,
                          final String languageCode1, final String languageCode2, final java.util.function.Supplier<String> brake) {
        if (parakeet == null || data == null || data.length == 0 || enqueueExecutor.isShutdown()) return;
        if (!ParakeetJa.firstInDual(global) || "ja".equals(bareLanguage(languageCode1)) == "ja".equals(bareLanguage(languageCode2))) return;
        if (handedIn.get() > 0 || braked(brake)) return;   //recordings wait: no room
        final int gen = generation.get();
        enqueue(() -> {
            if (gen != generation.get() || handedIn.get() > 0 || current.getAsLong() != token) {
                android.util.Log.i("speculate", "skipped: " + (handedIn.get() > 0 ? "a recording waits" : "voice came after it"));
                return;
            }
            if (braked(brake)) return;
            synchronized (lock) {
                if (parakeet == null) return;
                long t0 = SystemClock.elapsedRealtime();
                parakeetUsedAt = t0;
                parakeet.setNames(ParakeetJa.nameBoost(global) ? parakeetNames() : java.util.Collections.emptyList(),
                        ParakeetJa.nameBoost(global) ? AsrTerms.get() : java.util.Collections.<String>emptyList());
                boolean budget = nie.translator.rtranslator.tools.CpuSplit.budget();
                if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionStarts(nie.translator.rtranslator.plamo.PlamoEngine.generating);
                ParakeetJa.Result r;
                try {
                    ParakeetJa.setCtcCheck(ParakeetJa.ctcCheck(global));
                    r = parakeet.transcribeTail(data, ParakeetJa.tailPad(global), ParakeetJa.validLength(global));
                } finally {
                    if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionEnds();
                }
                speculatedMs = SystemClock.elapsedRealtime() - t0;
                speculatedAt = SystemClock.elapsedRealtime();
                speculated = r;
                speculatedToken = token;
                speculatedSamples = data.length;
                speculatedGen = gen;
                //magi.413: kept for the stability log (the text itself is compared later and never logged)
                if (r != null && ParakeetJa.speculateStabilityLog(global)) {
                    if (heardAhead == null) heardAhead = new java.util.ArrayList<>();
                    if (heardAhead.size() >= HEARD_AHEAD_MAX) heardAhead.remove(0);
                    heardAhead.add(new HeardAhead(r, data, speculatedMs, System.currentTimeMillis() - token, speculatedAt));
                }
                android.util.Log.i("speculate", "heard ahead: " + data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0]
                        + " ms of audio in " + speculatedMs + " ms" + (r == null ? ", no result" : ""));
                //magi.414: shown in the listening row as not confirmed, by the rule that lets Parakeet's text be taken
                //first (parakeetFirstInDual): sure, Japanese script, no noise, not far too few letters for the audio
                HeardAheadListener heard = heardAheadListener;
                if (heard != null && r != null && r.text != null && !r.text.isEmpty() && r.score >= ParakeetJa.FIRST_DUAL_MIN_SCORE
                        && japaneseScript(r.text) && !PhraseSplit.isNoise(r.text, r.score)
                        && !sparse(r.text, data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0])) {
                    try { heard.onHeardAhead(r.text, token); } catch (RuntimeException ignored) { }
                }
            }
        });
    }

    /** a part with a text heard ahead: asked, and heard again because the voice went on (lock) */
    private int afterAsked, afterFound;

    /** PartVoice.goesOnAfter; false when it cannot be checked */
    private boolean goesOnAfter(float[] part, int heard) {
        long t0 = SystemClock.elapsedRealtime();
        try {
            boolean on = PartVoice.goesOnAfter(part, heard);
            afterAsked++;
            if (on) afterFound++;
            android.util.Log.i("speculate", "the voice " + (on ? "goes on" : "ends") + " in the " + (part.length - heard) * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0]
                    + " ms after the sound heard ahead" + (on ? ": heard again" : "") + " (" + afterFound + " of " + afterAsked + ", check "
                    + (SystemClock.elapsedRealtime() - t0) + " ms)");
            return on;
        } catch (Exception | LinkageError e) {
            android.util.Log.w("speculate", "the end after it not checked: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private volatile String brakedFor = null;

    /** logged when the reason changes only: a talk comes here several times a second */
    private boolean braked(java.util.function.Supplier<String> brake) {
        String why = brake.get();
        if (!java.util.Objects.equals(why, brakedFor)) android.util.Log.i("speculate", why == null ? "goes on" : "stopped: " + why);
        brakedFor = why;
        return why != null;
    }

    /** conversation mode: Parakeet's result for the Japanese part heard ahead, its token and generation (lock) */
    private ParakeetJa.Result aheadResult;
    private long aheadToken;
    private int aheadGen, aheadSamples;
    /** the same for the first sentence of the part heard mid-speech */
    private ParakeetJa.Result midResult;
    private long midResultToken;
    private int midResultGen;

    /**
     * Whether a warm phone may still hear ahead: at the first level of warmth, a part whose encoder runs on the TPU.
     * Without it every cut waits 1.0 to 1.5 s for quiet, and a phone in a conversation is nearly always at that level
     * (device magi.638, 642). The hearing is not extra work when it is used: the part is not heard again.
     */
    public boolean aheadWhileWarm(int samples) {
        ParakeetJa p = parakeet;
        return p != null && nie.translator.rtranslator.tools.ThermalControl.level() == nie.translator.rtranslator.tools.ThermalProfile.Level.BALANCED && p.encodesOnTpu(samples);
    }

    /**
     * Conversation mode (a Japanese language button; settings speculateAsr and endAtSentence): the part so far heard by
     * Parakeet as soon as it went quiet. Run only with nothing else to recognise and while nobody spoke after it
     * (current: the recorder's speechToken). recognizeWithParakeetNow uses the result when the part handed on carries the
     * same token; nothing is answered from here, so the order of the answers does not change.
     */
    public void hearAhead(final float[] data, final long token, final java.util.function.LongSupplier current) {
        if (parakeet == null || data == null || data.length == 0 || enqueueExecutor.isShutdown()) return;
        if (handedIn.get() > 0) return;   //recordings wait: no room
        final int gen = generation.get();
        enqueue(() -> {
            if (gen != generation.get() || handedIn.get() > 0 || current.getAsLong() != token) return;
            synchronized (lock) {
                if (parakeet == null) return;
                long t0 = SystemClock.elapsedRealtime();
                ParakeetJa.Result r = transcribeSpeculation(data, token);
                aheadResult = r;
                aheadToken = token;
                aheadSamples = data.length;
                aheadGen = gen;
                android.util.Log.i("speculate", "conversation: " + data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0] + " ms of audio in "
                        + (SystemClock.elapsedRealtime() - t0) + " ms" + (r == null ? ", no result" : "") + "; " + PhraseSplit.countAhead(0));
                HeardAheadListener heard = heardAheadListener;
                if (heard != null && r != null && r.text != null && !r.text.isEmpty() && r.score >= ParakeetJa.FIRST_DUAL_MIN_SCORE
                        && japaneseScript(r.text) && !PhraseSplit.isNoise(r.text, r.score)
                        && !sparse(r.text, data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0])) {
                    try { heard.onHeardAhead(r.text, token); } catch (RuntimeException ignored) { }
                }
            }
        });
    }

    private final Object speculationLock = new Object();
    /** the token of the hearing ahead or mid-speech that runs now; 0: none */
    private long speculationRuns;
    private boolean speculationStopped;

    /**
     * A part was handed in while a hearing ahead or mid-speech runs. When the part carries that hearing's token its
     * text will be used and it runs on; otherwise nobody will read it, and the part would only wait behind it (device
     * magi.645 12-30: 0.6 s behind one, then heard again), so its decoding is stopped
     */
    private void stopOtherSpeculation(float[] handedIn) {
        synchronized (speculationLock) {
            if (speculationRuns == 0 || speculationStopped || speculationRuns == PhraseSplit.speculationToken(handedIn)) return;
            speculationStopped = true;
            ParakeetJa.stopHearing(true);
        }
    }

    /** transcribeJapanesePart for a hearing ahead or mid-speech; null when it was stopped for a part handed in */
    private ParakeetJa.Result transcribeSpeculation(float[] data, long token) {
        synchronized (speculationLock) { speculationRuns = token; speculationStopped = false; }
        ParakeetJa.Result r = null;
        boolean stopped;
        try {
            r = transcribeJapanesePart(data);
        } finally {
            synchronized (speculationLock) {
                stopped = speculationStopped;
                speculationRuns = 0;
                speculationStopped = false;
                if (stopped) ParakeetJa.stopHearing(false);
            }
        }
        if (stopped) android.util.Log.i("speculate", "stopped: a part with other audio was handed in");
        return stopped ? null : r;
    }

    /** the answer to a hearing mid-speech: where the part can be cut (ms from its start), -1: nowhere or not heard */
    public interface MidHeard { void heard(long token, long cutMillis); }

    /**
     * Conversation mode (a Japanese language button; setting midSentenceCut): the part so far heard by Parakeet while
     * the speaker goes on. When its text holds a whole sentence and the next has begun, the text of the first is kept
     * for the part the recorder cuts there (recognizeWithParakeetNow uses it by the token, as after hearAhead); nothing
     * is answered from here. Run only with nothing else to recognise; {@code back} is called once in every case.
     * @param goesOn told the text when no sentence ends in it (setting clauseDraft), before {@code back}; null: nobody asks
     */
    public void hearMid(final float[] data, final long token, final java.util.function.LongSupplier current, final MidHeard back,
                        @Nullable final java.util.function.Consumer<String> goesOn) {
        if (parakeet == null || data == null || data.length == 0 || enqueueExecutor.isShutdown() || handedIn.get() > 0) { back.heard(token, -1); return; }
        final int gen = generation.get();
        enqueue(() -> {
            long cut = -1;
            String unended = null;
            try {
                if (gen != generation.get() || handedIn.get() > 0 || current.getAsLong() != token) return;
                synchronized (lock) {
                    if (parakeet == null) return;
                    long t0 = SystemClock.elapsedRealtime();
                    boolean translating = nie.translator.rtranslator.plamo.PlamoEngine.generating;
                    started++;   //an encoder pass beside the translation as any other: its log said asrOverlap=false
                    ParakeetJa.Result r = transcribeSpeculation(data, token);
                    long audio = data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0], ms = SystemClock.elapsedRealtime() - t0;
                    String counts = PhraseSplit.countMid(0, token, audio, ms);
                    boolean sure = r != null && r.text != null && r.score >= ParakeetJa.FIRST_DUAL_MIN_SCORE && japaneseScript(r.text)
                            && !PhraseSplit.isNoise(r.text, r.score);
                    boolean usable = sure && r.cutMillis > 0 && r.cutMillis < audio && r.cutChars > 0 && r.cutChars < r.text.length();
                    if (sure && !usable) unended = r.text;
                    if (usable) {
                        ParakeetJa.Result first = r.withText(r.text.substring(0, r.cutChars).trim());
                        first.ctcText = null; first.ctcTail = ""; first.lastFrame = -1; first.tailFrame = -1;   //those belong to the whole audio
                        first.cutMillis = -1; first.cutChars = -1;
                        midResult = first;
                        midResultToken = token;
                        midResultGen = gen;
                        cut = r.cutMillis;
                        counts = PhraseSplit.countMid(1, token, 0, 0);
                    }
                    android.util.Log.i("speculate", "mid-speech: " + audio + " ms of audio in " + ms + " ms (encoder " + (r == null ? -1 : r.encMs) + " ms), translation running "
                            + (translating ? "yes" : "no") + (cut > 0 ? ", cut at " + cut + " ms" : ", no cut") + "; " + counts);
                }
                if (goesOn != null && unended != null) {
                    try { goesOn.accept(unended); } catch (RuntimeException ignored) { }
                }
            } finally {
                back.heard(token, cut);
            }
        });
    }

    /** Parakeet over a Japanese part with the settings of recognizeWithParakeetNow (names, terms, thread budget) */
    private ParakeetJa.Result transcribeJapanesePart(float[] audio) {
        parakeet.setNames(ParakeetJa.nameBoost(global) ? parakeetNames() : java.util.Collections.emptyList(),
                ParakeetJa.nameBoost(global) ? AsrTerms.get() : java.util.Collections.<String>emptyList());
        parakeetUsedAt = SystemClock.elapsedRealtime();
        boolean pad = ParakeetJa.tailPad(global);
        ParakeetJa.setCtcCheck(ParakeetJa.ctcCheck(global));   //magi.365
        parakeet.setSoundTerms(ParakeetJa.soundTerms(global));
        parakeet.setSentenceTerms(global);
        parakeet.setMyWords(global);
        //magi.401 (setting cpuThreadBudget): while recognition runs, the translation (also one already generating or one
        //starting meanwhile) is capped to the other half of the performance cores, at its next forward pass; recognition
        //itself takes half only when the translation is generating as it starts (alone it keeps every core)
        boolean budget = nie.translator.rtranslator.tools.CpuSplit.budget();
        boolean limit = budget && nie.translator.rtranslator.plamo.PlamoEngine.generating;
        if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionStarts(limit);
        try {
            return parakeet.transcribeTail(audio, pad, ParakeetJa.validLength(global));
        } finally {
            if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionEnds();
        }
    }

    // ---- setting speakerLanguage: who speaks one language only is heard in it first ----
    /** what the conversation knows of its voices; asked on the recognizer thread, for automatic two-language parts only */
    public interface VoiceLanguage {
        /** whether somebody speaks only this language; quick, asked before {@link #only} */
        boolean anybody(String language);
        /** the only language of the person who speaks in the sound; null: not surely known, or more than one */
        String only(float[] sound);
    }

    private volatile VoiceLanguage voiceLanguage;

    public void setVoiceLanguage(VoiceLanguage v) { voiceLanguage = v; }

    public void clearVoiceLanguage(VoiceLanguage v) { if (voiceLanguage == v) voiceLanguage = null; }

    private boolean speaksOnly(DataContainer d, String language) {
        VoiceLanguage v = voiceLanguage;
        boolean only = v != null && v.anybody(language) && language.equals(v.only(d.data));
        if (d.choice != null) d.choice.fact(RustChoice.ONLY + RustChoice.of(language), only);
        return only;
    }

    /**
     * The person has spoken only Nepali (Vietnamese) in this conversation: that model hears the part before the Japanese one,
     * and a clear sentence of it is the result. Anything less, and Japanese, for which the Nepali model writes nothing: all
     * goes on as without the setting, with what was heard here, so the first Japanese sentence of that person is not lost.
     */
    private boolean ownLanguageFirst(DataContainer d) {
        if (d.gen != generation.get()) return false;
        String one = bareLanguage(d.languageCode), two = bareLanguage(d.languageCode2);
        String other = "ja".equals(one) ? two : "ja".equals(two) ? one : null;
        if ("ne".equals(other) && ParakeetNe.firstInDual(global) && speaksOnly(d, other) && ensureParakeetNe()) {
            ParakeetJa.Result r = d.nepaliEarly = hearNepali(d.data);
            noteHeard(d, r, RustChoice.NE);
            return r != null && ParakeetNe.clear(r.text, r.score) && nepaliFirstInDual(d, ParakeetNe.TAKE_FROM, 0);
        }
        if ("vi".equals(other) && VietAsr.firstInDual(global) && speaksOnly(d, other) && ensureVietAsr()) {
            VietAsr.Result r = d.vietnameseEarly = noted(d, hearVietnamese(d));
            return r != null && r.clear(VietAsr.TAKE_OVER_SURE) && vietnameseFirstInDual(d, false, true);
        }
        return false;
    }

    /** magi.413: what was heard ahead of the part hearJapaneseInDual heard last, for the log only */
    private java.util.ArrayList<HeardAhead> aheadToLog = null;

    /** the two-language part heard by the Japanese model, or its text heard ahead when no voice came after */
    @Nullable
    private ParakeetJa.Result hearJapaneseInDual(DataContainer d) {
        parakeetUsedAt = SystemClock.elapsedRealtime();
        parakeet.setNames(ParakeetJa.nameBoost(global) ? parakeetNames() : java.util.Collections.emptyList(),
                ParakeetJa.nameBoost(global) ? AsrTerms.get() : java.util.Collections.<String>emptyList());
        //magi.404 (review of magi.401): the thread budget here too (two languages)
        boolean budget = nie.translator.rtranslator.tools.CpuSplit.budget();
        if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionStarts(nie.translator.rtranslator.plamo.PlamoEngine.generating);
        ParakeetJa.Result r;
        //magi.409: heard already while the recording waited for its end, and no voice came after
        long token = PhraseSplit.speculationToken(d.data);
        ParakeetJa.Result spec = speculated;
        speculated = null;
        java.util.ArrayList<HeardAhead> ahead = null;   //magi.413: log only
        if (heardAhead != null && !heardAhead.isEmpty()) {
            //the setting is read only when something was kept; turned off meanwhile: dropped, no log
            if (ParakeetJa.speculateStabilityLog(global)) ahead = new java.util.ArrayList<>(heardAhead);
            heardAhead.clear();
        }
        if (spec != null && token != 0 && token == speculatedToken && speculatedGen == d.gen && !goesOnAfter(d.data, speculatedSamples)) {
            if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionEnds();
            r = spec;
            android.util.Log.i("speculate", "hit: the result heard " + (SystemClock.elapsedRealtime() - speculatedAt)
                    + " ms ago used (" + speculatedMs + " ms of recognition saved)");
        } else {
            if (spec != null) android.util.Log.i("speculate", "miss: " + (token == speculatedToken ? "stopped meanwhile, or the voice went on" : "voice came after it") + ", heard again");
            try {
                ParakeetJa.setCtcCheck(ParakeetJa.ctcCheck(global));
                r = parakeet.transcribeTail(d.data, ParakeetJa.tailPad(global), ParakeetJa.validLength(global));
            } finally {
                if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionEnds();
            }
        }
        aheadToLog = ahead;
        return r;
    }

    /**
     * magi.397: the two-language part heard by Parakeet first. Sure Japanese (score at least FIRST_DUAL_MIN_SCORE, kana or kanji
     * in it, not noise) is reported as the Japanese row with the other row empty; else the model of the other language is asked.
     * False: not answered, decideTwo weighs what the two wrote.
     */
    private boolean parakeetFirstInDual(DataContainer d) {
        long t0 = SystemClock.elapsedRealtime();
        parakeetUsedAt = t0;
        //not when the Japanese model has heard it already (speculateAsr)
        if (speculated == null && ownLanguageFirst(d)) {
            if (heardAhead != null) heardAhead.clear();
            android.util.Log.i("speaker_language", "own language first: taken, the Japanese model not run");
            return true;
        }
        t0 = SystemClock.elapsedRealtime();
        ParakeetJa.Result r = hearJapaneseInDual(d);
        java.util.ArrayList<HeardAhead> ahead = aheadToLog;
        aheadToLog = null;
        long ms = SystemClock.elapsedRealtime() - t0;
        long audioMs = d.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
        noteHeard(d, r, RustChoice.JA);
        if (r == null) {
            android.util.Log.i("parakeet_ja", "first (two languages): no result in " + ms + " ms");
            d.japaneseFailed = true;
            return false;
        }
        d.parakeetFirst = r;
        String p = r.text == null ? "" : r.text;
        boolean sure = !p.isEmpty() && r.score >= ParakeetJa.FIRST_DUAL_MIN_SCORE && japaneseScript(p) && !PhraseSplit.isNoise(p, r.score);
        //magi.406 (setting dualGuard; device 12-20 08:56:05): 7.8 s of audio, Parakeet wrote only 「パパ。」 (-0.07) and the
        //6 s of Vietnamese after it were lost. Far too few letters for a long part: the other model hears it too
        if (sure && ParakeetJa.dualGuard(global) && sparse(p, audioMs)) {
            android.util.Log.i("parakeet_ja", "first (two languages): " + letters(p) + " letters for " + audioMs + " ms: not sure");
            sure = false;
        }
        //sure Japanese is written for some short Vietnamese replies too; what the encoder heard tells them apart
        boolean withVietnamese = "vi".equals(bareLanguage(d.languageCode)) || "vi".equals(bareLanguage(d.languageCode2));
        boolean soundsVietnamese = withVietnamese && !p.isEmpty() && r.vietnamese > 0;
        android.util.Log.i("metrics", "asr engine=parakeet lang=ja first=1 audio_ms=" + audioMs + " ms=" + ms + " rtf="
                + (audioMs == 0 ? 0 : Math.round(ms * 100.0 / audioMs) / 100.0) + " p_score=" + Math.round(r.score * 100) / 100.0
                + " taken=" + sure);
        if (ahead != null) logHeardAheadStability(ahead, d, r, sure);   //magi.413
        //the noise reducer found no voice, and no frame of it is voiced: noise, for the Nepali model too. Its word alone is not
        //enough: of 168 pieces of Nepali speech in noise (desk, FLEURS) it took 6 for no voice, and the Nepali model wrote 3 of
        //them; all 6 have voiced frames. A whisper in a quiet place never comes here
        boolean voiceless = r.noVoice && Voicing.periodicity(d.data, Recorder.SAMPLE_RATE_CANDIDATES[0]) < Voicing.VOICED;
        if (r.noVoice && d.choice != null) d.choice.fact(RustChoice.VOICED, !voiceless);
        if (voiceless) {
            if (d.gen != generation.get()) return false;
            if (d.choice != null) d.choice.answer(RustChoice.NOTHING);
            android.util.Log.i("parakeet_ja", "first (two languages): no voice in the noise: not recognised");
            dumpNoise(d.data);   //saved like the other parts taken for noise: whether a voice was in it can be heard later
            notifyMultiResult(UNDEFINED_TEXT, d.languageCode, 0, UNDEFINED_TEXT, d.languageCode2, 0);
            return true;
        }
        int startMs = PhraseSplit.askNepaliAtStart(sure, audioMs, letters(p)) ? PhraseSplit.NEPALI_START_MS : 0;
        //setting speakerLanguage: sure Japanese of a person who has spoken only Japanese: the Nepali model hears the first words.
        //Not left out: of 328 first Nepali sentences 4 more would be lost as sure Japanese to the Japanese model. Nor is VietASR: it is asked
        //about sure Japanese only when that sounds Vietnamese, none of 160 Japanese parts
        if (sure && !withVietnamese && r.score < ParakeetNe.ASK_BELOW && audioMs >= PhraseSplit.KNOWN_START_FROM_MS && speaksOnly(d, "ja")) {
            android.util.Log.i("speaker_language", "only Japanese so far from this person: the Nepali model hears the first words");
            startMs = PhraseSplit.KNOWN_START_MS;
        }
        //before the rules below: for Nepali the Japanese model writes nothing (a short word) or Japanese it is not very sure of
        if ((!sure || r.score < ParakeetNe.ASK_BELOW)
                && nepaliFirstInDual(d, ParakeetNe.TAKE_FROM, startMs)) return true;
        //a short Nepali word it writes as a Japanese one, rather sure of it: the text of the Nepali model wins unless it scores clearly less
        if (sure && PhraseSplit.askNepaliWhenShort(PhraseSplit.partSpeechReads(d.data), r.score)
                && nepaliFirstInDual(d, r.score - PhraseSplit.DUAL_SHORT_BEHIND, 0)) return true;
        //sure Japanese that sounds Vietnamese: only a clear Vietnamese sentence wins over it (Japanese with an accent)
        if ((!sure || soundsVietnamese) && vietnameseFirstInDual(d, soundsVietnamese, sure)) return true;
        //neither model wrote anything: nobody spoke, or too unclear for both
        boolean neither = d.notNepali() || d.notVietnamese();
        if (p.isEmpty() && (neither || PhraseSplit.emptyShortInDual(PhraseSplit.partSpeechReads(d.data)))) {
            if (d.gen != generation.get()) return false;
            android.util.Log.i("parakeet_ja", "first (two languages): nothing written" + (neither ? ", nor by the model of the other language" : ", short"));
            if (d.choice != null) d.choice.answer(RustChoice.UNHEARD);
            answerUnheard(d, 0);
            return true;
        }
        if (!sure) {
            android.util.Log.i("parakeet_ja", "first (two languages): " + nie.translator.rtranslator.tools.PrivacyLog.text(p.isEmpty() ? "(none)" : p)
                    + " not sure Japanese");
            return false;
        }
        if (d.gen != generation.get()) return false;   //stopped meanwhile: answered empty by hear()
        dumpAudio(d);
        android.util.Log.i("parakeet_ja", "first (two languages): Japanese taken");
        if (d.choice != null) d.choice.answer(RustChoice.JA);
        d.parakeetFirst = r = ctcChecked(r, d);
        p = r.text;
        weighDoubt(r);
        rememberJa(JaCareAsrFix.fix(p));
        boolean first = "ja".equals(bareLanguage(d.languageCode));
        answerEngine = "parakeet";   //magi.414
        if (first) notifyMultiResult(p, d.languageCode, r.score, UNDEFINED_TEXT, d.languageCode2, 0);
        else notifyMultiResult(UNDEFINED_TEXT, d.languageCode, 0, p, d.languageCode2, r.score);
        return true;
    }

    /** magi.406: a part of at least SPARSE_MIN_MS with fewer than one letter for every SPARSE_MS_PER_LETTER */
    static final long SPARSE_MIN_MS = 4000, SPARSE_MS_PER_LETTER = 2000;

    static boolean sparse(String t, long audioMs) {
        return audioMs >= SPARSE_MIN_MS && letters(t) * SPARSE_MS_PER_LETTER < audioMs;
    }

    /** magi.397: kana or a kanji in the text (Parakeet's Japanese; digits alone are not taken as Japanese) */
    static boolean japaneseScript(String t) {
        for (int i = 0; i < t.length(); ) {
            int c = t.codePointAt(i);
            Character.UnicodeScript s = Character.UnicodeScript.of(c);
            if (s == Character.UnicodeScript.HIRAGANA || s == Character.UnicodeScript.KATAKANA || s == Character.UnicodeScript.HAN) return true;
            i += Character.charCount(c);
        }
        return false;
    }

    private static int letters(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            if (Character.isLetterOrDigit(c)) n++;
            i += Character.charCount(c);
        }
        return n;
    }

    private void notifyResultChecked(String text, String languageCode, double confidenceScore, boolean isFinal) {
        if (isFinal && compareGeminiJob != null && !resolveCompareGemini(text == null || UNDEFINED_TEXT.equals(text))) {   //magi.190
            android.util.Log.i("asr_compare", "stopped meanwhile: the part is dropped");
            text = UNDEFINED_TEXT;
        }
        if (isFinal && compareGemini != null) {
            String[] t = {text};
            double[] sc = {confidenceScore};
            arbitrate(t, sc, languageCode);
            text = t[0];
            confidenceScore = sc[0];
        }
        text = careFixed(text, languageCode);
        text = collapsedAnyEngine(text);   //magi.368
        if (isFinal) rememberContext(text, languageCode, confidenceScore);   //magi.332
        if (isFinal && text != null && !UNDEFINED_TEXT.equals(text)) {
            android.util.Log.i("metrics", "asr_out id=" + nie.translator.rtranslator.tools.PrivacyLog.id(text) + " lang=" + bareLanguage(languageCode)
                    + " score=" + Math.round(confidenceScore * 100) / 100.0 + " chars=" + text.length());
        }
        if (isFinal) nie.translator.rtranslator.tools.Timeline.recognised(System.currentTimeMillis(), answering, text);   //magi.220
        //magi.414: the engine of this answer, for the listeners 
        lastAnswerEngine = nothing(text) ? "none" : answerEngine != null ? answerEngine : "-";
        answerEngine = null;
        answered = true;
        if (isFinal) flowAnswering(nothing(text) ? nie.translator.rtranslator.tools.FlowShadow.NOTHING : nie.translator.rtranslator.tools.FlowShadow.TEXT);
        try {
            for (RecognizerListener callback : callbacks) {   //a snapshot: removals during the walk do not skip or overflow
                callback.onSpeechRecognizedResult(text, languageCode, confidenceScore, isFinal);
            }
        } finally {
            if (isFinal) nie.translator.rtranslator.tools.FlowShadow.done();
        }
    }

    /**
     * magi.368: one sentence written twice is kept once (RepeatCollapse), for every engine: magi.365 / 367 add a tail that can
     * repeat the sentence already there
     */
    private static String collapsedAnyEngine(String text) {
        if (text == null || UNDEFINED_TEXT.equals(text)) return text;
        String c = RepeatCollapse.collapse(text);
        if (!c.equals(text)) android.util.Log.i("result", "one sentence written twice: once (" + text.length() + " -> " + c.length() + " chars)");
        return c;
    }

    private void notifyMultiResult(String text1, String languageCode1, double confidenceScore1, String text2, String languageCode2, double confidenceScore2) {
        text1 = collapsedAnyEngine(careFixed(text1, languageCode1));   //magi.368
        text2 = collapsedAnyEngine(careFixed(text2, languageCode2));
        //magi.332: the Japanese row, when the service will take it (the higher score; WalkieTalkieService compares them)
        boolean gone1 = text1 == null || UNDEFINED_TEXT.equals(text1), gone2 = text2 == null || UNDEFINED_TEXT.equals(text2);
        if ("ja".equals(bareLanguage(languageCode1)) && !gone1 && (gone2 || confidenceScore1 >= confidenceScore2)) rememberContext(text1, languageCode1, confidenceScore1);
        else if ("ja".equals(bareLanguage(languageCode2)) && !gone2 && (gone1 || confidenceScore2 > confidenceScore1)) rememberContext(text2, languageCode2, confidenceScore2);
        nie.translator.rtranslator.tools.Timeline.recognised(System.currentTimeMillis(), answering, text1, text2);   //magi.220
        //magi.414: the engine of this answer, for the listeners
        lastAnswerEngine = nothing(text1) && nothing(text2) ? "none" : answerEngine != null ? answerEngine : "-";
        answerEngine = null;
        answered = true;
        flowAnswering(nothing(text1) && nothing(text2) ? nie.translator.rtranslator.tools.FlowShadow.NOTHING : nie.translator.rtranslator.tools.FlowShadow.TEXT);
        try {
            for (RecognizerMultiListener callback : multiCallbacks) {
                callback.onSpeechRecognizedResult(text1, languageCode1, confidenceScore1, text2, languageCode2, confidenceScore2);
            }
        } finally {
            nie.translator.rtranslator.tools.FlowShadow.done();
        }
    }

    /** the number of the utterance being answered (recognizer thread): 0 when it was handed on without one. Kept until
     *  the next part is taken, so that a second answer for the same part is known as one */
    private int answering = 0;

    /** inside a result callback: the number the audio of this answer was handed on with */
    public int answeredUtterance() { return answering; }

    /** trial rustFlowShadow: the part being answered (recognizer thread), 0 once its answer went out */
    private long flowPart = 0;

    /** the answer now told belongs to the part taken last; a second answer finds 0 there (counted as not known) */
    private void flowAnswering(int answer) {
        nie.translator.rtranslator.tools.FlowShadow.answering(flowPart, answer);
        flowPart = 0;
    }


    //magi.166, setting asrCompareJa (held off): the part being compared and Gemini's text for it (recognizer thread)
    private DataContainer compareData;
    private String compareGemini, comparePrevious;
    /** magi.190: Gemini's (or Android's) job of the compared part, running beside Parakeet; taken by notifyResult */
    @Nullable private java.util.concurrent.Future<String> compareGeminiJob;
    private boolean compareGeminiAndroid;
    private long compareGeminiDeadline;
    private int compareGen;
    private long compareAudioMs;

    private void clearCompare() {
        java.util.concurrent.Future<String> job = compareGeminiJob;
        compareGeminiJob = null;
        if (job != null && !job.isDone()) job.cancel(true);   //its part was dropped or stopped: not wanted any more
        compareData = null;
        compareGemini = null;
        comparePrevious = null;
    }

    /** Parakeet's final text for the compared part (text[0], score[0]) becomes the picked one (AsrArbiter) */
    private void arbitrate(String[] text, double[] score, String languageCode) {
        String gemini = compareGemini;
        String previous = comparePrevious;
        DataContainer data = compareData;
        long audioMs = compareAudioMs;
        boolean sameGen = compareGen == generation.get();
        clearCompare();
        if (!sameGen) { text[0] = UNDEFINED_TEXT; return; }   //stopped meanwhile: dropped (desk check magi.197: it was not)
        boolean kept = text[0] != null && !UNDEFINED_TEXT.equals(text[0]);
        String w = kept ? careFixed(text[0], languageCode) : null;
        String gf = careFixed(gemini, languageCode);
        java.util.List<String> names = new java.util.ArrayList<>();
        for (String e : NameHints.entries(NameHints.withDefaults(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getString(NameHints.KEY, "")))) names.add(NameHints.name(e));
        long voicedMs = data != null && data.data != null ? PhraseSplit.voicedMillis(data.data, Recorder.SAMPLE_RATE_CANDIDATES[0]) : audioMs;
        //magi.216: only for a short Gemini text Parakeet did not confirm (the one case it decides; ~20 ms for 6 s)
        //magi.219: any length when nothing else was heard (device 12-09 17:52:45: two noise parts dropped, Gemini's
        //「おじさん、うん、これが、あ、」 went on to translation)
        double voicing = w == null && gf != null && !gf.trim().isEmpty() && data != null && data.data != null
                ? Voicing.periodicity(data.data, Recorder.SAMPLE_RATE_CANDIDATES[0]) : 0;
        AsrArbiter.Pick p = AsrArbiter.pick(gf, w, score[0], audioMs, voicedMs, names, previous, voicing, false);
        String chosen = p.drop ? "drop" : p.gemini ? "gemini" : "parakeet";
        boolean agree = gf.equals(w);
        android.util.Log.i("asr_compare", "-> " + chosen + (voicing > 0 ? " voicing " + Math.round(voicing * 100) / 100.0 : "") + " (points gemini " + p.geminiPoints + " / parakeet " + p.whisperPoints
                + ", score " + Math.round(score[0] * 100) / 100.0 + (agree ? ", same text" : "") + (p.why.isEmpty() ? "" : ", " + p.why) + "): gemini "
                + nie.translator.rtranslator.tools.PrivacyLog.text(gf) + " / parakeet " + nie.translator.rtranslator.tools.PrivacyLog.text(w == null ? "(none)" : w));
        android.util.Log.i("metrics", "asr_pick pick=" + chosen + " agree=" + agree + " g=" + p.geminiPoints + " w=" + p.whisperPoints
                + " score=" + Math.round(score[0] * 100) / 100.0 + " audio_ms=" + audioMs + " voiced_ms=" + voicedMs + " why=" + (p.why.isEmpty() ? "-" : p.why.replace(' ', ',')));
        if (p.drop) {
            text[0] = UNDEFINED_TEXT;
        } else if (p.gemini && !agree) {
            text[0] = gemini;
            score[0] = 0;
            synchronized (this) {
                if (kept && !recentJa.isEmpty()) recentJa.pollLast();
                recentJa.addLast(gf);
                while (recentJa.size() > RECENT_JA_RESULTS) recentJa.removeFirst();
            }
        }
        //magi.367 (setting asrCompareTail, off by default): magi.365's CTC check across recognizers. The other recognizer's
        //second sentence that the kept text stopped before is added, and numbers the two heard differently are logged
        if (!p.drop && !agree && w != null && gf != null && text[0] != null && !UNDEFINED_TEXT.equals(text[0])
                && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean("asrCompareTail", false)) {
            String other = p.gemini ? w : gf;
            String add = CtcCheck.tailFromOther(text[0], other);
            boolean numbers = CtcCheck.numbersDiffer(text[0], other, add);
            android.util.Log.i("asr_compare", "tail=" + (add == null ? "none" : add.length() + " chars added") + (numbers ? " numbers differ "
                    + CtcCheck.numbers(text[0]) + " / other " + CtcCheck.numbers(other) : ""));
            if (add != null) text[0] = CtcCheck.withTail(text[0], add);
        }
    }

    /** file name of the last saved Japanese part that was kept (recognised, not noise): the GenAI probe's input */
    public static volatile String lastKeptAudio = null;

    private static class DataContainer{
        private String audioName = null;
        private float[] data;
        /** magi.217: the recorder heard almost no voiced speech in it: answered with nothing */
        private boolean unvoiced = false;
        /** magi.169: gemini is Android's own recognition (setting androidJaAsr), not Gemini */
        private boolean androidAsr = false;
        /** Gemini recognition started when the part arrived (setting geminiJaAsr), null: our own model */
        private java.util.concurrent.Future<String> gemini;
        /** the recognizer's generation when this audio was handed in: changed by stop() / destroy() */
        private int gen;
        private String languageCode;
        private String languageCode2;
        // a two-language part that is Nepali: reported as two rows
        private boolean reportAsMulti = false;
        private boolean neFirst = true;
        private double neScore = 0;
        private String otherCode;
        private double otherScore = 0;
        /** the part's number in the trial rustFlowShadow (0: off) */
        private long flowPart;
        /** the number of its utterance (see answering) */
        private int utterance;
        /** when this audio was queued (elapsedRealtime), for the queue wait in the log */
        private long queuedAtMs = SystemClock.elapsedRealtime();   //magi.396: set to when the audio was handed in
        /** magi.397: Parakeet's result of this two-language part, heard first */
        private ParakeetJa.Result parakeetFirst = null;
        /** what the Nepali model wrote for this two-language part (nepaliFirstInDual) */
        private ParakeetJa.Result nepaliFirst = null;
        /** it wrote nothing: no Nepali speech */
        private boolean notNepali() { return nepaliFirst != null && nepaliFirst.text.isEmpty(); }
        /** the same of VietASR for a Japanese and Vietnamese part (vietnameseFirstInDual) */
        private VietAsr.Result vietnameseFirst = null;
        /** setting speakerLanguage: what these models wrote before the Japanese one heard the part (ownLanguageFirst) */
        private ParakeetJa.Result nepaliEarly = null;
        /** the base model (ParakeetNeBase) has heard it, as the trained one wrote nothing */
        private boolean neBaseAsked = false;
        private VietAsr.Result vietnameseEarly = null;
        private boolean notVietnamese() { return vietnameseFirst != null && vietnameseFirst.text.isEmpty(); }
        /** setting rustFlow: what was found out about this two-language part, for Rust; null: off */
        private RustChoice choice = null;
        /** another voice of a part answered before, heard already (SecondVoice) */
        private HeardSecond second = null;
        /** the Japanese model failed on it: not run again */
        private boolean japaneseFailed = false;

        private DataContainer(float[] data, String languageCode){
            this.data = data;
            this.languageCode = languageCode;
        }

        private DataContainer(float[] data, String languageCode, String languageCode2){
            this.data = data;
            this.languageCode = languageCode;
            this.languageCode2 = languageCode2;
        }
    }

    // ===== MagiTranslator: memory pressure (spec v2 part 11) =====
    // ===== magi.488: speed measurement (tools.SpeedBench) =====
    /** the languages whose own model is downloaded and on: those are measured */
    public java.util.List<String> speedLanguages() {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (ParakeetJa.enabled(global)) out.add("ja");
        if (ParakeetNe.enabled(global)) out.add("ne");
        if (VietAsr.enabled(global)) out.add("vi");
        return out;
    }

    /**
     * {@code pcm} recognised by the model of {@code lang} on {@code threads} threads (0: as the settings say), in turn on
     * the recognizer's own thread; the text is thrown away. null when a part of a conversation waits or came meanwhile,
     * the model cannot be loaded, or this recognizer was destroyed. Not on the main thread.
     */
    @Nullable
    public nie.translator.rtranslator.tools.SpeedBench.Run measureSpeed(String lang, float[] pcm, int threads) {
        java.util.concurrent.FutureTask<nie.translator.rtranslator.tools.SpeedBench.Run> run = new java.util.concurrent.FutureTask<>(() -> {
            synchronized (lock) {
                if (destroyed || handedIn.get() > 0 || recognizing) return null;
                if (!("ja".equals(lang) ? ensureParakeet() : "ne".equals(lang) ? ensureParakeetNe() : ensureVietAsr())) return null;
                if (nie.translator.rtranslator.plamo.PlamoEngine.generating) return null;   //a translation on the same cores
                boolean set = threads > 0 && nie.translator.rtranslator.tools.CpuSplit.measure(threads);
                if (threads > 0 && !set) return null;
                try {
                    long t0 = System.nanoTime();
                    double enc;
                    if ("vi".equals(lang)) {
                        VietAsr.Result r = vietAsr.transcribe(pcm);
                        if (r == null) return null;
                        enc = r.encMs;
                        vietAsrUsedAt = SystemClock.elapsedRealtime();
                    } else {
                        ParakeetJa.Result r = ("ja".equals(lang) ? parakeet : parakeetNe).transcribeTail(pcm, ParakeetJa.tailPad(global), ParakeetJa.validLength(global));
                        if (r == null) return null;
                        enc = r.encMs;
                        if ("ja".equals(lang)) parakeetUsedAt = SystemClock.elapsedRealtime(); else parakeetNeUsedAt = SystemClock.elapsedRealtime();
                    }
                    double all = (System.nanoTime() - t0) / 1e6;
                    if (handedIn.get() > 0 || nie.translator.rtranslator.plamo.PlamoEngine.generating) return null;
                    return new nie.translator.rtranslator.tools.SpeedBench.Run(threads, 0, enc, Math.max(0, all - enc), 0);
                } finally {
                    if (set) nie.translator.rtranslator.tools.CpuSplit.measured();
                }
            }
        });
        if (!enqueue(run)) return null;
        try {
            return run.get(60, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            android.util.Log.w("speed_bench", "recognition run failed: " + e);
        }
        run.cancel(false);
        return null;
    }

    /** gives back the memory of the models that were loaded only to be measured ({@code before}: the ones loaded before) */
    public void speedDone(java.util.List<String> before) {
        enqueue(() -> {
            synchronized (lock) {
                if (recognizing || !dataToRecognize.isEmpty()) return;   //in use: released when idle, as always
                if (parakeet != null && !before.contains("ja")) { parakeet.close(); parakeet = null; }
                if (!before.contains("ne") && parakeetNe != null) { closeParakeetNe("measured"); parakeetNeTried = false; }
                if (!before.contains("vi")) closeVietAsr("measured");
            }
        });
    }

    /** the languages whose own model is in memory now (a racy read: only what is given back after measuring hangs on it) */
    public java.util.List<String> speedLoaded() {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (parakeet != null) out.add("ja");
        if (parakeetNe != null) out.add("ne");
        if (vietAsr != null) out.add("vi");
        return out;
    }

    /**
     * Asks for the speech models to be released when the recognizer is idle. Called from onTrimMemory / onLowMemory on the main
     * thread: recognition runs while holding {@code lock}, so waiting for it here blocked the main thread for a whole utterance.
     * The release runs on the recognizer's own queue (after the utterance in progress) and this returns at once: true when a
     * model is loaded and a release was queued.
     */
    public boolean releaseIdleNeModel() {
        if ((parakeet == null && parakeetNe == null && vietAsr == null) || enqueueExecutor.isShutdown()) return false;   //racy read, only to skip an obviously useless request
        return enqueue(() -> {
            releaseIdleNeModelNow("memory pressure");
            nie.translator.rtranslator.tools.CpuSplit.trimMemory();
        });   //false when destroy() shut the queue down meanwhile
    }

    private void releaseIdleNeModelNow(String why) {
        synchronized (lock) {
            if (recognizing || !dataToRecognize.isEmpty()) return;
            closeParakeet(why);   //magi.242: Parakeet too (about 0.6 GB), loaded again by the next Japanese part
            closeParakeetNe(why);
            closeVietAsr(why);
        }
    }
}
