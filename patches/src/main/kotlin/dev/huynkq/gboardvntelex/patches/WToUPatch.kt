package dev.huynkq.gboardvntelex.patches

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import dev.huynkq.gboardvntelex.patches.shared.Constants.COMPATIBILITY_GBOARD
import dev.huynkq.gboardvntelex.patches.shared.Constants.EXTENSION_CLASS
import dev.huynkq.gboardvntelex.patches.shared.Constants.PEA_CLASS
import dev.huynkq.gboardvntelex.patches.shared.Constants.PEA_CONTEXT_FIELD
import dev.huynkq.gboardvntelex.patches.shared.Constants.PATCH_VERSION
import dev.huynkq.gboardvntelex.patches.shared.Constants.PREF_KEY
import dev.huynkq.gboardvntelex.patches.shared.Constants.SETTINGS_XML_PATH
import org.w3c.dom.Element

private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
private const val PREFERENCE_CATEGORY_TAG = "androidx.preference.PreferenceCategory"
private const val SWITCH_PREFERENCE_TAG = "SwitchPreferenceCompat"

/**
 * Adds a runtime switch at the bottom of Gboard's existing
 * "Correction & suggestions" page. The switch is a normal AndroidX
 * SwitchPreferenceCompat, so Gboard's own preference fragment persists it in
 * the package's default preference file (`<package>_preferences`), which
 * WToURuntime reads on every composing update.
 */
internal val wToUSettingsResourcePatch = resourcePatch(
    description = "Adds the Vietnamese Telex 'w to ư' toggle to the bottom of Correction & suggestions.",
) {
    compatibleWith(COMPATIBILITY_GBOARD)

    finalize {
        document(SETTINGS_XML_PATH).use { document ->
            val root = document.documentElement
            val existing = root.getElementsByTagName(SWITCH_PREFERENCE_TAG)
            for (i in 0 until existing.length) {
                val node = existing.item(i)
                if (node is Element && node.androidAttribute("key") == PREF_KEY) {
                    return@use
                }
            }

            val category = document.createElement(PREFERENCE_CATEGORY_TAG)
            category.setAndroidAttribute("key", "gboard_vn_telex_category")
            category.setAndroidAttribute("title", "Vietnamese Telex")

            val toggle = document.createElement(SWITCH_PREFERENCE_TAG)
            toggle.setAndroidAttribute("key", PREF_KEY)
            toggle.setAndroidAttribute("title", "w to ư")
            toggle.setAndroidAttribute(
                "summary",
                "Type w alone for ư; type ww for w. Only applies to Vietnamese Telex. Patch v$PATCH_VERSION.",
            )
            toggle.setAndroidAttribute("defaultValue", "true")
            toggle.setAndroidAttribute("persistent", "true")

            category.appendChild(toggle)
            // Keep the toggle at the bottom of Correction & suggestions.
            root.appendChild(category)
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
    description = "Adds a runtime switch in Gboard Settings → Correction & suggestions. " +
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
