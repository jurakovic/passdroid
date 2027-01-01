package com.kodholken.passdroid;

import android.content.Context;
import android.content.res.Configuration;
import android.preference.PreferenceManager;
import android.view.ContextThemeWrapper;

/**
 * The theme setting: light, dark or the system setting. The dark theme
 * resources (values-night) are selected by the night mode of the
 * configuration, which is overridden for each activity when the light or the
 * dark theme is chosen.
 */
public class ThemeSetting {
    public static final String PREFERENCE = "theme";

    private static final String SYSTEM = "system";
    private static final String LIGHT = "light";
    private static final String DARK = "dark";

    public static String get(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context).
                                 getString(PREFERENCE, SYSTEM);
    }

    /**
     * @return a context with the resources and the theme of an activity
     *         started now, for what is prepared for the next screen, such as
     *         styled text, when the setting may have changed since the
     *         current activity was created: it keeps the theme it was
     *         created with. E.g. a restore may apply the backup's theme
     *         before the list of entries opens, or before the screen that
     *         adds a vault is created again to report it.
     */
    public static Context forNextActivity(Context context) {
        ContextThemeWrapper next = new ContextThemeWrapper(context.getApplicationContext(),
                                                           R.style.AppTheme);
        apply(next);
        return next;
    }

    /**
     * Apply the theme setting to an activity, from its attachBaseContext(),
     * or to a context that stands in for one, see forNextActivity(). It must
     * be called before their resources are used.
     *
     * @return the applied setting
     */
    public static String apply(ContextThemeWrapper activity) {
        String setting = get(activity);

        int nightMode;
        if (LIGHT.equals(setting)) {
            nightMode = Configuration.UI_MODE_NIGHT_NO;
        } else if (DARK.equals(setting)) {
            nightMode = Configuration.UI_MODE_NIGHT_YES;
        } else {
            return setting;
        }

        // Only the defined fields of the override replace the configuration
        // of the activity. Before Android 8 the constructor sets the font
        // scale to 1, which would replace the font size of the user.
        Configuration override = new Configuration();
        override.fontScale = 0;
        override.uiMode = Configuration.UI_MODE_TYPE_UNDEFINED | nightMode;
        activity.applyOverrideConfiguration(override);

        return setting;
    }
}
