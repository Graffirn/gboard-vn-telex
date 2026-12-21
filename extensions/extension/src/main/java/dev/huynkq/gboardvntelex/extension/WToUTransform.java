package dev.huynkq.gboardvntelex.extension;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/**
 * Transforms the text emitted by Gboard's Simple Telex engine so that a
 * standalone {@code w} becomes {@code ư} (or {@code Ư} when shifted), while
 * keeping Gboard's existing Telex behavior intact.
 *
 * <p>Gboard's Vietnamese Telex already turns {@code aw/ow/uw} into
 * {@code ă/ơ/ư}, and {@code uow} into {@code ươ/uơ}. Its engine treats a
 * standalone {@code w} as a plain consonant, so this class works on the text
 * Gboard produces and only rewrites the w-derived parts:
 *
 * <ul>
 *   <li>{@code w} run of length 1 -> {@code ư} (derived vowel)</li>
 *   <li>{@code ww} -> literal {@code w}; a longer run of n w's -> n-1 w's</li>
 *   <li>{@code ăw/ơw/ưw} (also with tones) -> undo the breve/horn and keep the
 *       literal {@code w}: {@code aww -> aw}, {@code ow w -> ow},
 *       {@code uww -> uw}</li>
 *   <li>tone keys that Gboard left literal because it only saw a w as a
 *       consonant are applied to the derived {@code ư}:
 *       {@code tws -> tứ}, {@code twngx -> tững}</li>
 *   <li>a tone Gboard placed on a following vowel of a w-derived cluster is
 *       moved onto the derived {@code ư}: {@code was -> ứa},
 *       {@code twis -> tứi}; the {@code ươ} cluster keeps its tone on
 *       {@code ơ}: {@code wows -> ướ}</li>
 * </ul>
 *
 * <p>The class is intentionally pure and stateless so every composing-text
 * update from Gboard can be transformed independently.
 */
public final class WToUTransform {
    private WToUTransform() {
    }

    private static final int MARK_NONE = 0;
    private static final int MARK_BREVE = 1;
    private static final int MARK_HORN = 2;
    private static final int MARK_CIRCUMFLEX = 3;

    private static final int TONE_NONE = 0;
    private static final int TONE_ACUTE = 1;
    private static final int TONE_GRAVE = 2;
    private static final int TONE_HOOK = 3;
    private static final int TONE_TILDE = 4;
    private static final int TONE_DOT = 5;

    private static final class Unit {
        char base;
        int mark;
        int tone;
        boolean derived;

        Unit(char base, int mark, int tone, boolean derived) {
            this.base = base;
            this.mark = mark;
            this.tone = tone;
            this.derived = derived;
        }
    }

    /** Returns true if {@code text} is unchanged by the transform. */
    public static boolean needsTransform(String text) {
        if (text == null || text.isEmpty()) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == 'w' || c == 'W') return true;
        }
        return false;
    }

    /**
     * Transforms Gboard's current composing/commit text. Returns the original
     * string when nothing needs changing, so callers can cheaply avoid
     * replacing the CharSequence.
     */
    public static String transform(String raw) {
        if (!needsTransform(raw)) return raw;

        List<Unit> units = parseAndRewriteW(raw);
        int firstDerived = firstDerivedIndex(units);
        if (firstDerived < 0) {
            return render(units);
        }

        relocateGboardTone(units, firstDerived);
        if (!hasAnyTone(units)) {
            applyPendingToneKeys(units, firstDerived);
        }
        return render(units);
    }

    private static boolean isW(char c) {
        return c == 'w' || c == 'W';
    }

    private static Unit literalW(char c) {
        return new Unit(c == 'W' ? 'W' : 'w', MARK_NONE, TONE_NONE, false);
    }

    private static Unit derivedU(char c) {
        return new Unit(c == 'W' ? 'U' : 'u', MARK_HORN, TONE_NONE, true);
    }

    private static List<Unit> parseAndRewriteW(String raw) {
        List<Unit> units = new ArrayList<>(raw.length() + 1);
        boolean wLiteral = false;
        // True once the word contains a w-derived ư or a horned ư. Gboard
        // leaves w literal after such a vowel (for example h + w + o + w),
        // so the transform must finish the horn/breve work itself.
        boolean wInfluence = false;
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (isW(c)) {
                // A w directly after a breve/horn vowel escapes that mark:
                // aw+w => ăw => aw, ow+w => ơw => ow, uw+w => ưw => uw.
                if (!wLiteral && i > 0 && units.size() > 0
                        && isHornOrBreveVowel(raw.charAt(i - 1))) {
                    Unit previous = units.get(units.size() - 1);
                    if (!previous.derived
                            && (previous.mark == MARK_BREVE || previous.mark == MARK_HORN)) {
                        previous.mark = MARK_NONE;
                        units.add(literalW(c));
                        wLiteral = true;
                        i++;
                        continue;
                    }
                }

                if (wLiteral) {
                    units.add(literalW(c));
                    i++;
                    continue;
                }

                int end = i + 1;
                while (end < raw.length() && isW(raw.charAt(end))) end++;
                int runLength = end - i;

                if (runLength >= 2) {
                    // ww -> w, www -> ww, etc. The case follows the first key of the run.
                    char literal = c == 'W' ? 'W' : 'w';
                    for (int n = 0; n < runLength - 1; n++) {
                        units.add(literalW(literal));
                    }
                    // All later w's in this word are literal until the word ends.
                    wLiteral = true;
                    i = end;
                    continue;
                }

                // A single w inside a word that already contains a w-derived
                // (or horned) ư may still be a horn/breve key that Gboard left
                // literal, e.g. h+ư+o+w => hươ or h+ư+ong+w => hương.
                // When w follows a vowel that cannot take a horn (for example
                // guiw: w after i), it can still look back to an earlier a/o/u.
                // If w immediately follows an unmarked a/o/u without any prior
                // w/ư influence, treat it as a native escape (aww -> aw, oww ->
                // ow, uww -> uw) instead of re-applying the horn.
                // Unikey's uaw rule: muaw -> mưa, cuawr -> cửa; after qu the u
                // belongs to the onset and a takes the breve (quawng -> quăng).
                if (!wInfluence) {
                    int uaTarget = uaSpecialTarget(units);
                    if (uaTarget >= 0) {
                        applyWToVowel(units, uaTarget, end == raw.length());
                        wInfluence = true;
                        i = end;
                        continue;
                    }
                }

                boolean immediateHornTarget = units.size() > 0
                        && isUnmarkedHornTarget(units.get(units.size() - 1));
                if (wInfluence || !immediateHornTarget) {
                    int target = findHornTarget(units);
                    if (target >= 0) {
                        applyWToVowel(units, target, end == raw.length());
                        wInfluence = true;
                        i = end;
                        continue;
                    }
                }

                // A w after a vowel that cannot take a horn/breve stays literal
                // (iw, yw, and native escapes like uww -> uw). A w with no vowel
                // in the word yet is the standalone ư key (w, tw, nhw, hw...).
                if (hasVowel(units)) {
                    units.add(literalW(c));
                } else {
                    units.add(derivedU(c));
                    wInfluence = true;
                }
                i = end;
                continue;
            }

            Unit unit = parse(c);
            units.add(unit);
            if (isUWithHorn(unit)) wInfluence = true;
            i++;
        }
        return units;
    }

    private static boolean hasVowel(List<Unit> units) {
        for (Unit unit : units) {
            if (isVowel(unit)) return true;
        }
        return false;
    }

    private static boolean isUWithHorn(Unit unit) {
        return Character.toLowerCase(unit.base) == 'u' && unit.mark == MARK_HORN;
    }

    private static int uaSpecialTarget(List<Unit> units) {
        int size = units.size();
        if (size < 2) return -1;
        Unit a = units.get(size - 1);
        Unit u = units.get(size - 2);
        if (!isUnmarkedHornTarget(a) || Character.toLowerCase(a.base) != 'a') return -1;
        if (!isUnmarkedU(u)) return -1;
        if (size >= 3 && isQ(units.get(size - 3))) {
            // qu + a + w -> quă (a gets the breve)
            return size - 1;
        }
        // u + a + w -> ưa (u gets the horn, a stays plain)
        return size - 2;
    }

    private static boolean isUnmarkedHornTarget(Unit unit) {
        if (unit.mark != MARK_NONE) return false;
        char base = Character.toLowerCase(unit.base);
        return base == 'a' || base == 'o' || base == 'u';
    }

    private static boolean isUnmarkedU(Unit unit) {
        return Character.toLowerCase(unit.base) == 'u' && unit.mark == MARK_NONE;
    }

    private static boolean isQ(Unit unit) {
        return Character.toLowerCase(unit.base) == 'q' && unit.mark == MARK_NONE;
    }

    /**
     * Finds the last unshaped a/o/u in the current word that a w can modify.
     * Consonants and existing shaped vowels (ư, ơ, ă, ...) are skipped.
     */
    private static int findHornTarget(List<Unit> units) {
        for (int i = units.size() - 1; i >= 0; i--) {
            Unit unit = units.get(i);
            if (!Character.isLetter(unit.base)) return -1;
            if (unit.mark != MARK_NONE) continue;
            char base = Character.toLowerCase(unit.base);
            if (base == 'a' || base == 'o' || base == 'u') return i;
        }
        return -1;
    }

    private static void applyWToVowel(List<Unit> units, int target, boolean atWordEnd) {
        Unit unit = units.get(target);
        char base = Character.toLowerCase(unit.base);
        if (base == 'o') {
            // uo + w -> ươ, except qu where u belongs to the q onset.
            boolean hornPrecedingU = target > 0
                    && isUnmarkedU(units.get(target - 1))
                    && !(target > 1 && isQ(units.get(target - 2)));
            unit.mark = MARK_HORN;
            unit.derived = true;
            if (hornPrecedingU) {
                Unit previous = units.get(target - 1);
                previous.mark = MARK_HORN;
                previous.derived = true;
            }
        } else if (base == 'u') {
            unit.mark = MARK_HORN;
            unit.derived = true;
        } else if (base == 'a') {
            // muaw / cuaw at the end of a word is ưa, not uă; after qu, u is
            // part of the onset so a still takes the breve (quawng -> quăng).
            boolean hornPrecedingU = atWordEnd && target > 0
                    && isUnmarkedU(units.get(target - 1))
                    && !(target > 1 && isQ(units.get(target - 2)));
            if (hornPrecedingU) {
                Unit previous = units.get(target - 1);
                previous.mark = MARK_HORN;
                previous.derived = true;
                if (unit.tone != TONE_NONE) {
                    previous.tone = unit.tone;
                    unit.tone = TONE_NONE;
                }
            } else {
                unit.mark = MARK_BREVE;
                unit.derived = true;
            }
        }
    }

    /**
     * raw.charAt(i) is the raw Gboard character; it must be a Vietnamese vowel
     * that carries a breve or horn so a following w is an escape key.
     */
    private static boolean isHornOrBreveVowel(char c) {
        Unit unit = parse(c);
        return unit.mark == MARK_BREVE || unit.mark == MARK_HORN;
    }

    private static Unit parse(char c) {
        String decomposed = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
        if (decomposed.isEmpty()) {
            return new Unit(c, MARK_NONE, TONE_NONE, false);
        }
        char base = decomposed.charAt(0);
        int mark = MARK_NONE;
        int tone = TONE_NONE;
        for (int i = 1; i < decomposed.length(); ) {
            int cp = decomposed.codePointAt(i);
            i += Character.charCount(cp);
            switch (cp) {
                case 0x0306: mark = MARK_BREVE; break;       // combining breve
                case 0x031B: mark = MARK_HORN; break;        // combining horn
                case 0x0302: mark = MARK_CIRCUMFLEX; break;  // combining circumflex
                case 0x0301: tone = TONE_ACUTE; break;
                case 0x0300: tone = TONE_GRAVE; break;
                case 0x0309: tone = TONE_HOOK; break;
                case 0x0303: tone = TONE_TILDE; break;
                case 0x0323: tone = TONE_DOT; break;
                default: break;
            }
        }
        return new Unit(base, mark, tone, false);
    }

    private static int firstDerivedIndex(List<Unit> units) {
        for (int i = 0; i < units.size(); i++) {
            if (units.get(i).derived) return i;
        }
        return -1;
    }

    private static int lastDerivedIndex(List<Unit> units) {
        for (int i = units.size() - 1; i >= 0; i--) {
            if (units.get(i).derived) return i;
        }
        return -1;
    }

    private static boolean hasAnyTone(List<Unit> units) {
        for (Unit unit : units) {
            if (unit.tone != TONE_NONE) return true;
        }
        return false;
    }

    private static boolean isVowel(Unit unit) {
        char c = Character.toLowerCase(unit.base);
        return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u' || c == 'y';
    }

    private static boolean isPlainToneKey(Unit unit) {
        if (unit.derived || unit.mark != MARK_NONE || unit.tone != TONE_NONE) return false;
        char c = Character.toLowerCase(unit.base);
        return c == 's' || c == 'f' || c == 'r' || c == 'x' || c == 'j' || c == 'z';
    }

    /**
     * Gboard applied a tone to a normal vowel because it did not know that a
     * standalone w is a vowel. For a w-derived ư followed by a vowel cluster
     * (ưa, ưi, ưu, ...), Telex puts the tone on ư instead. The ươ cluster is
     * the exception: its tone belongs on ơ, where Gboard already put it.
     */
    private static void relocateGboardTone(List<Unit> units, int derivedIndex) {
        Unit derived = units.get(derivedIndex);
        if (derived.tone != TONE_NONE) return;

        // Find the vowel cluster immediately after the derived ư.
        int i = derivedIndex + 1;
        if (i >= units.size() || !isVowel(units.get(i))) return;

        Unit first = units.get(i);
        // ươ keeps its tone on ơ (e.g. wows -> ướ).
        if (isHornedO(first)) return;

        for (int j = i; j < units.size() && isVowel(units.get(j)); j++) {
            Unit vowel = units.get(j);
            if (vowel.tone != TONE_NONE) {
                derived.tone = vowel.tone;
                vowel.tone = TONE_NONE;
                return;
            }
        }
    }

    private static boolean isHornedO(Unit unit) {
        return Character.toLowerCase(unit.base) == 'o' && unit.mark == MARK_HORN;
    }

    /**
     * Gboard left tone keys literal when the only vowel was a standalone w
     * (which Gboard treated as a consonant), e.g. tws. Now that w is ư, replay
     * those keys against the derived vowel using normal Telex semantics.
     */
    private static void applyPendingToneKeys(List<Unit> units, int firstDerivedIndex) {
        int targetIndex = lastDerivedIndex(units);
        if (targetIndex < 0) targetIndex = firstDerivedIndex;
        Unit target = units.get(targetIndex);
        int tone = TONE_NONE;

        for (int i = firstDerivedIndex + 1; i < units.size(); i++) {
            Unit unit = units.get(i);
            if (!isPlainToneKey(unit)) continue;
            char key = Character.toLowerCase(unit.base);
            if (key == 'z') {
                if (tone != TONE_NONE) {
                    tone = TONE_NONE;
                    removeAt(units, i);
                    i--;
                }
                // z with no tone is a literal z.
                continue;
            }

            int requested = toneForKey(key);
            if (tone == requested) {
                // Same tone key again removes the tone and types the key literally.
                tone = TONE_NONE;
            } else {
                tone = requested;
                removeAt(units, i);
                i--;
            }
        }
        target.tone = tone;
    }

    private static int toneForKey(char key) {
        switch (key) {
            case 's': return TONE_ACUTE;
            case 'f': return TONE_GRAVE;
            case 'r': return TONE_HOOK;
            case 'x': return TONE_TILDE;
            case 'j': return TONE_DOT;
            default: return TONE_NONE;
        }
    }

    private static void removeAt(List<Unit> units, int index) {
        units.remove(index);
    }

    private static String render(List<Unit> units) {
        StringBuilder out = new StringBuilder(units.size() + 4);
        for (Unit unit : units) {
            out.append(unit.base);
            switch (unit.mark) {
                case MARK_BREVE: out.append('\u0306'); break;
                case MARK_HORN: out.append('\u031B'); break;
                case MARK_CIRCUMFLEX: out.append('\u0302'); break;
                default: break;
            }
            switch (unit.tone) {
                case TONE_ACUTE: out.append('\u0301'); break;
                case TONE_GRAVE: out.append('\u0300'); break;
                case TONE_HOOK: out.append('\u0309'); break;
                case TONE_TILDE: out.append('\u0303'); break;
                case TONE_DOT: out.append('\u0323'); break;
                default: break;
            }
        }
        return Normalizer.normalize(out, Normalizer.Form.NFC);
    }
}
