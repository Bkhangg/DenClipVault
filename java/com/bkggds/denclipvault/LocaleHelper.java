package com.bkggds.denclipvault;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import java.util.Locale;

/**
 * Keeps the app language independent from the device: English is the default on a fresh
 * install, Vietnamese is one tap away in Settings. Framework only, no AndroidX needed.
 */
final class LocaleHelper {

    static final String PREFS = "denclipvault";
    static final String KEY = "lang";
    static final String EN = "en";
    static final String VI = "vi";

    private LocaleHelper() {}

    static String language(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String lang = p.getString(KEY, EN);
        return lang == null ? EN : lang;
    }

    static void setLanguage(Context c, String lang) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, lang).apply();
    }

    static Context wrap(Context base) {
        if (base == null) return null;
        Locale locale = new Locale(language(base));
        Locale.setDefault(locale);
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.setLocale(locale);
        cfg.setLayoutDirection(locale);
        return base.createConfigurationContext(cfg);
    }

    /** A context for the app's own storage, already in the chosen language. */
    static Context app(Context c) {
        Context ac = c.getApplicationContext();
        return wrap(ac != null ? ac : c);
    }
}
