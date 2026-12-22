package cloud.nalet.chino.tv.data.addons

import cloud.nalet.chino.tv.data.rfc3339Millis
import cloud.nalet.chino.tv.data.stringOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.floor

/*
 * A progress in what an addon adds (docs/chino, addons in the apps, 19.C21;
 * sections 19.6, 19.8, 19.12 and 19.13): how far something on its way is, on
 * a list's row and on a page for one thing - as chino-web and the phone app
 * read it.
 *
 * portal-api passes a progress on as numbers - its state always, the share,
 * the bytes done and in all, or the episodes, the speed and the seconds left,
 * each only where the addon gave one in its range - and the addon's text. The
 * TV reads it again as if it hadn't: a value of the wrong kind, below 0 or
 * past its limit is left out, never guessed. The TV writes the value line
 * itself, its numbers as the person's language has them: the share, then the
 * size or the episodes, the speed and the time left, then the addon's text,
 * joined by " · ". The failed count and the last report are facts of their
 * own under it, each a label and then a value.
 */

/** A progress's state: on its way, waiting, or failed. Drawn blue, grey, red. */
enum class ProgressState(val wire: String) { Active("active"), Waiting("waiting"), Failed("failed") }

/** The limits of a progress (19.3.5). */
object ProgressLimits {
    const val TEXT = 40
    const val SHARE = 100.0

    /** 30 days, in seconds. */
    const val LEFT = 30.0 * 24 * 60 * 60
    const val EPISODES = 9_999.0

    /** The failed count of a progress and a row's "more". */
    const val COUNTS = 9_999.0
}

data class Episodes(val done: Int, val of: Int)

data class Progress(
    val state: ProgressState,
    /** From 0 to 100; null where it isn't known. */
    val share: Double?,
    /** Bytes done and bytes in all; null where not given. */
    val done: Double?,
    val total: Double?,
    /** The episodes of a show that are there, and of how many. */
    val episodes: Episodes?,
    /** Bytes a second. */
    val speed: Double?,
    /** Seconds still to go. */
    val left: Double?,
    /** The addon's own words after the numbers; "" for none. */
    val text: String,
    /** How many parts failed: a whole number, 0 kept; null where not given. */
    val failed: Int?,
    /** When the client last reported, RFC 3339; "" where not given. */
    val lastReport: String,
)

private val REPORT_TIME = Regex("(\\d{4})-(\\d{2})-(\\d{2})[Tt]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?(?:[Zz]|[+-]\\d{2}:\\d{2})")

/** A time as RFC 3339 gives it - date, time and a zone, on a day that
 *  exists - else "". */
private fun reportTimeOf(v: JsonElement?): String {
    val s = v.stringOrNull() ?: return ""
    val (year, month, day) = REPORT_TIME.matchEntire(s)?.destructured ?: return ""
    if (rfc3339Millis(s) == null) return ""
    val y = year.toInt()
    val m = month.toInt()
    val days = when (m) {
        2 -> if (y % 4 == 0 && (y % 100 != 0 || y % 400 == 0)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }
    return if (day.toInt() <= days) s else ""
}

private const val MAX_SAFE = 9_007_199_254_740_991.0

/** A number in its range, else null: no number, below 0, or past [most]. */
private fun amount(v: JsonElement?, most: Double = MAX_SAFE): Double? {
    val p = v as? JsonPrimitive ?: return null
    if (p.isString || p.booleanOrNull != null) return null
    val d = p.doubleOrNull ?: return null
    return if (d.isFinite() && d >= 0.0 && d <= most) d else null
}

private fun whole(d: Double?): Int? = d?.takeIf { floor(it) == it }?.toInt()

/** A count of episodes: a whole number in its range, else null. */
private fun count(v: JsonElement?): Int? = whole(amount(v, ProgressLimits.EPISODES))

/** A count of anything: a whole number from 0 to 9,999, else null. 0 stays 0. */
fun wholeCount(v: JsonElement?): Int? = whole(amount(v, ProgressLimits.COUNTS))

/**
 * A progress as portal-api gives it on a list's row or a page for one thing,
 * read defensively; null where there is none to draw: no object, or one
 * without a value and without a text. A state it doesn't know is active.
 * Done more than total leaves out the size; the episodes take its place
 * where both of theirs are given.
 */
fun progressOf(v: JsonElement?): Progress? {
    val o = v as? JsonObject ?: return null
    val stateName = o["state"].stringOrNull()
    val state = ProgressState.entries.firstOrNull { it.wire == stateName } ?: ProgressState.Active
    val share = amount(o["share"], ProgressLimits.SHARE)
    var done = amount(o["done"])
    var total = amount(o["total"])
    if (done != null && total != null && done > total) {
        done = null
        total = null
    }
    val ep = o["episodes"] as? JsonObject
    val epDone = ep?.let { count(it["done"]) }
    val epOf = ep?.let { count(it["of"]) }
    // Episodes of none are none.
    val episodes = if (epDone != null && epOf != null && epOf >= 1) Episodes(epDone, epOf) else null
    if (episodes != null) {
        done = null
        total = null
    }
    val speed = amount(o["speed"])
    val left = amount(o["left"], ProgressLimits.LEFT)
    val text = plainText(o["text"], ProgressLimits.TEXT)
    if (share == null && done == null && total == null && episodes == null && speed == null && left == null && text.isEmpty()) return null
    return Progress(state, share, done, total, episodes, speed, left, text, wholeCount(o["failed"]), reportTimeOf(o["lastReport"]))
}

// ─── the facts of a progress and a row, each of its own ──────────────────────

const val FAILED_LABEL = "failed"
const val LAST_REPORT_LABEL = "last report"

/** The label of the count of how many more asked, on a list's row. */
const val MORE_LABEL = "more"

/** A fact of a progress or a row: its label, then its value. */
data class ProgressFact(val label: String, val value: String)

/** How long ago a time was, as the app writes it ([agoText]); "" for none. */
typealias Ago = (String) -> String

/** A fact as a screen reader hears it, a name and a value: "failed: 1". */
fun factSaid(f: ProgressFact): String = "${f.label}: ${f.value}"

/** A list row's "more" as a fact (0 as 0); null where the row has none. */
fun moreFact(more: Int?, locale: Locale = Locale.getDefault()): ProgressFact? =
    more?.let { ProgressFact(MORE_LABEL, number(it.toDouble(), locale)) }

/**
 * The facts a progress holds beside its value line, each its own, label then
 * value: how many failed (0 as 0) and the time since the last report. One
 * that isn't given is left out; so is a last report when no [ago] is.
 */
fun progressFacts(p: Progress, ago: Ago? = null, locale: Locale = Locale.getDefault()): List<ProgressFact> {
    val facts = mutableListOf<ProgressFact>()
    p.failed?.let { facts += ProgressFact(FAILED_LABEL, number(it.toDouble(), locale)) }
    if (p.lastReport.isNotEmpty() && ago != null) {
        val value = ago(p.lastReport)
        if (value.isNotEmpty()) facts += ProgressFact(LAST_REPORT_LABEL, value)
    }
    return facts
}

// ─── the value line ──────────────────────────────────────────────────────────

/** What the value line's parts are joined by. */
const val VALUE_JOIN = " · "

/** [x] as [locale] writes a number, with [min] to [max] digits after the
 *  point, rounded half up. */
private fun number(x: Double, locale: Locale, max: Int = 0, min: Int = 0): String =
    NumberFormat.getNumberInstance(locale).apply {
        maximumFractionDigits = max
        minimumFractionDigits = min
        roundingMode = RoundingMode.HALF_UP
    }.format(x)

/** Half up, as a person rounds. */
private fun rounded(x: Double): Long = floor(x + 0.5).toLong()

/** One digit after the point below 10, none from 10 on. */
private fun digits(n: Double, locale: Locale): String = number(n, locale, max = if (n < 10) 1 else 0)

/**
 * The share as it is written: a whole percent - "62%", in German "62 %". It
 * never says 100% before the work is done, as the design system's bar has it.
 */
fun shareText(share: Double, locale: Locale = Locale.getDefault()): String {
    val shown = if (share >= 100) 100L else minOf(99L, rounded(share))
    return NumberFormat.getPercentInstance(locale).format(shown / 100.0)
}

private val UNITS = listOf("B", "kB", "MB", "GB", "TB")

/** The unit a number of bytes is written in (an index into [UNITS]), and
 *  how many bytes one of it is: the next one up once it would round to a
 *  thousand. */
private fun unitOf(bytes: Double): Pair<Int, Double> {
    var i = 0
    var step = 1.0
    while (i < UNITS.size - 1 && rounded(bytes / step) >= 1_000) {
        i++
        step *= 1_000
    }
    return i to step
}

/** A number of bytes: "2.2 GB", "512 kB". */
fun bytesText(bytes: Double, locale: Locale = Locale.getDefault()): String {
    val (unit, step) = unitOf(bytes)
    return "${digits(bytes / step, locale)} ${UNITS[unit]}"
}

/** The bytes done of the bytes in all, in the unit of the whole: "1.4 of 2.2 GB". */
fun sizeText(done: Double, total: Double, locale: Locale = Locale.getDefault()): String {
    val (unit, step) = unitOf(total)
    val n = total / step
    // Below 10, both with one digit after the point where either has one:
    // "1.0 of 1.6 GB", "1.4 of 2.0 GB", "3 of 15 GB".
    fun fraction(v: Double) = rounded(v * 10) % 10 != 0L
    val places = if (n < 10 && unit > 0 && (fraction(n) || fraction(done / step))) 1 else 0
    return "${number(done / step, locale, places, places)} of ${number(n, locale, places, places)} ${UNITS[unit]}"
}

/** Bytes a second: "12 MB/s". */
fun speedText(bytesPerSecond: Double, locale: Locale = Locale.getDefault()): String = "${bytesText(bytesPerSecond, locale)}/s"

/** The episodes there, of how many: "3 of 8 episodes". */
fun episodesText(done: Int, of: Int, locale: Locale = Locale.getDefault()): String =
    "${number(done.toDouble(), locale)} of ${number(of.toDouble(), locale)} ${if (of == 1) "episode" else "episodes"}"

/**
 * The time still to go, rounded as people say it: "less than a minute left",
 * "about 4 minutes left", "about 1 hour left", "about 3 days left".
 */
fun leftText(seconds: Double, locale: Locale = Locale.getDefault()): String {
    if (seconds < 60) return "less than a minute left"
    fun about(n: Long, one: String, many: String) = "about ${number(n.toDouble(), locale)} ${if (n == 1L) one else many} left"
    val minutes = rounded(seconds / 60)
    if (minutes < 60) return about(minutes, "minute", "minutes")
    val hours = rounded(seconds / 3600)
    if (hours < 24) return about(hours, "hour", "hours")
    return about(rounded(seconds / 86_400), "day", "days")
}

/** Whether a speed and a time left mean something: only while it moves - on
 *  its way, at a speed that isn't 0. */
private fun moves(p: Progress): Boolean = p.state == ProgressState.Active && p.speed != 0.0

/** The amount: the size, the bytes done alone, or the episodes; "" for none. */
private fun amountText(p: Progress, locale: Locale): String = when {
    p.episodes != null -> episodesText(p.episodes.done, p.episodes.of, locale)
    p.done != null && p.total != null -> sizeText(p.done, p.total, locale)
    p.done != null -> bytesText(p.done, locale)
    else -> ""
}

/**
 * The value line, its parts in their order: the share, the size or the
 * episodes, the speed, the time left, the addon's text - "62% · 1.4 of
 * 2.2 GB · 12 MB/s · about 4 minutes left". Each that isn't given is left
 * out; a speed of 0, and a speed and a time left while nothing moves -
 * waiting, failed - are left out too.
 */
fun valueLine(p: Progress, locale: Locale = Locale.getDefault()): String {
    val parts = mutableListOf<String>()
    p.share?.let { parts += shareText(it, locale) }
    amountText(p, locale).takeIf { it.isNotEmpty() }?.let { parts += it }
    if (moves(p)) p.speed?.let { parts += speedText(it, locale) }
    if (moves(p)) p.left?.let { parts += leftText(it, locale) }
    if (p.text.isNotEmpty()) parts += p.text
    return parts.joinToString(VALUE_JOIN)
}

/** Whether the small loader stands before the value line: the share isn't
 *  known, so there is no bar, and it is on its way. */
fun showsLoader(p: Progress): Boolean = p.share == null && p.state == ProgressState.Active

/** Whether a progress draws anything: a bar, the loader or a value line. One
 *  that doesn't shows none of its facts either, and says none. */
fun drawsSomething(p: Progress): Boolean = p.share != null || showsLoader(p) || valueLine(p).isNotEmpty()

/**
 * What a screen reader hears of a progress: the share, the amount and the
 * addon's words, "62%, 1.4 of 2.2 GB" - not the speed and the time left,
 * which change at every read - then each fact as a name and a value:
 * "failed: 1, last report: 21m".
 */
fun spokenValue(p: Progress, ago: Ago? = null, locale: Locale = Locale.getDefault()): String {
    val parts = mutableListOf<String>()
    p.share?.let { parts += shareText(it, locale) }
    amountText(p, locale).takeIf { it.isNotEmpty() }?.let { parts += it }
    if (p.text.isNotEmpty()) parts += p.text
    if (drawsSomething(p)) progressFacts(p, ago, locale).forEach { parts += factSaid(it) }
    return parts.joinToString(", ")
}

// ─── reading again (19.8) ────────────────────────────────────────────────────

/** How often a page reads again while one of its progresses is on its way,
 *  and while all of them wait. */
const val READ_AGAIN_MOVING_MS = 5_000L
const val READ_AGAIN_WAITING_MS = 30_000L

/** A list's row, or a page for one thing, as far as reading again and telling
 *  a screen reader go. */
data class ProgressThing(val key: String, val title: String, val status: Status?, val progress: Progress?)

/** A content's rows, or its page; none for any other template. */
fun thingsOf(content: ContributionContent): List<ProgressThing> = when (content) {
    is ContributionContent.ListOf -> {
        content.items.mapIndexed { i, item -> ProgressThing(content.followed.keys[i], item.title, item.status, item.progress) }
    }
    is ContributionContent.OneThing -> content.detail.let { listOf(ProgressThing("page", it.title, it.status, it.progress)) }
    else -> emptyList()
}

/** When a page that shows these reads again: in 5 seconds where one is on its
 *  way, in 30 where every one that hasn't failed waits, and never (null)
 *  where none shows or every one failed. */
fun readAgainIn(things: List<ProgressThing>): Long? {
    val states = things.mapNotNull { it.progress?.state }
    return when {
        ProgressState.Active in states -> READ_AGAIN_MOVING_MS
        ProgressState.Waiting in states -> READ_AGAIN_WAITING_MS
        else -> null
    }
}

/**
 * What a screen reader is told once a page read again: for each row, or the
 * page, whose status changed, or whose progress ended - gone, or failed -
 * its title and its status, "Sintel, being prepared", once. A progress that
 * failed without a status is told with its value. Nothing for a number that
 * moved, or a row that came or left.
 */
fun toldOnRead(before: List<ProgressThing>, after: List<ProgressThing>): List<String> = after.mapNotNull { now ->
    val was = before.firstOrNull { it.key == now.key } ?: return@mapNotNull null
    val statusChanged = was.status?.text.orEmpty() != now.status?.text.orEmpty()
    val ended = was.progress != null && was.progress.state != ProgressState.Failed &&
        (now.progress == null || now.progress.state == ProgressState.Failed)
    if (!statusChanged && !ended) return@mapNotNull null
    val what = now.status?.text.orEmpty().ifEmpty {
        now.progress?.takeIf { it.state == ProgressState.Failed }?.let { spokenValue(it) }.orEmpty()
    }
    when {
        what.isEmpty() -> null
        now.title.isEmpty() -> what
        else -> "${now.title}, $what"
    }
}
