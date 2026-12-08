package com.bkggds.denclipvault;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.text.format.DateUtils;

import java.util.regex.Pattern;

/** Small helpers: clipboard, content-type detection, colours, dp. */
final class U {

    private U() {}

    /** Palette shared by folder chips, dots and new folders. */
    static final int[] FOLDER_COLORS = {
            0xFF4F46E5, 0xFF0284C7, 0xFF7C3AED, 0xFFDB2777,
            0xFFDC2626, 0xFFEA580C, 0xFFB45309, 0xFF16A34A,
    };

    static final String TEXT = "TEXT";
    static final String LINK = "LINK";
    static final String EMAIL = "EMAIL";
    static final String PHONE = "PHONE";
    static final String OTP = "OTP";
    static final String CODE = "CODE";

    private static final Pattern URL = Pattern.compile("^(https?://|www\\.)\\S+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DOMAIN = Pattern.compile("^[a-z0-9-]+(\\.[a-z0-9-]{2,})+([/?#]\\S*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern MAIL = Pattern.compile("^[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+$");
    private static final Pattern TEL = Pattern.compile("^\\+?[\\d\\s().-]{8,18}$");
    private static final Pattern PIN = Pattern.compile("^\\d{4,8}$");
    private static final Pattern CODE_RE = Pattern.compile("^[A-Za-z0-9._~+/=-]{6,64}$");

    // ------------------------------------------------------------------ clipboard

    /** Android 10+ returns null unless this app is focused or is the default IME. */
    static String readClipboard(Context c) {
        ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null) return null;
        ClipData clip = cm.getPrimaryClip();
        if (clip.getItemCount() == 0) return null;
        CharSequence cs = clip.getItemAt(0).coerceToText(c);
        if (cs == null) return null;
        String s = cs.toString().trim();
        return s.isEmpty() ? null : s;
    }

    static boolean copyClipboard(Context c, String text) {
        ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return false;
        try {
            cm.setPrimaryClip(ClipData.newPlainText(c.getString(R.string.clip_label), text));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // -------------------------------------------------------------------- types

    static String detectType(String raw) {
        if (raw == null) return TEXT;
        String s = raw.trim();
        if (s.isEmpty()) return TEXT;
        if (URL.matcher(s).matches()) return LINK;
        if (!s.contains(" ") && DOMAIN.matcher(s).matches()) return LINK;
        if (MAIL.matcher(s).matches()) return EMAIL;
        if (PIN.matcher(s).matches()) return OTP;
        int digits = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isDigit(s.charAt(i))) digits++;
        if (TEL.matcher(s).matches() && digits >= 8) return PHONE;
        boolean letter = false, digit = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isLetter(ch)) letter = true;
            if (Character.isDigit(ch)) digit = true;
        }
        if (CODE_RE.matcher(s).matches() && letter && digit) return CODE;
        return TEXT;
    }

    static String typeLabel(Context c, String type) {
        if (LINK.equals(type)) return c.getString(R.string.type_link);
        if (EMAIL.equals(type)) return c.getString(R.string.type_email);
        if (PHONE.equals(type)) return c.getString(R.string.type_phone);
        if (OTP.equals(type)) return c.getString(R.string.type_otp);
        if (CODE.equals(type)) return c.getString(R.string.type_code);
        return c.getString(R.string.type_text);
    }

    /** Accent colour for a content type, tuned for the current light/dark theme. */
    static int typeColor(Context c, String type) {
        boolean night = (c.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (LINK.equals(type)) return night ? 0xFF38BDF8 : 0xFF0284C7;
        if (OTP.equals(type)) return night ? 0xFFFBBF24 : 0xFFB45309;
        if (CODE.equals(type)) return night ? 0xFF22D3EE : 0xFF0E7490;
        if (EMAIL.equals(type) || PHONE.equals(type)) return night ? 0xFFA78BFA : 0xFF6D28D9;
        return c.getColor(R.color.text_dim);
    }

    // --------------------------------------------------------------------- misc

    static String relativeTime(long ts) {
        return DateUtils.getRelativeTimeSpanString(
                ts, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE).toString();
    }

    static int dp(Context c, float value) {
        return (int) (value * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static GradientDrawable rounded(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    static GradientDrawable stroked(int fill, int stroke, float radiusPx, int strokeWidthPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        d.setStroke(strokeWidthPx, stroke);
        return d;
    }

    static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    static boolean accessibilityEnabled(Context c) {
        ComponentName expected = new ComponentName(c, ClipboardA11yService.class);
        String enabled;
        try {
            enabled = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        } catch (Throwable t) {
            return false;
        }
        if (enabled == null) return false;
        String[] split = enabled.split(":");
        for (String s : split) {
            ComponentName cn = ComponentName.unflattenFromString(s);
            if (expected.equals(cn)) return true;
        }
        return false;
    }

    static String folderName(java.util.Map<Long, String> names, Long id) {
        if (id == null) return "Không thư mục";
        String n = names.get(id);
        return n != null ? n : "Không thư mục";
    }
}
