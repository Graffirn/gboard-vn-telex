package dev.huynkq.gboardvntelex.patches

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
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
 * The transform deliberately runs immediately before Gboard hands text to the
 * real InputConnection (pfp.i/pfp.b/pez.p), after Gboard's own InputContext
 * tracker has recorded the raw text. That keeps Gboard's typing state in sync
 * with the raw keys (so pressing w twice produces raw "ww" and escapes to "w")
 * while the editor receives the transformed "ư".
 *
 * InputBundle pea.E/pea.v/pea.C are only used to capture the application
 * context and current IME definition. pea.C (replaceText) keeps the direct
 * transform because this uncommon path commits text without going through the
 * same runnable chain.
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

        // Capture context/IME for the app-text hooks below. Gboard's own
        // InputContext tracker must keep seeing the raw text, so pea.E and pea.v
        // are not allowed to rewrite their text.
        injectCapture(peaClass, "E", listOf("Ljava/lang/CharSequence;", "I", "Ljava/lang/Object;"))
        injectCapture(peaClass, "v", listOf("Ljava/lang/CharSequence;", "I", "Z"))

        // replaceText path: capture + direct transform (rare, not the typing path).
        injectCapture(peaClass, "C", listOf("I", "I", "Ljava/lang/CharSequence;", "Z", "Z"))
        injectPeaTextTransform(
            peaClass = peaClass,
            methodName = "C",
            parameterTypes = listOf("I", "I", "Ljava/lang/CharSequence;", "Z", "Z"),
            textParameter = "p3",
        )

        // Transform only the text handed to the real InputConnection.
        injectAppTextTransform(
            className = "Lpfp;",
            methodName = "i",
            parameterTypes = listOf("Lpgc;", "Ljava/lang/CharSequence;", "I", "Ljava/lang/Object;"),
            textParameter = "p2",
            anchor = "Ldt;",
        )
        injectAppTextTransform(
            className = "Lpfp;",
            methodName = "b",
            parameterTypes = listOf("Lpgc;", "Ljava/lang/CharSequence;", "I"),
            textParameter = "p2",
            anchor = "Lpfn;",
        )
        injectAppTextTransform(
            className = "Lpez;",
            methodName = "p",
            parameterTypes = listOf("Ljava/lang/CharSequence;", "I"),
            textParameter = "p1",
            anchor = "Lpao;",
        )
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

private fun injectPeaTextTransform(
    peaClass: MutableClass,
    methodName: String,
    parameterTypes: List<String>,
    textParameter: String,
) {
    val method = findMethod(peaClass, PEA_CLASS, methodName, parameterTypes)
    val implementation = method.implementation
        ?: error("Gboard target mismatch: $PEA_CLASS->$methodName has no bytecode")
    if (implementation.instructions.any { it.toString().contains("WToURuntime;->transform(") }) return

    method.addInstructions(
        0,
        """
            iget-object v0, p0, $PEA_CLASS->$PEA_CONTEXT_FIELD:Landroid/content/Context;
            invoke-static {$textParameter, v0, p0}, $EXTENSION_CLASS->transform(Ljava/lang/CharSequence;Landroid/content/Context;Ljava/lang/Object;)Ljava/lang/CharSequence;
            move-result-object $textParameter
        """.trimIndent(),
    )
}

private fun BytecodePatchContext.injectAppTextTransform(
    className: String,
    methodName: String,
    parameterTypes: List<String>,
    textParameter: String,
    anchor: String,
) {
    val owner = mutableClassDefBy(className)
    val method = findMethod(owner, className, methodName, parameterTypes)
    val implementation = method.implementation
        ?: error("Gboard target mismatch: $className->$methodName has no bytecode")
    if (implementation.instructions.any { it.toString().contains("transformAppText") }) return

    val matches = implementation.instructions.withIndex()
        .filter { (_, instruction) -> instructionMatches(instruction, anchor) }
        .map { it.index }
    check(matches.size == 1) {
        "Gboard target mismatch: expected one '$anchor' instruction in $className->$methodName, found ${matches.size}"
    }

    // Insert before the runnable that talks to the real InputConnection.
    // Gboard's pgj InputContext tracker has already been updated with raw text
    // above this point, so only the app-visible text is transformed.
    method.addInstructions(
        matches.single(),
        """
            invoke-static {$textParameter}, $EXTENSION_CLASS->transformAppText(Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
            move-result-object $textParameter
        """.trimIndent(),
    )
}

private fun instructionMatches(instruction: Instruction, anchor: String): Boolean {
    if (instruction.opcode != Opcode.NEW_INSTANCE) return false
    val reference = (instruction as? ReferenceInstruction)?.reference?.toString() ?: return false
    return reference.contains(anchor)
}

private fun Element.androidAttribute(localName: String): String? {
    val namespaced = getAttributeNS(ANDROID_NS, localName)
    if (namespaced.isNotBlank()) return namespaced
    return getAttribute("android:$localName").takeIf { it.isNotBlank() }
}

private fun Element.setAndroidAttribute(localName: String, value: String) {
    setAttributeNS(ANDROID_NS, "android:$localName", value)
}
