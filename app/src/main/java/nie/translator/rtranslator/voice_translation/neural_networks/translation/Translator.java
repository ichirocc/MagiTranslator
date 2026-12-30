// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
/*
 * Copyright 2016 Luca Martino.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copyFile of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package nie.translator.rtranslator.voice_translation.neural_networks.translation;

import android.content.Context;
import android.icu.text.BreakIterator;
import android.os.Environment;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.collection.ArraySet;

import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.TurnRule;
import nie.translator.rtranslator.tools.gui.messages.Message;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.ErrorCodes;
import nie.translator.rtranslator.tools.MemoryGuard;
import nie.translator.rtranslator.tools.TextTools;
import nie.translator.rtranslator.tools.Tools;
import nie.translator.rtranslator.tools.gui.messages.GuiMessage;
import nie.translator.rtranslator.tools.nn.CacheContainerNative;
import nie.translator.rtranslator.tools.nn.TensorUtils;
import nie.translator.rtranslator.tools.nn.Utils;
import nie.translator.rtranslator.voice_translation.neural_networks.NeuralNetworkApi;
import nie.translator.rtranslator.voice_translation.neural_networks.NeuralNetworkApiResult;


public class Translator extends NeuralNetworkApi {
    public static final boolean LOG = true;
    public static final int NLLB = 0;
    public static final int NLLB_CACHE = 6;
    public static final int MADLAD = 3;
    public static final int MADLAD_CACHE = 5;
    public static final int MOZILLA = 7;
    public static final int HY_MT = 8;
    /** MagiTranslator focus languages: ja <-> ne, ja <-> vi. */
    public static final String[] FOCUS_LANGUAGES = {"ja", "ne", "vi"};
    private int mode = -1;
    private Tokenizer tokenizer;
    private final TurnRule turnRule = new TurnRule();
    private OrtEnvironment onnxEnv;
    private OrtSession encoderSession;
    private OrtSession decoderSession;
    private OrtSession cacheInitSession;
    private OrtSession embedAndLmHeadSession;
    private OrtSession embedSession;
    private LanguageDetector languageDetector;
    private final Map<String, String> nllbLanguagesCodes = new HashMap<>();
    private final Map<String, HyLanguageInfo> hyLanguagesInfo = new HashMap<>();
    private static final double EOS_PENALTY = 0.0;
    private static final double WORD_REWARD = 0.5;  //When this is > 0 the LENGTH_ALPHA should be 0, deactivating length normalization, because this already do that job, but it can also generate positive scores, which will break classic length normalization
    private static final float PATIENCE = 1.5F;
    private static final float LENGTH_ALPHA = 0.0F;  //The length penalty strength for length normalization of beams probabilities in beam search, 0 means no length normalization, 1 is similar of division by length, higher value will favourite longer results
    private static final double SIBLING_PENALTY = 0.2;
    /** a per-step beam search timing is logged only from this long */
    private static final long SLOW_STEP_LOG_MS = 50;
    private static final float PARTIAL_RESULT_MARGIN = 0.2F;
    @Nullable
    private GuiMessage lastInputText;
    @Nullable
    private GuiMessage lastOutputText;
    /** magi.441: lastInputText was read from a photo: translated line by line, also after a correction (main thread) */
    private boolean inputFromPhoto = false;

    public void setInputFromPhoto(boolean fromPhoto) { inputFromPhoto = fromPhoto; }

    public boolean isInputFromPhoto() { return inputFromPhoto; }
    /** magi.214: ja->ne turns Nano translated while there was no PLaMo yet; given to it when it is made */
    private final java.util.List<String[]> pendingJaNeTurns = new java.util.ArrayList<>();
    private volatile long currentResultID = 0;   //magi.177: taken only through incrementCurrentResultID() (synchronized)

    // ---- magi.176: draft first, corrected sentence later (translateDraftFirst) ----
    /** One planned translation of an utterance whose result ID was reserved up front (so another utterance cannot take it). */
    private static final class Plan {
        final long resultId;
        final boolean draftOnly;   //shown with isFinal=false, kept in pendingDrafts until confirmed or rewritten
        final Plan after;          //the draft this correction replaces (null for the draft itself)
        volatile boolean superseded;   //draft: the corrected sentence arrived before it started, so it never runs
        volatile boolean skipped;      //draft: it did not run
        Plan(long resultId, boolean draftOnly, Plan after) { this.resultId = resultId; this.draftOnly = draftOnly; this.after = after; }
    }

    /** magi.202: how long a draft-first utterance waits for proofreading before the draft is translated */
    private static final long EARLY_FIX_WAIT_MS = 900;
    /** desk check magi.203: glossary targets of up to this many words are required in Nano's answer, longer ones are hints */
    private static final int NANO_REQUIRED_MAX_WORDS = 2;

    /** magi.321: the glossary terms (hints) and the words Nano must write for {@code text}, as the live Nano path and
     *  the A/B comparison both give them (the A/B Nano had none: 古田 -> कुटा, 秀長 -> सुईचो on device 12-14 15:57) */
    private void nanoTerms(String textToTranslate, java.util.List<String> terms, java.util.List<String> required) {
        //magi.212: the glossary is loaded by the preload; when it was skipped (busy), the first sentence went
        //to Nano with no terms (おむつ / 車椅子 unpinned). Loaded here then (under the translation lock, as there)
        if (janeGlossary == null) {
            try { ensureJaneLibrary(); } catch (Exception e) { Log.w("jane", "glossary not loaded for Nano: " + e.getClass().getSimpleName()); }
        }
        nie.translator.rtranslator.jane.Glossary gl = janeGlossary;
        if (gl != null) for (nie.translator.rtranslator.jane.Glossary.Term t : gl.termsJaNe(textToTranslate, null, 8)) {
            terms.add(t.source + "=" + t.target);
            //all of them, the user's terms (mostly names) too: device magi.150 turned 古田 into फुकुदा; a miss
            //only sends the sentence to the usual path
            //desk check magi.203: a gloss (more than two words, e.g. 誤嚥 -> "खाना वा पानी श्वासनलीमा जानु", 118 of 394
            //built-in terms) is a hint in the prompt, not a word Nano must write as it is: required, Nano's
            //own wording of it was rejected (TERM_MISSING) and the sentence went to PLaMo (1-32 s)
            String head = (t.target.indexOf('(') >= 0 ? t.target.substring(0, t.target.indexOf('(')) : t.target).trim();
            //magi.207: a katakana source (a foreign name, place or dish: ビクラム, カトマンズ, ダルバート) is a hint too:
            //its Nepali spelling varies (बिक्रम / विक्रम) and one variant must not reject Nano's answer
            boolean katakanaSource = t.source.codePoints().allMatch(c -> (c >= 0x30A0 && c <= 0x30FF) || c == 0x30FB || c == 0xFF65);
            //magi.237: the glossary's own terms only (t.required): the user's 2151 terms are hints. Device 12-10 12:06-12:07:
            //Nano's right answers were rejected for हुनुहुन्छ / यस्तै रहनु and for आँखा, औँला, निधार (目, 指, 額 of 目指す
            //and 増額) and went to PLaMo (7-27 s each, the queue grew). Names are checked by NeNames (names below)
            //magi.239 desk check: a user term written as a name (古田さん) stays required: names of the user's dictionary
            //are not all registered names (NeNames checks only those and the built-in ones; magi.150 古田 -> फुकुदा)
            boolean must = t.required || nie.translator.rtranslator.voice_translation.neural_networks.voice.NeNames.asName(textToTranslate, t.source);
            if (must && !head.isEmpty() && !katakanaSource && head.split("\\s+").length <= NANO_REQUIRED_MAX_WORDS) required.add(t.target);
        }
    }

    /** magi.321: the names of {@code text} ({kanji, romaji}) with the user's name hints, for Nano */
    private java.util.List<String[]> nanoNames(String text) {
        return nie.translator.rtranslator.voice_translation.neural_networks.voice.NeNames.found(text,
                androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getString(nie.translator.rtranslator.voice_translation.neural_networks.voice.NameHints.KEY, ""));
    }

    /** magi.202: the Madlad rescue needs this much free Java heap (device 12-08 09:52: OutOfMemoryError at the 512 MB limit) */
    private static final long RESCUE_MIN_FREE_HEAP = 160L * 1024 * 1024;
    /** magi.438: the Madlad rescue is not tried on a longer text */
    static final int RESCUE_MAX_CHARS = 200;   //magi.439: 400 -> 200 (training side: a longer rescue is rarely kept)
    /** magi.202: the rescue's beam (4 before: four 256k-word logit rows on the Java heap at every step) */
    private static final int RESCUE_BEAM_SIZE = 2;

    private static final class PendingDraft {
        final String text, translated; final String[] synonyms; final TranslateListener.ResultType type;
        final CustomLocale in, out; @Nullable final TranslateListener listener;
        PendingDraft(String text, String translated, String[] synonyms, TranslateListener.ResultType type, CustomLocale in, CustomLocale out, @Nullable TranslateListener listener) {
            this.text = text; this.translated = translated; this.synonyms = synonyms; this.type = type; this.in = in; this.out = out; this.listener = listener;
        }
    }

    /** set by the translation worker around one translation (one worker: no race), null for an ordinary translate() */
    private volatile Plan activePlan;
    private final java.util.concurrent.ConcurrentHashMap<Long, PendingDraft> pendingDrafts = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ExecutorService fixWatcher = java.util.concurrent.Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "ja-fix-wait");
        t.setDaemon(true);
        return t;
    });

    /** the result ID of the translation running now (magi.177: every translation reserves one when it starts, a
     *  draft-first one when it is planned, so two never share an ID); the counter outside a translation */
    private long rid() {
        Plan p = activePlan;
        return p != null ? p.resultId : currentResultID;
    }
    //added/removed from any thread while results are delivered on the main thread: copy-on-write iteration
    private final java.util.concurrent.CopyOnWriteArrayList<TranslateListener> callbacks = new java.util.concurrent.CopyOnWriteArrayList<>();
    private android.os.Handler mainHandler;   // handler that can be used to post to the main thread
    private final Object lock = new Object();
    private final Object langResourcesLock = new Object();
    /**
     * Model switches (setTranslationStatus) and language loads (loadLanguageResources) each run on one thread in the
     * order they were asked for. They started a new thread per call and took their lock in whatever order those
     * threads reached it (a fair lock orders waiters, not callers): two quick changes could end on the older one.
     */
    private final java.util.concurrent.ExecutorService modelSwitchExecutor = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "modelSwitch");
        t.setDaemon(true);
        return t;
    });
    private final java.util.concurrent.ExecutorService resourceExecutor = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "languageResources");
        t.setDaemon(true);
        return t;
    });
    private final int EMPTY_BATCH_SIZE = 1;
    // text translations in flight (a counter: with two at once, the first to finish reset a boolean to false
    // while the second ran, and the translate button came back early); read from the UI thread
    private final java.util.concurrent.atomic.AtomicInteger translating = new java.util.concurrent.atomic.AtomicInteger();
    /** magi.290: the last created Translator's counter, read by the recognizer (translationBusy) */
    private static volatile java.util.concurrent.atomic.AtomicInteger translatingNow;
    {
        translatingNow = translating;
    }

    /** magi.290: a translation runs or waits: optional extra work on the recognizer thread (parakeet_tail's second
     *  encoder run, 7-10 s on 20-28 s parts) is skipped then, as it takes the same CPU (device 12-12: queue up to 99 s) */
    public static boolean translationBusy() {
        java.util.concurrent.atomic.AtomicInteger t = translatingNow;
        return t != null && t.get() > 0;
    }
    /** text-screen translations submitted and not finished (TranslationKeepAliveService runs while > 0) */
    private final java.util.concurrent.atomic.AtomicInteger textTranslating = new java.util.concurrent.atomic.AtomicInteger();
    private LanguageResourcesManager languageResourcesManager;


    public Translator(@NonNull Global global, int mode, boolean useMozillaForVoiceTranslation, boolean useTranslationDicts, GeneralListener initListener) {
        this.global = global;
        mainHandler = new android.os.Handler(Looper.getMainLooper());
        initializeNllbLanguagesCodes(global);
        initializeHyLanguagesInfo(global);

        setTranslationStatus(mode, useMozillaForVoiceTranslation, useTranslationDicts, initListener);
    }

    public void setTranslationStatus(int modelMode, boolean useMozillaForVoiceTranslation, boolean useTranslationDicts, GeneralListener listener){
        final Thread t = new Thread("textTranslation") {
            public void run() {
                //the model switch closes and creates the sessions a translation uses: never while one runs
                translationLock.lock();
                try {
                    runLocked();
                } finally {
                    translationLock.unlock();
                }
            }

            private void runLocked() {
                try {
                    int oldMode = Translator.this.mode;
                    Translator.this.mode = modelMode;
                    if(oldMode != modelMode) {
                        /** CLEANUP **/
                        if (oldMode != -1) {
                            // translation onnx model cleanup
                            onnxTranslationModelCleanup(oldMode);
                        }

                        /** INITIALIZATION **/
                        // translation onnx model initialization
                        if (mode != MOZILLA) {
                            if ((mode == MADLAD || mode == MADLAD_CACHE)
                                    && nie.translator.rtranslator.plamo.PlamoModels.usable(global.getFilesDir()) != null
                                    && nie.translator.rtranslator.plamo.PlamoEngine.loadLibrary()) {
                                //MagiTranslator: PLaMo translates ja<->ne, so Madlad (~1.7 GB) is not loaded now; the
                                //first translation that needs it loads it, as after a release on memory pressure
                                releasedMode = mode;
                                Translator.this.mode = -1;
                                android.util.Log.i("translation", "Madlad not loaded at start: PLaMo is installed");
                            } else {
                                releasedMode = -1;
                                try {
                                    onnxTranslationModelInitialization();
                                } catch (Exception initError) {
                                    //no half-loaded model stays selected: free what was created, and let the next
                                    //translation load the model again (as after a release on memory pressure)
                                    closeSessionsQuietly();
                                    Translator.this.mode = -1;
                                    releasedMode = modelMode;
                                    throw initError;
                                }
                            }
                        }
                    }

                    // translation resources update (or initialization) (N.B. mozilla models are translation resources)
                    if(languageResourcesManager != null) global.updateLanguages();  //if it is not the first start we update the languages before updating the resources

                    CustomLocale firstTextLanguage = global.getFirstTextLanguage(true);
                    CustomLocale secondTextLanguage = global.getSecondTextLanguage(true);
                    CustomLocale firstLanguage = global.getFirstLanguage(true);
                    CustomLocale secondLanguage = global.getSecondLanguage(true);
                    CustomLocale language = global.getLanguage(true);

                    //same lock as the language-change loads (loadLanguageResources): the two must not load/unload at once.
                    //Order translationLock -> langResourcesLock, as in the translation path.
                    synchronized (langResourcesLock) {
                        if(languageResourcesManager == null) {
                            languageResourcesManager = new LanguageResourcesManager(global, mode == MOZILLA, useMozillaForVoiceTranslation, useTranslationDicts,
                                    firstTextLanguage, secondTextLanguage, firstLanguage, secondLanguage);
                        }else{
                            languageResourcesManager.setStatus(mode == MOZILLA, useMozillaForVoiceTranslation, useTranslationDicts,
                                    firstTextLanguage, secondTextLanguage, firstLanguage, secondLanguage, language);
                        }
                    }

                    //eventual initialization of language detector (it must happen after the language resources initialization)
                    if(languageDetector == null) {
                        languageDetector = new LanguageDetector();
                        languageDetector.initialize(global, languageResourcesManager);
                    }
                    if (listener != null) mainHandler.post(() -> listener.onSuccess());   //magi.214: null-safe as loadLanguageResources
                } catch (Exception e) {
                    e.printStackTrace();
                    if (listener != null) mainHandler.post(() -> listener.onFailure(new int[]{ErrorCodes.ERROR_LOADING_MODEL},0));
                }
            }
        };
        modelSwitchExecutor.execute(t);   //in call order (each new Thread could take the lock out of order)
    }

    // ===== MagiTranslator: Japanese <-> Nepali direct translation =====
    private static final int JA_NE_BEAM_SIZE = 4;
    private static boolean isJaNePair(CustomLocale in, CustomLocale out) {
        String a = in.getCode(), b = out.getCode();
        return ("ja".equals(a) && "ne".equals(b)) || ("ne".equals(a) && "ja".equals(b));
    }

    // per-thread: internal jane candidate / back-translation calls must not notify the UI (was a shared flag)
    private static final ThreadLocal<Boolean> SILENT = new ThreadLocal<>();
    // when set (by the jane backend), executeCacheDecoder appends the beam N-best token sequences here
    private static final ThreadLocal<List<int[]>> NBEST = new ThreadLocal<>();
    // beam used by the jane backend, refreshed on every call (the backend lambda is cached)
    private volatile int janeBeamSize = JA_NE_BEAM_SIZE;
    // serialises translations: model switching and jane calls share the ONNX sessions
    private final java.util.concurrent.locks.ReentrantLock translationLock = new java.util.concurrent.locks.ReentrantLock(true);
    // per-request cancellation (SPEC v2 part 3 §16.5): one scope per RTranslatorMode
    private final TranslationCancellation cancellation = new TranslationCancellation(Global.RTranslatorMode.values().length);
    // ticket of the request holding translationLock; read by the encoder/decoder for RunOptions and step checks
    @Nullable
    private volatile TranslationCancellation.Ticket currentTicket;

    /**
     * Cancels the translations of a mode submitted until now (running and queued). Their results and errors
     * are never delivered. Safe on the main thread: it never waits for the running inference.
     */
    public void cancelTranslations(Global.RTranslatorMode rtranslatorMode) {
        cancellation.cancelScope(rtranslatorMode.ordinal());
    }

    /** ORT RunOptions of the running request (terminate flag = cancellation); null outside a request. */
    @Nullable
    private OrtSession.RunOptions runOpts() {
        TranslationCancellation.Ticket t = currentTicket;
        return t == null ? null : t.runOptions();
    }

    // the translations run one at a time anyway (translationLock): one worker takes them in submission order
    private final java.util.concurrent.ExecutorService translationExecutor = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "textTranslation");
        t.setDaemon(true);
        return t;
    });
    private boolean currentRequestCancelled() {
        TranslationCancellation.Ticket t = currentTicket;
        return t != null && t.isCancelled();
    }
    @Nullable
    private volatile nie.translator.rtranslator.jane.JaNeTranslator janeTranslator;
    // identity of files/jane_glossary.tsv when janeTranslator was built: an edited file is picked up
    // on the next translation instead of only after an app restart
    @Nullable
    private String janeGlossaryStamp;

    // ===== PLaMo 3 Translate (on-device LLM, ja <-> ne): used before Madlad when installed and its license accepted =====
    @Nullable
    private nie.translator.rtranslator.jane.Glossary janeGlossary;
    @Nullable
    private nie.translator.rtranslator.jane.PhraseBook janePhraseBook;
    private volatile nie.translator.rtranslator.jane.PhraseBook builtinPhraseBook;   //assets/jane/phrases_builtin.tsv, read once (again after an edit)

    /** Built-in phrases (sentences the models are known to get wrong); the user's dictionary is asked first. */
    private nie.translator.rtranslator.jane.PhraseBook builtinPhrases() {
        long g = overlayCheck();
        if (builtinPhraseBook != null) return builtinPhraseBook;
        nie.translator.rtranslator.jane.PhraseBook book = new nie.translator.rtranslator.jane.PhraseBook();
        try (java.io.Reader r = builtinAsset(nie.translator.rtranslator.jane.DictOverlay.PHRASES_JA_NE)) {
            nie.translator.rtranslator.jane.UserDictionary.Parsed p = nie.translator.rtranslator.jane.UserDictionary.parse(r);
            nie.translator.rtranslator.jane.UserDictionary.apply(p, null, book);
            android.util.Log.i("jane", "built-in phrases loaded: " + p);
        } catch (Exception e) {
            android.util.Log.w("jane", "built-in phrases not loaded", e);   //translation works without them
        }
        synchronized (overlayLock) { if (overlayStill(g)) builtinPhraseBook = book; }
        return book;
    }
    static final String BUILTIN_PHRASES_ASSET = "jane/phrases_builtin.tsv";
    static final String BUILTIN_VI_PHRASES_ASSET = "jane/phrases_ja_vi.tsv";
    private volatile nie.translator.rtranslator.jane.ViPhrases builtinViPhraseBook;

    /** magi.207: Japanese -> Vietnamese whole-sentence phrases, read once (an empty book when the asset is missing) */
    private nie.translator.rtranslator.jane.ViPhrases builtinViPhrases() {
        long g = overlayCheck();
        nie.translator.rtranslator.jane.ViPhrases b = builtinViPhraseBook;
        if (b != null) return b;
        try (java.io.Reader r = builtinAsset(nie.translator.rtranslator.jane.DictOverlay.PHRASES_JA_VI)) {
            b = nie.translator.rtranslator.jane.ViPhrases.load(r);
            android.util.Log.i("jane", "built-in phrases loaded: " + b);
        } catch (Exception e) {
            android.util.Log.w("jane", "built-in ja-vi phrases not loaded: " + e.getClass().getSimpleName());
            try { b = nie.translator.rtranslator.jane.ViPhrases.load(new java.io.StringReader("")); } catch (java.io.IOException ignored) { return null; }
        }
        synchronized (overlayLock) { if (overlayStill(g)) builtinViPhraseBook = b; }
        return b;
    }
    static final String[] BUILTIN_TERMS_ASSETS = {"jane/terms_builtin_ja_ne.tsv", "jane/terms_builtin_ne_ja.tsv"};
    /** the Nepali side of a dictionary's entries (terms ja->ne and phrases: the target; terms ne->ja: the source) */
    private static void nepaliSides(nie.translator.rtranslator.jane.UserDictionary.Parsed p, List<String> out) {
        if (p.kind == nie.translator.rtranslator.jane.UserDictionary.Kind.ASR_PRIORITY
                || p.kind == nie.translator.rtranslator.jane.UserDictionary.Kind.MY_WORDS) return;   //magi.350: no Nepali; the word table: its rows are few
        boolean neSource = p.kind == nie.translator.rtranslator.jane.UserDictionary.Kind.NE_JA_TERMS;
        for (nie.translator.rtranslator.jane.UserDictionary.Entry e : p.entries) out.add(neSource ? e.source : e.target);
    }

    private volatile List<nie.translator.rtranslator.jane.UserDictionary.Parsed> builtinTermsParsed;   //read once (again after an edit)

    /** an asset dictionary with the user's changes made in Settings (DictOverlay); IOException when it cannot be read */
    private java.io.Reader builtinAsset(nie.translator.rtranslator.jane.DictOverlay.Dict d) throws java.io.IOException {
        java.io.Reader r = nie.translator.rtranslator.jane.DictOverlay.open(d.id, global.getAssets().open(d.path));
        if (r == null) throw new java.io.FileNotFoundException(d.path);
        return r;
    }

    private volatile long overlayGeneration = Long.MIN_VALUE;

    /** the built-in dictionaries read again after the user changed one (Settings, DictOverlay) */
    private final Object overlayLock = new Object();

    /** clears the caches when the overlay changed; returns the generation a loader is about to read */
    private long overlayCheck() {
        synchronized (overlayLock) {
            long g = nie.translator.rtranslator.jane.DictOverlay.generation();
            if (g == overlayGeneration) return g;
            builtinPhraseBook = null;
            builtinViPhraseBook = null;
            builtinTermsParsed = null;
            extraNeJaParsed = null;
            jaViTermList = null;
            overlayGeneration = g;
            return g;
        }
    }

    /** a loader's result may be cached only when no edit was saved while it read (else the next call reads again) */
    private boolean overlayStill(long g) {
        return nie.translator.rtranslator.jane.DictOverlay.generation() == g;
    }

    /** magi.340: Nepali words PLaMo mistranslated (ne -> ja hints only, not for speech recognition) */
    static final String EXTRA_NE_JA_TERMS_ASSET = "jane/terms_extra_ne_ja.tsv";
    private volatile List<nie.translator.rtranslator.jane.UserDictionary.Entry> extraNeJaParsed;   //read once (again after an edit)

    private List<nie.translator.rtranslator.jane.UserDictionary.Entry> extraNeJaTerms() {
        long g = overlayCheck();
        List<nie.translator.rtranslator.jane.UserDictionary.Entry> done = extraNeJaParsed;
        if (done != null) return done;
        List<nie.translator.rtranslator.jane.UserDictionary.Entry> out = new ArrayList<>();
        try (java.io.Reader r = builtinAsset(nie.translator.rtranslator.jane.DictOverlay.TERMS_EXTRA_NE_JA)) {
            nie.translator.rtranslator.jane.UserDictionary.Parsed p = nie.translator.rtranslator.jane.UserDictionary.parse(r);
            if (p.kind == nie.translator.rtranslator.jane.UserDictionary.Kind.NE_JA_TERMS) out.addAll(p.entries);
        } catch (Exception e) {
            android.util.Log.w("jane", "extra ne->ja hints not loaded", e);
        }
        synchronized (overlayLock) { if (overlayStill(g)) extraNeJaParsed = out; }
        return out;
    }

    /** Built-in term lists (medical and care words the models mistranslate); empty when an asset is unreadable. */
    private List<nie.translator.rtranslator.jane.UserDictionary.Parsed> builtinTerms() {
        long g = overlayCheck();
        List<nie.translator.rtranslator.jane.UserDictionary.Parsed> done = builtinTermsParsed;
        if (done != null) return done;
        List<nie.translator.rtranslator.jane.UserDictionary.Parsed> out = new ArrayList<>();
        for (nie.translator.rtranslator.jane.DictOverlay.Dict asset : new nie.translator.rtranslator.jane.DictOverlay.Dict[]{
                nie.translator.rtranslator.jane.DictOverlay.TERMS_JA_NE, nie.translator.rtranslator.jane.DictOverlay.TERMS_NE_JA}) {
            try (java.io.Reader r = builtinAsset(asset)) {
                nie.translator.rtranslator.jane.UserDictionary.Parsed p = nie.translator.rtranslator.jane.UserDictionary.parse(r);
                if (p.kind == nie.translator.rtranslator.jane.UserDictionary.Kind.PHRASES) continue;   //terms only
                out.add(p);
                android.util.Log.i("jane", "built-in terms loaded: " + p);
            } catch (Exception e) {
                android.util.Log.w("jane", "built-in terms not loaded: " + asset.path, e);
            }
        }
        synchronized (overlayLock) { if (overlayStill(g)) builtinTermsParsed = out; }
        return out;
    }
    /** magi.319 (device 12-14 13:56/13:58): a Nepali row the detector read as another language (hi) took words from
     *  the Japanese history (पोज युरो -> ポーズはユーロビジョンソングです): that text is translated without history */
    private volatile String noHistoryText;
    public void noHistoryFor(String text) { noHistoryText = text; }
    @Nullable
    private volatile nie.translator.rtranslator.jane.PlamoTranslator plamoTranslator;
    @Nullable
    private nie.translator.rtranslator.plamo.PlamoEngine plamoEngine;
    @Nullable
    private java.io.File plamoModelFile;
    @Nullable
    private String plamoAdapterStamp;
    /** the adapter the user was told about (it does not fit the model), so that it is said once a run */
    @Nullable
    private String plamoUnfitTold;
    /** Nepali texts of the dictionaries (built-in terms, the user's terms and phrases): PLaMo's draft datastore for ja->ne */
    private volatile List<String> plamoNeTexts;
    private String plamoDatastoreStamp;
    /** per slot: prompt + translation tokens (PFML3 header, history, glossary, text, output) */
    private static final int PLAMO_CONTEXT_TOKENS = 2048;

    /** The encrypted personal model's version when the adapter came from one (Built with PLaMo), else "". */
    /** a translation made in several model calls: their sums (the figures before it in the line are the last call's) */
    static String allCalls(long[] a) {
        return a == null || a.length < 6 || a[0] < 2 ? "" : " allCalls=" + a[0] + " allPrompt=" + a[1] + " allReused=" + a[2] + " allGenerated=" + a[3]
                + " allPromptMs=" + a[4] / 1000 + " allGenMs=" + a[5] / 1000;
    }

    private static String personalModelTag(java.io.File filesDir) {
        String v = nie.translator.rtranslator.plamo.PersonalModelCrypto.installedVersion(filesDir);
        return v == null ? "" : ", personal model " + v + ", Built with PLaMo";
    }

    /** magi.296: PLaMo's state for ja-vi in one line (license, installed variants, adapter), for the log */
    private String plamoViStatus() {
        java.io.File fd = global.getFilesDir();
        boolean license = nie.translator.rtranslator.plamo.PlamoModels.isLicenseAccepted(fd);
        StringBuilder inst = new StringBuilder();
        for (nie.translator.rtranslator.plamo.PlamoModels.Variant v : nie.translator.rtranslator.plamo.PlamoModels.Variant.values())
            if (nie.translator.rtranslator.plamo.PlamoModels.isInstalled(fd, v)) inst.append(inst.length() > 0 ? "+" : "").append(v.name());
        boolean adapter = nie.translator.rtranslator.plamo.PlamoModels.adapter(fd) != null;
        String verdict = !license ? "license not accepted" : inst.length() == 0 ? "model not installed"
                : "usable";
        return verdict + " (license " + (license ? "accepted" : "not accepted") + ", installed " + (inst.length() == 0 ? "none" : inst)
                + ", adapter " + (adapter ? "yes" : "no") + ")";
    }

    /** magi.294: PLaMo serves Japanese <-> Vietnamese in place of HY-MT (installed, usable, no personal adapter) */
    private boolean plamoForJaVi() {
        //magi.296 (owner 12-12): the personal adapter in use is trained on Nepali and Vietnamese: it no longer blocks ja-vi
        return nie.translator.rtranslator.plamo.PlamoModels.usable(global.getFilesDir()) != null;
    }

    /**
     * magi.294: Japanese <-> Vietnamese by PLaMo 3 Translate, the bare PFML3 prompt (no history, no glossary), in the
     * retry slot (the ja-ne conversation slots stay warm). Measured on a PC (0.8B Q4_K_M, 60 sentences of the ja-vi
     * phrase table, one reference): ja->vi chrF++ 41.3, vi->ja 46.2, about 0.5 s a sentence on 4 threads, where HY-MT
     * took 20-68 s a sentence on the phone (device magi.287). Null when PLaMo cannot run it (HY-MT then translates).
     * Under translationLock.
     */
    private volatile java.util.List<String[]> jaViTermList;

    /** magi.470: the Vietnamese speaker's last question, read by a short Japanese answer (conversation modes only) */
    private final nie.translator.rtranslator.jane.ViAnswer viAnswer = new nie.translator.rtranslator.jane.ViAnswer();

    /** magi.304: the built-in ja->vi terms (jane/terms_builtin_ja_vi.tsv) found in a Japanese text, as PLaMo glossary hints */
    private java.util.List<nie.translator.rtranslator.jane.Glossary.Term> jaViTerms(String text, String src) {
        if (!"ja".equals(src) || text == null) return new java.util.ArrayList<>();
        long g = overlayCheck();
        java.util.List<String[]> list = jaViTermList;
        if (list == null) {
            list = new java.util.ArrayList<>();
            try (java.io.BufferedReader r = new java.io.BufferedReader(builtinAsset(nie.translator.rtranslator.jane.DictOverlay.TERMS_JA_VI))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("#")) continue;
                    String[] f = line.split("\t");
                    if (f.length >= 2 && !f[0].trim().isEmpty() && !f[1].trim().isEmpty()) list.add(new String[]{f[0].trim(), f[1].trim()});
                }
            } catch (java.io.IOException e) {
                Log.w("plamo_vi", "ja-vi terms not read: " + e.getMessage());
            }
            synchronized (overlayLock) { if (overlayStill(g)) jaViTermList = list; }
        }
        return nie.translator.rtranslator.jane.Glossary.longestHints(text, list);
    }

    /** what PLaMo and Nano read for a ja<->vi text: "có đau đâu" as "không đau đâu", 8時10分前 as 7時50分 */
    private static String jaViRead(String text, String src) {
        return "ja".equals(src) ? nie.translator.rtranslator.jane.JaNumberPhrases.closed(nie.translator.rtranslator.jane.JaNumberPhrases.forVietnamese(nie.translator.rtranslator.jane.JaNormalizer.dropUnread(text))) : nie.translator.rtranslator.jane.ViNormalizer.forViJa(text);
    }

    /** the words of a ja<->vi text that PLaMo and Nano are given with their translation */
    private java.util.List<nie.translator.rtranslator.jane.Glossary.Term> jaViHints(String read, String src, String tgt) {
        return nie.translator.rtranslator.jane.FixedTerms.add(src, tgt, read, jaViTerms(read, src));
    }

    private volatile nie.translator.rtranslator.jane.SharedHints sharedHints;   //read once: the lists as they are installed

    /** high-accuracy mode: the words of {@code read} the larger model outside the phone is given with it, {source, target};
     *  never one of the user's own (SharedHints). Empty: none, or the lists could not be read (the sentence goes alone) */
    public java.util.List<String[]> sharedHints(String src, String tgt, String read) {
        try {
            nie.translator.rtranslator.jane.SharedHints s = sharedHints;
            if (s == null) {
                try (java.io.Reader a = shippedAsset(nie.translator.rtranslator.jane.DictOverlay.TERMS_JA_NE); java.io.Reader b = shippedAsset(nie.translator.rtranslator.jane.DictOverlay.TERMS_NE_JA);
                     java.io.Reader c = shippedAsset(nie.translator.rtranslator.jane.DictOverlay.TERMS_EXTRA_NE_JA); java.io.Reader d = shippedAsset(nie.translator.rtranslator.jane.DictOverlay.TERMS_JA_VI)) {
                    sharedHints = s = new nie.translator.rtranslator.jane.SharedHints(a, b, c, d);
                }
            }
            nie.translator.rtranslator.jane.PlamoTranslator pt = plamoTranslator;
            return s.of(src, tgt, read, jaVi(src, tgt) ? jaViHints(read, src, tgt) : pt == null ? new java.util.ArrayList<>() : pt.terms(src, read));
        } catch (java.io.IOException | RuntimeException e) {
            Log.w("bigtr", "no hints with the sentence: " + e.getClass().getSimpleName());
            return new java.util.ArrayList<>();
        }
    }

    private java.io.Reader shippedAsset(nie.translator.rtranslator.jane.DictOverlay.Dict d) throws java.io.IOException {
        return new java.io.InputStreamReader(global.getAssets().open(d.path), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** magi.337: sentences of a Japanese or Vietnamese text (after 。？！?!.) */
    static int sentences(String t) {
        int k = 0;
        //magi.340 (desk check): a decimal point (37.5度, 1.000) and a pause (Ừ... được) are not a sentence end
        for (String x : (t == null ? "" : t).split("(?<=[。？！?!])|(?<=[^.]\\.)(?![\\d.])")) if (!x.trim().isEmpty() && !x.trim().matches("[\\d.]+")) k++;
        return k;
    }

    /** setting viBothDoubtful (trial, off): see where it is read, after PLaMo's vi->ja answer */
    public static final String KEY_VI_BOTH_DOUBTFUL = "viBothDoubtful";
    /** magi.414 setting plamoViDraft (on by default): ja<->vi by PLaMo shows its text while it is written, as ja<->ne does */
    public static final String KEY_PLAMO_VI_DRAFT = "plamoViDraft";

    /** magi.414: result IDs whose first engine (PLaMo) was tried and not used, so another engine answered; for the
     *  "timeline" log line (outcome=fallback). The last few only */
    private final java.util.ArrayDeque<Long> fallbackIds = new java.util.ArrayDeque<>();

    private void noteFallback(long resultId) {
        synchronized (fallbackIds) {
            fallbackIds.addLast(resultId);
            while (fallbackIds.size() > 16) fallbackIds.pollFirst();
        }
    }

    /** magi.414: whether the result with this ID came from another engine after PLaMo's answer was not used */
    /** how long each of the last requests waited for the translation worker, by result id (for the timeline line) */
    private final java.util.LinkedHashMap<Long, Long> waitedById = new java.util.LinkedHashMap<>();

    /** the time the request of this result waited for the worker before its translation began, -1: not known */
    public long waitedMs(long resultId) {
        synchronized (waitedById) {
            Long w = waitedById.get(resultId);
            return w == null ? -1 : w;
        }
    }

    public boolean wasFallback(long resultId) {
        synchronized (fallbackIds) { return fallbackIds.contains(resultId); }
    }

    /** magi.414: Japanese and Vietnamese, either way round */
    static boolean jaVi(String a, String b) {
        return ("ja".equals(a) && "vi".equals(b)) || ("vi".equals(a) && "ja".equals(b));
    }

    /** @param draft magi.414: gets the text so far while it is written (cleaned as the result is), null: none */
    @Nullable
    private String translateJaViWithPlamo(String text, String src, String tgt, @Nullable java.util.function.Consumer<String> draft) {
        java.io.File model = nie.translator.rtranslator.plamo.PlamoModels.usable(global.getFilesDir());
        if (model == null) return null;
        try {
            if (preparePlamo(model) == null || plamoEngine == null) return null;   //memory short
            long t0 = android.os.SystemClock.elapsedRealtime();
            //what the model reads: set phrases it misreads, written so that it reads them right (8時10分前 -> 7時50分, thứ ba -> thứ Ba)
            String read = jaViRead(text, src);
            String prompt = nie.translator.rtranslator.jane.PlamoPrompt.build(src, tgt, read, null, jaViHints(read, src, tgt), "ja".equals(tgt));
            int maxTokens = 48 + 2 * read.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;   //bounds a looping output
            if ("ja".equals(tgt) && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                    .getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.TIGHT_JA_CAP_KEY, false))   //magi.351
                maxTokens = nie.translator.rtranslator.jane.PlamoTranslator.maxTokens(read, true, true);
            //magi.337: the times the Japanese says one phrase in a row (走る、走る、走る): the loop guard lets the Vietnamese repeat it
            //high-accuracy mode (setting bigTr, off by default): the larger model outside the phone first, the phone's own when it gives nothing
            nie.translator.rtranslator.jane.PlamoTranslator.Remote far = nie.translator.rtranslator.jane.PlamoTranslator.remote;
            if (ruling()) far = nie.translator.rtranslator.jane.PlamoTranslator.only.get();
            String out = far == null ? null : far.complete(src, tgt, read, null);
            if (ruling() && (out == null || out.trim().isEmpty())) return null;
            if (out != null && out.trim().isEmpty()) out = null;
            //a number changed or a "not" lost: the larger model would say the same again, so the phone's own translates the sentence
            if (!ruling() && out != null && (nie.translator.rtranslator.jane.SafetyCheck.find(src, tgt, text, out) != null || "ja".equals(src)
                    && !"ok".equals(nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoViCheck.numbers(read, out)))) {
                Log.i("plamo_vi", "the larger model's answer failed a check: the phone's own used");
                out = null;
            }
            if (out == null) out = plamoEngine.complete(nie.translator.rtranslator.jane.PlamoTranslator.SLOT_RETRY, prompt, maxTokens,
                    draft == null ? null : part -> draft.accept(nie.translator.rtranslator.jane.PlamoPrompt.clean(
                            java.text.Normalizer.normalize(part, java.text.Normalizer.Form.NFC))),   //as PlamoTranslator.complete
                    "ja".equals(src) ? nie.translator.rtranslator.jane.ir.Traps.jaRepeats(text) : 0,
                    nie.translator.rtranslator.jane.PlamoPrompt.STOPS);
            out = out == null ? "" : out.trim();
            if ("ja".equals(tgt)) out = nie.translator.rtranslator.jane.AddedDay.without(text, out);   //magi.494: 1日1錠 only when a day was spoken of
            Log.i("plamo_vi", src + "->" + tgt + " in " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms: "
                    + nie.translator.rtranslator.tools.PrivacyLog.text(out.isEmpty() ? "(none)" : out));
            if (out.isEmpty()) return null;
            //magi.337 (as ja<->ne): fewer sentences than the source (the second one dropped): HY-MT instead
            if (sentences(text) >= 2 && sentences(out) < sentences(text)) {
                //magi.408 (setting latencyGuards; device 12-20 09:40:46): HY-MT took 36.5 s and made up a sentence while the
                //recognition queue waited. PLaMo's shorter answer is kept
                if (androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean(nie.translator.rtranslator.voice_translation.neural_networks.voice.Recorder.KEY_LATENCY_GUARDS, false)) {
                    Log.i("plamo_vi", "sentence dropped: PLaMo's answer kept (latencyGuards)");
                    return out;
                }
                Log.i("plamo_vi", "sentence dropped: HY-MT used"); return null;
            }
            //magi.300: a number of the Japanese lost in the Vietnamese (the check Nano's answers get): HY-MT instead
            if ("ja".equals(src)) {
                String n = nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoViCheck.numbers(read, out);
                if (!"ok".equals(n)) { Log.i("plamo_vi", n + ": HY-MT used"); return null; }
            }
            //magi.642: a list sentence (マカオ、マニラ、トマト、ピザ。) lost an item: drawn once more, kept only with every item
            if (!ruling() && "ja".equals(src) && nie.translator.rtranslator.jane.ListItems.dropped(text, out, "vi")) {
                String listAgain = plamoEngine.draw(nie.translator.rtranslator.jane.PlamoTranslator.SLOT_RETRY, prompt, maxTokens, 0.4f, 1,
                        nie.translator.rtranslator.jane.PlamoPrompt.STOPS);
                listAgain = listAgain == null ? "" : listAgain.trim();
                boolean all = !listAgain.isEmpty() && !nie.translator.rtranslator.jane.ListItems.dropped(text, listAgain, "vi");
                Log.i("plamo_vi", "list item lost: translated once more, " + (all ? "used" : "no better"));
                if (all) out = listAgain;
            }
            //setting safetyCheck: the unit of a number changed, or a prohibition lost its "not": drawn once more, and kept only
            //when that one is right. Still wrong: the mark "to be checked" is put at the end of the translation
            if (!ruling() && safetyWrong(text, src, tgt, out) != null) {
                String again = plamoEngine.draw(nie.translator.rtranslator.jane.PlamoTranslator.SLOT_RETRY, prompt, maxTokens, 0.4f, 1,
                        nie.translator.rtranslator.jane.PlamoPrompt.STOPS);
                again = again == null ? "" : again.trim();
                if ("ja".equals(tgt)) again = nie.translator.rtranslator.jane.AddedDay.without(text, again);
                boolean right = !again.isEmpty() && sentences(again) >= sentences(out) && safetyWrong(text, src, tgt, again) == null
                        && (!"ja".equals(src) || "ok".equals(nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoViCheck.numbers(read, again)));
                Log.i("plamo_vi", "safety check: translated once more, " + (right ? "used" : "no better"));
                if (right) out = again;
            }
            return out;
        } catch (Exception | OutOfMemoryError | UnsatisfiedLinkError e) {
            Log.w("plamo_vi", "not translated (" + e.getClass().getSimpleName() + "): HY-MT used");
            return null;
        }
    }

    /** setting safetyCheck, ja <-> vi: what is wrong with the translation (SafetyCheck), null when nothing or switched off */
    @Nullable
    private String safetyWrong(String text, String src, String tgt, String out) {
        //the preference, not the jane.* property: that one is set with the ja <-> ne library, which this pair does not load
        return jaVi(src, tgt) && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                .getBoolean(nie.translator.rtranslator.jane.SafetyCheck.KEY, false)
                ? nie.translator.rtranslator.jane.SafetyCheck.wrong(src, tgt, text, out) : null;
    }

    /** Opens PLaMo and applies the dictionaries' drafts and the personal adapter; null when memory is short. Under translationLock. */
    @Nullable
    private nie.translator.rtranslator.jane.PlamoTranslator preparePlamo(java.io.File model) throws Exception {
        if (plamoEngine == null || !model.equals(plamoModelFile)) {
            closePlamo();
            if (!MemoryGuard.hasRoomFor(global, model.length())) return null;   //Madlad instead of the low-memory killer
            nie.translator.rtranslator.plamo.PlamoEngine.callLog = line -> Log.i("plamo_call", line);
            nie.translator.rtranslator.jane.PlamoTranslator.partsLog = line -> Log.i("plamo_call", line);   //magi.427
            nie.translator.rtranslator.plamo.PlamoEngine.contention = nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer::isActive;   //magi.212
            nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
            plamoEngine = nie.translator.rtranslator.plamo.PlamoEngine.open(model, 0, PLAMO_CONTEXT_TOKENS);
            memory.done("PLaMo opened");
            plamoEngine.setCancelCheck(this::currentRequestCancelled);   //a cancelled request stops generating at the next token
            plamoModelFile = model;
            plamoTranslator = null;
            plamoAdapterStamp = null;
            plamoDatastoreStamp = null;
        }
        //drafts for ja->ne from the dictionaries' Nepali (REST): the translation is unchanged, only faster
        List<String> neTexts = plamoNeTexts;
        if (neTexts != null && !java.util.Objects.equals(janeGlossaryStamp, plamoDatastoreStamp)) {
            plamoEngine.setDatastore(0, neTexts);
            //magi.275: the retry slot too: with Nano on, PLaMo's ja->ne translations are its fallbacks, run there without the
            //conversation (device 12-12: slot=2, 3-9% of drafts accepted from the prompt alone). A ne->ja retry finds no
            //Nepali n-gram to draft from; the engine keeps drafts only while they are faster. The output is unchanged (REST)
            plamoEngine.setDatastore(nie.translator.rtranslator.jane.PlamoTranslator.SLOT_RETRY, neTexts);
            plamoDatastoreStamp = janeGlossaryStamp;
            Log.i("plamo", "draft datastore: " + neTexts.size() + " Nepali texts");
        }
        //personal adapter (imported in Settings): applied when it appears or changes, removed when deleted
        java.io.File adapter = nie.translator.rtranslator.plamo.PlamoModels.adapter(global.getFilesDir());
        String stamp = adapter == null ? "none" : adapter.lastModified() + ":" + adapter.length();
        if (!stamp.equals(plamoAdapterStamp)) {
            boolean ok = plamoEngine.setAdapter(adapter, 1.0f);
            if (!ok && adapter != null) {
                Log.w("plamo", "personal adapter does not fit this model: not used");
                //an adapter of the 0.8B model never fits the 2B one (typed text): not said while the 0.8B one is there to use it
                if (nie.translator.rtranslator.plamo.PlamoModels.tellUnfit(global.getFilesDir(), model) && !stamp.equals(plamoUnfitTold)) {
                    plamoUnfitTold = stamp;
                    mainHandler.post(() -> android.widget.Toast.makeText(global, global.getString(nie.translator.rtranslator.R.string.personal_model_unfit), android.widget.Toast.LENGTH_LONG).show());
                }
                plamoEngine.setAdapter(null, 0f);
            } else {
                //magi.305: the device log could not tell whether the personal adapter was in use
                Log.i("plamo", adapter == null ? "personal adapter: none"
                        : "personal adapter: applied (" + adapter.getName() + personalModelTag(global.getFilesDir()) + ", " + (adapter.length() >> 10) + " KB, "
                        + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).format(new java.util.Date(adapter.lastModified())) + ")");
            }
            plamoAdapterStamp = stamp;
            plamoTranslator = null;   //history computed with the other weights
            plamoAdapterFits = ok;
            openPlamoReader(model, adapter);
        } else if (nie.translator.rtranslator.plamo.tpu.PlamoTpuReader.again(global)) {
            openPlamoReader(model, adapter);
        }
        nie.translator.rtranslator.jane.PlamoTranslator pt = plamoTranslator;
        if (pt == null) {
            pt = new nie.translator.rtranslator.jane.PlamoTranslator(plamoEngine, janeGlossary);
            pt.setBacklog(() -> translating.get() > 2);   //the running one and two or more waiting
            pt.setPhraseBook(janePhraseBook);
            pt.setRescue(this::madladRescue);   //Madlad 3B int4, only for a translation with a critical problem
            //magi.214: the turns Nano translated before PLaMo existed (they were missing from its conversation)
            synchronized (pendingJaNeTurns) {
                for (String[] t : pendingJaNeTurns) pt.addTurnJaNe(t[0], t[1]);
                pendingJaNeTurns.clear();
            }
            plamoTranslator = pt;
        }
        return pt;
    }

    /**
     * Translates with PLaMo; null when PLaMo is not installed, its license is not accepted, the engine
     * cannot run on this CPU or the call fails (the caller then uses Madlad). Runs under translationLock.
     */
    @Nullable
    private String translateJaNeWithPlamo(String text, CustomLocale in, CustomLocale out) {
        java.io.File model = nie.translator.rtranslator.plamo.PlamoModels.usable(global.getFilesDir(), !liveTranslation);   //typed text: 2B when installed
        if (model == null && plamoEngine != null) closePlamo();   //deleted in the model manager: unmap it, so its space and memory are freed now
        if (model == null || janeGlossary == null) return null;
        try {
            nie.translator.rtranslator.jane.PlamoTranslator pt = preparePlamo(model);
            if (pt == null) return null;
            final boolean asrAtStart = nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer.isActive();
            final int asrStartedBefore = nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer.startedCount();
            plamoEngine.resetContended();   //magi.421: whether a call of this translation ran on fewer threads
            pt.setDraftListener(plamoDraft);   //the text as PLaMo writes it, shown before the checked result
            pt.setUserNames(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getString(nie.translator.rtranslator.voice_translation.neural_networks.voice.NameHints.KEY, ""));   //magi.642: registered names as hints for PLaMo too
            //magi.185: the online race (Microsoft Translator, a key in the settings) is gone: owner, no service that needs
            //registration; nothing leaves the device for a translation
            nie.translator.rtranslator.jane.JaNeTranslator.Result r;
            try {
                pt.retrySkipped = false;
                plamoEngine.mark();
                r = pt.translate(text, in.getCode(), out.getCode());
                if (pt.retrySkipped) Log.i("plamo", "retry skipped: queue backed up, only NUMBER_LOST");
                if (pt.historyUnread >= 0) Log.i("plamo", "history left out but its last turn (cold: " + pt.historyUnread + " tokens of it not read yet)");
                if (pt.historyExpired > 0) Log.i("plamo", "history dropped: " + pt.historyExpired + " turn(s) older than " + (nie.translator.rtranslator.jane.PlamoTranslator.HISTORY_IDLE_MS / 60000) + " min");
                if (pt.historyCopied) Log.i("plamo", "plamo+history repeated an earlier turn for another input: translated again without the conversation");
                if (pt.numberRepaired != null) Log.i("plamo", "num-repair: the zeros of a number put back as said (numberRepair)");   //magi.421, no number in the log
            } finally {
                pt.setDraftListener(null);
            }
            {   //counts and times only, no text: logged in release builds too (a 71 s translation on the device could not be explained)
                long[] st = plamoEngine.lastStats();
                //magi.279: a phrase-book hit ran no PLaMo: lastStats() is the previous call's (device 12-12: the preload's figures)
                if (!r.candidates.isEmpty() && "phrase".equals(r.candidates.get(0).label)) Log.i("plamo", "phrase: phrase book, PLaMo not run");
                else Log.i("plamo", r.candidates.isEmpty() ? "empty" : r.candidates.get(0).label + " prompt=" + st[0] + " reused=" + st[1] + " generated=" + st[2] + " promptMs=" + st[3] / 1000 + " genMs=" + st[4] / 1000
                        + (st.length >= 9 && st[8] != 0 ? " calls=" + st[5] + " drafted=" + st[6] + " accepted=" + st[7] : "")
                        + allCalls(plamoEngine.sinceMark())
                        //which model and CPU setting: one pasted log is enough to compare (no separate note needed)
                        //per generated token, the drafts' hit rate, the threads and whether recognition overlapped:
                        //to decide on adaptive drafting and PLaMo's thread count from device numbers
                        + (st[2] > 0 ? " msPerToken=" + (st[4] / 1000 / st[2]) : "")
                        + (st.length >= 9 && st[8] != 0 && st[6] > 0 ? " acceptPct=" + (100 * st[7] / st[6]) : "")
                        + " threads=" + plamoEngine.genThreads() + "/" + plamoEngine.threads()   //magi.421: now/max
                        + " asrOverlap=" + (asrAtStart || plamoEngine.contended() || nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer.isActive()
                                || nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer.startedCount() != asrStartedBefore)
                        + " model=" + (plamoModelFile != null ? plamoModelFile.getName() : "?")
                        + " cpuSplit=" + (nie.translator.rtranslator.tools.CpuSplit.isOn() ? "on" : "off"));
            }
            if (!ruling() && !toServer) warmPlamo(pt);   //the server translates: the phone reads nothing ahead (heat)
            nie.translator.rtranslator.jane.ReviewMarks.record(r.text, r.needsReview());   //UI shows "要確認" for it
            if (r.needsReview()) Log.i("plamo", "needs review: " + r.hardKinds());
            if ("ja".equals(in.getCode()) && nie.translator.rtranslator.jane.JaNormalizer.normalize(text).isEmpty()) return "";
            return r.text == null || r.text.isEmpty() ? null : r.text;
        } catch (Exception | UnsatisfiedLinkError e) {
            Log.w("plamo", "PLaMo unavailable, using Madlad: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** true once a translation (or the preload) has run with the models loaded; false again when PLaMo is closed */
    private volatile boolean warm = false;   //magi.214: per instance (a new Translator took the old one's "warm" and skipped its preload)
    private volatile boolean preloadTried = false;
    /** magi.414: preloadJaNe on a ja-vi screen without a usable PLaMo does not check again before this (elapsedRealtime) */
    private volatile long viPreloadNotBefore = 0;
    /** true while {@link #preloadJaNe} loads PLaMo */
    private volatile boolean preloading = false;   //magi.214: per instance

    /**
     * For the "translation getting ready" icon: true while the first translation after the start cannot be fast
     * yet (the preload runs, or a translation runs on models that were not loaded). Clears by itself.
     */
    public boolean isGettingReady() {
        return preloading || (!warm && translating.get() > 0);
    }

    /**
     * Loads the dictionaries and PLaMo for ja<->ne in the background (and reads the prompt's fixed start once), so
     * the first spoken sentence is not the one that waits for the model. Does nothing when already loaded, when
     * PLaMo is not installed or when a translation is running (that one loads it).
     */
    private volatile boolean asrTermsTried = false;

    /**
     * magi.291 (device 12-12: ja->vi from the start gave Parakeet 22 terms; 2546 only after one ja->ne translation):
     * the built-in terms and the user's dictionaries are read for speech recognition whatever the pair, in the
     * background, once (no model is loaded; ja<->ne does it in preloadJaNe). Busy: the next poll asks again.
     */
    public void preloadAsrTerms(CustomLocale a, CustomLocale b) {
        if (asrTermsTried || a == null || b == null || isJaNePair(a, b)) return;
        if (!"ja".equals(a.getCode()) && !"ja".equals(b.getCode())) return;   //Parakeet is for Japanese only
        if (translationLock.isLocked()) return;
        asrTermsTried = true;
        new Thread(() -> {
            if (!translationLock.tryLock()) { asrTermsTried = false; return; }
            try {
                ensureJaneLibrary();
            } catch (Exception e) {
                Log.w("jane", "speech recognition terms not loaded: " + e.getClass().getSimpleName());
            } finally {
                translationLock.unlock();
            }
        }, "asrTermsPreload").start();
    }

    public void preloadJaNe(CustomLocale a, CustomLocale b) {
        //magi.414: also for ja<->vi when PLaMo translates it (the first ja-vi sentence opened the model while the
        //speaker waited). Asked here, not in preloadJaVi: that one returns when HY-MT is not installed, and PLaMo
        //serves ja-vi without it. Only the model open and its pages are saved: the header read below is ja->ne's
        final boolean viPair = a != null && b != null && jaVi(a.getCode(), b.getCode());
        if (preloadTried || warm || preloading || a == null || b == null || nie.translator.rtranslator.tools.ModelMemory.safeStart(global)) return;
        if (!isJaNePair(a, b)) {
            if (!viPair) return;
            //PLaMo not usable for ja-vi (not installed, licence not accepted): asked again at most every 10 s, not by
            //every poll (0.5 s): the answer is read from the disk on the main thread
            long now = android.os.SystemClock.elapsedRealtime();
            if (now < viPreloadNotBefore) return;
            if (!plamoForJaVi()) { viPreloadNotBefore = now + 10_000; return; }
        }
        if (nie.translator.rtranslator.plamo.PlamoModels.usable(global.getFilesDir(), false) == null) return;
        if (translationLock.isLocked()) return;   //magi.187 desk check: busy, the next poll (0.5 s) asks again; no thread each time
        preloadTried = true;   //once: a skipped or failed preload leaves it to the first translation, as before
        preloading = true;
        Thread t = new Thread(() -> {
            long t0 = android.os.SystemClock.elapsedRealtime();
            //magi.187: busy (the start-up load or a translation holds the lock): tried again by the next poll. It was
            //counted as tried, so the first sentence loaded PLaMo itself whenever the screen opened during the load
            if (!translationLock.tryLock()) { preloadTried = false; preloading = false; return; }
            try {
                ensureJaneLibrary();
                java.io.File model = nie.translator.rtranslator.plamo.PlamoModels.usable(global.getFilesDir(), false);
                nie.translator.rtranslator.jane.PlamoTranslator pt = model == null ? null : preparePlamo(model);
                if (pt != null) {
                    pt.warmHeader();
                    warm = true;
                    Log.i("plamo", "preload done in " + (android.os.SystemClock.elapsedRealtime() - t0) + "ms model=" + model.getName()
                            + " pair=" + (viPair ? "ja-vi" : "ja-ne"));
                } else {
                    Log.i("plamo", "preload skipped: no model or not enough memory");
                }
            } catch (Exception | UnsatisfiedLinkError e) {
                Log.w("plamo", "preload failed: " + e.getClass().getSimpleName());
            } finally {
                translationLock.unlock();
                preloading = false;
            }
        }, "plamoPreload");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
    }

    /** magi.488 (SpeedBench): the threads PLaMo translates speech with now; 0 when it cannot be used (not installed,
     *  memory), -1 when translations are in the way. Not on the main thread */
    public int speedThreads() {
        if (!speedLock()) return -1;
        try {
            return speedPlamo() ? plamoEngine.threads() : 0;
        } finally {
            translationLock.unlock();
        }
    }

    /** the lock, waiting for a preload or a warm-up to end; false when a translation of the app has it or wants it */
    private boolean speedLock() {
        try {
            if (translating.get() > 0 || !translationLock.tryLock(30, java.util.concurrent.TimeUnit.SECONDS)) return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (translating.get() == 0) return true;
        translationLock.unlock();
        return false;
    }

    /** opens PLaMo as a spoken sentence does; under translationLock */
    private boolean speedPlamo() {
        java.io.File model = nie.translator.rtranslator.plamo.PlamoModels.usable(global.getFilesDir(), false);
        if (model == null) return false;
        try {
            ensureJaneLibrary();
            return preparePlamo(model) != null && plamoEngine != null;
        } catch (Exception | UnsatisfiedLinkError | OutOfMemoryError e) {
            Log.w("speed_bench", "PLaMo not opened: " + e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * magi.488 (SpeedBench): one of its sentences translated ja -> ne by PLaMo on {@code threads} threads, in the slot,
     * with the model, adapter and drafts a conversation uses; not shown and not remembered. null when a translation or a
     * recognition of the app was in the way, or {@code stop} said so. Not on the main thread.
     */
    @Nullable
    public nie.translator.rtranslator.tools.SpeedBench.Run measureSpeed(int threads, int item, java.util.function.BooleanSupplier stop) {
        if (!speedLock()) return null;
        try {
            if (!speedPlamo()) return null;
            nie.translator.rtranslator.plamo.PlamoEngine engine = plamoEngine;
            String ja = nie.translator.rtranslator.tools.SpeedBench.SENTENCES[item];
            engine.setCancelCheck(() -> stop.getAsBoolean() || translating.get() > 0);   //the app's own translation goes first
            try {
                long[] st = engine.measure(nie.translator.rtranslator.jane.PlamoTranslator.SLOT_JA_NE,
                        nie.translator.rtranslator.jane.PlamoPrompt.build("ja", "ne", ja, null, null, false),
                        nie.translator.rtranslator.jane.PlamoTranslator.maxTokens(ja, false, false), threads,
                        nie.translator.rtranslator.jane.PlamoPrompt.STOPS);
                if (st == null || st[2] <= 0) return null;
                return new nie.translator.rtranslator.tools.SpeedBench.Run(threads, item, st[3] / 1000.0, st[4] / 1000.0, st[2]);
            } finally {
                engine.setCancelCheck(this::currentRequestCancelled);
            }
        } catch (Exception | UnsatisfiedLinkError e) {
            Log.i("speed_bench", "translation run not finished: " + e.getClass().getSimpleName());
            return null;
        } finally {
            translationLock.unlock();
        }
    }

    /**
     * 代案 (jane.Alternatives), on request: up to three other wordings of a translation, each with its Japanese, by PLaMo
     * whatever engine wrote the shown one. Takes seconds: {@code found} gets each one as it comes (on this thread). A
     * translation or a recognition of the app goes first: what was found so far is returned. Null: it could not be asked
     * (no PLaMo, or the app was translating). Not on the main thread.
     */
    @Nullable
    public java.util.List<nie.translator.rtranslator.jane.Alternatives.Choice> alternatives(String text, String src, String tgt, String shown,
            java.util.function.BooleanSupplier stop, @Nullable java.util.function.Consumer<nie.translator.rtranslator.jane.Alternatives.Choice> found) {
        java.util.List<nie.translator.rtranslator.jane.Alternatives.Choice> r = withPlamo(src, tgt, text, stop, (model, read, terms, stopped) ->
                nie.translator.rtranslator.jane.Alternatives.find(model, src, tgt, read, terms, shown, stopped, found));
        return r;
    }

    /** The sentence written again around a word the user chose ({@code word} of the source is {@code chosen}); null: it did not come out. As {@link #alternatives}. */
    @Nullable
    public nie.translator.rtranslator.jane.Alternatives.Choice alternativeWithWord(String text, String src, String tgt, String word, String chosen,
            java.util.function.BooleanSupplier stop) {
        return withPlamo(src, tgt, text, stop, (model, read, terms, stopped) ->
                nie.translator.rtranslator.jane.Alternatives.withWord(model, src, tgt, read, terms, word, chosen));
    }

    /**
     * 逆翻訳 (jane.Alternatives.backTranslation): the shown translation put back into the language it was made from, by
     * PLaMo without the conversation. Null: it could not be asked ({@link #translate} can, once {@link #noHistoryFor} is
     * told). Not on the main thread.
     */
    @Nullable
    public String backTranslation(String shown, String lang, String to, java.util.function.BooleanSupplier stop) {
        if (!isJaneLang(lang) || !isJaneLang(to)) return null;
        return withPlamo(lang, to, shown, stop, (model, read, terms, stopped) ->
                nie.translator.rtranslator.jane.Alternatives.backTranslation(model, lang, to, shown, stopped));
    }

    /**
     * Setting clauseDraft (jane.ClauseDraft): the first clause of a sentence still being said, by PLaMo without the
     * conversation, which does not learn of it. Any translation or recognition of the app goes first. Null: none. Not on
     * the main thread.
     */
    @Nullable
    public String clauseDraft(String first, String tgt, java.util.function.BooleanSupplier stop) {
        if (!"ne".equals(tgt) && !("vi".equals(tgt) && plamoForJaVi())) return null;
        return withPlamo("ja", tgt, first, stop, (model, read, terms, stopped) ->
                nie.translator.rtranslator.jane.ClauseDraft.translate(model, tgt, read, terms, stopped));
    }

    private static boolean isJaneLang(String lang) {
        return "ja".equals(lang) || "ne".equals(lang) || "vi".equals(lang);
    }

    private interface PlamoWork<T> {
        T run(nie.translator.rtranslator.jane.Alternatives.Model model, String read, java.util.List<nie.translator.rtranslator.jane.Glossary.Term> terms,
              java.util.function.BooleanSupplier stopped) throws Exception;
    }

    /** Runs {@code work} with PLaMo between the app's own translations, in the slot without a conversation; null when it could not. */
    @Nullable
    private <T> T withPlamo(String src, String tgt, String text, java.util.function.BooleanSupplier stop, PlamoWork<T> work) {
        if (!"ja".equals(src) && !"ja".equals(tgt) || !speedLock()) return null;
        try {
            if (!speedPlamo()) return null;
            nie.translator.rtranslator.plamo.PlamoEngine engine = plamoEngine;
            nie.translator.rtranslator.jane.PlamoTranslator pt = plamoTranslator;
            java.util.function.BooleanSupplier stopped = () -> stop != null && stop.getAsBoolean() || translating.get() > 0
                    || nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer.isActive();
            String read = nie.translator.rtranslator.jane.Alternatives.read(src, tgt, text);
            java.util.List<nie.translator.rtranslator.jane.Glossary.Term> terms = jaVi(src, tgt) ? jaViHints(read, src, tgt)
                    : pt == null ? nie.translator.rtranslator.jane.FixedTerms.add(src, tgt, read, new java.util.ArrayList<>()) : pt.terms(src, read);
            int slot = nie.translator.rtranslator.jane.PlamoTranslator.SLOT_RETRY;
            engine.setCancelCheck(stopped);
            try {
                return work.run(new nie.translator.rtranslator.jane.Alternatives.Model() {
                    @Override
                    public String complete(String prompt, int maxTokens, float temperature, long seed) throws java.io.IOException {
                        return temperature > 0 ? engine.draw(slot, prompt, maxTokens, temperature, seed, nie.translator.rtranslator.jane.PlamoPrompt.STOPS)
                                : engine.complete(slot, prompt, maxTokens, nie.translator.rtranslator.jane.PlamoPrompt.STOPS);
                    }
                    @Override
                    public float score(String prompt, String t) throws java.io.IOException { return engine.score(slot, prompt, t); }
                }, read, terms, stopped);
            } finally {
                engine.setCancelCheck(this::currentRequestCancelled);
            }
        } catch (Exception | UnsatisfiedLinkError e) {
            //closed by the user, or the app had something to hear or translate: no fault (magi.581's log looked like one)
            Log.i("alternatives", String.valueOf(e.getMessage()).contains("cancelled") ? "stopped" : "not finished: " + e.getClass().getSimpleName());
            return null;
        } finally {
            translationLock.unlock();
        }
    }

    /**
     * A translation marked to be checked, made once more on request ("訳し直す", Alternatives.again). Off the main thread.
     * @return the one in which the checks find nothing, "" when none was drawn, null when it could not run now
     */
    @Nullable
    public String translateAgain(String text, String src, String tgt, String shown, java.util.function.BooleanSupplier stop) {
        return withPlamo(src, tgt, text, stop, (model, read, terms, stopped) -> {
            String t = nie.translator.rtranslator.jane.Alternatives.again(model, src, tgt, text, read, terms, shown, stopped);
            return t.isEmpty() && stopped.getAsBoolean() ? null : t;   //stopped half way: not the same as nothing found
        });
    }

    private volatile boolean preloadJaViTried = false;

    /**
     * magi.204: Japanese <-> Vietnamese loads HY-MT ahead, while nothing runs, so the first sentence Gemini Nano does
     * not translate (rejected, no answer) does not wait for it (device 12-08 18:34:37: model switched -1 -> 8 took
     * 4.3 s, the sentence 9.5 s, the next one waited 4.2 s). Once per pair; skipped when HY-MT is not installed, when
     * memory is short (switchModelSync refuses), during a recognition or a translation (the next poll asks again).
     */
    private volatile boolean plamoViLogged;

    public void preloadJaVi(CustomLocale a, CustomLocale b) {
        if (preloadJaViTried || a == null || b == null) return;
        boolean jaVi = jaVi(a.getCode(), b.getCode());
        if (jaVi && !plamoViLogged) { plamoViLogged = true; Log.i("plamo_vi", "ja-vi pair: PLaMo " + plamoViStatus()); }   //magi.296: at the screen's start
        if (!jaVi || !isHyMtDownloaded() || mode == HY_MT) return;
        if (plamoForJaVi()) { preloadJaViTried = true; Log.i("translation", "ja-vi: PLaMo translates, HY-MT not preloaded"); return; }   //magi.294
        if (translationLock.isLocked() || translating.get() > 0 || nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer.isActive()) return;
        preloadJaViTried = true;
        preloading = true;
        Thread t = new Thread(() -> {
            long t0 = android.os.SystemClock.elapsedRealtime();
            if (!translationLock.tryLock()) { preloadJaViTried = false; preloading = false; return; }
            try {
                if (mode != HY_MT) switchModelSync(HY_MT);
                Log.i("translation", "HY-MT preloaded in " + (android.os.SystemClock.elapsedRealtime() - t0) + "ms");
            } catch (Exception | OutOfMemoryError | UnsatisfiedLinkError e) {
                Log.i("translation", "HY-MT preload skipped: " + e.getClass().getSimpleName());
            } finally {
                translationLock.unlock();
                preloading = false;
            }
        }, "hymtPreload");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    // one idle thread: reads the conversation into PLaMo's cache after a translation (PlamoTranslator.warmUp)
    private final java.util.concurrent.ExecutorService plamoWarmExecutor = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "plamoWarmUp");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    /** After a translation: the next one in either direction finds the conversation already read (about 1-2 s of
     *  its prompt on the device). Skipped while another translation is waiting (it would wait for this one). */
    /** a warm-up stopped by a recognition waits up to WARM_WAIT_MS for it, WARM_ROUNDS times at most */
    private static final int WARM_ROUNDS = 4, WARM_WAIT_MS = 5000;

    private void warmPlamo(nie.translator.rtranslator.jane.PlamoTranslator pt) {
        try {
            plamoWarmExecutor.execute(() -> {
                //the request that asked for this ends right after; a newer one must not wait behind the warm-up
                try { Thread.sleep(300); } catch (InterruptedException e) { return; }
                if (translating.get() > 0 || pt != plamoTranslator) return;
                if (pt.readsAhead() && screenOff()) return;   //nobody waits for it: the battery first
                //setting plamoColdNoHistory: a hot phone (status 1 or more) reads nothing ahead
                int heat = pt.restsWhenHot() ? nie.translator.rtranslator.voice_translation.neural_networks.voice.AiCoreGate.thermal() : 0;
                if (heat >= android.os.PowerManager.THERMAL_STATUS_LIGHT) {
                    Log.i("plamo", "warm-up rests: thermal status " + heat);
                    return;
                }
                long t0 = android.os.SystemClock.elapsedRealtime();
                int paused = 0;
                try {
                    //a recognition running (or starting) goes first: the warm-up waits for it and goes on where it
                    //stopped (device magi.86: a 1.1 s warm-up step ran during an encoder pass)
                    java.util.function.BooleanSupplier recognizing = nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer::isActive;
                    for (int round = 0; round < WARM_ROUNDS; round++) {
                        long waitUntil = android.os.SystemClock.elapsedRealtime() + WARM_WAIT_MS;
                        while (recognizing.getAsBoolean() && android.os.SystemClock.elapsedRealtime() < waitUntil) Thread.sleep(50);
                        if (translating.get() > 0 || pt != plamoTranslator || recognizing.getAsBoolean()) return;
                        pt.warmUp(() -> translating.get() > 0 || pt != plamoTranslator || recognizing.getAsBoolean()
                                || nie.translator.rtranslator.tools.NoiseGuard.othersRest());   //a waiting translation or recognition goes first
                        if (!recognizing.getAsBoolean()) break;   //done, or stopped for a translation (that one reads the rest)
                        paused++;
                    }
                    String skips = pt.warmSkips();
                    Log.i("plamo", "warm-up done in " + (android.os.SystemClock.elapsedRealtime() - t0) + "ms" + (paused > 0 ? " (paused " + paused + "x for recognition)" : "")
                            + (skips != null ? " (not warmed: " + skips + ")" : ""));
                } catch (InterruptedException e) {
                    return;
                } catch (Exception | UnsatisfiedLinkError e) {
                    Log.w("plamo", "warm-up failed: " + e.getClass().getSimpleName());
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    /** setting plamoTpuRead: null while it is off */
    private nie.translator.rtranslator.plamo.tpu.PlamoTpuReader plamoReader;

    private boolean plamoAdapterFits;

    /** setting plamoTpuRead (off by default): prompts without the conversation read on the TPU, with the same adapter
     *  (only the 0.8B model: the file holds its weights) */
    private void openPlamoReader(java.io.File model, @Nullable java.io.File adapter) {
        closePlamoReader();
        if (!model.equals(nie.translator.rtranslator.plamo.PlamoModels.file(global.getFilesDir(), nie.translator.rtranslator.plamo.PlamoModels.Variant.SMALL))) return;
        plamoReader = nie.translator.rtranslator.plamo.tpu.PlamoTpuReader.start(global, plamoAdapterFits ? adapter : null);
        plamoEngine.setReader(plamoReader);
    }

    private void closePlamoReader() {
        nie.translator.rtranslator.plamo.tpu.PlamoTpuReader r = plamoReader;
        plamoReader = null;
        if (r == null) return;
        if (plamoEngine != null) plamoEngine.setReader(null);
        r.close();
    }

    private void closePlamo() {
        closePlamoReader();
        warm = false;   //the next translation loads it again: the icon shows while it does
        nie.translator.rtranslator.plamo.PlamoEngine e = plamoEngine;
        plamoEngine = null;
        plamoModelFile = null;
        plamoTranslator = null;
        if (e == null) return;
        nie.translator.rtranslator.tools.ModelMemory memory = nie.translator.rtranslator.tools.ModelMemory.start();
        e.close();
        memory.done("PLaMo released");
    }

    /** Clears the jane TranslationMemory so term/name renderings never leak between conversations (SPEC §19.A). */
    public void resetConversationMemory() {
        // Called on the main thread (service onDestroy, language setters): never wait for translationLock,
        // a jane translation can take tens of seconds (ANR). TranslationMemory is itself synchronized.
        nie.translator.rtranslator.jane.JaNeTranslator jt = janeTranslator;
        if (jt != null) {
            jt.memory().clear();
        }
        synchronized (pendingJaNeTurns) { pendingJaNeTurns.clear(); }   //magi.214: a new conversation
        nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaVi.forgetRejected();
        nie.translator.rtranslator.jane.PlamoTranslator pt = plamoTranslator;
        if (pt != null) pt.clearConversation();
        viAnswer.clear();
        nie.translator.rtranslator.jane.ReviewMarks.clear();
        nie.translator.rtranslator.voice_translation.neural_networks.voice.AsrDoubt.clear();
    }

    /** Runs the ja<->ne library; the backend is this Translator's Madlad model with UI notifications muted. */
    @Nullable
    /** Set only while a ja<->ne translation runs: shows the first model hypothesis at once (isFinal=false),
     *  so the user sees text immediately; the checked result replaces it with the same result ID. */
    private volatile java.util.function.Consumer<String> janeFirstDraft = null;
    private volatile String janeDraftInput = null;

    private static final int JANE_ALL = 0, JANE_PLAMO_ONLY = 1, JANE_WITHOUT_PLAMO = 2;
    /** Set while a ja<->ne translation runs on PLaMo: receives its text as it is generated. */
    private volatile java.util.function.Consumer<String> plamoDraft = null;

    /** The dictionaries and the glossary-aware translator; rebuilt when the user's files change. Under translationLock. */
    private void ensureJaneLibrary() throws Exception {
        File user = new File(global.getFilesDir(), "jane_glossary.tsv");   //optional user terminology: ja<TAB>ne
        File userDictDir = new File(global.getFilesDir(), nie.translator.rtranslator.jane.UserDictionary.DIR_NAME);   //imported user dictionaries (Settings)
        String stamp = (user.exists() ? user.lastModified() + ":" + user.length() : "none") + "|" + nie.translator.rtranslator.jane.UserDictionary.stamp(userDictDir)
                + "|words" + nie.translator.rtranslator.jane.UserGlossary.enabled()
                + "|overlay" + nie.translator.rtranslator.jane.DictOverlay.generation();   //a built-in dictionary changed in Settings
        if (janeTranslator == null || !stamp.equals(janeGlossaryStamp)) {
            nie.translator.rtranslator.jane.Glossary glossary = nie.translator.rtranslator.jane.Glossary.withDefaults();
            //built-in medical / care terms first: the user's files below override an entry with the same source
            List<String> neTexts = new ArrayList<>();
            for (nie.translator.rtranslator.jane.UserDictionary.Parsed p : builtinTerms()) {
                nie.translator.rtranslator.jane.UserDictionary.apply(p, glossary, null);
                nepaliSides(p, neTexts);
            }
            if (user.exists()) {
                try (java.io.Reader r = new java.io.InputStreamReader(new java.io.FileInputStream(user), java.nio.charset.StandardCharsets.UTF_8)) {
                    glossary.load(r);
                }
            }
            nie.translator.rtranslator.jane.PhraseBook phraseBook = new nie.translator.rtranslator.jane.PhraseBook().withFallback(builtinPhrases());
            //counts only: dictionary contents are never logged
            //magi.350: the user's priority words (#!jane asr-priority) go first in the recognizer's 800
            java.util.LinkedHashSet<String> asrTerms = new java.util.LinkedHashSet<>();
            for (nie.translator.rtranslator.jane.UserDictionary.Parsed p : nie.translator.rtranslator.jane.UserDictionary.loadDirectory(userDictDir, glossary, phraseBook)) {
                android.util.Log.i("jane", "user dictionary loaded: " + p);
                nepaliSides(p, neTexts);
                if (p.kind == nie.translator.rtranslator.jane.UserDictionary.Kind.ASR_PRIORITY)
                    for (nie.translator.rtranslator.jane.UserDictionary.Entry e : p.entries) asrTerms.add(e.source.trim());
            }
            nie.translator.rtranslator.jane.UserGlossary.refresh(userDictDir);
            asrTerms.addAll(nie.translator.rtranslator.jane.UserGlossary.japanese());   //the user's word table, after the priority words
            int priorityAsr = asrTerms.size();
            //magi.253 (device 12-11: "terms 800 of 2474"): the built-in care terms and Nagano places first, then the
            //user's: Parakeet keeps the first 800 and a big user dictionary had taken all of them
            for (nie.translator.rtranslator.jane.UserDictionary.Parsed p : builtinTerms()) {
                boolean neSource = p.kind == nie.translator.rtranslator.jane.UserDictionary.Kind.NE_JA_TERMS;
                for (nie.translator.rtranslator.jane.UserDictionary.Entry e : p.entries) asrTerms.add((neSource ? e.target : e.source).trim());
            }
            int builtInAsr = asrTerms.size() - priorityAsr;
            asrTerms.addAll(glossary.japaneseTerms());
            android.util.Log.i("jane", "speech recognition terms: " + priorityAsr + " priority first, " + builtInAsr + " built-in next, " + asrTerms.size() + " in all");
            nie.translator.rtranslator.voice_translation.neural_networks.voice.AsrTerms.set(new ArrayList<>(asrTerms), priorityAsr);   //magi.242 (magi.410: the priority words kept first): Parakeet favours them
            //magi.340: the extra ne->ja hints after the recognition terms are set (they never take Parakeet's 800 places)
            //and only where no dictionary has the Nepali word
            int extra = 0;
            for (nie.translator.rtranslator.jane.UserDictionary.Entry e : extraNeJaTerms()) if (glossary.putUserReverseIfAbsent(e.source, e.target)) extra++;
            android.util.Log.i("jane", "extra ne->ja hints: " + extra);
            janeTranslator = new nie.translator.rtranslator.jane.JaNeTranslator(new nie.translator.rtranslator.jane.Backend() {
                @Override
                public String translate(String t, String src, String tgt) throws Exception {
                    return silentTranslate(t, src, tgt, janeBeamSize);
                }

                @Override
                public List<String> translateNBest(String t, String src, String tgt, int n) throws Exception {
                    List<String> hyps = silentTranslateNBest(t, src, tgt, janeBeamSize, n);
                    java.util.function.Consumer<String> draft = janeFirstDraft;
                    // the first n-best of the request is the whole (normalized) input
                    if (draft != null && !hyps.isEmpty()) { janeFirstDraft = null; draft.accept(hyps.get(0)); }
                    return hyps;
                }

                @Override
                public List<String> translateNBestWide(String t, String src, String tgt, int n, int beam) throws Exception {
                    return silentTranslateNBest(t, src, tgt, Math.max(janeBeamSize, beam), n);   //only when every candidate is hard
                }
            }, glossary);
            janeTranslator.setPhraseBook(phraseBook);
            janeGlossary = glossary;
            janePhraseBook = phraseBook;
            plamoTranslator = null;   //rebuilt with the new dictionaries on the next PLaMo call
            plamoNeTexts = neTexts;
            janeGlossaryStamp = stamp;   //only after a successful (re)build, so a failed read is retried
        }
    }

    /** JANE_PLAMO_ONLY: the dictionaries and PLaMo, null when PLaMo cannot translate (Madlad not touched);
     *  JANE_WITHOUT_PLAMO: PLaMo was already tried for this text, go straight to Madlad. */
    private String translateJaNeWithLibrary(String text, CustomLocale in, CustomLocale out, int beamSize, int which) {
        try {
            ensureJaneLibrary();
            String plamo = which == JANE_WITHOUT_PLAMO ? null : translateJaNeWithPlamo(text, in, out);
            if (plamo != null) return plamo;
            if (which == JANE_PLAMO_ONLY) return null;
            janeBeamSize = beamSize;
            nie.translator.rtranslator.jane.JaNeTranslator.Result r = janeTranslator.translate(text, in.getCode(), out.getCode());
            if (nie.translator.rtranslator.tools.PrivacyLog.isDebuggable()) for (nie.translator.rtranslator.jane.JaNeTranslator.Candidate c : r.candidates) Log.i("jane", c.toString());
            nie.translator.rtranslator.jane.ReviewMarks.record(r.text, r.needsReview());   //UI shows "要確認" for it
            if (r.needsReview()) Log.i("jane", "needs review: " + r.hardKinds());   //issue kinds only, no text
            if ("ja".equals(in.getCode()) && nie.translator.rtranslator.jane.JaNormalizer.normalize(text).isEmpty()) return "";   //only fillers: nothing to translate
            return r.text == null || r.text.isEmpty() ? null : r.text;   //empty for other reasons -> fall back to the normal pipeline
        } catch (Exception e) {
            e.printStackTrace();
            return null;   //fall back to the normal pipeline
        }
    }

    /** Beam N-best of a single model call (falls back to the 1-best when the text must be split). */
    private List<String> silentTranslateNBest(String text, String src, String tgt, int beamSize, int n) throws Exception {
        CustomLocale in = CustomLocale.getInstance(src), out = CustomLocale.getInstance(tgt);
        ArrayList<String> results = new ArrayList<>();
        if (beamSize < 2 || tokenize(text, in, out, true).getInputIDs().length >= 200) {
            results.add(silentTranslate(text, src, tgt, beamSize));
            return results;
        }
        Boolean previous = SILENT.get();
        SILENT.set(Boolean.TRUE);
        ArrayList<int[]> sink = new ArrayList<>();
        NBEST.set(sink);
        try {
            String best = performNNTextTranslation(text, new String[]{""}, in, out, beamSize, false, null);
            if (best != null && !best.trim().isEmpty()) results.add(best.trim());
            for (int[] ids : sink) {
                if (results.size() >= n) break;
                String d = tokenizer.decode(ids);
                if (d != null && !d.trim().isEmpty() && !results.contains(d.trim())) results.add(d.trim());
            }
        } finally {
            NBEST.remove();
            if (previous == null) SILENT.remove(); else SILENT.set(previous);
        }
        return results;
    }

    private String silentTranslate(String text, String src, String tgt, int beamSize) throws Exception {
        CustomLocale in = CustomLocale.getInstance(src), out = CustomLocale.getInstance(tgt);
        //keep each call inside the model's input window (same rule as the main pipeline)
        ArrayList<String> parts = new ArrayList<>();
        if (tokenize(text, in, out, true).getInputIDs().length < 200) {
            parts.add(text);
        } else {
            BreakIterator it = BreakIterator.getSentenceInstance(in.getLocale());
            it.setText(text);
            int st = it.first();
            for (int en = it.next(); en != BreakIterator.DONE; st = en, en = it.next()) parts.add(text.substring(st, en));
        }
        StringBuilder sb = new StringBuilder();
        Boolean previous = SILENT.get();
        SILENT.set(Boolean.TRUE);
        try {
            for (String p : parts) {
                if (p.trim().isEmpty()) continue;
                String o = performNNTextTranslation(p, new String[]{""}, in, out, beamSize, false, null);
                if (o == null) continue;
                if (sb.length() > 0) sb.append(' ');
                sb.append(o.trim());
            }
        } finally {
            if (previous == null) SILENT.remove(); else SILENT.set(previous);
        }
        return sb.toString();
    }

    private boolean isMadladDownloaded() {
        return new nie.translator.rtranslator.downloader.DownloadManager(global).checkDownloadCompleted(global.getMadladDownloadInfo());
    }

    private boolean isHyMtDownloaded() {
        return new nie.translator.rtranslator.downloader.DownloadManager(global).checkDownloadCompleted(global.getHyMtDownloadInfo());
    }

    /** Nepali is only supported by Madlad; Japanese <-> Vietnamese prefers HY-MT (higher quality). */
    private int resolveModeForPair(int currentMode, boolean preferMozilla, CustomLocale input, CustomLocale output) {
        boolean nepali = "ne".equals(input.getCode()) || "ne".equals(output.getCode());
        if (nepali) {
            return isMadladDownloaded() ? MADLAD_CACHE : currentMode;   //the downloaded Madlad is the cache variant; Mozilla has no Nepali model
        }
        if (preferMozilla) return MOZILLA;   //user asked for low latency in voice modes
        if (isHyMtDownloaded()) return HY_MT;
        return currentMode;
    }

    /** magi.199: a rescue ran the Java heap out once: not tried again (each try would cost the same and fail) */
    private volatile boolean madladRescueOutOfMemory;

    /** true while translating speech (conversation / walkie-talkie): no slow Madlad rescue then */
    private volatile boolean liveTranslation;

    /**
     * Madlad 3B int4's translation of a sentence PLaMo translated with a critical problem (a wrong number, a lost
     * negation; PlamoTranslator.rescued keeps it only when it passes the checks). Null when Madlad is not downloaded or
     * there is no memory for it beside PLaMo (MemoryGuard refuses the load). Loaded on the first such sentence and
     * kept, as on the path without PLaMo.
     */
    private String madladRescue(String text, String src, String tgt) throws Exception {
        if (ruling() || !isMadladDownloaded()) return null;
        // during a conversation the rescue cost 23-41 s per sentence (model load + beam) and blocked every later
        // sentence, while its result was rejected each time (device 2026-12-03, distant TV speech flagged NUMBER_LOST);
        // it also unloaded PLaMo's cache neighbour and the next PLaMo call re-read 600+ tokens (8-12 s)
        if (liveTranslation) { Log.i("plamo", "critical problem: rescue skipped in a voice mode"); return null; }
        //magi.438 (device 12-23 16:13): a 1629-character text: the rescue hit the heap limit again and again, and the
        //translation took 1050 s. A long text is not rescued (override: -Djane.rescueMaxChars)
        if (text != null && text.length() > Integer.getInteger("jane.rescueMaxChars", RESCUE_MAX_CHARS)) {
            Log.i("plamo", "critical problem: rescue skipped (text of " + text.length() + " chars)"); return null;
        }
        if (madladRescueOutOfMemory) { Log.i("plamo", "critical problem: rescue skipped (Madlad ran out of memory before)"); return null; }
        //magi.199: a failed rescue keeps PLaMo's translation. Device log 12-08 09:52: the rescue of one sentence of a
        //long text ran the Java heap out (OutOfMemoryError, an Error, not an Exception) and the whole text's
        //translation failed (OUT_OF_MEMORY) after 4 minutes of PLaMo work
        //magi.202: not started without room on the Java heap: the first OutOfMemoryError itself is avoided (magi.199 only
        //caught it). Each step's logits are copied to the Java heap; a long text's earlier work fills it too
        Runtime rt = Runtime.getRuntime();
        long freeHeap = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory());
        if (freeHeap < RESCUE_MIN_FREE_HEAP) {
            Log.i("plamo", "critical problem: rescue skipped (Java heap free " + (freeHeap >> 20) + " MB < " + (RESCUE_MIN_FREE_HEAP >> 20) + " MB)");
            return null;
        }
        try {
            if (mode != MADLAD_CACHE) switchModelSync(MADLAD_CACHE);
            if (mode != MADLAD_CACHE) return null;
            Log.i("plamo", "critical problem: asking Madlad 3B int4 (beam " + RESCUE_BEAM_SIZE + ", heap free " + (freeHeap >> 20) + " MB, " + text.length() + " chars)");
            String out = silentTranslate(text, src, tgt, RESCUE_BEAM_SIZE);
            return out == null || out.trim().isEmpty() ? null : out;
        } catch (OutOfMemoryError e) {
            Log.w("plamo", "critical problem: Madlad rescue out of memory, PLaMo's translation kept (no more rescues this session)");
            madladRescueOutOfMemory = true;
            //desk check magi.199: the heap stays full while Madlad is loaded, and the next sentences need it: unloaded
            //(loaded again only if a later translation asks for Madlad itself)
            try {
                synchronized (langResourcesLock) {
                    if (mode == MADLAD_CACHE) { onnxTranslationModelCleanup(mode); releasedMode = MADLAD_CACHE; mode = -1; }   //as a release on memory pressure
                }
            } catch (Throwable t) {
                Log.w("plamo", "Madlad not unloaded after the rescue failed: " + t);
            }
            return null;
        }
    }

    /** Reloads the onnx translation model synchronously (only one big model stays in RAM). */
    private void switchModelSync(int newMode) throws OrtException, IOException {
        synchronized (langResourcesLock) {
            if (newMode == mode) return;
            int oldMode = mode;
            if (oldMode != -1 && oldMode != MOZILLA) {
                onnxTranslationModelCleanup(oldMode);
            }
            long need = MemoryGuard.sizeOf(modelFilesFor(newMode));
            //magi.243: device 12-10 20:49-21:08 (ja+vi, app in the background, Gemini Nano blocked there): HY-MT
            //(2021 MB) refused 12 times for 1561-1616 MB free while PLaMo (Japanese -> Nepali, ~550 MB) stayed loaded
            //unused. PLaMo is closed first (loaded again by the next sentence that needs it) and the room asked again
            if (!MemoryGuard.hasRoomFor(global, need) && plamoEngine != null) {
                android.util.Log.i("translation", "not enough memory for model " + newMode + ": PLaMo closed to make room");
                closePlamo();
            }
            if (!MemoryGuard.hasRoomFor(global, need)) {
                //refuse the load instead of letting the low-memory killer end the process (spec v2 part 11)
                mode = -1;
                releasedMode = newMode;
                throw new OutOfMemoryError("not enough free memory to load translation model " + newMode);
            }
            mode = newMode;
            releasedMode = -1;
            try {
                onnxTranslationModelInitialization();
            } catch (Exception | Error initError) {
                //no half-loaded model stays selected: free what was created and mark it for reload on the next translation
                closeSessionsQuietly();
                mode = -1;
                releasedMode = newMode;
                throw initError;
            }
            Log.i("translation", "model switched " + oldMode + " -> " + newMode);
        }
    }

    /** Closes every translation session field, ignoring nulls and sessions already closed (after a failed load). */
    /**
     * Frees the translation sessions and PLaMo (Global.deleteTranslator, e.g. after a failed load, before the next load
     * creates a new Translator: dropping the reference alone left them to the garbage collector, native memory and all).
     * Runs on its own thread under the translation lock, so a translation in progress finishes first and the caller
     * (the main thread) is not blocked.
     */
    public void destroy() {
        new Thread(() -> {
            translationLock.lock();
            try {
                closeSessionsQuietly();
                closePlamo();
                Tokenizer t = tokenizer;
                tokenizer = null;
                if (t != null) t.close();
                mode = -1;
            } catch (Exception | Error e) {
                Log.w("translation", "destroy: " + e);
            } finally {
                translationLock.unlock();
            }
        }, "translatorDestroy").start();
    }

    // ===== HY-MT: the fixed instruction in front of every text, run once and reused (its KV cache) =====
    // A causal model: the instruction's keys and values do not depend on the text after it, so starting from them gives
    // the same result as running the whole prompt (device log magi.74: 2.7 s before the first word of a 1-letter text).
    // Accessed under translationLock only.
    @Nullable private int[] hyPrefixIds;
    @Nullable private OrtSession.Result hyPrefixResult;
    /** the self-check found the cached path different from the full prompt on this model: not used again */
    private boolean hyPrefixOff = false;

    private void closeHyPrefix() {
        if (hyPrefixResult != null) { try { hyPrefixResult.close(); } catch (Exception ignored) {} }
        hyPrefixResult = null;
        hyPrefixIds = null;
    }

    /** the instruction's tokens for this pair: those two different texts share (null if none) */
    @Nullable
    private int[] hyInstructionIds(CustomLocale in, CustomLocale out) {
        int[] a = tokenize("あ", in, out).getInputIDs(), b = tokenize("1", in, out).getInputIDs();
        int n = 0;
        while (n < a.length && n < b.length && a[n] == b[n]) n++;
        return n > 0 ? Arrays.copyOf(a, n) : null;
    }

    /** the cached instruction run for {@code ids}, computed when missing or for other ids; null on failure */
    @Nullable
    private OrtSession.Result hyPrefixFor(int[] ids, int nLayers, int nHeads, int headDim) {
        if (hyPrefixOff) return null;
        if (hyPrefixResult != null && Arrays.equals(ids, hyPrefixIds)) return hyPrefixResult;
        closeHyPrefix();
        long t = System.currentTimeMillis();
        OnnxTensor idsT = null, maskT = null, past = null;
        try {
            idsT = TensorUtils.convertIntArrayToTensor(onnxEnv, ids);
            int[] mask = new int[ids.length];
            Arrays.fill(mask, 1);
            maskT = TensorUtils.convertIntArrayToTensor(onnxEnv, mask);
            past = TensorUtils.createFloatTensorWithSingleValue(onnxEnv, 0, new long[]{1, nHeads, 0, headDim});
            Map<String, OnnxTensor> in = new HashMap<>();
            in.put("input_ids", idsT);
            in.put("attention_mask", maskT);
            for (int i = 0; i < nLayers; i++) {
                in.put("past_key_values." + i + ".key", past);
                in.put("past_key_values." + i + ".value", past);
            }
            hyPrefixResult = decoderSession.run(in, runOpts());
            hyPrefixIds = ids;
            android.util.Log.i("performance", "HY-MT instruction cached: " + ids.length + " tokens in " + (System.currentTimeMillis() - t) + "ms");
            Boolean same = hyPrefixMatchesFull(ids, nLayers, nHeads, headDim);
            if (same == null) {   //magi.212: the check did not finish (a cancelled run): tried again next time, not turned off
                closeHyPrefix();
                return null;
            }
            if (!same) {
                hyPrefixOff = true;
                closeHyPrefix();
                return null;
            }
            return hyPrefixResult;
        } catch (Exception | Error e) {
            android.util.Log.w("translator", "HY-MT instruction cache failed, full prompt used: " + e);
            closeHyPrefix();
            return null;
        } finally {
            if (idsT != null) idsT.close();
            if (maskT != null) maskT.close();
            if (past != null) past.close();
        }
    }

    /**
     * Self-check, once per cached instruction: the next-token logits of instruction + 2 tokens, from the cache and from
     * the full prompt, must agree (same best token, close values); else the model computes positions in a way the cache
     * does not reproduce and the full prompt is used from then on.
     */
    /** @return null when the check could not run (cancelled, failed): unknown, not "different" */
    @Nullable
    private Boolean hyPrefixMatchesFull(int[] pre, int nLayers, int nHeads, int headDim) {
        int[] tail = {pre[pre.length - 1], pre[pre.length - 1]};   //any two tokens
        int[] all = Arrays.copyOf(pre, pre.length + 2);
        all[pre.length] = tail[0];
        all[pre.length + 1] = tail[1];
        int[] mask = new int[all.length];
        Arrays.fill(mask, 1);
        OnnxTensor idsFull = null, idsTail = null, maskT = null, past = null;
        OrtSession.Result full = null, cached = null;
        try {
            idsFull = TensorUtils.convertIntArrayToTensor(onnxEnv, all);
            idsTail = TensorUtils.convertIntArrayToTensor(onnxEnv, tail);
            maskT = TensorUtils.convertIntArrayToTensor(onnxEnv, mask);
            past = TensorUtils.createFloatTensorWithSingleValue(onnxEnv, 0, new long[]{1, nHeads, 0, headDim});
            Map<String, OnnxTensor> in = new HashMap<>();
            in.put("input_ids", idsFull);
            in.put("attention_mask", maskT);
            for (int i = 0; i < nLayers; i++) { in.put("past_key_values." + i + ".key", past); in.put("past_key_values." + i + ".value", past); }
            full = decoderSession.run(in, runOpts());
            in.put("input_ids", idsTail);
            for (int i = 0; i < nLayers; i++) {
                in.put("past_key_values." + i + ".key", (OnnxTensor) hyPrefixResult.get("present." + i + ".key").get());
                in.put("past_key_values." + i + ".value", (OnnxTensor) hyPrefixResult.get("present." + i + ".value").get());
            }
            cached = decoderSession.run(in, runOpts());
            float[][][] a = (float[][][]) ((OnnxTensor) full.get("logits").get()).getValue();
            float[][][] b = (float[][][]) ((OnnxTensor) cached.get("logits").get()).getValue();
            float[] la = a[0][a[0].length - 1], lb = b[0][b[0].length - 1];
            float maxDiff = 0;
            for (int v = 0; v < la.length; v++) maxDiff = Math.max(maxDiff, Math.abs(la[v] - lb[v]));
            boolean same = Utils.getIndexOfLargest(la) == Utils.getIndexOfLargest(lb) && maxDiff < 0.05f;
            android.util.Log.i("performance", "HY-MT instruction cache check: " + (same ? "same" : "DIFFERENT, not used") + " (max logit diff " + maxDiff + ")");
            return same;
        } catch (Exception | Error e) {
            android.util.Log.w("translator", "HY-MT instruction cache check failed, not used this time: " + e);
            return null;
        } finally {
            for (OnnxTensor x : new OnnxTensor[]{idsFull, idsTail, maskT, past}) if (x != null) x.close();
            if (full != null) full.close();
            if (cached != null) cached.close();
        }
    }

    private void closeSessionsQuietly() {
        closeHyPrefix();
        for (OrtSession session : new OrtSession[]{encoderSession, decoderSession, cacheInitSession, embedSession, embedAndLmHeadSession}) {
            if (session != null) {
                try { session.close(); } catch (Exception ignored) {}
            }
        }
        //magi.212: cleared, so no later path closes or runs a closed session
        encoderSession = decoderSession = cacheInitSession = embedSession = embedAndLmHeadSession = null;
    }

    /** magi.212: each session on its own and null-safe (a half-loaded model, OOM in the middle, threw a
     *  NullPointerException here and left the rest open); the fields are cleared */
    private void onnxTranslationModelCleanup(int mode) throws OrtException {
        if (mode == NLLB || mode == NLLB_CACHE || mode == MADLAD || mode == MADLAD_CACHE || mode == HY_MT) {
            closeSessionsQuietly();
        }
    }

    private void onnxTranslationModelInitialization() throws OrtException, IOException {
        String encoderPath = "";
        String decoderPath = "";
        String vocabPath = "";
        String embedAndLmHeadPath = "";
        String cacheInitializerPath = "";

        if(mode == NLLB || mode == NLLB_CACHE) {
            //8 bit
            encoderPath = global.getFilesDir().getPath() + "/NLLB_encoder.onnx";
            decoderPath = global.getFilesDir().getPath() + "/NLLB_decoder.onnx";
            vocabPath = global.getFilesDir().getPath() + "/sentencepiece_bpe.model";
            embedAndLmHeadPath = global.getFilesDir().getPath() + "/NLLB_embed_and_lm_head.onnx";
            cacheInitializerPath = global.getFilesDir().getPath() + "/NLLB_cache_initializer.onnx";
            //4 bit
            /*String basePath = Environment.getExternalStorageDirectory().getPath() + "/Translation/NLLB";
            encoderPath = basePath + "/nllb_encoder_4bit.onnx";
            decoderPath = basePath + "/nllb_decoder_4bit.onnx";
            vocabPath = global.getFilesDir().getPath() + "/sentencepiece_bpe.model";
            embedAndLmHeadPath = basePath + "/nllb_embed_and_lm_head_4bit.onnx";
            cacheInitializerPath = basePath + "/nllb_cache_initializer_4bit.onnx";*/
        }else if(mode == MADLAD || mode == MADLAD_CACHE){  //madlad
            if(Global.USE_EXTERNAL_MEMORY_FOR_RESOURCES) {
                String basePath = Environment.getExternalStorageDirectory().getPath() + "/models" + "/Translation/Madlad";
                //8 bit
                encoderPath =  basePath + "/Int8WO/madlad_encoder_8bit.onnx";
                decoderPath = basePath + "/Int8WO/madlad_decoder_8bit.onnx";
                vocabPath = basePath + "/spiece.model";
                embedAndLmHeadPath = basePath + "/madlad_embed_8bit.onnx";
                cacheInitializerPath = basePath + "/Int8WO/madlad_cache_initializer_8bit.onnx";
                //4 bit
                /*encoderPath = basePath + "/Int4_16/madlad_encoder_4bit.onnx";
                decoderPath = basePath + "/Int4_16/madlad_decoder_4bit.onnx";
                vocabPath = basePath + "/spiece.model";
                embedAndLmHeadPath = basePath + "/madlad_embed_8bit.onnx";
                cacheInitializerPath = basePath + "/Int4_16/madlad_cache_initializer_4bit.onnx";*/
            }else{
                String basePath = global.getFilesDir().getPath() + "/Translation/Madlad";
                encoderPath = basePath + "/Int4Acc4/madlad_encoder_4bit.onnx";
                decoderPath = basePath + "/Int4Acc4/madlad_decoder_4bit.onnx";
                vocabPath = basePath + "/spiece.model";
                embedAndLmHeadPath = basePath + "/madlad_embed_8bit.onnx";
                cacheInitializerPath = basePath + "/Int4Acc4/madlad_cache_initializer_4bit.onnx";
            }
        }else {  //hy-mt
            if(Global.USE_EXTERNAL_MEMORY_FOR_RESOURCES) {
                String basePath = Environment.getExternalStorageDirectory().getPath() + "/models" + "/Translation/HY-MT";
                decoderPath = basePath + "/model_int8_final.onnx";
                vocabPath = basePath + "/tokenizer.json";
            }else{
                String basePath = global.getFilesDir().getPath() + "/Translation/HY-MT";
                decoderPath = basePath + "/model_int8_final.onnx";
                vocabPath = basePath + "/tokenizer.json";
            }
        }
        if(onnxEnv == null) {
            onnxEnv = nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.getEnvironment();
        }
        //magi.501: the NLLB vocabulary (non-commercial license) is not in the app any more, NLLB cannot be chosen.
        //The copy that older versions made at every start is removed (4.9 MB)
        File oldNllbVocab = new File(global.getFilesDir(), "sentencepiece_bpe.model");
        if(oldNllbVocab.exists() && !oldNllbVocab.delete()) {
            android.util.Log.w("Translator", "the old NLLB vocabulary could not be deleted");
        }

        //the tokenizer of the previous model is freed: its native SentencePiece processor was never released, so every
        //model load or switch left one more vocabulary on the native heap. This runs where the old model's sessions
        //were just closed (onnxTranslationModelCleanup), so no translation is using it.
        Tokenizer previousTokenizer = tokenizer;
        tokenizer = null;
        if (previousTokenizer != null) previousTokenizer.close();
        if(mode == MADLAD || mode == MADLAD_CACHE) {
            tokenizer = new Tokenizer(vocabPath, Tokenizer.MADLAD);
        }else if(mode == NLLB || mode == NLLB_CACHE) {
            tokenizer = new Tokenizer(vocabPath, Tokenizer.NLLB);
        }else if(mode == HY_MT) {
            tokenizer = new Tokenizer(vocabPath, Tokenizer.HY_MT);
        }

        final OrtSession.SessionOptions.OptLevel optDefaultLevel = OrtSession.SessionOptions.OptLevel.EXTENDED_OPT;
        boolean arena = true;

        //each SessionOptions is closed with its session's creation, also when a model file is missing or broken
        try (OrtSession.SessionOptions decoderOptions = sessionOptions(optDefaultLevel, arena)) {
            decoderSession = onnxEnv.createSession(decoderPath, decoderOptions);
        }
        if (mode != HY_MT) {
            try (OrtSession.SessionOptions encoderOptions = sessionOptions(optDefaultLevel, arena)) {
                encoderSession = onnxEnv.createSession(encoderPath, encoderOptions);
            }
            try (OrtSession.SessionOptions cacheInitOptions = sessionOptions(optDefaultLevel, arena)) {
                cacheInitSession = onnxEnv.createSession(cacheInitializerPath, cacheInitOptions);
            }
            try (OrtSession.SessionOptions embedAndLmHeadOptions = sessionOptions(optDefaultLevel, arena)) {
                if (mode == MADLAD_CACHE) embedSession = onnxEnv.createSession(embedAndLmHeadPath, embedAndLmHeadOptions);
                else embedAndLmHeadSession = onnxEnv.createSession(embedAndLmHeadPath, embedAndLmHeadOptions);
            }
        }
    }

    private static OrtSession.SessionOptions sessionOptions(OrtSession.SessionOptions.OptLevel level, boolean arena) throws OrtException {
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        try {
            nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.configureSessionOptions(o);   //the app-wide shared CPU pool (OrtRuntimeConfig)
            o.setMemoryPatternOptimization(arena);
            o.setCPUArenaAllocator(arena);
            o.setOptimizationLevel(level);
            return o;
        } catch (OrtException | RuntimeException e) {
            o.close();
            throw e;
        }
    }

    public void translate(final String textToTranslate, final CustomLocale languageInput, final CustomLocale languageOutput, int beamSize, boolean saveResults, Global.RTranslatorMode rtranslatorMode) {
        translate(textToTranslate, languageInput, languageOutput, beamSize, saveResults, rtranslatorMode, null);
    }

    /** NanoCompare (trial screen): null as the settings say, TRUE Nano asked whatever the settings, FALSE never asked */
    public static volatile Boolean benchNano = null;
    /** the engine whose answer the last finished translation used (nano, plamo, dictionary, other): for NanoCompare */
    public static volatile String lastEngine = null;

    /** high-accuracy mode: this sentence goes to the server, so Gemini Nano does not answer it first */
    private static volatile boolean toServer = false;

    private static boolean nanoOn(boolean setting) {
        if (toServer) return false;
        Boolean b = benchNano;
        return b == null ? setting : b;
    }

    /** @param responseListener may be null (the result then goes to the callbacks only) */
    public void translate(final String textToTranslate, final CustomLocale languageInput, final CustomLocale languageOutput, int beamSize, boolean saveResults, Global.RTranslatorMode rtranslatorMode, @Nullable final TranslateListener responseListener) {
        translateInternal(textToTranslate, languageInput, languageOutput, beamSize, saveResults, rtranslatorMode, responseListener, null, null);
    }

    /**
     * magi.441: the text of a photo (text screen): each line is translated by itself, so the items of a sign or a list are
     * not joined into one sentence, and the translation keeps the lines. Lines without Japanese (a price, a telephone
     * number) stay as they are; a line no engine could translate stays in Japanese. The callbacks get one result that
     * grows line by line (isFinal with the last one). Call on the main thread; cancelled as any text translation.
     */
    public void translateLines(final String text, final CustomLocale languageInput, final CustomLocale languageOutput, int beamSize) {
        translateParts(text, nie.translator.rtranslator.voice_translation._text_translation.TextParts.lines(text), languageInput, languageOutput, beamSize);
    }

    /** A text in parts (the lines of a photo, the sentences of a Nepali text), each translated by itself: see translateLines. */
    public void translateParts(final String text, final java.util.List<nie.translator.rtranslator.voice_translation._text_translation.TextParts.Part> lines, final CustomLocale languageInput, final CustomLocale languageOutput, int beamSize) {
        final long id = incrementCurrentResultID();
        final String[] results = new String[lines.size()];
        //each text once, wherever it stands: the same words get the same translation, and nobody waits twice
        final java.util.Map<String, String> answers = new java.util.LinkedHashMap<>();
        for (int i = 0; i < results.length; i++) {
            if (lines.get(i).copy) results[i] = lines.get(i).text;
            else for (nie.translator.rtranslator.voice_translation._text_translation.TextParts.Ask a : lines.get(i).asks) if (a.send != null) answers.put(a.send, null);
        }
        if (answers.isEmpty()) {   //nothing to translate: the text itself (posted, as every result)
            final TranslationCancellation.Ticket ticket = cancellation.newTicket(Global.RTranslatorMode.TEXT_TRANSLATION_MODE.ordinal());
            mainHandler.post(() -> { if (!ticket.isCancelled()) notifyLines(text, lines, results, id, true, languageInput, languageOutput); });
            return;
        }
        //all on the main thread only: the listeners below are called there
        final int asked = answers.size();
        final int[] left = {asked};
        final java.util.Set<String> failed = new java.util.HashSet<>();
        final int[][] missing = {null};   //a line needed a model that is not installed: told once, at the end
        for (final String ask : new ArrayList<>(answers.keySet())) {
            translate(ask, languageInput, languageOutput, beamSize, false, Global.RTranslatorMode.TEXT_TRANSLATION_MODE, new TranslateListener() {
                @Override
                public void onTranslatedText(String textToTranslate, String translatedText, @Nullable String[] synonyms, long resultID, boolean isFinal, ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage) {
                    answers.put(ask, translatedText == null ? "" : translatedText);
                    if (isFinal) left[0]--;
                    answered();
                }

                private void answered() {
                    for (int i = 0; i < results.length; i++) if (!lines.get(i).copy) results[i] = ofAnswers(lines.get(i), answers, failed);
                    notifyLines(text, lines, results, id, left[0] == 0, languageInput, languageOutput);
                    if (left[0] == 0 && missing[0] != null) notifyError(missing[0], 0);
                }

                @Override
                public void onFailure(int[] reasons, long value) {
                    left[0]--;
                    failed.add(ask);
                    int reason = reasons != null && reasons.length > 0 ? reasons[0] : ErrorCodes.ERROR_EXECUTING_MODEL;
                    if (failed.size() == asked || reason == ErrorCodes.ERROR_OUT_OF_MEMORY) {
                        cancelTranslations(Global.RTranslatorMode.TEXT_TRANSLATION_MODE);   //out of memory: the other lines would fail too
                        notifyError(reasons, value);
                        return;
                    }
                    //a missing Madlad concerns this line alone: PLaMo translates the others without it
                    if (reason == ErrorCodes.ERROR_MISSING_MADLAD || reason == ErrorCodes.ERROR_LANGUAGE_NOT_SUPPORTED) missing[0] = reasons;
                    answers.put(ask, ask);
                    answered();
                }
            });
        }
    }

    /** The translation of a part from the answers so far: null while one is missing, the original when one failed; the mark "to be checked" goes on to it. */
    @Nullable
    private static String ofAnswers(nie.translator.rtranslator.voice_translation._text_translation.TextParts.Part part, java.util.Map<String, String> answers, java.util.Set<String> failed) {
        java.util.List<String> own = new ArrayList<>();
        boolean review = false, empty = true;
        for (nie.translator.rtranslator.voice_translation._text_translation.TextParts.Ask a : part.asks) {
            if (failed.contains(a.send)) return part.text;
            String answer = a.send == null ? "" : answers.get(a.send);
            if (answer == null) return null;
            review |= nie.translator.rtranslator.jane.ReviewMarks.isMarked(answer);
            empty &= answer.trim().isEmpty();
            own.add(answer);
        }
        if (empty) return "";
        String all = part.translation(own);
        if (review) nie.translator.rtranslator.jane.ReviewMarks.record(all, true);
        return all;
    }

    /** A text translated in parts and the translation of each part: where each goes back on a photo (PhotoOverlay). */
    public static final class LineResults {
        public final String text;
        public final java.util.List<nie.translator.rtranslator.voice_translation._text_translation.TextParts.Part> parts;
        public final String[] results;

        LineResults(String text, java.util.List<nie.translator.rtranslator.voice_translation._text_translation.TextParts.Part> parts, String[] results) {
            this.text = text;
            this.parts = parts;
            this.results = results;
        }
    }

    /** the last text translated in parts, when it ended (main thread) */
    @Nullable private LineResults lastLines = null;

    @Nullable
    public LineResults lastLines() {
        return lastLines;
    }

    /**
     * One line of the last text in parts gets another translation, chosen or made again by the user (main thread).
     * @return the whole translation with it, null when {@code of} is no longer the last text
     */
    @Nullable
    public String replaceLine(LineResults of, int index, String translation) {
        if (of == null || of != lastLines || index < 0 || index >= of.results.length) return null;
        String before = joined(of.parts, of.results);
        String[] results = of.results.clone();
        results[index] = translation;
        lastLines = new LineResults(of.text, of.parts, results);
        String all = joined(of.parts, results);
        boolean review = false;
        for (String r : results) review |= nie.translator.rtranslator.jane.ReviewMarks.isMarked(r);
        nie.translator.rtranslator.jane.ReviewMarks.record(all, review);
        if (lastOutputText != null && before.equals(lastOutputText.getMessage().getText())) lastOutputText.getMessage().setText(all);   //shown again when the screen comes back
        return all;
    }

    /** the lines up to the first one still missing */
    private static String joined(java.util.List<nie.translator.rtranslator.voice_translation._text_translation.TextParts.Part> lines, String[] results) {
        StringBuilder joined = new StringBuilder();
        String lead = "";   //of an empty result: the line break before it is kept
        for (int i = 0; i < results.length; i++) {
            String r = results[i];
            if (r == null) break;
            if (lines.get(i).lead.length() >= lead.length()) lead = lines.get(i).lead;
            if (r.trim().isEmpty()) continue;
            if (joined.length() > 0) joined.append(lead);
            lead = "";
            joined.append(r);
        }
        return joined.toString();
    }

    /** The lines translated so far, up to the first one still missing, as one result (main thread). */
    private void notifyLines(String text, java.util.List<nie.translator.rtranslator.voice_translation._text_translation.TextParts.Part> lines, String[] results, long id, boolean isFinal, CustomLocale languageInput, CustomLocale languageOutput) {
        String all = joined(lines, results);
        boolean review = false;
        for (int i = 0; i < results.length && results[i] != null; i++) review |= nie.translator.rtranslator.jane.ReviewMarks.isMarked(results[i]);
        if (isFinal) {
            lastLines = new LineResults(text, lines, results.clone());
            nie.translator.rtranslator.jane.ReviewMarks.record(all, review);
            lastOutputText = new GuiMessage(new Message(global, all), languageInput, languageOutput, id, false, true);
        }
        notifyResult(text, all, null, id, isFinal, TranslateListener.ResultType.NORMAL, languageInput, languageOutput);
    }

    /**
     * magi.176 (setting jaFixDraft, Japanese -> Nepali voice): the sentence is translated at once and shown as a draft
     * (isFinal=false, not spoken) while Gemini Nano proofreads the Japanese beside it (AICore, not the translation worker).
     * Sentence unchanged (or no answer in time): the draft is confirmed as it is, no second translation. Sentence changed:
     * the corrected one is translated and replaces the draft under the same result ID (isFinal=true, spoken). Ordinary
     * translate() whenever proofreading cannot run (setting off, not ready, background, other language pair).
     */
    public void translateDraftFirst(final String textToTranslate, final CustomLocale languageInput, final CustomLocale languageOutput, int beamSize, boolean saveResults, Global.RTranslatorMode rtranslatorMode, @Nullable final TranslateListener responseListener) {
        //magi.318: Latin-only text on the Japanese side (English speech): shown as it is, not translated
        if (rtranslatorMode != Global.RTranslatorMode.TEXT_TRANSLATION_MODE && "ja".equals(languageInput.getCode())
                && nie.translator.rtranslator.jane.PlamoTranslator.latinOnly(textToTranslate)) {
            final long id = incrementCurrentResultID();
            Log.i("plamo", "latin-only text on the Japanese side: shown untranslated");
            mainHandler.post(() -> {
                if (responseListener != null) responseListener.onTranslatedText(textToTranslate, textToTranslate, null, id, true, TranslateListener.ResultType.NORMAL, languageInput, languageOutput);
                else notifyResult(textToTranslate, textToTranslate, null, id, true, TranslateListener.ResultType.NORMAL, languageInput, languageOutput);
            });
            return;
        }
        java.util.concurrent.Future<String> fixJob = null;
        if (rtranslatorMode != Global.RTranslatorMode.TEXT_TRANSLATION_MODE
                && "ja".equals(languageInput.getCode()) && "ne".equals(languageOutput.getCode())
                && nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaFix.enabled(global)
                && nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaFix.ready()) {
            String skip = nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaFix.skipReason(global);   //magi.191
            if (skip == null) {
                fixJob = nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaFix.start(textToTranslate);
            } else {
                Log.i("jafix", "proofreading skipped: " + skip);
                Log.i("metrics", "jafix_skip reason=" + skip.replace(' ', '_'));
            }
        }
        if (fixJob == null) {
            translate(textToTranslate, languageInput, languageOutput, beamSize, saveResults, rtranslatorMode, responseListener);
            return;
        }
        final java.util.concurrent.Future<String> job = fixJob;
        final long id = incrementCurrentResultID();   //reserved here: the draft, its confirmation and a rewrite all use it
        final Plan draft = new Plan(id, true, null);
        final TranslationCancellation.Ticket confirmTicket = cancellation.newTicket(rtranslatorMode.ordinal());
        final long fixStartMs = android.os.SystemClock.elapsedRealtime();
        translating.incrementAndGet();   //magi.202: busy while proofreading is awaited (the status label)
        fixWatcher.execute(() -> {
            //magi.202: proofreading answers in 0.2-0.6 s, the draft (PLaMo) took 1.3-4.6 s, and a draft confirmed as it
            //was never let Gemini Nano translate (device 12-08 16:26-16:32: 20 of 20 Japanese -> Nepali by PLaMo, Nano
            //ready and idle). The answer is awaited a moment first: the sentence (corrected or not) is then translated
            //once, by the usual path with Nano. The draft comes only when proofreading is slow
            String early = null;
            boolean answered = false;
            try {
                early = job.get(EARLY_FIX_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
                answered = true;
            } catch (java.util.concurrent.TimeoutException e) {
                //slow: the draft goes first, as before
            } catch (Exception e) {
                answered = true;   //failed: the sentence stands
            }
            if (answered) {
                translating.decrementAndGet();
                if (confirmTicket.isCancelled()) { Log.i("jafix", "cancelled: result " + id + " dropped"); return; }
                boolean changed = early != null && !early.trim().isEmpty() && !early.trim().equals(textToTranslate.trim());
                Log.i("jafix", "proofread before translating (" + (android.os.SystemClock.elapsedRealtime() - fixStartMs) + " ms): "
                        + (changed ? "corrected sentence" : "sentence unchanged") + ", one translation under result " + id);
                translateInternal(changed ? early.trim() : textToTranslate, languageInput, languageOutput, beamSize, saveResults, rtranslatorMode, responseListener, new Plan(id, false, null), confirmTicket);
                return;
            }
            translateInternal(textToTranslate, languageInput, languageOutput, beamSize, saveResults, rtranslatorMode, responseListener, draft, confirmTicket);
            translating.decrementAndGet();   //the draft is counted now
            String corrected = null;
            try {
                long left = nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaFix.timeoutMs() + 1000L - (android.os.SystemClock.elapsedRealtime() - fixStartMs);
                corrected = job.get(Math.max(1L, left), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                job.cancel(true);   //no answer in time: the sentence stands
            }
            if (confirmTicket.isCancelled()) {   //magi.177: the mode was cancelled (screen left): nothing more for this utterance
                pendingDrafts.remove(id);
                Log.i("jafix", "cancelled: result " + id + " dropped");
                return;
            }
            if (corrected != null && !corrected.trim().isEmpty() && !corrected.trim().equals(textToTranslate.trim())) {
                draft.superseded = true;   //a draft that has not started yet never runs
                Log.i("jafix", "sentence corrected: translating it again under result " + id);
                //magi.177: the ticket of the utterance (taken when it was planned): a cancel in between also stops this
                translateInternal(corrected.trim(), languageInput, languageOutput, beamSize, saveResults, rtranslatorMode, responseListener, new Plan(id, false, draft), confirmTicket);
            } else {
                translating.incrementAndGet();   //counted until the draft is confirmed, like a translation
                try {
                    translationExecutor.execute(() -> {   //after the draft, which the one worker runs first
                        try { confirmDraft(id, confirmTicket); } finally { translating.decrementAndGet(); }
                    });
                } catch (RuntimeException e) {
                    translating.decrementAndGet();
                    Log.w("jafix", "confirm not queued: " + e.getClass().getSimpleName());
                }
            }
        });
    }

    /** the draft of [id] becomes the final result as it is (translation worker thread) */
    private void confirmDraft(final long id, final TranslationCancellation.Ticket ticket) {
        final PendingDraft p = pendingDrafts.remove(id);
        if (p == null) return;   //never shown (failed, cancelled, empty): nothing to confirm
        if (ticket.isCancelled()) return;
        Log.i("jafix", "sentence unchanged: draft confirmed as result " + id);
        mainHandler.post(() -> {
            if (ticket.isCancelled()) return;
            if (p.listener != null) p.listener.onTranslatedText(p.text, p.translated, p.synonyms, id, true, p.type, p.in, p.out);
            else notifyResult(p.text, p.translated, p.synonyms, id, true, p.type, p.in, p.out);
        });
    }

    private boolean screenOff() {
        android.os.PowerManager pm = (android.os.PowerManager) global.getSystemService(android.content.Context.POWER_SERVICE);
        return pm != null && !pm.isInteractive();
    }

    /** @param givenTicket the utterance's ticket for a draft-first translation, null: a new one (taken at submit time) */
    private void translateInternal(final String textToTranslate, final CustomLocale languageInput, final CustomLocale languageOutput, int beamSize, boolean saveResults, Global.RTranslatorMode rtranslatorMode, @Nullable final TranslateListener responseListener, @Nullable final Plan plan, @Nullable final TranslationCancellation.Ticket givenTicket) {
        final TranslationCancellation.Ticket ticket = givenTicket != null ? givenTicket : cancellation.newTicket(rtranslatorMode.ordinal());
        terminatorLogPending = true;
        //counted from submission, as the UI may ask right after; for both overloads (the listener one was not
        //counted, so isTranslating() was false while it ran)
        translating.incrementAndGet();
        //the text screen's translation keeps the process running when the user leaves the app (it was frozen with
        //the app in the background: one piece of a long text took 345 s, device log magi.29)
        final boolean keepAlive = rtranslatorMode == Global.RTranslatorMode.TEXT_TRANSLATION_MODE;
        if (keepAlive && textTranslating.getAndIncrement() == 0) {
            nie.translator.rtranslator.voice_translation._text_translation.TranslationKeepAliveService.start(global);
        }
        final long submittedAtMs = android.os.SystemClock.elapsedRealtime();
        final boolean saidUnseen = screenOff();
        final boolean photo = keepAlive && inputFromPhoto;
        if (!photo) askEarly(textToTranslate, languageInput, languageOutput, translating.get() - 1, ticket);
        final Runnable t = new Runnable() {
            public void run() {
                //how long the request waited for the worker, and how many wait behind it
                long waitedMs = android.os.SystemClock.elapsedRealtime() - submittedAtMs;
                int behind = Math.max(0, translating.get() - 1);
                Log.i("queue", "translation waited " + waitedMs + "ms, " + behind + " behind");
                toServer = nie.translator.rtranslator.bigtr.keeper.BigTrMode.turn(waitedMs, behind);
                //magi.422 (setting voiceQueueDropStale): decided first, so a dropped sentence sets no PLaMo flags
                //(no history / no examples) that the next sentence would inherit
                final android.content.SharedPreferences turnSettings = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global);
                final int turn = turnRule.turn(waitedMs, behind, textToTranslate,
                        (rtranslatorMode != Global.RTranslatorMode.TEXT_TRANSLATION_MODE ? TurnRule.VOICE : 0) | (plan != null ? TurnRule.PLANNED : 0)
                                | (turnSettings.getBoolean(nie.translator.rtranslator.tools.StaleQueueDrop.KEY, false) ? TurnRule.DROP_STALE : 0)
                                | (turnSettings.getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.LONG_HISTORY_KEY, false) ? TurnRule.LONG_KEEPS_HISTORY : 0)
                                | (turnSettings.getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.BUSY_LAST_TURN_KEY, false) ? TurnRule.LAST_TURN_ON : 0)
                                | (turnSettings.getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.BUSY_NO_EXAMPLES_KEY, false) ? TurnRule.NO_EXAMPLES_ON : 0),
                        () -> nie.translator.rtranslator.tools.StaleQueueDrop.keep(textToTranslate)
                                || saidUnseen || screenOff(),   //nobody saw it: it is read when the screen comes back
                        turnSettings.getBoolean(nie.translator.rtranslator.voice_translation.neural_networks.voice.CutRule.KEY, false)
                                && nie.translator.rtranslator.tools.NativeLibs.available());
                final boolean stale = turn == TurnRule.STALE;
                //magi.317: busy or long: PLaMo translates this one without the conversation history
                nie.translator.rtranslator.jane.PlamoTranslator pt = plamoTranslator;
                if (pt != null) pt.setTightJaCap(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.TIGHT_JA_CAP_KEY, false));   //magi.351
                nie.translator.rtranslator.plamo.PlamoEngine engine = plamoEngine;
                if (pt != null && engine != null) {
                    boolean ahead = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                            .getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.READ_AHEAD_KEY, false);
                    pt.setReadAhead(engine.setExactReads(ahead) && ahead);
                    engine.setCompareThreads(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                            .getBoolean(nie.translator.rtranslator.plamo.PlamoEngine.THREADS_COMPARE_KEY, false));
                }
                if (pt != null) pt.setColdNoHistory(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.COLD_NO_HISTORY_KEY, false));
                if (pt != null) pt.setOneExample(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.ONE_EXAMPLE_KEY, false));   //magi.428
                if (pt != null) pt.setShortHistory(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.SHORT_HISTORY_KEY, false));   //magi.363
                if (pt != null) pt.setCountingFix(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.COUNTING_FIX_KEY, false));   //magi.403
                if (pt != null) pt.setNumberRepair(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean(nie.translator.rtranslator.jane.NumberRepair.KEY, false));   //magi.421
                nie.translator.rtranslator.jane.JaBelowZero.enabled = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean(nie.translator.rtranslator.jane.JaBelowZero.KEY, false);   //magi.422
                //magi.432: JaNumberPhrases / FixedTerms read these properties; on unless switched off in the settings
                System.setProperty("jane.jaPhrases", String.valueOf(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean("jaPhrases", true)));
                System.setProperty("jane.userGlossary", String.valueOf(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean(nie.translator.rtranslator.jane.UserGlossary.KEY, true)));
                System.setProperty("jane.fixedTerms", String.valueOf(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean("fixedTerms", true)));
                //magi.435: NeRequests / ViNormalizer (and ViRequests through it) read these properties; on unless switched off
                System.setProperty("jane.neRequests", String.valueOf(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean("neRequests", true)));
                System.setProperty("jane.viWords", String.valueOf(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean("viWords", true)));
                System.setProperty("jane.safetyCheck", String.valueOf(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean(nie.translator.rtranslator.jane.SafetyCheck.KEY, false)));   //a trial: off unless switched on
                System.setProperty("jane.jaTone", String.valueOf(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean("jaTone", true)));   //JaTone: the tone carried into the Japanese
                {   //rustText: the rules through the shared Rust crate (after the jane.* properties: a rule switched off keeps Java)
                    android.content.SharedPreferences sp = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global);
                    if (nie.translator.rtranslator.jane.MagiText.onDiff == null)
                        nie.translator.rtranslator.jane.MagiText.onDiff = (kind, in) -> android.util.Log.i("metrics", "rust_text_diff kind=" + kind);
                    //magi.614: the comparison counts outlive the app (numbers and kinds of rules only, outside the backup)
                    nie.translator.rtranslator.jane.MagiText.keepIn(new java.io.File(global.getNoBackupFilesDir(), "rust_text_totals"),
                            nie.translator.rtranslator.BuildConfig.VERSION_NAME);
                    boolean compare = sp.getBoolean("rustTextCompare", false);
                    String rest = !compare ? null
                            : nie.translator.rtranslator.tools.ThermalControl.easing() ? "warm phone"   //thermalProfile: no comparing on a warm phone
                            : nie.translator.rtranslator.tools.NoiseGuard.othersRest() ? "noise reduction is slow" : null;
                    nie.translator.rtranslator.jane.MagiText.configure(nie.translator.rtranslator.jane.MagiText.wanted(
                            sp.getBoolean("rustText", false), compare && rest == null), rest);
                }
                if (!stale && pt != null && textToTranslate != null && languageInput != null && languageOutput != null
                        && ("ja".equals(languageInput.getCode()) || "ne".equals(languageInput.getCode()))
                        && ("ja".equals(languageOutput.getCode()) || "ne".equals(languageOutput.getCode()))
                        && (turn & TurnRule.NO_HISTORY) != 0) {
                    boolean last = (turn & TurnRule.LAST_TURN) != 0;
                    if (last) pt.lastTurnNext(); else pt.noHistoryNext();
                    boolean noEx = (turn & TurnRule.NO_EXAMPLES) != 0;   //magi.422 (setting plamoBusyNoExamples): very busy
                    if (noEx) pt.noExamplesNext();
                    Log.i("plamo", "no history for this sentence (busy: waited " + waitedMs + "ms, " + behind + " behind, " + textToTranslate.length() + " chars)"
                            + (last ? ": the last turn only" : "") + (noEx ? ", no examples" : ""));
                }
                if (photo && !stale && pt != null && languageInput != null && languageOutput != null
                        && ("ja".equals(languageInput.getCode()) && "ne".equals(languageOutput.getCode())
                        || "ne".equals(languageInput.getCode()) && "ja".equals(languageOutput.getCode()))) pt.apartNext();
                String unsure = noHistoryText;
                if (!stale && pt != null && unsure != null && unsure.equals(textToTranslate)) {
                    noHistoryText = null;
                    pt.noHistoryNext();
                    Log.i("plamo", "no history for this sentence (unsure recognition)");
                }
                boolean skip = false;
                if (plan != null) {
                    if (plan.draftOnly && plan.superseded) {
                        plan.skipped = true; skip = true;
                        Log.i("jafix", "draft skipped: the corrected sentence is translated instead");
                    } else if (plan.after != null && !plan.after.skipped && !pendingDrafts.containsKey(plan.resultId)) {
                        skip = true;
                        Log.i("jafix", "correction skipped: the draft was not shown");
                    }
                }
                //magi.422 (setting voiceQueueDropStale): a voice sentence left far behind is not translated; it ends as
                //a final result, with a mark in the place of the translation (not read out). Never the text screen, never a
                //planned (jaFix) draft or correction, never an amount, a medicine or a "not" (StaleQueueDrop.keep)
                if (!skip && stale) {
                    skip = true;
                    Log.i("queue", "queue: dropped stale (waited " + waitedMs + "ms, " + behind + " behind)");
                    if (!ticket.isCancelled()) {   //a cancelled request delivers nothing, as before
                        final long droppedId = incrementCurrentResultID();
                        final String mark = nie.translator.rtranslator.tools.StaleQueueDrop.mark(global.getString(nie.translator.rtranslator.R.string.voice_queue_dropped));
                        mainHandler.post(() -> {
                            if (ticket.isCancelled()) return;
                            if (responseListener != null) responseListener.onTranslatedText(textToTranslate, mark, null, droppedId, true, TranslateListener.ResultType.NORMAL, languageInput, languageOutput);
                            else notifyResult(textToTranslate, mark, null, droppedId, true, TranslateListener.ResultType.NORMAL, languageInput, languageOutput);
                        });
                    }
                }
                try {
                    if (!skip) {
                        //magi.177: an ordinary translation reserves its ID now; it read the counter while it ran, and a
                        //draft-first utterance reserving one meanwhile shared its ID (partials and draft in one bubble)
                        final Plan now = plan != null ? plan : new Plan(incrementCurrentResultID(), false, null);
                        activePlan = now;
                        synchronized (waitedById) {
                            waitedById.put(now.resultId, waitedMs);
                            while (waitedById.size() > 16) waitedById.remove(waitedById.keySet().iterator().next());
                        }
                        performTextTranslation(textToTranslate, languageInput, languageOutput, beamSize, saveResults, rtranslatorMode, ticket, responseListener);
                    }
                } finally {
                    activePlan = null;
                    toServer = false;
                    if (!skip) {
                        nie.translator.rtranslator.jane.MagiText.sentenceDone();
                        nie.translator.rtranslator.tools.TrialEnds.translationDone(global);
                    }
                    String rustRules = nie.translator.rtranslator.jane.MagiText.line();
                    if (!skip && rustRules != null) Log.i("rust_text", rustRules);
                    if (!skip) warm = true;   //the models this translation needed are loaded now
                    translating.decrementAndGet();
                    if (keepAlive && textTranslating.decrementAndGet() == 0) {
                        nie.translator.rtranslator.voice_translation._text_translation.TranslationKeepAliveService.stop();
                    }
                }
            }
        };
        try {
            translationExecutor.execute(t);   //in submission order, one worker (a Thread per request waited on the lock, out of order)
        } catch (RuntimeException | Error e) {
            translating.decrementAndGet();   //the thread never ran: its finally will not
            if (keepAlive && textTranslating.decrementAndGet() == 0) {
                nie.translator.rtranslator.voice_translation._text_translation.TranslationKeepAliveService.stop();
            }
            throw e;
        }
    }

    /** magi.192: the token count of a piece of text (as tokenize(.., true)), counted once per text */
    private int countTokens(java.util.Map<String, Integer> cache, String text, CustomLocale in, CustomLocale out) {
        Integer n = cache.get(text);
        if (n == null) {
            n = tokenize(text, in, out, true).getInputIDs().length;
            cache.put(text, n);
        }
        return n;
    }

    public abstract static class TranslateListener extends TranslatorListener {
        public static enum ResultType {
            NORMAL,
            DICTIONARY
        }
        public abstract void onTranslatedText(String textToTranslate, String translatedText, @Nullable String[] synonyms, long resultID, boolean isFinal, ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage);
    }

    public void setLastInputText(@Nullable GuiMessage lastInputText){
        this.lastInputText = lastInputText;
    }

    @Nullable
    public GuiMessage getLastInputText() {
        return lastInputText;
    }

    @Nullable
    public GuiMessage getLastOutputText() {
        return lastOutputText;
    }

    public void resetLastOutput(){
        lastOutputText = null;
    }

    public void resetLastInputOutput(){
        lastInputText = null;
        lastOutputText = null;
    }

    public boolean isTranslating(){
        return translating.get() > 0;
    }

    /** translations waiting behind the running one */
    public int waiting() { return Math.max(0, translating.get() - 1); }

    /** magi.386: a text screen translation queued or running (isTranslating counts the voice modes' too) */
    public boolean isTextTranslating(){
        return textTranslating.get() > 0;
    }

    public void detectLanguage(final NeuralNetworkApiResult result, boolean forceResult, CustomLocale[] languages, final DetectLanguageListener responseListener) {
        float confidenceThreshold = 0.5F;
        if(forceResult){
            confidenceThreshold = 0.01F;
        }
        this.languageDetector.detectLanguage(result.getText(), confidenceThreshold, languages, new LanguageDetector.DetectLanguageListener() {
            @Override
            public void onSuccess(String languageCode) {
                if (languageCode == null || languageCode.equals("und")) {
                    responseListener.onFailure(new int[]{ErrorCodes.LANGUAGE_UNKNOWN}, 0);   //was new int[LANGUAGE_UNKNOWN]: an array of zeros, not the code
                    Log.i("language detection", "Can't identify language.");
                } else {
                    result.setLanguage(new CustomLocale(languageCode));
                    responseListener.onDetectedText(result);
                    Log.i("language detection", "Language: " + languageCode);
                }
            }
        });
    }

    public void detectLanguage(final NeuralNetworkApiResult firstResult, final NeuralNetworkApiResult secondResult, boolean forceResult, CustomLocale[] languages, final DetectMultiLanguageListener responseListener) {
        float confidenceThreshold = 0.5F;
        if(forceResult){
            confidenceThreshold = 0.01F;
        }
        this.languageDetector.detectLanguage(firstResult.getText(), confidenceThreshold, languages, new LanguageDetector.DetectLanguageListener() {
            @Override
            public void onSuccess(String languageCode) {
                boolean firstResultFailed = false;
                if (languageCode == null || languageCode.equals("und")) {
                    firstResultFailed = true;
                    Log.i("language detection", "Can't identify language.");
                } else {
                    firstResult.setLanguage(new CustomLocale(languageCode));
                    Log.i("language detection", "Language: " + languageCode);
                }
                detectSecondLanguage(firstResult, secondResult, forceResult, firstResultFailed, languages, responseListener);
            }
        });
    }

    private void detectSecondLanguage(final NeuralNetworkApiResult firstResult, final NeuralNetworkApiResult secondResult, boolean forceResult, boolean firstResultFailed, CustomLocale[] languages, final DetectMultiLanguageListener responseListener){
        float confidenceThreshold = 0.5F;
        if(forceResult){
            confidenceThreshold = 0.01F;
        }
        this.languageDetector.detectLanguage(secondResult.getText(), confidenceThreshold, languages, new LanguageDetector.DetectLanguageListener() {
            @Override
            public void onSuccess(String languageCode) {
                if (languageCode == null || languageCode.equals("und")) {  //detection of second result failed
                    Log.i("language detection", "Can't identify language.");
                    if (firstResultFailed) {  //detection of first result failed
                        responseListener.onFailure(new int[]{ErrorCodes.BOTH_RESULTS_FAIL}, 0);
                    }else{   //detection of first result success
                        responseListener.onDetectedText(firstResult, secondResult, ErrorCodes.SECOND_RESULT_FAIL);
                    }
                }else{  //detection of second result success
                    Log.i("language detection", "Language: " + languageCode);
                    secondResult.setLanguage(new CustomLocale(languageCode));
                    if (firstResultFailed) {  //detection of first result failed
                        responseListener.onDetectedText(firstResult, secondResult, ErrorCodes.FIRST_RESULT_FAIL);
                    }else{    //detection of first result success
                        responseListener.onDetectedText(firstResult, secondResult, ErrorCodes.BOTH_RESULTS_SUCCESS);
                    }
                }
            }
        });
    }

    public abstract static class DetectLanguageListener extends TranslatorListener {
        public abstract void onDetectedText(NeuralNetworkApiResult result);
    }

    public abstract static class DetectMultiLanguageListener extends TranslatorListener {
        public abstract void onDetectedText(NeuralNetworkApiResult firstResult, NeuralNetworkApiResult secondResult, int message);
    }

    private static final String[] CLAUSE_SEPARATORS = {"、", "，", ",", "；", ";", "：", ":", " "};

    /**
     * Pieces of {@code sentence} of at most {@code maxTokens} tokens each: cut after clause separators (the first
     * kind that occurs), pieces regrouped greedily; a piece without any separator is halved until it fits.
     */
    private List<String> splitOversize(String sentence, int maxTokens, CustomLocale in, CustomLocale out) {
        List<String> res = new ArrayList<>();
        if (sentence.isEmpty() || tokenize(sentence, in, out, true).getInputIDs().length <= maxTokens) { res.add(sentence); return res; }
        for (String sep : CLAUSE_SEPARATORS) {
            if (!sentence.contains(sep)) continue;
            List<String> parts = new ArrayList<>();
            int from = 0;
            for (int at = sentence.indexOf(sep); at >= 0; at = sentence.indexOf(sep, at + sep.length())) {
                parts.add(sentence.substring(from, at + sep.length()));
                from = at + sep.length();
            }
            if (from < sentence.length()) parts.add(sentence.substring(from));
            if (parts.size() < 2) continue;
            StringBuilder cur = new StringBuilder();
            for (String part : parts) {
                String next = cur + part;
                if (cur.length() > 0 && tokenize(next, in, out, true).getInputIDs().length > maxTokens) {
                    res.addAll(splitOversize(cur.toString(), maxTokens, in, out));
                    cur.setLength(0);
                }
                cur.append(part);
            }
            //magi.212 desk check: a piece equal to the whole sentence (token counts not adding up part by part) would
            //recurse on itself for ever: halved below instead
            if (cur.length() > 0 && cur.length() < sentence.length()) { res.addAll(splitOversize(cur.toString(), maxTokens, in, out)); return res; }
            if (cur.length() == 0) return res;
            res.clear();
            break;
        }
        //no separator left: halve (on a code point boundary)
        int mid = sentence.offsetByCodePoints(0, sentence.codePointCount(0, sentence.length()) / 2);
        if (mid <= 0 || mid >= sentence.length()) { res.add(sentence); return res; }
        res.addAll(splitOversize(sentence.substring(0, mid), maxTokens, in, out));
        res.addAll(splitOversize(sentence.substring(mid), maxTokens, in, out));
        return res;
    }

    public void loadLanguageResources(@NonNull CustomLocale srcLang, @NonNull CustomLocale tgtLang, Global.RTranslatorMode rtranslatorMode, @Nullable GeneralListener listener){
        //in call order: two quick language changes loaded in the order they were made, the last one kept
        resourceExecutor.execute(() -> {
            synchronized (langResourcesLock) {
                try {
                    //execution of language resource loading
                    languageResourcesManager.setLanguageResources(srcLang, tgtLang, rtranslatorMode);
                    //we notify the success of the loading
                    mainHandler.post(() -> {
                        if(listener != null) listener.onSuccess();
                    });
                } catch (Exception e) {
                    e.printStackTrace();
                    //the cause (load failure, missing/corrupt file, ...) as an error code the caller can act on (was 0)
                    final int code = TranslationEngineErrorCode.fromThrowable(e).toLegacyCode();
                    if(listener != null) mainHandler.post(() -> listener.onFailure(new int[]{code}, 0));
                } catch (OutOfMemoryError e) {
                    final int code = TranslationEngineErrorCode.OUT_OF_MEMORY.toLegacyCode();
                    if(listener != null) mainHandler.post(() -> listener.onFailure(new int[]{code}, 0));
                }
            }
        });
    }

    public LanguageResourcesManager getLanguageResourcesManager() {
        return languageResourcesManager;
    }

    public int getMode(){
        return mode;
    }

    public void addCallback(final TranslateListener callback) {
        callbacks.add(callback);
    }

    public void removeCallback(TranslateListener callback) {
        callbacks.remove(callback);
    }

    private void notifyResult(String textToTranslate, String text, @Nullable String[] synonyms, long resultID, boolean isFinal, TranslateListener.ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage) {
        for (TranslateListener callback : callbacks) {
            callback.onTranslatedText(textToTranslate, text, synonyms, resultID, isFinal, resultType, inputLanguage, outputLanguage);
        }
    }

    private void notifyError(int[] reasons, long value) {
        for (TranslateListener callback : callbacks) {
            callback.onFailure(reasons, value);
        }
    }

    private void performTextTranslation(final String textToTranslate, final CustomLocale inputLanguage, final CustomLocale outputLanguage, int beamSize, boolean saveResults, Global.RTranslatorMode rtranslatorMode, final TranslationCancellation.Ticket ticket, @Nullable final TranslateListener responseListener) {
        translationLock.lock();
        try {
            if (ticket.isCancelled()) {   //cancelled while queued: deliver nothing
                Log.i("translator", "translation cancelled before start (" + TranslationEngineErrorCode.INFERENCE_CANCELLED + ")");
                return;
            }
            try {
                cancellation.begin(ticket);
            } catch (OrtException e) {
                Log.w("translator", "RunOptions unavailable, cancellation limited to decoder steps");
            }
            currentTicket = ticket;
            try {
                performTextTranslationLocked(textToTranslate, inputLanguage, outputLanguage, beamSize, saveResults, rtranslatorMode, ticket, responseListener);
            } finally {
                currentTicket = null;
                cancellation.end(ticket);
            }
        } finally {
            translationLock.unlock();
        }
    }

    /** What every translation gets after its engine, whichever wrote it: the subject, the tone, the word table's check, the digits, the safety mark. */
    private String finished(String shownText, String textToTranslate, CustomLocale inputLanguage, CustomLocale outputLanguage, String finalResult,
                            boolean chosenWhole, boolean viDoubtNote) {
        //ja -> vi: a symptom said without a subject keeps none in the Vietnamese ("tôi" the model guessed goes), whichever engine wrote it
        if (!chosenWhole && !viDoubtNote && finalResult != null && textToTranslate != null
                && "ja".equals(inputLanguage.getCode()) && "vi".equals(outputLanguage.getCode())) {
            String unsaid = nie.translator.rtranslator.jane.ViUnsaidSubject.drop(textToTranslate, finalResult);
            if (!unsaid.equals(finalResult)) {
                Log.i("vi_unsaid", "ja->vi: the guessed tôi left out");
                finalResult = unsaid;
            }
        }
        //vi -> ja: a 彼 / 彼女 the model put in for bà or ông, the one spoken to, goes, whichever engine wrote it
        if (!chosenWhole && !viDoubtNote && finalResult != null && textToTranslate != null
                && "vi".equals(inputLanguage.getCode()) && "ja".equals(outputLanguage.getCode())) {
            String unsaid = nie.translator.rtranslator.jane.JaUnsaidPerson.drop(textToTranslate, finalResult);
            if (!unsaid.equals(finalResult)) {
                Log.i("vi_unsaid", "vi->ja: the guessed 彼 / 彼女 left out");
                if (nie.translator.rtranslator.jane.ReviewMarks.isMarked(finalResult)) nie.translator.rtranslator.jane.ReviewMarks.record(unsaid, true);
                finalResult = unsaid;
            }
        }
        //ne -> ja: उहाँ, the one a colleague is told about, is said when the Japanese names nobody, whichever engine wrote it
        if (!chosenWhole && !viDoubtNote && finalResult != null && textToTranslate != null
                && "ne".equals(inputLanguage.getCode()) && "ja".equals(outputLanguage.getCode())) {
            String about = nie.translator.rtranslator.jane.JaAboutPerson.say(textToTranslate, finalResult);
            if (!about.equals(finalResult)) {
                Log.i("ne_about", "ne->ja: the one told about said");
                if (nie.translator.rtranslator.jane.ReviewMarks.isMarked(finalResult)) nie.translator.rtranslator.jane.ReviewMarks.record(about, true);
                finalResult = about;
            }
        }
        //the tone of the Nepali / Vietnamese (है, nhé -> ね; said to a close person -> plain Japanese), whichever engine wrote it;
        //before viAnswer.asked and the bubble, so what is shown, read aloud and remembered is the same text. Setting jaTone.
        //A whole sentence of the user's word table (chosenWhole) stays as it was chosen
        if (!chosenWhole && !viDoubtNote && finalResult != null && textToTranslate != null && "ja".equals(outputLanguage.getCode())) {
            String toned = nie.translator.rtranslator.jane.JaTone.fit(textToTranslate, inputLanguage.getCode(), finalResult);
            if (!toned.equals(finalResult)) {
                Log.i("ja_tone", inputLanguage.getCode() + "->ja tone carried over");
                //the mark "to be checked" is kept by the text: it goes on to the new one
                if (nie.translator.rtranslator.jane.ReviewMarks.isMarked(finalResult)) nie.translator.rtranslator.jane.ReviewMarks.record(toned, true);
            }
            finalResult = toned;
        }
        //a chosen translation of the word table is not in the result (an engine without hints, or left out): marked to be checked
        int wordsMissing = viDoubtNote ? 0 : nie.translator.rtranslator.jane.UserGlossary.missing(inputLanguage.getCode(), outputLanguage.getCode(), shownText, finalResult);
        if (wordsMissing > 0) {
            Log.i("words", "chosen translations missing: " + wordsMissing);
            nie.translator.rtranslator.jane.ReviewMarks.record(finalResult, true);
        }
        //Nepali with Arabic digits (१७:०० -> 17:00), whichever engine wrote it: what is shown, read aloud, copied and saved
        if (!chosenWhole) {
            String digits = nie.translator.rtranslator.jane.NeDigits.shown(outputLanguage.getCode(), finalResult);
            if (digits != null && !digits.equals(finalResult) && nie.translator.rtranslator.jane.ReviewMarks.isMarked(finalResult))
                nie.translator.rtranslator.jane.ReviewMarks.record(digits, true);
            finalResult = digits;
        }
        //setting safetyCheck, Japanese <-> Vietnamese, whichever engine wrote it (a photo's lines too): marked to be checked
        if (!chosenWhole && !viDoubtNote && safetyWrong(textToTranslate, inputLanguage.getCode(), outputLanguage.getCode(), finalResult) != null) {
            Log.i("translation", inputLanguage.getCode() + "->" + outputLanguage.getCode() + " safety check: marked to be checked");
            nie.translator.rtranslator.jane.ReviewMarks.record(finalResult, true);
        }
        return finalResult;
    }

    /** the rules around the model, told by {@link #throughRules}: this sentence only, asked of nobody else */
    private boolean ruling() { return nie.translator.rtranslator.jane.PlamoTranslator.only.get() != null; }

    /**
     * A kept sentence through everything the app does before and after the model (dialect, word table, set phrases, hints,
     * checks, repairs, tone, digits, marks), with {@code far} in the place of the model and apart from the conversation:
     * the phone's own model writes nothing. Null: {@code far} had no answer, or the checks threw it away.
     * Not on the main thread; a spoken sentence goes first.
     */
    @Nullable
    public String throughRules(String shownText, String src, String tgt, nie.translator.rtranslator.jane.PlamoTranslator.Remote far) {
        CustomLocale in = CustomLocale.getInstance(src), out = CustomLocale.getInstance(tgt);
        if (!isJaNePair(in, out) && !jaVi(src, tgt)) return null;
        translationLock.lock();
        nie.translator.rtranslator.jane.PlamoTranslator.only.set(far);
        try {
            if (!speedPlamo()) return null;
            nie.translator.rtranslator.jane.UserGlossary.refresh(new File(global.getFilesDir(), nie.translator.rtranslator.jane.UserDictionary.DIR_NAME));
            String chosen = nie.translator.rtranslator.jane.UserGlossary.whole(src, tgt, shownText);
            if (chosen != null) return chosen;
            String text = "ja".equals(src) ? nie.translator.rtranslator.jane.Glossary.nameTablets(nie.translator.rtranslator.jane.ShinshuDialect.toStandard(shownText), tgt) : shownText;
            String got;
            if (jaVi(src, tgt)) {
                nie.translator.rtranslator.jane.ViPhrases phrases = "ja".equals(src) ? builtinViPhrases() : null;
                got = phrases == null ? null : phrases.lookupJaVi(text);
                String[] dictionary = got != null || !global.isUseTranslationDictionaries() ? null : performDictionaryTranslation(text, in, out);
                if (dictionary != null && dictionary.length > 0) got = dictionary[0];
                if (got == null) got = translateJaViWithPlamo(text, src, tgt, null);
            } else {
                nie.translator.rtranslator.jane.PlamoTranslator pt = plamoTranslator;
                if (pt == null) return null;
                pt.apartNext();
                got = translateJaNeWithPlamo(text, in, out);
            }
            return got == null || got.trim().isEmpty() ? null : finished(shownText, text, in, out, got, false, false);
        } catch (RuntimeException e) {
            Log.i("retranslate", "rules not finished: " + e.getClass().getSimpleName());
            return null;
        } finally {
            nie.translator.rtranslator.jane.PlamoTranslator.only.remove();
            translationLock.unlock();
        }
    }

    private final java.util.concurrent.ExecutorService earlyExecutor = java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
        Thread w = new Thread(r, "bigtr-early");
        w.setDaemon(true);
        return w;
    });

    /** high-accuracy mode, a sentence that has to wait: the server is asked for it now, beside the ones before it. The rules
     *  run on a copy apart from the conversation, only to find what they would ask; the sentence's own turn takes the
     *  answers (and asks by itself where its text came out differently) */
    private void askEarly(String shownText, CustomLocale in, CustomLocale out, int before, TranslationCancellation.Ticket ticket) {
        if (shownText == null || in == null || out == null || !nie.translator.rtranslator.bigtr.keeper.BigTrMode.early(before)) return;
        final String src = in.getCode(), tgt = out.getCode();
        final boolean vi = jaVi(src, tgt);
        final nie.translator.rtranslator.jane.Glossary words = janeGlossary;
        final nie.translator.rtranslator.jane.PhraseBook phrases = janePhraseBook;
        if (!vi && (!isJaNePair(in, out) || words == null)) return;
        earlyExecutor.execute(() -> {
            if (ticket.isCancelled()) return;
            final nie.translator.rtranslator.jane.PlamoTranslator.Remote far = (s, t, text, conversation) -> ticket.isCancelled() ? null
                    : nie.translator.rtranslator.bigtr.keeper.BigTrMode.askEarly(s, t, text);
            try {
                if (nie.translator.rtranslator.jane.UserGlossary.whole(src, tgt, shownText) != null) return;
                String text = "ja".equals(src) ? nie.translator.rtranslator.jane.Glossary.nameTablets(nie.translator.rtranslator.jane.ShinshuDialect.toStandard(shownText), tgt) : shownText;
                if (vi) {
                    nie.translator.rtranslator.jane.ViPhrases known = "ja".equals(src) ? builtinViPhrases() : null;
                    if (known == null || known.lookupJaVi(text) == null) far.complete(src, tgt, jaViRead(text, src), null);
                    return;
                }
                nie.translator.rtranslator.jane.PlamoTranslator copy = new nie.translator.rtranslator.jane.PlamoTranslator(
                        (prompt, maxTokens, stops) -> { throw new IllegalStateException("no model"); }, words);
                copy.setPhraseBook(phrases);
                copy.setExamples(false);
                nie.translator.rtranslator.jane.PlamoTranslator.only.set(far);
                copy.translate(text, src, tgt);
            } catch (Exception e) {   //the sentence's own turn asks again
                Log.i("bigtr", "early: not asked (" + e.getClass().getSimpleName() + ")");
            } finally {
                nie.translator.rtranslator.jane.PlamoTranslator.only.remove();
            }
        });
    }

    /** Posts a failure unless the request was cancelled (a cancelled request delivers nothing, SPEC v2 part 3 §16.5). */
    private void postFailure(final TranslationCancellation.Ticket ticket, @Nullable final TranslateListener responseListener, final TranslationEngineErrorCode code) {
        if (code == TranslationEngineErrorCode.INFERENCE_CANCELLED || ticket.isCancelled()) {
            final Plan cancelledPlan = activePlan;
            if (cancelledPlan != null) pendingDrafts.remove(cancelledPlan.resultId);   //magi.177: no draft kept for a cancelled utterance
            Log.i("translator", "translation cancelled (" + TranslationEngineErrorCode.INFERENCE_CANCELLED + ")");
            return;
        }
        Log.e("translation_error", "translation failed: " + code);
        postFailure(ticket, responseListener, code.toLegacyCode(), code.toString());
    }

    /**
     * magi.383: a failure with a legacy code (also the "Madlad missing" / "languages not supported" exits, which posted
     * the error themselves and so left a draft-first utterance's draft a draft for ever when its correction failed there).
     */
    private void postFailure(final TranslationCancellation.Ticket ticket, @Nullable final TranslateListener responseListener, final int legacy, final String why) {
        //magi.176: the corrected sentence could not be translated: the draft already shown becomes the result (otherwise it
        //stays a draft for ever: no speech, no next turn)
        final Plan failedPlan = activePlan;
        if (failedPlan != null && failedPlan.after != null) {
            final PendingDraft draft = pendingDrafts.remove(failedPlan.resultId);
            if (draft != null) {
                Log.w("jafix", "correction failed (" + why + "): draft confirmed as result " + failedPlan.resultId);
                mainHandler.post(() -> {
                    if (ticket.isCancelled()) return;
                    if (draft.listener != null) draft.listener.onTranslatedText(draft.text, draft.translated, draft.synonyms, failedPlan.resultId, true, draft.type, draft.in, draft.out);
                    else notifyResult(draft.text, draft.translated, draft.synonyms, failedPlan.resultId, true, draft.type, draft.in, draft.out);
                });
                return;
            }
        }
        if (responseListener != null) {
            mainHandler.post(() -> { if (!ticket.isCancelled()) responseListener.onFailure(new int[]{legacy}, 0); });
        } else {
            mainHandler.post(() -> { if (!ticket.isCancelled()) notifyError(new int[]{legacy}, 0); });
        }
    }

    private void performTextTranslationLocked(final String shownText, final CustomLocale inputLanguage, final CustomLocale outputLanguage, int beamSize, boolean saveResults, Global.RTranslatorMode rtranslatorMode, final TranslationCancellation.Ticket ticket, @Nullable final TranslateListener responseListener) {
        liveTranslation = rtranslatorMode != Global.RTranslatorMode.TEXT_TRANSLATION_MODE;
        //magi.234: Shinshu dialect words in standard Japanese for the translator (ShinshuDialect); the result keeps the
        //text as it was said (shownText), as the bubble shows it
        final String textToTranslate = inputLanguage != null && "ja".equals(inputLanguage.getCode())
                ? nie.translator.rtranslator.jane.Glossary.nameTablets(nie.translator.rtranslator.jane.ShinshuDialect.toStandard(shownText),
                        outputLanguage != null ? outputLanguage.getCode() : null)
                : shownText;
        if (textToTranslate != null && !textToTranslate.equals(shownText)) android.util.Log.i("dialect", "standardised for the translator: " + nie.translator.rtranslator.tools.PrivacyLog.text(textToTranslate));
        try {
            long initTime = System.currentTimeMillis();
            String finalResult = null;
            android.util.Log.i("result", "Translation input: " + nie.translator.rtranslator.tools.PrivacyLog.text(textToTranslate));
            if(saveResults) {
                lastInputText = new GuiMessage(new Message(global, shownText), inputLanguage, outputLanguage, false, true);
            }
            boolean isDictionaryResult = false;  //will be true and remain true only if all the splits of the text are translated by a dictionary
            String[] synonyms = null;

            int performMode = mode != -1 ? mode : releasedMode;   //a model released on memory pressure is reloaded here
            if(global.isUseMozillaForVoiceTranslation() && (rtranslatorMode == Global.RTranslatorMode.CONVERSATION_MODE || rtranslatorMode == Global.RTranslatorMode.WALKIE_TALKIE_MODE)){
                performMode = MOZILLA;
            }

            //MagiTranslator: ja<->ne with PLaMo first, before a model is chosen (and loaded): when PLaMo translates,
            //Madlad is neither required nor loaded (REMAINING 21). Only when PLaMo cannot (not installed, license,
            //CPU, error) the path below runs, and that path still needs Madlad for Nepali.
            //setting nanoJaNe: Gemini Nano starts at once on AICore, beside the phrase book lookups below (CPU);
            //collected after them, cancelled when they answer
            //magi.180: not for the draft of a jaFixDraft utterance: Gemini Nano is proofreading the same sentence on AICore
            //at that moment, and the two calls ran one after the other there (the draft waited, or timed out to PLaMo,
            //and the proofreading came late). The draft is PLaMo's (shown as it is written); a corrected sentence is
            //translated after the proofreading, when AICore is free, and may use Nano.
            //the user's word table: a text that is one row of it is answered with the chosen translation, by no model
            nie.translator.rtranslator.jane.UserGlossary.refresh(new File(global.getFilesDir(), nie.translator.rtranslator.jane.UserDictionary.DIR_NAME));
            final String chosenWhole = nie.translator.rtranslator.jane.UserGlossary.whole(inputLanguage.getCode(), outputLanguage.getCode(), shownText);
            final Plan nanoPlan = activePlan;
            final boolean proofreadingNow = nanoPlan != null && nanoPlan.draftOnly;
            java.util.concurrent.Future<String> nanoJob = null;
            //magi.236: a sentence of the phrase book is answered from it at once: Nano is not started for it (it was started,
            //took AICore and the nano-jane lane, and was cancelled a moment later)
            boolean phraseHit = janePhraseBook != null && janePhraseBook.lookupJaNe(textToTranslate) != null;
            if ("ja".equals(inputLanguage.getCode()) && "ne".equals(outputLanguage.getCode()) && !proofreadingNow && !phraseHit && chosenWhole == null
                    && nanoOn(nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaNe.enabled(global))) {
                java.util.List<String> terms = new java.util.ArrayList<>(), required = new java.util.ArrayList<>();
                nanoTerms(textToTranslate, terms, required);
                nanoJob = nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaNe.start(textToTranslate, terms, required, nanoNames(textToTranslate));
            }
            //magi.163, setting nanoJaVi: Japanese <-> Vietnamese by Gemini Nano before HY-MT (NanoViCheck decides)
            java.util.concurrent.Future<String> nanoViJob = null;
            String nanoViRead = null;   //what Nano read (setting viBothDoubtful asks for its rejected answer by it)
            //desk review magi.164: a whole-sentence hit of the user's dictionaries wins, as on the HY-MT path;
            //magi.267: looked up before Nano starts (it was started on AICore and cancelled when they answered)
            final boolean jaViPair = ("ja".equals(inputLanguage.getCode()) && "vi".equals(outputLanguage.getCode()))
                    || ("vi".equals(inputLanguage.getCode()) && "ja".equals(outputLanguage.getCode()));
            //magi.291: a built-in ja-vi phrase is looked up before Nano starts too (Nano was started and then cancelled,
            //logged as "cancelled: HY-MT used" although the phrase book answered)
            nie.translator.rtranslator.jane.ViPhrases.countingFix = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                    .getBoolean(nie.translator.rtranslator.jane.PlamoTranslator.COUNTING_FIX_KEY, false);   //magi.405
            final boolean viPhraseHit = "ja".equals(inputLanguage.getCode()) && "vi".equals(outputLanguage.getCode())
                    && builtinViPhrases() != null && builtinViPhrases().lookupJaVi(textToTranslate) != null;
            //magi.470: a short answer (いいです) to the question just asked in Vietnamese, written out for Nano / PLaMo, and its
            //direction checked below whichever engine translated it. The phrase table and the user's dictionaries win, as
            //before; either way the question is used up
            final long viConversation = viAnswer.conversation();
            final boolean jaToVi = "ja".equals(inputLanguage.getCode()) && "vi".equals(outputLanguage.getCode());
            nie.translator.rtranslator.jane.ViAnswer.Reading viRead = null;
            if (liveTranslation && jaToVi) {
                viRead = viAnswer.read(textToTranslate, rid(), System.currentTimeMillis());
                if (viRead.kind != nie.translator.rtranslator.jane.JaAnswer.Kind.NONE && (viPhraseHit || (global.isUseTranslationDictionaries()
                        && performDictionaryTranslation(textToTranslate, inputLanguage, outputLanguage) != null))) viRead = null;
            }
            final nie.translator.rtranslator.jane.JaAnswer.Kind viAnswerKind = viRead == null ? nie.translator.rtranslator.jane.JaAnswer.Kind.NONE : viRead.kind;
            final String viText = viAnswerKind == nie.translator.rtranslator.jane.JaAnswer.Kind.NONE ? textToTranslate : viRead.text;   //what Nano / PLaMo read
            if (viAnswerKind != nie.translator.rtranslator.jane.JaAnswer.Kind.NONE) Log.i("vi_answer", "short answer read as " + viAnswerKind);
            if (chosenWhole != null) {
                android.util.Log.i("words", "the user's word table answered");
            } else if (viPhraseHit) {
                android.util.Log.i("nano_javi", "phrase book hit: Nano not started");
            } else if (jaViPair && nanoOn(nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaVi.enabled(global))
                    && global.isUseTranslationDictionaries() && performDictionaryTranslation(textToTranslate, inputLanguage, outputLanguage) != null) {
                android.util.Log.i("nano_javi", "dictionary hit: Nano not started");
            } else if (nanoOn(nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaVi.enabled(global))) {
                //the rewrites and hints PLaMo gets: without them Nano read "có ... đâu" (it is not so) as yes (device 12-25)
                String nanoRead = viText;
                java.util.List<String[]> nanoHints = new java.util.ArrayList<>();
                if (jaViPair) try {
                    nanoRead = jaViRead(viText, inputLanguage.getCode());
                    for (nie.translator.rtranslator.jane.Glossary.Term t : jaViHints(nanoRead, inputLanguage.getCode(), outputLanguage.getCode())) nanoHints.add(new String[]{t.source, t.target});
                } catch (RuntimeException e) {
                    android.util.Log.w("nano_javi", "hints left out: " + e.getClass().getSimpleName());
                }
                nanoViRead = nanoRead;
                nanoViJob = nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaVi.start(nanoRead, nanoHints, inputLanguage.getCode(), outputLanguage.getCode(),
                        nie.translator.rtranslator.voice_translation.neural_networks.voice.NameHints.withDefaults(androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getString(nie.translator.rtranslator.voice_translation.neural_networks.voice.NameHints.KEY, "")));   //magi.165: registered names
            }
            String nanoJaNe = null;
            if (nanoJob != null) {
                //the phrase book wins; an unloaded phrase book does not stop Nano
                if (janePhraseBook != null && janePhraseBook.lookupJaNe(textToTranslate) != null) nanoJob.cancel(true);
                else {
                    try {
                        nanoJaNe = nanoJob.get(nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaNe.timeoutMs() + 500, java.util.concurrent.TimeUnit.MILLISECONDS);
                        nanoJaNe = nie.translator.rtranslator.jane.NeWordFix.fix(nanoJaNe);   //magi.283: Nano's Hindi words too
                    } catch (Exception e) {
                        nanoJob.cancel(true);
                        android.util.Log.w("nano_jane", "no answer in time (" + e.getClass().getSimpleName() + "): existing translation used");
                    }
                }
                ticket.throwIfCancelled();
            }
            //magi.207: a whole sentence in the built-in ja-vi phrases is answered from there (no Nano, no HY-MT)
            if ("ja".equals(inputLanguage.getCode()) && "vi".equals(outputLanguage.getCode())) {
                nie.translator.rtranslator.jane.ViPhrases vp = builtinViPhrases();
                String hit = vp == null ? null : vp.lookupJaVi(textToTranslate);
                if (hit != null) {
                    if (nanoViJob != null) nanoViJob.cancel(true);
                    nanoViJob = null;
                    nanoJaNe = hit;
                    android.util.Log.i("nano_javi", "phrase book hit: answered without Nano / HY-MT");
                }
            }
            if (nanoViJob != null) {
                try {
                    nanoJaNe = nanoViJob.get(nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaVi.timeoutMs() + 500, java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (Exception e) {
                    nanoViJob.cancel(true);
                    android.util.Log.w("nano_javi", "no answer in time (" + e.getClass().getSimpleName() + "): HY-MT used");
                }
                ticket.throwIfCancelled();
            }
            if (chosenWhole != null) nanoJaNe = chosenWhole;   //over the built-in phrases too
            final boolean nanoUsed = nanoJaNe != null;
            String plamoDirect = null;
            boolean plamoViUsed = false;   //magi.300: for the engine in the log
            boolean viDoubtNote = false;   //the result is the note of viBothDoubtful, not a translation
            //magi.378 (desk check of the A/B): PLaMo's own time, for speed_vs_nano and the A/B line. From the start of the
            //request it also held the wait for a Nano answer that did not come (ja->ne up to 6.5 s), counted as PLaMo's
            long plamoMs = -1;
            final boolean plamoTried = !nanoUsed && isJaNePair(inputLanguage, outputLanguage) && nie.translator.rtranslator.plamo.PlamoModels.usable(global.getFilesDir()) != null;
            if (plamoTried) {
                //drafts: shown at once with this result's ID (isFinal=false) and replaced by the checked result;
                //at most one update per 100 ms
                final long draftID = rid();
                final CustomLocale draftIn = inputLanguage, draftOut = outputLanguage;
                final long[] lastDraftAt = {0};
                plamoDraft = written -> {
                    final String draft = nie.translator.rtranslator.jane.NeDigits.shown(draftOut.getCode(), written);
                    long now = android.os.SystemClock.uptimeMillis();
                    if (draft == null || draft.trim().isEmpty() || ticket.isCancelled() || now - lastDraftAt[0] < 100) return;
                    lastDraftAt[0] = now;
                    if (responseListener != null) mainHandler.post(() -> { if (!ticket.isCancelled()) responseListener.onTranslatedText(shownText, draft, null, draftID, false, TranslateListener.ResultType.NORMAL, draftIn, draftOut); });
                    else mainHandler.post(() -> { if (!ticket.isCancelled()) notifyResult(shownText, draft, null, draftID, false, TranslateListener.ResultType.NORMAL, draftIn, draftOut); });
                };
                nie.translator.rtranslator.jane.PlamoTranslator fallbackPt = plamoTranslator;
                if (nanoJob != null && fallbackPt != null) {   //magi.263: Nano tried, not used
                    fallbackPt.fallbackAfterNano();
                    android.util.Log.i("plamo", "fallback after Nano: translated without the conversation");
                }
                long plamoT0 = System.currentTimeMillis();
                try {
                    plamoDirect = translateJaNeWithLibrary(textToTranslate, inputLanguage, outputLanguage, beamSize, JANE_PLAMO_ONLY);
                } finally {
                    plamoDraft = null;
                }
                plamoMs = System.currentTimeMillis() - plamoT0;
                if (plamoDirect == null) noteFallback(draftID);   //magi.414: for the "timeline" line
                ticket.throwIfCancelled();
            }
            //magi.294: Japanese <-> Vietnamese not answered by Nano or the phrase table: PLaMo before HY-MT; the user's
            //dictionaries still win (looked up as on the HY-MT path)
            if (jaViPair && !nanoUsed && plamoDirect == null && !plamoForJaVi()) {   //magi.296: why HY-MT translates
                Log.i("plamo_vi", "PLaMo not used: " + plamoViStatus());
            }
            if (jaViPair && !nanoUsed && plamoDirect == null && plamoForJaVi()
                    && !(global.isUseTranslationDictionaries() && performDictionaryTranslation(textToTranslate, inputLanguage, outputLanguage) != null)) {
                long plamoT0 = System.currentTimeMillis();
                //magi.414 (setting plamoViDraft): the text is shown while it is written, under this result's ID
                //(isFinal=false), as the ja<->ne drafts above: not an empty one, none after a cancel, one per 100 ms.
                //The consumer runs inside the engine's call on this thread: it only decides and posts
                final nie.translator.rtranslator.tools.DraftThrottle viDrafts = new nie.translator.rtranslator.tools.DraftThrottle(100);
                final long viDraftID = rid();
                final CustomLocale viIn = inputLanguage, viOut = outputLanguage;
                final long viT0 = android.os.SystemClock.uptimeMillis();
                final java.util.function.Consumer<String> viDraft = !androidx.preference.PreferenceManager.getDefaultSharedPreferences(global)
                        .getBoolean(KEY_PLAMO_VI_DRAFT, true) ? null : viPart -> {
                    boolean viFirst = !viDrafts.shown();
                    if (!viDrafts.accept(viPart, ticket.isCancelled(), android.os.SystemClock.uptimeMillis())) return;
                    if (viFirst) Log.i("plamo_vi", "first draft after " + (viDrafts.firstAt() - viT0) + " ms");
                    if (responseListener != null) mainHandler.post(() -> { if (!ticket.isCancelled()) responseListener.onTranslatedText(shownText, viPart, null, viDraftID, false, TranslateListener.ResultType.NORMAL, viIn, viOut); });
                    else mainHandler.post(() -> { if (!ticket.isCancelled()) notifyResult(shownText, viPart, null, viDraftID, false, TranslateListener.ResultType.NORMAL, viIn, viOut); });
                };
                plamoDirect = translateJaViWithPlamo(viText, inputLanguage.getCode(), outputLanguage.getCode(), viDraft);
                plamoMs = System.currentTimeMillis() - plamoT0;
                plamoViUsed = plamoDirect != null;
                //setting viBothDoubtful (trial, off): Nano's answer was rejected and PLaMo's has nothing in common with it:
                //the recognised Vietnamese is likely broken, so a note is shown instead of a made-up sentence
                if (plamoViUsed && "vi".equals(inputLanguage.getCode()) && nanoViRead != null
                        && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(KEY_VI_BOTH_DOUBTFUL, false)
                        && nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoViCheck.bothDoubtful(
                                nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaVi.rejectedAnswer(nanoViRead), plamoDirect)) {
                    Log.i("plamo_vi", "Nano rejected and PLaMo read another sentence: not shown (viBothDoubtful)");
                    plamoDirect = global.getString(nie.translator.rtranslator.R.string.vi_both_doubtful);
                    viDoubtNote = true;
                }
                if (plamoDirect == null) {
                    noteFallback(viDraftID);   //for the "timeline" line: another engine answers
                    //PLaMo's answer was not used (a sentence dropped, a number lost, empty, an error) and HY-MT translates,
                    //which took 20-36 s on the device: a draft already on screen is taken back ("…" again, the same ID),
                    //so the rejected text is not read for that long
                    if (viDrafts.shown() && !ticket.isCancelled()) {
                        Log.i("plamo_vi", "draft withdrawn: HY-MT used");
                        if (responseListener != null) mainHandler.post(() -> { if (!ticket.isCancelled()) responseListener.onTranslatedText(shownText, "\u2026", null, viDraftID, false, TranslateListener.ResultType.NORMAL, viIn, viOut); });
                        else mainHandler.post(() -> { if (!ticket.isCancelled()) notifyResult(shownText, "\u2026", null, viDraftID, false, TranslateListener.ResultType.NORMAL, viIn, viOut); });
                    }
                }
                ticket.throwIfCancelled();
            }
            if (nanoJaNe != null) {
                finalResult = nanoJaNe;
                nie.translator.rtranslator.jane.PlamoTranslator pt = plamoTranslator;
                if (pt != null && nanoJob != null) pt.addTurnJaNe(textToTranslate, nanoJaNe);   //ja->ne only (not a Nano ja<->vi answer)   //PLaMo's next reply sees this turn
                else if (nanoJob != null) synchronized (pendingJaNeTurns) {   //magi.214: kept for PLaMo when it starts (last few)
                    pendingJaNeTurns.add(new String[]{textToTranslate, nanoJaNe});
                    while (pendingJaNeTurns.size() > 6) pendingJaNeTurns.remove(0);
                }
            } else if (plamoDirect != null) {
                finalResult = plamoDirect;
            } else {
            //MagiTranslator: pick the model from the language pair (ne -> Madlad, ja<->vi -> HY-MT when available)
            boolean preferMozilla = performMode == MOZILLA && global.isUseMozillaForVoiceTranslation()
                    && (rtranslatorMode == Global.RTranslatorMode.CONVERSATION_MODE || rtranslatorMode == Global.RTranslatorMode.WALKIE_TALKIE_MODE);
            performMode = resolveModeForPair(performMode, preferMozilla, inputLanguage, outputLanguage);
            if(performMode != MOZILLA && performMode != mode){
                switchModelSync(performMode);   //Mozilla runs beside the big model, so we never unload for it
            }

            //Nepali needs Madlad: fail clearly instead of feeding Nepali to a model that cannot handle it
            if(("ne".equals(inputLanguage.getCode()) || "ne".equals(outputLanguage.getCode())) && performMode != MADLAD && performMode != MADLAD_CACHE){
                Log.e("translation_error", "Nepali requires the Madlad model, download it in Models Manager");
                postFailure(ticket, responseListener, ErrorCodes.ERROR_MISSING_MADLAD, "ERROR_MISSING_MADLAD");   //magi.383: through postFailure (a correction's draft is confirmed)
                return;
            }

            //check if the input and output languages are compatible with the translation model
            ArrayList<CustomLocale> supportedLanguages = performMode != MOZILLA
                    ? getSupportedLanguages(global, false, performMode)
                    : global.getTranslatorLanguages(rtranslatorMode, true);
            if(!supportedLanguages.contains(inputLanguage) || !supportedLanguages.contains(outputLanguage)){
                Log.w("translation_error", "Languages "+inputLanguage.getDisplayLanguage()+", "+outputLanguage.getDisplayLanguage()+" not supported");
                //if we are using mozilla for a voice mode we can try to fall back to the bigger multilingual model (because it is also loaded in memory)
                boolean fallback = false;
                //magi.212: the bigger model may be released (mode -1, memory pressure or PLaMo installed): it is the
                //released one then, loaded first (performMode -1 ran the ONNX path on null sessions)
                int bigger = mode != -1 ? mode : releasedMode;
                if(bigger != -1 && bigger != MOZILLA && performMode == MOZILLA){
                    ArrayList<CustomLocale> supportedLanguagesFallback = global.getTranslatorLanguages(rtranslatorMode, true);
                    if(supportedLanguagesFallback.contains(inputLanguage) && supportedLanguagesFallback.contains(outputLanguage)){
                        fallback = true;
                        performMode = bigger;   //we fall back to the bigger multilingual model (only for this translation)
                        if (performMode != mode) switchModelSync(performMode);
                        Log.i("translation_error", "fallback to the bigger model");
                    }
                }
                if(!fallback){
                    Log.e("translation_error", "languages not supported");
                    // if the performMode and mode models don't support the input or output language we interrupt the translation and launch an error
                    postFailure(ticket, responseListener, ErrorCodes.ERROR_LANGUAGE_NOT_SUPPORTED, "ERROR_LANGUAGE_NOT_SUPPORTED");   //magi.383: through postFailure (a correction's draft is confirmed)
                    return;
                }
            }

            //translation execution
            if(performMode != MOZILLA){
                int maxLength = 200;
                if(performMode == NLLB || performMode == NLLB_CACHE){
                    maxLength = 200;
                }else if(performMode == MADLAD || performMode == MADLAD_CACHE){
                    maxLength = 200;  //todo: research the best value for madlad
                }else if(performMode == HY_MT){
                    maxLength = 5000;   //todo: research the best value for hy-mt
                }
                //we split the input text in sentences
                ArrayList<String> textSplit = new ArrayList<>();
                //MagiTranslator: ja<->ne goes through the dedicated library (candidates + round-trip reranking)
                final boolean jaNe = isJaNePair(inputLanguage, outputLanguage) && (performMode == MADLAD || performMode == MADLAD_CACHE);
                final String nnInput = textToTranslate;
                if (jaNe && beamSize < JA_NE_BEAM_SIZE) beamSize = JA_NE_BEAM_SIZE;
                String janeResult = null;
                if (jaNe) {
                    final long draftID = rid();
                    final CustomLocale draftIn = inputLanguage, draftOut = outputLanguage;
                    final TranslationCancellation.Ticket draftTicket = ticket;
                    janeDraftInput = textToTranslate;
                    janeFirstDraft = written -> {
                        final String draft = nie.translator.rtranslator.jane.NeDigits.shown(draftOut.getCode(), written);
                        if (draft == null || draft.trim().isEmpty() || draftTicket.isCancelled()) return;
                        if (responseListener != null) mainHandler.post(() -> { if (!draftTicket.isCancelled()) responseListener.onTranslatedText(shownText, draft, null, draftID, false, TranslateListener.ResultType.NORMAL, draftIn, draftOut); });
                        else mainHandler.post(() -> { if (!draftTicket.isCancelled()) notifyResult(shownText, draft, null, draftID, false, TranslateListener.ResultType.NORMAL, draftIn, draftOut); });
                    };
                    try {
                        janeResult = translateJaNeWithLibrary(textToTranslate, inputLanguage, outputLanguage, beamSize, plamoTried ? JANE_WITHOUT_PLAMO : JANE_ALL);
                    } finally {
                        janeFirstDraft = null;
                        janeDraftInput = null;
                    }
                }
                ticket.throwIfCancelled();   //the library swallows backend errors: do not fall back to the plain pipeline
                if (janeResult == null) {   //magi.212: the split below is for the plain pipeline (it ran and was thrown away)
                BreakIterator iterator = BreakIterator.getSentenceInstance(inputLanguage.getLocale());
                iterator.setText(nnInput);
                int start = iterator.first();
                for (int end = iterator.next(); end != BreakIterator.DONE; start = end, end = iterator.next()) {
                    textSplit.add(nnInput.substring(start, end));
                }
                //a single sentence longer than the model's input size (no full stop, a long run-on sentence) is cut at
                //clause boundaries first, so no piece reaches the model over the size
                final int maxLen = maxLength;
                ArrayList<String> fitted = new ArrayList<>();
                for (String sentence : textSplit) fitted.addAll(splitOversize(sentence, maxLen, inputLanguage, outputLanguage));
                textSplit.clear();
                textSplit.addAll(fitted);
                //we rejoin separated substrings whose union does not exceed the maximum input size
                //magi.192: token counts kept by text: every pass re-tokenized every piece (quadratic in the pieces of a
                //long text); a joined piece is a new text and is counted once, so the result is the same as before
                final java.util.HashMap<String, Integer> tokenCount = new java.util.HashMap<>();
                boolean joined = true;
                while (joined) {
                    joined = false;
                    for (int i = 1; i < textSplit.size(); i++) {
                        int numTokens = countTokens(tokenCount, textSplit.get(i - 1), inputLanguage, outputLanguage);
                        int numTokens2 = countTokens(tokenCount, textSplit.get(i), inputLanguage, outputLanguage);
                        //a tiny fragment (< 5 tokens) still joins its neighbour over the target size, but only by a bounded margin:
                        //joining fragment after fragment had no ceiling at all
                        if ((numTokens + numTokens2 < maxLength) || (numTokens2 < 5 && numTokens + numTokens2 < maxLength + 16)) {
                            textSplit.set(i - 1, textSplit.get(i - 1) + textSplit.get(i));
                            textSplit.remove(i);
                            i = i - 1;
                            joined = true;
                        }
                    }
                }
                android.util.Log.i("result", "Input text splitted in " + textSplit.size() + " subtexts:");
                for (String subtext : textSplit) {
                    android.util.Log.i("result", nie.translator.rtranslator.tools.PrivacyLog.text(subtext));
                }
                android.util.Log.i("performance", "Text split done in: " + (System.currentTimeMillis() - initTime) + "ms");
                }

                final String[] joinedStringOutput = {""};
                if (janeResult != null) textSplit.clear();   //already translated by the library
                for (int i = 0; i < textSplit.size(); i++) {
                    ticket.throwIfCancelled();
                    String finalSplitResult = null;
                    if(global.isUseTranslationDictionaries()) {
                        String[] dictionaryResult = performDictionaryTranslation(textSplit.get(i), inputLanguage, outputLanguage);
                        if(dictionaryResult != null && dictionaryResult.length > 0) {
                            finalSplitResult = dictionaryResult[0];
                            if(textSplit.size() == 1 && dictionaryResult.length > 1){
                                synonyms = new String[dictionaryResult.length-1];
                                System.arraycopy(dictionaryResult, 1, synonyms, 0, dictionaryResult.length - 1);
                            }
                        }
                    }
                    if(finalSplitResult == null) {
                        isDictionaryResult = false;  //if this split is not translated by a dictionary we set isDictionaryResult to false
                        //we execute translation of the current split using Neural Network
                        finalSplitResult = performNNTextTranslation(textSplit.get(i), joinedStringOutput, inputLanguage, outputLanguage, beamSize, saveResults, responseListener);
                    }else{
                        //we set isDictionary only if all the previous splits has been translated by the dictionary or if this is the first split
                        if(i==0 || isDictionaryResult){
                            isDictionaryResult = true;
                        }
                    }
                    // join the split result with the previous results (a split with no result adds nothing: concatenating
                    // a null wrote the word "null" into the translation)
                    if (finalSplitResult == null || finalSplitResult.isEmpty()) {
                        continue;
                    } else if (joinedStringOutput[0].equals("")) {
                        joinedStringOutput[0] = joinedStringOutput[0] + finalSplitResult;
                    } else {
                        joinedStringOutput[0] = joinedStringOutput[0] + " " + finalSplitResult;
                    }
                }
                long time = System.currentTimeMillis();
                //String finalResult = tokenizer.decode(completeOutputArray);
                finalResult = janeResult != null ? janeResult : joinedStringOutput[0];
                android.util.Log.i("performance", "Detokenization done in: " + (System.currentTimeMillis() - time) + "ms");
            }else{
                //perform text translation using mozilla models
                android.util.Log.i("translator", "Translating using Bergamot models...");
                if(global.isUseTranslationDictionaries()) {
                    String[] dictionaryResult = performDictionaryTranslation(textToTranslate, inputLanguage, outputLanguage);
                    if(dictionaryResult != null && dictionaryResult.length > 0) {
                        finalResult = dictionaryResult[0];
                        isDictionaryResult = true;   //magi.172: logged as engine=dictionary
                        if(dictionaryResult.length > 1){
                            synonyms = new String[dictionaryResult.length-1];
                            System.arraycopy(dictionaryResult, 1, synonyms, 0, dictionaryResult.length - 1);
                        }
                    }
                }
                if(finalResult == null) {
                    synchronized (langResourcesLock) {
                        finalResult = BergamotTranslator.translateMultiple(new String[]{textToTranslate}, inputLanguage, outputLanguage)[0];
                    }
                }else{
                    isDictionaryResult = true;
                }
            }
            }   //end of the path without PLaMo
            //magi.470: a decline that came out as a yes, a consent as a refusal: the phrase table's sentence instead
            if (viAnswerKind != nie.translator.rtranslator.jane.JaAnswer.Kind.NONE) {
                nie.translator.rtranslator.jane.ViPhrases vp = builtinViPhrases();
                String kept = nie.translator.rtranslator.jane.ViAnswer.checked(viAnswerKind, finalResult, vp == null ? null : vp::lookupJaVi);
                if (kept != null && !kept.equals(finalResult)) {
                    Log.w("vi_answer", "ANSWER_FLIPPED (" + viAnswerKind + "): the phrase table's sentence used");
                    finalResult = kept;
                }
            }
            finalResult = finished(shownText, textToTranslate, inputLanguage, outputLanguage, finalResult, chosenWhole != null, viDoubtNote);
            if (liveTranslation && !viDoubtNote && "vi".equals(inputLanguage.getCode()) && "ja".equals(outputLanguage.getCode()) && !ticket.isCancelled())
                viAnswer.asked(finalResult, System.currentTimeMillis(), viConversation);
            android.util.Log.i("performance", "TRANSLATION DONE IN: " + (System.currentTimeMillis() - initTime) + "ms recognition cpu: " + nie.translator.rtranslator.tools.CpuSplit.describe());
            //one machine-readable line per translation (key=value, lengths only, no text)
            android.util.Log.i("metrics", "translation id=" + nie.translator.rtranslator.tools.PrivacyLog.id(textToTranslate) + " pair=" + inputLanguage.getCode() + "->" + outputLanguage.getCode()
                    + " ms=" + (System.currentTimeMillis() - initTime) + " in_chars=" + (textToTranslate == null ? 0 : textToTranslate.length())
                    + " out_chars=" + (finalResult == null ? -1 : finalResult.length())
                    + " engine=" + (nanoUsed ? "nano" : plamoViUsed ? "plamo_vi" : plamoTried && plamoDirect != null ? "plamo_first" : isDictionaryResult ? "dictionary"
                            //magi.172: HY-MT and Bergamot were logged as madlad
                            : performMode == HY_MT ? "hymt" : performMode == MOZILLA ? "bergamot" : "madlad"));
            //magi.320: is PLaMo as fast as Gemini Nano? Per pair, the mean ms per input character of each engine on this
            //device since the start (Nano: when it translated, setting nanoJaNe / nanoJaVi); one line per translation
            lastEngine = nanoUsed ? "nano" : plamoViUsed || plamoTried && plamoDirect != null ? "plamo" : isDictionaryResult ? "dictionary" : "other";
            if (textToTranslate != null && textToTranslate.length() > 0 && finalResult != null) {
                String eng = nanoUsed ? "nano" : (plamoTried && plamoDirect != null) || plamoViUsed ? "plamo" : null;
                if (eng != null) android.util.Log.i("metrics", SpeedVsNano.add(inputLanguage.getCode() + "->" + outputLanguage.getCode(),
                        eng, "plamo".equals(eng) && plamoMs >= 0 ? plamoMs : System.currentTimeMillis() - initTime, textToTranslate.length()));
            }
            //magi.320: A/B (setting abCompareTranslation): Nano translates the same sentence after PLaMo, for the log only
            if (!nanoUsed && plamoTried && plamoDirect != null && finalResult != null && "ja".equals(inputLanguage.getCode()) && "ne".equals(outputLanguage.getCode())
                    && nie.translator.rtranslator.voice_translation.neural_networks.voice.AbCompare.enabled(global, nie.translator.rtranslator.voice_translation.neural_networks.voice.AbCompare.KEY_TRANSLATION)) {
                if (nanoJob != null) {
                    //magi.378: the live Nano (setting nanoJaNe) was asked this sentence and gave nothing usable: asked again
                    //it took AICore a second time for the same answer
                    android.util.Log.i("ab_compare", "kind=translation nano tried live, not used (see the nano_jane line): not asked again");
                } else {
                    //magi.321: the same glossary terms and names as the live Nano path (PLaMo has them too), a fair comparison
                    java.util.List<String> abTerms = new java.util.ArrayList<>(), abRequired = new java.util.ArrayList<>();
                    nanoTerms(textToTranslate, abTerms, abRequired);
                    nie.translator.rtranslator.voice_translation.neural_networks.voice.AbCompare.translation(global, textToTranslate, finalResult,
                            plamoMs >= 0 ? plamoMs : System.currentTimeMillis() - initTime, abTerms, abRequired, nanoNames(textToTranslate));
                }
            }
            //magi.300: ja -> vi, a number of the Japanese missing from the result (whatever engine): logged
            if ("ja".equals(inputLanguage.getCode()) && "vi".equals(outputLanguage.getCode()) && finalResult != null && textToTranslate != null) {
                String n = nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoViCheck.numbers(textToTranslate, finalResult);
                if (!"ok".equals(n)) android.util.Log.w("translation", "ja->vi " + n + " in the result");
            }
            //with its own input and languages: "Translation input:" is logged when a translation starts, so the line after an
            //output is the NEXT request's input (an outside log review paired them and saw wrong translations)
            android.util.Log.i("result", "Translation output (" + inputLanguage.getCode() + "->" + outputLanguage.getCode() + "): "
                    + nie.translator.rtranslator.tools.PrivacyLog.line(finalResult)
                    + "  <= input: " + nie.translator.rtranslator.tools.PrivacyLog.line(textToTranslate));
            //magi.214: Japanese of fillers only (えっと) gives "" on purpose: an empty success (the walkie-talkie listens
            //again without a bubble), not a failure shown as an error
            boolean onlyFillers = finalResult != null && finalResult.trim().isEmpty() && textToTranslate != null
                    && "ja".equals(inputLanguage.getCode()) && nie.translator.rtranslator.jane.JaNormalizer.normalize(textToTranslate).isEmpty();
            if (!onlyFillers && (finalResult == null || (finalResult.trim().isEmpty() && textToTranslate != null && !textToTranslate.trim().isEmpty()))) {   //magi.214: null-safe as the metrics line
                //no engine produced text for a non-empty input (Bergamot's native call can return null): a failure the
                //caller can tell apart, not an empty "success" saved to the history
                postFailure(ticket, responseListener, TranslationEngineErrorCode.INVALID_MODEL_OUTPUT);
                return;
            }
            if (saveResults) {
                lastOutputText = new GuiMessage(new Message(global, finalResult), inputLanguage, outputLanguage, rid(), false, true);
            }
            final long currentResultIDCopy = rid();  //we do a copy because otherwise the currentResultID is incremented before notifying the message (due to the notification being executed in the mainThread)
            String finalResultConst = finalResult;
            TranslateListener.ResultType resultType;
            if(isDictionaryResult){
                resultType = TranslateListener.ResultType.DICTIONARY;
            } else {
                resultType = TranslateListener.ResultType.NORMAL;
            }
            String[] finalSynonyms = synonyms;
            ticket.throwIfCancelled();
            //magi.176: the draft of a planned translation is shown as not final (no speech, no next turn) and kept until
            //confirmed or rewritten; an empty result is never a draft (the listener handles an empty final)
            final Plan plan = activePlan;
            final boolean asDraft = plan != null && plan.draftOnly && finalResultConst != null && !finalResultConst.trim().isEmpty();
            if (asDraft) pendingDrafts.put(currentResultIDCopy, new PendingDraft(shownText, finalResultConst, finalSynonyms, resultType, inputLanguage, outputLanguage, responseListener));
            else if (plan != null) pendingDrafts.remove(currentResultIDCopy);
            final boolean finalFlag = !asDraft;
            if (responseListener != null) {
                mainHandler.post(() -> { if (!ticket.isCancelled()) responseListener.onTranslatedText(shownText, finalResultConst, finalSynonyms, currentResultIDCopy, finalFlag, resultType, inputLanguage, outputLanguage); });
            } else {
                mainHandler.post(() -> { if (!ticket.isCancelled()) notifyResult(shownText, finalResultConst, finalSynonyms, currentResultIDCopy, finalFlag, resultType, inputLanguage, outputLanguage); });
            }
            //magi.177: no increment here: every translation reserved its ID before it ran
        } catch (Exception e) {
            TranslationEngineErrorCode code = TranslationEngineErrorCode.fromThrowable(e);
            if (code != TranslationEngineErrorCode.INFERENCE_CANCELLED) e.printStackTrace();
            postFailure(ticket, responseListener, code);
        } catch (OutOfMemoryError e) {
            //Java heap exhausted (large beams / long input): report it instead of killing the translation thread
            postFailure(ticket, responseListener, TranslationEngineErrorCode.OUT_OF_MEMORY);
        }
    }

    @Nullable
    private String[] performDictionaryTranslation(String text, CustomLocale inputLanguage, CustomLocale outputLanguage){
        synchronized (langResourcesLock){
            try {
                return DictionaryTranslator.translateWord(text, inputLanguage, outputLanguage);
            } catch (Exception e) {
                e.printStackTrace();
                return null;
            }
        }
    }

    private String performNNTextTranslation(final String textToTranslate, String[] joinedStringOutput, final CustomLocale inputLanguage, final CustomLocale outputLanguage, int beamSize, boolean saveResults, @Nullable final TranslateListener responseListener) throws Exception {
        android.util.Log.i("translator", "Translating using ONNX models...");
        //tokenization
        long time = System.currentTimeMillis();
        TokenizerResult input = null;
        String correctedSubText = correctText(textToTranslate, inputLanguage.getLocale());  //input text pre process
        input = tokenize(correctedSubText, inputLanguage, outputLanguage);
        android.util.Log.i("performance", "Tokenization done in: " + (System.currentTimeMillis() - time) + "ms"
                + " (" + textToTranslate.length() + " chars, " + (input.getInputIDs() == null ? 0 : input.getInputIDs().length) + " tokens)");   //magi.439: for the rescue length measurements
        //encoder execution
        time = System.currentTimeMillis();
        OnnxTensor encoderResult = null;
        if(mode != HY_MT) {
            encoderResult = executeEncoder(input.getInputIDs(), input.getAttentionMask());
            android.util.Log.i("performance", "Encoder done in: " + (System.currentTimeMillis() - time) + "ms");
            if (encoderResult == null && currentRequestCancelled()) throw new TranslationCancelledException();
            if (encoderResult == null) {
                //no UI notice here: the caller's catch reports it once through postFailure() (ERROR_EXECUTING_MODEL);
                //internal jane calls (SILENT) see the exception and treat it as a failed candidate
                throw new Exception("translation encoder failed");
            }
        }
        //decoder execution
        TranslateListener translateListener = new TranslateListener() {
            @Override
            public void onTranslatedText(String textToTranslate, String translatedText, String[] synonyms, long resultID, boolean isFinal, ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage) {
                if (Boolean.TRUE.equals(SILENT.get())) return;   //internal candidate / back-translation of the ja<->ne library
                if (translatedText == null) return;   //nothing decoded yet: never "null" in a partial result
                //we return the partial results
                String soFar;
                if (joinedStringOutput[0].equals("")) {
                    soFar = joinedStringOutput[0] + translatedText;
                } else {
                    soFar = joinedStringOutput[0] + " " + translatedText;
                }
                final String outputText = nie.translator.rtranslator.jane.NeDigits.shown(outputLanguage.getCode(), soFar);
                if (saveResults) {
                    lastOutputText = new GuiMessage(new Message(global, outputText), inputLanguage, outputLanguage, rid(), false, false);
                }
                final long currentResultIDCopy = rid();  //we do a copy because otherwise the currentResultID is incremented before notifying the message (due to the notification being executed in the mainThread)
                final TranslationCancellation.Ticket partialTicket = currentTicket;
                if (partialTicket != null && partialTicket.isCancelled()) return;   //cancelled: no partial results either
                if (responseListener != null) {
                    mainHandler.post(() -> { if (partialTicket == null || !partialTicket.isCancelled()) responseListener.onTranslatedText(textToTranslate, outputText, synonyms, currentResultIDCopy, false, resultType, inputLanguage, outputLanguage); });
                } else {
                    mainHandler.post(() -> { if (partialTicket == null || !partialTicket.isCancelled()) notifyResult(textToTranslate, outputText, synonyms, currentResultIDCopy, false, resultType, inputLanguage, outputLanguage); });
                }
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                //we do not return the partial results and notify an error
                if (Boolean.TRUE.equals(SILENT.get())) return;
                if (currentRequestCancelled()) return;   //cancelled requests deliver nothing
                if (responseListener != null) {
                    mainHandler.post(() -> responseListener.onFailure(reasons, value));
                } else {
                    mainHandler.post(() -> notifyError(reasons, value));
                }
            }
        };
        int[] completeOutputArray;
        try {
            //a decoder error is thrown (DecoderFailedException), so a failed run never comes back as "" plus a success notice
            completeOutputArray = executeCacheDecoder(textToTranslate, input, encoderResult, inputLanguage, outputLanguage, beamSize > 1 ? beamSize : 1, translateListener);
        } finally {
            if(encoderResult != null) encoderResult.close();   //also on a decoder error
        }
        if (currentRequestCancelled()) throw new TranslationCancelledException();   //never turn a cancelled run into "" output
        if(completeOutputArray != null) {
            return tokenizer.decode(completeOutputArray);
        }else{
            return "";
        }
    }

    @Nullable
    private OnnxTensor executeEncoder(int[] inputIDs, int[] attentionMask){
        //every native object is released in finally, also when a run throws (it used to leak on errors)
        OnnxTensor inputIDsTensor = null, attentionMaskTensor = null;
        Map<String,OnnxTensor> input = new HashMap<String,OnnxTensor>();
        Map<String,OnnxTensor> embedInput = new HashMap<String,OnnxTensor>();
        OrtSession.Result embedResult = null;
        try {
            inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, inputIDs);
            attentionMaskTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, attentionMask);
            if(mode == NLLB_CACHE) {
                //we do the embedding separately and then we pass the result to the encoder
                embedInput.put("input_ids", inputIDsTensor);
                embedInput.put("pre_logits", TensorUtils.createFloatTensorWithSingleValue(onnxEnv, 0, new long[]{EMPTY_BATCH_SIZE, 1, 1024}));
                embedInput.put("use_lm_head", TensorUtils.convertBooleanToTensor(onnxEnv, false));
                ArraySet<String> requestedOutputs = new ArraySet<>();
                requestedOutputs.add("embed_matrix");
                embedResult = embedAndLmHeadSession.run(embedInput, requestedOutputs, runOpts());

                input.put("input_ids",inputIDsTensor);
                input.put("attention_mask",attentionMaskTensor);
                input.put("embed_matrix", (OnnxTensor) embedResult.get(0));
            }else if(mode == MADLAD_CACHE) {
                //we do the embedding separately and then we pass the result to the encoder
                embedInput.put("input_ids", inputIDsTensor);
                ArraySet<String> requestedOutputs = new ArraySet<>();
                requestedOutputs.add("embed_matrix");
                embedResult = embedSession.run(embedInput, requestedOutputs, runOpts());

                input.put("input_ids",inputIDsTensor);
                input.put("attention_mask",attentionMaskTensor);
                input.put("embed_matrix", (OnnxTensor) embedResult.get(0));
            }else{
                input.put("input_ids",inputIDsTensor);
                input.put("attention_mask",attentionMaskTensor);
            }
            OrtSession.Result result = encoderSession.run(input, runOpts());
            Optional<OnnxValue> output = result.get("last_hidden_state");
            return (OnnxTensor) output.get();   //the caller closes it
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        } finally {
            //each tensor once: the maps share input_ids / attention_mask, and embed_matrix belongs to embedResult
            java.util.Set<OnnxTensor> owned = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            if (inputIDsTensor != null) owned.add(inputIDsTensor);
            if (attentionMaskTensor != null) owned.add(attentionMaskTensor);
            owned.addAll(embedInput.values());
            OnnxTensor embedMatrix = input.get("embed_matrix");
            for (OnnxTensor t : input.values()) if (t != embedMatrix) owned.add(t);
            for (OnnxTensor t : owned) { try { t.close(); } catch (Exception ignored) {} }
            if (embedResult != null) { try { embedResult.close(); } catch (Exception ignored) {} }
        }
    }

    @Nullable
    public int[] executeCacheDecoder(String textToTranslate, TokenizerResult input, @Nullable OnnxTensor encoderResult, final CustomLocale inputLanguage, final CustomLocale outputLanguage, int beamSize, @Nullable final TranslateListener responseListener) {
        int eos;
        if(mode == HY_MT){
            eos = tokenizer.PieceToID("<｜hy_place▁holder▁no▁2｜>");
        }else{
            eos = tokenizer.PieceToID("</s>");
        }
        int nLayers;
        int hiddenSize;
        int hiddenSizeAttention;
        int nHeads;
        if(mode == MADLAD_CACHE){
            nLayers = 32;
            hiddenSize = 1024;
            hiddenSizeAttention = 128;
            nHeads = 16;
        }else if(mode == NLLB_CACHE){
            nLayers = 12;
            hiddenSize = 1024;
            hiddenSizeAttention = 64;
            nHeads = 16;
        }else{  //if mode == HY_MT
            nLayers = 32;
            hiddenSize = 2048;
            hiddenSizeAttention = 128;
            nHeads = 4;  //nHeads in this case refers only to the number of heads used in kvCache, the real number of heads are 16, but this model uses group query attention, with a group size of 4
        }
        int initialPromptLength = tokenize(" ", inputLanguage, outputLanguage, false).getInputIDs().length;
        NNResult lastPartialResult = null;

        @SuppressWarnings("unchecked")  // generic arrays cannot be created directly
        ArrayList<Integer>[] completeBeamOutput = new ArrayList[beamSize];  //contains the "beamSize" strings produced by the decoder
        for (int j = 0; j < beamSize; j++) {
            completeBeamOutput[j] = new ArrayList<Integer>();
        }
        double[] beamsOutputsProbabilities = new double[beamSize];  //contains for each of the "beamSize" strings produced by the decoder its overall probability
        int patienceLength = Math.round(PATIENCE*beamSize);
        ArrayList<int[]> finishedBeamSentences = new ArrayList<>(patienceLength);  //contains the "PATIENCE*beamSize" sentences finished by the decoder
        ArrayList<Double> finishedBeamSentencesProbabilities = new ArrayList<>(patienceLength);  //contains for each of the "PATIENCE*beamSize" sentences finished by the decoder its overall probability

        //every native object of this run: closed in the finally below whatever happens (result, error, cancellation).
        //ORT objects tolerate a second close; the native cache container does not, so it is nulled once closed
        OnnxTensor inputIDsTensor = null, attentionMaskTensor = null, attentionMaskTensorBatched = null;
        OnnxTensor emptyPreLogits = null, emptyPreLogitsBatch = null, emptyInputIds = null, emptyInputIdsBatch = null;
        CacheContainerNative cacheContainer = null;
        OrtSession.Result initResult = null, initResultBatched = null, result = null, oldResult = null;
        try {
            long initialTime;
            long time = System.currentTimeMillis();
            int[] input_ids = new int[beamSize];
            if(mode == MADLAD_CACHE){
                inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, new int[]{0});  //for the first iteration we use input_ids = 0, with batch_size = 1
            }else if(mode == NLLB_CACHE){
                inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, new int[]{2});  //for the first iteration we use input_ids = 2, with batch_size = 1
            }else{  // if mode == HY_MT
                inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, input.getInputIDs());  //for the first iteration we use the input_ids generated by the tokenizer (with the prompt), with batch_size = 1
            }
            //HY-MT: the instruction's cached run in place of running it again (only the text after it is run)
            OrtSession.Result hyPrefix = null;
            if (mode == HY_MT) {
                int[] all = input.getInputIDs();
                int[] pre = hyInstructionIds(inputLanguage, outputLanguage);
                if (pre != null && all.length > pre.length && Arrays.equals(Arrays.copyOf(all, pre.length), pre)) {
                    hyPrefix = hyPrefixFor(pre, nLayers, nHeads, hiddenSizeAttention);
                    if (hyPrefix != null) {
                        inputIDsTensor.close();
                        inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, Arrays.copyOfRange(all, pre.length, all.length));
                    }
                }
            }
            int[] attentionMask = input.getAttentionMask();
            attentionMaskTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, attentionMask);
            OnnxTensor decoderOutput = null;
            Map<String,OnnxTensor> decoderInput = new HashMap<String,OnnxTensor>();
            float [][][] logits = null;

            time = System.currentTimeMillis();
            //preparing cache initializer input
            if(mode != HY_MT) {
                Map<String, OnnxTensor> initInput = new HashMap<String, OnnxTensor>();
                initInput.put("encoder_hidden_states", encoderResult);
                //execution of the cache initializer
                initResult = cacheInitSession.run(initInput, runOpts());
                android.util.Log.i("performance", "Cache initialization done in: " + (System.currentTimeMillis() - time) + "ms");
                if (encoderResult != null)
                    encoderResult.close();  //we close it because from now on we only need initResult
            }
            //we convert the fixed decoder inputs to have batch_size==beamSize
            attentionMaskTensorBatched = beamSize > 1 ? batchEncoderAttentionMask(attentionMask, beamSize, true) : null;
            initResultBatched = initResult != null && beamSize > 1 ? batchEncoderKvCache(initResult, nLayers, beamSize, true) : null;  //this is not executed for HY_MT

            //we begin the iterative execution of the decoder
            String[] partialResults = new String[beamSize];  //used for log
            int[] max = new int[beamSize];
            int[][] beamMax = new int[beamSize][beamSize];
            int j = 1;
            emptyPreLogits = TensorUtils.createFloatTensorWithSingleValue(onnxEnv, 0, new long[]{EMPTY_BATCH_SIZE, 1, hiddenSize});
            emptyPreLogitsBatch = TensorUtils.createFloatTensorWithSingleValue(onnxEnv, 0, new long[]{beamSize, 1, hiddenSize});
            emptyInputIds = TensorUtils.createInt64TensorWithSingleValue(onnxEnv, 0, new long[]{EMPTY_BATCH_SIZE, 2});
            emptyInputIdsBatch = TensorUtils.createInt64TensorWithSingleValue(onnxEnv, 0, new long[]{beamSize, 2});

            boolean stop = false;
            boolean earlyStop = false;

            while(!stop && !earlyStop){
                //cancellation point between decoder steps (the RunOptions terminate flag covers a run in progress)
                if (currentRequestCancelled()) throw new OrtException("translation cancelled (terminate)");
                initialTime = System.currentTimeMillis();
                time = System.currentTimeMillis();

                //we prepare the decoder input
                decoderInput = new HashMap<String,OnnxTensor>();
                //this step's ORT objects, closed in the finally below on every path (cancel, failed run, success)
                OrtSession.Result embedResult = null;
                OrtSession.Result lmHeadResult = null;
                OnnxTensor decoderPastTensor = null, useLmHeadOff = null, useLmHeadOn = null;
                try {
                if(mode == NLLB_CACHE){
                    //we do the embedding separately and then we pass the result to the decoder
                    Map<String,OnnxTensor> embedInput = new HashMap<String,OnnxTensor>();
                    embedInput.put("input_ids", inputIDsTensor);
                    embedInput.put("pre_logits", j == 1 ? emptyPreLogits : emptyPreLogitsBatch);
                    useLmHeadOff = TensorUtils.convertBooleanToTensor(onnxEnv, false);
                    embedInput.put("use_lm_head", useLmHeadOff);
                    ArraySet<String> requestedOutputs = new ArraySet<>();
                    requestedOutputs.add("embed_matrix");
                    embedResult = embedAndLmHeadSession.run(embedInput, requestedOutputs, runOpts());

                    decoderInput.put("embed_matrix", (OnnxTensor) embedResult.get(0));
                }
                if(mode == MADLAD_CACHE) {
                    //we do the embedding separately and then we pass the result to the decoder
                    Map<String,OnnxTensor> embedInput = new HashMap<String,OnnxTensor>();
                    embedInput.put("input_ids", inputIDsTensor);
                    ArraySet<String> requestedOutputs = new ArraySet<>();
                    requestedOutputs.add("embed_matrix");
                    embedResult = embedSession.run(embedInput, requestedOutputs, runOpts());

                    decoderInput.put("embed_matrix", (OnnxTensor) embedResult.get(0));
                }
                decoderInput.put("input_ids", inputIDsTensor);
                if(j == 1){  //if it is the first iteration
                    //we run the decoder with a batch_size = 1
                    if(mode != HY_MT) {
                        decoderInput.put("encoder_attention_mask", attentionMaskTensor);
                    }else{
                        decoderInput.put("attention_mask", attentionMaskTensor);
                    }
                    long[] shape = {1, nHeads, 0, hiddenSizeAttention};
                    decoderPastTensor = TensorUtils.createFloatTensorWithSingleValue(onnxEnv,0, shape);
                    if (hyPrefix != null) {   //HY-MT: the attention mask covers instruction + text, the past is the instruction
                        for (int i = 0; i < nLayers; i++) {
                            decoderInput.put("past_key_values." + i + ".key", (OnnxTensor) hyPrefix.get("present." + i + ".key").get());
                            decoderInput.put("past_key_values." + i + ".value", (OnnxTensor) hyPrefix.get("present." + i + ".value").get());
                        }
                    } else
                    for (int i = 0; i < nLayers; i++) {
                        decoderInput.put("past_key_values." + i + (mode != HY_MT ? ".decoder" : "") + ".key", decoderPastTensor);
                        decoderInput.put("past_key_values." + i + (mode != HY_MT ? ".decoder" : "") + ".value", decoderPastTensor);
                        if(mode != HY_MT) {
                            decoderInput.put("past_key_values." + i + ".encoder.key", (OnnxTensor) initResult.get("present." + i + ".encoder.key").get());
                            decoderInput.put("past_key_values." + i + ".encoder.value", (OnnxTensor) initResult.get("present." + i + ".encoder.value").get());
                        }
                    }
                }else {
                    if(j == 2 && beamSize > 1) {
                        attentionMaskTensor.close();   //we close it because from now on we only need attentionMaskTensorBatched
                        if(initResult != null) initResult.close();     //we close it because from now on we only need initResultBatched
                    }
                    //we run the decoder with batch_size = beamSize
                    if(mode != HY_MT) {
                        decoderInput.put("encoder_attention_mask", beamSize > 1 ? attentionMaskTensorBatched : attentionMaskTensor);
                    }else{
                        decoderInput.put("attention_mask", beamSize > 1 ? attentionMaskTensorBatched : attentionMaskTensor);
                    }
                    for (int i = 0; i < nLayers; i++) {
                        decoderInput.put("past_key_values." + i + (mode != HY_MT ? ".decoder" : "") + ".key", (OnnxTensor) result.get("present." + i + (mode != HY_MT ? ".decoder" : "") + ".key").get());
                        decoderInput.put("past_key_values." + i + (mode != HY_MT ? ".decoder" : "") + ".value", (OnnxTensor) result.get("present." + i + (mode != HY_MT ? ".decoder" : "") + ".value").get());
                        if(mode != HY_MT) {
                            decoderInput.put("past_key_values." + i + ".encoder.key", (OnnxTensor) (beamSize > 1 ? initResultBatched : initResult).get("present." + i + ".encoder.key").get());
                            decoderInput.put("past_key_values." + i + ".encoder.value", (OnnxTensor) (beamSize > 1 ? initResultBatched : initResult).get("present." + i + ".encoder.value").get());
                        }
                    }
                }
                oldResult = result;
                time = System.currentTimeMillis();

                //decoder execution (with cache)
                result = decoderSession.run(decoderInput, runOpts());

                time = System.currentTimeMillis();

                if(oldResult != null) {
                    oldResult.close(); //serves to release the memory occupied by the result (otherwise it accumulates and increases a lot)
                }
                //we take the logits
                if(mode == NLLB_CACHE) {
                    //we execute the lmHead separately to get the logits
                    Map<String, OnnxTensor> lmHeadInput = new HashMap<String, OnnxTensor>();
                    lmHeadInput.put("input_ids", j==1 ? emptyInputIds : emptyInputIdsBatch);
                    lmHeadInput.put("pre_logits", (OnnxTensor) result.get("pre_logits").get());
                    useLmHeadOn = TensorUtils.convertBooleanToTensor(onnxEnv, true);
                    lmHeadInput.put("use_lm_head", useLmHeadOn);
                    ArraySet<String> requestedOutputs = new ArraySet<>();
                    requestedOutputs.add("logits");
                    lmHeadResult = embedAndLmHeadSession.run(lmHeadInput, requestedOutputs, runOpts());
                    decoderOutput = (OnnxTensor) lmHeadResult.get(0);
                }else {
                    decoderOutput = (OnnxTensor) result.get("logits").get();
                }
                //we take the logits and the larger "beamSize" values
                //magi.290: one beam reads only the argmax of the last row (in native memory): the whole logits as Java
                //arrays were 0.5 MB a step and prompt x vocabulary at the first one (HY-MT: GC of 85-270 MB, UI blocked 100-300 ms)
                logits = beamSize > 1 ? (float[][][]) decoderOutput.getValue() : null;
                if(j == 1) {  //if we are at the first iteration
                    if(mode != NLLB && mode != NLLB_CACHE) {
                        if (beamSize > 1) {
                            //based on the logits, we initialize max, completeBeamOutput and beamsOutputsProbabilities
                            initBeamSearchData(logits, beamSize, max, completeBeamOutput, beamsOutputsProbabilities);
                        } else {
                            max[0] = decoderOutput.argmaxLastRow();
                            completeBeamOutput[0].add(max[0]);
                        }
                    }

                    //we prepare the inputs of the next iteration
                    if(mode == NLLB_CACHE){
                        for(int i=0; i<input_ids.length; i++){
                            input_ids[i] = tokenizer.getLanguageID(getNllbLanguageCode(outputLanguage.getCode()));
                        }
                    }else {
                        input_ids = max;
                    }
                    if(inputIDsTensor != null) inputIDsTensor.close();
                    inputIDsTensor = TensorUtils.createIntTensor(onnxEnv, input_ids, new long[]{beamSize,1});
                    //we convert the cache making it have a batch_size=beamSize ("beamSize" copies of the same cache)
                    result = batchDecoderKvCache(result, decoderOutput, nLayers, beamSize, true);

                }else{
                    if((mode == NLLB || mode == NLLB_CACHE) && j==2) {
                        if (beamSize > 1) {
                            //based on the logits, we initialize max, completeBeamOutput and beamsOutputsProbabilities
                            initBeamSearchData(logits, beamSize, max, completeBeamOutput, beamsOutputsProbabilities);
                        } else {
                            max[0] = decoderOutput.argmaxLastRow();
                            completeBeamOutput[0].add(max[0]);
                        }
                    }else {
                        if (beamSize > 1) {
                            //based on the logits we update beam search data
                            int[] maxProbabilities = new int[beamSize];
                            int sequenceLength = mode == HY_MT ? attentionMask.length : j;
                            cacheContainer = updateBeamSearchData(logits, beamSize, eos, result, sequenceLength, nLayers, nHeads, hiddenSizeAttention, cacheContainer, maxProbabilities, beamMax, max, completeBeamOutput, beamsOutputsProbabilities, finishedBeamSentences, finishedBeamSentencesProbabilities);
                        } else {
                            max[0] = decoderOutput.argmaxLastRow();
                            completeBeamOutput[0].add(max[0]);
                        }
                    }

                    //we prepare the inputs of the next iteration
                    input_ids = max;
                    if(inputIDsTensor != null) inputIDsTensor.close();
                    inputIDsTensor = TensorUtils.createIntTensor(onnxEnv, input_ids, new long[]{beamSize,1});
                }
                if(mode == HY_MT) {  //todo: make this part more optimized (measure and increase the speed and efficiency)
                    //we increment the attentionMask size of 1 for the next iteration
                    attentionMask = new int[attentionMask.length + 1];
                    Arrays.fill(attentionMask, 1);
                    if(beamSize > 1) {
                        if(attentionMaskTensorBatched != null) attentionMaskTensorBatched.close();
                        attentionMaskTensorBatched = batchEncoderAttentionMask(attentionMask, beamSize, true);
                    }else{
                        if(attentionMaskTensor != null) attentionMaskTensor.close();
                        attentionMaskTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, attentionMask);
                    }
                }
                // we return the partial result with the highest probability
                int indexMaxActive = 0;
                int indexMaxFinished = 0;
                boolean maxSentenceFinished = false;
                double maxActiveNormalizedScore = 0;
                if(beamSize > 1) {
                    indexMaxActive = Utils.getIndexOfLargest(beamsOutputsProbabilities);
                    maxActiveNormalizedScore = normalizeScoreByLength(beamsOutputsProbabilities[indexMaxActive], completeBeamOutput[indexMaxActive].size());
                    if(!finishedBeamSentencesProbabilities.isEmpty()) {
                        indexMaxFinished = Utils.getIndexOfLargest(finishedBeamSentencesProbabilities);
                        if (finishedBeamSentencesProbabilities.get(indexMaxFinished) > maxActiveNormalizedScore) {  //todo: add an eventual margin
                            maxSentenceFinished = true;
                        }
                    }
                }

                int[] outputIDs = completeBeamOutput[indexMaxActive].stream().mapToInt(k -> k).toArray();
                String partialResult;
                double partialResultScore = -Double.MAX_VALUE;
                int[] partialResultIds;
                if(beamSize > 1) {
                    // if the beam search is active, to avoid too many back and forth changes in the partial results, we will prefer to show the continuation of the previous partial result (if present in the results)
                    // unless the new partial result has a much higher score (previous score + PARTIAL_RESULT_MARGIN)
                    boolean surpassedLastScoreMargin = false;
                    if(maxSentenceFinished){
                        surpassedLastScoreMargin = lastPartialResult == null || finishedBeamSentencesProbabilities.get(indexMaxFinished) > lastPartialResult.score + PARTIAL_RESULT_MARGIN;
                    }else{
                        surpassedLastScoreMargin = lastPartialResult == null || maxActiveNormalizedScore > lastPartialResult.score + PARTIAL_RESULT_MARGIN;
                    }

                    if (lastPartialResult != null && !surpassedLastScoreMargin) {
                        // we search if there still is a continuation of the lastPartialResult sentence in the active or finished results
                        int activeIndex = -1;
                        int finishedIndex = -1;
                        //magi.212: the best-scoring continuation (it was the last one found)
                        for(int i=0; i<completeBeamOutput.length; i++){
                            if(Tools.findArray(completeBeamOutput[i], lastPartialResult.ids) != -1
                                    && (activeIndex == -1 || normalizeScoreByLength(beamsOutputsProbabilities[i], completeBeamOutput[i].size())
                                        > normalizeScoreByLength(beamsOutputsProbabilities[activeIndex], completeBeamOutput[activeIndex].size()))){
                                activeIndex = i;
                            }
                        }
                        for(int i=0; i<finishedBeamSentences.size(); i++){
                            if(Tools.findArray(finishedBeamSentences.get(i), lastPartialResult.ids) != -1
                                    && (finishedIndex == -1 || finishedBeamSentencesProbabilities.get(i) > finishedBeamSentencesProbabilities.get(finishedIndex))){
                                finishedIndex = i;
                            }
                        }
                        if(finishedIndex != -1 && activeIndex != -1){
                            //if the last partial result is in both finished and active sentence we return the one with the highest scores
                            if(finishedBeamSentencesProbabilities.get(finishedIndex) > normalizeScoreByLength(beamsOutputsProbabilities[activeIndex], completeBeamOutput[activeIndex].size())){
                                partialResultIds = finishedBeamSentences.get(finishedIndex);
                                partialResultScore = finishedBeamSentencesProbabilities.get(finishedIndex);
                            }else{
                                partialResultIds = completeBeamOutput[activeIndex].stream().mapToInt(k -> k).toArray();
                                partialResultScore = normalizeScoreByLength(beamsOutputsProbabilities[activeIndex], completeBeamOutput[activeIndex].size());
                            }
                        }else if(finishedIndex != -1) {
                            partialResultIds = finishedBeamSentences.get(finishedIndex);
                            partialResultScore = finishedBeamSentencesProbabilities.get(finishedIndex);
                        }else if(activeIndex != -1) {
                            partialResultIds = completeBeamOutput[activeIndex].stream().mapToInt(k -> k).toArray();
                            partialResultScore = normalizeScoreByLength(beamsOutputsProbabilities[activeIndex], completeBeamOutput[activeIndex].size());
                        }else{
                            //if the last partial result is not in finished or active sentence we return the partial result with top scores regardless of the last one
                            if(maxSentenceFinished) {
                                partialResultIds = finishedBeamSentences.get(indexMaxFinished);
                                partialResultScore = finishedBeamSentencesProbabilities.get(indexMaxFinished);
                            }else{
                                partialResultIds = outputIDs;
                                partialResultScore = maxActiveNormalizedScore;
                            }
                        }
                    } else {
                        if(maxSentenceFinished) {
                            partialResultIds = finishedBeamSentences.get(indexMaxFinished);
                            partialResultScore = finishedBeamSentencesProbabilities.get(indexMaxFinished);

                        }else{
                            partialResultIds = outputIDs;
                            partialResultScore = maxActiveNormalizedScore;
                        }
                    }
                    if(lastPartialResult == null) {
                        lastPartialResult = new NNResult();
                    }
                    lastPartialResult.ids = partialResultIds;
                    lastPartialResult.score = partialResultScore;
                    partialResult = tokenizer.decode(partialResultIds);
                    lastPartialResult.text = partialResult;
                }else{
                    // if beam search is not active we return the only partial result normally
                    partialResult = tokenizer.decode(outputIDs);
                }
                if(responseListener != null) {
                    responseListener.onTranslatedText(textToTranslate, partialResult, null, rid(), false, TranslateListener.ResultType.NORMAL, inputLanguage, outputLanguage);
                }else {
                    notifyResult(textToTranslate, partialResult, null, rid(), false, TranslateListener.ResultType.NORMAL, inputLanguage, outputLanguage);
                }
                j++;
                //decoded candidates are conversation content: logged only in debuggable builds (PrivacyLog), never in release
                if(LOG && nie.translator.rtranslator.tools.PrivacyLog.isDebuggable()) {
                    if (beamSize > 1) {
                        android.util.Log.i("result ", "Finished sentences:");
                        for (int i = 0; i < finishedBeamSentences.size(); i++) {
                            android.util.Log.i("result " + i, tokenizer.decode(finishedBeamSentences.get(i)) + "  Score: " + finishedBeamSentencesProbabilities.get(i));
                        }
                        android.util.Log.i("result ", "Active Batches:");
                    }
                    for (int i = 0; i < beamSize; i++) {
                        partialResults[i] = tokenizer.decode(completeBeamOutput[i].stream().mapToInt(k -> k).toArray());
                        android.util.Log.i("result " + i, partialResults[i] + "  Score: " + beamsOutputsProbabilities[i]);
                    }
                }

                } finally {
                    closeQuietly(decoderPastTensor, embedResult, lmHeadResult, useLmHeadOff, useLmHeadOn);
                }

                //stopping conditions
                if(beamSize == 1){
                    stop = max[0] == eos;
                }else{
                    if(finishedBeamSentences.size() >= patienceLength){
                        stop = true;
                    }
                }

                //early stop if the decoder is generating in loop
                if(input.getInputIDs().length - initialPromptLength > 30){  //if the input is long
                    if(j > 3*input.getInputIDs().length) {
                        earlyStop = true;
                    }
                }else if(input.getInputIDs().length - initialPromptLength > 20){  //if the input is medium length
                    if(j > 4*input.getInputIDs().length){
                        earlyStop = true;
                    }
                }else if(input.getInputIDs().length - initialPromptLength > 10){  //if the input is short
                    if(j > 5*input.getInputIDs().length){
                        earlyStop = true;
                    }
                }else {  //if the input is very short (<= 10 tokens)
                    if(j > 8*input.getInputIDs().length){
                        earlyStop = true;
                    }
                }
            }

            if(result != null) result.close();
            if(initResult != null) initResult.close();
            if(cacheContainer != null) cacheContainer.close();
            cacheContainer = null;
            if(attentionMaskTensorBatched != null) attentionMaskTensorBatched.close();
            if(initResultBatched != null) initResultBatched.close();
            if(emptyInputIds != null) emptyInputIds.close();
            if(emptyInputIdsBatch != null) emptyInputIdsBatch.close();
            if(emptyPreLogits != null) emptyPreLogits.close();
            if(emptyPreLogitsBatch != null) emptyPreLogitsBatch.close();

            //MagiTranslator: optionally expose the N-best list (finished sentences first, best score first)
            List<int[]> nbestSink = NBEST.get();
            if(nbestSink != null && beamSize > 1){
                ArrayList<Integer> order = new ArrayList<>();
                for(int i = 0; i < finishedBeamSentences.size(); i++) order.add(i);
                final ArrayList<Double> probs = finishedBeamSentencesProbabilities;
                order.sort((a, b) -> Double.compare(probs.get(b), probs.get(a)));
                for(int i : order) nbestSink.add(finishedBeamSentences.get(i));
                if(nbestSink.isEmpty()){
                    for(ArrayList<Integer> beam : completeBeamOutput) nbestSink.add(beam.stream().mapToInt(k -> k).toArray());
                }
            }
            //selection of the best final result
            if(beamSize == 1){
                return completeBeamOutput[0].stream().mapToInt(k -> k).toArray();
            } else {
                if(!finishedBeamSentencesProbabilities.isEmpty()) {
                    //length normalization
                    /*for (int i = 0; i < finishedBeamSentences.size(); i++) {
                        double probability = finishedBeamSentencesProbabilities.get(i);
                        int length = finishedBeamSentences.get(i).length;
                        finishedBeamSentencesProbabilities.set(i, normalizeScoreByLength(probability, length));
                    }*/
                    int indexMaxFinished = Utils.getIndexOfLargest(finishedBeamSentencesProbabilities);
                    if(indexMaxFinished != -1){
                        return finishedBeamSentences.get(indexMaxFinished);
                    }else {
                        return null;
                    }
                }else{
                    //in this case we had an early stopping and 0 finished sentences, so we return just the uncompleted active sentence with the best score
                    int indexMaxActive = Utils.getIndexOfLargest(beamsOutputsProbabilities);
                    if(indexMaxActive != -1){
                        return completeBeamOutput[indexMaxActive].stream().mapToInt(k -> k).toArray();
                    }else{
                        return null;
                    }
                }
            }

        } catch (OrtException | InvocationTargetException | NoSuchMethodException |
                 IllegalAccessException | InstantiationException e) {
            TranslationEngineErrorCode code = TranslationEngineErrorCode.fromThrowable(e);
            if (code == TranslationEngineErrorCode.INFERENCE_CANCELLED || currentRequestCancelled()) {
                android.util.Log.i("translator", "decoder stopped: " + TranslationEngineErrorCode.INFERENCE_CANCELLED);
                return null;   //the caller sees the cancelled ticket and delivers nothing
            }
            e.printStackTrace();
            //report once, from the request's catch (postFailure): not here as well, and never as an empty success
            throw new DecoderFailedException(e);
        } finally {
            //ORT objects first (a cache result may wrap the container's buffers), then the native container
            closeQuietly(inputIDsTensor, attentionMaskTensor, attentionMaskTensorBatched, emptyPreLogits, emptyPreLogitsBatch,
                    emptyInputIds, emptyInputIdsBatch, initResult, initResultBatched, result, oldResult);
            if (cacheContainer != null) cacheContainer.close();
        }
    }

    /** Closes ONNX Runtime objects (a second close is harmless for them), ignoring errors: used on every exit path. */
    private static void closeQuietly(AutoCloseable... objects) {
        for (AutoCloseable o : objects) {
            if (o == null) continue;
            try { o.close(); } catch (Exception ignored) { }
        }
    }

    /** A decoder run failed; the cause keeps the ORT error so {@link TranslationEngineErrorCode#fromThrowable} maps it. */
    static final class DecoderFailedException extends RuntimeException {
        DecoderFailedException(Throwable cause) { super(cause); }
    }

    /**
     * Applies the Wu et al. (2016) length penalty dynamically without precomputation.
     *
     * @param logProb The raw, unnormalized log-probability of the sequence
     * @param length  The current length of the sequence
     * @return The normalized score
     */
    public static double normalizeScoreByLength(double logProb, int length) {
        if(LENGTH_ALPHA != 0) {
            // Math optimization: (5 + length)^alpha / (5 + 1)^alpha == ((5 + length) / 6.0)^alpha
            // This eliminates one expensive Math.pow() call completely.
            double base = (5.0 + length) / 6.0;
            // Calculate the actual length penalty
            double penalty = Math.pow(base, LENGTH_ALPHA);
            // Return the normalized log probability
            return logProb / penalty;
        }else{
            return logProb;
        }
    }

    public synchronized long incrementCurrentResultID(){   //magi.177: called by the caller's thread and the worker
        currentResultID++;
        return currentResultID-1;
    }

    public synchronized long getCurrentResultID(){
        return currentResultID;
    }

    /** set by translate(): the next correctText call writes the madlad_fix terminator line (one per request) */
    private volatile boolean terminatorLogPending = false;

    /** the trim + sentence terminator step of correctText alone (for the madlad_fix log) */
    private String correctText0(String text, Locale locale){
        String t = text.trim();
        if (t.length() >= 2 && Character.isLetterOrDigit(t.charAt(t.length() - 1))) t = t + getSentenceTerminator(locale);
        return t;
    }

    private String correctText(String text, Locale locale){
        String correctedText = text;
        String language = locale.getLanguage();
        //we add an eventual period if missing (or in general a terminator symbol)
        if(!language.equals("th")) {
            correctedText = correctedText.trim();   //we remove eventual white space from both ends of the text
            if(correctedText.length() >= 2) {
                if (Character.isLetterOrDigit(correctedText.charAt(correctedText.length() - 1))) {
                    correctedText = correctedText + getSentenceTerminator(locale);
                }
            }
        }
        //for Madlad only, we remove all the control characters (like \n), because those will make the model hallucinate
        if(mode == MADLAD || mode == MADLAD_CACHE){
            correctedText = text.replaceAll("\\R", " ")      // remove all newlines
                    .replaceAll("\\p{Cntrl}", "") // remove other control chars
                    .trim();
            //a Japanese sentence ending in 「。」 makes Madlad write an unrelated sentence (measured ja->ne, 12 of 28:
            //「この雑誌の編集は…」); the same sentence without it translates correctly, so the final 「。」 is removed
            if (language.equals("ja")) correctedText = correctedText.replaceAll("[。．]+$", "").trim();
            //measurement only (magi.141): the line above starts again from `text`, so the terminator added at the top
            //is dropped for Madlad (a fork fixed it to `correctedText`). Log what that fix would give before choosing it
            //the library calls the model many times per user text (candidates, back-translations, all "silent"):
            //only the first call after a translate() request is logged, which is the user's own text
            //(cleared by a Japanese input too: else the Nepali back-translation of a ja->ne request would be logged)
            boolean firstOfRequest = terminatorLogPending;
            terminatorLogPending = false;
            if (firstOfRequest && !language.equals("ja") && !language.equals("th")) {
                String withTerminator = correctText0(text, locale).replaceAll("\\R", " ").replaceAll("\\p{Cntrl}", "").trim();
                if (!withTerminator.equals(correctedText)) android.util.Log.i("madlad_fix", "terminator dropped (" + language + "): now "
                        + nie.translator.rtranslator.tools.PrivacyLog.text(correctedText) + " | with it "
                        + nie.translator.rtranslator.tools.PrivacyLog.text(withTerminator));
            }
        }
        // collapse whitespace
        correctedText = correctedText.replaceAll("\\s+", " ");
        return correctedText;
    }


    private OnnxTensor batchEncoderAttentionMask(int[] attentionMask, int batchSize, boolean log) throws OrtException {
        long time = System.currentTimeMillis();
        int[] encoderMaskFlatBatched = TensorUtils.flattenIntArrayBatched(attentionMask, batchSize);
        OnnxTensor encoderAttentionMaskTensorBatched = TensorUtils.createIntTensor(onnxEnv, encoderMaskFlatBatched, new long[]{batchSize, attentionMask.length});
        encoderMaskFlatBatched = null;  //free the memory
        //System.gc();
        if(log) {
            android.util.Log.i("performance", "Mask batch initialization done in: " + (System.currentTimeMillis() - time) + "ms");
        }
        return encoderAttentionMaskTensorBatched;
    }

    @NonNull
    private OrtSession.Result batchEncoderKvCache(OrtSession.Result result, int nLayers, int batchSize, boolean log) throws InvocationTargetException, IllegalAccessException, InstantiationException, NoSuchMethodException, OrtException {
        long time = System.currentTimeMillis();
        String[] names = new String[2*nLayers];
        OnnxValue[] values = new OnnxValue[2*nLayers];
        boolean[] ownedByResult = new boolean[2*nLayers];
        Arrays.fill(ownedByResult, true);
        String[] suffixes = {"key", "value"};
        long timeExtract = 0;
        long timeBatch = 0;
        long timeCreate = 0;
        int count = 0;
        for (int i = 0; i < nLayers; i++) {
            for (String suffix: suffixes) {
                //System.gc();
                names[count] = "present." + i + ".encoder."+suffix;
                long timeInner = System.currentTimeMillis();
                float[][][] keyValue = ((float[][][][]) TensorUtils.extractValue(result, "present." + i + ".encoder."+suffix))[0];
                timeExtract += System.currentTimeMillis() - timeInner;
                timeInner = System.currentTimeMillis();
                float[][][][] keyValueFlatBatched = TensorUtils.batchTensor(keyValue, batchSize);
                timeBatch += System.currentTimeMillis() - timeInner;
                timeInner = System.currentTimeMillis();
                values[count] = TensorUtils.createFloatTensorOptimized(onnxEnv, keyValueFlatBatched, new long[]{batchSize, keyValue.length, keyValue[0].length, keyValue[0][0].length});;
                timeCreate += System.currentTimeMillis() - timeInner;
                count++;
            }
        }
        //the Result constructor is private but this way we can use it anyway
        Constructor<OrtSession.Result> constructor = OrtSession.Result.class.getDeclaredConstructor(names.getClass(), values.getClass(), ownedByResult.getClass());
        constructor.setAccessible(true);
        OrtSession.Result initResultBatched = constructor.newInstance(names, values, ownedByResult);
        if(log) {
            android.util.Log.i("performance", "InitResult extract done in: " + timeExtract + "ms");
            android.util.Log.i("performance", "InitResult batch done in: " + timeBatch + "ms");
            android.util.Log.i("performance", "InitResult create done in: " + timeCreate + "ms");
            android.util.Log.i("performance", "InitResult batch initialization done in: " + (System.currentTimeMillis() - time) + "ms");
        }

        return initResultBatched;
    }

    private OrtSession.Result batchDecoderKvCache(OrtSession.Result result, OnnxTensor decoderOutput, int nLayers, int batchSize, boolean log) throws InvocationTargetException, IllegalAccessException, InstantiationException, NoSuchMethodException, OrtException {
        long time = System.currentTimeMillis();
        String[] names = new String[2*nLayers+1];
        OnnxValue[] values = new OnnxValue[2*nLayers+1];
        boolean[] ownedByResult = new boolean[2*nLayers+1];
        Arrays.fill(ownedByResult, true);
        names[0] = "logits";
        values[0] = decoderOutput;  //result.get("logits").get();
        String[] suffixes = new String[]{"key", "value"};
        int count = 1;
        for (int i = 0; i < nLayers; i++) {
            for (String suffix: suffixes) {
                names[count] = "present." + i + (mode!=HY_MT ? ".decoder." : ".") + suffix;
                float[][][] keyValue = ((float[][][][]) TensorUtils.extractValue(result, "present." + i + (mode!=HY_MT ? ".decoder." : ".") + suffix))[0];
                float[] keyValueFlatBatched = TensorUtils.flattenFloatArrayBatched(keyValue, batchSize);
                values[count] = TensorUtils.createFloatTensor(onnxEnv, keyValueFlatBatched, new long[]{batchSize, keyValue.length, keyValue[0].length, keyValue[0][0].length});  //todo: evaluate the use of createFloatTensorOptimized
                count++;
            }
        }
        if(log) {
            android.util.Log.i("performance", "Decoder kvCache batch initialization done in: " + (System.currentTimeMillis() - time) + "ms");
        }
        result.close();
        //the Result constructor is private but this way we can use it anyway
        Constructor<OrtSession.Result> constructor = OrtSession.Result.class.getDeclaredConstructor(names.getClass(), values.getClass(), ownedByResult.getClass());
        constructor.setAccessible(true);
        return constructor.newInstance(names, values, ownedByResult);
    }

    private void initBeamSearchData(float [][][] logits, int beamSize, int[] max, ArrayList<Integer>[] completeBeamOutput, double[] beamsOutputsProbabilities){
        //the "beamSize" words with highest probability are inserted into max and added to completeBeamOutput
        int seqLen = logits[0].length;
        float[] last = logits[0][seqLen-1];
        //one pass for the top beamSize words (same result as beamSize argmax scans), one for logSumExp
        int found = Utils.topK(last, beamSize, max);
        for (int i = 0; i < beamSize; i++) {
            completeBeamOutput[i].add(max[i]);
        }
        //we insert the initial probabilities of the "beamSize" output strings into beamsOutputsProbabilities
        double logSumExp = found > 0 ? Utils.logSumExpFast(last, last[max[0]]) : Utils.logSumExpFast(last);   //the same for every beam: computed once
        for (int i = 0; i < beamSize; i++) {
            float maxLogit = last[max[i]];
            beamsOutputsProbabilities[i] = maxLogit - logSumExp;
        }
    }

    private CacheContainerNative updateBeamSearchData(
            float [][][] logits, int beamSize, int eos, OrtSession.Result decoderResult, int sequenceLength, int nLayers, int nHeads, int hiddenSize,
            CacheContainerNative cacheContainer, int[] maxProbabilities, int[][] beamMax, int[] max, ArrayList<Integer>[] completeBeamOutput, double[] beamsOutputsProbabilities,
            ArrayList<int[]> finishedBeamSentences, ArrayList<Double> finishedBeamSentencesProbabilities
    ){
        //for each of the "beamSize" decoder outputs, the "beamSize" words with the highest probability are inserted into beamMax
        // Speed (same results): per beam, one pass for the top beamSize words instead of beamSize argmax
        // scans of the whole vocabulary, and logSumExp reuses the maximum found by topK. The beams are
        // independent, so they run in parallel on the CPU cores (the model is idle meanwhile); each beam's
        // sum is computed in the same order as before, so the probabilities are bit-identical.
        long timeSoftmax = System.currentTimeMillis();
        double[] logSumExps = new double[beamSize];
        java.util.stream.IntStream.range(0, beamSize).parallel().forEach(k -> {
            float[] last = logits[k][logits[k].length - 1];
            int found = Utils.topK(last, beamSize, beamMax[k]);
            logSumExps[k] = found > 0 ? Utils.logSumExpFast(last, last[beamMax[k][0]]) : Utils.logSumExpFast(last);
        });
        //Now beamMax will contain for each decoder output ("beamSize" outputs) the "beamSize" words with highest probability,
        // so for each output we calculate its overall probability for each of its "beamSize" words with highest probability
        double[] beamsOutputsProbabilitiesTemp = new double[beamSize*beamSize];
        for(int k=0; k < beamSize; k++) {
            //new version of probability calculation (logSumExp)
            int seqLen = logits[k].length;
            double logSumExp = logSumExps[k];
            for (int i = 0; i < beamSize; i++) {
                float maxLogit = logits[k][seqLen-1][beamMax[k][i]];
                beamsOutputsProbabilitiesTemp[(k*beamSize)+i] = beamsOutputsProbabilities[k] + maxLogit - logSumExp;
                if(beamMax[k][i] == eos) {
                    beamsOutputsProbabilitiesTemp[(k*beamSize)+i] = beamsOutputsProbabilitiesTemp[(k*beamSize)+i] - EOS_PENALTY;
                }else{
                    beamsOutputsProbabilitiesTemp[(k*beamSize)+i] = beamsOutputsProbabilitiesTemp[(k*beamSize)+i] + WORD_REWARD;
                }
            }
        }
        //per decoding step: logged only when slow (3 lines per token was the second largest log spam)
        if (System.currentTimeMillis() - timeSoftmax >= SLOW_STEP_LOG_MS) android.util.Log.i("performance", "softmax done in: " + (System.currentTimeMillis()-timeSoftmax) + "ms");
        // Now we save in maxProbabilities the indices of the "beamSize" words generated by the decoder that have the
        // highest overall probability with their respective output sentences and then we will use them as the next inputs.
        // Plus, we also check if one of these sentences is finished (ends with eos), if so we don't insert its index in maxProbabilities,
        // but the sentence will be inserted in finishedBeamSentences and its probability in finishedBeamSentencesProbabilities
        //magi.186: the sibling penalty only decides which candidates are taken at this step (spread over different
        //words); it is no longer written into the scores the sentences carry on with. It was: a sentence that once had
        //the same next word as a better one kept -0.2 for good, and the finished sentences were compared with these
        //marked-down scores, so the pick was not the most probable translation (the N-best order for the checks either)
        double[] selection = beamsOutputsProbabilitiesTemp.clone();
        ArrayList<Integer> indexesToAvoid = new ArrayList<>();
        for(int i=0; i<beamSize; i++){
            int largestIndex = Utils.getIndexOfLargest(selection, indexesToAvoid);
            indexesToAvoid.add(largestIndex);
            // we apply sibling penalty to the remaining candidates (selection only)
            int token = beamMax[largestIndex/beamSize][largestIndex%beamSize];
            for(int j=0; j<selection.length; j++){
                if(!indexesToAvoid.contains(j)){
                    if(beamMax[j/beamSize][j%beamSize] == token){
                        selection[j] = selection[j] - SIBLING_PENALTY;
                    }
                }
            }
            // we eventually save a finished sentence, or we insert the index in maxProbabilities
            if(beamMax[largestIndex/beamSize][largestIndex%beamSize] == eos) {
                Integer[] sentence = new Integer[completeBeamOutput[largestIndex/beamSize].size()+1];
                completeBeamOutput[largestIndex/beamSize].toArray(sentence);
                sentence[sentence.length-1] = beamMax[largestIndex/beamSize][largestIndex%beamSize];
                finishedBeamSentences.add(Arrays.stream(sentence).mapToInt(Integer::intValue).toArray());
                double score = normalizeScoreByLength(beamsOutputsProbabilitiesTemp[largestIndex], sentence.length);
                finishedBeamSentencesProbabilities.add(score);
                i--; //this way we don't skip this cell of maxProbabilities and we will fill it with the next best unfinished sentence
            } else {
                maxProbabilities[i] = largestIndex;
            }
        }
        // we update the probabilities of the "beamSize" output strings in beamsOutputsProbabilities,
        // and add the "beamSize" words with higher probability (each to its own output string) to completeBeamOutput
        ArrayList<Integer>[] oldCompleteBeamOutput = completeBeamOutput.clone();
        for (int i = 0; i < beamSize; i++) {
            beamsOutputsProbabilities[i] = beamsOutputsProbabilitiesTemp[maxProbabilities[i]];
            completeBeamOutput[i] = new ArrayList<>(oldCompleteBeamOutput[maxProbabilities[i]/beamSize]);
            completeBeamOutput[i].add(beamMax[maxProbabilities[i]/beamSize][maxProbabilities[i]%beamSize]);
        }
        // reorder of the kvCache to match the new selected inputs for the next iteration
        long timeCache = System.currentTimeMillis();
        CacheContainerNative oldCache = cacheContainer;
        cacheContainer = new CacheContainerNative(onnxEnv, decoderResult, nLayers, beamSize, nHeads, sequenceLength, hiddenSize, mode);
        if(oldCache != null) {
            oldCache.close();
        }
        //per decoding step: logged only when slow (3 lines per token was the second largest log spam)
        if (System.currentTimeMillis() - timeCache >= SLOW_STEP_LOG_MS) android.util.Log.i("performance", "cache creation done in: " + (System.currentTimeMillis()-timeCache) + "ms");
        int[] indexes = new int[beamSize];
        for(int i=0; i<beamSize; i++){
            indexes[i] = maxProbabilities[i]/beamSize;
        }
        timeCache = System.currentTimeMillis();
        cacheContainer.reorder(indexes);
        //per decoding step: logged only when slow (3 lines per token was the second largest log spam)
        if (System.currentTimeMillis() - timeCache >= SLOW_STEP_LOG_MS) android.util.Log.i("performance", "cache reorder done in: " + (System.currentTimeMillis()-timeCache) + "ms");
        //insert of the next tokens inputs in max
        for (int i = 0; i < beamSize; i++) {
            max[i] = beamMax[maxProbabilities[i]/beamSize][maxProbabilities[i]%beamSize];
        }
        return cacheContainer;
    }

    private static String getSentenceTerminator(Locale locale) {
        // Assuming most languages use a period (.)
        // Add custom cases for specific languages as needed
        String language = locale.getLanguage();
        switch (language) {
            case "zh": // Chinese
            case "ja": // Japanese
            case "ko": // Korean
                return "。"; // Ideographic full stop
            case "hi": // Hindi
                return "।";
            case "my": // Burmese
                return "။"; // Burmese full stop
            // Add other cases as needed for more languages
            default:
                return ".";
        }
    }

    private TokenizerResult tokenize(String text, final CustomLocale inputLanguage, final CustomLocale outputLanguage){
        if (mode == MADLAD_CACHE || mode == MADLAD) {
            return tokenizer.tokenize(text, inputLanguage.getCode(), outputLanguage.getCode());
        } else if(mode == NLLB_CACHE || mode == NLLB){
            return tokenizer.tokenize(text, getNllbLanguageCode(inputLanguage.getCode()), getNllbLanguageCode(outputLanguage.getCode()));
        }else{   //if mode == HY_MT
            return tokenizer.tokenize(text, inputLanguage.getCode(), outputLanguage.getCode(), getHyLanguageInfo(inputLanguage.getCode()), getHyLanguageInfo(outputLanguage.getCode()), false);
        }
    }

    private TokenizerResult tokenize(String text, final CustomLocale inputLanguage, final CustomLocale outputLanguage, boolean excludePrompt){
        if (mode == MADLAD_CACHE || mode == MADLAD) {
            return tokenizer.tokenize(text, inputLanguage.getCode(), outputLanguage.getCode());
        } else if(mode == NLLB_CACHE || mode == NLLB){
            return tokenizer.tokenize(text, getNllbLanguageCode(inputLanguage.getCode()), getNllbLanguageCode(outputLanguage.getCode()));
        }else{   //if mode == HY_MT
            return tokenizer.tokenize(text, inputLanguage.getCode(), outputLanguage.getCode(), getHyLanguageInfo(inputLanguage.getCode()), getHyLanguageInfo(outputLanguage.getCode()), excludePrompt);
        }
    }


    private void initializeNllbLanguagesCodes(Context context){
        DocumentBuilderFactory documentBuilderFactory = DocumentBuilderFactory.newInstance();
        try {
            DocumentBuilder documentBuilder = documentBuilderFactory.newDocumentBuilder();
            Document document = documentBuilder.parse(context.getResources().openRawResource(R.raw.nllb_supported_languages_all));
            NodeList listCode = document.getElementsByTagName("code");
            NodeList listCodeNllb = document.getElementsByTagName("code_NLLB");
            for (int i = 0; i < listCode.getLength(); i++) {
                nllbLanguagesCodes.put(listCode.item(i).getTextContent(), listCodeNllb.item(i).getTextContent());
            }
        } catch (IOException | SAXException | ParserConfigurationException e) {
            e.printStackTrace();
        }
    }

    private void initializeHyLanguagesInfo(Context context){
        DocumentBuilderFactory documentBuilderFactory = DocumentBuilderFactory.newInstance();
        try {
            DocumentBuilder documentBuilder = documentBuilderFactory.newDocumentBuilder();
            Document document = documentBuilder.parse(context.getResources().openRawResource(R.raw.hy_mt_supported_languages));
            NodeList listCode = document.getElementsByTagName("code");
            NodeList listEnNames = document.getElementsByTagName("en_name");
            NodeList listZhNames = document.getElementsByTagName("zh_name");
            for (int i = 0; i < listCode.getLength(); i++) {
                hyLanguagesInfo.put(listCode.item(i).getTextContent(), new HyLanguageInfo(listEnNames.item(i).getTextContent(), listZhNames.item(i).getTextContent()));
            }
        } catch (IOException | SAXException | ParserConfigurationException e) {
            e.printStackTrace();
        }
    }

    private String getNllbLanguageCode(String languageCode){
        String nllbCode = nllbLanguagesCodes.get(languageCode);
        if (nllbCode == null) {
            Log.e("error", "Error Converting Language code " + languageCode + " to NLLB code");
            return languageCode;
        } else {
            return nllbCode;
        }
    }

    private HyLanguageInfo getHyLanguageInfo(String languageCode){
        HyLanguageInfo hyLanguageInfo = hyLanguagesInfo.get(languageCode);
        if (hyLanguageInfo == null) {
            Log.e("error", "Error Converting Language code " + languageCode + " to HY language info");
            return new HyLanguageInfo(languageCode, languageCode);
        } else {
            return hyLanguageInfo;
        }
    }


    public static ArrayList<CustomLocale> getSupportedLanguages(Context context, boolean qualityLow, int mode) {
        // MagiTranslator: Japanese <-> Nepali / Japanese <-> Vietnamese only. For the big models the pair decides
        // the model (see resolveModeForPair), so the list is the same for both and the XML (read and thrown away on
        // every translation: about 150 KB of garbage each time) is not needed.
        if (mode == MADLAD || mode == MADLAD_CACHE || mode == HY_MT) {
            ArrayList<CustomLocale> focus = new ArrayList<>();
            for (String code : FOCUS_LANGUAGES) focus.add(CustomLocale.getInstance(code));
            return focus;
        }
        ArrayList<CustomLocale> languages = new ArrayList<>();
        DocumentBuilderFactory documentBuilderFactory = DocumentBuilderFactory.newInstance();
        try {
            DocumentBuilder documentBuilder = documentBuilderFactory.newDocumentBuilder();
            Document document = null;
            if (mode == MADLAD || mode == MADLAD_CACHE) {
                if (!qualityLow) {
                    document = documentBuilder.parse(context.getResources().openRawResource(R.raw.madlad_supported_launguages));
                }else{
                    document = documentBuilder.parse(context.getResources().openRawResource(R.raw.madlad_supported_launguages_all));
                }
            } else if (mode == NLLB || mode == NLLB_CACHE) {
                if (!qualityLow) {
                    document = documentBuilder.parse(context.getResources().openRawResource(R.raw.nllb_supported_languages));
                } else {
                    document = documentBuilder.parse(context.getResources().openRawResource(R.raw.nllb_supported_languages_all));
                }
            }else if (mode == HY_MT) {
                document = documentBuilder.parse(context.getResources().openRawResource(R.raw.hy_mt_supported_languages));
            }else if (mode == MOZILLA) {
                document = documentBuilder.parse(context.getResources().openRawResource(R.raw.mozilla_supported_languages));
            }
            NodeList list = document.getElementsByTagName("code");
            for (int i = 0; i < list.getLength(); i++) {
                languages.add(CustomLocale.getInstance(list.item(i).getTextContent()));
            }
        } catch (IOException | SAXException | ParserConfigurationException e) {
            e.printStackTrace();
        }
        ArrayList<CustomLocale> filtered = new ArrayList<>();
        for (CustomLocale l : languages) {
            for (String code : FOCUS_LANGUAGES) {
                if (code.equals(l.getCode())) { filtered.add(l); break; }
            }
        }
        return filtered;
    }

    public static ArrayList<MozillaLanguageInfo> getMozillaLanguagesInfo(Context context){
        ArrayList<MozillaLanguageInfo> languages = new ArrayList<>();
        DocumentBuilderFactory documentBuilderFactory = DocumentBuilderFactory.newInstance();
        try {
            DocumentBuilder documentBuilder = documentBuilderFactory.newDocumentBuilder();
            Document document = documentBuilder.parse(context.getResources().openRawResource(R.raw.mozilla_supported_languages));
            NodeList listCodes = document.getElementsByTagName("code");
            NodeList listSizes = document.getElementsByTagName("size");
            for (int i = 0; i < listCodes.getLength(); i++) {
                languages.add(new MozillaLanguageInfo(CustomLocale.getInstance(listCodes.item(i).getTextContent()), Integer.parseInt(listSizes.item(i).getTextContent())));
            }
        } catch (IOException | SAXException | ParserConfigurationException e) {
            e.printStackTrace();
        }
        return languages;
    }

    public static class HyLanguageInfo {
        public String enName;
        public String zhName;

        public HyLanguageInfo(String enName, String zhName) {
            this.enName = enName;
            this.zhName = zhName;
        }
    }

    public static class MozillaLanguageInfo {
        public CustomLocale lang;
        public int sizeKb;

        public MozillaLanguageInfo(CustomLocale lang, int sizeKb) {
            this.lang = lang;
            this.sizeKb = sizeKb;
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if(obj instanceof CustomLocale){
                return lang.equals(obj);
            }
            return super.equals(obj);
        }
    }

    public static class NNResult {
        public String text = null;
        public int[] ids = null;
        public double score = -Double.MAX_VALUE;
        public int index = -1;
        public boolean isFinished = false;
    }

    private static abstract class TranslatorListener {
        public void onFailure(int[] reasons, long value){}
    }

    public static abstract class GeneralListener extends TranslatorListener {
        public abstract void onSuccess();
    }

    // ===== MagiTranslator: memory pressure (spec v2 part 11) =====
    /** mode of the big model released by {@link #releaseIdleModel()}; reloaded lazily by the next translation */
    private volatile int releasedMode = -1;

    private java.io.File modelFilesFor(int m) {
        String base = global.getFilesDir().getPath();
        if (m == MADLAD || m == MADLAD_CACHE) return new java.io.File(base + "/Translation/Madlad");
        if (m == HY_MT) return new java.io.File(base + "/Translation/HY-MT");
        if (m == NLLB || m == NLLB_CACHE) return new java.io.File(base + "/NLLB_decoder.onnx");   //rough: the decoder dominates
        return null;
    }

    /**
     * After a model was deleted in the model manager: closes PLaMo when its model file is gone, so the
     * memory-mapped file's space and memory are freed now and not when the app ends. Never waits (main
     * thread); when a translation holds the lock, that translation's next PLaMo call closes it instead.
     */
    public void releaseDeletedModels() {
        if (plamoEngine == null || !translationLock.tryLock()) return;
        try {
            if (nie.translator.rtranslator.plamo.PlamoModels.usable(global.getFilesDir()) == null) closePlamo();
        } finally {
            translationLock.unlock();
        }
    }

    /**
     * Closes the big translation model if no translation holds the lock. Never waits: called from
     * onTrimMemory on the main thread. Returns true when a model was released.
     */
    public boolean releaseIdleModel() {
        if (!translationLock.tryLock()) return false;   //a translation is queued or running: keep the model
        try {
            synchronized (langResourcesLock) {
                boolean plamoReleased = plamoEngine != null;
                closePlamo();   //memory-mapped weights + repacked copy: released with the big model
                if (mode == -1 || mode == MOZILLA) return plamoReleased;
                int old = mode;
                onnxTranslationModelCleanup(old);
                encoderSession = null;
                decoderSession = null;
                cacheInitSession = null;
                embedSession = null;
                embedAndLmHeadSession = null;
                releasedMode = old;
                mode = -1;
                android.util.Log.i("translation", "model " + old + " released on memory pressure");
                return true;
            }
        } catch (Exception e) {
            android.util.Log.w("translation", "model release failed: " + e.getClass().getSimpleName());
            return false;
        } finally {
            translationLock.unlock();
        }
    }
}