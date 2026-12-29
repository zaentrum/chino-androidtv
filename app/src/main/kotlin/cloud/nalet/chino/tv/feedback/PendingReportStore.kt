package cloud.nalet.chino.tv.feedback

import cloud.nalet.chino.tv.data.play.redactAddresses
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A report kept on disk until the server has taken it: a crash's, written by
 * ChinoTvApp's uncaught-exception handler while the process dies, or a
 * player's, still being gathered (BugReporter.hold). [BugReporter.flushPending]
 * sends it at the next signed-in start.
 */
@Serializable
data class PendingReport(
    val kind: String,
    val title: String? = null,
    val description: String,
    val fingerprint: String? = null,
    val context: Map<String, String> = emptyMap(),
    /** The server and the account it was made under: sent to no other. Null
     *  where none was known. */
    val server: String? = null,
    val account: String? = null,
)

/** The server a TV is connected to and the account active on it. */
data class ReportOwner(val server: String? = null, val account: String? = null)

/** Shared by the writer (crash handler) and reader (flushPending). */
internal val pendingReportJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

class PendingReportFile(val name: String, val content: String)

/** The answer the JSON decoder's words quote where it could not read one, a
 *  token among the rest: up to the stack's next line or the end. All of it:
 *  the decoder cuts a long one anywhere, in the middle of a token too, so its
 *  field's name need not be there. */
private val QUOTED_ANSWER = Regex("""(JSON input: ).*?(?=\n\s*at |\z)""", RegexOption.DOT_MATCHES_ALL)

internal fun withoutQuotedAnswers(text: String): String = text.replace(QUOTED_ANSWER) { it.groupValues[1] + "…" }

/**
 * Report queue backed by `<filesDir>/bug_reports/`, a file per report, each
 * name beginning with the time. One instance lives in AppContainer:
 * ChinoTvApp's uncaught-exception handler calls [writeCrashSync] while the
 * process is dying (synchronous on purpose — there is no later), and
 * BugReporter.flushPending drains the files once the library mounts with a
 * signed-in account. Crashes and held reports each keep at most [MAX_PENDING]
 * files, the oldest dropped. Nothing in a file names a server
 * ([scrubServers]).
 */
class FilePendingReportStore(
    private val dir: File,
    /** The hosts this TV is connected to, and who a crash is of. Both are
     *  asked in a dying process: from memory only. */
    private val hosts: () -> List<String> = { emptyList() },
    private val crashOwner: () -> ReportOwner = { ReportOwner() },
    /** [scrubServers]; a test passes one that fails. */
    private val scrub: (String, Collection<String>) -> String = ::scrubServers,
) {

    /**
     * Persist a crash report SYNCHRONOUSLY — called from the uncaught-
     * exception handler right before the previous handler kills the process.
     * Swallows everything: a failing crash writer must never mask the
     * original crash.
     */
    fun writeCrashSync(description: String, fingerprint: String, context: Map<String, String>) {
        try {
            val owner = runCatching(crashOwner).getOrDefault(ReportOwner())
            write(
                "${System.currentTimeMillis()}.json",
                PendingReport(
                    kind = "crash",
                    description = description,
                    fingerprint = fingerprint,
                    context = context,
                    server = owner.server,
                    account = owner.account,
                ),
            )
            trim(jsonFiles().filterNot { it.name.endsWith(HELD) })
        } catch (_: Throwable) {
            // Dying process — nothing sane to do with a failed write.
        }
    }

    /** The name of a report being gathered from now on. */
    fun heldName(id: String): String = "${System.currentTimeMillis()}-$id$HELD"

    /**
     * Writes [report] as [name] ([heldName]), over what was there. Swallows
     * everything.
     */
    fun writeHeldSync(name: String, report: PendingReport) {
        try {
            write(name, report)
            trim(jsonFiles().filter { it.name.endsWith(HELD) })
        } catch (_: Throwable) {
            // Never the player's trouble, whatever was thrown.
            // Sent all the same, where the process lives to send it.
        }
    }

    /** [report] with every server it names replaced, no answer quoted in it
     *  ([QUOTED_ANSWER]), and no pass and no session id of an address left in
     *  it ([redactAddresses]): what goes to disk and what goes out. Text that
     *  could not be cleaned is left out, never kept as it was. Throws
     *  nothing. */
    fun scrubbed(report: PendingReport): PendingReport {
        val known = runCatching(hosts).getOrDefault(emptyList())
        // The answer first: a host's name may be a word of what marks it.
        fun clean(text: String): String? =
            runCatching { redactAddresses(scrub(withoutQuotedAnswers(text), known)) }.getOrNull()
        return report.copy(
            title = report.title?.let(::clean),
            // The server takes no report without one.
            description = clean(report.description) ?: UNCLEANED,
            context = buildMap { report.context.forEach { (key, value) -> clean(value)?.let { put(key, it) } } },
        )
    }

    /** Beside it, then renamed: a process that dies in the middle leaves the
     *  report that was there, never half of one. */
    @Synchronized
    private fun write(name: String, report: PendingReport) {
        dir.mkdirs()
        val beside = File(dir, "$name.part")
        beside.writeText(pendingReportJson.encodeToString(PendingReport.serializer(), scrubbed(report)))
        if (!beside.renameTo(File(dir, name))) beside.delete()
    }

    private fun trim(files: List<File>) {
        files.dropLast(MAX_PENDING).forEach { it.delete() }
    }

    /** Not while a file is being written: what is beside then is its own. */
    @Synchronized
    private fun dropHalfWritten() {
        dir.listFiles { f -> f.isFile && f.name.endsWith(".part") }?.forEach { it.delete() }
    }

    suspend fun list(): List<PendingReportFile> = withContext(Dispatchers.IO) {
        dropHalfWritten()
        jsonFiles().mapNotNull { f ->
            runCatching { PendingReportFile(name = f.name, content = f.readText()) }.getOrNull()
        }
    }

    suspend fun delete(name: String) {
        withContext(Dispatchers.IO) { File(dir, name).delete() }
    }

    /** [accountId] has left this TV: its reports go with it. */
    suspend fun forget(accountId: String) {
        for (file in list()) {
            val report = runCatching {
                pendingReportJson.decodeFromString(PendingReport.serializer(), file.content)
            }.getOrNull()
            if (report?.account == accountId) delete(file.name)
        }
    }

    /** Millis-first names sort lexicographically = chronologically. */
    private fun jsonFiles(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedBy { it.name }
            ?: emptyList()

    companion object {
        private const val MAX_PENDING = 5
        private const val HELD = ".held.json"
        private const val UNCLEANED = "[removed]"
    }
}
