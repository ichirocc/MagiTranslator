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

package nie.translator.rtranslator;

import android.Manifest;
import android.app.ActivityManager;
import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.konovalov.vad.silero.Vad;
import com.konovalov.vad.silero.VadSilero;
import com.konovalov.vad.silero.config.FrameSize;
import com.konovalov.vad.silero.config.Mode;
import com.konovalov.vad.silero.config.SampleRate;

import java.io.File;
import java.util.ArrayList;

import nie.translator.rtranslator.access.AccessActivity;
import nie.translator.rtranslator.downloader.DownloadGroupInfo;
import nie.translator.rtranslator.downloader.DownloadInfo;
import nie.translator.rtranslator.downloader.DownloadManager;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.ErrorCodes;
import nie.translator.rtranslator.tools.TTS;
import nie.translator.rtranslator.tools.gui.ThemeManager;
import nie.translator.rtranslator.voice_translation._text_translation.TranslationFragment;
import nie.translator.rtranslator.voice_translation.neural_networks.NeuralNetworkApi;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.Recorder;


public class Global extends Application {
    public enum RTranslatorMode {
        TEXT_TRANSLATION_MODE,
        WALKIE_TALKIE_MODE,
        CONVERSATION_MODE
    }

    public enum LanguageNumber {
        FIRST,
        SECOND
    }
    public static final boolean ONLY_TEXT_TRANSLATION_MODE = false;
    public static final boolean USE_EXTERNAL_MEMORY_FOR_RESOURCES = false;

    public static final int REQUEST_CODE_PERMISSIONS_NOTIFICATIONS = 5;
    public static String[] REQUIRED_PERMISSIONS_NOTIFICATIONS;
    public static final int REQUEST_CODE_PERMISSIONS_WALKIETALKIE = 4;
    public static final String[] REQUIRED_PERMISSIONS_VOICE = new String[]{
            Manifest.permission.RECORD_AUDIO,
    };
    private ArrayList<CustomLocale> languages = new ArrayList<>();
    private ArrayList<CustomLocale> translatorLanguages = new ArrayList<>();
    private ArrayList<Translator.MozillaLanguageInfo> mozillaLanguages = new ArrayList<>();
    private ArrayList<CustomLocale> mozillaInstalledLanguages = new ArrayList<>();
    private ArrayList<CustomLocale> ttsLanguages = new ArrayList<>();
    private CustomLocale language;
    private CustomLocale firstLanguage;
    private CustomLocale secondLanguage;
    private CustomLocale firstTextLanguage;
    private CustomLocale secondTextLanguage;
    //magi.212: volatile: set and cleared under the lock, read without it from the service and recognition threads
    @Nullable
    private volatile Translator translator;
    @Nullable
    private volatile Recognizer speechRecognizer;
    //magi.212: volatile: set from the settings screen, read by the recorder's and the recognizer's threads
    private volatile int micSensitivity = -1;
    private volatile int speechTimeout = -1;
    private volatile int prevVoiceDuration = -1;
    private volatile int beamSize = -1;
    private volatile int amplitudeThreshold = Recorder.DEFAULT_AMPLITUDE_THRESHOLD;
    @Nullable
    private AccessActivity accessActivity;
    private Handler mainHandler;
    private final Object lock = new Object();
    private boolean useTranslationDictionaries;
    private boolean useMozillaForVoiceTranslation;
    private volatile boolean whisperReducedRam;   //magi.212: read by the encoder session thread
    private int translationMode;
    private volatile VadSilero vad;
    private boolean modelsLoaded = false;
    /** the face-to-face voice mode is n to n (several people around the phone, or one person speaking to many) */
    private volatile boolean groupVoiceMode = false;

    public boolean isGroupVoiceMode() { return groupVoiceMode; }

    public void setGroupVoiceMode(boolean group) { groupVoiceMode = group; }
    /** magi.420: Back stopped the conversation; kept while the process lives (StartRoute.staysStopped), not stored */
    private volatile boolean conversationStoppedByBack = false;
    public boolean isConversationStoppedByBack() { return conversationStoppedByBack; }
    public void setConversationStoppedByBack(boolean stopped) { conversationStoppedByBack = stopped; }

    @Override
    public void onCreate() {
        super.onCreate();
        //magi.193: the NNAPI probe's own process needs none of the app's start-up (models, AICore, logs)
        String proc = android.app.Application.getProcessName();
        if (proc != null && proc.endsWith(":npuprobe")) return;
        nie.translator.rtranslator.tools.ScreenOffKeeper.removeOld(this);
        //the user's changes to the built-in dictionaries (Settings, 内蔵の辞書を見る・直す), before any dictionary is read
        nie.translator.rtranslator.jane.DictOverlay.init(getFilesDir());
        //magi.203: adopted / held settings first (npuEncoder is read right below; apply() runs again later, harmless)
        nie.translator.rtranslator.settings.AdoptedFlags.apply(androidx.preference.PreferenceManager.getDefaultSharedPreferences(this));
        nie.translator.rtranslator.settings.AdoptedFlags.applyOwn(getSharedPreferences("default", MODE_PRIVATE));
        //magi.188: setting geluNeon off (A/B of the speed; on by default): the native library's Gelu runs scalar. Read
        //once by the library at its first Gelu, so set here before any model runs; a change applies after a restart
        if (!androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getBoolean("geluNeon", true)) {
            try { android.system.Os.setenv("RTRANSLATOR_NO_GELU_NEON", "1", true); } catch (android.system.ErrnoException ignored) {}
        }
        //magi.196: setting npuEncoder (off by default, A/B): the Whisper encoder's layers on the NPU through NNAPI, in
        //float16; the first runs are checked against the CPU. Read by the library at its first encoder run
        if (androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getBoolean("npuEncoder", false)) {
            try {
                java.io.File cache = new java.io.File(getFilesDir(), "npu_cache");
                //noinspection ResultOfMethodCallIgnored
                cache.mkdirs();
                android.system.Os.setenv("RTRANSLATOR_NPU_ENCODER", "f16", true);
                android.system.Os.setenv("RTRANSLATOR_NPU_CACHE", cache.getPath(), true);
            } catch (android.system.ErrnoException ignored) {}
        }
        //magi.208: setting npuStage1 (off by default): encoder layer 0 as an int8 graph on the NPU, measured once per
        //session against the CPU (two recognitions of 10 s or more: the first calibrates, the second is measured); never
        //used for recognition. Read by the library at its first encoder run
        if (androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getBoolean("npuStage1", false)) {
            try {
                android.system.Os.setenv("RTRANSLATOR_NPU_STAGE1", "1", true);
                //magi.210: where the probe keeps its stage while the driver works (a crash leaves it: not run again)
                android.system.Os.setenv("RTRANSLATOR_NPU_STAGE1_DIR", getFilesDir().getAbsolutePath(), true);
            } catch (android.system.ErrnoException ignored) {}
        } else {
            //turned off: the next time it is turned on, the probe runs again
            new java.io.File(getFilesDir(), "npu_stage1_marker").delete();
        }
        //before the VAD and any model: the app's ONNX sessions share one bounded CPU pool (set only at the first environment)
        nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.initialize();
        nie.translator.rtranslator.tools.AppForeground.init(this);  //magi.175: Nano is not called in the background
        nie.translator.rtranslator.tools.CrashLog.install(this);  //keeps the last crash for Settings > show log
        mainHandler = new Handler(Looper.getMainLooper());
        nie.translator.rtranslator.npu.NpuProbe.schedule(this, mainHandler);   //magi.193: NNAPI measurement, once per version
        nie.translator.rtranslator.tools.SceneLog.init(this);   //magi.362: background-sound log (off by default)
        nie.translator.rtranslator.tools.AudioDump.init(this);  //optional: the recognised Japanese audio for debugging
        nie.translator.rtranslator.tools.PrivacyLog.init(this);  //no conversation content in release logs
        //first line of every log: which build and device (a log alone tells what was running)
        {
            android.util.Log.i("app", "start " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + "), Android " + android.os.Build.VERSION.RELEASE
                    + ", " + android.os.Build.MODEL);
            //magi.190: the native library is built for the owner's Tensor G5 (dotprod, i8mm, fp16, bf16 on): a phone
            //without them cannot run it, and this line says so before anything else fails
            try {
                String features = "";
                for (String line : java.nio.file.Files.readAllLines(java.nio.file.Paths.get("/proc/cpuinfo"))) {
                    if (line.startsWith("Features")) { features = line; break; }
                }
                boolean ok = features.contains(" asimddp") && features.contains(" i8mm") && features.contains(" asimdhp") && features.contains(" bf16");
                android.util.Log.println(ok ? android.util.Log.INFO : android.util.Log.ERROR, "app",
                        "cpu " + (ok ? "has" : "LACKS") + " the build's features (dotprod, i8mm, fp16, bf16)" + (ok ? "" : ": " + features));
            } catch (Exception ignored) {
            }
            //settings that change speed or results, as key=value (an A/B comparison groups logs by this line);
            //only on/off and counts: no names, dictionary address or key
            android.content.SharedPreferences sp = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this);
            new Thread(() -> nie.translator.rtranslator.plamo.PersonalModelCrypto.dropStaleKey(getFilesDir()), "personal-model-key").start();
            nie.translator.rtranslator.settings.AdoptedFlags.apply(sp);   //magi.182: A/B-adopted flags always on, retired ones held
            StringBuilder c = new StringBuilder("config");
            for (String k : new String[]{"micSteadyCut", "cpuSplitLanes", "cpuAdaptiveShare", "cpuThreadBudget", "coordinator", "modelSwap", "thermalProfile", "parakeetTpu", "countingFix", "numberRepair", "jaBelowZero", "safetyCheck", "jaPhrases", "userGlossary", "myWordsSound", "fixedTerms", "neRequests", "viWords", "jaTone", "ctcDigitFill", "plamoBusyNoExamples", "plamoOneExample", "parakeetValidLength", "ctcOneCharTail", "capPartJoin", "capWholeNow", "midSentenceCut", "voiceQueueDropStale", "geluNeon", "npuEncoder", "npuStage1", "micNoiseSuppressor", "micVoiceRecognition", "micBeamform", "tvSkip", "markRecognition", "parakeetJa", "parakeetNameBoost", "asrContextTerms", "parakeetTailPad", "parakeetParallel", "parakeetFirstDual", "dualGuard", "latencyGuards", "speakerSplit", "speakerTpu", "speakerColors", "speakerLanguage", "speculateAsr", "endAtSentence", "speculateStabilityLog", "parakeetNative", "parakeetShadowJa", "parakeetNe", "parakeetNeFirstDual", "vietAsr", "vietAsrFirstDual", "vietAsrV2", "vietAsrV3", "partVoiceCheck", "whisperOnDemand", "vietAsrScoreFloor", "viBothDoubtful", "earlySourceBubble", "instantRow", "instantRowText", "plamoViDraft", "whisperReducedRam", "walkieTalkieAutoTTS", "isMicAutomatic",
                    "saveRecognitionAudio", "sceneLog", "sceneControl", "gateDenoised", "plamoShortHistory", "plamoTightJaCap", "plamoReadAhead", "plamoColdNoHistory", "plamoLongHistory", "plamoThreadsCompare", "plamoBusyLastTurn", "jaTransferContext", "parakeetSoundTerms", "parakeetSentenceTerms", "noiseReducer", "noiseGuard", "rustMic", "rustMicUnprocessed", "rustText", "rustTextCompare", "rustFlowShadow", "parakeetCtcCheck", "asrDoubt", "asrCompareTail", "asrTopicTerms", "logConversationText", "geminiJaAsr", "androidJaAsr", "asrCompareJa", "abCompareAsr", "abCompareTranslation", "abCompareMic", "dualCutInput", "geminiViAsr", "nanoJaNe", "nanoJaVi", "jaFixDraft", "photoOrder", "photoGrid", "photoOverlay", "photoGuide", "photoAutoShutter", "photoOverlay"}) {
                Object v = sp.getAll().get(k);
                c.append(' ').append(k).append('=').append(v == null ? "default" : v);
            }
            String hints = sp.getString("recognitionNameHints", "");
            c.append(" nameHints=").append(hints == null || hints.trim().isEmpty() ? 0 : hints.trim().split("\\s*[,、\\n]+\\s*").length);
            c.append(" userDictionary=").append(sp.getString("userDictionaryUrl", "").isEmpty() ? "off" : "on");
            android.util.Log.i("app", c.toString());
            //load the Gemini models at start when switched on (the first part would otherwise go to Whisper / the usual path)
            nie.translator.rtranslator.voice_translation.neural_networks.voice.GeminiJaAsr.init(this);
            nie.translator.rtranslator.voice_translation.neural_networks.voice.AiCoreGate.init(this);   //magi.229: power save state
            java.util.function.Predicate<String> isOn = k -> sp.getBoolean(k, false);
            String idle = nie.translator.rtranslator.settings.TrialOverlap.line(isOn);
            if (idle != null) android.util.Log.i("app", "on without effect: " + idle);
            if (nie.translator.rtranslator.settings.TrialOverlap.geminiHearsJapanese(isOn)) nie.translator.rtranslator.voice_translation.neural_networks.voice.GeminiJaAsr.prepare();
            if (sp.getBoolean("geminiViAsr", true)   //on by default, as in preferences_advanced.xml
                    && nie.translator.rtranslator.voice_translation.neural_networks.voice.GeminiJaAsr.enabled(this, "vi"))   //not loaded when VietASR hears Vietnamese
                nie.translator.rtranslator.voice_translation.neural_networks.voice.GeminiJaAsr.prepare("vi");
            if (sp.getBoolean("androidJaAsr", false)) nie.translator.rtranslator.voice_translation.neural_networks.voice.AndroidJaAsr.prepare(this);   //magi.183: ja-JP on the device
            if (sp.getBoolean("nanoJaNe", false)) nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaNe.prepare();
            //magi.320: A/B evaluations (AbCompare): their Gemini models are loaded at start too
            if (sp.getBoolean("abCompareAsr", false)) nie.translator.rtranslator.voice_translation.neural_networks.voice.GeminiJaAsr.prepare();
            if (sp.getBoolean("abCompareTranslation", false)) nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaNe.prepare();
            if (sp.getBoolean("nanoJaVi", false)   //not loaded while Vietnamese is not chosen (its first sentence loads it then)
                    && nie.translator.rtranslator.settings.SettingsFragment.vietnameseChosen(getSharedPreferences("default", Context.MODE_PRIVATE)))
                nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaVi.prepare();
            if (sp.getBoolean("jaFixDraft", false)) nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaFix.prepare();   //magi.176
        }
        nie.translator.rtranslator.tools.CpuSplit.init(this);  //settings trial: native worker lanes
        ThemeManager.restore(this);  //this will apply the night mode chose in the settings
        getMicSensitivity();
        createNotificationChannel();
        nie.translator.rtranslator.tools.AppUpdater.init(this);
        SharedPreferences sharedPreferences = getSharedPreferences("default", Context.MODE_PRIVATE);
        removeTatoeba(sharedPreferences);   //magi.436: Tatoeba removed; its old files and download state go once
        removeOldDownload(sharedPreferences, "parakeetNeV1Removed", "Parakeet_ne_v1.zip");
        removeOldDownload(sharedPreferences, "parakeetJaV4Removed", "Parakeet_ja_v4.zip");
        removeOldDownload(sharedPreferences, "vietAsrV1Removed", "VietASR_encoder.int8.onnx");   //only its download state: the files in files/VietASR/ stay (setting vietAsrV2)
        removeOldDownload(sharedPreferences, "vietAsrV2Removed", "VietASR_v2.zip");   //likewise: files/VietASR_v2/VietASR/ stays (setting vietAsrV3)
        removeOldDownload(sharedPreferences, "vietAsrV3Removed", "VietASR_v3.zip");   //likewise: files/VietASR_v3/VietASR/ stays (setting vietAsrV3)
        //the word dictionaries (each language <-> English, no Nepali) and Mozilla's Bergamot models (English <->
        //Japanese / Vietnamese) cannot translate into Nepali: not used (user decision 2026-12-02)
        useTranslationDictionaries = false;
        useMozillaForVoiceTranslation = false;
        //default (until the user sets it): memory first on phones with 8 GB or less (totalMem of an 8 GB phone reads about
        //7,400-7,700 MB, so 7000 left them on the faster, larger encoder while PLaMo 2B (1.8 GB) shares the memory)
        whisperReducedRam = sharedPreferences.getBoolean("whisperReducedRam", getTotalRamSize() <= 9000);
        translationMode = withoutMozilla(sharedPreferences.getInt("selectedTranslationModel", Translator.MADLAD_CACHE));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            REQUIRED_PERMISSIONS_NOTIFICATIONS = new String[]{
                    Manifest.permission.POST_NOTIFICATIONS
            };
        }else{
            REQUIRED_PERMISSIONS_NOTIFICATIONS = new String[0];
        }
    }

    //magi.436: Tatoeba (the 625 MB exact-sentence lookup) was removed (owner decision). Once per install: its preference,
    //any saved download state of Tatoeba.zip, the zip (and its staging / rollback copies) and the folder it was unpacked
    //into (files/Translation/Tatoeba/) are deleted. Nothing else is touched; safe when none of it exists.
    private void removeTatoeba(SharedPreferences sp) {
        if (sp.getBoolean("tatoebaRemoved", false)) return;
        sp.edit().remove("useTatoeba").putBoolean("tatoebaRemoved", true).apply();
        forgetDownload(sp, "Tatoeba.zip");
        final java.io.File translation = new java.io.File(getFilesDir(), "Translation");
        new Thread(() -> {
            long[] n = new long[2];   //files, bytes
            String zip = "Tatoeba.zip";
            for (java.io.File f : new java.io.File[]{new java.io.File(translation, zip),
                    new java.io.File(new java.io.File(translation, nie.translator.rtranslator.downloader.ModelStore.PREVIOUS_DIR), zip),
                    new java.io.File(new java.io.File(translation, nie.translator.rtranslator.downloader.ModelStore.STAGING_DIR), zip),
                    new java.io.File(new java.io.File(translation, nie.translator.rtranslator.downloader.ModelStore.STAGING_DIR), zip + ".temp"),
                    new java.io.File(translation, "Tatoeba")}) {
                deleteCounting(f, n);
            }
            android.util.Log.i("app", "tatoeba: removed " + n[0] + " files, freed " + (n[1] / (1024 * 1024)) + " MB");
        }, "tatoeba-removal").start();
    }

    //A speech model whose next version has another file name, once per install (doneKey): the saved download state of the old
    //file and what an unfinished download left are deleted, or the old file would still be fetched. The unpacked model
    //(files/Parakeet_ne/, files/Parakeet_ja/) stays: it is used until the next version is unpacked over it.
    private void removeOldDownload(SharedPreferences sp, String doneKey, final String zip) {
        if (sp.getBoolean(doneKey, false)) return;
        sp.edit().putBoolean(doneKey, true).apply();
        forgetDownload(sp, zip);
        new Thread(() -> android.util.Log.i("app", zip + ": freed " + (nie.translator.rtranslator.downloader.ModelStore.deleteAll(getFilesDir().getAbsolutePath(), zip) / (1024 * 1024)) + " MB"), "old-model-removal").start();
    }

    /** the saved download state without the downloads that hold the file {@code name} */
    private static void forgetDownload(SharedPreferences sp, String name) {
        String json = sp.getString("downloadsStatus", "");
        if (json != null && !json.isEmpty()) {
            try {
                com.google.gson.JsonArray groups = com.google.gson.JsonParser.parseString(json).getAsJsonArray();
                com.google.gson.JsonArray kept = new com.google.gson.JsonArray();
                for (com.google.gson.JsonElement g : groups) {
                    boolean gone = false;
                    if (g.isJsonObject() && g.getAsJsonObject().has("downloadsInfo") && g.getAsJsonObject().get("downloadsInfo").isJsonArray()) {
                        for (com.google.gson.JsonElement d : g.getAsJsonObject().getAsJsonArray("downloadsInfo")) {
                            if (d.isJsonObject() && d.getAsJsonObject().has("name")
                                    && name.equals(d.getAsJsonObject().get("name").getAsString())) gone = true;
                        }
                    }
                    if (!gone) kept.add(g);
                }
                if (kept.size() != groups.size()) sp.edit().putString("downloadsStatus", kept.toString()).apply();
            } catch (RuntimeException e) {
                android.util.Log.w("app", name + ": download status unreadable: " + e.getClass().getSimpleName());
            }
        }
    }

    private static void deleteCounting(java.io.File f, long[] n) {
        if (f.isDirectory() && !java.nio.file.Files.isSymbolicLink(f.toPath())) {
            java.io.File[] children = f.listFiles();
            if (children != null) for (java.io.File c : children) deleteCounting(c, n);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } else if (f.exists() || java.nio.file.Files.isSymbolicLink(f.toPath())) {
            long size = f.isFile() ? f.length() : 0;
            if (f.delete()) { n[0]++; n[1] += size; }
        }
    }

    //initialize / delete are synchronized: two callers at once each saw null and both built one, and the first was never freed
    public synchronized void initializeTranslator(Translator.GeneralListener initListener){
        if(translator == null) {
            translator = new Translator(this, getTranslationMode(), isUseMozillaForVoiceTranslation(), isUseTranslationDictionaries(), initListener);
        }else{
            initListener.onSuccess();
        }
    }

    public synchronized void initializeSpeechRecognizer(NeuralNetworkApi.InitListener initListener){
        if(speechRecognizer == null) {
            vad = Vad.builder()
                    .setContext(this)
                    .setSampleRate(SampleRate.SAMPLE_RATE_16K)
                    .setFrameSize(FrameSize.FRAME_SIZE_512)
                    .setMode(Mode.NORMAL)
                    .setSilenceDurationMs(300)
                    .setSpeechDurationMs(50)
                    .build();
            try {
                speechRecognizer = new Recognizer(this, true, initListener);
            } catch (RuntimeException e) {
                //magi.212: the VAD made just above was left open when the recognizer could not be made
                VadSilero v = vad;
                vad = null;
                if (v != null) { try { v.close(); } catch (Exception ignored) {} }
                throw e;
            }
        }else{
            initListener.onInitializationFinished();
        }
    }

    public VadSilero getVad() {
        return vad;
    }

    public boolean areModelsLoaded() {
        return modelsLoaded;
    }

    public void setModelsLoaded(boolean areModelsLoaded) {
        this.modelsLoaded = areModelsLoaded;
    }

    public void getLanguagesAndCheckTTS(final boolean recycleResult, boolean ignoreTTSError, final GetLocalesListListener responseListener) {
        if (recycleResult && !languages.isEmpty()) {
            responseListener.onSuccess(languages);
        } else {
            TTS.getSupportedLanguages(this, new TTS.SupportedLanguagesListener() {    //we load TTS languages to catch eventual TTS errors
                @Override
                public void onLanguagesListAvailable(ArrayList<CustomLocale> ttsLanguages) {
                    responseListener.onSuccess(getLanguages(RTranslatorMode.TEXT_TRANSLATION_MODE, recycleResult));
                }

                @Override
                public void onError(int reason) {
                    if (ignoreTTSError) {
                        //SPEC 12: missing/broken TTS must never hide languages; translation and display still work
                        responseListener.onSuccess(getLanguages(RTranslatorMode.TEXT_TRANSLATION_MODE, recycleResult));
                    } else {
                        responseListener.onFailure(new int[]{reason}, 0);
                    }
                }
            });
        }
    }

    /**
     * SPEC 12: shows once (per install) a non-blocking notice when the output language is Nepali
     * and this device has no Nepali TTS voice. Translation is still shown; it is simply not spoken.
     */
    public void notifyTtsUnavailableOnce(@Nullable CustomLocale outputLanguage, @Nullable ArrayList<CustomLocale> ttsLanguages) {
        if (!nie.translator.rtranslator.tools.TTS.enabled(this)) return;   //magi.285: reading aloud is off, nothing to tell
        if (outputLanguage == null || !"ne".equals(outputLanguage.getLanguage())) return;
        if (ttsLanguages != null && CustomLocale.containsLanguage(ttsLanguages, outputLanguage)) return;
        final SharedPreferences sharedPreferences = getSharedPreferences("default", Context.MODE_PRIVATE);
        if (sharedPreferences.getBoolean("neTtsUnavailableNoticeShown", false)) return;
        sharedPreferences.edit().putBoolean("neTtsUnavailableNoticeShown", true).apply();
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                android.widget.Toast.makeText(Global.this, R.string.toast_ne_tts_unavailable, android.widget.Toast.LENGTH_LONG).show();
            }
        });
    }

    public ArrayList<CustomLocale> getLanguages(RTranslatorMode rtranslatorMode, final boolean recycleResult) {
        ArrayList<CustomLocale> translatorLanguages = getTranslatorLanguages(rtranslatorMode, recycleResult);
        //the Whisper language XML is read only when a language is not a focus one: the translator list is ja/ne/vi
        //only, so it was parsed on every call and never changed the result
        ArrayList<CustomLocale> speechRecognizerLanguages = null;
        //we return only the languages compatible with the speech recognizer and the translator (without loading TTS languages)
        final ArrayList<CustomLocale> compatibleLanguages = new ArrayList<>();
        for (CustomLocale translatorLanguage : translatorLanguages) {
            //SPEC 12: the focus languages (ja/ne/vi) are always kept, independent of ASR/TTS quality filters
            boolean focus = java.util.Arrays.asList(Translator.FOCUS_LANGUAGES).contains(translatorLanguage.getLanguage());
            if (!focus && speechRecognizerLanguages == null) speechRecognizerLanguages = Recognizer.getSupportedLanguages(Global.this);
            if (focus || CustomLocale.containsLanguage(speechRecognizerLanguages, translatorLanguage)) {
                compatibleLanguages.add(translatorLanguage);
            }
        }
        languages = compatibleLanguages;
        return compatibleLanguages;
    }

    public ArrayList<CustomLocale> getTranslatorLanguages(RTranslatorMode rtranslatorMode, final boolean recycleResult) {
        //MagiTranslator: the language pair decides the model inside Translator, so the list is always ja/ne/vi
        ArrayList<CustomLocale> focus = new ArrayList<>();
        for (String code : Translator.FOCUS_LANGUAGES) focus.add(CustomLocale.getInstance(code));
        if (translatorLanguages.isEmpty()) translatorLanguages = focus;
        if (true) return focus;
        if (recycleResult) {
            if(isUseMozillaForVoiceTranslation() && (rtranslatorMode == RTranslatorMode.CONVERSATION_MODE || rtranslatorMode == RTranslatorMode.WALKIE_TALKIE_MODE)) {
                return getMozillaLanguages(true);
            }else{
                if(!translatorLanguages.isEmpty()) return translatorLanguages;
            }
        }

        // recycleResult is false
        SharedPreferences sharedPreferences = getSharedPreferences("default", Context.MODE_PRIVATE);
        int mode;
        if(translator != null){
            mode = translator.getMode();
        }else{
            mode = withoutMozilla(sharedPreferences.getInt("selectedTranslationModel", Translator.MADLAD_CACHE));
        }
        boolean qualityLow = sharedPreferences.getBoolean("languagesNNQualityLow", false);
        ArrayList<CustomLocale> languages = Translator.getSupportedLanguages(Global.this, qualityLow, mode);  //in the case of mozilla, this method will return all the supported languages, not only the installed ones, so for mozilla we will use the getMozillaLanguages method
        ArrayList<CustomLocale> mozillaLanguages = getMozillaLanguages(false);
        if(mode == Translator.MOZILLA) {
            translatorLanguages = mozillaLanguages;
            return mozillaLanguages;
        }else{
            translatorLanguages = languages;
            if(isUseMozillaForVoiceTranslation() && (rtranslatorMode == RTranslatorMode.CONVERSATION_MODE || rtranslatorMode == RTranslatorMode.WALKIE_TALKIE_MODE)) {
                return mozillaLanguages;
            }else{
                return languages;
            }
        }
    }

    /**
     * getMozillaLanguages
     * @param recycleResult decides if recycle the result or not
     * @return the list of installed Mozilla languages
     */
    private ArrayList<CustomLocale> getMozillaLanguages(final boolean recycleResult){
        if (recycleResult && !mozillaInstalledLanguages.isEmpty()) {
            return mozillaInstalledLanguages;
        } else {
            ArrayList<DownloadGroupInfo> downloads = DownloadManager.getSavedDownloadStatus(this);
            ArrayList<MozillaLanguageDownloadInfo> mozillaLanguageDownloadInfos = getMozillaLanguagesDownloadInfo(recycleResult);
            ArrayList<CustomLocale> mozillaInstalledLanguages = new ArrayList<>();
            for (Global.MozillaLanguageDownloadInfo langDownloadInfo : mozillaLanguageDownloadInfos) {
                int index = downloads.indexOf(langDownloadInfo.downloadGroupInfo);
                if (index != -1 && downloads.get(index).isAllDownloadCompleted()) {
                    mozillaInstalledLanguages.add(langDownloadInfo.lang);
                }
            }
            mozillaInstalledLanguages.add(new CustomLocale("en"));  //English is always present, but it isn't present in the getMozillaLanguagesDownloadInfo list, so we add it manually
            this.mozillaInstalledLanguages = mozillaInstalledLanguages;
            return mozillaInstalledLanguages;
        }
    }

    /**
     * getMozillaLanguages
     * @param recycleResult decides if recycle the result or not
     * @return the list of all supported Mozilla languages (installed and not) with also the size of each language model
     */
    public ArrayList<Translator.MozillaLanguageInfo> getMozillaLanguagesInfo(final boolean recycleResult) {
        if (recycleResult && !mozillaLanguages.isEmpty()) {
            return mozillaLanguages;
        } else {
            ArrayList<Translator.MozillaLanguageInfo> languages = Translator.getMozillaLanguagesInfo(this);
            mozillaLanguages = languages;
            return languages;
        }
    }

    public void getTTSLanguages(final boolean recycleResult, final GetLocalesListListener responseListener){
        if(recycleResult && !ttsLanguages.isEmpty()){
            responseListener.onSuccess(ttsLanguages);
        }else{
            TTS.getSupportedLanguages(this, new TTS.SupportedLanguagesListener() {    //we load TTS languages to catch eventual TTS errors
                @Override
                public void onLanguagesListAvailable(ArrayList<CustomLocale> ttsLanguages) {
                    Global.this.ttsLanguages = ttsLanguages;
                    responseListener.onSuccess(ttsLanguages);
                }

                @Override
                public void onError(int reason) {
                    //forget the last good list: it described a TTS engine that does not answer now
                    Global.this.ttsLanguages = new ArrayList<>();
                    responseListener.onSuccess(Global.this.ttsLanguages);
                }
            });
        }
    }


    public ArrayList<MozillaLanguageDownloadInfo> getMozillaLanguagesDownloadInfo(final boolean recycleResult){
        String downloadFolder = getFilesDir().getAbsolutePath()+"/Translation/Mozilla/";
        ArrayList<MozillaLanguageDownloadInfo> languageDownloadInfos = new ArrayList<>();
        //Mozilla's models (English <-> Japanese / Vietnamese) cannot translate into Nepali: none offered any more
        if (languageDownloadInfos.isEmpty()) return languageDownloadInfos;
        for(Translator.MozillaLanguageInfo langInfo : getMozillaLanguagesInfo(recycleResult)){
            //MagiTranslator: only the focus languages are mirrored in our own release (ModelSources)
            if (!java.util.Arrays.asList(Translator.FOCUS_LANGUAGES).contains(langInfo.lang.getLanguage())) continue;
            String fileName = "Mozilla_"+langInfo.lang.getLanguage()+".zip";
            languageDownloadInfos.add(new MozillaLanguageDownloadInfo(
                    langInfo.lang,
                    new DownloadGroupInfo(new DownloadInfo[]{new DownloadInfo(fileName, nie.translator.rtranslator.downloader.ModelSources.url(fileName), downloadFolder, langInfo.sizeKb, false, true)})
            ));
        }
        return languageDownloadInfos;
    }

    public static class MozillaLanguageDownloadInfo {
        public CustomLocale lang;
        public DownloadGroupInfo downloadGroupInfo;

        public MozillaLanguageDownloadInfo(CustomLocale lang, DownloadGroupInfo downloadGroupInfo) {
            this.lang = lang;
            this.downloadGroupInfo = downloadGroupInfo;
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if(obj instanceof CustomLocale){
                return lang.equals(obj);
            }
            return super.equals(obj);
        }
    }

    public DownloadGroupInfo getHyMtDownloadInfo(){
        String downloadFolder = getFilesDir().getAbsolutePath();
        return new DownloadGroupInfo(new DownloadInfo[]{
                new DownloadInfo(
                        "HY-MT.zip",
                        nie.translator.rtranslator.downloader.ModelSources.url("HY-MT.zip"),
                        downloadFolder + "/Translation/",
                        1790000,
                        true,
                        true)
        });
    }

    public DownloadGroupInfo getMadladDownloadInfo(){
        String downloadFolder = getFilesDir().getAbsolutePath();
        return new DownloadGroupInfo(new DownloadInfo[]{
                new DownloadInfo(
                        "Madlad.zip",
                        nie.translator.rtranslator.downloader.ModelSources.url("Madlad.zip"),
                        downloadFolder + "/Translation/",
                        1380000,
                        true,
                        true)

        });
    }

    /** Nepali fine-tuned Whisper: Whisper_ne_v3.zip (devrahulbanjara/whisper-small-nepali, any-length encoder, marker file any_length) unpacks to files/Whisper_ne/, which Recognizer.ensureNeModel loads. */
    public DownloadGroupInfo getWhisperNeDownloadInfo(){
        return new DownloadGroupInfo(new DownloadInfo[]{
                new DownloadInfo(
                        "Whisper_ne_v3.zip",
                        nie.translator.rtranslator.downloader.ModelSources.url("Whisper_ne_v3.zip"),
                        getFilesDir().getAbsolutePath() + "/",
                        205571,
                        true,
                        true)
        });
    }

    /** magi.240: Japanese speech recognition by Parakeet (DeNA parakeet-tdt_ctc-0.6b-ja-dialogue, CC BY 4.0): Parakeet_ja_v5.zip
     *  unpacks to files/Parakeet_ja/, which Recognizer uses for Japanese (setting parakeetJa) */
    public DownloadGroupInfo getParakeetJaDownloadInfo(){
        return new DownloadGroupInfo(new DownloadInfo[]{
                new DownloadInfo(
                        "Parakeet_ja_v5.zip",
                        nie.translator.rtranslator.downloader.ModelSources.directUrl("Parakeet_ja_v5.zip"),
                        getFilesDir().getAbsolutePath() + "/",
                        463233,   //v5 = v4 trained further on words of care work; unpacks over v4, which is used until then
                        true,
                        true)
        });
    }

    /** Nepali speech recognition by a model of Parakeet's file form (AI4Bharat IndicConformer-120M, MIT, trained further):
     *  unpacks to files/Parakeet_ne/, which Recognizer uses for Nepali (setting parakeetNe) */
    public DownloadGroupInfo getParakeetNeDownloadInfo(){
        return new DownloadGroupInfo(new DownloadInfo[]{
                new DownloadInfo(
                        "Parakeet_ne_v2.zip",
                        nie.translator.rtranslator.downloader.ModelSources.directUrl("Parakeet_ne_v2.zip"),
                        getFilesDir().getAbsolutePath() + "/",
                        149530,   //v2 (more everyday talk and numbers in its training) unpacks over v1, which is used until then
                        true,
                        true)
        });
    }

    /** Vietnamese speech recognition by VietASR (Apache-2.0, trained further): VietASR_v4.zip unpacks to
     *  files/VietASR_v4/VietASR/, beside v3 and v2 (files/VietASR_v3/VietASR/, files/VietASR_v2/VietASR/) and the publisher's model in files/VietASR/
     *  (VietAsr.dir tells which one is used) */
    public DownloadGroupInfo getVietAsrDownloadInfo(){
        return new DownloadGroupInfo(new DownloadInfo[]{
                new DownloadInfo(
                        "VietASR_v4.zip",
                        nie.translator.rtranslator.downloader.ModelSources.directUrl("VietASR_v4.zip"),
                        getFilesDir().getAbsolutePath() + "/" + nie.translator.rtranslator.voice_translation.neural_networks.voice.VietAsrFiles.V4_ROOT + "/",
                        54936,
                        true,
                        true)
        });
    }

    /** the voice comparison that tells where another person begins to speak (CAM++, Apache-2.0), used by SpeakerSplit
     *  (setting speakerSplit) */
    public DownloadGroupInfo getSpeakerDownloadInfo(){
        String name = nie.translator.rtranslator.voice_translation.neural_networks.voice.SpeakerSplit.FILE;
        return new DownloadGroupInfo(new DownloadInfo[]{
                new DownloadInfo(name, nie.translator.rtranslator.downloader.ModelSources.directUrl(name),
                        getFilesDir().getAbsolutePath() + "/" + nie.translator.rtranslator.voice_translation.neural_networks.voice.SpeakerSplit.DIR + "/",
                        27618, true, false)
        });
    }

    /** PLaMo 3 Translate (GGUF), downloaded from the publisher (never mirrored, see ModelSources.directUrl). */
    public DownloadGroupInfo getPlamoDownloadInfo(nie.translator.rtranslator.plamo.PlamoModels.Variant variant){
        return new DownloadGroupInfo(new DownloadInfo[]{
                new DownloadInfo(
                        variant.fileName,
                        nie.translator.rtranslator.downloader.ModelSources.directUrl(variant.fileName),
                        nie.translator.rtranslator.plamo.PlamoModels.dir(getFilesDir()).getAbsolutePath() + "/",
                        variant.sizeBytes / 1024,
                        true,
                        false)
        });
    }

    public DownloadGroupInfo getNllbDownloadInfo(){
        String downloadFolder = getFilesDir().getAbsolutePath();
        return new DownloadGroupInfo(new DownloadInfo[]{
                new DownloadInfo(
                        "NLLB_cache_initializer.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("NLLB_cache_initializer.onnx"),
                        downloadFolder,
                        24000,
                        true,
                        false
                ),
                new DownloadInfo(
                        "NLLB_decoder.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("NLLB_decoder.onnx"),
                        downloadFolder,
                        171000,
                        true,
                        false
                ),
                new DownloadInfo(
                        "NLLB_embed_and_lm_head.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("NLLB_embed_and_lm_head.onnx"),
                        downloadFolder,
                        500000,
                        true,
                        false
                ),
                new DownloadInfo(
                        "NLLB_encoder.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("NLLB_encoder.onnx"),
                        downloadFolder,
                        254000,
                        true,
                        false
                ),
        });
    }

    public DownloadGroupInfo getInitialDownloadInfo(){
        String downloadFolder = getFilesDir().getAbsolutePath();
        return new DownloadGroupInfo(new DownloadInfo[]{
                /*new DownloadInfo(
                        "NLLB_cache_initializer.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("NLLB_cache_initializer.onnx"),
                        downloadFolder,
                        24000,
                        true,
                        false
                ),
                new DownloadInfo(
                        "NLLB_decoder.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("NLLB_decoder.onnx"),
                        downloadFolder,
                        171000,
                        true,
                        false
                ),
                new DownloadInfo(
                        "NLLB_embed_and_lm_head.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("NLLB_embed_and_lm_head.onnx"),
                        downloadFolder,
                        500000,
                        true,
                        false
                ),
                new DownloadInfo(
                        "NLLB_encoder.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("NLLB_encoder.onnx"),
                        downloadFolder,
                        254000,
                        true,
                        false
                ),*/
                new DownloadInfo(
                        "Whisper_cache_initializer.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("Whisper_cache_initializer.onnx"),
                        downloadFolder,
                        14000,
                        true,
                        false
                ),
                new DownloadInfo(
                        "Whisper_cache_initializer_batch.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("Whisper_cache_initializer_batch.onnx"),
                        downloadFolder,
                        14000,
                        true,
                        false
                ),
                new DownloadInfo(
                        "Whisper_decoder.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("Whisper_decoder.onnx"),
                        downloadFolder,
                        173000,
                        true,
                        false
                ),
                new DownloadInfo(
                        "Whisper_detokenizer.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("Whisper_detokenizer.onnx"),
                        downloadFolder,
                        461,
                        true,
                        false
                ),
                new DownloadInfo(
                        "Whisper_encoder.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("Whisper_encoder.onnx"),
                        downloadFolder,
                        88000,
                        true,
                        false
                ),
                new DownloadInfo(
                        "Whisper_initializer.onnx",
                        nie.translator.rtranslator.downloader.ModelSources.url("Whisper_initializer.onnx"),
                        downloadFolder,
                        69,
                        true,
                        false
                ),
                //no TranslationDictionaries.zip (108 MB): word dictionaries to and from English, none for Nepali
        });
    }


    @Nullable
    public Translator getTranslator() {
        return translator;
    }

    public synchronized void deleteTranslator(){
        Translator t = translator;
        translator = null;
        if (t != null) t.destroy();   //free its sessions and PLaMo, not only the reference (as deleteSpeechRecognizer does)
    }

    @Nullable
    public Recognizer getSpeechRecognizer() {
        return speechRecognizer;
    }

    public synchronized void deleteSpeechRecognizer(){
        //magi.212: the reference cleared first (as deleteTranslator), and a failing destroy does not keep the VAD
        Recognizer r = speechRecognizer;
        speechRecognizer = null;
        if (r != null) { try { r.destroy(); } catch (RuntimeException e) { android.util.Log.w("global", "recognizer destroy: " + e); } }   //free its ONNX sessions and thread, not only the reference
        //the VAD is made together with the recognizer (initializeSpeechRecognizer): freed with it, so a new one does not
        //leave the old ONNX session behind
        VadSilero v = vad;
        vad = null;
        if (v != null) { try { v.close(); } catch (Exception e) { android.util.Log.w("global", "vad close: " + e); } }
    }

    /** magi.178: an activity of the app is started (AppForeground); the lifecycle observer here was never registered */
    public boolean isForeground() {
        return nie.translator.rtranslator.tools.AppForeground.isForeground();
    }

    @Nullable
    public AccessActivity getRunningAccessActivity() {
        return accessActivity;
    }

    public void setAccessActivity(@Nullable AccessActivity accessActivity) {
        this.accessActivity = accessActivity;
    }

    public interface GetLocalesListListener {
        void onSuccess(ArrayList<CustomLocale> result);

        void onFailure(int[] reasons, long value);
    }

    public CustomLocale getLanguage(final boolean recycleResult) {
        ArrayList<CustomLocale> languages = getLanguages(RTranslatorMode.CONVERSATION_MODE, true);
        CustomLocale predefinedLanguage = CustomLocale.getInstance("ja");  //MagiTranslator: Japanese first
        CustomLocale language = null;
        if (recycleResult && Global.this.language != null) {
            language = Global.this.language;
        } else {
            SharedPreferences sharedPreferences = Global.this.getSharedPreferences("default", Context.MODE_PRIVATE);
            String code = sharedPreferences.getString("language", predefinedLanguage.getCode());
            if (code != null) {
                language = CustomLocale.getInstance(code);
            }
        }

        int index = CustomLocale.search(languages, language);
        if (index != -1) {
            language = languages.get(index);
        } else {
            int index2 = CustomLocale.search(languages, predefinedLanguage);
            if (index2 != -1) {
                language = predefinedLanguage;
            } else {
                language = new CustomLocale("en");
            }
        }

        Global.this.language = language;
        return language;
    }

    public CustomLocale getFirstLanguage(final boolean recycleResult) {
        final ArrayList<CustomLocale> languages = getLanguages(RTranslatorMode.WALKIE_TALKIE_MODE, true);
        CustomLocale predefinedLanguage = getLanguage(true);
        CustomLocale language = null;
        if (recycleResult && Global.this.firstLanguage != null) {
            language = Global.this.firstLanguage;
        } else {
            SharedPreferences sharedPreferences = Global.this.getSharedPreferences("default", Context.MODE_PRIVATE);
            String code = sharedPreferences.getString("firstLanguage", predefinedLanguage.getCode());
            if (code != null) {
                language = CustomLocale.getInstance(code);
            }
        }

        int index = CustomLocale.search(languages, language);
        if (index != -1) {
            language = languages.get(index);
        } else {
            int index2 = CustomLocale.search(languages, predefinedLanguage);
            if (index2 != -1) {
                language = predefinedLanguage;
            } else if(!languages.isEmpty()) {
                language = languages.get(0);  //we pick the first language of the list
            } else {
                language = new CustomLocale("en");
            }
        }

        Global.this.firstLanguage = language;
        return language;
    }

    public CustomLocale getSecondLanguage(final boolean recycleResult) {
        ArrayList<CustomLocale> languages = getLanguages(RTranslatorMode.WALKIE_TALKIE_MODE, true);
        CustomLocale predefinedLanguage = CustomLocale.getDefault();
        CustomLocale language = null;
        if (recycleResult && Global.this.secondLanguage != null) {
            language = Global.this.secondLanguage;
        } else {
            SharedPreferences sharedPreferences = Global.this.getSharedPreferences("default", Context.MODE_PRIVATE);
            String code = sharedPreferences.getString("secondLanguage", null);
            if (code != null) {
                language = CustomLocale.getInstance(code);
            }
        }

        int index = CustomLocale.search(languages, language);
        if (index != -1) {
            language = languages.get(index);
        } else {
            language = defaultSecondLanguage(languages, getFirstLanguage(true));
        }

        Global.this.secondLanguage = language;
        return language;
    }

    /**
     * MagiTranslator: default partner language is Nepali, then Vietnamese, then Japanese, never the same as
     * the first language (a Nepali-speaking user with first language ne used to get the pair ne -> ne).
     */
    private CustomLocale defaultSecondLanguage(ArrayList<CustomLocale> languages, @Nullable CustomLocale first) {
        for (String code : new String[]{"ne", "vi", "ja"}) {
            if (first != null && code.equals(first.getCode())) continue;
            CustomLocale c = CustomLocale.getInstance(code);
            int i = CustomLocale.search(languages, c);
            if (i != -1) return languages.get(i);
        }
        for (CustomLocale l : languages) if (first == null || !l.getCode().equals(first.getCode())) return l;
        return languages.isEmpty() ? new CustomLocale("en") : languages.get(0);
    }

    public CustomLocale getFirstTextLanguage(final boolean recycleResult) {
        final ArrayList<CustomLocale> languages = getTranslatorLanguages(RTranslatorMode.TEXT_TRANSLATION_MODE, true);
        CustomLocale predefinedLanguage = getLanguage(true);
        CustomLocale language = null;
        if (recycleResult && Global.this.firstTextLanguage != null) {
            language = Global.this.firstTextLanguage;
        } else {
            SharedPreferences sharedPreferences = Global.this.getSharedPreferences("default", Context.MODE_PRIVATE);
            String code = sharedPreferences.getString("firstTextLanguage", predefinedLanguage.getCode());
            if (code != null) {
                language = CustomLocale.getInstance(code);
            }
        }

        int index = CustomLocale.search(languages, language);
        if (index != -1) {
            language = languages.get(index);
        } else {
            int index2 = CustomLocale.search(languages, predefinedLanguage);
            if (index2 != -1) {
                language = predefinedLanguage;
            } else if(!languages.isEmpty()) {
                language = languages.get(0);  //we pick the first language of the list
            } else {
                language = new CustomLocale("en");
            }
        }

        Global.this.firstTextLanguage = language;
        return language;
    }

    public CustomLocale getSecondTextLanguage(final boolean recycleResult) {
        ArrayList<CustomLocale> languages = getTranslatorLanguages(RTranslatorMode.TEXT_TRANSLATION_MODE, true);
        CustomLocale language = null;
        if (recycleResult && Global.this.secondTextLanguage != null) {
            language = Global.this.secondTextLanguage;
        } else {
            SharedPreferences sharedPreferences = Global.this.getSharedPreferences("default", Context.MODE_PRIVATE);
            String code = sharedPreferences.getString("secondTextLanguage", null);
            if (code != null) {
                language = CustomLocale.getInstance(code);
            }
        }

        int index = CustomLocale.search(languages, language);
        if (index != -1) {
            language = languages.get(index);
        } else {
            language = defaultSecondLanguage(languages, getFirstTextLanguage(true));
        }

        Global.this.secondTextLanguage = language;
        return language;
    }

    public interface GetLocaleListener {
        void onSuccess(CustomLocale result);

        void onFailure(int[] reasons, long value);
    }

    public interface GetTwoLocaleListener {
        void onSuccess(CustomLocale language1, CustomLocale language2);

        void onFailure(int[] reasons, long value);
    }

    public void setLanguage(CustomLocale language) {
        this.language = language;
        SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putString("language", language.getCode());
        editor.apply();
        if (translator != null) {
            translator.resetConversationMemory();   //new language pair: drop jane term memory
        }
    }

    public void setFirstLanguage(CustomLocale language, @Nullable Translator.GeneralListener listener) {
        this.firstLanguage = language;
        SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putString("firstLanguage", language.getCode());
        editor.apply();
        if (translator != null) {
            translator.resetConversationMemory();   //new language pair: drop jane term memory
        }
        loadLanguagesResources(language, getSecondLanguage(true), RTranslatorMode.WALKIE_TALKIE_MODE, listener);
    }

    public void setSecondLanguage(CustomLocale language, @Nullable Translator.GeneralListener listener) {
        this.secondLanguage = language;
        SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putString("secondLanguage", language.getCode());
        editor.apply();
        if (translator != null) {
            translator.resetConversationMemory();   //new language pair: drop jane term memory
        }
        loadLanguagesResources(getFirstLanguage(true), language, RTranslatorMode.WALKIE_TALKIE_MODE, listener);
    }

    public void setFirstTextLanguage(CustomLocale language, @Nullable Translator.GeneralListener listener) {
        this.firstTextLanguage = language;
        SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putString("firstTextLanguage", language.getCode());
        editor.apply();
        if (translator != null) {
            translator.resetConversationMemory();   //new language pair: drop jane term memory
        }
        loadLanguagesResources(language, getSecondTextLanguage(true), RTranslatorMode.TEXT_TRANSLATION_MODE, listener);
    }

    public void setSecondTextLanguage(CustomLocale language, @Nullable Translator.GeneralListener listener) {
        this.secondTextLanguage = language;
        CustomLocale firstLanguage = getFirstTextLanguage(true);
        SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putString("secondTextLanguage", language.getCode());
        editor.apply();
        if (translator != null) {
            translator.resetConversationMemory();   //new language pair: drop jane term memory
        }
        loadLanguagesResources(getFirstTextLanguage(true), language, RTranslatorMode.TEXT_TRANSLATION_MODE, listener);
    }

    /** magi.418: the conversation's ⇄ (WalkieTalkieFragment): the pair swapped, stored and loaded once */
    public void switchLanguages(@Nullable Translator.GeneralListener listener) {
        CustomLocale firstLanguage = getFirstLanguage(true);
        CustomLocale secondLanguage = getSecondLanguage(true);
        this.firstLanguage = secondLanguage;
        this.secondLanguage = firstLanguage;
        SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putString("firstLanguage", this.firstLanguage.getCode());
        editor.putString("secondLanguage", this.secondLanguage.getCode());
        editor.apply();
        if (translator != null) {
            translator.resetConversationMemory();   //new language pair: drop jane term memory
        }
        loadLanguagesResources(secondLanguage, firstLanguage, RTranslatorMode.WALKIE_TALKIE_MODE, listener);
    }

    public void switchTextLanguages(@Nullable Translator.GeneralListener listener) {
        CustomLocale firstLanguage = getFirstTextLanguage(true);
        CustomLocale secondLanguage = getSecondTextLanguage(true);
        this.firstTextLanguage = secondLanguage;
        this.secondTextLanguage = firstLanguage;
        SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putString("firstTextLanguage", this.firstTextLanguage.getCode());
        editor.putString("secondTextLanguage", this.secondTextLanguage.getCode());
        editor.apply();
        loadLanguagesResources(secondLanguage, firstLanguage, RTranslatorMode.TEXT_TRANSLATION_MODE, listener);
    }


    public int getAmplitudeThreshold() {
        return amplitudeThreshold;
    }


    public int getMicSensitivity() {
        if (micSensitivity == -1) {
            final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
            micSensitivity = sharedPreferences.getInt("micSensibility", 50);
            setAmplitudeThreshold(micSensitivity);
        }
        return micSensitivity;
    }

    public void setMicSensitivity(int value) {
        micSensitivity = value;
        setAmplitudeThreshold(micSensitivity);
        final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putInt("micSensibility", value);
        editor.apply();
    }

    public int getSpeechTimeout() {
        if (speechTimeout == -1) {
            final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
            speechTimeout = sharedPreferences.getInt("speechTimeout", Recorder.DEFAULT_SPEECH_TIMEOUT_MILLIS);
        }
        return speechTimeout;
    }

    public void setSpeechTimeout(int value) {
        speechTimeout = value;
        final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putInt("speechTimeout", value);
        editor.apply();
    }

    public int getPrevVoiceDuration() {
        if (prevVoiceDuration == -1) {
            final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
            prevVoiceDuration = sharedPreferences.getInt("prevVoiceDuration", Recorder.DEFAULT_PREV_VOICE_DURATION);
        }
        return prevVoiceDuration;
    }

    public void setPrevVoiceDuration(int value) {
        prevVoiceDuration = value;
        final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putInt("prevVoiceDuration", value);
        editor.apply();
    }

    private void setAmplitudeThreshold(int micSensitivity) {
        float amplitudePercentage = 1f - (micSensitivity / 100f);
        if (amplitudePercentage < 0.5f) {
            amplitudeThreshold = Math.round(Recorder.MIN_AMPLITUDE_THRESHOLD + ((Recorder.DEFAULT_AMPLITUDE_THRESHOLD - Recorder.MIN_AMPLITUDE_THRESHOLD) * (amplitudePercentage * 2)));
        } else {
            amplitudeThreshold = Math.round(Recorder.DEFAULT_AMPLITUDE_THRESHOLD + ((Recorder.MAX_AMPLITUDE_THRESHOLD - Recorder.DEFAULT_AMPLITUDE_THRESHOLD) * ((amplitudePercentage - 0.5F) * 2)));
        }
    }

    public int getBeamSize() {
        if (beamSize == -1) {
            final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
            beamSize = sharedPreferences.getInt("beamSize", TranslationFragment.DEFAULT_BEAM_SIZE);
        }
        return beamSize;
    }

    public void setBeamSize(int value) {
        beamSize = value;
        final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putInt("beamSize", value);
        editor.apply();
    }

    public boolean isUseTranslationDictionaries(){
        return false;   //no Nepali in the word dictionaries: not used
    }

    public boolean isUseMozillaForVoiceTranslation() {
        return false;   //Bergamot has no Nepali: not used
    }

    public boolean isWhisperReducedRam() {
        return whisperReducedRam;
    }

    public void setWhisperReducedRam(boolean whisperReducedRam, @Nullable Translator.GeneralListener listener) {
        boolean changed = this.whisperReducedRam != whisperReducedRam;
        if(changed){
            this.whisperReducedRam = whisperReducedRam;
            final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
            SharedPreferences.Editor editor = sharedPreferences.edit();
            editor.putBoolean("whisperReducedRam", whisperReducedRam);
            editor.apply();
            // restart of encoder session with the new option
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        if(speechRecognizer != null) {
                            speechRecognizer.initializeEncoderSession();
                            speechRecognizer.releaseIdleNeModel();   //the Nepali encoder is reloaded with the new setting when next needed
                        }
                        mainHandler.post(() -> {
                            if(listener != null) listener.onSuccess();
                        });
                    } catch (Exception e) {
                        e.printStackTrace();
                        mainHandler.post(() -> {
                            if (listener != null) listener.onFailure(new int[]{ErrorCodes.ERROR}, 0);
                        });
                    }
                }
            }).start();
        }else{
            if(listener != null) listener.onSuccess();
        }
    }

    public int getTranslationMode() {
        return translationMode;
    }

    /**
     * Re-reads the translation resource settings into the fields read by the Translator. LoadingActivity calls it
     * after correcting the saved choice to installed models (e.g. HY-MT deleted -> Madlad): otherwise the Translator
     * was built with the value read at startup and tried to load the deleted model.
     */
    public void reloadResourcePreferences() {
        SharedPreferences sharedPreferences = getSharedPreferences("default", Context.MODE_PRIVATE);
        useTranslationDictionaries = false;   //not used: no Nepali (see onCreate)
        useMozillaForVoiceTranslation = false;
        translationMode = withoutMozilla(sharedPreferences.getInt("selectedTranslationModel", Translator.MADLAD_CACHE));
    }

    /** Mozilla (Bergamot, no Nepali) is no translation model any more: a stored choice of it becomes Madlad. */
    public static int withoutMozilla(int mode) {
        return mode == Translator.MOZILLA ? Translator.MADLAD_CACHE : mode;
    }

    public void setTranslationStatus(int translationMode, boolean useMozillaForVoiceTranslation, boolean useTranslationDicts, @NonNull Translator.GeneralListener listener) {
        //Mozilla and the word dictionaries cannot translate into Nepali: never turned on
        translationMode = withoutMozilla(translationMode);
        useMozillaForVoiceTranslation = false;
        useTranslationDicts = false;
        boolean changed = this.translationMode != translationMode
                || this.useMozillaForVoiceTranslation != useMozillaForVoiceTranslation
                || this.useTranslationDictionaries != useTranslationDicts;
        if(changed) {
            this.translationMode = translationMode;
            this.useMozillaForVoiceTranslation = useMozillaForVoiceTranslation;
            this.useTranslationDictionaries = useTranslationDicts;
            final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
            SharedPreferences.Editor editor = sharedPreferences.edit();
            editor.putInt("selectedTranslationModel", translationMode);
            editor.putBoolean("useMozillaForVoiceTranslation", useMozillaForVoiceTranslation);
            editor.putBoolean("useTranslationDictionaries", useTranslationDicts);
            editor.apply();
            // update of the translator status (if the translator is already initialized)
            if (translator != null) {
                translator.setTranslationStatus(translationMode, useMozillaForVoiceTranslation, useTranslationDicts, listener);
            }else{
                if (listener != null) listener.onSuccess();
            }
        }else{
            if (listener != null) listener.onSuccess();
        }
    }

    /**
     * This method will update the languages selected for all rtranslator modes (text, walkieTalkie, conversation),
     * usually it is called after a model change for some modes, because the selected languages could be not compatible anymore with the new model.
     * In that case, this method will select a compatible language for the selected model in that rtranslator mode.
     * This method will also update the lists of languages available to each rtranslator mode based on the new selected models.
     * But it won't update the resources associated with the new languages.
     */
    public void updateLanguages() {
        getLanguages(RTranslatorMode.TEXT_TRANSLATION_MODE, false);  //this will update the recognizer langs, the translator langs and also the mozilla langs (for all the RTranslator modes)
        getFirstTextLanguage(false);
        getSecondTextLanguage(false);
        getFirstLanguage(false);
        getSecondLanguage(false);
        getLanguage(false);
    }

    /**
     * This method does the same thing as updateLanguages() but it also updates the preferences and resources of the new languages.
     * @param listener
     */
    public void updateLanguagesAndResources(Translator.GeneralListener listener){
        getLanguages(RTranslatorMode.TEXT_TRANSLATION_MODE, false);  //this will update the recognizer langs, the translator langs and also the mozilla langs (for all the RTranslator modes)
        //every step goes on after a failure too (the languages themselves are already saved), and the caller always
        //gets one final answer: onFailure if any resource load failed, else onSuccess (it used to wait forever)
        final boolean[] failed = {false};
        final int[][] reasons = {null};
        setFirstTextLanguage(getFirstTextLanguage(false), chain(failed, reasons, () ->
            setSecondTextLanguage(getSecondTextLanguage(false), chain(failed, reasons, () ->
                setFirstLanguage(getFirstLanguage(false), chain(failed, reasons, () ->
                    setSecondLanguage(getSecondLanguage(false), chain(failed, reasons, () -> {
                        setLanguage(getLanguage(false));
                        if (listener == null) return;
                        if (failed[0]) {
                            final int[] r = reasons[0];
                            mainHandler.post(() -> listener.onFailure(r, 0));
                        } else {
                            mainHandler.post(listener::onSuccess);
                        }
                    }))))))));
    }

    /** A listener that runs {@code next} on success and on failure, remembering the first failure. */
    private static Translator.GeneralListener chain(final boolean[] failed, final int[][] reasons, final Runnable next) {
        return new Translator.GeneralListener() {
            @Override
            public void onSuccess() {
                next.run();
            }

            @Override
            public void onFailure(int[] r, long value) {
                if (!failed[0]) { failed[0] = true; reasons[0] = r; }
                next.run();
            }
        };
    }

    public abstract static class ResponseListener {
        public void onSuccess() {

        }

        public void onFailure(int[] reasons, long value) {
        }
    }

    public boolean isFirstStart() {
        final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean("firstStart", true);
    }

    public void setFirstStart(boolean firstStart) {
        final SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putBoolean("firstStart", firstStart);
        editor.apply();
    }


    private void createNotificationChannel(){
        String channelID = "service_background_notification";
        String channelName = getResources().getString(R.string.notification_channel_name);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel notificationChannel = new NotificationChannel(channelID, channelName, NotificationManager.IMPORTANCE_LOW);
            NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            notificationManager.createNotificationChannel(notificationChannel);
        }
    }

    /**
     * Returns the total RAM size of the device in MB
     */
    private int totalRamMb = -1;

    /** Total RAM in MB, read once (the settings screen asked seven times in a row, each logged). */
    public int getTotalRamSize(){
        if (totalRamMb > 0) return totalRamMb;
        ActivityManager actManager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memInfo = new ActivityManager.MemoryInfo();
        actManager.getMemoryInfo(memInfo);
        long totalMemory = memInfo.totalMem / 1000000L;
        android.util.Log.i("memory", "Total memory: " + totalMemory);
        totalRamMb = (int) totalMemory;
        return totalRamMb;
    }

    /**
     * Returns the available RAM size of the device in MB
     */
    public int getAvailableRamSize(){
        ActivityManager actManager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memInfo = new ActivityManager.MemoryInfo();
        actManager.getMemoryInfo(memInfo);
        long availableMemory = memInfo.availMem;
        android.util.Log.i("memory", "Total memory: " + availableMemory);
        return (int) (availableMemory / 1000000);
    }

    /**
     * Returns (in MB) the absolute maximum native RAM allocatable by forcing the OS
     * to kill all other killable processes.
     */
    public int getMaxAllocatableRAM() {
        ActivityManager activityManager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (activityManager == null) return 0;

        ActivityManager.MemoryInfo memoryInfo = new ActivityManager.MemoryInfo();
        activityManager.getMemoryInfo(memoryInfo);

        // Total physical RAM available to the OS (already excludes GPU-reserved RAM)
        long totalRam = memoryInfo.totalMem;

        // Android doesn't have an API that shows the max amount of RAM available for native allocations before a crash occurs,
        // so the best way (also hinted here https://developer.android.com/games/optimize/memory-allocation#conservative-memory-budgets)
        // is to use a percentage of the total RAM between 50% and 25% as a hard limit of native RAM usage for a single app.
        // magi.212 desk check: the formula below keeps 55% (total minus 45%), more than that advice; kept as it is
        // (the model choices and the RAM warnings were tuned on it), only this note corrected
        double maxPercentage = 0.45;

        // The absolute theoretical maximum you can allocate before the OS targets YOU
        long maxAllocatable = (long) (totalRam - (totalRam*maxPercentage)) / 1000000L;

        // Return the result, ensuring we don't return a negative number on heavily constrained devices
        return (int) Math.max(0, maxAllocatable);
    }

    public int getRamThreshold(){
        ActivityManager actManager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memInfo = new ActivityManager.MemoryInfo();
        actManager.getMemoryInfo(memInfo);
        long threshold = memInfo.threshold;
        return (int) (threshold / 1000000);
    }

    /**
     * Returns the available internal memory space in MB
     */
    public long getAvailableInternalMemorySize() {
        File internalFilesDir = this.getFilesDir();
        if(internalFilesDir != null) {
            long freeMBInternal = new File(internalFilesDir.getAbsoluteFile().toString()).getFreeSpace() / 1000000L;
            return freeMBInternal;
        }
        return -1;
    }

    /**
     * Returns the available external memory space in MB
     */
    public long getAvailableExternalMemorySize() {
        File externalFilesDir = this.getExternalFilesDir(null);
        if(externalFilesDir != null) {
            long freeMBExternal = new File(externalFilesDir.getAbsoluteFile().toString()).getFreeSpace() / 1000000L;
            return freeMBExternal;
        }
        return -1;
    }



    /** setting modelSwap: a photo is read next, no speech model is needed for it */
    public void speechModelsAway() {
        Recognizer r = speechRecognizer;
        if (r != null && nie.translator.rtranslator.tools.ModelMemory.swaps(this)) r.releaseForPhoto();
    }

    /** setting modelSwap: the conversation opens or its languages changed: their speech models are made ready */
    public void speechModelsBack() {
        Recognizer r = speechRecognizer;
        if (r != null && nie.translator.rtranslator.tools.ModelMemory.swaps(this)) r.prepareConversation(getFirstLanguage(true).getCode(), getSecondLanguage(true).getCode());
    }

    private void loadLanguagesResources(CustomLocale firstLanguage, CustomLocale secondLanguage, RTranslatorMode mode, Translator.GeneralListener listener){
        Recognizer r = speechRecognizer;
        if (mode == RTranslatorMode.WALKIE_TALKIE_MODE && r != null && r.inConversation()) speechModelsBack();
        if(translator != null) {
            translator.loadLanguageResources(firstLanguage, secondLanguage, mode, listener);
        }else{
            if (listener != null) listener.onSuccess();  //if the translator is not initialized yet we do not load the language resources
        }
    }

    // ===== MagiTranslator: memory pressure (spec v2 part 11) =====
    // Releases models that are not in use; they are reloaded lazily on the next translation / utterance.
    // Nothing is released while a translation or a recognition is running (both checks never wait).
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        nie.translator.rtranslator.tools.CpuSplit.trimMemory();
        //phones with 12 GB or more (Pixel 10 Pro XL: 16 GB) keep the models when the app merely goes to the
        //background (level 40: the model was released and reloaded after a moment in another app); they release
        //only at TRIM_MEMORY_COMPLETE or on onLowMemory, when the system is really short of memory
        int releaseLevel = getTotalRamSize() >= 12000 ? android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE
                : android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND;
        if (level >= releaseLevel && !isForeground()) {
            releaseIdleModels("trim " + level);
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        releaseIdleModels("low memory");
    }

    private void releaseIdleModels(String reason) {
        //magi.212: off the main thread (closing the sessions and PLaMo can wait for a warm-up step to end)
        Translator tr = translator;
        Recognizer rec = speechRecognizer;
        new Thread(() -> {
            boolean t = tr != null && tr.releaseIdleModel();
            nie.translator.rtranslator.tools.CpuSplit.trimMemory();   //what the model just freed is kept until it is given back
            boolean r = rec != null && rec.releaseIdleNeModel();
            android.util.Log.i("memory", reason + ": translation model released=" + t + ", Nepali Whisper release queued=" + r);
        }, "releaseIdleModels").start();
    }
}

