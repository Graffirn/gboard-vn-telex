package dev.huynkq.gboardvntelex.extension;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Simulates Gboard's incremental one-character text-field diffs against the
 * stateful transformer. The editor model applies each returned diff at the end
 * of the current text (delete c.length characters before the cursor, append e).
 */
public final class WToUDiffTransformerTest {
    private static final class Simulator {
        final WToUDiffTransformer transformer = new WToUDiffTransformer();
        final StringBuilder editor = new StringBuilder();

        WToUDiffTransformer.Result diff(String c, String e) {
            WToUDiffTransformer.Result result =
                    transformer.apply(c, "", e, "", "", "", "", "");
            int delete = result.c.length();
            if (delete > 0) {
                editor.delete(editor.length() - delete, editor.length());
            }
            editor.append(result.e);
            return result;
        }

        void typeRaw(String keys) {
            for (int index = 0; index < keys.length(); index++) {
                diff("", String.valueOf(keys.charAt(index)));
            }
        }
    }

    private static String type(String keys) {
        Simulator simulator = new Simulator();
        simulator.typeRaw(keys);
        return simulator.editor.toString();
    }

    @Test public void rawKeySequencesBecomeWholeWordTelex() {
        assertEquals("hương", type("hwongw"));
        assertEquals("hương", type("hwowng"));
        assertEquals("hương", type("hưongw"));
        assertEquals("hướng", type("hwongws"));
        assertEquals("tướng", type("twowngs"));
        assertEquals("người", type("ngwowif"));
        assertEquals("gửi", type("guiwr"));
        assertEquals("mưa", type("muaw"));
        assertEquals("quăng", type("quawng"));
    }

    @Test public void doubleWAndEscapesRewriteEarlierCharacters() {
        assertEquals("w", type("ww"));
        assertEquals("ww", type("www"));
        assertEquals("tw", type("tww"));
        assertEquals("tww", type("twww"));
        assertEquals("aw", type("aww"));
        assertEquals("ow", type("oww"));
        assertEquals("uw", type("uww"));
    }

    @Test public void backspaceDeletesOneVisibleCharacter() {
        Simulator simulator = new Simulator();
        simulator.typeRaw("hwongw");
        assertEquals("hương", simulator.editor.toString());

        // Native decoder removes the raw final w from its own word, but the
        // visible word must lose its last visible character (g).
        simulator.diff("w", "");
        assertEquals("hươn", simulator.editor.toString());

        simulator.diff("g", "");
        assertEquals("hươ", simulator.editor.toString());
    }

    @Test public void backspaceIntoCommittedTextPassesNativeDeletionThrough() {
        Simulator simulator = new Simulator();
        simulator.typeRaw("chi");
        simulator.diff("i", "ỉ");
        assertEquals("chỉ", simulator.editor.toString());
        simulator.diff("", " ");
        assertEquals("chỉ ", simulator.editor.toString());

        // Delete the space, then backspace into the committed word: the native
        // deletion must not be suppressed by the empty tracked-word state.
        WToUDiffTransformer.Result spaceDel = simulator.diff(" ", "");
        assertFalse(spaceDel.modified);
        assertEquals("chỉ", simulator.editor.toString());

        WToUDiffTransformer.Result charDel = simulator.diff("ỉ", "");
        assertFalse(charDel.modified);
        assertEquals("ch", simulator.editor.toString());

        simulator.diff("h", "");
        simulator.diff("c", "");
        assertEquals("", simulator.editor.toString());

        simulator.typeRaw("tw");
        assertEquals("tư", simulator.editor.toString());
    }

    @Test public void emptyDiffResetsClearedWord() {
        Simulator simulator = new Simulator();
        simulator.typeRaw("thu");
        simulator.diff("u", "ư");
        simulator.diff("ư", "ử");
        assertEquals("thử", simulator.editor.toString());

        // Gboard reports an all-empty diff when the composing word is cleared.
        WToUDiffTransformer.Result cleared =
                simulator.transformer.apply("", "", "", "", "", "", "", "");
        assertFalse(cleared.modified);
        // The editor's word was cleared by Gboard; only the old words remain.
        simulator.editor.setLength(0);

        simulator.typeRaw("tw");
        assertEquals("tư", simulator.editor.toString());
        // The cleared word must not leak its old w-history into the retyped word.
        assertEquals("tư", WToUTransform.transform("tw"));
    }

    @Test public void backspaceDeletesVisibleCodePointNotHiddenTelexKey() {
        Simulator simulator = new Simulator();
        simulator.typeRaw("hws");
        assertEquals("hứ", simulator.editor.toString());

        // Native backspace removes the raw tone key s; the visible char ứ must go.
        simulator.diff("s", "");
        assertEquals("h", simulator.editor.toString());

        simulator.typeRaw("ws");
        assertEquals("hứ", simulator.editor.toString());
    }

    @Test public void backspaceAfterZCancelsVisibleChar() {
        Simulator simulator = new Simulator();
        simulator.typeRaw("hws");
        simulator.diff("", "z");
        assertEquals("hư", simulator.editor.toString());

        simulator.diff("z", "");
        assertEquals("h", simulator.editor.toString());

        // Extra native backspaces removing hidden raw keys must not delete
        // unrelated text once the displayed word is empty.
        simulator.diff("s", "");
        assertEquals("", simulator.editor.toString());
        simulator.diff("w", "");
        assertEquals("", simulator.editor.toString());
    }

    @Test public void backspacePreservesDoubleWEscapeHistory() {
        Simulator simulator = new Simulator();
        simulator.typeRaw("ww");
        assertEquals("w", simulator.editor.toString());
        simulator.typeRaw("a");
        assertEquals("wa", simulator.editor.toString());

        simulator.diff("a", "");
        assertEquals("w", simulator.editor.toString());
        simulator.typeRaw("a");
        assertEquals("wa", simulator.editor.toString());

        simulator.diff("a", "");
        simulator.diff("w", "");
        assertEquals("", simulator.editor.toString());
        simulator.typeRaw("a");
        assertEquals("a", simulator.editor.toString());
    }

    @Test public void spaceResetsWordState() {
        Simulator simulator = new Simulator();
        simulator.typeRaw("hwongw");
        WToUDiffTransformer.Result space = simulator.diff("", " ");
        assertFalse(space.modified);
        assertEquals("hương ", simulator.editor.toString());

        simulator.typeRaw("tw");
        assertEquals("hương tư", simulator.editor.toString());
    }

    @Test public void nativeTelexReplacementDiffsArePreserved() {
        Simulator simulator = new Simulator();
        simulator.typeRaw("a");
        assertEquals("a", simulator.editor.toString());

        // Native Simple Telex reports a -> á for the tone key.
        WToUDiffTransformer.Result tone = simulator.diff("a", "á");
        assertFalse(tone.modified);
        assertEquals("á", simulator.editor.toString());
    }

    @Test public void plainTextIsUnchanged() {
        assertEquals("xin chao", type("xin chao"));
        assertEquals("hello", type("hello"));
    }

    @Test public void multiLetterInsertIsNotTreatedAsTyping() {
        Simulator simulator = new Simulator();
        simulator.typeRaw("tw");

        WToUDiffTransformer.Result paste =
                simulator.transformer.apply("", "", "hello w", "", "", "", "", "");
        assertFalse(paste.modified);
        assertEquals("hello w", paste.e);
        assertEquals("", paste.c);

        // State was reset, so a fresh word still transforms correctly.
        simulator.editor.setLength(0);
        simulator.typeRaw("tw");
        assertEquals("tư", simulator.editor.toString());
    }

    @Test public void selectionOrRightSideDiffResetsState() {
        Simulator simulator = new Simulator();
        simulator.typeRaw("tw");

        WToUDiffTransformer.Result selection =
                simulator.transformer.apply("tư", "", "từ", "", "", "", "", "x");
        assertFalse(selection.modified);
        assertEquals("tư", selection.c);
        assertEquals("từ", selection.e);

        WToUDiffTransformer.Result next =
                simulator.transformer.apply("", "", "w", "", "", "", "", "");
        assertTrue(next.modified);
        assertEquals("ư", next.e);
    }
}
