package cloud.nalet.chino.tv.data.addons

/*
 * What the server's addons add to the app, as settings name it (docs/chino,
 * addons in the apps, 19.10 and figure 19.21): a group **addons**, there
 * while the server has a contribution for the person, with each addon by its
 * name and what it adds, in the app's own words (19.13). It is read off the
 * list the TV shows for the account active (ContributionsStore), the one
 * search, a title's page and **more** draw from, so it names what the TV
 * shows and nothing else. Pure, as chino-web's lib/serverAdds.ts and the
 * phone's.
 */

/** The group's heading and its sentence (19.13). */
const val ADDONS = "addons"
const val ADDONS_SENTENCE = "What the people who run this server added to the app."

/** What an addon can add, in the app's own words, in the order 19.13 gives
 *  them: a group in search, a section on a title's page, its pages. */
enum class Adds(val words: String) {
    Search("search"),
    TitlePage("a title's page"),
    Pages("pages"),
}

/** Where a contribution shows, in those words: a page of the addon's own and
 *  a page for one thing are both its pages. */
fun addsOf(slot: Slot): Adds = when (slot) {
    Slot.SearchGroup -> Adds.Search
    Slot.TitleSection -> Adds.TitlePage
    Slot.Page, Slot.Detail -> Adds.Pages
}

/** An addon's row in the group: its key, which tells two addons of one name
 *  apart; its name, as the list first gives it; and what it adds, each once,
 *  in the order of [Adds]. */
data class AddonAdds(val addon: String, val name: String, val adds: List<Adds>)

/**
 * The group's rows for the person's [list]: each addon the list names, in
 * the order it first names them, with what it adds; null where the list
 * names no contribution - the server offers none, none is approved for the
 * person, every one is switched off, or the list isn't known - and settings
 * have no group (19.12).
 */
fun addonsGroup(list: List<Contribution>): List<AddonAdds>? {
    val rows = linkedMapOf<String, Pair<String, MutableSet<Adds>>>()
    for (c in list) {
        rows.getOrPut(c.addon) { c.addonTitle to mutableSetOf() }.second += addsOf(c.slot)
    }
    if (rows.isEmpty()) return null
    return rows.map { (addon, row) -> AddonAdds(addon, row.first, Adds.entries.filter { it in row.second }) }
}

/** What an addon adds, as its row says it: "search · a title's page · pages". */
fun addsText(adds: List<Adds>): String = adds.joinToString(HEADING_DOT) { it.words }
