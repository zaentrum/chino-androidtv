package cloud.nalet.chino.tv.data.addons

/*
 * Where an addon's content leads on a TV (docs/chino, addons in the apps,
 * 19.5.3 and 19.5.4): a card or a row of a library title opens the app's
 * own title page; one that names a page for one thing of the same addon
 * opens that page, where the person's list names it; any other opens
 * nothing, and is drawn as a card or a row without an open. Pure, as
 * chino-web's lib/addonPages.ts.
 */

/** A page of an addon: the addon, the contribution, and what opened a page
 *  for one thing - its values, by their names. */
data class AddonRoute(val addon: String, val key: String, val values: Map<String, String> = emptyMap())

/** Where an open of an addon's content leads. */
sealed interface Leads {
    /** A library title: the app's own title page. */
    data class Title(val id: String) : Leads

    /** A page for one thing of the same addon, with the values the open gives. */
    data class Page(val route: AddonRoute) : Leads
}

/**
 * Where [open] of [addon]'s content leads: a library title to the app's own
 * title page; a page for one thing of the same addon to its page, with the
 * values the open gives - where the person's [list] names that page. null
 * where it leads nowhere: a page for one thing the list doesn't name, or
 * names in another slot, opens nothing.
 */
fun leadsTo(open: ContentOpen, addon: String, list: List<Contribution>): Leads? = when (open) {
    is ContentOpen.Item -> Leads.Title(open.item)
    is ContentOpen.Page -> {
        val page = list.firstOrNull { it.addon == addon && it.key == open.key }
        if (page == null || page.slot != Slot.Detail) null else Leads.Page(AddonRoute(addon, open.key, open.with))
    }
}

private fun reachableCard(card: Card, leads: (ContentOpen) -> Boolean): Card =
    if (card.open != null && !leads(card.open)) card.copy(open = null) else card

private fun reachableRows(rows: List<CardRow>, leads: (ContentOpen) -> Boolean): List<CardRow> =
    rows.map { row -> row.copy(items = row.items.map { reachableCard(it, leads) }) }

/**
 * [content] with each open that leads nowhere taken off ([leads] false), so
 * that its card or its row is drawn and opens nothing, as one without an
 * open: no button that does nothing.
 */
fun reachableOpens(content: ContributionContent, leads: (ContentOpen) -> Boolean): ContributionContent = when (content) {
    is ContributionContent.Cards -> content.copy(items = content.items.map { reachableCard(it, leads) })
    is ContributionContent.Rows -> content.copy(rows = reachableRows(content.rows, leads))
    is ContributionContent.ListOf -> content.copy(
        items = content.items.map { if (it.open != null && !leads(it.open)) it.copy(open = null) else it },
    )
    is ContributionContent.OneThing -> content.copy(detail = content.detail.copy(sections = reachableRows(content.detail.sections, leads)))
    is ContributionContent.Facts -> content
}
