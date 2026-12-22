package dev.huynkq.gboardvntelex.patches.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object Constants {
    const val GBOARD_PACKAGE_NAME = "com.google.android.inputmethod.latin"

    /**
     * Keep this version in sync with the Gboard target supported by GboardWu.
     * GboardWu 5.1.x is built for this exact release; the patch is intentionally
     * version-locked because it hooks obfuscated Gboard members.
     */
    const val GBOARD_VERSION = "18.8.3.1022711984-release-arm64-v8a"

    /** Keep in sync with gradle.properties version; shown on the Telex settings screen. */
    const val PATCH_VERSION = "1.0.13"
    const val PREF_KEY = "gboard_vn_telex_w_to_u"
    const val DEBUG_PREF_KEY = "gboard_vn_telex_debug_log"
    const val EXTENSION_CLASS = "Ldev/huynkq/gboardvntelex/extension/WToURuntime;"
    const val PEA_CLASS = "Lpea;"
    const val PEA_CONTEXT_FIELD = "f"
    const val SETTINGS_XML_PATH = "res/xml/settings.xml"
    const val SETTINGS_LEGACY_XML_PATH = "res/xml/settings_legacy.xml"
    // Repurposed unused Gboard preference screen for the Telex settings page.
    const val TELEX_SCREEN_XML_PATH = "res/xml/setting_writing_tools_pi_override.xml"

    val COMPATIBILITY_GBOARD = Compatibility(
        name = "Gboard",
        packageName = GBOARD_PACKAGE_NAME,
        apkFileType = ApkFileType.APK,
        appIconColor = 0x1A73E8,
        targets = listOf(
            AppTarget(
                version = GBOARD_VERSION,
                isExperimental = false,
            ),
        ),
    )
}
