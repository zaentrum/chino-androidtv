package cloud.nalet.chino.tv.data.addons

/*
 * An addon's sections on a title's page (docs/chino, addons in the apps,
 * 19.5.2): a section for each contribution to `title.section`, three at the
 * most, after "more like this", or last on the page where the title has
 * none - facts, or a row of cards.
 *
 * The page hands a section the catalog's id of the title, and nothing else:
 * portal-api reads the title's kind and its identities outside the library
 * from the catalog itself. A section is asked once the page's own parts
 * show, and again only for another title or another list of contributions;
 * one with nothing in it and one that failed are left out with their
 * heading. Nothing of an addon joins the page's row of actions.
 *
 * As chino-web's lib/titleSections.ts has it.
 */

/** The sections a title's page shows: the contributions to
 *  `title.section`, in the order of the list, three at the most. */
fun titleSectionsOf(list: List<Contribution>): List<Contribution> =
    inSlot(list, Slot.TitleSection).take(SLOT_LIMITS.getValue(Slot.TitleSection))

/**
 * The catalog id a title's page asks its sections for: a movie's or a
 * series' own; for an episode, its show's, as an episode's page is its
 * show's. null for anything else, and for an episode without a show: no
 * section is asked.
 */
fun sectionTitleId(kind: String?, parentId: String?, id: String): String? {
    if (id.isEmpty()) return null
    if (kind == "movie" || kind == "series") return id
    if (kind == "episode" && !parentId.isNullOrEmpty()) return parentId
    return null
}

/** What a section is handed: the title's catalog id, as `title`. */
fun sectionValues(titleId: String): Map<String, String> = mapOf("title" to titleId)

/**
 * How the sections that show stand on a TV's page (figure 19.6): facts take
 * no focus, so each run of facts goes with the row of cards after it - it
 * scrolls into view with that row - and the facts after the last row go
 * with the page's last row, whichever it is ([trailing]).
 */
data class SectionGroups<T>(
    /** Each row of cards, with the facts that stand before it. */
    val rows: List<Pair<List<T>, T>>,
    /** The facts after the last row of cards. */
    val trailing: List<T>,
)

/** [shown] - the sections that show, in their order - as a TV's page
 *  stands them ([SectionGroups]); [isRow] tells a row of cards. */
fun <T> sectionGroups(shown: List<T>, isRow: (T) -> Boolean): SectionGroups<T> {
    val rows = mutableListOf<Pair<List<T>, T>>()
    var facts = mutableListOf<T>()
    for (s in shown) {
        if (isRow(s)) {
            rows += facts.toList() to s
            facts = mutableListOf()
        } else {
            facts += s
        }
    }
    return SectionGroups(rows, facts)
}
