package dev.huynkq.gboardvntelex.patches

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import dev.huynkq.gboardvntelex.patches.shared.Constants.COMPATIBILITY_GBOARD
import dev.huynkq.gboardvntelex.patches.shared.Constants.EXTENSION_CLASS
import dev.huynkq.gboardvntelex.patches.shared.Constants.PEA_CLASS
import dev.huynkq.gboardvntelex.patches.shared.Constants.PEA_CONTEXT_FIELD
import dev.huynkq.gboardvntelex.patches.shared.Constants.PREF_KEY
import dev.huynkq.gboardvntelex.patches.shared.Constants.SETTINGS_XML_PATH
import org.w3c.dom.Element

private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
private const val PREFERENCE_CATEGORY_TAG = "androidx.preference.PreferenceCategory"
private const val SWITCH_PREFERENCE_TAG = "SwitchPreferenceCompat"

/**
 * Adds a runtime switch directly to Gboard's existing "Correction & suggestions"
 * page. The switch is a normal AndroidX SwitchPreferenceCompat, so Gboard's
 * own preference fragment persists it in the package's default preference file
 * (`<package>_preferences`), which WToURuntime reads on every composing update.
 */
internal val wToUSettingsResourcePatch = resourcePatch(
    description = "Adds the Vietnamese Telex 'w → ư' toggle to Correction & suggestions.",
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
            toggle.setAndroidAttribute("title", "w → ư (Telex)")
            toggle.setAndroidAttribute(
                "summary",
                "Type w alone for ư; type ww for w. Only applies to Vietnamese Telex.",
            )
            toggle.setAndroidAttribute("defaultValue", "true")
            toggle.setAndroidAttribute("persistent", "true")

            category.appendChild(toggle)
            // Put the shortcut at the top of Correction & suggestions so it is
            // visible without scrolling past all Google correction categories.
            root.insertBefore(category, root.firstChild)
        }
    }
}

/**
 * Public Morphe patch. Only hooks the InputBundle methods through which the
 * input logic sends composing/committed text to the InputConnection:
 *
 * - pea.E(CharSequence, int, Object)  -> setComposingText / setComposingText with attributes
 * - pea.v(CharSequence, int, boolean) -> commitText / commitAutoCorrection
 * - pea.C(int, int, CharSequence, boolean, boolean) -> replaceText
 *
 * The extension returns the original CharSequence when the toggle is off, the
 * keyboard is not Vietnamese, or no standalone w is present.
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

        injectTextTransform(
            peaClass = peaClass,
            methodName = "E",
            parameterTypes = listOf("Ljava/lang/CharSequence;", "I", "Ljava/lang/Object;"),
            textParameter = "p1",
        )
        injectTextTransform(
            peaClass = peaClass,
            methodName = "v",
            parameterTypes = listOf("Ljava/lang/CharSequence;", "I", "Z"),
            textParameter = "p1",
        )
        injectTextTransform(
            peaClass = peaClass,
            methodName = "C",
            parameterTypes = listOf("I", "I", "Ljava/lang/CharSequence;", "Z", "Z"),
            textParameter = "p3",
        )
    }
}

private fun injectTextTransform(
    peaClass: app.morphe.patcher.util.proxy.mutableTypes.MutableClass,
    methodName: String,
    parameterTypes: List<String>,
    textParameter: String,
) {
    val method = peaClass.methods.firstOrNull { candidate ->
        candidate.name == methodName &&
            candidate.parameterTypes.map { it.toString() } == parameterTypes
    } ?: error(
        "Gboard target mismatch: $PEA_CLASS->$methodName(${parameterTypes.joinToString()}) not found",
    )

    val implementation = method.implementation
        ?: error("Gboard target mismatch: $PEA_CLASS->$methodName has no bytecode")
    val alreadyInjected = implementation.instructions.any { instruction ->
        instruction.toString().contains("WToURuntime")
    }
    if (alreadyInjected) return

    // v0 is unused at the start of all three methods (pea.E/pea.v/pea.C).
    // The extension receives the Context field and the InputBundle itself so it
    // can read both the setting and Gboard's current IME locale.
    method.addInstructions(
        0,
        """
            iget-object v0, p0, $PEA_CLASS->$PEA_CONTEXT_FIELD:Landroid/content/Context;
            invoke-static {$textParameter, v0, p0}, $EXTENSION_CLASS->transform(Ljava/lang/CharSequence;Landroid/content/Context;Ljava/lang/Object;)Ljava/lang/CharSequence;
            move-result-object $textParameter
        """.trimIndent(),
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
