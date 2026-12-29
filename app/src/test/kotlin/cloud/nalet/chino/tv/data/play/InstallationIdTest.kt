package cloud.nalet.chino.tv.data.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The id this TV's play sessions name it by. */
class InstallationIdTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `it is made once, kept, and gone with the app's data`() {
        val data = folder.newFolder("data")
        val id = InstallationId { data }.value()
        assertTrue(id, id.matches(Regex("[0-9a-f]{32}")))
        assertEquals("kept over a restart, and an update", id, InstallationId { data }.value())
        // The app's data cleared, or the app installed again.
        File(data, "installation_id").delete()
        assertNotEquals(id, InstallationId { data }.value())
    }
}
