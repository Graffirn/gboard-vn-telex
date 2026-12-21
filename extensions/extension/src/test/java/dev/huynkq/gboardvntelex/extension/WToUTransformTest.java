package dev.huynkq.gboardvntelex.extension;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Pure-JVM tests for the w -> ư transform. Inputs are the text strings Gboard's
 * Simple Telex engine produces for the corresponding key sequences (for
 * example Gboard emits "ư" for uw, "ơ" for ow and "ă" for aw, and leaves a
 * standalone w as "w").
 */
public final class WToUTransformTest {
    private static void check(String gboardRaw, String expected) {
        assertEquals(expected, WToUTransform.transform(gboardRaw));
    }

    @Test public void standaloneWAndEscapes() {
        check("w", "ư");
        check("W", "Ư");
        check("ww", "w");
        check("WW", "W");
        check("www", "ww");
        check("tw", "tư");
        check("TW", "TƯ");
        check("tww", "tw");
        check("twww", "tww");
        check("wwa", "wa");
        check("sw", "sư");
        check("nhw", "như");
        check("nhwng", "nhưng");
    }

    @Test public void existingGboardTelexIsUntouched() {
        check("ư", "ư");          // uw
        check("ơ", "ơ");          // ow
        check("ă", "ă");          // aw
        check("ươ", "ươ");        // uow + consonant
        check("tiếng", "tiếng");
        check("Việt", "Việt");
        check("được", "được");
        check("hoà", "hoà");
    }

    @Test public void hornAndBreveEscapes() {
        check("ăw", "aw");        // aww
        check("ơw", "ow");        // oww
        check("ưw", "uw");        // uww
        check("ắw", "áw");        // awws
        check("ớw", "ów");        // owws
        check("ứw", "úw");        // uwws
    }

    @Test public void tonesLeftLiteralByGboard() {
        check("tws", "tứ");
        check("twf", "từ");
        check("twr", "tử");
        check("twx", "tữ");
        check("twj", "tự");
        check("twz", "tưz");      // z with no tone types z
        check("twsf", "từ");      // last tone wins
        check("twss", "tưs");     // repeated tone key cancels and types s
        check("twsz", "tư");      // z removes tone
        check("twszz", "tưz");
        check("twsn", "tứn");
        check("twngs", "tứng");
        check("nhwngx", "những");
        check("wsa", "ứa");
        check("tws", "tứ");
    }

    @Test public void tonesGboardPlacedOnFollowingVowel() {
        // Gboard sees a normal vowel and puts the tone on it; Telex puts it on ư.
        check("wá", "ứa");        // was
        check("twá", "tứa");      // twas
        check("wí", "ứi");        // wis
        check("twí", "tứi");      // twis
        check("wú", "ứu");        // wus
        check("twú", "tứu");      // twus
        check("wớ", "ướ");        // wows (ươ keeps its tone on ơ)
        check("twớ", "tướ");      // twows
    }

    @Test public void wCreatesUoCluster() {
        check("wơ", "ươ");        // wow
        check("twơ", "tươ");      // twow
        check("Twơ", "Tươ");
    }

    @Test public void wFinishesHornAfterDerivedU() {
        // Gboard may leave the second w literal once the word contains ư.
        check("hwowng", "hương");      // h + w + o + w + ng
        check("hưowng", "hương");      // first ư already displayed, o + w literal
        check("hwongw", "hương");      // h + w + ong + w
        check("hưongw", "hương");
        check("hưow", "hươ");
        check("hưows", "hướ");         // hướ... tone pending
        check("hưongws", "hướng");
        check("hưongwf", "hường");
        check("wow", "ươ");
        check("twow", "tươ");
        check("wows", "ướ");          // raw literal wows
        check("twows", "tướ");
        check("hwowngs", "hướng");
        check("hwongws", "hướng");
        check("hwowngf", "hường");
        check("twowngs", "tướng");
        check("thwowngj", "thượng");
        check("ngwowi", "ngươi");
        check("ngwowif", "người");
        check("hwow", "hươ");
        check("twowi", "tươi");
    }

    @Test public void hornLooksBackAcrossFollowingVowel() {
        // guiw / guiws: w looks back to u across i, then the tone moves to ư.
        check("guiw", "gưi");
        check("guiwr", "gửi");
        check("guỉw", "gửi");
    }

    @Test public void standaloneWStaysLiteralAfterOtherVowel() {
        check("iw", "iw");
        check("yw", "yw");
        check("ew", "ew");
        check("uw", "uw");        // native escape uww
        check("ow", "ow");        // native escape oww
        check("aw", "aw");        // native escape aww
    }

    @Test public void unikeyUawAndQuawRules() {
        check("muaw", "mưa");
        check("muawf", "mừa");
        check("cuaw", "cưa");
        check("cuawr", "cửa");
        check("quaw", "quă");
        check("quawng", "quăng");
        check("quawngs", "quắng");
    }

    @Test public void mixedCase() {
        check("TWS", "TỨ");
        check("Wá", "Ứa");
        check("NhW", "NhƯ");
    }
}
