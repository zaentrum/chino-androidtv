package cloud.nalet.chino.tv.data.addons

import cloud.nalet.chino.tv.data.ageText
import cloud.nalet.chino.tv.data.encodeUriComponent
import cloud.nalet.chino.tv.data.rfc3339Millis
import cloud.nalet.chino.tv.data.stringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.Calendar
import java.util.TimeZone

/*
 * What a contribution shows (docs/chino, addons in the apps, 19.6 and 19.12):
 * its content, asked of portal-api's
 * GET /api/portal/contributions/chino/{addon}/{key} when the place that shows
 * it opens, read for one of the five templates, and the state the place is
 * in - as chino-web reads them.
 *
 * portal-api prepares the content: it makes the declared read at the addon
 * and maps the answer onto the template's fields, every text plain and cut to
 * its field's limit. The TV reads it again as if it hadn't. Each text is a
 * string or nothing; a control character and a bidirectional formatting
 * character are a space; a text longer than its field's limit is cut with
 * "…"; the TV draws every text as text. A field the TV doesn't know is
 * ignored, a value of the wrong kind is left out, and what is left out has no
 * room kept for it.
 *
 * A picture comes from one address alone: the one portal-api sealed for the
 * addon, /api/portal/contributions/chino/{addon}/pictures/{seal}, on the
 * server's own origin. Any other a content names - another host, another
 * path, a data: or javascript: address - is no picture, and the card draws
 * the stand-in for a title without artwork, as it does for one that doesn't
 * load.
 */

// ─── the limits ──────────────────────────────────────────────────────────────

/** The limits of a content's values, as schema 1 sets them (19.3.5) and
 *  portal-api holds an answer to: so many of each, so many characters of
 *  each text. */
object ContentLimits {
    const val CARDS = 20
    const val LIST_ROWS = 50
    const val PAGE_ROWS = 6
    const val FACTS = 6
    const val SECTIONS = 4
    const val ACTIONS = 3
    const val ROW_TITLE = 40
    const val CARD_TITLE = 80
    const val CARD_LINE = 40
    const val BADGE = 12
    const val ITEM_TITLE = 80
    const val ITEM_LINE = 40
    const val ITEM_NOTE = 80
    const val STATUS = 24
    const val FACT_LABEL = 24
    const val FACT_TEXT = 80
    const val DETAIL_TITLE = 120
    const val DETAIL_FACT = 40
    const val DETAIL_TEXT = 600
    const val ACTION_LABEL = 24
    const val ACTION_ASK = 200
    const val ACTION_TOAST = 120
    const val EMPTY = 120
    const val VALUES = 8
    const val VALUE = 200
}

// ─── what a content holds ────────────────────────────────────────────────────

/** A badge's tone, of the design system's: anything else is neutral. */
enum class Tone(val wire: String) { Neutral("neutral"), Blue("blue"), Green("green"), Amber("amber") }

/** A status's state, of the design system's: anything else is neutral. */
enum class StatusState(val wire: String) {
    Neutral("neutral"),
    Information("information"),
    Success("success"),
    Warning("warning"),
    Error("error"),
}

/** What a card or a row opens: a library title, by its catalog id - the
 *  app's own title page - or a page for one thing of the same addon, by its
 *  key, with the values it takes. Where it leads is the slot's to say. */
sealed interface ContentOpen {
    data class Item(val item: String) : ContentOpen

    data class Page(val key: String, val with: Map<String, String>) : ContentOpen
}

data class Badge(val text: String, val tone: Tone)

data class Status(val text: String, val state: StatusState)

data class Card(
    val title: String,
    val line: String,
    /** The sealed address, or "" for the stand-in. */
    val picture: String,
    val badge: Badge?,
    val open: ContentOpen?,
)

/** A fact: a label, and a text or a time (RFC 3339). */
data class Fact(val label: String, val text: String, val time: String)

/** An action, as the content offers it: running it is the slot's. */
data class ContentAction(
    val key: String,
    val label: String,
    /** The values its call takes, sent back as they were given: each a text
     *  or a whole number. */
    val with: Map<String, JsonPrimitive>,
    val danger: Boolean,
    /** The question asked first; "" for none. */
    val confirm: String,
)

/** A titled row of cards: a page's row, or a section of a page for one thing. */
data class CardRow(val title: String, val items: List<Card>)

data class ListItem(
    val title: String,
    val line: String,
    val note: String,
    val picture: String,
    val status: Status?,
    /** RFC 3339; "" for none. */
    val time: String,
    val open: ContentOpen?,
    val actions: List<ContentAction>,
    /** How many more asked, beside the note's names: a whole number, 0 kept;
     *  null where the answer has none. */
    val more: Int? = null,
    /** How far it is on its way, under the row's lines (19.C21); null for none. */
    val progress: Progress? = null,
)

data class Detail(
    val title: String,
    val picture: String,
    val facts: List<Fact>,
    val text: String,
    val status: Status?,
    val actions: List<ContentAction>,
    val sections: List<CardRow>,
    /** How far it is on its way, under the status (19.C21); null for none. */
    val progress: Progress? = null,
)

/** A content, one of the five templates. `empty` is the addon's sentence for
 *  nothing in it, "" where it declares none. */
sealed interface ContributionContent {
    data class Cards(val items: List<Card>) : ContributionContent

    data class Facts(val facts: List<Fact>) : ContributionContent

    data class Rows(val rows: List<CardRow>, val empty: String) : ContributionContent

    data class ListOf(
        val items: List<ListItem>,
        val empty: String,
        /** The rows followed from the read before ([followRows]). */
        val followed: FollowedRows = followRows(null, items),
    ) : ContributionContent

    data class OneThing(val detail: Detail) : ContributionContent
}

/** A value's name in an open's or an action's with (19.3.2). */
val VALUE_NAME = Regex("[a-z][A-Za-z0-9]*")

/** A library title's catalog id, as an open names it: what the app's own
 *  title page takes. */
val CATALOG_ID = Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,254}")

/** A text value an open or an action gives: at most 200 characters, none of
 *  them one that steers the text. */
fun valueText(v: String): Boolean = codePointCount(v) <= ContentLimits.VALUE && v.none { steersText(it) }

/** A whole number JavaScript holds exactly, as an action's value may be. */
private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991.0

private fun safeInteger(p: JsonPrimitive): Boolean {
    if (p.isString || p.booleanOrNull != null) return false
    val d = p.doubleOrNull ?: return false
    return d.isFinite() && kotlin.math.floor(d) == d && kotlin.math.abs(d) <= MAX_SAFE_INTEGER
}

/**
 * The values of an open's or an action's `with`, where they are of the shape
 * the chapter allows: at most eight (19.3.5), each named as a value is, and
 * each a text - or, for an action, a whole number. null where one isn't: the
 * entry they belong to is left out. No `with` at all is no values.
 */
private fun valuesOf(v: JsonElement?, numbers: Boolean): Map<String, JsonPrimitive>? {
    if (v == null) return emptyMap()
    val obj = v as? JsonObject ?: return null
    if (obj.size > ContentLimits.VALUES) return null
    val values = LinkedHashMap<String, JsonPrimitive>()
    for ((name, value) in obj) {
        if (!VALUE_NAME.matches(name)) return null
        val p = value as? JsonPrimitive ?: return null
        when {
            p is JsonNull -> return null
            p.isString && valueText(p.content) -> values[name] = p
            numbers && safeInteger(p) -> values[name] = p
            else -> return null
        }
    }
    return values
}

/** The address of an addon's pictures, under portal-api's content route. */
fun picturesPath(addon: String): String = "$CONTRIBUTIONS_PATH/${encodeUriComponent(addon)}/pictures/"

/** A seal portal-api writes: its version, a dot, and base64url - never a
 *  dot segment, never empty. */
private val SEAL = Regex("s[1-9][0-9]{0,3}\\.[A-Za-z0-9_-]{1,4096}")

/**
 * A content's picture, where it is one the TV may fetch: the path portal-api
 * sealed for [addon], on the server's own origin, and nothing else; ""
 * otherwise, which draws the stand-in.
 */
fun pictureOf(v: JsonElement?, addon: String): String {
    val s = v.stringOrNull() ?: return ""
    val under = picturesPath(addon)
    if (!s.startsWith(under)) return ""
    return if (SEAL.matches(s.substring(under.length))) s else ""
}

/** What an open came to. */
private sealed interface OpenRead {
    /** No open: a card or a row that opens nothing. */
    data object Nothing : OpenRead

    /** An open of no shape the chapter allows: its card or row is left out. */
    data object NoSuch : OpenRead

    data class Opens(val open: ContentOpen) : OpenRead
}

/**
 * What a card or a row opens: a library title by its catalog id, or a page
 * for one thing of the same addon by its key with its values as text.
 * Nothing where it names none; [OpenRead.NoSuch] where it names one of no
 * shape the chapter allows, which leaves its card or row out.
 */
private fun openOf(v: JsonElement?): OpenRead {
    if (v == null || v is JsonNull) return OpenRead.Nothing
    val o = v as? JsonObject ?: return OpenRead.NoSuch
    if ("item" in o) {
        val item = o["item"].stringOrNull()
        return if (item != null && CATALOG_ID.matches(item)) OpenRead.Opens(ContentOpen.Item(item)) else OpenRead.NoSuch
    }
    val key = o["key"].stringOrNull()
    if (key == null || !CONTRIBUTION_KEY.matches(key) || o["with"] !is JsonObject) return OpenRead.NoSuch
    val values = valuesOf(o["with"], numbers = false) ?: return OpenRead.NoSuch
    return OpenRead.Opens(ContentOpen.Page(key, values.mapValues { it.value.content }))
}

/**
 * The page for one thing an open names, read as a card's open is, so that
 * its values reach a page bounded as a card's do; null where it names none,
 * or none of a shape the chapter allows. A notice's open is read so (19.5.6).
 */
fun pageOpenOf(v: JsonElement?): ContentOpen.Page? = (openOf(v) as? OpenRead.Opens)?.open as? ContentOpen.Page

private fun badgeOf(v: JsonElement?): Badge? {
    val o = v as? JsonObject ?: return null
    val text = plainText(o["text"], ContentLimits.BADGE)
    if (text.isEmpty()) return null
    val tone = o["tone"].stringOrNull()
    return Badge(text, Tone.entries.firstOrNull { it.wire == tone } ?: Tone.Neutral)
}

private fun statusOf(v: JsonElement?): Status? {
    val o = v as? JsonObject ?: return null
    val text = plainText(o["text"], ContentLimits.STATUS)
    if (text.isEmpty()) return null
    val state = o["state"].stringOrNull()
    return Status(text, StatusState.entries.firstOrNull { it.wire == state } ?: StatusState.Neutral)
}

private val TIME_START = Regex("^\\d{4}-\\d{2}-\\d{2}T")

/** A time a content gives: RFC 3339 the TV can read, else "". */
private fun timeOf(v: JsonElement?): String {
    val s = v.stringOrNull() ?: return ""
    if (!TIME_START.containsMatchIn(s)) return ""
    return if (rfc3339Millis(s) == null) "" else s
}

/** A card; null for one without a title, which nothing could name, or with
 *  an open of no shape the chapter allows. */
private fun cardOf(v: JsonElement?, addon: String): Card? {
    val o = v as? JsonObject ?: return null
    val title = plainText(o["title"], ContentLimits.CARD_TITLE)
    val open = openOf(o["open"])
    if (title.isEmpty() || open == OpenRead.NoSuch) return null
    return Card(
        title = title,
        line = plainText(o["line"], ContentLimits.CARD_LINE),
        picture = pictureOf(o["picture"], addon),
        badge = badgeOf(o["badge"]),
        open = (open as? OpenRead.Opens)?.open,
    )
}

private fun JsonElement?.entries(): List<JsonElement> = (this as? JsonArray).orEmpty()

private fun cardsOf(v: JsonElement?, addon: String): List<Card> {
    val out = mutableListOf<Card>()
    for (raw in v.entries()) {
        if (out.size == ContentLimits.CARDS) break
        cardOf(raw, addon)?.let { out += it }
    }
    return out
}

/** Titled rows of cards; a row with no card in it is left out, with its title. */
private fun cardRowsOf(v: JsonElement?, addon: String, most: Int): List<CardRow> {
    val out = mutableListOf<CardRow>()
    for (raw in v.entries()) {
        if (out.size == most) break
        val o = raw as? JsonObject ?: continue
        val items = cardsOf(o["items"], addon)
        if (items.isEmpty()) continue
        out += CardRow(plainText(o["title"], ContentLimits.ROW_TITLE), items)
    }
    return out
}

/** The facts: each a label and a text or a time; one without is left out. */
private fun factsOf(v: JsonElement?, textLimit: Int): List<Fact> {
    val out = mutableListOf<Fact>()
    for (raw in v.entries()) {
        if (out.size == ContentLimits.FACTS) break
        val o = raw as? JsonObject ?: continue
        val label = plainText(o["label"], ContentLimits.FACT_LABEL)
        val text = plainText(o["text"], textLimit)
        val time = if (text.isNotEmpty()) "" else timeOf(o["time"])
        if (label.isEmpty() || (text.isEmpty() && time.isEmpty())) continue
        out += Fact(label, text, time)
    }
    return out
}

/** The actions: each with its key, its label and its values; one without a
 *  label is left out, as a button nothing names, as is one whose values are
 *  of no shape the chapter allows, and one whose key an action before it has. */
private fun actionsOf(v: JsonElement?): List<ContentAction> {
    val out = mutableListOf<ContentAction>()
    for (raw in v.entries()) {
        if (out.size == ContentLimits.ACTIONS) break
        val o = raw as? JsonObject ?: continue
        val key = o["key"].stringOrNull() ?: continue
        if (!CONTRIBUTION_KEY.matches(key) || out.any { it.key == key }) continue
        val label = plainText(o["label"], ContentLimits.ACTION_LABEL)
        if (label.isEmpty()) continue
        val values = valuesOf(o["with"], numbers = true) ?: continue
        out += ContentAction(
            key = key,
            label = label,
            with = values,
            danger = (o["danger"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true,
            confirm = plainText(o["confirm"], ContentLimits.ACTION_ASK),
        )
    }
    return out
}

private fun listItemOf(v: JsonElement?, addon: String): ListItem? {
    val o = v as? JsonObject ?: return null
    val title = plainText(o["title"], ContentLimits.ITEM_TITLE)
    val open = openOf(o["open"])
    if (title.isEmpty() || open == OpenRead.NoSuch) return null
    return ListItem(
        title = title,
        line = plainText(o["line"], ContentLimits.ITEM_LINE),
        note = plainText(o["note"], ContentLimits.ITEM_NOTE),
        picture = pictureOf(o["picture"], addon),
        status = statusOf(o["status"]),
        time = timeOf(o["time"]),
        open = (open as? OpenRead.Opens)?.open,
        actions = actionsOf(o["actions"]),
        more = wholeCount(o["more"]),
        progress = progressOf(o["progress"]),
    )
}

/**
 * The content of an answer of GET /api/portal/contributions/chino/{addon}/{key}
 * for [c], read defensively; null where it is none the TV can draw: no
 * object, another addon's or another contribution's, or another template
 * than the list said - never half drawn.
 */
fun contentOf(raw: JsonElement?, c: Contribution): ContributionContent? {
    val o = raw as? JsonObject ?: return null
    if (o["template"].stringOrNull() != c.template.wire || o["addon"].stringOrNull() != c.addon || o["key"].stringOrNull() != c.key) {
        return null
    }
    return when (c.template) {
        Template.Cards -> ContributionContent.Cards(cardsOf(o["items"], c.addon))
        Template.Facts -> ContributionContent.Facts(factsOf(o["facts"], ContentLimits.FACT_TEXT))
        Template.Rows -> ContributionContent.Rows(cardRowsOf(o["rows"], c.addon, ContentLimits.PAGE_ROWS), plainText(o["empty"], ContentLimits.EMPTY))
        Template.List -> {
            val items = mutableListOf<ListItem>()
            for (row in o["items"].entries()) {
                if (items.size == ContentLimits.LIST_ROWS) break
                listItemOf(row, c.addon)?.let { items += it }
            }
            ContributionContent.ListOf(items, plainText(o["empty"], ContentLimits.EMPTY))
        }
        Template.Detail -> ContributionContent.OneThing(
            Detail(
                title = plainText(o["title"], ContentLimits.DETAIL_TITLE),
                picture = pictureOf(o["picture"], c.addon),
                facts = factsOf(o["facts"], ContentLimits.DETAIL_FACT),
                text = plainText(o["text"], ContentLimits.DETAIL_TEXT),
                status = statusOf(o["status"]),
                actions = actionsOf(o["actions"]),
                sections = cardRowsOf(o["sections"], c.addon, ContentLimits.SECTIONS),
                progress = progressOf(o["progress"]),
            ),
        )
    }
}

/** Whether a content has nothing in it to draw: a group's or a section's
 *  cards or facts, a list's rows, every row of a page. A page for one thing
 *  is never empty: it is drawn with what it has. */
fun isEmpty(content: ContributionContent): Boolean = when (content) {
    is ContributionContent.Cards -> content.items.isEmpty()
    is ContributionContent.ListOf -> content.items.isEmpty()
    is ContributionContent.Facts -> content.facts.isEmpty()
    is ContributionContent.Rows -> content.rows.isEmpty()
    is ContributionContent.OneThing -> false
}

// ─── asking ──────────────────────────────────────────────────────────────────

/**
 * A query value as a form encodes it, as the web's URLSearchParams writes it:
 * UTF-8, every byte but a letter, a digit and * - . _ percent-encoded, and a
 * space a "+".
 */
internal fun formEncode(s: String): String {
    val out = StringBuilder(s.length)
    for (byte in s.encodeToByteArray()) {
        val b = byte.toInt() and 0xFF
        val c = b.toChar()
        when {
            c == ' ' -> out.append('+')
            b < 0x80 && (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "*-._") -> out.append(c)
            else -> out.append('%').append(HEX[b shr 4]).append(HEX[b and 0xF])
        }
    }
    return out.toString()
}

private const val HEX = "0123456789ABCDEF"

/**
 * The path of a contribution's content on the server's origin, with the
 * values its place hands over in the query, sorted by name: the words typed
 * (`words`) for a group in search, the library title's catalog id (`title`)
 * for a section on its page, the values an open names for a page for one
 * thing, nothing for a page. Never a path of the addon's own: portal-api's
 * route alone.
 */
fun contentPath(c: Contribution, values: Map<String, String> = emptyMap()): String {
    val path = "$CONTRIBUTIONS_PATH/${encodeUriComponent(c.addon)}/${encodeUriComponent(c.key)}"
    if (values.isEmpty()) return path
    return path + "?" + values.keys.sorted().joinToString("&") { name -> "${formEncode(name)}=${formEncode(values.getValue(name))}" }
}

/** What a read of a content came to, where something answered: the status,
 *  and for a 200 its body - null where it couldn't be read. */
data class ContentAnswer(val status: Int, val body: JsonElement?)

/** What a read came to. [Failed.status] is null where nothing answered. */
sealed interface ContentRead {
    data object Loading : ContentRead

    data class Answered(val content: ContributionContent) : ContentRead

    data class Failed(val status: Int?) : ContentRead
}

/**
 * Reads a contribution's content at portal-api: what it came to. [signedIn]
 * says, at the moment of the read, whether the account it is asked for is
 * still the one active - where it isn't, nothing is asked, and the read is
 * null. [fetch] asks the server for a path under that account, with its
 * bearer, renewed where it ran out. A read nothing answered is failed without
 * a status: no answer, or no bearer because the sign-in service didn't answer
 * its renewal; an answer that isn't 200, or whose body isn't a content of the
 * contribution's template, is failed with its status (0 for a body the TV
 * can't read or draw). Nothing but a read stopped leaves it: whatever throws
 * on the way - the look at who is active included - is inside it, and a
 * stopped read is stopped, never failed.
 */
suspend fun readContent(
    signedIn: suspend () -> Boolean,
    fetch: suspend (path: String) -> ContentAnswer,
    c: Contribution,
    values: Map<String, String>,
): ContentRead? {
    val answer = try {
        if (!signedIn()) return null
        fetch(contentPath(c, values))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return ContentRead.Failed(null)
    }
    if (answer.status != 200) return ContentRead.Failed(answer.status)
    val content = contentOf(answer.body, c) ?: return ContentRead.Failed(0)
    return ContentRead.Answered(content)
}

// ─── the states of a place (19.12) ───────────────────────────────────────────

/** Where a content shows: a group in search or a section on a title's page,
 *  which show nothing until they have something; or a page - one of the
 *  addon's own, or a page for one thing - which shows every state. */
enum class Place { Group, Section, Page }

/** What a place shows. */
sealed interface Shown {
    /** Nothing: a group or a section loading, empty or failed; a page in its
     *  first 0.4 seconds. */
    data object Nothing : Shown

    /** Grey blocks in the shape of what loads: a page after 0.4 seconds. */
    data object Blocks : Shown

    data class Drawn(val content: ContributionContent) : Shown

    /** A list with nothing in it, or a page all of whose rows are left out:
     *  "nothing here yet", and the addon's sentence where it declares one. */
    data class Empty(val sentence: String) : Shown

    /** A page that couldn't load: "couldn't load this page", why - nothing
     *  answered ([status] null), else the addon didn't ([failedReason]) - and
     *  "try again". */
    data class Failed(val status: Int?) : Shown

    /** The server says the contribution is no longer there for the person:
     *  the page goes back one step (the slot's). */
    data object Gone : Shown
}

/** How long a page shows nothing before its blocks. */
const val BLOCKS_AFTER_MS = 400L

/** "nothing here yet": a list, or a page, with nothing in it. */
const val NOTHING_HERE_YET = "nothing here yet"

/** "couldn't load this page". */
const val COULDNT_LOAD_PAGE = "couldn't load this page"

/** "try again", as every couldn't-load of the app says it. */
const val TRY_AGAIN = "try again"

/** The sentence that names the addon: "requests didn't answer." */
fun didntAnswer(addonTitle: String): String = "$addonTitle didn't answer."

/**
 * Why a page couldn't load: where nothing answered, [noAnswer] - chapter 17's
 * sentence for a server that can't be reached, the app's own; where
 * portal-api answered with a refusal, or with a content the TV can't draw,
 * the sentence that names the addon.
 */
fun failedReason(status: Int?, addonTitle: String, noAnswer: String): String =
    if (status == null) noAnswer else didntAnswer(addonTitle)

/**
 * What a place shows for a read, 19.12's table: a group and a section show
 * their content and nothing else; a page shows nothing for its first 0.4
 * seconds ([waited] false), then blocks, then its content, its empty state,
 * or that it couldn't load. A 404 is the contribution gone for the person -
 * switched off, removed, or the title it was asked for not there.
 */
fun shownFor(place: Place, read: ContentRead, waited: Boolean): Shown = when (read) {
    ContentRead.Loading -> if (place == Place.Page && waited) Shown.Blocks else Shown.Nothing
    is ContentRead.Failed -> when {
        place != Place.Page -> Shown.Nothing
        read.status == 404 -> Shown.Gone
        else -> Shown.Failed(read.status)
    }
    is ContentRead.Answered -> when {
        !isEmpty(read.content) -> Shown.Drawn(read.content)
        place != Place.Page -> Shown.Nothing
        else -> Shown.Empty(
            when (val content = read.content) {
                is ContributionContent.ListOf -> content.empty
                is ContributionContent.Rows -> content.empty
                else -> ""
            },
        )
    }
}

/** How many cards a place shows: those of its content where it shows a row
 *  of them, else 0 - while it waits, and where it is left out. */
fun cardsShown(shown: Shown): Int = ((shown as? Shown.Drawn)?.content as? ContributionContent.Cards)?.items?.size ?: 0

// ─── asked, within a time ────────────────────────────────────────────────────

/** How long a group in search waits for its answer before it is left out
 *  (19.5.1). */
const val GROUP_WITHIN_MS = 3_000L

/** How long a place waits for its content before it leaves it out: a group
 *  in search 3 seconds; a section and a page as long as portal-api's own
 *  bound of a read lets it take (19.4.7). */
fun answerWithin(place: Place): Long? = if (place == Place.Group) GROUP_WITHIN_MS else null

/** A read not answered within its place's time: failed, as portal-api says
 *  of a read that took longer than its bound (504). */
val NOT_ANSWERED_IN_TIME: ContentRead = ContentRead.Failed(504)

/** The timers a place waits on: the app's, or a test's clock. */
interface Timers {
    /** Runs [run] once [ms] have passed; the handle stops it. */
    fun after(ms: Long, run: () -> Unit): Any

    /** Stops the timer of [handle], where it hasn't run. */
    fun cancel(handle: Any)
}

/**
 * Runs [run] once [ms] have passed - a page's blocks after its first 0.4
 * seconds - unless the function it returns stopped it first: a page that
 * went, or is waited for no longer, shows nothing after it.
 */
fun blocksAfter(timers: Timers, ms: Long, run: () -> Unit): () -> Unit {
    var open = true
    val timer = timers.after(ms) { if (open) run() }
    return {
        open = false
        timers.cancel(timer)
    }
}

/**
 * Asks for what a place shows ([read], a [readContent] of the contribution
 * with the place's values), in [scope], and settles the place once with what
 * the read came to: its answer; or, for a group in search not answered
 * within 3 seconds, not answered in time - the read stopped, and an answer
 * after it ignored. An answer in time disarms the timer. The function it
 * returns stops the read where the place no longer has these values or is
 * gone: nothing answered after it settles the place.
 */
fun askContent(
    scope: CoroutineScope,
    place: Place,
    timers: Timers,
    read: suspend () -> ContentRead,
    settle: (ContentRead) -> Unit,
): () -> Unit {
    var open = true
    var late: Any? = null
    val disarm = {
        late?.let { timers.cancel(it) }
        late = null
    }
    val within = answerWithin(place)
    var job: Job? = null
    if (within != null) {
        late = timers.after(within) {
            if (open) {
                open = false
                late = null
                job?.cancel()
                settle(NOT_ANSWERED_IN_TIME)
            }
        }
    }
    job = scope.launch {
        val r = read()
        if (!open) return@launch
        open = false
        disarm()
        settle(r)
    }
    return {
        open = false
        disarm()
        job?.cancel()
    }
}

// ─── times ───────────────────────────────────────────────────────────────────

/** From a week on, a time is said as its day. */
const val AGE_AS_DAY_FROM_MS = 7 * 24 * 60 * 60_000L

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** A time as its day in [zone] - "28 Oct", and its year after it where it
 *  isn't this year's, "28 Oct 2025": a fact's time, and a list row's from a
 *  week on. "" for a time that isn't one. */
fun dayText(time: String, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
    val t = rfc3339Millis(time) ?: return ""
    val cal = Calendar.getInstance(zone).apply { timeInMillis = t }
    val thisYear = Calendar.getInstance(zone).apply { timeInMillis = now }.get(Calendar.YEAR)
    val text = "${cal.get(Calendar.DAY_OF_MONTH)} ${MONTHS[cal.get(Calendar.MONTH)]}"
    return if (cal.get(Calendar.YEAR) == thisYear) text else "$text ${cal.get(Calendar.YEAR)}"
}

/** How long ago, short, as the bell has it ([ageText]) - now, 5m, 3h, 2d -
 *  and from a week on its day ([dayText]). A list's row says it beside its
 *  status. "" for a time that isn't one. */
fun agoText(time: String, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
    val t = rfc3339Millis(time) ?: return ""
    return if (now - t < AGE_AS_DAY_FROM_MS) ageText(time, now, zone) else dayText(time, now, zone)
}
