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
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;

import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import androidx.annotation.Nullable;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.ErrorCodes;
import nie.translator.rtranslator.tools.nn.TensorUtils;
import nie.translator.rtranslator.tools.nn.Utils;
import nie.translator.rtranslator.voice_translation.neural_networks.NeuralNetworkApi;


public class Recognizer extends NeuralNetworkApi {
    /** numbers the "metrics" lines: a gap or reset tells a lost part or a restart */
    private static final java.util.concurrent.atomic.AtomicInteger ASR_SEQ = new java.util.concurrent.atomic.AtomicInteger();
    private static final int MAX_TOKENS_PER_SECOND = 30;
    private static final int MAX_TOKENS = 445;   //if we generate more than this quantity of tokens for a transcription we have an error
    public static final String UNDEFINED_TEXT = "[(und)]";
    /** the score reported with the empty result of a recording judged singing */
    private static final double SINGING_SCORE = -10;
    //added / removed on the main thread, walked on the recognizer thread: a copy-on-write list never changes under the walk
    private final java.util.List<RecognizerListener> callbacks = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final java.util.List<RecognizerMultiListener> multiCallbacks = new java.util.concurrent.CopyOnWriteArrayList<>();
    private boolean recognizing = false;
    /** true while any recognizer transcribes: PLaMo's warm-up waits, so it does not slow the next recognition */
    private static volatile boolean active = false;
    /** magi.224: the longest Whisper waits for a translation generating (a long one goes on beside after it) */
    private static final long TRANSLATION_WAIT_MS = 6000;
    public static boolean isActive() { return active; }
    private ArrayDeque<DataContainer> dataToRecognize = new ArrayDeque<>();
    private final Object lock = new Object();
    /** the previous text of the recording being split into parts, Whisper's prompt for its next part */
    private final PromptContext promptContext = new PromptContext();

    private static final String[] LANGUAGES = {
            "en",
            "zh",
            "de",
            "es",
            "ru",
            "ko",
            "fr",
            "ja",
            "pt",
            "tr",
            "pl",
            "ca",
            "nl",
            "ar",
            "sv",
            "it",
            "id",
            "hi",
            "fi",
            "vi",
            "he",
            "uk",
            "el",
            "ms",
            "cs",
            "ro",
            "da",
            "hu",
            "ta",
            "no",
            "th",
            "ur",
            "hr",
            "bg",
            "lt",
            "la",
            "mi",
            "ml",
            "cy",
            "sk",
            "te",
            "fa",
            "lv",
            "bn",
            "sr",
            "az",
            "sl",
            "kn",
            "et",
            "mk",
            "br",
            "eu",
            "is",
            "hy",
            "ne",
            "mn",
            "bs",
            "kk",
            "sq",
            "sw",
            "gl",
            "mr",
            "pa",
            "si",
            "km",
            "sn",
            "yo",
            "so",
            "af",
            "oc",
            "ka",
            "be",
            "tg",
            "sd",
            "gu",
            "am",
            "yi",
            "lo",
            "uz",
            "fo",
            "ht",
            "ps",
            "tk",
            "nn",
            "mt",
            "sa",
            "lb",
            "my",
            "bo",
            "tl",
            "mg",
            "as",
            "tt",
            "haw",
            "ln",
            "ha",
            "ba",
            "jw",
            "su",
            "yue"
    };

    private final int START_TOKEN_ID = 50258;
    private final int TRANSCRIBE_TOKEN_ID = 50359;
    private final int NO_TIMESTAMPS_TOKEN_ID = 50363;

    private OrtSession session;
    private OrtSession initSession;
    private OrtSession encoderSession;
    private OrtSession cacheInitSession;
    private OrtSession cacheInitBatchSession;
    private OrtSession decoderSession;
    private WhisperDetokenizer detokenizer;
    /** the vocabulary's bytes for the Nepali rows' whole-UTF-8 rule (DecodeLoop.keepUtf8Whole); null until loaded */
    @Nullable
    private volatile WhisperDetokenizer.TokenBytes tokenBytes;   //token ids -> text in Java (no onnxruntime-extensions: its .so files are not 16 KB aligned)
    // MagiTranslator: optional Nepali fine-tuned Whisper-small (files/Whisper_ne/*). Same vocabulary and log-mel,
    // so the initializer and detokenizer sessions are shared with the base model.
    private OrtSession neEncoderSession, neCacheInitSession, neDecoderSession;
    /** whether the loaded Nepali encoder and cache initializer take any number of frames (see ensureNeModel) */
    private volatile boolean neEncoderAnyLength = false;

    /** the dynamic-length export (tools/whisper_ne) ships a marker file "any_length" next to its models:
     *  the native ONNX drop-in has no input shape query */
    private static boolean anyLength(String dir) {
        //the marker comes first in Whisper_ne_v2.zip: an encoder older than it is still the fixed-length one (an
        //unpack stopped half way over Whisper_ne.zip), so it does not count
        //all three: Whisper_ne.zip's cache initializer and decoder take exactly 1500 encoder frames, so an
        //any-length encoder next to them must still get the full 30 s
        java.io.File m = new java.io.File(dir, "any_length");
        if (!m.isFile()) return false;
        for (String n : new String[]{"Whisper_encoder.onnx", "Whisper_cache_initializer.onnx", "Whisper_decoder.onnx"}) {
            if (new java.io.File(dir, n).lastModified() < m.lastModified()) {
                android.util.Log.w("recognizer", "any_length marker newer than " + n + " (unpack not finished): fixed length used");
                return false;
            }
        }
        return true;
    }
    private boolean neModelTried = false;
    private long neModelRetryAt = 0;   //> 0: a temporary failure (memory), ensureNeModel() may try again from then
    private OrtEnvironment onnxEnv;


    public Recognizer(Global global, final boolean returnResultOnlyAtTheEnd, final NeuralNetworkApi.InitListener initListener) {
        nie.translator.rtranslator.tools.FlowShadow.set(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                .getBoolean(nie.translator.rtranslator.tools.FlowShadow.KEY, false) && nie.translator.rtranslator.tools.NativeLibs.isRust());
        this.global = global;
        //onnxEnv = OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_VERBOSE);
        onnxEnv = nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.getEnvironment();

        whisperOnDemand = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_WHISPER_ON_DEMAND, false)
                && whisperFilesThere();   //a file missing: the usual start reports it
        whisperAway = whisperOnDemand;

        new Thread(new Runnable() {
            @Override
            public void run() {
                if (whisperOnDemand) {
                    //setting whisperOnDemand: Whisper is opened by the first part that needs it (ensureWhisper)
                    android.util.Log.i("performance", "Whisper not opened at start (whisperOnDemand)");
                    if (destroyed) return;
                    initListener.onInitializationFinished();
                    enqueue(Recognizer.this::preloadParakeet);
                    return;
                }
                // built into locals and published together under the lock, after checking destroy() has not run:
                // a destroy during the load closed the sessions made so far, and the load then set the rest on a
                // destroyed recognizer (native memory never freed) and reported it ready
                java.util.List<OrtSession> made = new java.util.ArrayList<>();
                try {
                    loadWhisper(made);
                    java.util.Map.Entry<WhisperDetokenizer, WhisperDetokenizer.TokenBytes> vocabulary = loadVocabulary();

                    synchronized (lock) {
                        if (destroyed) {
                            closeAll(made);
                            return;   //no "ready" from a recognizer that was destroyed while it loaded
                        }
                        useWhisper(made);
                        detokenizer = vocabulary.getKey();
                        tokenBytes = vocabulary.getValue();
                    }
                    //destroy() can come between the publish above and here: no "ready" from a destroyed recognizer
                    if (!destroyed) initListener.onInitializationFinished();
                    enqueue(Recognizer.this::warmUpEncoder);   //magi.187: on the recognizer thread, before any real part
                    enqueue(Recognizer.this::preloadParakeet);   //magi.240: Parakeet too, not on the first Japanese part
                } catch (Exception e) {
                    e.printStackTrace();
                    closeAll(made);   //a partly loaded set is never published
                    if (!destroyed) initListener.onError(new int[]{ErrorCodes.ERROR_LOADING_MODEL},0);
                }
            }
        }).start();
    }

    /** setting whisperOnDemand (trial, off): Whisper is not opened at start but by the first part that needs it, and
     *  closed again after PARAKEET_IDLE_MS unused, as the other speech models. Off: opened and warmed at start, kept */
    public static final String KEY_WHISPER_ON_DEMAND = "whisperOnDemand";
    private final boolean whisperOnDemand;
    private long whisperUsedAt = 0;

    private boolean whisperFilesThere() {
        for (String n : new String[]{"initializer", "encoder", "cache_initializer", "cache_initializer_batch", "decoder", "detokenizer"}) {
            if (!new java.io.File(global.getFilesDir(), "Whisper_" + n + ".onnx").isFile()) return false;
        }
        return true;
    }

    /** the vocabulary, read from the downloaded Whisper_detokenizer.onnx and given to the native decoder too */
    private java.util.Map.Entry<WhisperDetokenizer, WhisperDetokenizer.TokenBytes> loadVocabulary() throws java.io.IOException {
        WhisperDetokenizer d = WhisperDetokenizer.load(new java.io.File(global.getFilesDir(), "Whisper_detokenizer.onnx"));
        WhisperDetokenizer.TokenBytes b = d.tokenBytes();
        try {
            ai.onnxruntime.WhisperDecoder.setTokenBytes(b.bytes, b.ends);   //the native decode's Nepali rows
        } catch (Throwable e) {
            android.util.Log.w("performance", "Whisper token bytes not given to the native decoder: " + e);
        }
        return new java.util.AbstractMap.SimpleImmutableEntry<>(d, b);
    }

    /** the built-in Whisper's five sessions, in the order useWhisper() takes; those made before an error are in {@code made} too */
    private void loadWhisper(java.util.List<OrtSession> made) throws OrtException {
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        String dir = global.getFilesDir().getPath();
        OrtSession.SessionOptions initSessionOptions = new OrtSession.SessionOptions();
        nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.configureSessionOptions(initSessionOptions);   //the app-wide shared CPU pool (OrtRuntimeConfig)
        initSessionOptions.setCPUArenaAllocator(false);
        initSessionOptions.setMemoryPatternOptimization(false);
        initSessionOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT);
        OrtSession newInit = onnxEnv.createSession(dir + "/Whisper_initializer.onnx", initSessionOptions);
        initSessionOptions.close();   //magi.212: the session keeps its own copy (native options were left open)
        made.add(newInit);

        OrtSession newEncoder = createEncoderSession();
        made.add(newEncoder);

        OrtSession.SessionOptions cacheSessionOptions = new OrtSession.SessionOptions();
        nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.configureSessionOptions(cacheSessionOptions);   //the app-wide shared CPU pool (OrtRuntimeConfig)
        cacheSessionOptions.setCPUArenaAllocator(false);
        cacheSessionOptions.setMemoryPatternOptimization(false);
        cacheSessionOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT);
        OrtSession newCacheInit = onnxEnv.createSession(dir + "/Whisper_cache_initializer.onnx", cacheSessionOptions);
        made.add(newCacheInit);
        OrtSession newCacheInitBatch = onnxEnv.createSession(dir + "/Whisper_cache_initializer_batch.onnx", cacheSessionOptions);
        cacheSessionOptions.close();
        made.add(newCacheInitBatch);

        OrtSession.SessionOptions decoderSessionOptions = new OrtSession.SessionOptions();
        nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.configureSessionOptions(decoderSessionOptions);   //the app-wide shared CPU pool (OrtRuntimeConfig)
        decoderSessionOptions.setCPUArenaAllocator(false);
        decoderSessionOptions.setMemoryPatternOptimization(false);
        decoderSessionOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT);
        OrtSession newDecoder = onnxEnv.createSession(dir + "/Whisper_decoder.onnx", decoderSessionOptions);
        decoderSessionOptions.close();
        made.add(newDecoder);
        memory.done("Whisper loaded");
    }

    private void useWhisper(java.util.List<OrtSession> made) {
        initSession = made.get(0);
        encoderSession = made.get(1);
        cacheInitSession = made.get(2);
        cacheInitBatchSession = made.get(3);
        decoderSession = made.get(4);
    }

    // ===== setting modelSwap: the speech models leave while a photo is read, and come back for the conversation =====
    /** Whisper was released for a photo, or is opened only when needed (whisperOnDemand); under {@code lock} */
    private boolean whisperAway = false;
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
                if (initSession != null) {
                    closeAll(java.util.Arrays.asList(initSession, encoderSession, cacheInitSession, cacheInitBatchSession, decoderSession));
                    initSession = encoderSession = cacheInitSession = cacheInitBatchSession = decoderSession = null;
                    whisperAway = true;
                }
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
                if (!keep.contains("ne")) { closeParakeetNe("not in the conversation"); closeNeModel(); }
                if (!keep.contains("vi")) closeVietAsr("not in the conversation");
                if (nie.translator.rtranslator.tools.ModelMemory.safeStart(global)) return;   //each at its first part
                boolean loads = whisperAway && !whisperOnDemand;
                if (loads) ensureWhisper();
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

    /** Whisper loaded again after releaseForPhoto(), or for the first part that needs it (whisperOnDemand); false when that failed (tried again at the next part) */
    private boolean ensureWhisper() {
        if (!whisperAway) return true;
        java.util.List<OrtSession> made = new java.util.ArrayList<>();
        try {
            loadWhisper(made);
            if (detokenizer == null) {
                java.util.Map.Entry<WhisperDetokenizer, WhisperDetokenizer.TokenBytes> vocabulary = loadVocabulary();
                tokenBytes = vocabulary.getValue();
                detokenizer = vocabulary.getKey();
            }
            useWhisper(made);
            whisperAway = false;
            return true;
        } catch (Exception | OutOfMemoryError e) {
            android.util.Log.w("recognizer", "Whisper not loaded: " + e.getClass().getSimpleName());
            closeAll(made);
            return false;
        }
    }

    /**
     * magi.187: the first part of a session no longer pays the cold start. The pre ops and the encoder run once on
     * 1 s of silence, on the recognizer thread (so a real part waits behind it, never beside it), right after the
     * models are loaded: the weights are read into memory and the buffers made then. Nothing is reported; the decoder
     * is not run. Logged as "warm-up" with its time (compare the first "Encoder done in" with and without).
     * Desk check: inside {@code lock}, as recognize() runs: destroy() and initializeEncoderSession() close the sessions
     * under that lock, and a run outside it could use a closed session.
     */
    private void warmUpEncoder() {
        synchronized (lock) {
            if (destroyed) return;
            warmUpEncoderLocked(initSession, encoderSession);
        }
    }

    /** magi.240: Parakeet loaded and run once on 1 s of silence right after Whisper is ready (on the recognizer thread,
     *  under {@code lock} as recognize() runs), so the first Japanese part does not pay the load (logged "warm-up") */
    private void preloadParakeet() {
        synchronized (lock) {
            if (destroyed || !ParakeetJa.enabled(global) || nie.translator.rtranslator.tools.ModelMemory.safeStart(global) || !ensureParakeet()) return;
            long t0 = SystemClock.elapsedRealtime();
            ParakeetJa.Result r = parakeet.transcribe(new float[Recorder.SAMPLE_RATE_CANDIDATES[0]]);
            android.util.Log.i("parakeet_ja", "warm-up " + (r == null ? "failed" : "done") + " in " + (SystemClock.elapsedRealtime() - t0) + " ms");
        }
    }

    private void warmUpEncoderLocked(OrtSession init, OrtSession enc) {
        if (init == null || enc == null) return;
        long t0 = SystemClock.elapsedRealtime();
        float[] silence = new float[Recorder.SAMPLE_RATE_CANDIDATES[0]];
        try (OnnxTensor audio = OnnxTensor.createTensor(onnxEnv, FloatBuffer.wrap(silence), TensorUtils.tensorShape(1L, (long) silence.length));
             OrtSession.Result pre = init.run(java.util.Collections.singletonMap("audio_pcm", audio))) {
            OnnxTensor mel = (OnnxTensor) pre.get(0);
            int frames = EncoderLength.frames(silence.length, "ja", null, false);
            long[] shape = mel.getInfo().getShape();
            FloatBuffer mb = mel.getFloatBuffer();
            float[] m = new float[mb.remaining()];
            mb.get(m);
            try (OnnxTensor input = frames < EncoderLength.FULL_FRAMES
                    ? OnnxTensor.createTensor(onnxEnv, FloatBuffer.wrap(EncoderLength.cut(m, (int) shape[1], frames)), new long[]{1, shape[1], frames})
                    : OnnxTensor.createTensor(onnxEnv, FloatBuffer.wrap(m), shape);
                 OrtSession.Result out = enc.run(java.util.Collections.singletonMap("input_features", input))) {
                android.util.Log.i("performance", "warm-up: pre ops + encoder (" + frames + " frames) in " + (SystemClock.elapsedRealtime() - t0) + "ms");
                warmUpDecoderLocked((OnnxTensor) out.get(0));
            }
        } catch (Exception | UnsatisfiedLinkError e) {
            android.util.Log.w("performance", "warm-up failed: " + e.getClass().getSimpleName());
        }
    }

    /**
     * magi.204: the decoder warmed too, one row and two rows (the centre mic), 3 tokens each, on the warm-up's
     * encoding. Device 12-08 18:33:27: the first two-language part took 1,788 ms of encoder and 6,018 ms of decoder for
     * 3.2 s of speech (548-667 ms of encoder afterwards). Nothing is reported.
     */
    private void warmUpDecoderLocked(OnnxTensor encoded) {
        if (encoded == null || cacheInitSession == null || decoderSession == null) return;
        long t0 = SystemClock.elapsedRealtime();
        int ja = getLanguageID("ja"), ne = getLanguageID("ne");
        int[] jaPrefix = {START_TOKEN_ID, ja, TRANSCRIBE_TOKEN_ID, NO_TIMESTAMPS_TOKEN_ID};
        int[] nePrefix = {START_TOKEN_ID, ne, TRANSCRIBE_TOKEN_ID, NO_TIMESTAMPS_TOKEN_ID};
        try {
            try (OrtSession.Result init = cacheInitSession.run(java.util.Collections.singletonMap("encoder_hidden_states", encoded))) {
                ai.onnxruntime.WhisperDecoder.decode(decoderSession, encoderKV(init), new int[][]{jaPrefix}, new int[]{decodeMode("ja")}, getNeAllowedMask(), 3, true);
            }
            if (cacheInitBatchSession != null) {
                long[] shape = encoded.getInfo().getShape();
                FloatBuffer fb = encoded.getFloatBuffer();
                int n = fb.remaining();
                float[] two = new float[2 * n];
                fb.get(two, 0, n);
                System.arraycopy(two, 0, two, n, n);
                try (OnnxTensor batched = OnnxTensor.createTensor(onnxEnv, FloatBuffer.wrap(two), new long[]{2, shape[1], shape[2]});
                     OrtSession.Result init2 = cacheInitBatchSession.run(java.util.Collections.singletonMap("encoder_hidden_states", batched))) {
                    ai.onnxruntime.WhisperDecoder.decode(decoderSession, encoderKV(init2), new int[][]{jaPrefix, nePrefix},
                            new int[]{decodeMode("ja"), decodeMode("ne")}, getNeAllowedMask(), 3, true);
                }
            }
            android.util.Log.i("performance", "warm-up: decoder (1 and 2 rows) in " + (SystemClock.elapsedRealtime() - t0) + "ms");
        } catch (Exception | UnsatisfiedLinkError e) {
            android.util.Log.w("performance", "warm-up of the decoder failed: " + e.getClass().getSimpleName());
        }
    }

    /** the 24 encoder key / value tensors of a cache initializer's result, in the decoder's order */
    private static OnnxTensor[] encoderKV(OrtSession.Result init) {
        OnnxTensor[] kv = new OnnxTensor[24];
        for (int i = 0; i < 12; i++) {
            kv[2 * i] = (OnnxTensor) init.get("present." + i + ".encoder.key").get();
            kv[2 * i + 1] = (OnnxTensor) init.get("present." + i + ".encoder.value").get();
        }
        return kv;
    }

    private static void closeAll(java.util.List<OrtSession> sessions) {
        for (OrtSession s : sessions) {
            if (s != null) { try { s.close(); } catch (Exception ignored) {} }
        }
    }

    private OrtSession createEncoderSession() throws OrtException {
        String encoderPath = global.getFilesDir().getPath() + "/Whisper_encoder.onnx";
        try (OrtSession.SessionOptions encoderSessionOptions = new OrtSession.SessionOptions()) {
            nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.configureSessionOptions(encoderSessionOptions);   //the app-wide shared CPU pool (OrtRuntimeConfig)
            if(global.isWhisperReducedRam()){
                encoderSessionOptions.setCPUArenaAllocator(false);
                encoderSessionOptions.setMemoryPatternOptimization(false);
            }else {
                encoderSessionOptions.setCPUArenaAllocator(true);
                encoderSessionOptions.setMemoryPatternOptimization(true);
            }
            encoderSessionOptions.setSymbolicDimensionValue("batch_size", 1);
            encoderSessionOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT);
            return onnxEnv.createSession(encoderPath, encoderSessionOptions);
        }
    }

    public void initializeEncoderSession() throws OrtException {
        if (whisperOnDemand && whisperAway) return;   //opened with the new setting by the next part that needs it
        // build the new session first: if that fails the old one stays usable
        OrtSession fresh = createEncoderSession();
        // swap under the recognition lock (recognize() runs entirely inside it), then close the old one
        OrtSession old;
        synchronized (lock) {
            if (destroyed || whisperAway) { old = fresh; }   //destroyed meanwhile, or released (it is loaded with the new setting then): not kept
            else { old = encoderSession; encoderSession = fresh; }
        }
        if (old != null) old.close();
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
    private nie.translator.rtranslator.tools.HeardPart waits(float[] data, String language1, String language2, int contextKey, boolean voiced) {
        if (data == null) return null;
        final nie.translator.rtranslator.tools.HeardPart part = new nie.translator.rtranslator.tools.HeardPart(
                data, language1, language2, contextKey, System.currentTimeMillis());
        part.flowPart = nie.translator.rtranslator.tools.FlowShadow.cut();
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

    /** "ne-NP" / "ja_JP" -> "ne" / "ja" for Whisper's language tokens and the Nepali checks; the reported code stays as given */
    private static String bareLanguage(String code) {
        if (code == null) return null;
        int cut = code.indexOf('-'); if (cut < 0) cut = code.indexOf('_');
        return (cut > 0 ? code.substring(0, cut) : code).toLowerCase(java.util.Locale.ROOT);
    }

    public void recognize(final float[] data, int beamSize, final String languageCode) {
        recognize(data, beamSize, languageCode, 0);
    }

    /**
     * @param contextKey the recording this audio belongs to (its parts share one), 0 for none: the text recognised in
     *                   its earlier parts is the prompt of this one (PromptContext)
     */
    public void recognize(final float[] data, int beamSize, final String languageCode, final int contextKey) {
        final int gen = generation.get();
        if (enqueueExecutor.isShutdown()) return;   //destroyed: a late chunk from an old reference is dropped
        nie.translator.rtranslator.tools.Timeline.queued(data, System.currentTimeMillis());   //desk check magi.221: one answer comes for it
        //adversarial desk review magi.161: started here, on the caller's thread. Started inside the queued task it
        //waited on the single "recognizer" thread until the part before was recognised (Whisper included), so
        //Gemini never ran beside Whisper as magi.149 meant
        //magi.169: Android's own recognition (setting androidJaAsr) takes Gemini's place for Japanese when on
        final boolean androidAsr = data != null && AndroidJaAsr.enabled(global, bareLanguage(languageCode));
        //magi.263 (owner 12-11 "AICore congestion and duplicates"): Parakeet recognises Japanese since magi.240, but
        //Gemini was still started for every Japanese part: with compare off it was even taken first (Parakeet never
        //ran), with compare on it held AICore while Nano waited to translate (device 12-11 16:47: nano-jane waited
        //918-2888 ms for recognition). Gemini now runs for Japanese only to be compared (setting asrCompareJa)
        final boolean parakeetAlone = data != null && "ja".equals(bareLanguage(languageCode)) && !androidAsr
                && ParakeetJa.enabled(global) && !ParakeetJa.shadow(global)
                && !androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(AsrArbiter.KEY, false);
        final java.util.concurrent.Future<String> geminiJob = data == null || parakeetAlone ? null
                : androidAsr ? AndroidJaAsr.start(global, data)
                : GeminiJaAsr.enabled(global, bareLanguage(languageCode)) ? GeminiJaAsr.start(data, bareLanguage(languageCode),
                        "ja".equals(bareLanguage(languageCode)) && ParakeetJa.enabled(global)) : null;   //ja, vi (magi.163); magi.263: ja beside Parakeet only compares
        //magi.212: the recognizer was destroyed meanwhile: the job started above is not left running on AICore
        if (enqueueExecutor.isShutdown()) { if (geminiJob != null) geminiJob.cancel(true); return; }
        final long handedAt = SystemClock.elapsedRealtime();
        final nie.translator.rtranslator.tools.HeardPart part = waits(data, languageCode, null, contextKey, true);
        if (part != null) handedIn.incrementAndGet();
        if (!enqueue(part, new Runnable() {
            @Override
            public void run() {
                if (part != null) handedIn.decrementAndGet();
                final float[] sound = part == null ? null : turnOf(part);
                if (gen != generation.get() || (part != null && sound == null)) {
                    if (geminiJob != null) geminiJob.cancel(true);
                    //dropped by stop(): still answered (empty), as every chunk is: the caller matches results to its
                    //requests in order (WalkieTalkieService.pendingManualRecordings), one missing shifts all later ones
                    flowPart = part == null ? 0 : part.flowPart;
                    notifyResult(UNDEFINED_TEXT, languageCode, 0, true);
                    return;
                }
                synchronized (lock) {
                    Log.d("recognizer","recognizingCalled");
                    if (sound != null) {
                        if ("ne".equals(bareLanguage(languageCode))) {
                            //MagiTranslator: decode Nepali twice in one batch (constrained + free) and keep the best
                            DataContainer dual = new DataContainer(sound, beamSize, languageCode, languageCode);
                            dual.neDual = true;
                            dual.flowPart = part.flowPart;
                            dual.gen = gen;
                            dual.queuedAtMs = handedAt;
                            dataToRecognize.addLast(dual);
                        } else {
                            DataContainer one = new DataContainer(sound, beamSize, languageCode);
                            one.contextKey = contextKey;
                            one.flowPart = part.flowPart;
                            one.gemini = geminiJob;
                            one.androidAsr = androidAsr;
                            one.gen = gen;
                            one.queuedAtMs = handedAt;
                            dataToRecognize.addLast(one);
                        }
                        if (dataToRecognize.size() >= 1 && !recognizing) {
                            recognize();
                        }
                    }
                }
            }
        })) { if (part != null) handedIn.decrementAndGet(); }
    }

    public void recognize(final float[] data, int beamSize, final String languageCode1, final String languageCode2) {
        recognize(data, beamSize, languageCode1, languageCode2, false);
    }

    /** @param unvoiced magi.217: the recorder heard almost no voiced speech in it (BGM singing, knocks): answered in
     *                  turn with nothing, not recognised (no Whisper, no Gemini) */
    public void recognize(final float[] data, int beamSize, final String languageCode1, final String languageCode2, final boolean unvoiced) {
        recognize(data, beamSize, languageCode1, languageCode2, unvoiced, generation.get());
    }

    /** what stop() changes: read when a recording ends, and handed to {@link #recognize} with it when that is called later */
    public int generation() {
        return generation.get();
    }

    /** @param gen the generation the audio belongs to: after a stop() since, it is answered with nothing */
    public void recognize(final float[] data, int beamSize, final String languageCode1, final String languageCode2, final boolean unvoiced, final int gen) {
        if (enqueueExecutor.isShutdown()) return;   //destroyed: a late chunk from an old reference is dropped
        nie.translator.rtranslator.tools.Timeline.queued(data, System.currentTimeMillis());   //desk check magi.221
        //magi.202: a two-language part with Japanese (the centre mic, ja+ne) is heard by Gemini too, beside Whisper, as
        //a Japanese part is in compare mode. Device 12-08 16:27-16:32: only Whisper heard the centre mic, and its
        //「先に質問でします」「(徳島新聞社)(知事)」「カミジョウス・ビクラム」 went on unchecked; a clear 「はい」 after a
        //knock was dropped as silence (no_speech 0.72). Used only when Whisper's scores did not choose the other language
        final boolean dualGemini = !unvoiced && data != null && languageCode2 != null
                && ("ja".equals(bareLanguage(languageCode1)) != "ja".equals(bareLanguage(languageCode2)))
                && GeminiJaAsr.enabled(global, "ja")
                && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(AsrArbiter.KEY, false);
        final java.util.concurrent.Future<String> geminiJob = dualGemini ? GeminiJaAsr.start(data, "ja") : null;
        //magi.212: the recognizer was destroyed meanwhile: the job started above is not left running on AICore
        if (enqueueExecutor.isShutdown()) { if (geminiJob != null) geminiJob.cancel(true); return; }
        final long handedAt = SystemClock.elapsedRealtime();
        final nie.translator.rtranslator.tools.HeardPart part = waits(data, languageCode1, languageCode2, 0, !unvoiced);
        if (part != null) handedIn.incrementAndGet();
        if (!enqueue(part, new Runnable() {
            @Override
            public void run() {
                if (part != null) handedIn.decrementAndGet();
                final float[] sound = part == null ? null : turnOf(part);
                if (gen != generation.get() || (part != null && sound == null)) {
                    if (geminiJob != null) geminiJob.cancel(true);
                    flowPart = part == null ? 0 : part.flowPart;
                    notifyMultiResult(UNDEFINED_TEXT, languageCode1, 0, UNDEFINED_TEXT, languageCode2, 0);   //see above
                    return;
                }
                synchronized (lock) {
                    Log.d("recognizer","recognizingCalled");
                    if (sound != null) {
                        DataContainer two = new DataContainer(sound, beamSize, languageCode1, languageCode2);
                        two.gen = gen;
                        two.flowPart = part.flowPart;
                        two.unvoiced = unvoiced;
                        two.gemini = geminiJob;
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
        active = true;
        DataContainer polled = dataToRecognize.pollFirst();
        if (polled != null) flowPart = polled.flowPart;
        if (polled != compareData) clearCompare();   //magi.166: a comparison belongs to one part (its re-pass included)
        if (polled != null) {   //how long the audio waited for the recognizer, and how many wait behind it
            if (askedBackAt > 0) {
                android.util.Log.i("model_memory", "first part after the models came back: waited " + (SystemClock.elapsedRealtime() - polled.queuedAtMs)
                        + " ms, of it for the models " + Math.max(0, cameBackAt - Math.max(askedBackAt, polled.queuedAtMs)) + " ms");
                askedBackAt = 0;
            }
            android.util.Log.i("queue", "recognition waited " + (SystemClock.elapsedRealtime() - polled.queuedAtMs) + "ms, " + (dataToRecognize.size() + handedIn.get()) + " behind");
        }
        if (polled != null && !polled.unvoiced && !polled.reportAsMulti) {   //magi.307
            long waited = SystemClock.elapsedRealtime() - polled.queuedAtMs;
            //the screen being off no longer drops a part (user 12-28: quiet and whispered speech is translated then too):
            //a whisper has no voiced reads at all
            boolean noVoice = PhraseSplit.automaticWithoutVoice(polled.data);
            if (PhraseSplit.skipWithoutVoice(noVoice, (dataToRecognize.size() + handedIn.get()), waited)) {
                android.util.Log.i("result", "no voiced speech while busy: not transcribed (" + (dataToRecognize.size() + handedIn.get()) + " behind, waited " + waited + " ms)");
                polled.unvoiced = true;   //answered with nothing just below, as a part the recorder marked
            }
        }
        //MagiTranslator: a song (someone singing nearby, a radio, a recreation session) is not translated; the re-pass
        //of audio already judged is not checked again
        if (polled != null && polled.unvoiced) {   //magi.217
            android.util.Log.i("result", "almost no voiced speech: not transcribed (" + (polled.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0]) + " ms)");
            dumpNoise(polled.data);
            if (polled.gemini != null) { polled.gemini.cancel(true); polled.gemini = null; }
            notifyMultiResult(UNDEFINED_TEXT, polled.languageCode, 0, UNDEFINED_TEXT, polled.languageCode2, 0);
            polled = null;
        }
        if (polled != null && !polled.reportAsMulti && !polled.noPrompt && noiseOnly(polled.data)) {
            dumpNoise(polled.data);
            answerDropped(polled);
            polled = null;
        }
        if (polled != null && !polled.reportAsMulti && SingingDetector.isSinging(polled.data, Recorder.SAMPLE_RATE_CANDIDATES[0])) {
            android.util.Log.i("result", "singing: not transcribed");
            if (polled.gemini != null) { polled.gemini.cancel(true); polled.gemini = null; }
            if (polled.languageCode2 != null && !polled.neDual) {
                notifyMultiResult(UNDEFINED_TEXT, polled.languageCode, SINGING_SCORE, UNDEFINED_TEXT, polled.languageCode2, SINGING_SCORE);
            } else {
                notifyResult(UNDEFINED_TEXT, polled.languageCode, SINGING_SCORE, true);
            }
            polled = null;
        }
        //setting: Japanese-only parts by on-device Gemini speech recognition (faster, the TPU instead of the CPU); Whisper
        //below when it gives nothing. Not for two-language parts (Whisper's scores pick the language) nor re-passes
        //magi.190: compare mode no longer waits for Gemini before Whisper. Gemini runs on AICore and Whisper on the
        //CPU, but Whisper started only once Gemini had answered: a compared part took Gemini's time plus Whisper's.
        //Whisper now starts at once; Gemini's answer is taken when Whisper's result is ready (the same wait limit,
        //counted from here), then checked and arbitrated as before (resolveCompareGemini, notifyResult)
        if (polled != null && !polled.reportAsMulti && polled.gemini != null && polled.languageCode2 != null && !polled.neDual) {
            //magi.202: two languages; Gemini (Japanese) is taken after Whisper's two rows, only if they did not choose
            //the other language (see the end of the two-row case)
            compareData = polled;
            compareGeminiJob = polled.gemini;
            compareGeminiAndroid = false;
            compareGeminiDeadline = SystemClock.elapsedRealtime() + GeminiJaAsr.waitMs(polled.data);
            compareGen = polled.gen;
            compareAudioMs = polled.data == null ? 0 : polled.data.length / 16L;
            synchronized (this) { comparePrevious = recentJa.peekLast(); }
            polled.gemini = null;
            android.util.Log.i("asr_compare", "gemini still running (two languages): Whisper at once (in parallel)");
        }
        if (polled != null && !polled.reportAsMulti && polled.gemini != null && compareMode(polled)) {
            compareData = polled;
            compareGeminiJob = polled.gemini;
            compareGeminiAndroid = polled.androidAsr;
            compareGeminiDeadline = SystemClock.elapsedRealtime() + (polled.androidAsr ? AndroidJaAsr.waitMs(polled.data) : GeminiJaAsr.waitMs(polled.data));
            compareGen = polled.gen;
            compareAudioMs = polled.data == null ? 0 : polled.data.length / 16L;
            synchronized (this) { comparePrevious = recentJa.peekLast(); }
            polled.gemini = null;   //a second pass of this audio (prompt copied, Nepali) is Whisper's
            android.util.Log.i("asr_compare", (polled.androidAsr ? "android" : "gemini") + " still running: Whisper at once (in parallel)");
        }
        if (polled != null && !polled.reportAsMulti && polled.gemini != null) {
            String g = null;
            try {
                g = polled.gemini.get(polled.androidAsr ? AndroidJaAsr.waitMs(polled.data) : GeminiJaAsr.waitMs(polled.data), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                polled.gemini.cancel(true);
                android.util.Log.w(polled.androidAsr ? "android_asr" : "gemini_asr", "no answer in time (" + e.getClass().getSimpleName() + "): Whisper used");
            }
            polled.gemini = null;   //a second pass of this audio (prompt copied, Nepali) is Whisper's
            //desk review magi.152: stopped meanwhile (screen left): answered empty like any dropped part, not shown
            if (polled.gen != generation.get()) {
                android.util.Log.i("gemini_asr", "stopped meanwhile: result dropped");
                notifyResult(UNDEFINED_TEXT, polled.languageCode, 0, true);
                polled = null;
                g = null;
            }
            //a sound tag or no letter at all (「[音楽]」「…」) is not speech: the same rule as for Whisper's text
            final boolean compare = g != null && "ja".equals(bareLanguage(polled.languageCode))
                    && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(AsrArbiter.KEY, false);
            if (compare && PhraseSplit.isNoise(g, 0)) {
                //magi.166 compare mode: Whisper decides this part alone
                android.util.Log.i("asr_compare", "gemini noise (" + g.length() + " chars): Whisper alone");
                g = null;
            }
            if (g != null && PhraseSplit.isNoise(g, 0)) {
                android.util.Log.i("result", "dropped as noise (gemini): " + g.length() + " chars");
                notifyResult(UNDEFINED_TEXT, polled.languageCode, 0, true);
                polled = null;
                g = null;
            }
            //magi.299: the made-up checks, as for Whisper
            if (g != null && madeUpAnyEngine(polled.androidAsr ? "android" : "gemini", g, polled.data)) {
                notifyResult(UNDEFINED_TEXT, polled.languageCode, 0, true);
                polled = null;
                g = null;
            }
            //magi.163 desk review: a letter outside the language's scripts (vi: Latin only) -> Whisper recognises it
            if (g != null && isWrongScript(g, bareLanguage(polled.languageCode))) {
                android.util.Log.i("gemini_asr", "wrong script: Whisper used");
                g = null;
            }
            if (g != null && compare) {
                //magi.166 compare mode: Whisper recognises this part too; notifyResult picks one (AsrArbiter)
                android.util.Log.i("asr_compare", "gemini: " + nie.translator.rtranslator.tools.PrivacyLog.text(g) + " (Whisper next)");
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
                if ("ja".equals(bareLanguage(polled.languageCode))) rememberJa(JaCareAsrFix.fix(g));   //word hints for a later part that Whisper recognises (Japanese only: magi.163 desk review)
                answerEngine = polled.androidAsr ? "android" : "gemini";   //magi.414
                notifyResult(g, polled.languageCode, 0, true);
                polled = null;
            }
        }
        DataContainer data = polled;
        //magi.240 (desk check): the setting turned off: Parakeet's memory (about 0.6 GB) is given back.
        //magi.242: device 12-10 20:47-21:12: ja+vi parts only (two languages: Whisper) for 70 min, Parakeet loaded all
        //the time, the Vietnamese translation refused for memory 12 times: unused for PARAKEET_IDLE_MS, released too
        if (parakeet != null) {
            boolean off = !ParakeetJa.enabled(global);
            boolean jaPart = data != null && ("ja".equals(bareLanguage(data.languageCode))
                    || (data.languageCode2 != null && "ja".equals(bareLanguage(data.languageCode2))));   //about to use it (magi.245: two languages too)
            boolean idle = !jaPart && !kept("ja") && SystemClock.elapsedRealtime() - parakeetUsedAt > PARAKEET_IDLE_MS;
            if (off || idle) {
                closeParakeet(off ? "setting off" : "unused for " + PARAKEET_IDLE_MS / 60000 + " min");
            }
        }
        //magi.240: a Japanese part is recognised by Parakeet (setting parakeetJa, model downloaded) instead of Whisper;
        //Gemini's comparison (notifyResult) and everything after the text stay as they are
        //magi.263 (device 12-11 16:48:43-48): Whisper's pass again without the prompt came back here and Parakeet
        //recognised the same audio a second time (719 ms, empty again): a part Parakeet already had goes to Whisper
        if (data != null && !data.reportAsMulti && !data.neDual && data.languageCode2 == null && !data.noPrompt && !data.parakeetEmpty
                && "ja".equals(bareLanguage(data.languageCode)) && ParakeetJa.enabled(global) && ensureParakeet()) {
            if (ParakeetJa.shadow(global)) {
                //magi.240 compare mode (Ken 18:08): Whisper's text is used; Parakeet recognises the same part after it
                //(below, once Whisper's result is out) and the two are logged side by side (asr_model_diff)
                shadowData = data;
                shadowWhisper = null;
                shadowStart = SystemClock.elapsedRealtime();
            } else if (recognizeWithParakeet(data)) data = null;
        }
        //magi.245 (Ken 12-11 「次」): a part heard in two languages (the centre mic, ja+vi / ja+ne): Whisper still decides
        //the language; when its Japanese row is the one reported, Parakeet's text of the same audio replaces it
        //(device 12-10 20:15-21:12: 62 ja+vi parts, Parakeet never used). See parakeetForJapaneseRow
        dualParakeet = null;
        if (data != null && data.languageCode2 != null
                && ("ja".equals(bareLanguage(data.languageCode)) || "ja".equals(bareLanguage(data.languageCode2)))
                && ParakeetJa.enabled(global) && ensureParakeet()) {
            dualParakeet = data;
            //magi.397: setting parakeetFirstDual: Parakeet first; sure Japanese is the result, Whisper is not run
            if (ParakeetJa.firstInDual(global) && !ParakeetJa.shadow(global) && !data.neDual && !data.reportAsMulti
                    && data.gen == generation.get() && parakeetFirstInDual(data)) {
                data = null;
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
        //a Vietnamese part by VietASR, when it is downloaded and on; Whisper is then not run
        if (data != null && data.languageCode2 == null && !data.reportAsMulti && "vi".equals(bareLanguage(data.languageCode))
                && VietAsr.enabled(global) && ensureVietAsr() && recognizeVietnamese(data)) data = null;
        //a Nepali part (also one the built-in Whisper judged Nepali: reportAsMulti) by the Nepali Parakeet-form model,
        //when it is downloaded and on; the Nepali Whisper below is then neither loaded nor run
        if (data != null && data.neDual && ParakeetNe.enabled(global) && ensureParakeetNe() && recognizeNepali(data)) data = null;
        if (whisperOnDemand && data != null) whisperUsedAt = SystemClock.elapsedRealtime();
        if (whisperOnDemand && data == null && initSession != null && SystemClock.elapsedRealtime() - whisperUsedAt > PARAKEET_IDLE_MS) {
            closeAll(java.util.Arrays.asList(initSession, encoderSession, cacheInitSession, cacheInitBatchSession, decoderSession));
            initSession = encoderSession = cacheInitSession = cacheInitBatchSession = decoderSession = null;
            whisperAway = true;
            android.util.Log.i("performance", "Whisper unused for " + PARAKEET_IDLE_MS / 60000 + " min: released");
        }
        if (data != null && !ensureWhisper()) {   //answered with nothing: a missing answer would shift all later ones
            answerDropped(data);
            data = null;
        }
        final boolean useNeModel = data != null && data.neDual && ensureNeModel();
        final OrtSession encSession = useNeModel ? neEncoderSession : encoderSession;
        final OrtSession cInitSession = useNeModel ? neCacheInitSession : cacheInitSession;
        final OrtSession cInitBatchSession = cacheInitBatchSession;   //batch 2 only with the base model
        final OrtSession decSession = useNeModel ? neDecoderSession : decoderSession;
        if (initSession != null && encoderSession != null && cacheInitSession != null && decoderSession != null && detokenizer != null) {
            if (data != null) {
                //magi.224: a translation generating on the same cores: Whisper waits for it (up to
                //TRANSLATION_WAIT_MS) instead of halving its speed. Device 12-09 18:07:57: with recognition beside,
                //PLaMo at 4 threads took 47 ms a token (16-29 alone), 5.5 s; recognition was slowed as much. One after
                //the other, the sentence on screen is translated sooner and the next one is recognised no later.
                //Gemini (TPU) is not waited for: it runs beside as before
                if (nie.translator.rtranslator.plamo.PlamoEngine.generating) {
                    active = false;   //PLaMo's next call keeps its threads while Whisper waits
                    long w0 = SystemClock.elapsedRealtime();
                    while (nie.translator.rtranslator.plamo.PlamoEngine.generating && SystemClock.elapsedRealtime() - w0 < TRANSLATION_WAIT_MS
                            && data.gen == generation.get()) {
                        try { Thread.sleep(20); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                    }
                    active = true;
                    android.util.Log.i("queue", "recognition waited " + (SystemClock.elapsedRealtime() - w0) + " ms for the translation generating");
                }
                //magi.402 (setting cpuThreadBudget): Whisper too, as Parakeet (magi.401): a translation still generating after
                //the wait (or one starting meanwhile) is capped to the other half of the performance cores
                final boolean wBudget = nie.translator.rtranslator.tools.CpuSplit.budget();
                if (wBudget) nie.translator.rtranslator.tools.CpuSplit.recognitionStarts(nie.translator.rtranslator.plamo.PlamoEngine.generating, false);
                //we convert data in an audioTensor and start the transcription
                try {
                    FloatBuffer floatAudioDataBuffer = FloatBuffer.wrap(data.data);
                    OnnxTensor audioTensor = OnnxTensor.createTensor(onnxEnv, floatAudioDataBuffer, TensorUtils.tensorShape(1L, (long) data.data.length));

                    // if we generate more than this number of tokens it means that we have an infinite loop due to the fact that the sound cannot be transcribed with the language selected
                    //proportional, rounded up: whole seconds gave 0 tokens under 1 s ("はい" hit the limit at once and came
                    //back empty) and 30 for anything up to 1.99 s
                    int maxTokens = Math.max(1, (int) Math.ceil((double) data.data.length / Recorder.SAMPLE_RATE_CANDIDATES[0] * MAX_TOKENS_PER_SECOND));
                    if(maxTokens > MAX_TOKENS){
                        maxTokens = MAX_TOKENS;
                    }
                    boolean execution1HitMaxLength = false;
                    boolean execution2HitMaxLength = false;

                    //execution of pre ops
                    long time = System.currentTimeMillis();
                    long startTimeInMs = SystemClock.elapsedRealtime();
                    Map<String, OnnxTensor> initInputs = new LinkedHashMap<>();
                    initInputs.put("audio_pcm", audioTensor);
                    OrtSession.Result outputsInit = initSession.run(initInputs);
                    OnnxTensor outputInit = (OnnxTensor) outputsInit.get(0);
                    android.util.Log.i("performance", "pre ops done in: " + (System.currentTimeMillis()-time) + "ms");
                    audioTensor.close();

                    //execution of the encoder: over the spoken length only where that keeps the accuracy (Japanese,
                    //Vietnamese, the two together), not over 30 s of padding (EncoderLength)
                    int encFrames = EncoderLength.frames(data.data.length, bareLanguage(data.languageCode), data.languageCode2, data.neDual,
                            useNeModel && neEncoderAnyLength);
                    //magi.202 (setting dualCutInput): ja+ne over the spoken length too, when the Nepali Whisper is installed. The
                    //base model's Nepali row then only weighs the language (a Nepali choice is transcribed again by the Nepali
                    //model, which keeps its accuracy on a cut input). Device 12-08: 3,000 frames took 2.4-4.1 s for 1-3 s of speech
                    if (encFrames == EncoderLength.FULL_FRAMES && dualCut(data)) encFrames = EncoderLength.spokenFrames(data.data.length);
                    OnnxTensor encoderInput = outputInit;
                    if (encFrames < EncoderLength.FULL_FRAMES) {
                        long[] melShape = outputInit.getInfo().getShape();   //[1, 80, 3000]
                        FloatBuffer melBuffer = outputInit.getFloatBuffer();   //a view of a byte buffer: no array()
                        float[] mel = new float[melBuffer.remaining()];
                        melBuffer.get(mel);
                        float[] cut = EncoderLength.cut(mel, (int) melShape[1], encFrames);
                        encoderInput = OnnxTensor.createTensor(onnxEnv, FloatBuffer.wrap(cut), new long[]{1, melShape[1], encFrames});
                    }
                    Map<String, OnnxTensor> inputs = new LinkedHashMap<>();
                    inputs.put("input_features", encoderInput);
                    OrtSession.Result outputs;
                    long encoderStartMs = SystemClock.elapsedRealtime();
                    try {
                        outputs = encSession.run(inputs);
                    } finally {
                        if (encoderInput != outputInit) encoderInput.close();
                    }
                    android.util.Log.i("performance", "Encoder frames: " + encFrames);
                    OnnxTensor outputEncoder = (OnnxTensor) outputs.get(0);
                    android.util.Log.i("performance", "Encoder done in: " + (SystemClock.elapsedRealtime() - startTimeInMs) + "ms"
                            //the figure above counts from the pre ops (as in the earlier logs); the encoder alone:
                            + " (encoder only " + (SystemClock.elapsedRealtime() - encoderStartMs) + "ms) cpu: " + nie.translator.rtranslator.tools.CpuSplit.describe());

                    //execution of decoder
                    final int eos = 50257;
                    ArrayList<Integer> completeOutput = new ArrayList<Integer>();
                    ArrayList<Integer> completeOutput2 = new ArrayList<Integer>();
                    double outputProbability1 = 0;
                    double outputProbability2 = 0;
                    boolean finished1 = false;
                    boolean looped1 = false;   //row 1's output ended in a repeated pattern that was cut
                    boolean finished2 = false;
                    long initialTime;

                    OnnxTensor inputIDsTensor = null;
                    OnnxTensor decoderOutput = null;
                    Map<String, OnnxTensor> decoderInput = new HashMap<String, OnnxTensor>();
                    float[][][] value = null;
                    float[] outputValues = null;
                    float[] outputValues2 = null;
                    int batchSize = 1;

                    //with the fine-tuned Nepali model both rows would decode with identical settings (no mask, no
                    //prompt), so the second row is pure waste: decode once
                    if(data.languageCode2 != null && !useNeModel){
                        batchSize = 2;
                    }

                    //We prepare the cache initializer input and execute it
                    Map<String, OnnxTensor> initInput = new HashMap<String, OnnxTensor>();
                    OrtSession.Result initResult = null;
                    if(batchSize == 1) {
                        initInput.put("encoder_hidden_states", outputEncoder);
                        time = System.currentTimeMillis();
                        initResult = cInitSession.run(initInput);
                        android.util.Log.i("performance", "Cache initialization done in: " + (System.currentTimeMillis() - time) + "ms");
                    }else{
                        //the two rows are the same encoding: one flat copy, written twice (it went through a float[1500][768]
                        //of 1,500 Java arrays and two more copies)
                        long timeInner = System.currentTimeMillis();
                        long[] encShape = outputEncoder.getInfo().getShape();   //[1, T, d]
                        FloatBuffer encBuffer = outputEncoder.getFloatBuffer();
                        int encLen = encBuffer.remaining();
                        float[] batched = new float[2 * encLen];
                        encBuffer.get(batched, 0, encLen);
                        System.arraycopy(batched, 0, batched, encLen, encLen);
                        OnnxTensor outputEncoderBatched = OnnxTensor.createTensor(onnxEnv, FloatBuffer.wrap(batched), new long[]{2, encShape[1], encShape[2]});
                        android.util.Log.i("performance", "Encoder batch done in: " + (System.currentTimeMillis()-timeInner) + "ms");
                        initInput.put("encoder_hidden_states", outputEncoderBatched);
                        time = System.currentTimeMillis();
                        initResult = cInitBatchSession.run(initInput);
                        outputEncoderBatched.close();
                        android.util.Log.i("performance", "Cache initialization done in: " + (System.currentTimeMillis() - time) + "ms");
                    }

                    //We start the iterative execution of the decoder
                    OrtSession.Result result = null;
                    OrtSession.Result oldResult = null;
                    int max = -1;
                    int max2 = eos;
                    boolean isFirstIteration = true;  //It is used to avoid closing initialResult
                    int j = 1;
                    //first we run the decoder with the first 3 fixed values (START_TOKEN_ID, languageID, TRANSCRIBE_TOKEN_ID, NO_TIMESTAMPS_TOKEN_ID)
                    int languageID = getLanguageID(data.languageCode);
                    int languageID2 = -1;
                    if(batchSize == 2){
                        languageID2 = getLanguageID(data.languageCode2);
                    }
                    int decoderSteps = 0;
                    long decoderMs = 0, decoderMaxMs = 0;
                    int[] decoderInitialInputIDs = {START_TOKEN_ID, languageID, TRANSCRIBE_TOKEN_ID, NO_TIMESTAMPS_TOKEN_ID};
                    int[] decoderInitialInputIDs2 = {START_TOKEN_ID, languageID2, TRANSCRIBE_TOKEN_ID, NO_TIMESTAMPS_TOKEN_ID};
                    //the fine-tuned Nepali model is measured best without prompt and mask (tools/whisper_ne/RESULTS.md:
                    //WER 50.9% free vs 76.5% mask+prompt; the mask blocks the byte-level BPE pieces Devanagari needs)
                    if (data.neDual && !useNeModel) {
                        //Peng et al. 2023: a previous-text prompt steers script/vocabulary (Nepali "-छु" form vs Hindi)
                        decoderInitialInputIDs = buildPromptedPrefix(decoderInitialInputIDs, NE_PROMPT_IDS);
                        decoderInitialInputIDs2 = buildPromptedPrefix(decoderInitialInputIDs2, NE_PROMPT_IDS);
                    }
                    //the previous text of the same recording as the prompt (Whisper's condition_on_previous_text)
                    int[] prompt = null;
                    //magi.279: not after Parakeet wrote nothing (device 12-12 11:41:17 and 12-11 16:54:41: 「バター。」 from
                    //rustling, 「ビクラム」 from the name hint): Parakeet empty is mostly noise, and a prompt gives Whisper words to write
                    if (batchSize == 1 && !data.neDual && !data.noPrompt && !data.parakeetEmpty) {
                        int[] previous = data.contextKey != 0 ? promptContext.promptFor(data.contextKey, bareLanguage(data.languageCode)) : null;
                        //registered names (古田さん ...) first: Whisper writes what its prompt spelled (Japanese only)
                        prompt = NameHints.join("ja".equals(bareLanguage(data.languageCode)) ? nameHintTokens() : null, previous);
                        if (prompt != null) decoderInitialInputIDs = buildPromptedPrefix(decoderInitialInputIDs, prompt);
                    }
                    //two languages in one batch (auto language / automatic mic): the names too, on both rows (the rows must
                    //have prefixes of one length; a name is a name in either language), when one of them is Japanese and
                    //neither is Nepali: on Nepali speech the Japanese prompt broke Whisper (FLEURS ne, 40 sentences: CER
                    //80.7% -> 126.8%, every output a loop of Thai or Telugu letters; docs/eval/2026-12-03_ne-ja-prompt.md)
                    if (batchSize == 2 && !data.neDual && !data.noPrompt
                            && !"ne".equals(bareLanguage(data.languageCode)) && !"ne".equals(bareLanguage(data.languageCode2))
                            && ("ja".equals(bareLanguage(data.languageCode)) || "ja".equals(bareLanguage(data.languageCode2)))) {
                        prompt = NameHints.join(nameHintTokens(), null);
                        if (prompt != null) {
                            decoderInitialInputIDs = buildPromptedPrefix(decoderInitialInputIDs, prompt);
                            decoderInitialInputIDs2 = buildPromptedPrefix(decoderInitialInputIDs2, prompt);
                        }
                    }
                    final int prefixLen = decoderInitialInputIDs.length;   //4 without prompt
                    final int firstRecordedStep = prefixLen - 3;   //keeps the original layout: content starts at index 3
                    //the forced prefix (and prompt) in one decoder call: the native engine masks the self-attention and
                    //quantizes each position on its own there, so the logits and the cache are bit-identical to one
                    //token per call (rtranslator-native/examples/whisper_prefix_check.rs, x86 and arm64), 4x faster for
                    //an 11-token prefix. The fine-tuned Nepali export too (MatMulInteger, its self-attention found by the
                    //graph): identical on x86 and arm64, 11-token prefix 3.5 -> 1.1 s (qemu)
                    final boolean prefixAtOnce = true;
                    double noSpeechProb1 = 0;
                    double noSpeechProb2 = 0;
                    int scored1 = 0, scored2 = 0;   //tokens summed into outputProbability1 / 2

                    //the whole loop below in one native call (rtranslator-native/src/whisper_decode.rs): the same tokens
                    //and scores, a finished row leaves the batch, the rows' logits are processed in parallel and no logits
                    //are copied to Java. The Java loop stays as the fallback
                    boolean nativeDecoded = false;
                    try {
                        ai.onnxruntime.OnnxTensor[] encKV = new ai.onnxruntime.OnnxTensor[24];
                        for (int i = 0; i < 12; i++) {
                            encKV[2 * i] = (OnnxTensor) initResult.get("present." + i + ".encoder.key").get();
                            encKV[2 * i + 1] = (OnnxTensor) initResult.get("present." + i + ".encoder.value").get();
                        }
                        int[][] prefixes = batchSize == 2 ? new int[][]{decoderInitialInputIDs, decoderInitialInputIDs2} : new int[][]{decoderInitialInputIDs};
                        int[] modes = batchSize == 2
                                ? new int[]{decodeMode(useNeModel ? null : data.languageCode), decodeMode(data.neDual ? null : data.languageCode2)}
                                : new int[]{decodeMode(useNeModel ? null : data.languageCode)};
                        ai.onnxruntime.WhisperDecoder.Result nr = ai.onnxruntime.WhisperDecoder.decode(decSession, encKV, prefixes, modes,
                                getNeAllowedMask(), maxTokens, prefixAtOnce);
                        for (int t : nr.tokens[0]) completeOutput.add(t);
                        outputProbability1 = nr.logprobSum[0];
                        scored1 = nr.scored[0];
                        noSpeechProb1 = nr.noSpeech[0];
                        execution1HitMaxLength = nr.hitMax[0];
                        looped1 = nr.looped[0];
                        if (batchSize == 2) {
                            for (int t : nr.tokens[1]) completeOutput2.add(t);
                            outputProbability2 = nr.logprobSum[1];
                            scored2 = nr.scored[1];
                            noSpeechProb2 = nr.noSpeech[1];
                            execution2HitMaxLength = nr.hitMax[1];
                        } else {
                            execution2HitMaxLength = nr.hitMax[0];   //the Java loop set both when the cap was reached
                        }
                        decoderSteps = nr.steps;
                        decoderMs = nr.ms;
                        decoderMaxMs = nr.maxMs;
                        nativeDecoded = true;
                    } catch (Throwable e) {
                        android.util.Log.w("performance", "native Whisper decode failed, using the Java loop: " + e);
                        completeOutput.clear();
                        completeOutput2.clear();
                        outputProbability1 = 0; outputProbability2 = 0; scored1 = 0; scored2 = 0;
                        noSpeechProb1 = 0; noSpeechProb2 = 0;
                        execution1HitMaxLength = false; execution2HitMaxLength = false; looped1 = false;
                    }

                    while (!nativeDecoded && !(max == eos && max2 == eos)) {
                        initialTime = System.currentTimeMillis();
                        time = System.currentTimeMillis();
                        //with the prefix read at once, steps 2..prefixLen take their logits from that call's rows
                        final boolean runNow = !(prefixAtOnce && j >= 2 && j <= prefixLen);
                        final int row = prefixAtOnce && j <= prefixLen ? j - 1 : 0;
                        if (j <= prefixLen && runNow) {
                            if (prefixAtOnce) {
                                int[] ids = new int[batchSize * prefixLen];
                                System.arraycopy(decoderInitialInputIDs, 0, ids, 0, prefixLen);
                                if (batchSize == 2) System.arraycopy(decoderInitialInputIDs2, 0, ids, prefixLen, prefixLen);
                                inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, ids, new long[]{batchSize, prefixLen});
                            } else if(batchSize == 1) {
                                inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, new int[]{decoderInitialInputIDs[j-1]});
                            }else{
                                inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, new int[]{decoderInitialInputIDs[j-1], decoderInitialInputIDs2[j-1]}, new long[]{2,1});
                            }
                        }
                        if (runNow) {
                            //We prepare the decoder input
                            decoderInput = new HashMap<String, OnnxTensor>();
                            decoderInput.put("input_ids", inputIDsTensor);
                            //a prompt read at once: only the logits of the last 4 positions (SOT .. notimestamps) are read,
                            //the native engine skips the vocabulary projection of the others (exact: rows are quantized on
                            //their own; whisper_prefix_check). A 64-token prompt made 65 rows of 51,865 logits
                            OnnxTensor lastRowsTensor = null;
                            if (prefixAtOnce && j == 1 && prefixLen > 4) {
                                lastRowsTensor = OnnxTensor.createTensor(onnxEnv, java.nio.LongBuffer.wrap(new long[]{4}), new long[]{1});
                                decoderInput.put("rt_logits_last_rows", lastRowsTensor);
                            }
                            OnnxTensor decoderPastTensor = null;
                            if (isFirstIteration) {
                                long[] shape = {batchSize, 12, 0, 64};
                                decoderPastTensor = TensorUtils.createFloatTensorWithSingleValue(onnxEnv, 0, shape);
                                for (int i = 0; i < 12; i++) {
                                    decoderInput.put("past_key_values." + i + ".decoder.key", decoderPastTensor);
                                    decoderInput.put("past_key_values." + i + ".decoder.value", decoderPastTensor);
                                    decoderInput.put("past_key_values." + i + ".encoder.key", (OnnxTensor) initResult.get("present." + i + ".encoder.key").get());
                                    decoderInput.put("past_key_values." + i + ".encoder.value", (OnnxTensor) initResult.get("present." + i + ".encoder.value").get());
                                }
                                isFirstIteration = false;
                            } else {
                                for (int i = 0; i < 12; i++) {
                                    decoderInput.put("past_key_values." + i + ".decoder.key", (OnnxTensor) result.get("present." + i + ".decoder.key").get());
                                    decoderInput.put("past_key_values." + i + ".decoder.value", (OnnxTensor) result.get("present." + i + ".decoder.value").get());
                                    decoderInput.put("past_key_values." + i + ".encoder.key", (OnnxTensor) initResult.get("present." + i + ".encoder.key").get());
                                    decoderInput.put("past_key_values." + i + ".encoder.value", (OnnxTensor) initResult.get("present." + i + ".encoder.value").get());
                                }
                            }
                            oldResult = result;
                            time = System.currentTimeMillis();
                            //execution of decoder (with cache)
                            result = decSession.run(decoderInput);
                            long stepMs = System.currentTimeMillis() - time;
                            decoderSteps++;
                            decoderMs += stepMs;
                            decoderMaxMs = Math.max(decoderMaxMs, stepMs);

                            if (oldResult != null) {
                                oldResult.close(); //serve a rilasciare la memoria occupata dal risultato (altrimenti di accumula e aumenta molto)
                            }
                            inputIDsTensor.close();
                            inputIDsTensor = null;   //closed: only the next step's tensor (made below) is left to close after the loop
                            if(decoderPastTensor != null) decoderPastTensor.close();
                            if (lastRowsTensor != null) lastRowsTensor.close();
                            //we extract the logits and the highest value
                            decoderOutput = (OnnxTensor) result.get("logits").get();
                            value = (float[][][]) decoderOutput.getValue();
                        }
                        outputValues = value[0][row];
                        if (j == firstRecordedStep) {
                            //Whisper / "Careless Whisper" (2024): no-speech probability at the SOT position
                            noSpeechProb1 = Utils.softmax(outputValues[NO_SPEECH_TOKEN_ID], outputValues);
                            if (batchSize == 2) noSpeechProb2 = Utils.softmax(value[1][row][NO_SPEECH_TOKEN_ID], value[1][row]);
                        }
                        if(!finished1) {
                            max = Utils.getIndexOfLargest(j >= prefixLen ? constrainedLogits(outputValues, useNeModel ? null : data.languageCode, completeOutput) : outputValues);  // scoring keeps the raw logits
                            if (j >= firstRecordedStep) completeOutput.add(max);
                            if (j >= prefixLen && max != eos) { max = stopIfLooping(completeOutput, max, eos, 1); looped1 |= max == eos; }
                        }
                        if(batchSize == 2){
                            outputValues2 = value[1][row];
                            if(!finished2) {
                                max2 = Utils.getIndexOfLargest(j >= prefixLen ? constrainedLogits(outputValues2, data.neDual ? null : data.languageCode2, completeOutput2) : outputValues2);  // scoring keeps the raw logits
                                if (j >= firstRecordedStep) completeOutput2.add(max2);
                                if (j >= prefixLen && max2 != eos) max2 = stopIfLooping(completeOutput2, max2, eos, 2);
                            }
                        }
                        //We prepare the inputs for the next iteration (inside the prefix the next input is the prefix's own
                        //token, made above: a tensor made here was replaced there without being closed)
                        if (j >= prefixLen) {
                            if(batchSize == 1) {
                                inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, new int[]{max});
                            }else{
                                inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, new int[]{max, max2}, new long[]{2,1});
                            }
                        }

                        //the score covers the generated text only (j >= prefixLen), as in Whisper: the predictions made while the
                        //forced prefix is fed (transcribe / no-timestamps / prompt tokens) are near-certain and pulled the
                        //average up, most for short utterances, so the silence rule fired less than it should
                        if(j >= prefixLen && !finished1){
                            outputProbability1 = outputProbability1 + Math.log(Utils.softmax(outputValues[max], outputValues));
                            scored1++;
                        }
                        if(batchSize == 2 && j >= prefixLen && !finished2){
                            outputProbability2 = outputProbability2 + Math.log(Utils.softmax(outputValues2[max2], outputValues2));
                            scored2++;
                        }

                        if(j >= maxTokens + (prefixLen - 4)) {
                            if (!finished1) {
                                execution1HitMaxLength = true;
                                max = eos;
                            }
                            if (!finished2) {
                                execution2HitMaxLength = true;
                                max2 = eos;
                            }
                        }

                        if (j < prefixLen) {
                            //predictions made while feeding the forced prefix/prompt must not end the decoding
                            if (max == eos) max = -1;
                            if (batchSize == 2 && max2 == eos) max2 = -1;
                        }
                        if(max == eos){
                            finished1 = true;
                        }
                        if(max2 == eos){
                            finished2 = true;
                        }
                        j++;
                    }
                    //one line per recognition (it was five per token: about 120 lines for one sentence)
                    android.util.Log.i("performance", "Decoder: " + decoderSteps + " steps in " + decoderMs + "ms (avg "
                            + (decoderSteps == 0 ? 0 : decoderMs / decoderSteps) + "ms, max " + decoderMaxMs + "ms)");

                    //average log-probability per generated token
                    if (scored1 > 0) outputProbability1 = outputProbability1 / scored1;
                    if (batchSize == 2 && scored2 > 0) outputProbability2 = outputProbability2 / scored2;

                    //execution of the detokenizer
                    if(batchSize == 1) {
                        String finalText = UNDEFINED_TEXT;
                        if(!execution1HitMaxLength) {
                            int[] sequences = completeOutput.stream().mapToInt(i -> i).toArray();
                            finalText = detokenizer.decode(sequences);
                        }
                        dumpAudio(data);
                        android.util.Log.i("result", "result: " + nie.translator.rtranslator.tools.PrivacyLog.text(correctText(finalText)));
                        android.util.Log.i("score", "score: " + outputProbability1);

                        outputs.close();
                        if (data.neDual) {
                            //single-row Nepali decoding (fine-tuned model): same silence rule as the dual path
                            boolean silent = noSpeechProb1 > NO_SPEECH_THRESHOLD && outputProbability1 < LOGPROB_THRESHOLD;
                            if (silent) android.util.Log.i("result", "dropped as silence: no_speech=" + noSpeechProb1 + ", score " + outputProbability1);
                            String neText = correctText(finalText);
                            //broken bytes (U+FFFD): report nothing rather than garbage
                            if (!silent && nepaliHardScore(neText, execution1HitMaxLength) >= BROKEN_TEXT_PENALTY) neText = UNDEFINED_TEXT;
                            emitNeResult(data, silent ? UNDEFINED_TEXT : neText, outputProbability1);
                        } else {
                            //one language: Whisper's silence rule too (「ご視聴ありがとうございました」 on noise)
                            boolean silent = noSpeechProb1 > NO_SPEECH_THRESHOLD && outputProbability1 < LOGPROB_THRESHOLD;
                            //magi.336 (review: 「(記者) インテイ1点表れてる」 became [(und)] with no reason in the log)
                            if (silent) android.util.Log.i("result", "dropped as silence: no_speech=" + noSpeechProb1 + ", score " + outputProbability1);
                            String text = silent ? UNDEFINED_TEXT : correctText(finalText);
                            if (!silent && "ja".equals(bareLanguage(data.languageCode)) && PhraseSplit.isNoise(text, outputProbability1)) {
                                android.util.Log.i("result", "dropped as noise: " + text.length() + " chars, score " + outputProbability1);
                                text = UNDEFINED_TEXT;
                            }
                            //far too unsure, whatever its length: made up on background sound (device magi.86: 「安定の人がいる」
                            //score -2.63 was translated; the short ones below -2 were dropped as noise already)
                            if (!silent && outputProbability1 < MIN_SCORE && !UNDEFINED_TEXT.equals(text)) {
                                android.util.Log.i("result", "dropped: too unsure (score " + outputProbability1 + " < " + MIN_SCORE + ")");
                                text = UNDEFINED_TEXT;
                            }
                            //magi.225: Whisper wrote the whole text as quoted drama dialogue (「…」) and is unsure: made up on TV
                            //sound; surer, the quotes go (they went into the translation)
                            if (!silent && "ja".equals(bareLanguage(data.languageCode)) && !UNDEFINED_TEXT.equals(text)) {
                                text = dequoted(text, outputProbability1);
                            }
                            //magi.298: more text than the speech heard could hold: made up (Whisper, one language)
                            if (!silent && !UNDEFINED_TEXT.equals(text)) {
                                int reads = PhraseSplit.partSpeechReads(data.data);
                                if (PhraseSplit.tooMuchText(text, reads)) {
                                    android.util.Log.i("result", "dropped: " + text.length() + " chars over " + reads + " speech reads (more than was said)");
                                    text = UNDEFINED_TEXT;
                                }
                            }
                            if (!silent && !UNDEFINED_TEXT.equals(text) && WhisperQuirks.endingAfterEmpty(data.parakeetEmpty, text)) {
                                android.util.Log.i("result", "dropped: Parakeet wrote nothing and Whisper wrote its silence ending (score " + outputProbability1 + ")");
                                text = UNDEFINED_TEXT;
                            }
                            if (!silent && !UNDEFINED_TEXT.equals(text) && WhisperQuirks.madeUpAfterEmpty(data.parakeetEmpty, outputProbability1)) {
                                android.util.Log.i("result", "dropped: Parakeet wrote nothing and Whisper unsure (score " + outputProbability1 + ")");
                                text = UNDEFINED_TEXT;
                            }
                            //a repeating output that is also unsure: made up on a low rumble (device log magi.74:
                            //「このタイレルは、スタッフのタイレルを使って」 score -1.20 on no speech; real speech scored -0.13..-0.41)
                            if (!silent && looped1 && outputProbability1 < LOGPROB_THRESHOLD && !UNDEFINED_TEXT.equals(text)) {
                                android.util.Log.i("result", "dropped: repeating and unsure (score " + outputProbability1 + ")");
                                text = UNDEFINED_TEXT;
                            }
                            java.util.List<Integer> content = completeOutput.size() > 3 ? completeOutput.subList(3, completeOutput.size()) : new java.util.ArrayList<>();
                            if (prompt != null && !silent && !UNDEFINED_TEXT.equals(text) && PromptContext.copiesPrompt(prompt, content)
                                    && !PromptContext.retryCopy(prompt, content, outputProbability1)) {
                                android.util.Log.i("result", "like the prompt but sure and new words: kept (score > " + PromptContext.KEEP_COPY_SCORE + ")");
                            }
                            //unsure with a prompt: a sentence made up from the prompt on TV sound (device magi.91 17:40:57:
                            //「お薬を入れてください。」 score -1.24 on no speech, after 「…お薬になります」): once more without it
                            //a short one needs more: device magi.137 13:26:20 「7のスタート」 score -0.93 (6 chars, 48 prompt tokens)
                            //on sound after the speech was translated as ७ को सुरुवात (real speech scored -0.13..-0.66)
                            //magi.212: a name said alone is a name hint, so in the prompt: not a copy (「ユマニチュード」 retried)
                            boolean nameAlone = PromptContext.nameOnly(text, hintNames(true));
                            boolean copyOfPrompt = PromptContext.retryCopy(prompt, content, outputProbability1) && !nameAlone;
                            if (nameAlone) android.util.Log.i("result", "a registered name alone: not taken for a copy of the prompt");
                            double unsureBelow = text.length() <= SHORT_PROMPTED_CHARS ? SHORT_PROMPTED_SCORE : LOGPROB_THRESHOLD;
                            boolean unsurePrompted = prompt != null && !silent && !UNDEFINED_TEXT.equals(text)
                                    && outputProbability1 < unsureBelow && !copyOfPrompt;
                            if (unsurePrompted) android.util.Log.i("result", "prompted and unsure (score " + outputProbability1 + " < " + unsureBelow + ", " + text.length() + " chars): transcribed again without the prompt");
                            //magi.197: a sure result like the prompt, while Gemini (no prompt) is still to be compared: not decoded
                            //again. Device 12-08 07:20:09: the same sentence said twice, the first pass 「…ベッドから…」 at
                            //-0.02 was taken for a copy and the second pass gave 「…ペットから…」 at -0.29, which was used.
                            //The arbiter weighs a copy itself (w-copy: like the previous part while Gemini is not)
                            boolean copyRetry = copyOfPrompt;
                            if (copyRetry && !unsurePrompted && data == compareData && compareGeminiJob != null && outputProbability1 >= COPY_KEEP_WITH_GEMINI) {
                                android.util.Log.i("result", "like the prompt but sure (score " + outputProbability1 + "): kept for the comparison with Gemini, not transcribed again");
                                copyRetry = false;
                                compareKeptCopy = true;   //desk check: dropped if Gemini then gives nothing to weigh it against
                            }
                            if (prompt != null && !silent && !UNDEFINED_TEXT.equals(text) && (unsurePrompted || copyRetry)) {
                                //the prompt written out again (on noise or silence): this part once more without it,
                                //unless it is likely silence anyway (no-speech above COPY_SILENCE_NO_SPEECH and unsure): then it
                                //is dropped without the second decode, which would only find nothing again
                                data.noPrompt = true;
                                data.promptedText = text;   //magi.233: the first pass, kept for the retry (WhisperQuirks.keepPrompted)
                                data.promptedScore = outputProbability1;
                                if (noSpeechProb1 > COPY_SILENCE_NO_SPEECH && outputProbability1 < LOGPROB_THRESHOLD) {
                                    android.util.Log.i("result", "the prompt was copied on likely silence (no speech " + noSpeechProb1 + "): dropped, not transcribed again");
                                    notifyResult(UNDEFINED_TEXT, data.languageCode, outputProbability1, true);
                                } else if (data.gen != generation.get()) {
                                    //stopped meanwhile (the screen left, the mode closed): its result is dropped anyway,
                                    //so it is not transcribed again (device log magi.62: 1.3 s of work after a cancel)
                                    android.util.Log.i("result", "the prompt was copied; stopped meanwhile: not transcribed again");
                                    notifyResult(UNDEFINED_TEXT, data.languageCode, outputProbability1, true);
                                } else {
                                    android.util.Log.i("result", "the prompt was copied: transcribed again without it");
                                    dataToRecognize.addFirst(data);
                                }
                            } else {
                                //magi.233 (device 12-10 09:51:07): a sentence said again was taken for a copy of the prompt (score
                                //-0.015), and the pass without it (-0.20, 「リュフト…今に中止の技法」) was used. When the retry hears
                                //the same words, worse, the first pass is kept; a retry that finds nothing still drops it
                                boolean restoredPrompted = false;
                                if (data.noPrompt && data.promptedText != null && !silent && !UNDEFINED_TEXT.equals(text)
                                        && WhisperQuirks.keepPrompted(data.promptedText, data.promptedScore, text, outputProbability1)) {
                                    android.util.Log.i("result", "the retry heard the same words, less sure (" + outputProbability1 + " < " + data.promptedScore + "): the first pass kept");
                                    text = data.promptedText;
                                    outputProbability1 = data.promptedScore;
                                    restoredPrompted = true;
                                }
                                //magi.198: a sound description alone (「(バクの音)」, 「(電車の音)」) is not carried into the next part's
                                //prompt: device 12-08 08:37:47 one came back in the next two parts as the prompt was copied
                                boolean soundOnly = text.trim().matches("[(（\\[［【][^)）\\]］】]*[)）\\]］】][。、]?");
                                boolean fragments = PromptContext.fragmentsOnly(text);   //magi.330
                                if (fragments && !silent && !UNDEFINED_TEXT.equals(text)) android.util.Log.i("result", "short pieces only: not the next prompt");
                                if (!silent && !UNDEFINED_TEXT.equals(text) && !execution1HitMaxLength && !looped1 && !soundOnly && !fragments) {
                                    //magi.233: the corrected text is the next part's context, not Whisper's misheard words.
                                    //Device 12-10 09:44-09:49 (Ken: 「前の誤認識に引きずられます」): 入出 for 入室 three
                                    //times in a row, 様相 for 様子 four times, イマニチュード twice, each carried by the prompt
                                    java.util.List<Integer> remembered = content;
                                    String fixedJa = "ja".equals(bareLanguage(data.languageCode)) ? JaCareAsrFix.fix(text) : text;
                                    if (fixedJa != null && (restoredPrompted || !fixedJa.equals(text)) && detokenizer != null) {
                                        int[] ids = detokenizer.encode(fixedJa);
                                        if (ids != null && ids.length > 0) {
                                            remembered = new java.util.ArrayList<>();
                                            for (int id : ids) remembered.add(id);
                                            android.util.Log.i("result", "the corrected text is the next prompt (" + ids.length + " tokens)");
                                        }
                                    }
                                    promptContext.remember(data.contextKey, bareLanguage(data.languageCode), remembered, outputProbability1);
                                    //the care-word fixed text: a misheard 「解除」 kept 介助 out of the next part's word hints
                                    //(NameHints.builtInWordsIn finds only the right spelling; desk review magi.144)
                                    if ("ja".equals(bareLanguage(data.languageCode))) rememberJa(JaCareAsrFix.fix(text));
                                } else if (execution1HitMaxLength || looped1) {
                                    //a failed part (Whisper resets its prompt after a fallback): its errors are not carried on
                                    promptContext.forget(data.contextKey);
                                }
                                if (prompt != null) android.util.Log.i("result", "prompted with " + prompt.length + " tokens (names and previous part)");
                                //magi.250 (device 12-11 09:38:16, rustling only): Parakeet wrote nothing and Whisper only a
                                //registered name (「ビクラム」, a default hint, from its prompt): not speech. A name really
                                //said alone Parakeet writes itself (it has the names as hotwords)
                                if (data.parakeetEmpty && !UNDEFINED_TEXT.equals(text) && PromptContext.nameOnly(text, hintNames(true))) {
                                    android.util.Log.i("result", "dropped: only a registered name after Parakeet wrote nothing");
                                    promptContext.forget(data.contextKey);
                                    text = UNDEFINED_TEXT;
                                }
                                if (!silent && !UNDEFINED_TEXT.equals(text) && data.audioName != null) lastKeptAudio = data.audioName;
                                notifyResult(text, data.languageCode, outputProbability1, true);
                            }
                        }

                    }else{
                        String firstText = UNDEFINED_TEXT;
                        if(!execution1HitMaxLength) {
                            int[] sequence1 = completeOutput.stream().mapToInt(i -> i).toArray();
                            firstText = detokenizer.decode(sequence1);
                        }

                        String secondText = UNDEFINED_TEXT;
                        if(!execution2HitMaxLength) {
                            int[] sequence2 = completeOutput2.stream().mapToInt(i -> i).toArray();
                            secondText = detokenizer.decode(sequence2);
                        }

                        dumpAudio(data);
                        android.util.Log.i("result", "result 1: " + nie.translator.rtranslator.tools.PrivacyLog.text(correctText(firstText)));
                        android.util.Log.i("result", "result 2: " + nie.translator.rtranslator.tools.PrivacyLog.text(correctText(secondText)));
                        android.util.Log.i("result", "score 1: " + outputProbability1);
                        android.util.Log.i("result", "score 2: " + outputProbability2);

                        if (data.neDual) {
                            //keep-best with lexicographic acceptance (hard = loop/foreign script, then score)
                            String constrained = correctText(firstText);
                            String free = correctText(secondText);
                            long hard1 = nepaliHardScore(constrained, execution1HitMaxLength);
                            long hard2 = nepaliHardScore(free, execution2HitMaxLength);
                            //Whisper's silence rule: no_speech > 0.6 and avg logprob < -1 -> hallucination on silence
                            //per row (a row's no_speech with the same row's logprob), silent only when both rows are
                            boolean silent = (noSpeechProb1 > NO_SPEECH_THRESHOLD && outputProbability1 < LOGPROB_THRESHOLD)
                                    && (noSpeechProb2 > NO_SPEECH_THRESHOLD && outputProbability2 < LOGPROB_THRESHOLD);
                            if (silent) {
                                android.util.Log.i("result", "ne keep-best: dropped as silence, no_speech=" + noSpeechProb1);
                                outputs.close();
                                emitNeResult(data, UNDEFINED_TEXT, outputProbability1);
                            } else {
                            boolean pickFree = hard2 < hard1 || (hard2 == hard1 && outputProbability2 > outputProbability1);
                            android.util.Log.i("result", "ne keep-best: constrained hard=" + hard1 + " free hard=" + hard2 + " -> " + (pickFree ? "free" : "constrained"));
                            outputs.close();
                            emitNeResult(data, pickFree ? free : constrained, pickFree ? outputProbability2 : outputProbability1);
                            }
                        } else {
                            String t1 = correctText(firstText), t2 = correctText(secondText);
                            if (prompt != null && (PromptContext.copiesPrompt(prompt, contentOf(completeOutput)) || PromptContext.copiesPrompt(prompt, contentOf(completeOutput2)))) {
                                //the names written out again (on noise or silence): once more without them
                                data.noPrompt = true;
                                if (data.gen != generation.get()) {
                                    //stopped meanwhile: not transcribed again (see the single-language case)
                                    android.util.Log.i("result", "the names were copied; stopped meanwhile: not transcribed again");
                                    notifyMultiResult(UNDEFINED_TEXT, data.languageCode, outputProbability1, UNDEFINED_TEXT, data.languageCode2, outputProbability2);
                                } else {
                                    android.util.Log.i("result", "the names were copied: transcribed again without them");
                                    forgetContextOnCopy();
                                    dataToRecognize.addFirst(data);
                                }
                            } else {
                            //Whisper's silence rule, as for Nepali: no_speech > 0.6 and avg logprob < -1 means the text is
                            //a hallucination on silence / noise (on the phone: 「ご視聴ありがとうございました」)
                            //judged per row: the max of one row's no_speech and the max of the other row's logprob mixed two
                            //different candidates and could drop real speech
                            boolean silent1 = noSpeechProb1 > NO_SPEECH_THRESHOLD && outputProbability1 < LOGPROB_THRESHOLD;
                            boolean silent2 = noSpeechProb2 > NO_SPEECH_THRESHOLD && outputProbability2 < LOGPROB_THRESHOLD;
                            if (silent1) {
                                android.util.Log.i("result", "row 1 dropped as silence, no_speech=" + noSpeechProb1);
                                t1 = UNDEFINED_TEXT;
                            }
                            if (silent2) {
                                android.util.Log.i("result", "row 2 dropped as silence, no_speech=" + noSpeechProb2);
                                t2 = UNDEFINED_TEXT;
                            }
                            //a noise read as a short Japanese word (おか, アクラル) is dropped here too, as in the one-language path
                            //(Nepali scores run lower: the rule is measured on Japanese only)
                            if ("ja".equals(bareLanguage(data.languageCode)) && PhraseSplit.isNoise(t1, outputProbability1)) t1 = UNDEFINED_TEXT;
                            if ("ja".equals(bareLanguage(data.languageCode2)) && PhraseSplit.isNoise(t2, outputProbability2)) t2 = UNDEFINED_TEXT;
                            //magi.225: a Japanese row all in 「」 quotes and unsure: made up (device 12-09 20:50-20:52, ja+vi on TV
                            //sound: 「アデキダー」 -1.83 and 「チュンキなあくん、ゆでなよ」 -1.22 translated); surer, without the quotes
                            if ("ja".equals(bareLanguage(data.languageCode))) t1 = dequoted(t1, outputProbability1);
                            if ("ja".equals(bareLanguage(data.languageCode2))) t2 = dequoted(t2, outputProbability2);
                            //a sound read as one syllable and unsure (device log magi.74, ja+vi: 「ạ」 -2.14, 「Ơn」 -1.65, 「ơ」 -2.21,
                            //each translated): dropped. Not for Nepali (its scores run lower)
                            if (!"ne".equals(bareLanguage(data.languageCode)) && isShortUnsure(t1, outputProbability1)) t1 = UNDEFINED_TEXT;
                            if (!"ne".equals(bareLanguage(data.languageCode2)) && isShortUnsure(t2, outputProbability2)) t2 = UNDEFINED_TEXT;
                            //a row written in another language's script (device log magi.74, vi row: 「สวน」 in Thai, translated
                            //as 「庭園です」) is not that language: dropped
                            if (isWrongScript(t1, bareLanguage(data.languageCode))) t1 = UNDEFINED_TEXT;
                            if (isWrongScript(t2, bareLanguage(data.languageCode2))) t2 = UNDEFINED_TEXT;
                            //magi.204: one row dropped, the other row not Japanese and not ahead of it: Whisper judged the
                            //speech the dropped row's language, the row left is its text under the wrong language (device
                            //12-08 18:36-18:38, ja+vi: Japanese row [(und)] at -1.34, a Vietnamese row at -1.73 translated as
                            //「もし銃が鳴ったら…」). Not translated; Gemini can still bring the Japanese back below
                            //magi.342 (device 12-04 19:37-19:38, ja+vi, children's voices and laughter): with the Japanese row
                            //dropped, the Vietnamese row was a word said over and over (「Mẹ, mẹ, mẹ, mẹ.」) or a short stock
                            //phrase (「Cảm ơn.」, 「Bây giờ,」) at -0.6..-0.8 and was translated. See viHallucination
                            if ("ja".equals(bareLanguage(data.languageCode)) && UNDEFINED_TEXT.equals(t1) && "vi".equals(bareLanguage(data.languageCode2))
                                    && viHallucination(t2, outputProbability2)) t2 = UNDEFINED_TEXT;
                            if ("ja".equals(bareLanguage(data.languageCode2)) && UNDEFINED_TEXT.equals(t2) && "vi".equals(bareLanguage(data.languageCode))
                                    && viHallucination(t1, outputProbability1)) t1 = UNDEFINED_TEXT;
                            boolean drop1 = UNDEFINED_TEXT.equals(t1), drop2 = UNDEFINED_TEXT.equals(t2);
                            if (drop1 != drop2) {
                                String leftCode = drop1 ? data.languageCode2 : data.languageCode;
                                double leftScore = drop1 ? outputProbability2 : outputProbability1, goneScore = drop1 ? outputProbability1 : outputProbability2;
                                if (!"ja".equals(bareLanguage(leftCode)) && goneScore >= leftScore) {
                                    android.util.Log.i("result", "row " + (drop1 ? 2 : 1) + " (" + bareLanguage(leftCode) + ", " + Math.round(leftScore * 100) / 100.0
                                            + ") not used: the dropped row scored higher (" + Math.round(goneScore * 100) / 100.0 + ")");
                                    if (drop1) t2 = UNDEFINED_TEXT; else t1 = UNDEFINED_TEXT;
                                }
                            }
                            boolean neFirst = "ne".equals(bareLanguage(data.languageCode)), neSecond = "ne".equals(bareLanguage(data.languageCode2));
                            boolean neWins = (neFirst && outputProbability1 >= outputProbability2) || (neSecond && outputProbability2 > outputProbability1);
                            //magi.211: a short part both rows read unsure (TV, chatter: device magi.172 08:35-08:45, 6-15 s each in
                            //ja+ne): dropped, not recognised again and not translated
                            if ((neFirst || neSecond) && PhraseSplit.dualNoise(data.data.length, Recorder.SAMPLE_RATE_CANDIDATES[0], outputProbability1, outputProbability2)) {
                                android.util.Log.i("result", "short and unsure in both languages: dropped (" + (data.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0]) + " ms, score " + outputProbability1 + "/" + outputProbability2 + ")");
                                t1 = UNDEFINED_TEXT;
                                t2 = UNDEFINED_TEXT;
                                neWins = false;
                            }
                            //magi.211: the base model's Nepali this unsure is noise: not recognised again (4-17 s, meaningless text);
                            //its row is dropped and the other row decides alone (the one-row rules)
                            if (neWins && PhraseSplit.neTooUnsure(neFirst ? outputProbability1 : outputProbability2)) {
                                android.util.Log.i("result", "ne row unsure (" + (neFirst ? outputProbability1 : outputProbability2) + " < " + PhraseSplit.NE_RETRANSCRIBE_MIN_SCORE + "): not re-transcribing, row dropped");
                                neWins = false;
                                if (neFirst) t1 = UNDEFINED_TEXT; else t2 = UNDEFINED_TEXT;
                            }
                            //magi.202: Nepali by a hair is not Nepali. Device 12-08 16:31:04: 「お、はい」 -1.114 against a Nepali row
                            //-1.106, sent to the Nepali model and translated as 「大丈夫です」. The other row, kept, decides; the base
                            //model's Nepali row is not used then (Hindi-like text on Japanese speech)
                            //magi.403 (setting countingFix): the Japanese row is counting only (「十八」「二十九」): Japanese, even when
                            //the Nepali row scored higher (device 12-19 06:52-06:55: counting translated as made-up Japanese)
                            if (neWins && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                                    .getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.COUNTING_FIX_KEY, false)) {
                                String jaText = "ja".equals(bareLanguage(data.languageCode)) ? t1 : "ja".equals(bareLanguage(data.languageCode2)) ? t2 : null;
                                if (jaText != null && nie.translator.rtranslator.jane.CountingNumbers.isCounting(jaText)) {
                                    android.util.Log.i("result", "Japanese row is counting only: Japanese, the Nepali row not used");
                                    if (neFirst) t1 = UNDEFINED_TEXT; else t2 = UNDEFINED_TEXT;
                                    neWins = false;
                                }
                            }
                            if (neWins) {
                                String other = neFirst ? t2 : t1;
                                double lead = neFirst ? outputProbability1 - outputProbability2 : outputProbability2 - outputProbability1;
                                double neScore = neFirst ? outputProbability1 : outputProbability2;
                                //magi.210: against a Japanese row, Nepali must be clearly ahead and itself sure. Device 12-09
                                //02:47:40 「佐藤さ」 ja -1.02 / ne -0.76 and 02:47:48 「(ト)イレに…」 ja -1.93 / ne -1.59: short Japanese
                                //parts sent to the Nepali model (6 s each, Nepali text for Japanese speech)
                                String otherCode = neFirst ? data.languageCode2 : data.languageCode;
                                boolean otherJa = "ja".equals(bareLanguage(otherCode)) && other != null && !UNDEFINED_TEXT.equals(other);
                                //magi.212: the larger lead only for a Japanese row with an anchor (a care word or a name).
                                //FLEURS desk check: whisper-small forced to ja on real Nepali gives fluent Japanese
                                //(「この動画はここまでです。」) and lost 10 of 15 clips to it at 0.4, 6 of 15 at 0.1
                                boolean anchoredJa = otherJa && AsrArbiter.anchored(other, hintNames(true));
                                double needLead = anchoredJa ? NE_MIN_LEAD_OVER_JA : NE_MIN_LEAD;
                                boolean unsureNe = otherJa && neScore < NE_MIN_SCORE_OVER_JA;
                                if (other != null && !UNDEFINED_TEXT.equals(other) && (lead < needLead || unsureNe)) {
                                    android.util.Log.i("result", "ne ahead by only " + Math.round(lead * 1000) / 1000.0 + " (< " + needLead + ")"
                                            + (unsureNe ? " or unsure (" + Math.round(neScore * 100) / 100.0 + " < " + NE_MIN_SCORE_OVER_JA + ")" : "") + ": the other language kept");
                                    neWins = false;
                                    if (neFirst) t1 = UNDEFINED_TEXT; else t2 = UNDEFINED_TEXT;
                                }
                            }
                            if (neWins && data.notNepali()) {
                                android.util.Log.i("result", "the Nepali model wrote nothing for this part: the Nepali row dropped");
                                neWins = false;
                                if (neFirst) t1 = UNDEFINED_TEXT; else t2 = UNDEFINED_TEXT;
                            }
                            //magi.175: both rows were dropped as silence: nothing to recognise again (device log magi.172: seq 97, 99,
                            //101, 118... each cost 4-17 s in the Nepali model and the meaningless text went on to translation)
                            if (silent1 && silent2 && neWins) {
                                android.util.Log.i("result", "both rows silence: not re-transcribing with the Nepali model (no_speech " + noSpeechProb1 + "/" + noSpeechProb2 + ", score " + outputProbability1 + "/" + outputProbability2 + ")");
                                neWins = false;
                            }
                            if (neWins && compareData == data) clearCompare();   //magi.202: Nepali: Gemini's Japanese is not wanted
                            if (neWins && ((ParakeetNe.enabled(global) && ensureParakeetNe()) || ensureNeModel())) {
                                // the base model decided "this is Nepali": transcribe again with the Nepali model and
                                // report the result in place of the base-model Nepali text (scores kept, so ne still wins)
                                DataContainer again = new DataContainer(data.data, data.beamSize, "ne", "ne");
                                again.neDual = true;
                                again.flowPart = data.flowPart;
                                again.nepaliFirst = data.nepaliFirst;   //heard already
                                again.reportAsMulti = true;
                                again.neFirst = neFirst;
                                again.neScore = neFirst ? outputProbability1 : outputProbability2;
                                again.otherCode = neFirst ? data.languageCode2 : data.languageCode;
                                again.otherText = neFirst ? t2 : t1;
                                again.otherScore = neFirst ? outputProbability2 : outputProbability1;
                                dataToRecognize.addFirst(again);
                                android.util.Log.i("result", "language detection chose ne: re-transcribing with the Nepali model");
                            } else {
                                double s1 = outputProbability1, s2 = outputProbability2;
                                //magi.202: not Nepali, and Gemini heard the part: Japanese is checked as in compare mode (AsrArbiter).
                                //A kept Japanese row is then the only row (the other language's row is Whisper's text under the
                                //wrong language); a Japanese row dropped (silence, noise) can come back as Gemini's text
                                if (!neWins && compareData == data && compareGeminiJob != null) {
                                    int jaRow = "ja".equals(bareLanguage(data.languageCode)) ? 1 : "ja".equals(bareLanguage(data.languageCode2)) ? 2 : 0;
                                    //desk check magi.202: ja+vi has no Nepali rule; a Vietnamese row ahead of the Japanese one is
                                    //Vietnamese speech, and Gemini's Japanese for it must not replace it
                                    String otherRow = jaRow == 1 ? t2 : t1;
                                    String otherCode = jaRow == 1 ? data.languageCode2 : data.languageCode;
                                    //magi.204: or the other row is unsure (device 12-08 18:35:43: 「スケロ」 -2.47 against a Vietnamese
                                    //-1.64, translated as 「もし銃が鳴ったら…」): Gemini's Japanese is weighed then
                                    double otherScore = jaRow == 1 ? s2 : s1;
                                    boolean jaAhead = jaRow != 0 && (otherRow == null || UNDEFINED_TEXT.equals(otherRow)
                                            || "ne".equals(bareLanguage(otherCode)) || (jaRow == 1 ? s1 >= s2 : s2 >= s1)
                                            || otherScore < OTHER_ROW_UNSURE);
                                    if (jaRow == 0 || !jaAhead) {
                                        clearCompare();
                                    } else if (!resolveCompareGemini()) {
                                        android.util.Log.i("asr_compare", "stopped meanwhile: the part is dropped");
                                        clearCompare();
                                        t1 = UNDEFINED_TEXT;
                                        t2 = UNDEFINED_TEXT;
                                    } else if (compareGemini == null) {
                                        clearCompare();
                                    } else {
                                        String[] t = {jaRow == 1 ? t1 : t2};
                                        double[] sc = {jaRow == 1 ? s1 : s2};
                                        arbitrate(t, sc, "ja", false);   //clears the comparison
                                        boolean kept = t[0] != null && !UNDEFINED_TEXT.equals(t[0]);
                                        if (jaRow == 1) { t1 = t[0]; s1 = sc[0]; if (kept) t2 = UNDEFINED_TEXT; }
                                        else { t2 = t[0]; s2 = sc[0]; if (kept) t1 = UNDEFINED_TEXT; }
                                        if (kept) android.util.Log.i("asr_compare", "two languages: Japanese kept, the other row not used");
                                    }
                                }
                                if ("vi".equals(bareLanguage(data.languageCode))) t1 = vietnameseRow(data, t1, s1, t2, s2);
                                else if ("vi".equals(bareLanguage(data.languageCode2))) t2 = vietnameseRow(data, t2, s2, t1, s1);
                                notifyMultiResult(t1, data.languageCode, s1, t2, data.languageCode2, s2);
                            }
                            }
                        }
                    }
                    //closing all results; also the decoder's last result and the input tensor made for a step that never
                    //ran (the loop ends after making it): they were left to the garbage collector, native memory and all,
                    //on every utterance
                    if (result != null) result.close();
                    if (inputIDsTensor != null) inputIDsTensor.close();
                    outputs.close();
                    outputInit.close();
                    initResult.close();

                    android.util.Log.i("performance", "SPEECH RECOGNITION DONE IN: " + (SystemClock.elapsedRealtime() - startTimeInMs) + "ms"
                            + " cpuSplit=" + (nie.translator.rtranslator.tools.CpuSplit.isOn() ? "on" : "off"));
                    //one machine-readable line per recognition (key=value, no text) for later speed/accuracy and A/B analysis
                    long asrMs = SystemClock.elapsedRealtime() - startTimeInMs;
                    long audioMs = data.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
                    android.util.Log.i("metrics", "asr seq=" + ASR_SEQ.incrementAndGet() + " lang=" + bareLanguage(data.languageCode)
                            + (data.languageCode2 != null ? "+" + bareLanguage(data.languageCode2) : "")
                            + " audio_ms=" + audioMs + " ms=" + asrMs + " rtf=" + (audioMs == 0 ? 0 : Math.round(asrMs * 100.0 / audioMs) / 100.0)
                            + " enc_frames=" + encFrames + " dec_steps=" + decoderSteps + " dec_ms=" + decoderMs
                            + " cpu_split=" + (nie.translator.rtranslator.tools.CpuSplit.isOn() ? "on" : "off"));

                } catch (Exception e) {
                    e.printStackTrace();
                    notifyError(new int[]{ErrorCodes.ERROR_EXECUTING_MODEL}, 0);
                } finally {
                    if (wBudget) nie.translator.rtranslator.tools.CpuSplit.recognitionEnds();
                }
            }
        }
        dualParakeet = null;   //magi.245: the part is answered (its rows were not Japanese, or already replaced)
        if (shadowData != null) runShadowParakeet();
        if (!dataToRecognize.isEmpty()){
            recognize();
        }else {
            recognizing = false;
            active = false;
        }
    }

    /** at most 2 letters or digits and a score under LOGPROB_THRESHOLD (logged when it drops) */
    /** magi.342: below this score a Vietnamese row of at most VI_SHORT_WORDS words is not taken, the Japanese row dropped */
    static final double VI_SHORT_MIN_SCORE = -0.5;
    static final int VI_SHORT_WORDS = 2;
    /** magi.343: a Vietnamese row of this many words or more with at most this share of different words goes round */
    static final int VI_ROUND_MIN_WORDS = 8, VI_ROUND_MAX_KINDS_PERCENT = 35;

    /**
     * magi.342: a Vietnamese row read on sound the Japanese row could not place: one word said 3+ times and nothing
     * else (「Mẹ, mẹ, mẹ.」), or at most VI_SHORT_WORDS words and unsure. Logged when it drops.
     */
    static boolean viHallucination(String text, double score) {
        if (text == null || UNDEFINED_TEXT.equals(text)) return false;
        String[] w = text.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+");
        java.util.List<String> words = new java.util.ArrayList<>();
        for (String x : w) if (!x.isEmpty()) words.add(x);
        if (words.isEmpty()) return false;
        int kinds = new java.util.HashSet<>(words).size();
        //one word over and over, or (desk check magi.343, device 19:37:25 「Tụi mẹ ta là tụi mẹ ta, mẹ ta là tụi mẹ ta.」
        //-0.79: 4 kinds in 13 words) a few words going round
        boolean repeated = (words.size() >= 3 && kinds == 1) || (words.size() >= VI_ROUND_MIN_WORDS && kinds * 100 <= words.size() * VI_ROUND_MAX_KINDS_PERCENT);
        boolean shortUnsure = words.size() <= VI_SHORT_WORDS && score < VI_SHORT_MIN_SCORE;
        if (!repeated && !shortUnsure) return false;
        android.util.Log.i("result", "vi row dropped with the Japanese row gone: " + (repeated ? kinds + " kinds of word in " + words.size() : words.size() + " words, score " + Math.round(score * 100) / 100.0));
        return true;
    }

    static boolean isShortUnsure(String text, double score) {
        if (text == null || UNDEFINED_TEXT.equals(text) || score >= LOGPROB_THRESHOLD) return false;
        long letters = text.codePoints().filter(Character::isLetterOrDigit).count();
        if (letters > 2) return false;
        android.util.Log.i("result", "dropped: short and unsure (" + letters + " letters, score " + score + ")");
        return true;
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

    // ===== MagiTranslator: Nepali decoding constraints =====
    private static final int EOS_TOKEN_ID = 50257;

    /**
     * A row whose output ends in a repeated pattern (DecodeLoop) is cut to one copy and ended as if the model had emitted
     * the end token; else the chosen token is returned unchanged. Content starts at index 3 (after the forced prefix).
     */
    private static int stopIfLooping(java.util.ArrayList<Integer> output, int chosen, int eos, int row) {
        int cut = DecodeLoop.repeatedTail(output, 3);
        if (cut == 0) return chosen;
        for (int i = 0; i < cut; i++) output.remove(output.size() - 1);
        output.add(eos);
        android.util.Log.i("result", "row " + row + ": repeating tail cut (" + cut + " tokens), decoding stopped");
        return eos;
    }
    private static final int START_OF_PREV_TOKEN_ID = 50361;
    private static final int NO_SPEECH_TOKEN_ID = 50362;
    private static final double NO_SPEECH_THRESHOLD = 0.6;
    /** a copied prompt with no-speech above this (and unsure) is silence: not decoded again without the prompt */
    private static final double COPY_SILENCE_NO_SPEECH = 0.45;
    /** magi.197: a prompt-like result at or above this score is not decoded again while Gemini is to be compared */
    static final double COPY_KEEP_WITH_GEMINI = -0.3;

    /** a prompted result this short is transcribed again without the prompt below this score (see unsurePrompted) */
    private static final int SHORT_PROMPTED_CHARS = 8;
    private static final double SHORT_PROMPTED_SCORE = -0.8;
    private static final double LOGPROB_THRESHOLD = -1.0;
    // " म नेपाली बोल्छु।" ("I speak Nepali") tokenized with the Whisper multilingual tokenizer.
    // Avoid phrases like "धन्यवाद" that Whisper hallucinates on silence.
    private static final int[] NE_PROMPT_IDS = {48449, 8485, 101, 21981, 3941, 103, 17937, 46758, 31881, 8485, 105, 33926, 46758, 27099, 3941, 249, 8703, 223, 8703, 97};

    /** below this average log-probability a one-language result is dropped (real speech scored above -1.9 on the device) */
    static final double MIN_SCORE = -2.0;
    /** magi.341: Parakeet's score from which its Japanese replaces the other language's row in a two-language part */
    static final double PARAKEET_SURE_OVER_OTHER = -0.3;

    static boolean hasKana(String t) {
        if (t == null) return false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= '\u3041' && c <= '\u30FA') return true;
        }
        return false;
    }
    private String nameHintKey;
    private int[] nameHintIds;
    /** the last accepted Japanese results: which built-in care / place words the prompt may hold (NameHints) */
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

    /** the tokens of the registered names (Settings) and of the built-in words said lately; null when none */
    @Nullable
    private synchronized int[] nameHintTokens() {
        String setting = NameHints.withDefaults(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getString(NameHints.KEY, ""));
        String recent = String.join("\n", recentJa);
        //magi.252: the dictionary terms Parakeet favours (AsrTerms) too, when said lately (Whisper and Parakeet unified)
        //magi.341 (device 12-04 19:36-19:37): not the context words. A misheard word (アイルジョイ, データ) became a
        //context word, Whisper's prompt spelled it, Whisper copied it on the next parts (5 times, each transcribed
        //again) and the copies counted it once more. The dictionary only; the context words stay with Parakeet
        java.util.List<String> terms = AsrTerms.dictionary();
        String key = setting + " | " + NameHints.builtInWordsIn(recent) + " | " + NameHints.termsIn(recent, terms);
        if (!key.equals(nameHintKey)) {
            String text = NameHints.promptText(setting, recent, terms);
            nameHintIds = text == null || detokenizer == null ? null : detokenizer.encode(text);
            nameHintKey = key;
        }
        return nameHintIds;
    }

    private static java.util.List<Integer> contentOf(java.util.List<Integer> output) {
        return output.size() > 3 ? output.subList(3, output.size()) : new java.util.ArrayList<>();
    }

    private static int[] buildPromptedPrefix(int[] basePrefix, int[] promptIds) {
        int[] out = new int[1 + promptIds.length + basePrefix.length];
        out[0] = START_OF_PREV_TOKEN_ID;
        System.arraycopy(promptIds, 0, out, 1, promptIds.length);
        System.arraycopy(basePrefix, 0, out, 1 + promptIds.length, basePrefix.length);
        return out;
    }
    private static final float NE_REPETITION_PENALTY = 1.2f;
    private static final int NE_NO_REPEAT_NGRAM = 3;
    @Nullable
    private boolean[] neAllowedTokens;

    private boolean[] getNeAllowedTokens() {
        if (neAllowedTokens == null) {
            try (java.io.InputStream in = global.getResources().openRawResource(R.raw.whisper_ne_allowed_tokens)) {
                byte[] bits = new byte[in.available()];
                int read = 0;
                while (read < bits.length) {
                    int r = in.read(bits, read, bits.length - read);
                    if (r < 0) break;
                    read += r;
                }
                boolean[] allowed = new boolean[bits.length * 8];
                for (int i = 0; i < allowed.length; i++) {
                    allowed[i] = (bits[i >> 3] & (1 << (i & 7))) != 0;
                }
                neAllowedTokens = allowed;
            } catch (Exception e) {
                e.printStackTrace();
                neAllowedTokens = new boolean[0];
            }
        }
        return neAllowedTokens;
    }

    /**
     * Whisper-small often drifts into Latin/Hindi-romanized text or loops on Nepali audio.
     * For Nepali we (1) allow only Devanagari / punctuation byte tokens, (2) suppress special tokens,
     * (3) apply a repetition penalty and (4) block repeated 3-grams.
     */
    /**
     * Returns the logits used only to pick the next token. The raw logits stay untouched for the
     * probability score, otherwise renormalising over the Devanagari subset would inflate the Nepali
     * score and break the two-language auto detection (e.g. ja vs ne).
     */
    /** first timestamp token (<|0.00|>) of the multilingual Whisper vocabulary */
    private static final int TIMESTAMP_BEGIN_TOKEN_ID = 50364;

    /**
     * The logits with the timestamp tokens ruled out when one of them would win: decoding runs with
     * <|notimestamps|>, yet the model still wrote <|0.00|> at the start (device magi.30: 「<|0.00|>明日は…」 shown and
     * translated). Unchanged (no copy) in the usual case.
     */
    static float[] withoutTimestamps(float[] raw) {
        if (raw.length <= TIMESTAMP_BEGIN_TOKEN_ID) return raw;
        int best = 0;
        for (int t = 1; t < raw.length; t++) if (raw[t] > raw[best]) best = t;
        if (best < TIMESTAMP_BEGIN_TOKEN_ID) return raw;
        float[] logits = raw.clone();
        java.util.Arrays.fill(logits, TIMESTAMP_BEGIN_TOKEN_ID, logits.length, Float.NEGATIVE_INFINITY);
        return logits;
    }

    @Nullable
    private byte[] neAllowedMask;

    /** the Nepali mask as one byte per token (WhisperDecoder) */
    private byte[] getNeAllowedMask() {
        if (neAllowedMask == null) {
            boolean[] allowed = getNeAllowedTokens();
            byte[] m = new byte[allowed.length];
            for (int i = 0; i < m.length; i++) m[i] = (byte) (allowed[i] ? 1 : 0);
            neAllowedMask = m;
        }
        return neAllowedMask;
    }

    /** constrainedLogits' choice as a WhisperDecoder mode */
    private int decodeMode(@Nullable String languageCode) {
        if (!"ne".equals(bareLanguage(languageCode))) return ai.onnxruntime.WhisperDecoder.MODE_NO_TIMESTAMPS;
        return getNeAllowedTokens().length == 0 ? ai.onnxruntime.WhisperDecoder.MODE_RAW : ai.onnxruntime.WhisperDecoder.MODE_NEPALI;
    }

    private float[] constrainedLogits(float[] raw, @Nullable String languageCode, ArrayList<Integer> generated) {
        if (!"ne".equals(bareLanguage(languageCode))) return withoutTimestamps(raw);
        boolean[] allowed = getNeAllowedTokens();
        if (allowed.length == 0) return raw;
        float[] logits = raw.clone();
        for (int t = 0; t < logits.length; t++) {
            boolean ok = ((t < allowed.length && allowed[t]) || t == EOS_TOKEN_ID) && t < TIMESTAMP_BEGIN_TOKEN_ID;
            if (!ok) logits[t] = Float.NEGATIVE_INFINITY;
        }
        int start = Math.min(3, generated.size());  // outputs of the 3 forced prefix steps are not content
        java.util.HashSet<Integer> seen = new java.util.HashSet<>();
        for (int k = start; k < generated.size(); k++) {
            int t = generated.get(k);
            if (t >= 0 && t < logits.length && t != EOS_TOKEN_ID && seen.add(t)) {
                logits[t] = logits[t] > 0 ? logits[t] / NE_REPETITION_PENALTY : logits[t] * NE_REPETITION_PENALTY;
            }
        }
        int n = NE_NO_REPEAT_NGRAM;
        int len = generated.size();
        if (len - start >= n - 1) {
            for (int k = start; k + n - 1 < len; k++) {
                boolean match = true;
                for (int m = 0; m < n - 1; m++) {
                    if (!generated.get(k + m).equals(generated.get(len - (n - 1) + m))) { match = false; break; }
                }
                if (match) {
                    int banned = generated.get(k + n - 1);
                    if (banned >= 0 && banned < logits.length && banned != EOS_TOKEN_ID) logits[banned] = Float.NEGATIVE_INFINITY;
                }
            }
        }
        //the best token that keeps the transcript whole UTF-8, as the native decode (whisper_decode.rs) picks it
        WhisperDetokenizer.TokenBytes tb = tokenBytes;
        if (tb != null) DecodeLoop.keepUtf8Whole(logits, tb.bytes, tb.ends, generated, start, EOS_TOKEN_ID);
        return logits;
    }

    /**
     * magi.299: the made-up checks found for Whisper (whisper_made_up.txt, magi.296; more text than the speech heard,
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
        emitNeResult(data, text, score, "whisper_ne");
    }

    private void emitNeResult(DataContainer data, String text, double score, String engine) {
        if (madeUpAnyEngine(engine.replace('_', ' '), text, data.data)) text = UNDEFINED_TEXT;   //magi.299
        answerEngine = engine;   //magi.414
        //not for a part stopped meanwhile: it is answered with nothing whatever was said
        nepaliUnheard = nothing(text) && data.gen == generation.get() && PhraseSplit.spoken(data.data);
        if (nepaliUnheard) android.util.Log.i("result", "Nepali speech, nothing recognised");
        try {
            reportNe(data, text, score);
        } finally {
            nepaliUnheard = false;
        }
    }

    private volatile boolean nepaliUnheard = false;

    /** inside a result callback: somebody spoke Nepali and nothing was recognised (not for noise, singing or a stopped part) */
    public boolean isNepaliUnheard() { return nepaliUnheard; }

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

    /** magi.202: how far the Nepali row must be ahead of the other language's kept row (average log probability) */
    static final double NE_MIN_LEAD = 0.1;
    /** magi.212: Gemini's wait after Whisper heard nothing in the part */
    static final long NOTHING_GEMINI_WAIT_MS = 2000;

    /** magi.212: the registered names (with the defaults) and, if asked, the built-in ones */
    private java.util.List<String> hintNames(boolean builtIn) {
        java.util.List<String> names = new java.util.ArrayList<>();
        try {
            for (String e : NameHints.entries(NameHints.withDefaults(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getString(NameHints.KEY, "")))) names.add(NameHints.name(e));
        } catch (RuntimeException ignored) { }
        if (builtIn) for (String[] n : NameHints.builtInNames()) { names.add(n[0]); names.add(n[1]); }
        return names;
    }
    /** magi.210: the lead Nepali needs over a Japanese row (short Japanese parts lost to Nepali by 0.27 and 0.34) */
    static final double NE_MIN_LEAD_OVER_JA = 0.4;
    /** magi.210: below this the Nepali row does not win over a Japanese row at all */
    static final double NE_MIN_SCORE_OVER_JA = -1.2;
    /** magi.204: a non-Japanese row this unsure (average log probability) does not keep Gemini's Japanese out */
    static final double OTHER_ROW_UNSURE = -1.3;
    /** magi.202: setting key of {@link #dualCut} */
    public static final String DUAL_CUT_KEY = "dualCutInput";

    /** magi.202: a ja+ne part encoded over its spoken length (setting dualCutInput, the Nepali Whisper installed) */
    private boolean dualCut(DataContainer d) {
        if (d.neDual || d.languageCode2 == null) return false;
        boolean ne = "ne".equals(bareLanguage(d.languageCode)) || "ne".equals(bareLanguage(d.languageCode2));
        if (!ne || !androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(DUAL_CUT_KEY, false)) return false;
        if (neDecoderSession != null || ParakeetNe.enabled(global)) return true;
        String dir = global.getFilesDir().getPath() + "/Whisper_ne/";
        if (new java.io.File(dir, nie.translator.rtranslator.downloader.Downloader.UNPACKING).exists()) return false;
        for (String n : new String[]{"Whisper_encoder.onnx", "Whisper_cache_initializer.onnx", "Whisper_decoder.onnx"}) {
            if (!new java.io.File(dir + n).exists()) return false;
        }
        return true;
    }

    /** Lazily loads the Nepali Whisper (files/Whisper_ne/). Returns false (base model is used) when absent or broken. */
    // ===== magi.240: Parakeet ja =====
    @Nullable
    private ParakeetJa parakeet;
    private boolean parakeetTried = false;
    /** when Parakeet last recognised (or was loaded): released after PARAKEET_IDLE_MS without use */
    private long parakeetUsedAt = 0;
    private static final long PARAKEET_IDLE_MS = 10 * 60_000L;
    /** set while Parakeet's result goes through notifyResult (arbitrate reads it) */
    private boolean compareFromParakeet = false;

    /** loads Parakeet once (on the recognizer thread); false when it cannot be used (Whisper then recognises) */
    private boolean ensureParakeet() {
        if (parakeet != null) return true;
        if (parakeetTried) return false;
        parakeetTried = true;
        if (!nie.translator.rtranslator.tools.MemoryGuard.hasRoomFor(global,
                nie.translator.rtranslator.tools.MemoryGuard.sizeOf(ParakeetJa.dir(global)))) {
            parakeetTried = false;   //try again later
            android.util.Log.w("parakeet_ja", "not enough free memory: Whisper used");
            return false;
        }
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        parakeet = ParakeetJa.load(global, onnxEnv);
        memory.done("Parakeet ja " + (parakeet == null ? "not loaded" : "loaded"));
        parakeetUsedAt = SystemClock.elapsedRealtime();
        return parakeet != null;
    }

    private void closeParakeet(String why) {
        if (parakeet == null) return;
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        parakeet.close();
        parakeet = null;
        parakeetTried = false;   //loaded again by the next Japanese part that uses it
        android.util.Log.i("parakeet_ja", why + ": released");
        memory.done("Parakeet ja released");
    }

    // magi.240 compare mode: the part Whisper recognises, Parakeet after it
    @Nullable
    private DataContainer shadowData;
    @Nullable
    private String shadowWhisper;
    private long shadowStart, shadowWhisperMs;

    /** compare mode: Parakeet on the part Whisper just recognised (its result already out, so nothing waits on this
     *  part; the next part waits this long). One line: asr_model_diff, the two texts and their difference */
    private void runShadowParakeet() {
        DataContainer d = shadowData;
        String w = shadowWhisper;
        long wMs = shadowWhisperMs;
        shadowData = null;
        shadowWhisper = null;
        if (d == null || w == null || parakeet == null || d.gen != generation.get()) return;
        parakeet.setNames(ParakeetJa.nameBoost(global) ? parakeetNames() : java.util.Collections.emptyList(),
                ParakeetJa.nameBoost(global) ? AsrTerms.get() : java.util.Collections.<String>emptyList());
        long t0 = SystemClock.elapsedRealtime();
        parakeetUsedAt = t0;
        ParakeetJa.Result r = parakeet.transcribeTail(d.data, ParakeetJa.tailPad(global), ParakeetJa.validLength(global));
        long pMs = SystemClock.elapsedRealtime() - t0;
        if (r == null) { android.util.Log.w("asr_model_diff", "parakeet failed"); return; }
        String wt = UNDEFINED_TEXT.equals(w) ? "" : w;
        String pt = r.text.isEmpty() ? "" : careFixed(r.text, d.languageCode);
        long audioMs = d.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
        android.util.Log.i("asr_model_diff", "audio_ms=" + audioMs + " whisper_ms=" + wMs + " parakeet_ms=" + pMs
                + " diff=" + ParakeetJa.difference(wt, pt) + (wt.equals(pt) ? " same" : "")
                + " p_score=" + Math.round(r.score * 100) / 100.0 + ctcSure(r)
                + " | whisper: " + nie.translator.rtranslator.tools.PrivacyLog.text(wt.isEmpty() ? "(none)" : wt)
                + " / parakeet: " + nie.translator.rtranslator.tools.PrivacyLog.text(pt.isEmpty() ? "(none)" : pt));
    }

    /** the names in Settings (with the built-in ones, as the comparison with Gemini uses them) */
    private java.util.List<String> parakeetNames() {
        java.util.List<String> names = new java.util.ArrayList<>();
        for (String e : NameHints.entries(NameHints.withDefaults(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getString(NameHints.KEY, ""))))
            names.add(NameHints.name(e));
        return names;
    }

    /** recognises a Japanese part with Parakeet and reports it as Whisper's result would be; false on an error */
    private boolean recognizeWithParakeet(DataContainer data) {
        return recognizeWithParakeetNow(data);
    }

    /** for the log, a number only: how sure the CTC head was for each piece (ParakeetJa.Result.ctcSure) */
    private static String ctcSure(ParakeetJa.Result r) {
        return " ctc_sure=" + (Double.isNaN(r.ctcSure) ? "?" : String.valueOf(Math.round(r.ctcSure * 100) / 100.0));
    }

    /** setting asrDoubt: a Japanese text about to be shown that is probably misheard gets a line under it (AsrDoubt) */
    private void weighDoubt(ParakeetJa.Result r) {
        if (!androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(AsrDoubt.KEY, false)) {
            AsrDoubt.clear();
            return;
        }
        boolean doubtful = AsrDoubt.doubtful(r.text, r.score, r.ctcSure);
        AsrDoubt.record(r.text, doubtful);
        android.util.Log.i("asr_doubt", "p_score=" + Math.round(r.score * 100) / 100.0 + ctcSure(r)
                + " letters=" + letters(r.text) + " doubtful=" + doubtful);
    }

    private boolean recognizeWithParakeetNow(DataContainer data) {
        //a translation generating on the same cores: waited for, as Whisper does (magi.224); magi.264: not when parallel
        final boolean overlap = nie.translator.rtranslator.plamo.PlamoEngine.generating;
        if (overlap && ParakeetJa.parallel(global)) android.util.Log.i("queue", "recognition beside the translation generating (parallel)");
        if (overlap && !ParakeetJa.parallel(global)) {
            active = false;
            long w0 = SystemClock.elapsedRealtime();
            while (nie.translator.rtranslator.plamo.PlamoEngine.generating && SystemClock.elapsedRealtime() - w0 < TRANSLATION_WAIT_MS
                    && data.gen == generation.get()) {
                try { Thread.sleep(20); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
            active = true;
            android.util.Log.i("queue", "recognition waited " + (SystemClock.elapsedRealtime() - w0) + " ms for the translation generating");
        }
        long t0 = SystemClock.elapsedRealtime();
        //conversation mode: heard already while the recorder waited, and nobody spoke after it
        long token = PhraseSplit.speculationToken(data.data);
        ParakeetJa.Result ahead = aheadResult;
        aheadResult = null;
        ParakeetJa.Result r;
        if (ahead != null && token != 0 && token == aheadToken && aheadGen == data.gen) {
            r = ahead;
            android.util.Log.i("speculate", PhraseSplit.isMidToken(token) ? "mid-speech: the text heard is used; " + PhraseSplit.countMid(2, token, 0, 0) : "conversation: the text heard ahead is used; " + PhraseSplit.countAhead(1));
        } else {
            if (PhraseSplit.isMidToken(token)) android.util.Log.i("speculate", "mid-speech: heard again; " + PhraseSplit.countMid(3, token, 0, 0));
            else if (ahead != null) android.util.Log.i("speculate", "conversation: heard again; " + PhraseSplit.countAhead(2));
            r = transcribeJapanesePart(data.data);
        }
        if (r == null) return false;   //logged: Whisper recognises this part
        //magi.365 (setting parakeetCtcCheck): the CTC head's opinion. A second sentence the transducer stopped before is
        //added from it; numbers that differ between the two heads are logged (the text keeps the transducer's).
        //When the transducer wrote nothing, a CTC text long enough is the result (CtcCheck.whole); a shorter one goes the
        //noise / Whisper way below as before
        if (r.ctcText != null) {
            //magi.428 (setting ctcOneCharTail): a sentence-final kana (よ ね た す か な の) the CTC text ends with is taken too
            boolean oneChar = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(CtcCheck.ONE_CHAR_KEY, false);
            String add = r.text.isEmpty() ? null : CtcCheck.tailToAdd(r.text, r.ctcTail, r.ctcText, oneChar);
            if (add != null && r.tailAgain != null) add = CtcCheck.heardAgain(r.text, r.tailAgain);   //the transducer's own words for the tail
            boolean numbers = CtcCheck.numbersDiffer(r.text, r.ctcText, r.ctcTail);
            android.util.Log.i("asr_ctc", "tail=" + (add == null ? "none" : add.length() + " chars added")
                    + (r.tailAgain == null ? "" : " heard again: " + nie.translator.rtranslator.tools.PrivacyLog.text(r.tailAgain.isEmpty() ? "(none)" : r.tailAgain))
                    + (numbers ? " numbers differ "
                    + CtcCheck.numbers(r.text) + " / ctc " + CtcCheck.numbers(r.ctcText) : "")
                    + " | tdt: " + nie.translator.rtranslator.tools.PrivacyLog.text(r.text.isEmpty() ? "(none)" : r.text)
                    + " / ctc: " + nie.translator.rtranslator.tools.PrivacyLog.text(r.ctcText.isEmpty() ? "(none)" : r.ctcText));
            if (add != null) r = r.withText(CtcCheck.withTail(r.text, add));
            String whole = CtcCheck.whole(r.text, r.ctcText);
            if (whole != null) {
                android.util.Log.i("asr_ctc", "the transducer wrote nothing: the CTC head's text used (" + whole.length() + " chars), Whisper not run");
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
        //magi.293: the padded / unpadded comparison (parakeet_tail, magi.259-290) removed: the padding was measured, the
        //second encoder run only cost CPU
        //magi.246 (Ken 12-11: quiet Japanese not recognised): the model leaves quiet speech out (trained to give nothing
        //for noise); nothing written, or too unsure: Whisper recognises the part as before Parakeet
        //magi.263 (device 12-11 16:48:43 / 16:48:52): Parakeet wrote nothing for a part with no voiced sound (rustling,
        //breath): Whisper then made up 「パスパスインフレーティング」 and Gemini 「綺麗すぎ。感謝ベールバック。」, both translated.
        //Quiet speech (magi.246) still has voiced frames (vowels) and goes on to Whisper as before
        if (r.text.isEmpty()) {
            double voicing = Voicing.periodicity(data.data, Recorder.SAMPLE_RATE_CANDIDATES[0]);
            if (voicing < Voicing.VOICED) {
                android.util.Log.i("parakeet_ja", "nothing written and no voiced sound (max voicing " + Math.round(voicing * 100) / 100.0
                        + "): not recognised, Whisper not run");
                if (data.gemini != null) { data.gemini.cancel(true); data.gemini = null; }
                notifyResult(UNDEFINED_TEXT, data.languageCode, 0, true);
                return true;
            }
        }
        if (madeUpAnyEngine("parakeet", r.text, data.data)) {   //magi.299: the made-up checks, as for Whisper
            if (data.gemini != null) { data.gemini.cancel(true); data.gemini = null; }
            notifyResult(UNDEFINED_TEXT, data.languageCode, 0, true);
            return true;
        }
        if (r.text.isEmpty()) {
            double[] pv = PhraseSplit.partVoicing(data.data);
            if (pv != null && PhraseSplit.skipWhisperAfterEmpty((int) pv[0], pv[1], PhraseSplit.partSpeechReads(data.data))) {
                android.util.Log.i("parakeet_ja", "nothing written, voiced reads " + (int) pv[0] + ", max voicing "
                        + Math.round(pv[1] * 100) / 100.0 + ": noise, Whisper not run");
                if (data.gemini != null) { data.gemini.cancel(true); data.gemini = null; }
                notifyResult(UNDEFINED_TEXT, data.languageCode, 0, true);
                return true;
            }
        }
        if (r.text.isEmpty() || r.score < MIN_SCORE) {
            data.parakeetEmpty = r.text.isEmpty();   //magi.250
            //magi.428 (music, log only): the part's voicing beside the empty result, to tell singing from quiet speech
            String sound = "";
            if (r.text.isEmpty()) {
                double[] pv = PhraseSplit.partVoicing(data.data);
                sound = " (voiced reads " + (pv == null ? "-" : String.valueOf((int) pv[0])) + ", max voicing "
                        + (pv == null ? "-" : String.valueOf(Math.round(pv[1] * 100) / 100.0)) + ", speech reads "
                        + PhraseSplit.partSpeechReads(data.data) + ", part " + data.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0] + " ms)";
            }
            android.util.Log.i("parakeet_ja", (r.text.isEmpty() ? "nothing written" : "unsure (" + r.score + ")")
                    + " in " + (SystemClock.elapsedRealtime() - t0) + " ms" + sound + ": Whisper recognises the part");
            //magi.378 (desk check of the A/B): the parts Parakeet is unsure of are compared too (kept=0); only the sure
            //ones were, so Gemini was never measured on the hard parts
            AbCompare.asr(global, data.data, r.text, SystemClock.elapsedRealtime() - t0, false);
            return false;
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
        if (!UNDEFINED_TEXT.equals(text) && r.score < MIN_SCORE) {
            android.util.Log.i("result", "dropped: too unsure (score " + r.score + " < " + MIN_SCORE + ")");
            text = UNDEFINED_TEXT;
        }
        if (!UNDEFINED_TEXT.equals(text)) {
            rememberJa(JaCareAsrFix.fix(text));   //word hints for a later part Whisper recognises
            if (data.audioName != null) lastKeptAudio = data.audioName;
        }
        compareFromParakeet = true;   //for the comparison with Gemini (no prompt: not judged as copying the previous part)
        try {
            answerEngine = "parakeet";   //magi.414
            notifyResult(text, data.languageCode, r.score, true);
        } finally {
            compareFromParakeet = false;
        }
        return true;
    }

    // ===== the Nepali model of Parakeet's form (ParakeetNe) =====
    @Nullable
    private ParakeetJa parakeetNe;
    private boolean parakeetNeTried = false;
    private long parakeetNeRetryAt = 0;   //magi.435: > 0 after a failed load; ensureParakeetNe() tries again from then (as neModelRetryAt)
    private long parakeetNeUsedAt = 0;

    /** loads it once (on the recognizer thread); false when it cannot be used (the Nepali Whisper then recognises) */
    private boolean ensureParakeetNe() {
        if (parakeetNe != null) return true;
        //magi.435: a failed load (memory, not downloaded yet, a later download) is tried again after a delay, not only after a restart
        if (parakeetNeTried && parakeetNeRetryAt > 0 && System.currentTimeMillis() >= parakeetNeRetryAt) { parakeetNeTried = false; parakeetNeRetryAt = 0; }
        if (parakeetNeTried) return false;
        if (!nie.translator.rtranslator.tools.MemoryGuard.hasRoomFor(global,
                nie.translator.rtranslator.tools.MemoryGuard.sizeOf(ParakeetNe.dir(global)))) {
            android.util.Log.w(ParakeetNe.TAG, "not enough free memory: Whisper used");
            return false;   //tried again at the next part
        }
        parakeetNeTried = true;
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        parakeetNe = ParakeetNe.load(global, onnxEnv);
        memory.done("Parakeet ne " + (parakeetNe == null ? "not loaded" : "loaded"));
        parakeetNeUsedAt = SystemClock.elapsedRealtime();
        if (parakeetNe == null) parakeetNeRetryAt = System.currentTimeMillis() + 5 * 60_000L;   //magi.435
        return parakeetNe != null;
    }

    private void closeParakeetNe(String why) {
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
     * (ParakeetNe.ASK_BELOW; a short part: PhraseSplit.askNepaliWhenShort), before the built-in Whisper compares its two rows.
     * It is trained to write nothing for Japanese speech and noise, so what it writes is Nepali speech and is the result; when
     * it writes nothing the part is not Nepali: the Japanese text is taken as before, or Whisper's Japanese row decides alone
     * (notNepali). When its text scores below takeFrom all goes on as before. Only beside Japanese: what it writes for speech
     * in a third language is not known.
     * startMs above 0: only so much of the start is heard, and the rest when something is written for it
     * (PhraseSplit.askNepaliAtStart, KNOWN_START_MS).
     * @return whether the part is answered
     */
    private boolean nepaliFirstInDual(DataContainer d, double takeFrom, int startMs) {
        if (d.nepaliFirst != null || d.neDual || d.languageCode2 == null || d.gen != generation.get()) return false;
        String one = bareLanguage(d.languageCode), two = bareLanguage(d.languageCode2);
        boolean first = "ne".equals(one) && "ja".equals(two);
        if (!first && !("ja".equals(one) && "ne".equals(two)) || !ParakeetNe.firstInDual(global) || !ensureParakeetNe()) return false;
        if (startMs > 0 && d.nepaliEarly == null) {
            ParakeetJa.Result start = hearNepali(java.util.Arrays.copyOf(d.data, startMs * (Recorder.SAMPLE_RATE_CANDIDATES[0] / 1000)));
            if (start != null && start.text.isEmpty()) {
                android.util.Log.i(ParakeetNe.TAG, "first (two languages): nothing in the first " + startMs + " ms of a long Japanese part: not Nepali");
                return false;
            }
        }
        ParakeetJa.Result r = d.nepaliEarly != null ? d.nepaliEarly : hearNepali(d.data);
        if (r == null) return false;
        d.nepaliFirst = r;
        if (r.text.isEmpty()) return false;
        if (r.score < takeFrom) {
            android.util.Log.i(ParakeetNe.TAG, "first (two languages): unsure, not taken at once");
            return false;
        }
        android.util.Log.i(ParakeetNe.TAG, "first (two languages): Nepali taken, Whisper not run");
        if (compareData == d) clearCompare();   //Gemini's Japanese of the part is not wanted
        dualParakeet = null;
        d.reportAsMulti = true;
        d.neFirst = first;
        d.neScore = r.score;
        d.otherCode = first ? d.languageCode2 : d.languageCode;
        d.otherScore = r.score - 1;   //the row left out
        reportNepali(d, r);
        return true;
    }

    /** recognises a Nepali part and reports it as the Nepali Whisper's result would be; false on an error (Whisper then).
     *  Nothing written is an answer too: the model is trained to write nothing for noise and Japanese speech, and the
     *  Nepali Whisper writes made-up text there */
    private boolean recognizeNepali(DataContainer data) {
        ParakeetJa.Result r = data.nepaliFirst != null ? data.nepaliFirst : hearNepali(data.data);
        if (r != null) reportNepali(data, r);
        return r != null;
    }

    private void reportNepali(DataContainer data, ParakeetJa.Result r) {
        dumpAudio(data);
        //stopped meanwhile: still answered, with nothing
        emitNeResult(data, r.text.isEmpty() || data.gen != generation.get() ? UNDEFINED_TEXT : r.text, r.score, "parakeet_ne");
    }

    /** what the Nepali model writes for the part, null on an error */
    @Nullable
    private ParakeetJa.Result hearNepali(float[] data) {
        long t0 = SystemClock.elapsedRealtime();
        parakeetNeUsedAt = t0;
        ParakeetJa.setCtcCheck(false);   //one switch for both models; the check is made for Japanese
        boolean budget = nie.translator.rtranslator.tools.CpuSplit.budget();
        if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionStarts(nie.translator.rtranslator.plamo.PlamoEngine.generating);
        ParakeetJa.Result r;
        try {
            r = parakeetNe.transcribeTail(data, ParakeetJa.tailPad(global), ParakeetJa.validLength(global));
        } finally {
            if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionEnds();
            //magi.435: the switch is static and shared; Japanese paths that do not set it again ran without the check after one Nepali part
            ParakeetJa.setCtcCheck(ParakeetJa.ctcCheck(global));
        }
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

    /** loads it (on the recognizer thread); false when it cannot be used (the built-in Whisper then recognises) */
    private boolean ensureVietAsr() {
        if (vietAsr != null) return true;
        if (SystemClock.elapsedRealtime() < vietAsrRetryAt) return false;
        if (!nie.translator.rtranslator.tools.MemoryGuard.hasRoomFor(global,
                nie.translator.rtranslator.tools.MemoryGuard.sizeOf(VietAsr.dir(global)))) {
            android.util.Log.w(VietAsr.TAG, "not enough free memory: Whisper used");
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

    /** recognises a Vietnamese part and reports it; false on an error (Whisper then). Nothing written is an answer too:
     *  Whisper wrote something made up for 78 of 200 sounds without a voice (ColabMagi asr/vi_compare.py) */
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
        notifyResult(text, data.languageCode, r.score, true);
        return true;
    }

    /**
     * Setting vietAsrFirstDual: VietASR hears a Japanese and Vietnamese part the Japanese model is not sure of, before the
     * built-in Whisper compares its two rows. It writes Vietnamese for Japanese speech too, but few words or unsure ones:
     * at least VietAsr.TAKE_WORDS words scored VietAsr.TAKE_FROM or more are Vietnamese speech, and the result. Otherwise all
     * goes on as before, and the text is used if Whisper says Vietnamese; when it writes nothing and the Japanese model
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
        VietAsr.Result r = d.vietnameseEarly != null ? d.vietnameseEarly : hearVietnamese(d);
        if (r == null) return false;
        d.vietnameseFirst = r;
        if (r.text.isEmpty()) return false;
        boolean enough = sure ? r.clear(VietAsr.TAKE_OVER_SURE) : sounds || r.clear(VietAsr.TAKE_FROM);
        if (!enough || madeUpAnyEngine("vietasr", r.text, d.data)) {
            android.util.Log.i(VietAsr.TAG, "first (two languages): unsure, not taken at once");
            return false;
        }
        android.util.Log.i(VietAsr.TAG, "first (two languages): Vietnamese taken" + (sounds ? " by its sound" : "") + ", Whisper not run");
        if (compareData == d) clearCompare();   //Gemini's Japanese of the part is not wanted
        dualParakeet = null;
        dumpAudio(d);
        answerEngine = "vietasr";
        String text = d.gen != generation.get() ? UNDEFINED_TEXT : r.text;   //stopped meanwhile: still answered, with nothing
        if (first) notifyMultiResult(text, d.languageCode, r.score, UNDEFINED_TEXT, d.languageCode2, r.score - 1);
        else notifyMultiResult(UNDEFINED_TEXT, d.languageCode, r.score - 1, text, d.languageCode2, r.score);
        return true;
    }

    /**
     * The Vietnamese row of a two-language part: when Whisper's scores give the part to it, VietASR's text of the same
     * audio takes its place (the score, which decides the language, stays Whisper's), or nothing when VietASR is very unsure
     * (VietAsr.ROW_FROM). Otherwise, or when the model is not there or fails, the row stays as it is.
     */
    private String vietnameseRow(DataContainer data, String text, double score, String otherText, double otherScore) {
        if (nothing(text) || (!nothing(otherText) && otherScore >= score) || data.gen != generation.get()
                || !VietAsr.enabled(global)) return text;
        VietAsr.Result r = data.vietnameseFirst;   //heard already
        if (r == null && ensureVietAsr()) r = hearVietnamese(data);
        if (r == null) return text;
        answerEngine = "whisper+vietasr";
        return r.text.isEmpty() || r.score < VietAsr.ROW_FROM || madeUpAnyEngine("vietasr", r.text, data.data) ? UNDEFINED_TEXT : r.text;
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

    private boolean ensureNeModel() {
        if (neDecoderSession != null) return true;
        if (neModelTried && neModelRetryAt > 0 && System.currentTimeMillis() >= neModelRetryAt) { neModelTried = false; neModelRetryAt = 0; }
        if (neModelTried) return false;
        neModelTried = true;
        if (!nie.translator.rtranslator.tools.MemoryGuard.hasRoomFor(global,
                nie.translator.rtranslator.tools.MemoryGuard.sizeOf(new java.io.File(global.getFilesDir().getPath() + "/Whisper_ne/")))) {
            neModelTried = false;   //try again later, the base model is used meanwhile
            android.util.Log.w("recognizer", "not enough free memory for the Nepali Whisper, using the base model");
            return false;
        }
        String dir = global.getFilesDir().getPath() + "/Whisper_ne/";
        //no batch cache initializer: with this model every utterance decodes one row (batchSize stays 1 below), so that
        //session was loaded and never run (memory and load time only)
        //an unpack in progress or stopped half way (Whisper_ne_v3.zip over v2): the folder holds two models' files
        if (new java.io.File(dir, nie.translator.rtranslator.downloader.Downloader.UNPACKING).exists()) {
            neModelTried = false;   //look again next time: the finished unpack is used then
            android.util.Log.w("recognizer", "Nepali Whisper still unpacking: base model used");
            return false;
        }
        String[] names = {"Whisper_encoder.onnx", "Whisper_cache_initializer.onnx", "Whisper_decoder.onnx"};
        for (String n : names) {
            if (!new java.io.File(dir + n).exists()) {
                neModelTried = false;   //not installed (yet): look again next time, a later download is then used
                return false;
            }
        }
        OrtSession e = null, c = null, d = null;
        try (OrtSession.SessionOptions enc = new OrtSession.SessionOptions();
             OrtSession.SessionOptions other = new OrtSession.SessionOptions()) {   //options are copied into the sessions
            nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.configureSessionOptions(enc);   //the app-wide shared CPU pool (OrtRuntimeConfig)
            nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.configureSessionOptions(other);
            //the same memory setting as the base encoder (initializeEncoderSession): reduced RAM = no arena, no pattern
            boolean fast = !global.isWhisperReducedRam();
            enc.setCPUArenaAllocator(fast);
            enc.setMemoryPatternOptimization(fast);
            enc.setSymbolicDimensionValue("batch_size", 1);
            enc.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT);
            other.setCPUArenaAllocator(false);
            other.setMemoryPatternOptimization(false);
            other.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT);
            e = onnxEnv.createSession(dir + names[0], enc);
            c = onnxEnv.createSession(dir + names[1], other);
            d = onnxEnv.createSession(dir + names[2], other);
            neEncoderSession = e; neCacheInitSession = c; neDecoderSession = d;
            //an export with a dynamic frame axis (tools/whisper_ne, 2026-12-05) can encode the spoken part only;
            //an older one is fixed at 3000 frames and keeps the full input
            neEncoderAnyLength = anyLength(dir);
            android.util.Log.i("recognizer", "Nepali Whisper loaded" + (neEncoderAnyLength ? " (any length: the spoken part only)" : " (30 s input)"));
            return true;
        } catch (Exception ex) {
            ex.printStackTrace();
            //out of memory is temporary: try again in 5 minutes. A broken file stays on the base model (no retry loop)
            String m = String.valueOf(ex.getMessage()).toLowerCase(java.util.Locale.ROOT);
            if (m.contains("bad_alloc") || m.contains("out of memory") || m.contains("failed to allocate")) neModelRetryAt = System.currentTimeMillis() + 5 * 60_000L;
            //a broken file: free the sessions already created (native memory), the base model is used from now on
            for (OrtSession partial : new OrtSession[]{e, c, d}) {
                if (partial != null) try { partial.close(); } catch (Exception ignored) {}
            }
            return false;
        }
    }

    /** U+FFFD in a hypothesis means invalid UTF-8 from byte-level BPE pieces: never an acceptable transcript. */
    private static final long BROKEN_TEXT_PENALTY = 10_000L;

    /** Hard violations of a Nepali hypothesis: looping, empty output, or letters outside Devanagari. */
    private static long nepaliHardScore(String text, boolean hitMaxLength) {
        if (hitMaxLength || text == null || text.isEmpty() || text.equals(UNDEFINED_TEXT)) return 1_000_000L;
        long foreign = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetter(c) && (c < '\u0900' || c > '\u097F')) foreign++;
            if (c == '\uFFFD') foreign += BROKEN_TEXT_PENALTY;   //broken byte sequence: worse than any foreign letter
        }
        return foreign;
    }

    private String correctText(String text){
        String correctedText = text;

        //sometimes, even if timestamps are deactivated, Whisper insert those anyway (es. <|0.00|>), so we remove eventual timestamps
        //also with no space after it: 「<|0.00|>明日は…」 was shown and translated with the marker (device magi.30)
        String regex = "<\\|[^>]*\\|>\\s*";    //with this regex we remove all substrings of the form "<|something|> "
        correctedText = correctedText.replaceAll(regex, "");

        //we remove eventual white space from both ends of the text
        correctedText = correctedText.trim();
        //one sentence written twice or more: once (U+FFFD is kept: nepaliHardScore rejects broken text by it)
        correctedText = RepeatCollapse.collapse(correctedText);

        if(correctedText.length() >= 2) {
            //if the correctedText start with a lower case letter we make it upper case
            char firstChar = correctedText.charAt(0);
            if (Character.isLowerCase(firstChar)) {
                StringBuilder sb = new StringBuilder(correctedText);
                sb.setCharAt(0, Character.toUpperCase(firstChar));
                correctedText = sb.toString();
            }
            //if the correctedText contains a "..." we remove it
            correctedText = correctedText.replace("...", "");
        }
        if (!correctedText.equals(UNDEFINED_TEXT) && WhisperQuirks.madeUpText(correctedText)) {
            android.util.Log.i("result", "dropped: a text Whisper makes up (whisper_made_up.txt)");   //magi.296
            correctedText = UNDEFINED_TEXT;
        }
        if (!correctedText.equals(UNDEFINED_TEXT) && isSongTranscript(correctedText)) {
            correctedText = UNDEFINED_TEXT;   //a song: not translated
        }
        if (!correctedText.equals(UNDEFINED_TEXT)) {
            correctedText = stripSubtitleHallucinations(correctedText);
            if (correctedText.isEmpty()) correctedText = UNDEFINED_TEXT;   //only a hallucinated phrase: nothing was said
        }
        return correctedText;
    }

    // Phrases Whisper learnt from video subtitles and writes on silence, noise or the end of speech
    // ("Careless Whisper", 2024; reported for Japanese Whisper output). Removed only at the END of the text,
    // where they are appended; a sentence that merely contains such words in the middle is left as it is.
    private static final java.util.regex.Pattern SUBTITLE_TAIL = java.util.regex.Pattern.compile(
            "(?:(?:^|(?<=[\\s、。,.!！]))\\s*(?:"   //at a sentence boundary; the preceding "。" is kept
                    //magi.224: also the present tense and a leading はい (device 12-09 20:51 on TV sound: 「はい、ご視聴いただきありがとうございます。」)
                    + "(?:はい、?)?(?:最後まで)?ご視聴(?:いただき|頂き)?(?:本当に|誠に)?ありがとうございま(?:した|す)"
                    + "|(?:高評価|グッドボタン)(?:と|、)?チャンネル登録[^。！!]*"
                    + "|チャンネル登録(?:を|も)?(?:よろしく(?:お願いします|お願いいたします)?)?"
                    + "|次回もお楽しみに"
                    + "|(?:字幕|翻訳)(?:作成|提供|制作)?[:：][^。！!]*"
                    + "|Thanks? (?:you )?for watching"
                    //Vietnamese (device log magi.74: written on noise with a high score, -0.32, then translated for 20-30 s)
                    + "|(?i:Hãy (?:subscribe|đăng ký)(?: cho)? kênh[^.!?。]*)"
                    //magi.242: device 12-10 21:03-21:04 (ja+vi, TV at night): 「Cảm ơn các bạn đã đón xem video này.」 3 times
                    + "|(?i:(?:Cảm ơn|Cám ơn) (?:các bạn|bạn) đã (?:đón )?(?:xem|theo dõi)[^.!?。]*)"
                    //magi.328: device 12-14 00:32 (night, screen off, wind): 「Cảm ơn các bạn đã đón tìm về video này.」 translated
                    //to 「この動画をご視聴いただき…」; any thanks to the audience that names the video or channel
                    + "|(?i:(?:Cảm ơn|Cám ơn) (?:các bạn|bạn|mọi người) đã [^.!?。]*(?:video|kênh)[^.!?。]*)"
                    //magi.224: device 12-09 20:50-20:52, ja+vi on Japanese TV sound: 「Cảm ơn các bạn.」 (thank you all) 12 times,
                    //「Cảm ơn các bạn đã quay lại.」, 「Hẹn gặp lại các bạn!」 at -0.6 to -1.0, each translated to
                    //「皆さん、ありがとうございます」. Video endings: the plural audience; one person is thanked as bạn / chị / anh
                    + "|(?i:(?:Cảm ơn|Cám ơn) các bạn(?: rất nhiều| đã quay lại[^.!?。]*)?)"
                    + "|(?i:Hẹn gặp lại các bạn[^.!?。]*)"
                    + ")[。！!.]*\\s*)+$");

    // Whisper learnt song subtitles: lyrics marked with music notes, or only a sound tag ([音楽], (歌), [Music])
    private static final java.util.regex.Pattern SOUND_TAG_ONLY = java.util.regex.Pattern.compile(
            "^(?:\\s*[\\[(（【〔]\\s*(?:音楽|歌|歌声|歌唱|合唱|BGM|ＢＧＭ|music|singing|song|गीत|सङ्गीत|संगीत)[^\\])）】〕]{0,10}[\\])）】〕][。.]?\\s*)+$",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Whether a recognised text is Whisper's transcript of a song (music notes, or nothing but a sound tag). */
    static boolean isSongTranscript(String text) {
        if (text.indexOf('\u266A') >= 0 || text.indexOf('\u266B') >= 0 || text.indexOf('\u266C') >= 0
                || text.contains("\uD83C\uDFB5") || text.contains("\uD83C\uDFB6")) return true;   // ♪ ♫ ♬ 🎵 🎶
        return SOUND_TAG_ONLY.matcher(text).matches();
    }

    /**
     * magi.225: a Japanese text all in 「」 quotes: dropped when unsure (made up), else without the quotes. Desk check:
     * the subtitle phrases are removed again once the quotes are gone (「ご視聴ありがとうございました」 escaped the removal
     * in correctText, as 「」 is not a sentence boundary), and nothing left means nothing was said.
     */
    static String dequoted(String text, double score) {
        if (text == null || UNDEFINED_TEXT.equals(text) || !WhisperQuirks.quotedOnly(text)) return text;
        if (WhisperQuirks.madeUpDialogue(text, score)) {
            android.util.Log.i("result", "dropped: quoted dialogue and unsure (score " + score + ")");
            return UNDEFINED_TEXT;
        }
        String u = stripSubtitleHallucinations(WhisperQuirks.unquoted(text));
        if (u.isEmpty()) {
            android.util.Log.i("result", "dropped: quotes with nothing to translate in them (score " + score + ")");
            return UNDEFINED_TEXT;
        }
        return u;
    }

    /** Removes Whisper's subtitle hallucinations from the end of a recognised text (may return ""). */
    static String stripSubtitleHallucinations(String text) {
        return SUBTITLE_TAIL.matcher(text).replaceAll("").trim();
    }

    // this method returns only the languages of Whisper-small that have a minimum quality (wer <= 37%)
    // LANGUAGES instead contains all languages supported by Whisper and it is needed for generating the language ID
    public static ArrayList<CustomLocale> getSupportedLanguages(Context context) {
        ArrayList<CustomLocale> languages = new ArrayList<>();
        SharedPreferences sharedPreferences = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        boolean qualityLow = sharedPreferences.getBoolean("languagesNNQualityLow", false);
        if(!qualityLow) {
            DocumentBuilderFactory documentBuilderFactory = DocumentBuilderFactory.newInstance();
            try {
                DocumentBuilder documentBuilder = documentBuilderFactory.newDocumentBuilder();
                Document document = documentBuilder.parse(context.getResources().openRawResource(R.raw.whisper_supported_languages));
                NodeList list = document.getElementsByTagName("code");
                for (int i = 0; i < list.getLength(); i++) {
                    languages.add(CustomLocale.getInstance(list.item(i).getTextContent()));
                }
            } catch (IOException | SAXException | ParserConfigurationException e) {
                e.printStackTrace();
            }
        }else{
            for (String language : LANGUAGES) {
                languages.add(CustomLocale.getInstance(language));
            }
        }
        return languages;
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

    /** setting partVoiceCheck (trial, off): an automatic part without a voice in it; when the check cannot run, false */
    private boolean noiseOnly(float[] audio) {
        if (partVoiceFailed || audio == null || !PhraseSplit.automatic(audio)
                || !androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(PartVoice.KEY, false)) return false;
        try {
            long t0 = SystemClock.elapsedRealtime();
            float p = PartVoice.highest(audio);
            boolean noise = p < PartVoice.VOICE;
            android.util.Log.i("part_voice", "highest voice " + Math.round(p * 100) / 100.0 + " in " + (audio.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0])
                    + " ms of audio, " + (SystemClock.elapsedRealtime() - t0) + " ms" + (noise ? ": noise, not transcribed" : ""));
            return noise;
        } catch (Exception | LinkageError e) {
            partVoiceFailed = true;   //until the next start of the recognizer
            android.util.Log.w("part_voice", "not checked: " + e);
            return false;
        }
    }

    private boolean partVoiceFailed = false;

    /** an empty result for a chunk that is not transcribed (stop()), in the form its request expects */
    private void answerDropped(DataContainer d) {
        //magi.179: its Gemini job is not wanted any more (the gate's count is released by the job's done())
        if (d.gemini != null) { d.gemini.cancel(true); d.gemini = null; }
        if (d.reportAsMulti) {
            emitNeResult(d, UNDEFINED_TEXT, 0);
        } else if (d.languageCode2 != null && !d.neDual) {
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
                    for (OrtSession s : new OrtSession[]{session, initSession, encoderSession, cacheInitSession, cacheInitBatchSession,
                            decoderSession, neEncoderSession, neCacheInitSession, neDecoderSession}) {
                        if (s != null) { try { s.close(); } catch (Exception ignored) {} }
                    }
                    session = initSession = encoderSession = cacheInitSession = cacheInitBatchSession = decoderSession = null;
                    neEncoderSession = neCacheInitSession = neDecoderSession = null;
                    if (parakeet != null) { parakeet.close(); parakeet = null; }   //magi.240
                    if (parakeetNe != null) { parakeetNe.close(); parakeetNe = null; }
                    if (vietAsr != null) { vietAsr.close(); vietAsr = null; }
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException alreadyDestroyed) {
            return;
        }
        enqueueExecutor.shutdown();   //the thread ends after the close above
    }

    public int getLanguageID(String language){
        language = bareLanguage(language);
        for (int i = 0; i < LANGUAGES.length; i++) {
            if (LANGUAGES[i].equals(language)) {
                return START_TOKEN_ID + i + 1;
            }
        }
        Log.e("error", "Error Converting Language code " + language + " to Whisper code");
        return -1;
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
    /** magi.341: the prompt was copied: the context words of the last minutes may hold the misheard word; cleared */
    private void forgetContextOnCopy() {
        if (!AsrContextTerms.enabled) return;
        AsrContextTerms.get().clear();
        android.util.Log.i("result", "context words cleared (the prompt was copied)");
    }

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
        //magi.362: the scene of the part (setting sceneLog, off by default), once per part (not for the no-prompt re-pass)
        if (data != null && !data.reportAsMulti && !data.noPrompt) nie.translator.rtranslator.tools.SceneLog.log(data.data, Recorder.SAMPLE_RATE_CANDIDATES[0], "part");
        if (data == null || data.reportAsMulti || !nie.translator.rtranslator.tools.AudioDump.enabled()) return;
        //magi.216: the second pass without the prompt is the same audio: not saved again (two files 0.7 s apart)
        if (data.noPrompt && data.audioName != null) { android.util.Log.i("result", "audio: Download/MagiTranslator/" + data.audioName + " (again, no prompt)"); return; }
        String name = nie.translator.rtranslator.tools.AudioDump.save(data.data, Recorder.SAMPLE_RATE_CANDIDATES[0],
                bareLanguage(data.languageCode) + (data.languageCode2 != null ? "+" + bareLanguage(data.languageCode2) : ""));
        if (name != null) android.util.Log.i("result", "audio: Download/MagiTranslator/" + name + (data.noPrompt ? " (again, no prompt)" : ""));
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
     * magi.190: Gemini's answer for the part Whisper has just recognised (it ran beside Whisper), with what was left of
     * its wait, and the same checks as when it was taken first: noise or a wrong script -> Whisper alone.
     */
    /** @return false when listening was stopped meanwhile (the part is then dropped, as before magi.190) */
    private boolean resolveCompareGemini() { return resolveCompareGemini(false); }

    /** @param whisperNothing Whisper found no speech (silence, noise, a caption): Gemini waited for at most
     *                        {@link #NOTHING_GEMINI_WAIT_MS} more (magi.212) */
    private boolean resolveCompareGemini(boolean whisperNothing) {
        java.util.concurrent.Future<String> job = compareGeminiJob;
        if (job == null) return true;
        compareGeminiJob = null;
        //stopped meanwhile: no wait, and the part is dropped. magi.197: it was not (compareGemini stayed null, so
        //arbitrate never ran): device 12-08 07:19:34, the screen left during a re-pass, Gemini's 「違うね。」 was cancelled
        //and Whisper's unsure 「チンガウンレッ」 (-1.24) was translated
        if (compareGen != generation.get()) { job.cancel(true); return false; }
        String tag = compareGeminiAndroid ? "android_asr" : "gemini_asr";
        String g = null;
        long left = Math.max(0, compareGeminiDeadline - SystemClock.elapsedRealtime());
        //magi.212 (device 12-09 04:27:26): Whisper's 「(笑)」 on rustling was dropped, then Gemini was waited for 5.7 s
        //(AICore busy) and the microphone stayed off meanwhile; on Whisper's "nothing" Gemini gets 2 s more, enough
        //for its usual 0.3 x the audio on a part it actually hears
        if (whisperNothing) left = Math.min(left, NOTHING_GEMINI_WAIT_MS);
        try {
            g = job.get(left, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            job.cancel(true);
            android.util.Log.w(tag, "no answer in time (" + e.getClass().getSimpleName() + ", " + left + " ms left after Whisper): Whisper used");
        }
        DataContainer d = compareData;
        if (g != null && PhraseSplit.isNoise(g, 0)) {
            android.util.Log.i("asr_compare", "gemini noise (" + g.length() + " chars): Whisper alone");
            g = null;
        }
        if (g != null && d != null && isWrongScript(g, bareLanguage(d.languageCode))) {
            android.util.Log.i(tag, "wrong script: Whisper used");
            g = null;
        }
        if (g != null) android.util.Log.i("asr_compare", "gemini: " + nie.translator.rtranslator.tools.PrivacyLog.text(g) + " (after Whisper, " + left + " ms were left)");
        compareGemini = g;
        return true;
    }

    private void notifyResult(String text, String languageCode, double confidenceScore, boolean isFinal) {
        if (isFinal && dualParakeet != null && "ja".equals(bareLanguage(languageCode))) {   //magi.245
            String[] t = {text};
            double[] sc = {confidenceScore};
            if (parakeetForJapaneseRow(t, sc, false)) {
                text = t[0];
                confidenceScore = sc[0];
                compareFromParakeet = true;   //judged by the comparison with Gemini as Parakeet's (no prompt)
                try {
                    notifyResultChecked(text, languageCode, confidenceScore, isFinal);
                } finally {
                    compareFromParakeet = false;
                }
                return;
            }
        }
        notifyResultChecked(text, languageCode, confidenceScore, isFinal);
    }

    // magi.245: the two-language part whose Japanese row Parakeet may replace (recognizer thread; one use)
    @Nullable
    private DataContainer dualParakeet;

    /**
     * Parakeet's text of the two-language part in place of Whisper's Japanese row: used when Parakeet wrote something
     * sure enough (an empty Parakeet keeps Whisper's row: the model leaves quiet speech out). In compare mode only
     * logged (asr_model_diff). True when text[0] / score[0] were replaced.
     */
    private boolean parakeetForJapaneseRow(String[] text, double[] score, boolean otherRowGone) {
        DataContainer d = dualParakeet;
        dualParakeet = null;
        if (d == null || parakeet == null || d.gen != generation.get()) return false;
        //magi.249 (desk check of magi.245): a Japanese row Whisper dropped stays dropped. The rows come here as
        //UNDEFINED_TEXT when the part was silence or noise in both languages (magi.211 dualNoise, the silence rows) or
        //when the Nepali / Vietnamese row won; Parakeet's text there brought noise back and put a Japanese row
        //beside the winning one
        if (text[0] == null || UNDEFINED_TEXT.equals(text[0]) || text[0].trim().isEmpty()) {
            //device magi.606 12-29 06:45: Parakeet's right sentence, a little unsure, was lost: Whisper took the part for
            //silence. Kept when nothing else is left to show and it reads as Japanese speech
            ParakeetJa.Result heard = d.parakeetFirst;
            long partMs = d.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
            if (otherRowGone && heard != null && heard.text != null && (d.notNepali() || d.notVietnamese()) && !ParakeetJa.shadow(global)
                    && japaneseScript(heard.text) && !sparse(heard.text, partMs)
                    && PhraseSplit.keepWhenWhisperHeardNothing(heard.text, heard.score)
                    && Voicing.periodicity(d.data, Recorder.SAMPLE_RATE_CANDIDATES[0]) >= Voicing.VOICED) {
                android.util.Log.i("parakeet_ja", "two-language part: Whisper's rows were dropped, Parakeet's text (" + Math.round(heard.score * 100) / 100.0 + ") kept");
                text[0] = heard.text;
                score[0] = heard.score;
                rememberJa(JaCareAsrFix.fix(heard.text));
                return true;
            }
            android.util.Log.i("parakeet_ja", "two-language part: Whisper's Japanese row was dropped, not recognised by Parakeet");
            return false;
        }
        long t0 = SystemClock.elapsedRealtime();
        parakeetUsedAt = t0;
        ParakeetJa.Result r = d.parakeetFirst;   //magi.397: heard first already
        if (r == null) {
            parakeet.setNames(ParakeetJa.nameBoost(global) ? parakeetNames() : java.util.Collections.emptyList(),
                    ParakeetJa.nameBoost(global) ? AsrTerms.get() : java.util.Collections.<String>emptyList());
            r = parakeet.transcribeTail(d.data, ParakeetJa.tailPad(global), ParakeetJa.validLength(global));
        }
        long ms = SystemClock.elapsedRealtime() - t0;
        if (r == null) return false;
        long audioMs = d.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
        String w = text[0] == null || UNDEFINED_TEXT.equals(text[0]) ? "" : text[0];
        String p = r.text;
        android.util.Log.i("metrics", "asr engine=parakeet lang=ja dual=1 audio_ms=" + audioMs + " ms=" + ms + " rtf="
                + (audioMs == 0 ? 0 : Math.round(ms * 100.0 / audioMs) / 100.0) + " enc_ms=" + r.encMs + " dec_ms=" + r.decMs + " tokens=" + r.tokens);
        nie.translator.rtranslator.tools.AsrDeviceLog.log(global, "parakeet_ja_dual", r.encMs, ms, audioMs);
        android.util.Log.i("asr_model_diff", "dual audio_ms=" + audioMs + " parakeet_ms=" + ms + " diff=" + ParakeetJa.difference(w, p)
                + " p_score=" + Math.round(r.score * 100) / 100.0 + ctcSure(r)
                + " | whisper: " + nie.translator.rtranslator.tools.PrivacyLog.text(w.isEmpty() ? "(none)" : w)
                + " / parakeet: " + nie.translator.rtranslator.tools.PrivacyLog.text(p.isEmpty() ? "(none)" : p));
        if (ParakeetJa.shadow(global) || p.isEmpty() || r.score < MIN_SCORE) return false;
        //magi.391 (device 12-19 06:28:48): Whisper "スタッフをストレッチしてください。" (16 letters), Parakeet "打算を。" (3):
        //Parakeet kept a sliver of the part and it was translated as the whole. Far shorter than Whisper's row: Whisper's kept
        //magi.408 (setting dualGuard; device 12-20 09:41:49): Parakeet unsure (「あーまー」) replaced Whisper's real Japanese
        //(「お母さん、お母さん。」 -1.00). Whisper's row, not a bracketed sound label, at least WHISPER_KEEP_OVER_UNSURE: kept
        if (ParakeetJa.dualGuard(global) && r.score < ParakeetJa.FIRST_DUAL_MIN_SCORE && score[0] >= WHISPER_KEEP_OVER_UNSURE
                && !bracketed(w)) {
            android.util.Log.i("parakeet_ja", "two-language part: Parakeet unsure, Whisper's row (" + Math.round(score[0] * 100) / 100.0 + ") kept");
            return false;
        }
        if (tooShortBeside(p, w)) {
            android.util.Log.i("parakeet_ja", "two-language part: Parakeet's text far shorter than Whisper's, Whisper's row kept");
            return false;
        }
        weighDoubt(r);
        text[0] = p;
        score[0] = r.score;
        rememberJa(JaCareAsrFix.fix(p));
        return true;
    }

    /**
     * magi.397: the two-language part heard by Parakeet before Whisper. Sure Japanese (score at least
     * FIRST_DUAL_MIN_SCORE, kana or kanji in it, not noise) is reported as the Japanese row with the other row empty,
     * and true is returned (Whisper is not run). Otherwise the result is kept for the row (parakeetForJapaneseRow
     * does not recognise it again) and Whisper decides the language as before.
     */
    // magi.409: the result heard ahead (recognizer thread)
    @Nullable
    private ParakeetJa.Result speculated;
    private long speculatedToken, speculatedAt, speculatedMs;
    private int speculatedGen;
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
     * magi.414: which recogniser wrote the answer being delivered: parakeet, whisper, whisper_ne (the Nepali model),
     * whisper+parakeet (two rows, the Japanese one by Parakeet), gemini, android, or none (nothing recognised). For the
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
                    r = parakeet.transcribeTail(data, ParakeetJa.tailPad(global), ParakeetJa.validLength(global));
                } finally {
                    if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionEnds();
                }
                speculatedMs = SystemClock.elapsedRealtime() - t0;
                speculatedAt = SystemClock.elapsedRealtime();
                speculated = r;
                speculatedToken = token;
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
    private int aheadGen;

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
                ParakeetJa.Result r = transcribeJapanesePart(data);
                aheadResult = r;
                aheadToken = token;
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

    /** the answer to a hearing mid-speech: where the part can be cut (ms from its start), -1: nowhere or not heard */
    public interface MidHeard { void heard(long token, long cutMillis); }

    /**
     * Conversation mode (a Japanese language button; setting midSentenceCut): the part so far heard by Parakeet while
     * the speaker goes on. When its text holds a whole sentence and the next has begun, the text of the first is kept
     * for the part the recorder cuts there (recognizeWithParakeetNow uses it by the token, as after hearAhead); nothing
     * is answered from here. Run only with nothing else to recognise; {@code back} is called once in every case.
     */
    public void hearMid(final float[] data, final long token, final java.util.function.LongSupplier current, final MidHeard back) {
        if (parakeet == null || data == null || data.length == 0 || enqueueExecutor.isShutdown() || handedIn.get() > 0) { back.heard(token, -1); return; }
        final int gen = generation.get();
        enqueue(() -> {
            long cut = -1;
            try {
                if (gen != generation.get() || handedIn.get() > 0 || current.getAsLong() != token) return;
                synchronized (lock) {
                    if (parakeet == null) return;
                    long t0 = SystemClock.elapsedRealtime();
                    boolean translating = nie.translator.rtranslator.plamo.PlamoEngine.generating;
                    ParakeetJa.Result r = transcribeJapanesePart(data);
                    long audio = data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0], ms = SystemClock.elapsedRealtime() - t0;
                    String counts = PhraseSplit.countMid(0, token, audio, ms);
                    boolean usable = r != null && r.text != null && r.cutMillis > 0 && r.cutMillis < audio && r.cutChars > 0 && r.cutChars < r.text.length()
                            && r.score >= ParakeetJa.FIRST_DUAL_MIN_SCORE && japaneseScript(r.text) && !PhraseSplit.isNoise(r.text, r.score);
                    if (usable) {
                        ParakeetJa.Result first = r.withText(r.text.substring(0, r.cutChars).trim());
                        first.ctcText = null; first.ctcTail = ""; first.lastFrame = -1; first.tailFrame = -1;   //those belong to the whole audio
                        first.cutMillis = -1; first.cutChars = -1;
                        aheadResult = first;
                        aheadToken = token;
                        aheadGen = gen;
                        cut = r.cutMillis;
                        counts = PhraseSplit.countMid(1, token, 0, 0);
                    }
                    android.util.Log.i("speculate", "mid-speech: " + audio + " ms of audio in " + ms + " ms (encoder " + (r == null ? -1 : r.encMs) + " ms), translation running "
                            + (translating ? "yes" : "no") + (cut > 0 ? ", cut at " + cut + " ms" : ", no cut") + "; " + counts);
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
        return v != null && compareData != d && v.anybody(language) && language.equals(v.only(d.data));
    }

    /**
     * The person has spoken only Nepali (Vietnamese) in this conversation: that model hears the part before the Japanese one,
     * and a clear sentence of it is the result. Anything less, and Japanese, for which the Nepali model writes nothing: all
     * goes on as without the setting, with what was heard here, so the first Japanese sentence of that person is not lost.
     */
    private boolean ownLanguageFirst(DataContainer d) {
        if (d.neDual || d.reportAsMulti || d.gen != generation.get()) return false;
        String one = bareLanguage(d.languageCode), two = bareLanguage(d.languageCode2);
        String other = "ja".equals(one) ? two : "ja".equals(two) ? one : null;
        if ("ne".equals(other) && ParakeetNe.firstInDual(global) && speaksOnly(d, other) && ensureParakeetNe()) {
            ParakeetJa.Result r = d.nepaliEarly = hearNepali(d.data);
            return r != null && ParakeetNe.clear(r.text, r.score) && nepaliFirstInDual(d, ParakeetNe.TAKE_FROM, 0);
        }
        if ("vi".equals(other) && VietAsr.firstInDual(global) && speaksOnly(d, other) && ensureVietAsr()) {
            VietAsr.Result r = d.vietnameseEarly = hearVietnamese(d);
            return r != null && r.clear(VietAsr.TAKE_OVER_SURE) && vietnameseFirstInDual(d, false, true);
        }
        return false;
    }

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
        parakeet.setNames(ParakeetJa.nameBoost(global) ? parakeetNames() : java.util.Collections.emptyList(),
                ParakeetJa.nameBoost(global) ? AsrTerms.get() : java.util.Collections.<String>emptyList());
        //magi.404 (review of magi.401): the thread budget here too (Parakeet first, before Whisper's own budget)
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
        if (spec != null && token != 0 && token == speculatedToken && speculatedGen == d.gen) {
            if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionEnds();
            r = spec;
            android.util.Log.i("speculate", "hit: the result heard " + (SystemClock.elapsedRealtime() - speculatedAt)
                    + " ms ago used (" + speculatedMs + " ms of recognition saved)");
        } else {
            if (spec != null) android.util.Log.i("speculate", "miss: " + (token == speculatedToken ? "stopped meanwhile" : "voice came after it") + ", heard again");
            try {
                r = parakeet.transcribeTail(d.data, ParakeetJa.tailPad(global), ParakeetJa.validLength(global));
            } finally {
                if (budget) nie.translator.rtranslator.tools.CpuSplit.recognitionEnds();
            }
        }
        long ms = SystemClock.elapsedRealtime() - t0;
        long audioMs = d.data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0];
        if (r == null) {
            android.util.Log.i("parakeet_ja", "first (two languages): no result in " + ms + " ms: Whisper decides");
            return false;
        }
        d.parakeetFirst = r;
        String p = r.text == null ? "" : r.text;
        boolean sure = !p.isEmpty() && r.score >= ParakeetJa.FIRST_DUAL_MIN_SCORE && japaneseScript(p) && !PhraseSplit.isNoise(p, r.score);
        //magi.406 (setting dualGuard; device 12-20 08:56:05): 7.8 s of audio, Parakeet wrote only 「パパ。」 (-0.07) and the
        //6 s of Vietnamese after it were lost. Far too few letters for a long part: Whisper hears it too
        if (sure && ParakeetJa.dualGuard(global) && sparse(p, audioMs)) {
            android.util.Log.i("parakeet_ja", "first (two languages): " + letters(p) + " letters for " + audioMs + " ms: Whisper decides");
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
        if (r.noVoice && compareData != d && Voicing.periodicity(d.data, Recorder.SAMPLE_RATE_CANDIDATES[0]) < Voicing.VOICED) {
            if (d.gen != generation.get()) return false;
            android.util.Log.i("parakeet_ja", "first (two languages): no voice in the noise: not recognised");
            dualParakeet = null;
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
        //neither model wrote anything: nobody spoke, or too unclear for both. Whisper's two rows take the longest of all there and
        //added little: Japanese for 0.2% of the Japanese parts (all beside loud voices), made-up text for 2% of the parts without
        //speech (ColabMagi asr/lang_app.py; beside Vietnamese, asr/lang_vi.py: none of the Japanese and Vietnamese parts, made-up
        //text for 2%). In compare mode Gemini's text is still weighed against Whisper's
        boolean neither = (d.notNepali() || d.notVietnamese()) && compareData != d;
        if (p.isEmpty() && (neither || PhraseSplit.emptyShortInDual(PhraseSplit.partSpeechReads(d.data)))) {
            if (d.gen != generation.get()) return false;
            //magi.399 (device 12-19 13:22:13, 13:23:50-58): Parakeet empty and only a few speech reads: Whisper (3.5 s
            //each) gave only (音)/ん, or a Nepali row (रआज, translated 今日) on Japanese talk
            android.util.Log.i("parakeet_ja", "first (two languages): nothing written" + (neither ? ", nor by the model of the other language" : ", short")
                    + ": Whisper not run");
            dualParakeet = null;
            notifyMultiResult(UNDEFINED_TEXT, d.languageCode, 0, UNDEFINED_TEXT, d.languageCode2, 0);
            return true;
        }
        if (!sure) {
            android.util.Log.i("parakeet_ja", "first (two languages): " + nie.translator.rtranslator.tools.PrivacyLog.text(p.isEmpty() ? "(none)" : p)
                    + " not sure Japanese: Whisper decides");
            return false;
        }
        if (d.gen != generation.get()) return false;   //stopped meanwhile: Whisper's path answers it empty
        dumpAudio(d);
        android.util.Log.i("parakeet_ja", "first (two languages): Japanese taken, Whisper not run");
        weighDoubt(r);
        rememberJa(JaCareAsrFix.fix(p));
        dualParakeet = null;   //the row is Parakeet's already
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

    /** magi.406: the row the service takes scored below this (Whisper), with no sure Parakeet text for it: not used */
    static final double DUAL_LOW_SCORE = -1.2;
    /** magi.408: Whisper's Japanese row this sure is kept over an unsure Parakeet text */
    static final double WHISPER_KEEP_OVER_UNSURE = -1.05;

    /** magi.408: Whisper's sound labels and quoted lines: 「(小声)」「「おう、」 */
    static boolean bracketed(String w) {
        String t = w == null ? "" : w.trim();
        return t.isEmpty() || "(（「『[".indexOf(t.charAt(0)) >= 0;
    }

    /** magi.410: a text in quotes (closed or not) of only katakana words joined by at least two ・ */
    static boolean katakanaLyrics(String t) {
        if (t == null) return false;
        String u = t.trim();
        if (!u.startsWith("「")) return false;
        u = u.replaceAll("^「|」?[。.!！?？]*$", "");
        int dots = 0;
        for (int i = 0; i < u.length(); i++) if (u.charAt(i) == '・') dots++;
        return dots >= 2 && u.matches("[\\u30A0-\\u30FF\\s]+");
    }

    /** magi.408: a row ending in a lone letter after a comma (「Bạn chơi, b」): a word cut by the repeating-tail stop */
    static boolean cutWord(String t) {
        return t != null && java.util.regex.Pattern.compile("[,、]\\s*\\p{L}\\s*$").matcher(t.trim()).find();
    }
    /** magi.406: a Parakeet text for the Japanese row at least this sure keeps the row */
    static final double DUAL_PARAKEET_KEEP = -0.8;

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

    /** magi.391: Parakeet's text under half of Whisper's letters, Whisper's having at least 8 (punctuation and spaces not counted) */
    static boolean tooShortBeside(String parakeet, String whisper) {
        int p = letters(parakeet), w = letters(whisper);
        return w >= 8 && p * 2 < w;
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
        //desk check magi.197: a prompt-like result kept only for the comparison, and Gemini gave nothing (silence, noise,
        //no answer in time): the copy is not weighed by anything, so it is dropped as the second pass used to find
        if (isFinal && compareKeptCopy && compareGemini == null && text != null && !UNDEFINED_TEXT.equals(text)) {
            //magi.233 (device 12-10 09:50:34): Gemini had failed (RUNTIME_LIMITS), not heard nothing, and Whisper's sure
            //result (-0.08) of a sentence said again was dropped. Only Gemini's "nothing heard" weighs against it
            DataContainer cd = compareData;
            if (cd != null && GeminiJaAsr.heardNothing(cd.data)) {
                android.util.Log.i("asr_compare", "kept prompt-like result and Gemini heard nothing: dropped");
                text = UNDEFINED_TEXT;
            } else {
                android.util.Log.i("asr_compare", "kept prompt-like result, Gemini gave no answer (not \"nothing heard\"): Whisper's result used");
            }
        }
        if (isFinal) compareKeptCopy = false;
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
        if (isFinal && shadowData != null && shadowWhisper == null) {   //magi.240: Whisper's text, for the comparison
            shadowWhisper = text == null ? UNDEFINED_TEXT : text;
            shadowWhisperMs = SystemClock.elapsedRealtime() - shadowStart;
        }
        if (isFinal) nie.translator.rtranslator.tools.Timeline.recognised(System.currentTimeMillis(), text);   //magi.220
        //magi.414: the engine of this answer, for the listeners (Whisper unless a path above named another)
        lastAnswerEngine = nothing(text) ? "none" : answerEngine != null ? answerEngine : "whisper";
        answerEngine = null;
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
     * magi.368 (cross-port): Whisper's 「one sentence written twice」 fix (RepeatCollapse, in correctText) for every engine.
     * Parakeet, Gemini and Android's recognizer reach the result without correctText, and magi.365 / 367 add a tail
     * that can repeat the sentence already there
     */
    private static String collapsedAnyEngine(String text) {
        if (text == null || UNDEFINED_TEXT.equals(text)) return text;
        String c = RepeatCollapse.collapse(text);
        if (!c.equals(text)) android.util.Log.i("result", "one sentence written twice: once (" + text.length() + " -> " + c.length() + " chars)");
        return c;
    }

    private void notifyMultiResult(String text1, String languageCode1, double confidenceScore1, String text2, String languageCode2, double confidenceScore2) {
        boolean guard = dualParakeet != null && ParakeetJa.dualGuard(global);   //magi.406
        boolean jaReplaced = false;
        double jaParakeet = 0;
        if (dualParakeet != null) {   //magi.245: the Japanese row by Parakeet (see parakeetForJapaneseRow)
            boolean first = "ja".equals(bareLanguage(languageCode1));
            if (first || "ja".equals(bareLanguage(languageCode2))) {
                String[] t = {first ? text1 : text2};
                double[] sc = {first ? confidenceScore1 : confidenceScore2};
                String other = first ? text2 : text1;
                if (parakeetForJapaneseRow(t, sc, other == null || UNDEFINED_TEXT.equals(other) || other.trim().isEmpty())) {
                    //magi.249: the text only. With both rows written the service picks the row by confidence
                    //(WalkieTalkieService.compareResultsConfidence): Parakeet's score, on another scale, decided the
                    //language, which is Whisper's to decide (magi.245's own rule)
                    if (first) text1 = t[0]; else text2 = t[0];
                    jaReplaced = true;
                    jaParakeet = sc[0];
                    //magi.341 (device 12-04 19:37:12, ja+vi): Parakeet wrote 「めっちゃ冷たい。」 at -0.10, Whisper's Japanese
                    //row lost to its Vietnamese row by Whisper's score and the sure Japanese was thrown away. Parakeet this
                    //sure, with kana in its text, is Japanese speech: the other row (not Nepali, which has its own rules) is
                    //not used
                    String otherCode = first ? languageCode2 : languageCode1;
                    String otherText = first ? text2 : text1;
                    if (sc[0] >= PARAKEET_SURE_OVER_OTHER && hasKana(t[0]) && !"ne".equals(bareLanguage(otherCode))
                            && otherText != null && !UNDEFINED_TEXT.equals(otherText)) {
                        android.util.Log.i("parakeet_ja", "two languages: Parakeet sure (" + Math.round(sc[0] * 100) / 100.0
                                + "): the " + bareLanguage(otherCode) + " row not used");
                        if (first) text2 = UNDEFINED_TEXT; else text1 = UNDEFINED_TEXT;
                    }
                }
            }
            dualParakeet = null;
        }
        //magi.406 (setting dualGuard; device 12-20 08:53:15, 08:55:23): the row the service would take scored low and no
        //sure Parakeet text stands for it. 08:53:15: Whisper's Japanese row dropped, its Vietnamese row (-1.27) was made up
        //and translated; 08:55:23: Vietnamese speech, Whisper's Japanese row -1.44 beat -1.55 and Parakeet's -0.90 text
        //was translated. Neither row is used (Nepali has its own rules)
        if (guard && !"ne".equals(bareLanguage(languageCode1)) && !"ne".equals(bareLanguage(languageCode2))) {
            //magi.408 (device 12-20 09:49:55, 09:54:11): 「Bạn chơi, b」 and 「Bây giờ, b」 were translated with the stray letter
            //magi.410 (device 12-20 08:56:53, an English song on TV): 「アイブ・ウォー・アイブ・ウォー・アイジュース・ワンコー」
            //was translated. Katakana words joined by ・ in quotes: lyrics written out, not speech
            if (katakanaLyrics(text1)) { android.util.Log.i("result", "row 1 looks like song lyrics: not used"); text1 = UNDEFINED_TEXT; }
            if (katakanaLyrics(text2)) { android.util.Log.i("result", "row 2 looks like song lyrics: not used"); text2 = UNDEFINED_TEXT; }
            if (cutWord(text1)) { android.util.Log.i("result", "row 1 ends in a cut word: not used"); text1 = UNDEFINED_TEXT; }
            if (cutWord(text2)) { android.util.Log.i("result", "row 2 ends in a cut word: not used"); text2 = UNDEFINED_TEXT; }
            boolean g1 = text1 == null || UNDEFINED_TEXT.equals(text1), g2 = text2 == null || UNDEFINED_TEXT.equals(text2);
            if (!g1 || !g2) {
                boolean firstWins = !g1 && (g2 || confidenceScore1 >= confidenceScore2);
                double win = firstWins ? confidenceScore1 : confidenceScore2;
                boolean jaWins = "ja".equals(bareLanguage(firstWins ? languageCode1 : languageCode2));
                boolean kept = jaWins && jaReplaced && jaParakeet >= DUAL_PARAKEET_KEEP;
                if (win < DUAL_LOW_SCORE && !kept) {
                    android.util.Log.i("result", "two languages: the " + bareLanguage(firstWins ? languageCode1 : languageCode2)
                            + " row unsure (" + Math.round(win * 100) / 100.0 + ") and no sure Parakeet text: not used");
                    text1 = UNDEFINED_TEXT;
                    text2 = UNDEFINED_TEXT;
                }
            }
        }
        text1 = collapsedAnyEngine(careFixed(text1, languageCode1));   //magi.368
        text2 = collapsedAnyEngine(careFixed(text2, languageCode2));
        //magi.332: the Japanese row, when the service will take it (the higher score; WalkieTalkieService compares them)
        boolean gone1 = text1 == null || UNDEFINED_TEXT.equals(text1), gone2 = text2 == null || UNDEFINED_TEXT.equals(text2);
        if ("ja".equals(bareLanguage(languageCode1)) && !gone1 && (gone2 || confidenceScore1 >= confidenceScore2)) rememberContext(text1, languageCode1, confidenceScore1);
        else if ("ja".equals(bareLanguage(languageCode2)) && !gone2 && (gone1 || confidenceScore2 > confidenceScore1)) rememberContext(text2, languageCode2, confidenceScore2);
        nie.translator.rtranslator.tools.Timeline.recognised(System.currentTimeMillis(), text1, text2);   //magi.220
        //magi.414: the engine of this answer, for the listeners
        lastAnswerEngine = nothing(text1) && nothing(text2) ? "none" : answerEngine != null ? answerEngine
                : jaReplaced ? "whisper+parakeet" : "whisper";
        answerEngine = null;
        flowAnswering(nothing(text1) && nothing(text2) ? nie.translator.rtranslator.tools.FlowShadow.NOTHING : nie.translator.rtranslator.tools.FlowShadow.TEXT);
        try {
            for (RecognizerMultiListener callback : multiCallbacks) {
                callback.onSpeechRecognizedResult(text1, languageCode1, confidenceScore1, text2, languageCode2, confidenceScore2);
            }
        } finally {
            nie.translator.rtranslator.tools.FlowShadow.done();
        }
    }

    private void notifyError(int[] reasons, long value) {
        nie.translator.rtranslator.tools.Timeline.recognised(System.currentTimeMillis());   //magi.220: the part is answered
        lastAnswerEngine = "none";   //magi.414
        answerEngine = null;
        flowAnswering(nie.translator.rtranslator.tools.FlowShadow.ERROR);
        try {
            for (RecognizerListener callback : callbacks) {
                callback.onError(reasons, value);
            }
            for (RecognizerMultiListener callback : multiCallbacks) {
                callback.onError(reasons, value);
            }
        } finally {
            nie.translator.rtranslator.tools.FlowShadow.done();
        }
    }

    /** trial rustFlowShadow: the part being answered (recognizer thread), 0 once its answer went out */
    private long flowPart = 0;

    /** the answer now told belongs to the part taken last; a second answer finds 0 there (counted as not known) */
    private void flowAnswering(int answer) {
        nie.translator.rtranslator.tools.FlowShadow.answering(flowPart, answer);
        flowPart = 0;
    }


    //magi.166, setting "compare Gemini and Whisper": the part being compared and Gemini's text for it (recognizer thread)
    private DataContainer compareData;
    private String compareGemini, comparePrevious;
    /** magi.190: Gemini's (or Android's) job of the compared part, running beside Whisper; taken by notifyResult */
    @Nullable private java.util.concurrent.Future<String> compareGeminiJob;
    private boolean compareGeminiAndroid;
    private long compareGeminiDeadline;
    private int compareGen;
    private long compareAudioMs;

    /** magi.197: Whisper's prompt-like result was kept for the comparison instead of a second pass */
    private boolean compareKeptCopy = false;

    private void clearCompare() {
        java.util.concurrent.Future<String> job = compareGeminiJob;
        compareGeminiJob = null;
        if (job != null && !job.isDone()) job.cancel(true);   //its part was dropped or stopped: not wanted any more
        compareData = null;
        compareGemini = null;
        comparePrevious = null;
        compareKeptCopy = false;
    }

    /** Whisper's final text for the compared part (text[0], score[0]) becomes the picked one (AsrArbiter) */
    private void arbitrate(String[] text, double[] score, String languageCode) {
        arbitrate(text, score, languageCode, true);
    }

    /**
     * @param whisperInRecent Whisper's text was already added to the recent Japanese texts (one-language parts). Desk
     *                        check magi.202: a two-language part's Japanese row is not, and a Gemini pick removed the
     *                        last entry there, an earlier part's text
     */
    private void arbitrate(String[] text, double[] score, String languageCode, boolean whisperInRecent) {
        String gemini = compareGemini;
        String previous = comparePrevious;
        DataContainer data = compareData;
        long audioMs = compareAudioMs;
        boolean sameGen = compareGen == generation.get();
        clearCompare();
        if (!sameGen) { text[0] = UNDEFINED_TEXT; return; }   //stopped meanwhile: dropped (desk check magi.197: it was not)
        boolean whisperKept = text[0] != null && !UNDEFINED_TEXT.equals(text[0]);
        String w = whisperKept ? careFixed(text[0], languageCode) : null;
        String gf = careFixed(gemini, languageCode);
        java.util.List<String> names = new java.util.ArrayList<>();
        for (String e : NameHints.entries(NameHints.withDefaults(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getString(NameHints.KEY, "")))) names.add(NameHints.name(e));
        long voicedMs = data != null && data.data != null ? PhraseSplit.voicedMillis(data.data, Recorder.SAMPLE_RATE_CANDIDATES[0]) : audioMs;
        //magi.216: only for a short Gemini text Whisper did not confirm (the one case it decides; ~20 ms for 6 s)
        //magi.219: any length when Whisper gave nothing (device 12-09 17:52:45: Whisper dropped two noise parts, Gemini's
        //「おじさん、うん、これが、あ、」 went on to translation)
        double voicing = w == null && gf != null && !gf.trim().isEmpty() && data != null && data.data != null
                ? Voicing.periodicity(data.data, Recorder.SAMPLE_RATE_CANDIDATES[0]) : 0;
        boolean fromParakeet = compareFromParakeet;
        AsrArbiter.Pick p = AsrArbiter.pick(gf, w, score[0], audioMs, voicedMs, names, previous, voicing, !fromParakeet);
        String chosen = p.drop ? "drop" : p.gemini ? "gemini" : fromParakeet ? "parakeet" : "whisper";
        boolean agree = gf.equals(w);
        android.util.Log.i("asr_compare", "-> " + chosen + (voicing > 0 ? " voicing " + Math.round(voicing * 100) / 100.0 : "") + " (points gemini " + p.geminiPoints + " / whisper " + p.whisperPoints
                + ", score " + Math.round(score[0] * 100) / 100.0 + (agree ? ", same text" : "") + (p.why.isEmpty() ? "" : ", " + p.why) + "): gemini "
                + nie.translator.rtranslator.tools.PrivacyLog.text(gf) + " / whisper " + nie.translator.rtranslator.tools.PrivacyLog.text(w == null ? "(none)" : w));
        android.util.Log.i("metrics", "asr_pick pick=" + chosen + " agree=" + agree + " g=" + p.geminiPoints + " w=" + p.whisperPoints
                + " score=" + Math.round(score[0] * 100) / 100.0 + " audio_ms=" + audioMs + " voiced_ms=" + voicedMs + " why=" + (p.why.isEmpty() ? "-" : p.why.replace(' ', ',')));
        if (p.drop) {
            text[0] = UNDEFINED_TEXT;
        } else if (p.gemini && !agree) {
            text[0] = gemini;
            score[0] = 0;
            //Whisper's text is not what was kept: not the next part's prompt nor its word hints
            if (data != null) promptContext.forget(data.contextKey);
            synchronized (this) {
                if (whisperKept && whisperInRecent && !recentJa.isEmpty()) recentJa.pollLast();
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
        /** Gemini recognition started when the part arrived (setting geminiJaAsr), null: Whisper */
        private java.util.concurrent.Future<String> gemini;
        /** the recognizer's generation when this audio was handed in: changed by stop() / destroy() */
        private int gen;
        private String languageCode;
        private String languageCode2;
        private boolean neDual = false;
        // set when a 2-language detection chose Nepali and the audio is re-transcribed by the Nepali model
        private boolean reportAsMulti = false;
        private boolean neFirst = true;
        private double neScore = 0;
        private String otherCode;
        private String otherText;
        private double otherScore = 0;
        private int beamSize;
        /** the part's number in the trial rustFlowShadow (0: off) */
        private long flowPart;
        /** the recording this audio is a part of (0: none), see PromptContext */
        private int contextKey = 0;
        /** when this audio was queued (elapsedRealtime), for the queue wait in the log */
        private long queuedAtMs = SystemClock.elapsedRealtime();   //magi.396: set to when the audio was handed in
        /** transcribed again without the prompt (the first pass copied it) */
        private boolean noPrompt = false;
        /** magi.397: Parakeet's result of this two-language part, heard first (parakeetFirstDual), reused for the row */
        private ParakeetJa.Result parakeetFirst = null;
        /** what the Nepali model wrote for this two-language part, heard before Whisper (nepaliFirstInDual) */
        private ParakeetJa.Result nepaliFirst = null;
        /** it wrote nothing: no Nepali speech */
        private boolean notNepali() { return nepaliFirst != null && nepaliFirst.text.isEmpty(); }
        /** the same of VietASR for a Japanese and Vietnamese part (vietnameseFirstInDual) */
        private VietAsr.Result vietnameseFirst = null;
        /** setting speakerLanguage: what these models wrote before the Japanese one heard the part (ownLanguageFirst) */
        private ParakeetJa.Result nepaliEarly = null;
        private VietAsr.Result vietnameseEarly = null;
        private boolean notVietnamese() { return vietnameseFirst != null && vietnameseFirst.text.isEmpty(); }
        /** magi.250: Parakeet wrote nothing for this part (Whisper recognises it) */
        private boolean parakeetEmpty = false;
        /** magi.233: the first (prompted) pass's text and score, when it is transcribed again without the prompt */
        private String promptedText = null;
        private double promptedScore = -10;

        private DataContainer(float[] data, int beamSize, String languageCode){
            this.data = data;
            this.beamSize = beamSize;
            this.languageCode = languageCode;
        }

        private DataContainer(float[] data, int beamSize, String languageCode, String languageCode2){
            this.data = data;
            this.beamSize = beamSize;
            this.languageCode = languageCode;
            this.languageCode2 = languageCode2;
        }
    }

    // ===== MagiTranslator: memory pressure (spec v2 part 11) =====
    // ===== magi.488: speed measurement (tools.SpeedBench) =====
    /** the languages whose own model is downloaded and on: those are measured (Whisper is not) */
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
                if (parakeet != null && !before.contains("ja")) { parakeet.close(); parakeet = null; parakeetTried = false; }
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
     * Closes the optional Nepali Whisper sessions when nothing is being recognised; ensureNeModel() reloads them
     * on the next Nepali utterance. The base model stays loaded (it serves every language). Never waits.
     */
    /**
     * Asks for the Nepali Whisper sessions to be released when the recognizer is idle. Called from onTrimMemory /
     * onLowMemory on the main thread: recognition runs while holding {@code lock}, so waiting for the lock here
     * blocked the main thread for a whole utterance. The release now runs on the recognizer's own queue (after the
     * utterance in progress) and this returns at once: true when the Nepali model is loaded and a release was queued.
     */
    public boolean releaseIdleNeModel() {
        if ((neDecoderSession == null && parakeet == null && parakeetNe == null && vietAsr == null) || enqueueExecutor.isShutdown()) return false;   //racy read, only to skip an obviously useless request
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
            closeNeModel();
        }
    }

    /** the Nepali Whisper, under {@code lock} */
    private void closeNeModel() {
        if (neDecoderSession == null) return;
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        //magi.212: each closed on its own (one null or failing left the others open, and all were dropped)
        for (OrtSession sess : new OrtSession[]{neEncoderSession, neCacheInitSession, neDecoderSession}) {
            if (sess == null) continue;
            try { sess.close(); } catch (Exception e) {
                android.util.Log.w("recognizer", "Nepali Whisper release failed: " + e.getClass().getSimpleName());
            }
        }
        neEncoderSession = null;
        neCacheInitSession = null;
        neDecoderSession = null;
        neModelTried = false;   //allow the lazy reload
        memory.done("Nepali Whisper released");
    }
}
