package cloud.nalet.chino.tv.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoPage
import cloud.nalet.chino.tv.ui.theme.ChinoText
import kotlinx.coroutines.launch

/** Where the privacy policy is published: the address the Samsung TV app
 *  shows too. */
internal const val PRIVACY_ADDRESS = "https://zaentrum.github.io/docs/privacy/"

/** The app's copy of the policy, `docs/privacy.md` of the zaentrum
 *  repository as it is. */
internal const val PRIVACY_ASSET = "privacy.md"

/** How much of what is on the screen one press of UP or DOWN moves. */
private const val STEP = 0.6f

/** A block of the policy: what its Markdown uses. */
internal sealed interface PolicyBlock {
    data class Heading(val level: Int, val text: String) : PolicyBlock
    data class Paragraph(val text: String) : PolicyBlock
    data class Item(val text: String) : PolicyBlock
    /** One line of a table, [head] its first. */
    data class Line(val cells: List<String>, val head: Boolean) : PolicyBlock
}

/** [markdown] by the line, as the policy is written: headings, list items,
 *  table lines, and a paragraph on each other line. */
internal fun policyBlocks(markdown: String): List<PolicyBlock> {
    val lines = markdown.lines().map { it.trim() }
    return lines.mapIndexedNotNull { i, line ->
        when {
            line.isEmpty() -> null
            line.startsWith("#") -> PolicyBlock.Heading(line.takeWhile { it == '#' }.length, line.trimStart('#').trim())
            line.startsWith("- ") -> PolicyBlock.Item(line.drop(2))
            line.startsWith("|") -> {
                val cells = line.trim('|').split('|').map { it.trim() }
                // The dashes under a table's first line draw nothing.
                if (cells.all { cell -> cell.all { it == '-' || it == ':' } }) null
                else PolicyBlock.Line(cells, head = lines.getOrNull(i + 1)?.startsWith("|-") == true ||
                    lines.getOrNull(i + 1)?.startsWith("| -") == true)
            }
            else -> PolicyBlock.Paragraph(line)
        }
    }
}

/** A line's text with what stands between `**` in bold. */
private fun bold(text: String) = buildAnnotatedString {
    text.split("**").forEachIndexed { i, part ->
        if (i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = ChinoFg)) { append(part) }
        else append(part)
    }
}

/**
 * The privacy policy (section 16.4.6): a TV has no browser, so the whole text
 * and the address it is published at, on a screen of its own. Nothing here
 * takes OK: the focus rests on the text, UP and DOWN scroll it, and BACK
 * closes the screen. The title and the address stay while the text scrolls.
 */
@Composable
fun PrivacyScreen() {
    val context = LocalContext.current
    val blocks = remember {
        policyBlocks(context.assets.open(PRIVACY_ASSET).bufferedReader().use { it.readText() })
    }
    val scroll: ScrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var height by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    ChinoPage {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "privacy policy",
                style = MaterialTheme.typography.headlineSmall,
                color = ChinoFg,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            Row(
                modifier = Modifier.semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(text = "address", color = ChinoMuted)
                Text(text = PRIVACY_ADDRESS, color = ChinoAccent)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .onSizeChanged { height = it.height }
                    .focusRequester(focus)
                    .onKeyEvent { e ->
                        val by = when (e.key) {
                            Key.DirectionUp -> -height * STEP
                            Key.DirectionDown -> height * STEP
                            else -> return@onKeyEvent false
                        }
                        if (e.type == KeyEventType.KeyDown) {
                            scope.launch { scroll.animateScrollTo((scroll.value + by).toInt().coerceIn(0, scroll.maxValue)) }
                        }
                        true
                    }
                    .focusable()
                    .verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                blocks.forEach { Block(it) }
            }
        }
    }
}

@Composable
private fun Block(block: PolicyBlock) {
    val wide = Modifier.widthIn(max = 760.dp)
    when (block) {
        is PolicyBlock.Heading -> Text(
            text = block.text,
            color = ChinoFg,
            fontWeight = FontWeight.SemiBold,
            fontSize = if (block.level == 1) 20.sp else 18.sp,
            modifier = wide.padding(top = 12.dp).semantics { heading() },
        )
        is PolicyBlock.Paragraph -> Text(text = bold(block.text), color = ChinoText, fontSize = 15.sp, modifier = wide)
        is PolicyBlock.Item -> Row(modifier = wide, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.padding(top = 8.dp).size(5.dp).background(ChinoMuted, RectangleShape))
            Text(text = bold(block.text), color = ChinoText, fontSize = 15.sp)
        }
        is PolicyBlock.Line -> Row(
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            block.cells.forEach { cell ->
                Text(
                    text = bold(cell),
                    color = if (block.head) ChinoFg else ChinoText,
                    fontWeight = if (block.head) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
