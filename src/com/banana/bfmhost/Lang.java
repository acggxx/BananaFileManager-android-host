package com.banana.bfmhost;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import java.util.Locale;

/**
 * 语言：auto（跟系统）/ zh / en。
 *
 * App 界面靠 attachBaseContext 覆盖 configuration，这样 getString 拿到的就是
 * 选中的那种语言；网页端由 HostService 在生成页面时按同一个选择挑模板，
 * 所以 App 和网页不会各说各话。
 */
final class Lang {

    static final String AUTO = "auto";
    static final String ZH = "zh";
    static final String EN = "en";

    private static final String PREFS = "bfm-host";
    private static final String KEY = "lang";

    private Lang() {
    }

    static String mode(Context c) {
        try {
            String v = prefs(c).getString(KEY, AUTO);
            return ZH.equals(v) || EN.equals(v) ? v : AUTO;
        } catch (Exception e) {
            return AUTO;
        }
    }

    static void set(Context c, String mode) {
        prefs(c).edit().putString(KEY, mode == null ? AUTO : mode).apply();
    }

    /** 实际用哪种语言（auto 时看系统）。 */
    static String current(Context c) {
        String m = mode(c);
        if (ZH.equals(m) || EN.equals(m)) {
            return m;
        }
        return systemLang(c);
    }

    static String systemLang(Context c) {
        Locale l = Locale.getDefault();
        if (c != null) {
            Configuration cfg = c.getResources().getConfiguration();
            if (cfg.locale != null) {
                l = cfg.locale;
            }
        }
        return "zh".equals(l.getLanguage()) ? ZH : EN;
    }

    /** 手动选了语言就套上去；auto 原样返回。 */
    static Context wrap(Context base) {
        String m = mode(base);
        if (AUTO.equals(m) || base == null) {
            return base;
        }
        Locale l = new Locale(m);
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.setLocale(l);
        cfg.setLayoutDirection(l);
        return base.createConfigurationContext(cfg);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
