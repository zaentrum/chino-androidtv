package cloud.nalet.chino.tv.ui.addons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import cloud.nalet.chino.tv.data.addons.Badge
import cloud.nalet.chino.tv.data.addons.Card
import cloud.nalet.chino.tv.data.addons.CardRow
import cloud.nalet.chino.tv.data.addons.ContentAction
import cloud.nalet.chino.tv.data.addons.ContentOpen
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.Detail
import cloud.nalet.chino.tv.data.addons.Fact
import cloud.nalet.chino.tv.data.addons.ListItem
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.Status
import cloud.nalet.chino.tv.data.addons.StatusState
import cloud.nalet.chino.tv.data.addons.Template
import cloud.nalet.chino.tv.data.addons.Tone
import cloud.nalet.chino.tv.data.rfc3339Millis
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.test.FakeImageLoaderEngine
import kotlinx.serialization.json.JsonPrimitive

/*
 * What the templates' tests draw: an addon's content as the spec's figures
 * show it (19.10, 19.13, 19.16, 19.18), and its pictures painted here - no
 * picture comes from a network.
 */

/** The server's origin the pictures are on, in the tests. */
internal const val ORIGIN = "https://media.example.org"

internal const val PICTURES = "/api/portal/contributions/chino/requests/pictures/"

/** The moment the tests' "how long ago" is told from: noon, 2 November. */
internal val NOW: Long = rfc3339Millis("2026-11-02T12:00:00Z")!!

/** A picture's sealed path; its colours are [painted]'s. */
internal fun picture(name: String) = "${PICTURES}s1.$name"

/** The colours a picture is painted in, by its name: top and bottom. */
private val painted = mapOf(
    "green" to (0xFF4A6B2E to 0xFF14180E),
    "purple" to (0xFF4C2A6B to 0xFF160E1E),
    "brown" to (0xFF6B4626 to 0xFF1C130B),
    "red" to (0xFF6B2E2E to 0xFF1C0E0E),
    "teal" to (0xFF2A5A6B to 0xFF0E191C),
    "olive" to (0xFF6B5A26 to 0xFF1C180B),
)

private fun paint(top: Long, bottom: Long): Bitmap {
    val bitmap = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888)
    val paint = Paint().apply {
        shader = LinearGradient(0f, 0f, 0f, 300f, top.toInt(), bottom.toInt(), Shader.TileMode.CLAMP)
    }
    Canvas(bitmap).drawRect(0f, 0f, 200f, 300f, paint)
    return bitmap
}

/** A loader that paints every sample picture and fails every other. */
@OptIn(ExperimentalCoilApi::class)
internal fun paintedPictures(context: Context): ImageLoader {
    val engine = FakeImageLoaderEngine.Builder().apply {
        for ((name, colours) in painted) {
            intercept(ORIGIN + picture(name), BitmapDrawable(context.resources, paint(colours.first, colours.second)))
        }
    }.build()
    return ImageLoader.Builder(context).components { add(engine) }.build()
}

internal fun card(title: String, line: String, colour: String?, badge: Badge? = null, open: ContentOpen? = ContentOpen.Item(title)) =
    Card(title, line, colour?.let(::picture).orEmpty(), badge, open)

internal val ASKED = Badge("asked for", Tone.Blue)
internal val IN_LIBRARY = Badge("in library", Tone.Green)

internal val TRENDING = listOf(
    card("Monkaa", "2013", "purple", ASKED),
    card("Sintel", "2010", "brown", IN_LIBRARY),
    card("Glass Half", "", "teal"),
    card("Big Buck Bunny", "2008", "green", IN_LIBRARY),
    card("The Daily Dweebs", "2017", "olive"),
    card("Tears of Steel", "2012", null, IN_LIBRARY),
)

internal val NEW_RELEASES = listOf(
    card("Wing It!", "2023", "green"),
    card("Spring", "", "purple"),
    card("Coffee Run", "2020", "olive", open = null),
    card("Charge", "2022", "teal"),
)

internal val ROWS = listOf(CardRow("trending this week", TRENDING), CardRow("new releases", NEW_RELEASES))

private fun action(key: String, label: String, danger: Boolean = false, confirm: String = "") =
    ContentAction(key, label, mapOf("item" to JsonPrimitive("wing-it")), danger, confirm)

internal val REQUEST = action("request", "request")

internal val ITEMS = listOf(
    ListItem("Wing It!", "2023", "asked by Anna", picture("green"), Status("waiting for approval", StatusState.Neutral),
        "2026-11-02T11:55:00Z", ContentOpen.Item("wing-it"), listOf(action("approve", "approve"), action("decline", "decline", danger = true))),
    ListItem("Monkaa", "2013", "", picture("purple"), Status("on its way", StatusState.Information),
        "2026-11-02T09:00:00Z", ContentOpen.Item("monkaa"), emptyList()),
    ListItem("Sintel", "2010", "asked by Anna", picture("brown"), Status("in the library", StatusState.Success),
        "2026-10-31T12:00:00Z", ContentOpen.Item("sintel"), emptyList()),
    ListItem("Hero", "2018", "", picture("red"), Status("declined", StatusState.Warning),
        "2026-10-20T12:00:00Z", null, listOf(action("ask-again", "ask again"))),
)

internal val WING_IT = Detail(
    title = "Wing It!",
    picture = picture("green"),
    facts = listOf(Fact("year", "2023", ""), Fact("runtime", "4 min", ""), Fact("genres", "animation, comedy", "")),
    text = "An engineer and her eager helper build a rocket in a barn. One of them wants it tested first; the other wants to fly tonight.",
    status = null,
    actions = listOf(REQUEST, action("later", "later"), action("remove", "remove", danger = true, confirm = "Remove Wing It! from the requests?")),
    sections = listOf(
        CardRow(
            "similar",
            listOf(
                card("Hero", "2018", "red"),
                card("Glass Half", "2015", "teal"),
                card("The Daily Dweebs", "2017", "olive"),
                card("Monkaa", "2013", "purple"),
                card("Coffee Run", "2020", null),
            ),
        ),
    ),
)

internal val FACTS = listOf(
    Fact("asked by", "Anna", ""),
    Fact("asked", "", "2026-10-28T12:00:00Z"),
    Fact("state", "waiting for approval", ""),
)

internal fun contribution(template: Template, slot: Slot = Slot.Page, key: String = "discover", title: String = "discover") =
    Contribution(addon = "requests", addonTitle = "requests", key = key, slot = slot, template = template, title = title, icon = "")
