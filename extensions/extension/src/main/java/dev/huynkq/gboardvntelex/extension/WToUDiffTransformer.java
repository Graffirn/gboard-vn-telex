package dev.huynkq.gboardvntelex.extension;

/**
 * Stateful adapter between Gboard's incremental text-field diffs and the
 * Unikey-style {@link WToUTransform}.
 *
 * <p>Gboard's native decoder reports each key press as a small diff relative to
 * its own previous text. For ordinary typing the diff is just one appended
 * character, so transforming each diff fragment in isolation treats every
 * {@code w} independently ({@code hwongw} becomes {@code hưongư} and
 * {@code ww} becomes {@code ưư}). This class keeps the native word state, runs
 * {@link WToUTransform} on the whole current word, and rewrites the diff into
 * the replacement needed to move the editor from the previously displayed word
 * to the new displayed word.
 *
 * <p>The class is pure Java with no Android dependencies so the state machine
 * can be covered by JVM unit tests.
 */
public final class WToUDiffTransformer {
    /** Replacement left-side fields (old-left removed, new-left inserted). */
    public static final class Result {
        public final String c;
        public final String d;
        public final String e;
        public final String g;
        public final boolean modified;

        Result(String c, String d, String e, String g, boolean modified) {
            this.c = c;
            this.d = d;
            this.e = e;
            this.g = g;
            this.modified = modified;
        }
    }

    /**
     * Logical raw keys used to drive WToUTransform (resynced on backspace so
     * hidden Telex keys do not leak into future typing).
     */
    private String rawWord = "";
    /** Exact native decoder word state, used to detect backspace scope. */
    private String nativeRaw = "";
    /** Transformed text currently shown in the editor for that word. */
    private String displayWord = "";

    /** Diagnostic snapshot for the optional clipboard debug logger. */
    public synchronized String debugState() {
        return "raw=[" + rawWord + "] nat=[" + nativeRaw + "] disp=[" + displayWord + "]";
    }

    public synchronized void reset() {
        rawWord = "";
        nativeRaw = "";
        displayWord = "";
    }

    /**
     * Applies one Gboard text-field diff.
     *
     * <p>The fields match {@code zgx}: c/d are old text removed before/after
     * the cursor, e/g are new text inserted before/after, and f/h/i/j are
     * correction/selection metadata. When a diff is not a simple end-of-word
     * typing edit (selection, paste, suggestion, cursor move, ...), state is
     * reset and the original diff is returned untouched.
     */
    public synchronized Result apply(
            String c,
            String d,
            String e,
            String correction,
            String g,
            String h,
            String i,
            String j) {
        c = normalize(c);
        d = normalize(d);
        e = normalize(e);
        correction = normalize(correction);
        g = normalize(g);
        h = normalize(h);
        i = normalize(i);
        j = normalize(j);

        // Selection, composing-region metadata, autocorrection info and
        // right-of-cursor edits are outside the simple typing path.
        if (!correction.isEmpty() || !d.isEmpty() || !g.isEmpty()
                || !h.isEmpty() || !i.isEmpty() || !j.isEmpty()) {
            reset();
            return passThrough(c, d, e, g);
        }

        if (e.isEmpty()) {
            if (c.isEmpty()) {
                // Gboard sends an all-empty text diff when the current word is
                // cleared (for example backspace on the composing word). The
                // editor no longer contains the tracked word, so start fresh.
                reset();
                return passThrough(c, d, e, g);
            }
            if (!isLetters(c) || c.codePointCount(0, c.length()) != 1) {
                reset();
                return passThrough(c, d, e, g);
            }
            // If this deletion is not from the tracked native word (for
            // example backspacing into previously committed text after a
            // space), pass the native deletion through untouched.
            if (nativeRaw.isEmpty() || !nativeRaw.endsWith(c)) {
                reset();
                return passThrough(c, d, e, g);
            }
            nativeRaw = nativeRaw.substring(0, nativeRaw.length() - c.length());
            // Backspace: delete one visible Unicode code point from the
            // displayed word, even when the native diff removed an invisible
            // Telex key (tone key, z, w in a ww escape, ...). Then recover the
            // matching raw prefix so future typing keeps the same Telex state.
            String oldDisplay = displayWord;
            String newDisplay = removeLastCodePoint(oldDisplay);
            rawWord = matchingRawPrefix(rawWord, newDisplay);
            displayWord = newDisplay;
            int prefix = commonPrefixLength(oldDisplay, newDisplay);
            String newC = oldDisplay.substring(prefix);
            String newE = newDisplay.substring(prefix);
            boolean modified = !newC.equals(c) || !newE.equals(e);
            return new Result(newC, d, newE, g, modified);
        }

        // A space, punctuation, emoji or mixed text ends the tracked word.
        if (!isLetters(e)) {
            reset();
            return passThrough(c, d, e, g);
        }

        if (!c.isEmpty() && !rawWord.endsWith(c)) {
            reset();
            return passThrough(c, d, e, g);
        }
        // Multi-letter insertion with no tracked word (or much longer than the
        // current word) is a paste/suggestion rather than incremental typing.
        if (rawWord.isEmpty() && c.isEmpty() && e.length() > 1) {
            reset();
            return passThrough(c, d, e, g);
        }
        if (e.length() > rawWord.length() + 2) {
            reset();
            return passThrough(c, d, e, g);
        }

        // Track the exact native word so a later backspace can tell whether it
        // removes an active raw key or committed text outside this word.
        if (!c.isEmpty() && nativeRaw.endsWith(c)) {
            nativeRaw = nativeRaw.substring(0, nativeRaw.length() - c.length()) + e;
        } else if (c.isEmpty()) {
            nativeRaw = nativeRaw + e;
        } else {
            nativeRaw = e;
        }

        String base = rawWord.substring(0, rawWord.length() - c.length());
        return rewrite(c, d, e, g, base + e);
    }

    private static String removeLastCodePoint(String value) {
        if (value.isEmpty()) return "";
        int end = value.offsetByCodePoints(0, value.codePointCount(0, value.length()) - 1);
        return value.substring(0, end);
    }

    private static String matchingRawPrefix(String oldRawWord, String targetDisplay) {
        if (targetDisplay.isEmpty()) return "";
        // A transform never produces more code points than its input, so start
        // at the visible length and try the shortest matching raw prefix first.
        // This keeps escape history such as ww -> w without testing every
        // longer prefix during repeated backspaces.
        int start = Math.min(targetDisplay.length(), oldRawWord.length());
        for (int length = start; length <= oldRawWord.length(); length++) {
            String prefix = oldRawWord.substring(0, length);
            if (WToUTransform.transform(prefix).equals(targetDisplay)) {
                return prefix;
            }
        }
        return targetDisplay;
    }

    private Result rewrite(String originalC, String d, String originalE, String g, String newRawWord) {
        String oldDisplay = displayWord;
        rawWord = newRawWord;
        String desiredDisplay = WToUTransform.transform(rawWord);

        int prefix = commonPrefixLength(oldDisplay, desiredDisplay);
        String newC = oldDisplay.substring(prefix);
        String newE = desiredDisplay.substring(prefix);
        displayWord = desiredDisplay;

        if (rawWord.isEmpty()) {
            displayWord = "";
        }

        boolean modified = !newC.equals(originalC) || !newE.equals(originalE);
        return new Result(newC, d, newE, g, modified);
    }

    private static int commonPrefixLength(String left, String right) {
        int limit = Math.min(left.length(), right.length());
        int index = 0;
        while (index < limit && left.charAt(index) == right.charAt(index)) {
            index++;
        }
        return index;
    }

    private static boolean isLetters(String value) {
        if (value.isEmpty()) return false;
        for (int index = 0; index < value.length(); index++) {
            if (!Character.isLetter(value.charAt(index))) return false;
        }
        return true;
    }

    private static String normalize(String value) {
        return value == null ? "" : value;
    }

    private static Result passThrough(String c, String d, String e, String g) {
        return new Result(c, d, e, g, false);
    }
}
