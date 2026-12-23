package dev.huynkq.gboardvntelex.patches

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import dev.huynkq.gboardvntelex.patches.shared.Constants.COMPATIBILITY_GBOARD
import dev.huynkq.gboardvntelex.patches.shared.Constants.DEBUG_PREF_KEY
import dev.huynkq.gboardvntelex.patches.shared.Constants.EXTENSION_CLASS
import dev.huynkq.gboardvntelex.patches.shared.Constants.PEA_CLASS
import dev.huynkq.gboardvntelex.patches.shared.Constants.PEA_CONTEXT_FIELD
import dev.huynkq.gboardvntelex.patches.shared.Constants.PATCH_VERSION
import dev.huynkq.gboardvntelex.patches.shared.Constants.PREF_KEY
import dev.huynkq.gboardvntelex.patches.shared.Constants.SETTINGS_LEGACY_XML_PATH
import dev.huynkq.gboardvntelex.patches.shared.Constants.SETTINGS_XML_PATH
import dev.huynkq.gboardvntelex.patches.shared.Constants.TELEX_SCREEN_XML_PATH
import org.w3c.dom.Element

private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
private const val SWITCH_PREFERENCE_TAG = "SwitchPreferenceCompat"
private const val HEADER_PREFERENCE_TAG =
    "com.google.android.libraries.inputmethod.settings.widget.HeaderPreference"
private const val TELEX_FRAGMENT =
    "com.google.android.apps.inputmethod.latin.preference.WritingToolsPiOverrideSettingsFragment"
private const val TELEX_HEADER_KEY = "gboard_vn_telex_header"
private const val TELEX_SCREEN_KEY = "gboard_vn_telex_settings"
private const val TELEX_VERSION_KEY = "gboard_vn_telex_version"
private const val FOOTER_PREFERENCE_TAG = "com.android.settingslib.widget.FooterPreference"

/**
 * Adds a top-level "Telex" entry to Gboard Settings (same level as
 * Correction & suggestions) and replaces an unused Gboard preference screen
 * with the Telex page: patch version, the w -> ư runtime switch, and a debug
 * logging switch. The switches are normal AndroidX SwitchPreferenceCompat
 * entries, so Gboard persists them in the package's default preference file
 * (`<package>_preferences`), which WToURuntime reads on every diff.
 */
internal val wToUSettingsResourcePatch = resourcePatch(
    description = "Adds a top-level Telex settings menu with version, w to ư toggle, and debug logging.",
) {
    compatibleWith(COMPATIBILITY_GBOARD)

    finalize {
        document(TELEX_SCREEN_XML_PATH).use { document ->
            val root = document.documentElement
            while (root.hasChildNodes()) {
                root.removeChild(root.firstChild)
            }
            root.setAndroidAttribute("title", "Telex")
            root.setAndroidAttribute("key", TELEX_SCREEN_KEY)

            val version = document.createElement("Preference")
            version.setAndroidAttribute("key", TELEX_VERSION_KEY)
            version.setAndroidAttribute("title", "Version")
            version.setAndroidAttribute("summary", PATCH_VERSION)
            version.setAndroidAttribute("persistent", "false")
            version.setAndroidAttribute("selectable", "false")
            root.appendChild(version)

            val toggle = document.createElement(SWITCH_PREFERENCE_TAG)
            toggle.setAndroidAttribute("key", PREF_KEY)
            toggle.setAndroidAttribute("title", "w to ư")
            toggle.setAndroidAttribute(
                "summary",
                "Type w alone for ư; type ww for w. Only applies to Vietnamese Telex.",
            )
            toggle.setAndroidAttribute("defaultValue", "true")
            toggle.setAndroidAttribute("persistent", "true")
            root.appendChild(toggle)

            val debug = document.createElement(SWITCH_PREFERENCE_TAG)
            debug.setAndroidAttribute("key", DEBUG_PREF_KEY)
            debug.setAndroidAttribute("title", "Debug logging")
            debug.setAndroidAttribute(
                "summary",
                "Log Gboard text-field diffs to clipboard for troubleshooting.",
            )
            debug.setAndroidAttribute("defaultValue", "false")
            debug.setAndroidAttribute("persistent", "true")
            root.appendChild(debug)
        }

        // Place Telex at the bottom of both the modern and legacy settings
        // homepages, alongside whichever patches (for example GboardWu's
        // "Patches" entry) were already appended there.
        listOf(SETTINGS_XML_PATH, SETTINGS_LEGACY_XML_PATH).forEach { settingsPath ->
            document(settingsPath).use { document ->
                val root = document.documentElement
                val headers = root.getElementsByTagName(HEADER_PREFERENCE_TAG)
                for (i in 0 until headers.length) {
                    val node = headers.item(i)
                    if (node is Element && node.androidAttribute("key") == TELEX_HEADER_KEY) {
                        return@use
                    }
                }

                val header = document.createElement(HEADER_PREFERENCE_TAG)
                header.setAndroidAttribute("persistent", "false")
                header.setAndroidAttribute("title", "Telex")
                header.setAndroidAttribute("key", TELEX_HEADER_KEY)
                header.setAndroidAttribute("fragment", TELEX_FRAGMENT)
                copyExistingIcon(header, root)

                val childElements = (0 until root.childNodes.length)
                    .map { root.childNodes.item(it) }
                    .filterIsInstance<Element>()
                val footer = childElements
                    .firstOrNull { it.tagName == FOOTER_PREFERENCE_TAG }
                // Insert at the very bottom, after the last category (and after
                // entries other patches append there, such as GboardWu's
                // "Patches" row) but before the footer.
                if (footer != null) {
                    root.insertBefore(header, footer)
                } else {
                    root.appendChild(header)
                }
            }
        }
    }
}

/**
 * Public Morphe patch.
 *
 * The transform runs at the start of Gboard's InputContextProxy text-field
 * diff method (gcm.B), before Gboard turns the diff into an InputConnection
 * edit. It keeps a stateful whole-word view of the incremental native diffs
 * and rewrites the diff when earlier characters must change (for example
 * hwongw -> hương and ww -> w). When no change is needed, the original diff
 * is passed through untouched.
 *
 * InputBundle pea.E/pea.v/pea.C and the constructor only capture the
 * application context and current IME definition for the runtime transform.
 */
@Suppress("unused")
val gboardVietnameseTelexWToUPatch = bytecodePatch(
    name = "Vietnamese Telex: w → ư",
    description = "Adds a Telex menu in Gboard Settings with a runtime switch for w → ư. " +
        "When enabled for Vietnamese Telex, a standalone w types ư and ww types a literal w, " +
        "while preserving Gboard's normal Telex rules (uw → ư, ow → ơ, aw → ă, tones, ...). " +
        "Targets the same Gboard version as GboardWu 5.1.x. For a safe side-by-side install, " +
        "select GboardWu's Package Rename and Add Gboard Signature Bypass together with this patch " +
        "on a clean Gboard APK.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_GBOARD)
    dependsOn(wToUSettingsResourcePatch)
    extendWith("extensions/extension.mpe")

    execute {
        val peaClass = mutableClassDefBy(PEA_CLASS)

        // Capture context/IME early (InputBundle constructor) and again at its
        // text methods as a cheap safety net. Gboard's own InputContext tracker
        // must keep seeing raw text, so no text is rewritten at these points.
        injectCapture(peaClass, "E", listOf("Ljava/lang/CharSequence;", "I", "Ljava/lang/Object;"))
        injectCapture(peaClass, "v", listOf("Ljava/lang/CharSequence;", "I", "Z"))
        injectCapture(peaClass, "C", listOf("I", "I", "Ljava/lang/CharSequence;", "Z", "Z"))
        injectPeaConstructorCapture(peaClass)
        injectInputStartReset()

        // Rewrite the incremental text-field diff in InputContextProxy.B using
        // whole-word state, before Gboard computes the InputConnection delta.
        // Gboard often emits typing as one-character deltas, so transforming
        // each diff fragment alone would treat every w independently and break
        // ww escapes / w horns that need the surrounding word.
        injectGcmDiffTransform()
        injectEmojiShareDiagnostics()
    }
}

private fun findMethod(
    owner: MutableClass,
    className: String,
    methodName: String,
    parameterTypes: List<String>,
): MutableMethod {
    return owner.methods.firstOrNull { candidate ->
        candidate.name == methodName &&
            candidate.parameterTypes.map { it.toString() } == parameterTypes
    } ?: error(
        "Gboard target mismatch: $className->$methodName(${parameterTypes.joinToString()}) not found",
    )
}

private fun injectCapture(
    peaClass: MutableClass,
    methodName: String,
    parameterTypes: List<String>,
) {
    val method = findMethod(peaClass, PEA_CLASS, methodName, parameterTypes)
    val implementation = method.implementation
        ?: error("Gboard target mismatch: $PEA_CLASS->$methodName has no bytecode")
    if (implementation.instructions.any { it.toString().contains("captureContext") }) return

    // v0 is unused at the entry of pea.E/pea.v/pea.C.
    method.addInstructions(
        0,
        """
            iget-object v0, p0, $PEA_CLASS->$PEA_CONTEXT_FIELD:Landroid/content/Context;
            invoke-static {v0, p0}, $EXTENSION_CLASS->captureContext(Landroid/content/Context;Ljava/lang/Object;)V
        """.trimIndent(),
    )
}

private fun injectPeaConstructorCapture(peaClass: MutableClass) {
    val method = findMethod(
        peaClass,
        PEA_CLASS,
        "<init>",
        listOf(
            "Landroid/content/Context;",
            "Lpeb;",
            "Lcom/google/android/libraries/inputmethod/metadata/ImeDef;",
        ),
    )
    val implementation = method.implementation
        ?: error("Gboard target mismatch: $PEA_CLASS-><init> has no bytecode")
    if (implementation.instructions.any { it.toString().contains("captureContext") }) return

    // Insert after Object.<init> so p0 is initialized.
    method.addInstructions(
        1,
        "invoke-static {p1, p0}, $EXTENSION_CLASS->captureContext(Landroid/content/Context;Ljava/lang/Object;)V",
    )
}

private fun BytecodePatchContext.injectGcmDiffTransform() {
    val owner = mutableClassDefBy("Lgcm;")
    val method = findMethod(
        owner,
        "Lgcm;",
        "B",
        listOf("Lzdz;", "J", "Lqjx;"),
    )
    val implementation = method.implementation
        ?: error("Gboard target mismatch: Lgcm;->B has no bytecode")
    if (implementation.instructions.any { it.toString().contains("transformTextFieldDiff") }) return

    // p1 is the zdz text-field diff. The runtime mutates its zgx string
    // fields (c/d/e/f/g/h/i/j) in place before Gboard reads them below.
    method.addInstructions(
        0,
        "invoke-static {p1}, $EXTENSION_CLASS->transformTextFieldDiff(Ljava/lang/Object;)V",
    )
}

private fun Element.androidAttribute(localName: String): String? {
    val namespaced = getAttributeNS(ANDROID_NS, localName)
    if (namespaced.isNotBlank()) return namespaced
    return getAttribute("android:$localName").takeIf { it.isNotBlank() }
}

private fun Element.setAndroidAttribute(localName: String, value: String) {
    setAttributeNS(ANDROID_NS, "android:$localName", value)
}

private fun BytecodePatchContext.injectInputStartReset() {
    val owner = mutableClassDefBy("Lpfw;")
    val method = findMethod(
        owner,
        "Lpfw;",
        "j",
        listOf("Landroid/content/Context;", "Landroid/view/inputmethod/EditorInfo;", "Z"),
    )
    val implementation = method.implementation
        ?: error("Gboard target mismatch: Lpfw;->j has no bytecode")
    if (implementation.instructions.any { it.toString().contains("resetWordState") }) return
    method.addInstructions(
        0,
        "invoke-static {}, $EXTENSION_CLASS->resetWordState()V",
    )
}

private fun copyExistingIcon(header: Element, root: Element) {
    // Prefer the Correction & suggestions icon, otherwise any existing icon,
    // so the bottom Telex row aligns with the other settings rows.
    val all = root.getElementsByTagName("*")
    var fallback: String? = null
    for (i in 0 until all.length) {
        val element = all.item(i) as? Element ?: continue
        val icon = element.androidAttribute("icon")?.takeIf { it.isNotBlank() } ?: continue
        if (element.androidAttribute("fragment")?.endsWith(".CorrectionSettingsFragment") == true) {
            header.setAndroidAttribute("icon", icon)
            return
        }
        if (fallback == null && element.tagName == HEADER_PREFERENCE_TAG) {
            fallback = icon
        }
    }
    if (fallback != null) {
        header.setAndroidAttribute("icon", fallback)
    }
}

private fun BytecodePatchContext.injectEmojiShareDiagnostics() {
    // Debug-only diagnostics for Emoji Kitchen / sticker image share failures.
    val responseClass = mutableClassDefBy("Lgtl;")
    val responseMethod = findMethod(
        responseClass,
        "Lgtl;",
        "b",
        listOf("Landroid/content/Context;", "Lmrd;"),
    )
    val responseImpl = responseMethod.implementation
        ?: error("Gboard target mismatch: Lgtl;->b has no bytecode")
    if (responseImpl.instructions.none { it.toString().contains("debugEmojiShareError") }) {
        responseMethod.addInstructions(
            0,
            "invoke-static {p1, p0}, $EXTENSION_CLASS->debugEmojiShareError(Landroid/content/Context;Ljava/lang/Object;)V",
        )
    }

    val workerClass = mutableClassDefBy("Lgtn;")
    val workerMethod = findMethod(
        workerClass,
        "Lgtn;",
        "apply",
        listOf("Ljava/lang/Object;"),
    )
    val workerImpl = workerMethod.implementation
        ?: error("Gboard target mismatch: Lgtn;->apply has no bytecode")
    if (workerImpl.instructions.none { it.toString().contains("debugThrowable") }) {
        workerMethod.addInstructions(
            0,
            "invoke-static {p1}, $EXTENSION_CLASS->debugThrowable(Ljava/lang/Object;)V",
        )
    }
}
