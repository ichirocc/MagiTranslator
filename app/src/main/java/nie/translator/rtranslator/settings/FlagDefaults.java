package nie.translator.rtranslator.settings;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import nie.translator.rtranslator.R;

/**
 * magi.221: the switches the A/B evaluations are about, back to their defaults (the values in the settings files, which
 * hold the evaluations' results). Names, the font size, the conversation mode and the logging choices are the user's
 * own and kept. Most of these are read at start, so the app is ended afterwards.
 */
public final class FlagDefaults {
    private FlagDefaults() {}

    /**
     * magi.416: the settings are four files (five since the 12-25 trial screen) (one per screen, SettingsFragment.xmlOf). The defaults are applied from
     * every one of them; SettingsScreensTest checks that each res/xml/preferences*.xml is listed here.
     */
    public static final int[] XML = {
            R.xml.preferences, R.xml.preferences_words, R.xml.preferences_display, R.xml.preferences_advanced,
            R.xml.preferences_trials,
    };

    /**
     * the evaluated switches (settings screen order).
     * magi.416: the rows AdoptedFlags holds (always on / retired) are no longer in the settings files and are not listed
     * here any more: AdoptedFlags.apply sets them at every start and at the end of reset(), whatever is stored.
     */
    public static final String[] KEYS = {
            //magi.414: on by default (the owner's instruction); the button sets them back to on
            "instantRow", "instantRowText",
            //12-25 settings review: the switches of the trial screen (preferences_trials.xml)
            "micBeamform", "tvSkip", "rustMic", "rustMicUnprocessed", "rustText", "rustTextCompare", "rustFlowShadow", "gateDenoised", "noiseGuard", "parakeetCtcCheck", "asrDoubt", "ctcDigitFill", "ctcOneCharTail", "countingFix",
            "parakeetValidLength", "capPartJoin", "capWholeNow", "midSentenceCut", "speakerSplit", "speakerTpu", "speakerColors", "speakerLanguage", "speculateAsr", "endAtSentence", "micSteadyCut", "latencyGuards", "dualGuard", "asrContextTerms",
            "asrTopicTerms", "voiceQueueDropStale",
            "numberRepair", "jaBelowZero", "safetyCheck", "plamoBusyNoExamples", "plamoBusyLastTurn", "plamoShortHistory",
            "plamoTightJaCap", "plamoReadAhead", "plamoColdNoHistory", "plamoLongHistory", "plamoThreadsCompare", "partVoiceCheck", "vietAsrScoreFloor", "viBothDoubtful", "cpuThreadBudget", "coordinator", "modelSwap", "thermalProfile",
            "plamoTpuRead",   //the prompt of a translation without the conversation read on the TPU, off by default
            "parakeetTpu",   //12-29: the Japanese encoder on the Tensor G5's TPU, off by default
            //Gemini on the device (AICore)
            "geminiViAsr", "nanoJaNe", "nanoJaVi",
            "vietAsrV2",   //the further trained Vietnamese model rather than the earlier one, on by default
            "vietAsrV3",   //Vietnamese v3 rather than v2, on by default
            "jaTone",   //the tone of the Nepali / Vietnamese carried into the Japanese, on by default
            "userGlossary",   //the user's own word table, on by default (nothing happens while it is empty)
            "myWordsSound",   //its words put right by their reading, on by default since magi.522
            "photoOrder",   //the order a photo is read in, on by default since magi.474
            "photoGrid",   //trial, off by default: a photo's ruled table cell by cell
            "photoList",   //trial, off by default: translations without room on the photo, numbered under it
            "recordCards",   //trial, off by default: a photo's record table as cards
            "reviewBox",   //trial, off by default: a translation to be checked in a red box, in the conversation
            "talkStage",   //trial, off by default: the new conversation screen, 対面 and the kept history
            "photoOverlay",   //the translation drawn back onto the photo, on by default since magi.523
            "photoGuide", "photoAutoShutter",   //trial, off by default: the app\'s own camera with advice, and its automatic shutter
    };

    /**
     * magi.378: the user's own, kept: the conversation mode, the text size, the screen-off stop, the colouring of the
     * text, the log settings; magi.416: the speaker colours (speakerColor3, 4: of the third and fourth person). Every switch and list of the settings screens is in KEYS,
     * here or in AdoptedFlags (FlagDefaultsTest checks it, so a new switch is not forgotten again).
     */
    public static final String[] KEPT = {
            "conversationMode", "fontScale", "screenOffStop", "markRecognition",
            "logConversationText", "saveRecognitionAudio", "sceneLog", "accentPalette", "speakerColor3", "speakerColor4",
    };

    /** the default of every row of every settings file, written for the keys that have no value (a stored value stays) */
    public static void writeDefaults(Context context) {
        for (int xml : XML) PreferenceManager.setDefaultValues(context, xml, true);
    }

    /** @return how many of the switches had a value of their own */
    public static int reset(Context context) {
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(context);
        SharedPreferences.Editor e = sp.edit();
        int n = 0;
        for (String k : KEYS) if (sp.contains(k)) { e.remove(k); n++; }
        e.commit();   //synchronously: the defaults are written next
        writeDefaults(context);   //the removed keys get the xml defaults (all four settings files)
        AdoptedFlags.apply(sp);   //the A/B-adopted ones stay on, the retired ones at their held values
        return n;
    }
}
