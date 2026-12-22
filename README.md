# Gboard Vietnamese Telex: w → ư

A standalone Morphe patch for **Gboard** that adds a runtime option in Gboard Settings so a standalone `w` types `ư` while using Vietnamese Telex.

Repo: https://github.com/Graffirn/gboard-vn-telex

- No fork of GboardWu; apply it in the same patching pass with GboardWu's base patches.
- Targets the same Gboard version as GboardWu 5.1.x: **`18.8.3.1022711984-release-arm64-v8a`**.
- Adds a **Telex** entry at the bottom of the Gboard Settings homepage (next to GboardWu's **Patches** entry when that is installed), opening a Telex screen with:
  - **Version** showing the patch version, e.g. `1.0.14`;
  - **w to ư** toggle (enabled by default; turning it off restores stock Gboard Telex behavior);
  - **Debug logging** toggle (off by default; logs Gboard text-field diffs to the clipboard for troubleshooting).

## Behavior

When the toggle is on and the keyboard language is Vietnamese:

| Type | Result |
|---|---|
| `w` | `ư` (Shift: `W` → `Ư`) |
| `ww` | `w` (Shift: `WW` → `W`) |
| `www` | `ww` |
| `tw`, `nhw` | `tư`, `như` |
| `tws`, `twj`, `twngx` | `tứ`, `tự`, `tững` |
| `uw`, `ow`, `aw` | Stock Telex preserved: `ư`, `ơ`, `ă` |
| `uww`, `oww`, `aww` | `uw`, `ow`, `aw` |
| `wow`, `wows` | `ươ`, `ướ` |
| `was`, `twis` | `ứa`, `tứi` |
| `w` on an English / other-language keyboard | Unchanged |

English auto-rollback (`we`, `why`, ...) is out of scope: when typing English on the Vietnamese Telex keyboard, use `ww` for a literal `w`, or switch to the English keyboard.

## Requirements

- A clean, stock Gboard APK for **`18.8.3.1022711984-release-arm64-v8a`** (for example the arm64-v8a APK from APKMirror/APKPure; the APK tested here has SHA-256 `d328f3d6a73651af9db543ae278123da9f35ff481d7dafb83cdd82b4ac092f3b`).
- [Morphe Manager](https://github.com/MorpheApp/morphe-documentation) on Android, or Morphe Desktop/CLI on a computer.
- The **GboardWu** patch source (`https://github.com/jasonwu1994/Gboard-patches`, release `5.1.0`).
- This project's patch file: `patches-1.0.14.mpp` (built into `patches/build/libs/`; a prebuilt copy is tracked at `dist/patches-1.0.14.mpp`).

## How to patch

Patch **once, on a clean stock Gboard APK**, selecting patches from both sources:

1. Add the GboardWu source in Morphe Manager and load `patches-5.1.0.mpp`.
2. Load this project's `patches-1.0.14.mpp`, or add this GitHub repo (`https://github.com/Graffirn/gboard-vn-telex`) directly as a Morphe source.
3. On the clean Gboard APK, select at minimum:
   - GboardWu → **Package Rename** (to install side by side; defaults to `GboardWu` / `dev.jason.com.google.android.inputmethod.latin`)
   - GboardWu → **Add Gboard Signature Bypass**
   - This project → **Vietnamese Telex: w → ư**
4. Patch and install the patched APK. Enable the patched keyboard in **Settings → System → Languages & input → On-screen keyboard → Manage keyboards**.
5. In the patched Gboard: scroll to the bottom of Settings → **Telex** (right next to **Patches** if GboardWu adds it) → check **Version**, toggle **w to ư**, and enable **Debug logging** only while capturing a bug log.

With Morphe CLI:

```bash
java -Xmx6g -jar morphe-desktop-2.8.0-all.jar patch \
  -p gboardwu-5.1.0.mpp --exclusive \
     -e "Package Rename" -e "Add Gboard Signature Bypass" \
  -p dist/patches-1.0.14.mpp -e "Vietnamese Telex: w → ư" \
  -o gboard-patched.apk \
  gboard-18.8.3.1022711984-release-arm64-v8a.apk
```

Note: `--exclusive` is only for a minimal test build; remove it and select any additional GboardWu patches you want for daily use.

## Project layout

```text
patches/src/main/kotlin/.../WToUPatch.kt      # bytecode patch + resource switch
patches/src/main/kotlin/.../shared/Constants.kt
extensions/extension/src/main/java/.../
  WToURuntime.java                            # reads toggles + locale, mutates gcm diff, debug log
  WToUDiffTransformer.java                    # stateful whole-word diff rewrite
  WToUTransform.java                          # pure-Java w -> ư transform
extensions/extension/src/test/java/.../
  WToUTransformTest.java
  WToUDiffTransformerTest.java
```

## How it works

Gboard 18.8.3 uses "Simple Telex": its engine already handles `aw/ow/uw` and `uow`, but a standalone `w` is treated as a consonant. The patch does not modify Gboard's native Telex engine. It captures the context/IME at Gboard's `InputBundle` (`pea` constructor and `pea.E`/`pea.v`/`pea.C`), then enters Gboard's `InputContextProxy` text-field diff method at `Lgcm;->B(Lzdz;JLqjx;)V` before that class computes the small `InputConnection` delta.

Gboard's native decoder reports typing incrementally (usually one appended character per key), so a single diff does not contain the whole word. `WToUDiffTransformer` keeps the native word state and the currently displayed word, applies `WToUTransform` to the whole current word, and rewrites the diff into the replacement needed to move the editor from the old displayed spelling to the new one. That lets later keys edit earlier characters (`hwongw → hương`, `ww → w`) instead of transforming each `w` in isolation (`hưongư`, `ưư`). Non-typing diffs (selection, paste, suggestions, cursor moves, spaces/punctuation) reset the tracked word and pass through untouched.

`WToURuntime` checks:
1. The toggle `gboard_vn_telex_w_to_u` in the patched Gboard package's default SharedPreferences (`<package>_preferences`).
2. That the active keyboard locale is Vietnamese (`vi`) — read from `pea.h` (`ImeDef.f.t()`), falling back to `InputMethodManager`.
3. The optional `gboard_vn_telex_debug_log` preference: when enabled, native `D ...` diff lines and rewritten `R ...` lines (with tracked raw/display word state) are appended and copied to the clipboard. Passing a large paste through the diff pipeline is ignored by the logger so pasted logs stay intact.

Then `WToUTransform` rewrites the whole current word:
- standalone `w` → `ư`;
- a run `ww...` loses one `w` (literal escape);
- `ăw/ơw/ưw` (including toned forms) → undo the breve/horn and keep a literal `w`;
- a w that Gboard left literal after a w-derived/horned `ư` still finishes the horn/breve, including look-back over a final consonant (`hwowng` and `hwongw` → `hương`, `twowi` → `tươi`);
- Unikey's `uaw` / `quaw` rules: `muaw → mưa`, `cuawr → cửa`, `quawng → quăng`;
- a w after another vowel that cannot take a horn stays literal (`iw`, `yw`, `ew`); a w with no vowel in the word yet is standalone `ư` (`w`, `tw`, `nhw`);
- tone keys Gboard left literal because it only saw `w` as a consonant are applied to the derived `ư`/horned vowel (`tws → tứ`, `hwowngs → hướng`);
- a tone Gboard placed on a following vowel of a `ư` cluster is moved onto `ư` (`wá → ứa`, `guỉw → gửi`), except the `ươ` cluster keeps its tone on `ơ` (`wớ → ướ`).

When the toggle is off or the keyboard is not Vietnamese, the runtime resets its state and leaves the original diff untouched.

## Build

Requirements: Java 21 (pinned by `mise.toml`) and an Android SDK (`ANDROID_HOME`) for the extension.

```bash
mise install
export ANDROID_HOME=/path/to/android-sdk
./gradlew buildAndroid
./gradlew generatePatchesList
./gradlew :extensions:extension:testDebugUnitTest
```

Output: `patches/build/libs/patches-1.0.14.mpp` (plus `-sources` and `-javadoc` artifacts).

## Known limitations

- The patch is locked to Gboard `18.8.3.1022711984-release-arm64-v8a`; a Gboard update may break the hook.
- No custom layout/subtype is added; the Telex screen is a bottom entry in Gboard Settings.
- No English auto-rollback (`we`, `why`, ...); use `ww` or switch to the English keyboard.
- A few rare sequences may differ from theoretical Telex, for example canceling a tone after a derived `w` such as `wass` (Gboard emits literal `was`; without key history it cannot be distinguished from `w` + `as`).
- The patch was built, applied to the Gboard APK and verified statically (smali hooks, settings resource, APK signature), but **has not been tested on a physical Android device** in the environment where it was created. Test it on a cloned `GboardWu` install before relying on it.
