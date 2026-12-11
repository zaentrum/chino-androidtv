package cloud.nalet.chino.tv.data.addons

import java.net.URLDecoder

/*
 * An addon's pages on a TV, and the way to them (docs/chino, addons in the
 * apps, 19.5.3 to 19.5.5): a page of the addon's own - rows of cards, or a
 * list - and a page for one thing, in the frame; what a card or a row of an
 * addon opens; and the pages behind **more**, at the rail's foot.
 *
 * A card or a row of a library title opens the app's own title page; one
 * that names a page for one thing of the same addon opens that page, where
 * the person's list names it; any other opens nothing, and is drawn as a
 * card or a row without an open.
 *
 * A page is named by its addon, its contribution and, for a page for one
 * thing, the values that opened it. It is looked up in the list of the
 * person's contributions, of the server the TV is connected to (19.8): one
 * the list doesn't name, or names in a slot of no page, is gone once the
 * list is known - the TV goes back one step - and a page waits while the
 * list is still asked for. Pure, as chino-web's lib/addonPages.ts.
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

// ─── a page, looked up ───────────────────────────────────────────────────────

/** The slots whose contributions are pages: an addon's own, and a page for
 *  one thing. */
val PAGE_SLOTS: Set<Slot> = setOf(Slot.Page, Slot.Detail)

/** What the page of a route shows, by the list. */
sealed interface PageLookup {
    /** The list names it: the page, with what it is handed. */
    data class Page(val contribution: Contribution, val values: Map<String, String>) : PageLookup

    /** The list is still asked for: nothing for 0.4 seconds, then blocks. */
    data object Waiting : PageLookup

    /** The list couldn't be read and the TV knows none: why - the server's
     *  [status], or null where it couldn't be reached - and "try again". */
    data class Failed(val status: Int?) : PageLookup

    /** The list is known and doesn't name it: the TV goes back one step. */
    data object Gone : PageLookup
}

/**
 * What the page of [route] shows, by the person's [list] and what the TV
 * [known]s of it. A page of the addon's own is handed nothing (19.3.2); a
 * page for one thing the values that opened it.
 */
fun pageLookup(list: List<Contribution>, route: AddonRoute, known: ListKnown): PageLookup {
    val c = findContribution(list, route.addon, route.key)
    if (c != null && c.slot in PAGE_SLOTS) {
        return PageLookup.Page(c, if (c.slot == Slot.Detail) route.values else emptyMap())
    }
    if (c != null) return PageLookup.Gone
    return when (known) {
        ListKnown.Waiting -> PageLookup.Waiting
        ListKnown.Answered, ListKnown.Off -> PageLookup.Gone
        ListKnown.Unreachable -> PageLookup.Failed(null)
        is ListKnown.Failed -> PageLookup.Failed(known.status)
    }
}

// ─── the pages behind more ───────────────────────────────────────────────────

/** The pages **more** offers: the contributions to `page`, in the order of
 *  the list, four at the most (19.5.5). None: no **more** on the rail. */
fun pagesInMore(list: List<Contribution>): List<Contribution> = inSlot(list, Slot.Page).take(SLOT_LIMITS.getValue(Slot.Page))

/** A page's item on **more**, as a screen reader hears it: its title, then
 *  the addon's name - "discover · requests" (19.13). */
fun moreItemName(c: Contribution): String = "${c.title}$HEADING_DOT${c.addonTitle}"

// ─── a page's values on the way ──────────────────────────────────────────────

/** [values] as they travel with a page's route: form-encoded, sorted by
 *  name; "" for none. */
fun routeValues(values: Map<String, String>): String =
    values.entries.sortedBy { it.key }.joinToString("&") { (k, v) -> "${formEncode(k)}=${formEncode(v)}" }

/** The values [form] carries ([routeValues]); a pair with no name, or that
 *  can't be read, is left out. */
fun valuesOfRoute(form: String): Map<String, String> = form.split('&')
    .filter { it.isNotEmpty() }
    .mapNotNull { pair ->
        val at = pair.indexOf('=')
        val name = runCatching { URLDecoder.decode(if (at < 0) pair else pair.substring(0, at), "UTF-8") }.getOrNull()
        val value = runCatching { if (at < 0) "" else URLDecoder.decode(pair.substring(at + 1), "UTF-8") }.getOrNull()
        if (name.isNullOrEmpty() || value == null) null else name to value
    }
    .toMap()
