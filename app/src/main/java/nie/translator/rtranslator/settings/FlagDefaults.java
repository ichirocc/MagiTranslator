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
     * magi.416: the settings are four files (one per screen, SettingsFragment.xmlOf). The defaults are applied from
     * every one of them; SettingsScreensTest checks that each res/xml/preferences*.xml is listed here.
     */
    public static final int[] XML = {
            R.xml.preferences, R.xml.preferences_words, R.xml.preferences_display, R.xml.preferences_advanced,
    };

    /**
     * the evaluated switches (settings screen order).
     * magi.416: the rows AdoptedFlags holds (always on / retired) are no longer in the settings files and are not listed
     * here any more: AdoptedFlags.apply sets them at every start and at the end of reset(), whatever is stored.
     */
    public static final String[] KEYS = {
            //magi.414: on by default (the owner's instruction); the button sets them back to on
            "instantRow", "instantRowText", "plamoViDraft",
            //magi.378 (desk check of the A/B): the switches added since magi.221 were not reset, though the button says
            //the recognition and translation switches go back to their defaults (an evaluation after it kept them on)
            "asrContextTerms", "jaTransferContext", "plamoBusyLastTurn", "plamoTightJaCap",
            "plamoShortHistory", "parakeetSoundTerms", "parakeetSentenceTerms", "parakeetCtcCheck", "gateDenoised", "sceneControl", "asrTopicTerms", "parakeetFirstDual", "dualGuard", "latencyGuards", "speculateAsr", "speculateStabilityLog",
            "micBeamform",
            "abCompareAsr", "abCompareTranslation", "abCompareMic", "dualCutInput", "geminiViAsr",
            "nanoJaNe", "jaFixDraft", "nanoJaVi",
            "cpuCores", "cpuThreads", "cpuDecoderThreads", "cpuThreadBudget", "countingFix", "numberRepair",
            "jaBelowZero", "plamoBusyNoExamples", "voiceQueueDropStale", "ctcDigitFill",
            "plamoOneExample", "parakeetValidLength", "ctcOneCharTail", "capPartJoin",   //magi.428
            "userGlossary",   //the user's own word table, on by default (nothing happens while it is empty)
            "jaPhrases", "fixedTerms",   //magi.432: merged on by default (PR #141); the button sets them back to on
            "parakeetNe", "parakeetNeFirstDual", "vietAsr", "vietAsrFirstDual",
            "neRequests", "viWords",   //magi.435: always-on rewrites given a switch, on by default
            "photoOrder",   //the order a photo is read in, on by default since magi.474
            "photoOverlay",   //the translation drawn back onto the photo, off by default
    };

    /**
     * magi.378: the user's own, kept: the conversation mode, the text size, the screen-off stop, the colouring of the
     * text, the log settings; magi.416: the speaker colours. Every switch and list of the settings screens is in KEYS,
     * here or in AdoptedFlags (FlagDefaultsTest checks it, so a new switch is not forgotten again).
     */
    public static final String[] KEPT = {
            "conversationMode", "fontScale", "screenOffStop", "markRecognition",
            "logConversationText", "saveRecognitionAudio", "sceneLog", "accentPalette",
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
