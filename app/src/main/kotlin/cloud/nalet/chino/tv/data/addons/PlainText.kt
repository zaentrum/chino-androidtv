package cloud.nalet.chino.tv.data.addons

import cloud.nalet.chino.tv.data.stringOrNull
import kotlinx.serialization.json.JsonElement

/*
 * Every text an addon writes is plain text (docs/chino, addons in the apps,
 * 19.3.3): the TV draws it as text and nothing else, never as markup. What
 * would steer the text rather than be in it is a space, and a text longer
 * than its field's limit is cut with "…". The limits count characters as
 * people do - a code point each - not the UTF-16 units Kotlin's strings are
 * made of, so a text in another script or with an emoji is cut where the web
 * cuts it.
 */

/** The mark a text cut at its limit ends with. */
const val CUT = "…"

/**
 * A control character (Unicode's Cc: U+0000 to U+001F and U+007F to U+009F),
 * a bidirectional formatting character, or a line or paragraph separator:
 * what portal-api writes as a space, and the TV again.
 */
internal fun steersText(c: Char): Boolean =
    c < ' ' || c in '\u007F'..'\u009F' || c == '؜' || c == '‎' || c == '‏' ||
        c in '‪'..'‮' || c in '⁦'..'⁩' || c == ' ' || c == ' '

/** The code points of [s], each as the string it is: a surrogate pair is one,
 *  a lone surrogate one too. */
internal fun codePoints(s: String): List<String> {
    val out = ArrayList<String>(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
            out += s.substring(i, i + 2)
            i += 2
        } else {
            out += c.toString()
            i += 1
        }
    }
    return out
}

/** How many characters [s] holds, as people count them ([codePoints]). */
internal fun codePointCount(s: String): Int {
    var n = 0
    var i = 0
    while (i < s.length) {
        i += if (s[i].isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) 2 else 1
        n++
    }
    return n
}

/** A space as the web's trim() takes one: the white space and the line
 *  ends of ECMAScript, which a text that says nothing is made of. */
internal fun isTextSpace(c: Char): Boolean = when (c) {
    '\u0009', '\u000A', '\u000B', '\u000C', '\u000D', ' ', ' ', ' ',
    ' ', ' ', ' ', ' ', '　', '﻿' -> true
    else -> c in ' '..' '
}

/** [s] without the spaces around it ([isTextSpace]). */
internal fun trimText(s: String): String = s.trim { isTextSpace(it) }

/**
 * A text of the server's addons as the TV draws it: plain, each character
 * that would steer the text a space ([steersText]), at most [limit]
 * characters with the last of them "…". "" for nothing, and for a text that
 * says nothing.
 */
fun plainText(v: String?, limit: Int): String {
    if (v == null) return ""
    val s = buildString(v.length) { v.forEach { append(if (steersText(it)) ' ' else it) } }
    if (trimText(s).isEmpty()) return ""
    if (codePointCount(s) <= limit) return s
    return codePoints(s).take(limit - 1).joinToString("") + CUT
}

/** [plainText] of a value of an answer: a JSON string, and nothing else - a
 *  number, true or an object is no text. */
fun plainText(v: JsonElement?, limit: Int): String = plainText(v.stringOrNull(), limit)
