package nie.translator.rtranslator.settings;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import nie.translator.rtranslator.R;

/**
 * magi.221: the switches the A/B evaluations are about, back to their defaults (the values in preferences.xml, which
 * hold the evaluations' results). Names, the font size, the conversation mode and the logging choices are the user's
 * own and kept. Most of these are read at start, so the app is ended afterwards.
 */
public final class FlagDefaults {
    private FlagDefaults() {}

    /** the evaluated switches (settings screen order) */
    public static final String[] KEYS = {
            "earlySourceBubble", "micNoiseSuppressor",
            //magi.414: on by default (the owner's instruction); the button sets them back to on
            "instantRow", "instantRowText", "plamoViDraft",
            //magi.378 (desk check of the A/B): the switches added since magi.221 were not reset, though the button says
            //the recognition and translation switches go back to their defaults (an evaluation after it kept them on)
            "parakeetJa", "parakeetNameBoost", "asrContextTerms", "jaTransferContext", "plamoBusyLastTurn", "plamoTightJaCap",
            "plamoShortHistory", "parakeetCtcCheck", "gateDenoised", "sceneControl", "asrTopicTerms", "asrCompareTail", "parakeetParallel", "parakeetFirstDual", "dualGuard", "latencyGuards", "speculateAsr", "speculateStabilityLog",
            "micVoiceRecognition", "micBeamform",
            "geminiJaAsr", "androidJaAsr", "asrCompareJa", "abCompareAsr", "abCompareTranslation", "abCompareMic", "dualCutInput", "geminiViAsr", "geminiAudioPrep",
            "nanoJaNe", "jaFixDraft", "nanoJaVi",
            "cpuSplitLanes", "cpuCores", "cpuThreads", "cpuDecoderThreads", "cpuAdaptiveShare", "cpuThreadBudget", "countingFix",
            "geluNeon", "npuEncoder", "npuStage1",
    };

    /**
     * magi.378: the user's own, kept: the conversation mode, the text size, the screen-off stop, the colouring of the
     * text, the log settings. Every switch and list of the settings screen is in KEYS, here or in AdoptedFlags
     * (FlagDefaultsTest checks it, so a new switch is not forgotten again).
     */
    public static final String[] KEPT = {
            "conversationMode", "fontScale", "screenOffStop", "markRecognition",
            "logConversationText", "saveRecognitionAudio", "sceneLog",
    };

    /** @return how many of the switches had a value of their own */
    public static int reset(Context context) {
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(context);
        SharedPreferences.Editor e = sp.edit();
        int n = 0;
        for (String k : KEYS) if (sp.contains(k)) { e.remove(k); n++; }
        e.commit();   //synchronously: the defaults are written next
        PreferenceManager.setDefaultValues(context, R.xml.preferences, true);   //the removed keys get the xml defaults
        AdoptedFlags.apply(sp);   //the A/B-adopted ones stay on, the retired ones at their held values
        return n;
    }
}
