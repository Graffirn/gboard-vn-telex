package dev.huynkq.gboardvntelex.extension;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Runtime entry point called from Gboard's InputContextProxy ({@code gcm.B})
 * for every text-field diff.
 *
 * <p>The runtime toggles live in Gboard's own settings page (Telex)
 * and are persisted in the default AndroidX preference file of the
 * (patched) Gboard package. The transform is only
 * active while the current keyboard language is Vietnamese; English, VNI and
 * all other layouts pass through untouched.
 */
public final class WToURuntime {
    /** Must match the preference keys in the patched Telex settings screen. */
    public static final String PREF_KEY = "gboard_vn_telex_w_to_u";
    public static final String DEBUG_PREF_KEY = "gboard_vn_telex_debug_log";
    private static final String DEBUG_HEADER = "Telex debug 1.0.19\n";

    private static volatile Context appContext;
    private static volatile Object inputBundle;
    private static final WToUDiffTransformer DIFF_TRANSFORMER = new WToUDiffTransformer();

    private static volatile boolean prefsResolved;
    private static volatile SharedPreferences devicePreferences;
    private static volatile SharedPreferences credentialPreferences;
    private static volatile boolean debugLogHasContent;
    private static volatile boolean toggleEnabledCache = true;
    private static volatile boolean debugEnabledCache = false;
    private static volatile Object localePeaCache;
    private static volatile boolean localeCacheResolved;
    private static volatile boolean localeVietnameseCache;
    private static final SharedPreferences.OnSharedPreferenceChangeListener PREFS_LISTENER =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override
                public void onSharedPreferenceChanged(SharedPreferences preferences, String key) {
                    refreshCachedSettings();
                }
            };

    private static volatile boolean fieldsResolved;
    private static volatile Field zdzDiffField;
    private static volatile Field diffC;
    private static volatile Field diffD;
    private static volatile Field diffE;
    private static volatile Field diffF;
    private static volatile Field diffG;
    private static volatile Field diffH;
    private static volatile Field diffI;
    private static volatile Field diffJ;

    private WToURuntime() {
    }

    /**
     * Called at the entry of Gboard's InputBundle text methods (pea.E/pea.v/pea.C)
     * and constructor purely to remember the application context and current
     * InputBundle for the diff transform and locale fallback.
     */
    public static void captureContext(Context context, Object pea) {
        try {
            if (context != null) {
                Context application = context.getApplicationContext();
                appContext = application != null ? application : context;
            }
            if (pea != null) inputBundle = pea;
            if (appContext != null) resolvePreferences(appContext);
        } catch (Throwable ignored) {
            // Keep the previous values; transformTextFieldDiff() is fail-open.
        }
    }

    /** Clears the tracked word when Gboard starts input on a new editor/field. */
    public static void resetWordState() {
        DIFF_TRANSFORMER.reset();
    }

    /**
     * Called at the entry of {@code gcm.B(Lzdz;JLqjx;)V} before Gboard reads
     * the text diff. Mutates the diff's zgx string fields in place when the
     * current word needs a whole-word w transform, including edits to earlier
     * characters (for example {@code hwongw} -> {@code hương}).
     *
     * <p>Never throws: any failure leaves Gboard's original diff unchanged.
     */
    public static void transformTextFieldDiff(Object zdz) {
        Context context = appContext;
        if (context == null) {
            DIFF_TRANSFORMER.reset();
            return;
        }

        boolean debug = isDebugEnabled(context);
        if (!debug) {
            if (debugLogHasContent) {
                clearDebugLog();
            }
            // Fast off path: when the toggle is off (or the keyboard is not
            // Vietnamese), skip reflection/field extraction and all text work.
            if (!isToggleEnabled(context) || !isVietnameseKeyboard(context, inputBundle)) {
                DIFF_TRANSFORMER.reset();
                return;
            }
        }

        try {
            if (zdz == null) {
                DIFF_TRANSFORMER.reset();
                return;
            }
            if (!fieldsResolved) {
                resolveFields(zdz.getClass());
            }
            if (zdzDiffField == null) {
                DIFF_TRANSFORMER.reset();
                return;
            }
            Object diff = zdzDiffField.get(zdz);
            if (diff == null) {
                DIFF_TRANSFORMER.reset();
                return;
            }

            String c = (String) diffC.get(diff);
            String e = (String) diffE.get(diff);
            if (!debug && c.isEmpty() && e.isEmpty()) {
                // All-empty/hidden-only diff: reset without reading the other
                // fields via reflection (common on backspace of cleared words).
                DIFF_TRANSFORMER.reset();
                return;
            }
            String d = (String) diffD.get(diff);
            String f = (String) diffF.get(diff);
            String g = (String) diffG.get(diff);
            String h = (String) diffH.get(diff);
            String i = (String) diffI.get(diff);
            String j = (String) diffJ.get(diff);

            if (debug) {
                debugLog(context, "D c=[" + c + "] d=[" + d + "] e=[" + e + "] f=[" + f
                        + "] g=[" + g + "] h=[" + h + "] i=[" + i + "] j=[" + j + "]");
            }

            if (!isToggleEnabled(context) || !isVietnameseKeyboard(context, inputBundle)) {
                DIFF_TRANSFORMER.reset();
                if (debug) {
                    debugLog(context, "S off/non-vi " + DIFF_TRANSFORMER.debugState());
                }
                return;
            }

            WToUDiffTransformer.Result result = DIFF_TRANSFORMER.apply(c, d, e, f, g, h, i, j);
            if (debug) {
                debugLog(context, "R c=[" + result.c + "] e=[" + result.e + "] mod=" + result.modified
                        + " " + DIFF_TRANSFORMER.debugState());
            }
            if (!result.modified) return;

            diffC.set(diff, result.c);
            diffD.set(diff, result.d);
            diffE.set(diff, result.e);
            diffG.set(diff, result.g);
        } catch (Throwable ignored) {
            DIFF_TRANSFORMER.reset();
        }
    }

    /** Diagnostic for Emoji Kitchen / sticker image share failures (debug only). */
    public static void debugEmojiShareError(Context context, Object response) {
        try {
            if (context == null || !isDebugEnabled(context)) return;
            String result = "null";
            if (response != null) {
                Field field = response.getClass().getDeclaredField("d");
                field.setAccessible(true);
                Object value = field.get(response);
                result = String.valueOf(value);
            }
            debugLog(context, "E emoji-share result=[" + sanitizeDebug(result) + "]");
        } catch (Throwable ignored) {
        }
    }

    /** Diagnostic for exceptions caught by Gboard's image share pipeline (debug only). */
    public static void debugThrowable(Object value) {
        try {
            if (!(value instanceof Throwable)) return;
            Context context = appContext;
            if (context == null || !isDebugEnabled(context)) return;
            Throwable throwable = (Throwable) value;
            String message = throwable.getClass().getName() + ": " + throwable.getMessage();
            debugLog(context, "E exception " + sanitizeDebug(message));
        } catch (Throwable ignored) {
        }
    }

    private static String sanitizeDebug(String value) {
        if (value == null) return "";
        String clean = value.replace('\n', ' ').replace('\r', ' ');
        return clean.length() > 110 ? clean.substring(0, 110) + "..." : clean;
    }

    private static final StringBuilder DEBUG_LOG = new StringBuilder();

    private static synchronized void clearDebugLog() {
        if (DEBUG_LOG.length() > 0) {
            DEBUG_LOG.setLength(0);
        }
        debugLogHasContent = false;
    }

    private static synchronized void debugLog(Context context, String line) {
        if (line == null || line.length() > 160 || line.indexOf('\n') >= 0) return;
        DEBUG_LOG.append(line).append('\n');
        debugLogHasContent = true;
        if (DEBUG_LOG.length() > 4000) {
            DEBUG_LOG.delete(0, DEBUG_LOG.length() - 4000);
        }
        try {
            ClipboardManager clipboard = (ClipboardManager) context.getSystemService(
                    Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText(
                        "telex_debug", DEBUG_HEADER + DEBUG_LOG));
            }
        } catch (Throwable ignored) {
        }
    }

    private static synchronized boolean resolveFields(Class<?> zdzClass) {
        if (fieldsResolved) {
            return zdzDiffField != null && diffC != null;
        }
        fieldsResolved = true;
        try {
            // Target APK layout (Gboard 18.8.3.1022711984):
            //   zdz.d -> zgx ; zgx.c/d/e/f/g/h/i/j are its diff strings.
            Field zdzDiff = zdzClass.getDeclaredField("d");
            zdzDiff.setAccessible(true);
            Class<?> diffClass = zdzDiff.getType();

            Field c = stringField(diffClass, "c");
            Field d = stringField(diffClass, "d");
            Field e = stringField(diffClass, "e");
            Field f = stringField(diffClass, "f");
            Field g = stringField(diffClass, "g");
            Field h = stringField(diffClass, "h");
            Field i = stringField(diffClass, "i");
            Field j = stringField(diffClass, "j");
            if (c == null || d == null || e == null || f == null
                    || g == null || h == null || i == null || j == null) {
                return false;
            }

            zdzDiffField = zdzDiff;
            diffC = c;
            diffD = d;
            diffE = e;
            diffF = f;
            diffG = g;
            diffH = h;
            diffI = i;
            diffJ = j;
            return true;
        } catch (Throwable ignored) {
            zdzDiffField = null;
            return false;
        }
    }

    private static Field stringField(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            if (field.getType() != String.class) return null;
            field.setAccessible(true);
            return field;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean isDebugEnabled(Context context) {
        resolvePreferences(context);
        return debugEnabledCache;
    }

    public static boolean isToggleEnabled(Context context) {
        resolvePreferences(context);
        return toggleEnabledCache;
    }

    /**
     * Gboard's InputBundle may hold a device-protected context while the
     * Settings UI writes preferences through its own (credential-protected)
     * context, or vice versa. Check both storage areas and use whichever
     * actually contains the key.
     */
    private static void resolvePreferences(Context context) {
        if (prefsResolved) return;
        synchronized (WToURuntime.class) {
            if (prefsResolved) return;
            try {
                Context appContext = context.getApplicationContext();
                if (appContext == null) appContext = context;
                String prefFile = appContext.getPackageName() + "_preferences";

                Context deviceContext;
                Context credentialContext;
                if (Build.VERSION.SDK_INT >= 24) {
                    if (appContext.isDeviceProtectedStorage()) {
                        deviceContext = appContext;
                        credentialContext = createCredentialProtectedContext(appContext);
                    } else {
                        deviceContext = appContext.createDeviceProtectedStorageContext();
                        credentialContext = appContext;
                    }
                } else {
                    deviceContext = appContext;
                    credentialContext = appContext;
                }
                if (deviceContext != null) {
                    devicePreferences = deviceContext.getSharedPreferences(
                            prefFile, Context.MODE_PRIVATE);
                }
                if (credentialContext != null) {
                    credentialPreferences = credentialContext.getSharedPreferences(
                            prefFile, Context.MODE_PRIVATE);
                }
                SharedPreferences device = devicePreferences;
                if (device != null) {
                    device.registerOnSharedPreferenceChangeListener(PREFS_LISTENER);
                }
                SharedPreferences credential = credentialPreferences;
                if (credential != null && credential != device) {
                    credential.registerOnSharedPreferenceChangeListener(PREFS_LISTENER);
                }
            } catch (Throwable ignored) {
                devicePreferences = null;
                credentialPreferences = null;
            }
            refreshCachedSettings();
            prefsResolved = true;
        }
    }

    private static void refreshCachedSettings() {
        try {
            debugEnabledCache = readDirectBoolean(DEBUG_PREF_KEY, false);
            toggleEnabledCache = readDirectBoolean(PREF_KEY, true);
        } catch (Throwable ignored) {
            // Keep the previous cached settings.
        }
    }

    private static boolean readDirectBoolean(String key, boolean defaultValue) {
        SharedPreferences device = devicePreferences;
        if (device != null && device.contains(key)) {
            return device.getBoolean(key, defaultValue);
        }
        SharedPreferences credential = credentialPreferences;
        if (credential != null && credential.contains(key)) {
            return credential.getBoolean(key, defaultValue);
        }
        return defaultValue;
    }

    private static Context createCredentialProtectedContext(Context context) {
        try {
            Method method = Context.class.getMethod("createCredentialProtectedStorageContext");
            Object result = method.invoke(context);
            return result instanceof Context ? (Context) result : context;
        } catch (Throwable ignored) {
            return context;
        }
    }

    /**
     * The system's current IME subtype is authoritative and is available on
     * Android 9+. Gboard's own ImeDef locale is used as a fallback (and on
     * older releases). If neither can be read, leave the text unchanged.
     */
    private static boolean isVietnameseKeyboard(Context context, Object pea) {
        if (localeCacheResolved && pea != null && localePeaCache == pea) {
            return localeVietnameseCache;
        }
        boolean result = isVietnameseKeyboardUncached(context, pea);
        if (pea != null) {
            localePeaCache = pea;
            localeVietnameseCache = result;
            localeCacheResolved = true;
        }
        return result;
    }

    private static boolean isVietnameseKeyboardUncached(Context context, Object pea) {
        // Prefer Gboard's in-memory ImeDef locale: no InputMethodManager
        // binder call on the typing hot path.
        Locale locale = PeaLocale.read(pea);
        if (locale != null) {
            return "vi".equals(locale.getLanguage());
        }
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
                // Leave the transform off if the locale cannot be determined.
            }
        }
        return false;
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
