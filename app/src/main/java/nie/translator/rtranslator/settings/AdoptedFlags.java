package nie.translator.rtranslator.settings;

import android.content.SharedPreferences;

import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;

/**
 * magi.182: the settings clear-out (owner, 2026-12-08). Flags are changed in the settings screen; a flag the A/B
 * evaluation judged effective is no longer a choice: it is always on and not shown. A flag that is only retired is
 * not shown and keeps the value given here. The code behind both stays (a flag can come back by removing it from
 * these lists).
 * magi.416: the rows of these keys were taken out of the settings files (they were never visible). The keys, the stored
 * values and the values held here are unchanged; {@link #hide} still hides a row of these keys if one is put back in a
 * file. To bring a flag back: remove it from the list here and add its row to res/xml/preferences_advanced.xml (the
 * rows and their texts as they were are in the git history at magi.415: res/xml/preferences.xml and the two strings.xml).
 */
public final class AdoptedFlags {
    private AdoptedFlags() {}

    /** judged effective by the owner's A/B evaluation (2026-12-08): always on, not shown */
    public static final String[] ALWAYS_ON = {
            "geminiJaAsr",       // Japanese speech by Gemini where the Japanese model is not there
            // magi.297 (owner 12-12): geminiViAsr is a choice again (shown, on by default in preferences.xml)
            "cpuSplitLanes",     // recognition and translation each get their own lane of native workers
            "cpuAdaptiveShare",  // a free lane's cores go to the busy one
            // magi.295 (owner 12-12 "retire the options that have done their job"): on by default, measured, never turned off
            "parakeetTpu",       // 12-30 (owner: "build the trials in"): hearing on the Tensor G5's TPU; other chips and a missing file: the CPU as before
            "parakeetTailPad",   // 0.5 s of silence after a part: measured with parakeet_tail (magi.259-290), comparison removed in magi.293
            "parakeetNative",    // not read any more: features, encoder and decoding are only in Rust
            "geluNeon",          // same results, faster (magi.188 A/B)
            // magi.407 (owner 12-20 "flags whose job is done are removed"): on by default since they came, never turned off
            "parakeetJa",        // Parakeet is the Japanese recognizer (since magi.240)
            "parakeetNameBoost", // names and terms favoured in Parakeet's decoding
            "parakeetParallel",  // Parakeet starts while a translation generates (magi.264)
            "earlySourceBubble", // the recognised sentence shown before its translation (magi.191)
            // 12-25 settings review (owner's card "案のまま PR を作る"): measured and adopted, the row taken off the screen
            "parakeetSoundTerms",    // care terms repaired by sound
            "parakeetSentenceTerms", // care terms chosen by the sentence
            "noiseReducer",          // noise taken out of half the sound before Japanese is heard, in noisy places only
            "jaTransferContext",     // care words told by what was said before
            "parakeetNe",            // Nepali heard by Parakeet
            "parakeetNeFirstDual",   // Parakeet ne tells Nepali from Japanese
            "vietAsr",               // Vietnamese heard by VietASR (word errors 8-14%)
            "vietAsrFirstDual",      // VietASR tells Vietnamese from Japanese
            "parakeetFirstDual",     // Japanese is tried first; the two lines above work only with it (2,108 clips: vi 91 -> 95%, 0 of 471 ja taken for another)
            "jaPhrases",             // date and time words to digits before translating
            "fixedTerms",            // translation hints on Japanese terms
            "neRequests",            // Nepali requests put into a form the model translates
            "viWords",               // Vietnamese words and requests likewise
            "plamoViDraft",          // the translation shown while it is written (0 drafts taken back in the magi.434 log)
            "plamoOneExample",       // one example instead of three: as good, about 39% less to read
            // 12-30 (owner's card "TPU and the six hearing fixes"): they came as trials, off; always on now, the row taken off
            "parakeetCtcCheck",      // the CTC head's opinion on what the transducer wrote
            "ctcDigitFill",          // a number the transducer left out put back from the CTC text
            "ctcOneCharTail",        // a sentence-final kana the transducer left out
            "asrContextTerms",       // words of the talk so far favoured in the hearing
            "asrTopicTerms",         // the term table ordered by the topic of the last minutes
            "capPartJoin",           // a part cut at the length cap holds its last sentence for the next part
            // 12-30 settings review (owner: "review the option screens"): on in every log of the owner's phone since they came,
            // or on by default; the row taken off
            "coordinator", "rustText", "gateDenoised", "asrDoubt", "ctcEndTrim", "countingFix", "parakeetValidLength",
            "capWholeNow", "midSentenceCut", "clauseDraft", "speakerLanguage", "speculateAsr", "endAtSentence",
            "micSteadyCut", "dualGuard", "voiceQueueDropStale", "safetyCheck", "numberRepair", "jaBelowZero",
            "plamoBusyNoExamples", "plamoBusyLastTurn", "plamoShortHistory", "plamoReadAhead", "plamoColdNoHistory",
            "partVoiceCheck", "plamoTightJaCap", "photoGrid", "photoList", "modelSwap", "photoOrder", "photoOverlay",
            "vietAsrV2", "vietAsrV3", "userGlossary", "myWordsSound",
            "rustPlamo",             // 12-31 (owner): a sentence put together, translated and checked by Rust; Java when it has no answer
            "rustPhoto",             // 12-31 (owner): a photo's order, crossed-out words and corrections by Rust; Java when it has no answer
            "rustFlow",              // 12-31 (owner: "move to Rust completely"): the conversation flow decided by Rust; Java answers when it fails
    };

    /** retired from the screen (owner, 2026-12-08), code kept: key and the value it is held at (null: a button, or a row
     *  whose stored value is kept as it is) */
    public static final Object[][] HIDDEN = {
            {"androidAsrProbe", null},          // trial button: Android speech recognition
            {"genAiSpeechProbe", null},         // trial button: Gemini Nano speech recognition (done: geminiJaAsr)
            // magi.203 (owner, 12-08): held off. Android's recognition took Gemini's place and failed (empty, error 7,
            // then 120 s of Whisper alone: 勤務交代 -> 金無交代); the NPU runs 311 of the encoder's 576 operations
            {"androidJaAsr", false},
            {"npuEncoder", false},
            // magi.262 (owner 12-11 "flags back, options not needed removed"): the A/B options found not to help
            // VOICE_RECOGNITION records without the device's gain: 2 m speech stayed under the 1500 amplitude threshold
            // of speech detection (desk check of the 12-11 recordings: 0 samples over it); MIC again
            {"micVoiceRecognition", false},
            {"micNoiseSuppressor", false},   // Android's audio docs: no noise suppression for recognition (magi.229)
            {"geminiAudioPrep", false},
            // magi.263 (owner 12-11: "has the comparison done its job? remove it if not needed"): Parakeet is the Japanese
            // recognizer (scores -0.002..-0.05 on long speech); the comparison picked Gemini's wrong text over a right
            // one (お尻を上げてください -> シリアに行ってください) and held AICore while Nano waited. Off and not shown
            {"asrCompareJa", false},      // never adopted; its quiet floor (0.02) left the 12-11 quiet parts as they were
            {"asrCompareTail", false},    // magi.380 (owner 12-17): works only in the comparison above, held off: not shown
            // magi.295 (owner 12-12): trial buttons and measurements whose answer is in (code kept)
            {"npuStage1", false},         // NPU measurement of one encoder layer: the NPU path (npuEncoder) is held off since magi.203
            {"nanoFixProbe", null},       // trial button: Gemini Nano fixing recognition errors
            {"nanoJaNeProbe", null},      // trial button: three Nano ja->ne instructions compared (the one in use was chosen)
            {"tts", null},                // speech output is not used (owner: TTS not needed)
            {"languagesQualityLow", false}, // magi.327: TTS voice quality filter, reading aloud removed
            // 12-25 settings review (owner's card): evaluations that are over, held off
            {"abCompareMic", false},          // 44 windows, A and B the same in all (the cap stays, section 74)
            {"abCompareAsr", false},          // done: Parakeet 1.19 s against Gemini 1.41 s
            {"abCompareTranslation", false},  // no result came from it
            {"sceneControl", false},          // does what the finished A/B's B did; never took effect in the logs
            {"speculateStabilityLog", false}, // measurement only; no line in the logs
            {"jaFixDraft", false},            // no result came from it
            {"languagesNNQualityLow", false}, // only ja, ne and vi are used; they stay selectable with it off (FOCUS_LANGUAGES)
            // 12-25: the row is taken off the screen, the stored value is kept and still read (null: not set here)
            {"cpuCores", null},
            {"cpuThreads", null},
            {"cpuDecoderThreads", null},
            {"BeamSizeSetting", null},
            {"fontScale", null},   //set with the "Aa" button of the conversation screen
            {"ShowOriginalTranscriptionMsgPreference", null},   //the source text is always shown
            // 12-30 settings review: never turned on by the owner, or their question is answered; held off
            {"latencyGuards", false},
            {"plamoLongHistory", false},
            {"vietAsrScoreFloor", false},
            {"viBothDoubtful", false},
            {"plamoThreadsCompare", false},
            {"cpuThreadBudget", false},
            {"noiseGuard", false},
    };

    /**
     * hidden settings the app reads from its own store ("default", Global/Recognizer/Translator), not from the screen's:
     * the held value is written there too. languagesNNQualityLow was held off on the screen's store only, so a phone
     * that had turned it on kept reading on while the settings log said off.
     */
    public static final String[] HELD_IN_OWN_STORE = {"languagesNNQualityLow"};

    /** at start, after {@link #apply}: the held values of {@link #HELD_IN_OWN_STORE} in the app's own store */
    public static void applyOwn(SharedPreferences own) {
        SharedPreferences.Editor e = null;
        for (Object[] h : HIDDEN) {
            if (!(h[1] instanceof Boolean) || !java.util.Arrays.asList(HELD_IN_OWN_STORE).contains(h[0])) continue;
            if (own.contains((String) h[0]) && own.getBoolean((String) h[0], !(Boolean) h[1]) == (Boolean) h[1]) continue;
            if (e == null) e = own.edit();
            e.putBoolean((String) h[0], (Boolean) h[1]);
        }
        if (e != null) e.commit();
    }

    /** settings that no longer exist: removed from the store at start (magi.185: the Microsoft Translator key is a secret; 12-29: those of Whisper, removed) */
    public static final String[] REMOVED = {"onlineTranslatorKey", "onlineTranslatorRegion",
            "whisperOnDemand", "dualCutInput", "parakeetShadowJa"};

    /**
     * switches that came as off and are on by default now (the owner's choice): the old default was written into the
     * store of every phone, so each is turned on one time; a later choice in the settings screen stays
     */
    public static final String[] ON_ONCE = {
    };
    static final String ON_ONCE_DONE = "onOnce.";

    /**
     * screenOffStop came as 30 minutes and is "0", never stop, since 12-29 (the owner's card: it goes on listening in
     * silence with the screen off). The old default was written into the store like the switches above, so a stored 30
     * becomes 0 one time; 10 and 60 were chosen and stay, and so does a 30 chosen later
     */
    static final String SCREEN_OFF_STOP = "screenOffStop", OLD_SCREEN_OFF_STOP = "30";

    /**
     * the owner's card of 12-29: switched off one time where they are on and do nothing because two microphones are read
     * (TrialOverlap); on a phone where they work they stay, and a later choice in the settings screen stays
     */
    static final String[] OFF_ONCE = {"rustMic", "rustMicUnprocessed"};
    static final String OFF_ONCE_DONE = "offOnce.";
    /**
     * switched off one time wherever it is on: with two microphones mixed, minutes went by in which hardly any read was
     * taken for a voice (device magi.638, 645, 647; one microphone: 35 of 35 parts heard); and the comparison of thread
     * counts, which runs every other call one thread short (device magi.645: 4 threads 31.5 ms a token, 3 threads
     * 41.0: the question is answered). A later choice stays
     */
    static final String[] OFF_ONCE_ALWAYS = {"micBeamform"};

    /** at start, before any of these settings is read (Global.onCreate) */
    public static void apply(SharedPreferences sp) {
        SharedPreferences.Editor e = null;
        for (String k : ALWAYS_ON) {
            if (!sp.getBoolean(k, false)) { if (e == null) e = sp.edit(); e.putBoolean(k, true); }
        }
        for (String k : ON_ONCE) {
            if (sp.getBoolean(ON_ONCE_DONE + k, false)) continue;
            if (e == null) e = sp.edit();
            e.putBoolean(k, true).putBoolean(ON_ONCE_DONE + k, true);
        }
        if (!sp.getBoolean(ON_ONCE_DONE + SCREEN_OFF_STOP, false)) {
            if (e == null) e = sp.edit();
            if (OLD_SCREEN_OFF_STOP.equals(sp.getString(SCREEN_OFF_STOP, null))) e.putString(SCREEN_OFF_STOP, "0");
            e.putBoolean(ON_ONCE_DONE + SCREEN_OFF_STOP, true);
        }
        for (String k : OFF_ONCE) {
            if (sp.getBoolean(OFF_ONCE_DONE + k, false)) continue;
            if (e == null) e = sp.edit();
            if (TrialOverlap.blockedByOn(k, key -> sp.getBoolean(key, false))) e.putBoolean(k, false);
            e.putBoolean(OFF_ONCE_DONE + k, true);
        }
        for (String k : OFF_ONCE_ALWAYS) {
            if (sp.getBoolean(OFF_ONCE_DONE + k, false)) continue;
            if (e == null) e = sp.edit();
            e.putBoolean(k, false).putBoolean(OFF_ONCE_DONE + k, true);
        }
        for (Object[] h : HIDDEN) {
            if (h[1] instanceof Boolean && sp.getBoolean((String) h[0], !(Boolean) h[1]) != (Boolean) h[1]) {
                if (e == null) e = sp.edit();
                e.putBoolean((String) h[0], (Boolean) h[1]);
            }
        }
        for (String k : REMOVED) {
            if (sp.contains(k)) { if (e == null) e = sp.edit(); e.remove(k); }
        }
        if (e != null) e.commit();   //synchronously: the lines right after read them
    }

    /** in the settings screen: these items are not shown, nor a group left with nothing to show */
    public static void hide(PreferenceFragmentCompat f) {
        for (String k : ALWAYS_ON) hideKey(f, k);
        for (Object[] h : HIDDEN) hideKey(f, (String) h[0]);
        hideEmptyGroups(f.getPreferenceScreen());
    }

    private static void hideKey(PreferenceFragmentCompat f, String key) {
        Preference p = f.findPreference(key);
        if (p != null) p.setVisible(false);
    }

    /** @return whether the group still shows something */
    private static boolean hideEmptyGroups(PreferenceGroup g) {
        if (g == null) return false;
        boolean any = false;
        for (int i = 0; i < g.getPreferenceCount(); i++) {
            Preference p = g.getPreference(i);
            if (p instanceof PreferenceGroup) {
                if (hideEmptyGroups((PreferenceGroup) p)) any = true;
            } else if (p.isVisible()) {
                any = true;
            }
        }
        if (!any && g.getParent() != null) g.setVisible(false);   //not the screen itself
        return any && g.isVisible();
    }
}
