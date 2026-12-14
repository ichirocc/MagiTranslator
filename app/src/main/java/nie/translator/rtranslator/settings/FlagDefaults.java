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
            "earlySourceBubble", "micNoiseSuppressor", "micVoiceRecognition", "micBeamform",
            "geminiJaAsr", "androidJaAsr", "asrCompareJa", "abCompareAsr", "abCompareTranslation", "abCompareMic", "dualCutInput", "geminiViAsr", "geminiAudioPrep",
            "nanoJaNe", "jaFixDraft", "nanoJaVi",
            "cpuSplitLanes", "cpuCores", "cpuThreads", "cpuDecoderThreads", "cpuAdaptiveShare",
            "geluNeon", "npuEncoder", "npuStage1",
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
