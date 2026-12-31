package cloud.nalet.chino.tv.ui.detail

import cloud.nalet.chino.tv.data.WrongShown
import cloud.nalet.chino.tv.data.model.WrongState
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Flag
import com.composables.icons.lucide.Lucide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The menu's one item for every state (6.C31): its icon and its words. */
class WrongMenuItemTest {
    @Test
    fun `a check where the word stands as reported, a flag everywhere else`() {
        for ((shown, icon, text) in listOf(
            Triple(WrongShown(), Lucide.Flag, "wrong movie"),
            Triple(WrongShown(WrongState.Reported), Lucide.Check, "wrong movie · reported"),
            Triple(WrongShown(WrongState.Corrected), Lucide.Flag, "wrong movie · corrected"),
            Triple(WrongShown(WrongState.Checked), Lucide.Flag, "wrong movie · checked"),
            Triple(WrongShown(failed = true), Lucide.Flag, "wrong movie · not sent"),
            Triple(WrongShown(WrongState.Reported, failed = true), Lucide.Check, "wrong movie · reported · not sent"),
            Triple(WrongShown(WrongState.Checked, failed = true), Lucide.Flag, "wrong movie · checked · not sent"),
        )) {
            val item = wrongAction(WrongKind.Movie, shown) {}
            assertEquals(text, icon, item.icon)
            assertEquals(text, item.label)
            assertTrue("a press leaves the menu open", item.keepsOpen)
        }
    }
}
