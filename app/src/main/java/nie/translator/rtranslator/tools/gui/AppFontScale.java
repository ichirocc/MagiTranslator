package nie.translator.rtranslator.tools.gui;

import android.content.Context;
import android.content.res.Configuration;

/** The text size of {@link FontScale} applied to the app's screens. */
public final class AppFontScale {
    private AppFontScale() {}

    /** The factor chosen in Settings. */
    public static float of(Context c) {
        if (c == null) return 1.0f;
        return FontScale.parse(androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getString(FontScale.KEY, FontScale.VALUES[0]));
    }

    /** A context whose configuration has the font scale multiplied by the chosen factor (the base one for 1.0). */
    public static Context wrap(Context base) {
        float f = of(base);
        if (f == 1.0f) return base;
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.fontScale = cfg.fontScale * f;
        return base.createConfigurationContext(cfg);
    }
}
