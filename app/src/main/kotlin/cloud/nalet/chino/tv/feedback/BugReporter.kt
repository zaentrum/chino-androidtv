package cloud.nalet.chino.tv.feedback

import android.os.Build
import cloud.nalet.chino.tv.BuildConfig
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.FeedbackReport
import cloud.nalet.chino.tv.data.api.FeedbackResponse
import cloud.nalet.chino.tv.data.api.submitFeedback
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One funnel for bug reports — POST /v1/feedback on chino-api, which opens
 * (or dedup-appends to) a ticket on the connected server's issue tracker.
 * Mirrors chino-mobile's
 * BugReporter and [cloud.nalet.chino.tv.data.telemetry.Telemetry] in shape:
 * held by AppContainer, stamps the static device/app context onto every
 * report so call sites only pass what's specific to them.
 *
 * Two paths with opposite failure semantics:
 *  - [hold] (auto: a player's) is fire-and-forget and swallows ALL
 *    failures — an auto report must never crash, toast, or otherwise surface.
 *    Session-throttled: a fingerprint is sent at most once per process, hard
 *    cap [MAX_AUTO_PER_SESSION] auto reports per process, one of them kept
 *    for a play the player gave up (the server rate limits per user on top of
 *    this).
 *
 * No report of either path names a server ([scrubServers]).
 *  - [reportManual] (the Settings category picker) is a plain suspend call
 *    that PROPAGATES errors so the UI can show an inline failure state.
 *
 * No screenshots on TV: PixelCopy of the video SurfaceView plane comes out
 * black, and the DPAD-driven chrome adds nothing the description doesn't
 * already say (the API still accepts one — see ChinoApi.submitFeedback).
 */
class BugReporter(
    private val api: ChinoApi,
    /** Static device/app fields the host supplies (same map Telemetry stamps
     *  on events) — device model, OS version, app version, flavor, client. */
    private val staticContext: Map<String, String>,
    /** Crash-report files ChinoTvApp's uncaught-exception handler wrote on a
     *  previous process's way down; [flushPending] drains them once the
     *  signed-in library mounts. */
    private val pendingStore: FilePendingReportStore,
    /** The server connected and the account active on it, as they are now.
     *  Blocking. */
    private val owner: () -> ReportOwner = { ReportOwner() },
) {
    /** Own supervisor scope (not appScope) so a failed auto report can never
     *  cancel siblings and reports outlive any screen's composition. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val throttle = Mutex()
    private val sentFingerprints = mutableSetOf<String>()
    private var autoSentCount = 0
    /** Of [autoSentCount], those of a play that was not given up. */
    private var otherSentCount = 0
    private var flushedPending = false

    /** An auto report (kind = "error" | "crash" | "player"), as [hold] takes
     *  it. */
    data class Auto(
        val kind: String,
        val title: String?,
        val description: String,
        val fingerprint: String?,
        val context: Map<String, String>,
        /** The report of a play the player gave up: the place kept for one. */
        val gaveUp: Boolean = false,
    )

    private class Held(val name: String, val owner: ReportOwner)

    /** The reports [hold] keeps: this process sends them, not [flushPending]. */
    private val held = java.util.concurrent.ConcurrentHashMap<String, Held>()

    /**
     * An auto report that is not complete yet, under [id]: written to disk as
     * it stands, so that [flushPending] sends it at the next start should the
     * process die first. With [send] it is complete and sent; every failure
     * (network, 401, 429, 5xx) is swallowed silently. The file is let go once the server took it or the session's limit
     * dropped it, and stays for the next start where the send failed. Call it
     * from one thread.
     */
    fun hold(id: String, send: Boolean, report: () -> Auto) {
        val auto = runCatching(report).getOrNull() ?: return
        val file = held.getOrPut(id) {
            Held(pendingStore.heldName(id), runCatching(owner).getOrDefault(ReportOwner()))
        }
        pendingStore.writeHeldSync(
            file.name,
            PendingReport(
                kind = auto.kind,
                title = auto.title,
                description = auto.description,
                fingerprint = auto.fingerprint,
                context = staticContext + auto.context,
                server = file.owner.server,
                account = file.owner.account,
            ),
        )
        if (!send) return
        scope.launch {
            if (send(auto)) runCatching { pendingStore.delete(file.name) }
        }
    }

    /** True once [auto] is done with: taken by the server, or dropped by the
     *  limit. False where sending it failed: it counts against the limit no
     *  more. */
    private suspend fun send(auto: Auto): Boolean {
        val fp = auto.fingerprint?.takeIf { it.isNotBlank() }
        val allowed = throttle.withLock {
            when {
                autoSentCount >= MAX_AUTO_PER_SESSION -> false
                !auto.gaveUp && otherSentCount >= MAX_AUTO_PER_SESSION - 1 -> false
                fp != null && fp in sentFingerprints -> false
                else -> {
                    fp?.let { sentFingerprints.add(it) }
                    autoSentCount += 1
                    if (!auto.gaveUp) otherSentCount += 1
                    true
                }
            }
        }
        if (!allowed) return true
        val sent = runCatching {
            submit(PendingReport(auto.kind, auto.title, auto.description, fp, staticContext + auto.context))
        }.isSuccess
        if (!sent) {
            throttle.withLock {
                fp?.let { sentFingerprints.remove(it) }
                autoSentCount -= 1
                if (!auto.gaveUp) otherSentCount -= 1
            }
        }
        return sent
    }

    /** The one way out: nothing sent names a server. */
    private suspend fun submit(report: PendingReport): FeedbackResponse {
        val clean = pendingStore.scrubbed(report)
        return api.submitFeedback(
            report = FeedbackReport(
                source = SOURCE,
                kind = clean.kind,
                title = clean.title,
                description = clean.description,
                fingerprint = clean.fingerprint?.takeIf { it.isNotBlank() },
                context = clean.context,
            ),
        )
    }

    /**
     * Manual report from the Settings "Report a problem" picker. Returns the
     * server's response (id + url + duplicate flag) and PROPAGATES failures
     * (retrofit2.HttpException on 429/503 etc.) so the panel can show an
     * inline error. Not session-throttled — the server's per-user rate limit
     * is the backstop.
     */
    suspend fun reportManual(
        title: String? = null,
        description: String,
        context: Map<String, String> = emptyMap(),
    ): FeedbackResponse = submit(
        PendingReport(kind = "manual", title = title, description = description, context = staticContext + context),
    )

    /**
     * Drain the reports a previous process left behind. Each file is
     * submitted, deleted on success, and KEPT on failure (e.g. 401 because
     * the crash predated sign-in) for the next launch. Corrupt files are
     * dropped, and so is one made under another server than the one
     * connected, or another account than the one active. Once per process —
     * call sites can fire it on every library mount without re-walking the
     * directory.
     *
     * It runs on the reporter's own scope: leaving the screen that asked for
     * it does not stop it midway.
     */
    suspend fun flushPending() {
        scope.launch { drain() }.join()
    }

    private suspend fun drain() {
        throttle.withLock {
            if (flushedPending) return
            flushedPending = true
        }
        val files = runCatching { pendingStore.list() }.getOrElse { return }
        if (files.isEmpty()) return
        val now = withContext(Dispatchers.IO) { runCatching(owner).getOrNull() } ?: return
        val mine = held.values.map { it.name }.toSet()
        for (file in files) {
            if (file.name in mine) continue
            val pending = runCatching {
                pendingReportJson.decodeFromString(PendingReport.serializer(), file.content)
            }.getOrNull()
            if (pending == null) {
                // Unreadable — drop it so it doesn't re-fail every launch.
                runCatching { pendingStore.delete(file.name) }
                continue
            }
            if (pending.server != null && pending.server != now.server ||
                pending.account != null && pending.account != now.account
            ) {
                runCatching { pendingStore.delete(file.name) }
                continue
            }
            val sent = runCatching { submit(pending) }.isSuccess
            if (sent) {
                runCatching { pendingStore.delete(file.name) }
                // Count flushed crashes against the session dedup so the
                // same signature can't also re-file via the live path.
                throttle.withLock {
                    pending.fingerprint?.takeIf { it.isNotBlank() }?.let { sentFingerprints.add(it) }
                }
            }
        }
    }

    companion object {
        private const val SOURCE = "tv"
        private const val MAX_AUTO_PER_SESSION = 3
    }
}

/**
 * Fingerprint of an error signature, shared in spirit with chino-web's and
 * chino-mobile's normalization (exact cross-platform equality is NOT
 * required): sha256Hex(errorClassOrName + "|" + message with digits/uuids
 * stripped + "|" + top 3 stack frames with line:column numbers and URL query
 * strings stripped). Stripping the volatile parts keeps "the same bug"
 * hashing to the same ticket across positions, ids and rebuilt URLs.
 */
fun bugFingerprint(name: String, message: String?, stack: String? = null): String {
    val normalizedMessage = (message ?: "")
        .replace(UUID_REGEX, "<uuid>")
        .replace(DIGITS_REGEX, "<n>")
    val frames = (stack ?: "")
        .lineSequence()
        .map { it.trim() }
        .filter { it.startsWith("at ") }
        .take(3)
        .map { frame ->
            frame
                .replace(QUERY_REGEX, "")
                .replace(LINE_COL_REGEX, "")
        }
        .joinToString(";")
    return sha256Hex("$name|$normalizedMessage|$frames")
}

private val UUID_REGEX =
    Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
private val DIGITS_REGEX = Regex("\\d+")
private val QUERY_REGEX = Regex("\\?[^\\s)]*")
private val LINE_COL_REGEX = Regex(":\\d+(:\\d+)?")

/** Lowercase hex sha-256 — java.security only, no extra dependency. */
private fun sha256Hex(input: String): String =
    MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        .joinToString("") { "%02x".format(it) }

/**
 * Static device/app fields stamped on every bug report — the same map
 * [cloud.nalet.chino.tv.data.telemetry.Telemetry] builds for events (its
 * copy is private, and the crash handler must work even before the lazy
 * container graph exists, so the duplication is deliberate). None of these
 * change for the life of the process.
 */
fun deviceStaticContext(): Map<String, String> = mapOf(
    "device_model" to Build.MODEL,
    "device_manufacturer" to Build.MANUFACTURER,
    "device_brand" to Build.BRAND,
    "device_abi" to (Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"),
    "device_64bit" to Build.SUPPORTED_64_BIT_ABIS.isNotEmpty().toString(),
    "os_version" to Build.VERSION.RELEASE,
    "os_sdk_int" to Build.VERSION.SDK_INT.toString(),
    "app_version" to BuildConfig.VERSION_NAME,
    "app_version_code" to BuildConfig.VERSION_CODE.toString(),
    "app_flavor" to BuildConfig.FLAVOR_NAME,
    "app_build_type" to BuildConfig.BUILD_TYPE,
    "client" to "chino-androidtv",
)
