package cloud.nalet.chino.tv.data.addons

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Test
import org.junit.Assert.assertEquals

/** 19.C16: every text of an addon is plain text (19.3.3). */
class PlainTextTest {
    @Test
    fun whatSteersATextIsASpace() {
        assertEquals("a b c d e f", plainText("a\nb\u0007c\u202Ed\u2066e\u2028f", 40))
        assertEquals("a b", plainText("a\u0085b", 40)) // a C1 control
        assertEquals("a b", plainText("a\u061Cb", 40))
        assertEquals("a b", plainText("a\u200Fb", 40))
        // Markup is text, as written.
        assertEquals("<b>Sintel</b>", plainText("<b>Sintel</b>", 40))
    }

    @Test
    fun aTextLongerThanItsLimitIsCutWithTheMark() {
        assertEquals("abcd", plainText("abcd", 4))
        assertEquals("abc…", plainText("abcde", 4))
        assertEquals(4, codePointCount(plainText("abcdefgh", 4)))
    }

    @Test
    fun charactersAreCountedAsPeopleCountThem() {
        // Each of these is one character and two of Kotlin's chars.
        val faces = "🎬🎬🎬🎬🎬"
        assertEquals(5, codePointCount(faces))
        assertEquals(faces, plainText(faces, 5))
        assertEquals("🎬🎬🎬…", plainText(faces, 4))
    }

    @Test
    fun aTextThatSaysNothingIsNone() {
        assertEquals("", plainText(null as String?, 40))
        assertEquals("", plainText("", 40))
        assertEquals("", plainText(" \t\u00A0\u3000\uFEFF", 40))
        assertEquals("", plainText("\u200E\u202A", 40))
    }

    @Test
    fun onlyAStringIsAText() {
        assertEquals("2010", plainText(JsonPrimitive("2010"), 40))
        assertEquals("", plainText(JsonPrimitive(2010), 40))
        assertEquals("", plainText(JsonPrimitive(true), 40))
        assertEquals("", plainText(buildJsonObject { put("text", JsonPrimitive("x")) }, 40))
        assertEquals("", plainText(null as kotlinx.serialization.json.JsonElement?, 40))
    }

    @Test
    fun theSpacesAroundATextAreTrimmedAsTheWebTrimsThem() {
        assertEquals("kept", trimText("\u00A0 kept\u3000\uFEFF"))
        assertEquals("kept", trimText("\u2002kept\u205F"))
    }
}
