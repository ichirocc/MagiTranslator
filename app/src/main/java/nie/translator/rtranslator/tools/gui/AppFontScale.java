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

    /** Keeps global UI (buttons, menus, settings) at the system font scale; only translation history scales via {@link #of(Context)}. */
    public static Context wrap(Context base) {
        return base;
    }
}
