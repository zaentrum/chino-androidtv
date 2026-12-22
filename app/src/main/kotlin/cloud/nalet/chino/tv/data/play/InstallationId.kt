package cloud.nalet.chino.tv.data.play

import java.io.File
import java.security.SecureRandom

private val INSTALLATION_ID = Regex("[0-9a-f]{32}")

/**
 * The app's installation id (the specification's "Account lock"): 16 random
 * bytes in hex, made at the first ask and kept in [dir], which signing out
 * and another server leave alone. The app passes its no-backup files: kept
 * across updates, gone with the app's data, and never restored onto another
 * TV.
 */
class InstallationId(private val dir: () -> File) {
    private var held: String? = null

    /** Blocking the first time: it reads the file. */
    @Synchronized
    fun value(): String {
        held?.let { return it }
        val file = File(dir(), FILE)
        val kept = runCatching { file.readText().trim() }.getOrNull()?.takeIf { INSTALLATION_ID.matches(it) }
        val id = kept ?: fresh().also { made ->
            // Not written: the same one for as long as the app runs.
            runCatching { file.writeText(made) }
        }
        held = id
        return id
    }

    private fun fresh(): String =
        ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private companion object {
        const val FILE = "installation_id"
    }
}
