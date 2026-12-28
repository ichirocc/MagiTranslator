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

    /** setting speakerColors: the colours of the third and the fourth person; "auto": colours unlike the pair's */
    public static final String KEY_THIRD = "speakerColor3", KEY_FOURTH = "speakerColor4", AUTO = "auto";

    /** what the colours of the rows depend on, to tell that they were changed */
    public static String state(Context context) {
        return of(context) + ' ' + choice(context, KEY_THIRD) + ' ' + choice(context, KEY_FOURTH);
    }

    private static String choice(Context context, String key) {
        try {
            String v = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getString(key, AUTO);
            return colors(v) == null ? AUTO : v;
        } catch (RuntimeException e) {
            return AUTO;
        }
    }

    /** the colours {fill, on fill, text, soft} of person 3 or 4 */
    public static int[] person(Context context, int number) {
        String chosen = choice(context, number == 3 ? KEY_THIRD : KEY_FOURTH);
        if (chosen.equals(AUTO)) chosen = PeopleColors.auto(of(context), number, choice(context, number == 3 ? KEY_FOURTH : KEY_THIRD));
        int[] c = colors(chosen);
        for (int i = 0; i < c.length; i++) c[i] = context.getColor(c[i]);
        return c;
    }

    /** the colour resources of a name, null for one this version does not know */
    private static int[] colors(String name) {
        if (name == null) return null;
        switch (name) {
            case "mint": return new int[]{R.color.tz_a, R.color.tz_on_a, R.color.tz_a_text, R.color.tz_a_soft};
            case "grape": return new int[]{R.color.tz_b, R.color.tz_on_b, R.color.tz_b_text, R.color.tz_b_soft};
            case "sky": return new int[]{R.color.pal_sora_a, R.color.pal_sora_on_a, R.color.pal_sora_a_text, R.color.pal_sora_a_soft};
            case "tangerine": return new int[]{R.color.pal_sora_b, R.color.pal_sora_on_b, R.color.pal_sora_b_text, R.color.pal_sora_b_soft};
            case "cherry": return new int[]{R.color.pal_sakura_a, R.color.pal_sakura_on_a, R.color.pal_sakura_a_text, R.color.pal_sakura_a_soft};
            case "leaf": return new int[]{R.color.pal_sakura_b, R.color.pal_sakura_on_b, R.color.pal_sakura_b_text, R.color.pal_sakura_b_soft};
            default: return null;
        }
    }

    /** the overlay style of a pair, 0 for the default pair (and for a value this version does not know) */
    public static int overlay(String value) {
        if (value == null) return 0;
        switch (value) {
            case "sora": return R.style.MagiPaletteSora;
            case "sakura": return R.style.MagiPaletteSakura;
            case "ai": return R.style.MagiPaletteAi;
            default: return 0;
        }
    }
}
