package dev.huynkq.gboardvntelex.extension;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Entry point called from Gboard's InputBundle {@code pea} when it sends
 * composing or committed text to the InputConnection.
 *
 * <p>The runtime toggle lives in Gboard's own settings page
 * (Correction &amp; suggestions) and is persisted in the default AndroidX
 * preference file of the (patched) Gboard package. The transform is only
 * active while the current keyboard language is Vietnamese; English, VNI and
 * all other layouts pass through untouched.
 */
public final class WToURuntime {
    /** Must match the preference key injected into res/xml/setting_correction.xml. */
    public static final String PREF_KEY = "gboard_vn_telex_w_to_u";

    private WToURuntime() {
    }

    /**
     * Called by injected bytecode at the entry of pea.E, pea.v and pea.C.
     * Never throws: any failure leaves Gboard's original text unchanged.
     */
    public static CharSequence transform(CharSequence text, Context context, Object pea) {
        if (text == null || text.length() == 0) return text;
        try {
            if (!WToUTransform.needsTransform(text.toString())) return text;
            if (context == null) return text;
            if (!isToggleEnabled(context)) return text;
            if (!isVietnameseKeyboard(context, pea)) return text;

            String raw = text.toString();
            String transformed = WToUTransform.transform(raw);
            if (transformed.equals(raw)) return text;
            return transformed;
        } catch (Throwable ignored) {
            return text;
        }
    }

    public static boolean isToggleEnabled(Context context) {
        Context appContext = context.getApplicationContext();
        if (appContext == null) appContext = context;
        SharedPreferences preferences = appContext.getSharedPreferences(
                appContext.getPackageName() + "_preferences", Context.MODE_PRIVATE);
        return preferences.getBoolean(PREF_KEY, true);
    }

    /**
     * The system's current IME subtype is authoritative and is available on
     * Android 9+. Gboard's own ImeDef locale is used as a fallback (and on
     * older releases). If neither can be read, leave the text unchanged.
     */
    private static boolean isVietnameseKeyboard(Context context, Object pea) {
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                InputMethodManager imm = (InputMethodManager) context.getSystemService(
                        Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    InputMethodSubtype subtype = imm.getCurrentInputMethodSubtype();
                    if (subtype != null) {
                        String tag = subtype.getLanguageTag();
                        if (tag == null || tag.isEmpty()) {
                            tag = subtype.getLocale();
                        }
                        if (tag != null) {
                            return tag.equals("vi") || tag.startsWith("vi-") || tag.startsWith("vi_");
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Fall through to Gboard's ImeDef locale.
            }
        }

        Locale locale = PeaLocale.read(pea);
        return locale != null && "vi".equals(locale.getLanguage());
    }

    /**
     * Reads the current IME locale from Gboard's InputBundle -> ImeDef object.
     * The target APK version is pinned by the patch compatibility, so the
     * obfuscated class/member names are stable for this patch build. Members
     * are located by shape where possible instead of assuming every name.
     */
    private static final class PeaLocale {
        private static volatile boolean resolved;
        private static volatile Field imeDefField;
        private static volatile Field localeProviderField;
        private static volatile Method localeMethod;

        private PeaLocale() {
        }

        private static Locale read(Object pea) {
            if (pea == null) return null;
            resolve(pea.getClass());
            Field defField = imeDefField;
            Field providerField = localeProviderField;
            Method method = localeMethod;
            if (defField == null || providerField == null || method == null) return null;
            try {
                Object imeDef = defField.get(pea);
                if (imeDef == null) return null;
                Object provider = providerField.get(imeDef);
                if (provider == null) return null;
                Object locale = method.invoke(provider);
                return locale instanceof Locale ? (Locale) locale : null;
            } catch (Throwable ignored) {
                return null;
            }
        }

        private static synchronized void resolve(Class<?> peaClass) {
            if (resolved) return;
            resolved = true;
            try {
                // Target APK layout (Gboard 18.8.3.1022711984):
                //   pea.h    = ImeDef
                //   ImeDef.f = locale provider (skw) with Locale t()
                // ImeDef has another skw field (A), so the field name matters here.
                Field imeDef = peaClass.getDeclaredField("h");
                imeDef.setAccessible(true);
                if (isImeDef(imeDef.getType())) {
                    Field provider = imeDef.getType().getDeclaredField("f");
                    provider.setAccessible(true);
                    Method method = localeMethodOn(provider.getType());
                    if (method != null) {
                        imeDefField = imeDef;
                        localeProviderField = provider;
                        localeMethod = method;
                    }
                }
            } catch (Throwable ignored) {
                // Keep the InputMethodManager fallback in isVietnameseKeyboard().
                imeDefField = null;
                localeProviderField = null;
                localeMethod = null;
            }
        }

        private static boolean isImeDef(Class<?> type) {
            return "com.google.android.libraries.inputmethod.metadata.ImeDef".equals(type.getName());
        }

        private static Method localeMethodOn(Class<?> type) {
            try {
                Method method = type.getDeclaredMethod("t");
                method.setAccessible(true);
                return Locale.class.equals(method.getReturnType()) ? method : null;
            } catch (Throwable ignored) {
                return null;
            }
        }
    }
}
