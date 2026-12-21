package nie.translator.rtranslator.tools.gui;

import android.content.Context;

import nie.translator.rtranslator.R;

/**
 * magi.416: the setting "accentPalette" (Settings: ふたりの色): which pair of colours the two languages get. The
 * conversation screen takes every speaker colour from the eight theme attributes magiSpeakerA.. / magiSpeakerB..
 * (badges, names, microphones, language chips), so a pair is a theme overlay that sets those eight and nothing else;
 * the conversation code is not involved. The default pair is the theme's own (no overlay): nothing changes until the
 * user picks another one. The colours of the other pairs are pal_* in values/colors.xml and values-night/colors.xml.
 */
public final class AccentPalette {
    private AccentPalette() {}

    public static final String KEY = "accentPalette";
    public static final String DEFAULT = "tsuzuki";

    /** the stored choice; the default for no value, an unknown value or a context that cannot read the settings yet */
    public static String of(Context context) {
        try {
            String v = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getString(KEY, DEFAULT);
            return overlay(v) == 0 ? DEFAULT : v;
        } catch (RuntimeException e) {
            return DEFAULT;
        }
    }

    /** the overlay style of a pair, 0 for the default pair (and for a value this version does not know) */
    public static int overlay(String value) {
        if (value == null) return 0;
        switch (value) {
            case "sora": return R.style.ThemeOverlay_RTranslator_Palette_Sora;
            case "sakura": return R.style.ThemeOverlay_RTranslator_Palette_Sakura;
            case "ai": return R.style.ThemeOverlay_RTranslator_Palette_Ai;
            default: return 0;
        }
    }
}
