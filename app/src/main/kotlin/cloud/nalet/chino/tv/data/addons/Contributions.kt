package cloud.nalet.chino.tv.data.addons

import cloud.nalet.chino.tv.data.stringOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.floor

/*
 * What the server's addons add to the TV (docs/chino, addons in the apps,
 * 19.8): the list of the person's contributions, asked of portal-api's
 * GET /api/portal/contributions/chino?schema=1 (ContributionsStore), read
 * here as chino-web reads it.
 *
 * A contribution whose slot or template the TV doesn't know is left out
 * whole, as is one that isn't a contribution at all; a field the TV doesn't
 * know is ignored. Of each slot the TV shows as many as schema 1 lets all
 * addons show together, the first ones of the list (19.3.5). A title and an
 * addon's name are plain text, cut at 40 characters, as every text of an
 * addon is.
 */

/** The highest schema of the section the TV knows; the list is asked with it. */
const val CONTRIBUTIONS_SCHEMA = 1

/** portal-api's list of the person's contributions, on the server's own
 *  origin; a contribution's content and its actions are under it. */
const val CONTRIBUTIONS_PATH = "/api/portal/contributions/chino"

/** The slots of schema 1 (19.6), by the names the list gives them. */
enum class Slot(val wire: String) {
    SearchGroup("search.group"),
    TitleSection("title.section"),
    Page("page"),
    Detail("detail"),
}

/** The templates of schema 1 (19.6), by the names the list gives them. */
enum class Template(val wire: String) {
    Cards("cards"),
    Facts("facts"),
    Rows("rows"),
    List("list"),
    Detail("detail"),
}

/** The templates each slot takes. */
val SLOT_TEMPLATES: Map<Slot, Set<Template>> = mapOf(
    Slot.SearchGroup to setOf(Template.Cards),
    Slot.TitleSection to setOf(Template.Facts, Template.Cards),
    Slot.Page to setOf(Template.Rows, Template.List),
    Slot.Detail to setOf(Template.Detail),
)

/** How many of a slot the TV shows, of all addons together (19.3.5); a page
 *  for one thing is opened from its own addon's card, and has no such limit. */
val SLOT_LIMITS: Map<Slot, Int> = mapOf(
    Slot.SearchGroup to 2,
    Slot.TitleSection to 3,
    Slot.Page to 4,
)

/** One contribution as the TV keeps it. */
data class Contribution(
    /** The addon's key, as portal-api names it in a contribution's routes. */
    val addon: String,
    /** The addon's name, as the portal has it for its app: the heading's
     *  first part. Its key where the list gives none. */
    val addonTitle: String,
    val key: String,
    val slot: Slot,
    val template: Template,
    /** The heading's second part; "" for a page for one thing, which is
     *  named by what it shows. */
    val title: String,
    /** A page's icon on **more**: a name of the portal's palette, else the
     *  puzzle ([PAGE_ICON_NAMES]). */
    val icon: String,
)

/** A contribution left out because it needs a newer schema than the TV knows. */
data class NewerContribution(val addon: String, val key: String)

/** The list, as it was answered. */
data class ContributionList(
    val schema: Int,
    /** When portal-api read it, RFC 3339; "" where it didn't say. */
    val readAt: String,
    val contributions: kotlin.collections.List<Contribution>,
    val newer: kotlin.collections.List<NewerContribution>,
)

/** An addon's key: a label of the platform's names. */
val ADDON_KEY = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

/** A contribution's key (19.3.1), and an action's. */
val CONTRIBUTION_KEY = Regex("[a-z][a-z0-9-]{0,31}")

/** How long a contribution's title is at the most, and its addon's name, as
 *  the TV draws them in a heading (19.3.5: a title, 40 characters). */
const val LIST_TITLE_LIMIT = 40

/** Between the addon's name and the contribution's title in a heading, and
 *  in what a screen reader hears of it: "requests · discover". */
const val HEADING_DOT = " · "

/** The icons a page may name: the portal's palette, so a page shows the
 *  same glyph on the launchpad, in chino-web and here. Any other name is the
 *  puzzle, the portal's icon for an installed addon. */
val PAGE_ICON_NAMES: kotlin.collections.List<String> = listOf(
    "library", "radar", "download", "tv", "music", "clapperboard", "settings", "layout-grid", "server", "boxes",
    "globe", "wrench", "file-text", "image", "list-video", "users", "gauge", "database", "puzzle",
)

private val CASE_CHANGE = Regex("([a-z0-9])([A-Z])")
private val SPACES = Regex("""[\s_]+""")

/** An icon's name as one of [PAGE_ICON_NAMES]: kebab or lower case as the
 *  portal stores it ("list-video"), or as lucide spells the export
 *  ("ListVideo"); else the puzzle. */
fun pageIconName(raw: String?): String {
    val name = raw?.trim()
        ?.replace(CASE_CHANGE, "\$1-\$2")
        ?.replace(SPACES, "-")
        ?.lowercase()
    return if (name != null && name in PAGE_ICON_NAMES) name else "puzzle"
}

private fun slotOf(v: JsonElement?): Slot? = v.stringOrNull()?.let { s -> Slot.entries.firstOrNull { it.wire == s } }

private fun templateOf(v: JsonElement?): Template? = v.stringOrNull()?.let { s -> Template.entries.firstOrNull { it.wire == s } }

/** Whether the TV draws [template] in [slot]. */
fun drawn(slot: Slot?, template: Template?): Boolean =
    slot != null && template != null && SLOT_TEMPLATES[slot]?.contains(template) == true

/** A whole number from [low] to [high], as JSON writes one: 1 and 1.0 alike,
 *  never "1" or true. */
internal fun wholeNumber(v: JsonElement?, low: Int, high: Int): Int? {
    val p = v as? JsonPrimitive ?: return null
    if (p.isString) return null
    val d = p.doubleOrNull ?: return null
    if (!d.isFinite() || floor(d) != d || d < low || d > high) return null
    return d.toInt()
}

/**
 * The list in an answer of GET /api/portal/contributions/chino, read
 * defensively; null where the answer is none the TV can read: no object, or
 * a schema that isn't one from 1 to the one it asked with. What isn't a
 * contribution the TV knows is left out whole: no addon or key of their
 * shapes, a slot or a template it doesn't know, a group, a section or a page
 * without a title, one named twice. Of a slot, as many as the TV shows.
 */
fun contributionListOf(raw: JsonElement?, asked: Int = CONTRIBUTIONS_SCHEMA): ContributionList? {
    val doc = raw as? JsonObject ?: return null
    val schema = wholeNumber(doc["schema"], 1, asked) ?: return null
    val contributions = mutableListOf<Contribution>()
    val seen = mutableSetOf<String>()
    val shown = mutableMapOf<Slot, Int>()
    (doc["contributions"] as? JsonArray)?.forEach { entry ->
        val c = entry as? JsonObject ?: return@forEach
        val addon = c["addon"].stringOrNull().orEmpty()
        val key = c["key"].stringOrNull().orEmpty()
        if (!ADDON_KEY.matches(addon) || !CONTRIBUTION_KEY.matches(key)) return@forEach
        val slot = slotOf(c["slot"])
        val template = templateOf(c["template"])
        if (slot == null || template == null || !drawn(slot, template)) return@forEach
        val title = trimText(plainText(c["title"], LIST_TITLE_LIMIT))
        if (slot != Slot.Detail && title.isEmpty()) return@forEach
        val id = "$addon/$key"
        if (id in seen) return@forEach
        val limit = SLOT_LIMITS[slot]
        if (limit != null && (shown[slot] ?: 0) >= limit) return@forEach
        seen += id
        shown[slot] = (shown[slot] ?: 0) + 1
        contributions += Contribution(
            addon = addon,
            addonTitle = trimText(plainText(c["addonTitle"], LIST_TITLE_LIMIT)).ifEmpty { addon },
            key = key,
            slot = slot,
            template = template,
            title = if (slot == Slot.Detail) "" else title,
            icon = pageIconName(c["icon"].stringOrNull()),
        )
    }
    val newer = (doc["newer"] as? JsonArray).orEmpty().mapNotNull { entry ->
        val n = entry as? JsonObject ?: return@mapNotNull null
        val addon = n["addon"].stringOrNull().orEmpty()
        val key = n["key"].stringOrNull().orEmpty()
        if (addon.isEmpty() || key.isEmpty()) null else NewerContribution(addon, key)
    }
    return ContributionList(schema, doc["readAt"].stringOrNull().orEmpty(), contributions, newer)
}

/** The contributions to [slot], in the order the list gives them. */
fun inSlot(list: kotlin.collections.List<Contribution>, slot: Slot): kotlin.collections.List<Contribution> =
    list.filter { it.slot == slot }

/** The contribution of [addon] named [key], of the list the TV shows; null
 *  where it has none (19.8: a page is looked up in the connected server's
 *  list alone). */
fun findContribution(list: kotlin.collections.List<Contribution>, addon: String, key: String): Contribution? =
    list.firstOrNull { it.addon == addon && it.key == key }
