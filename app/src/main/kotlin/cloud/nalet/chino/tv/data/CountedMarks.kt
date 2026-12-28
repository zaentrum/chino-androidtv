package cloud.nalet.chino.tv.data

import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.RequestAccount
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * [api] with a title's watched mark and un-mark counted as saves until
 * answered ([ProgressSaves.send]): a page that reads continue watching once
 * the saves are answered ([ProgressSaves.settled]) waits for them too, so a
 * card marked watched is not on the shelf it reads.
 *
 * A request that was sent is not cancelled with the screen that sent it: the
 * next page waits for its answer. The caller still gets that answer, or its
 * failure, as from [api].
 */
class CountedMarks(
    private val api: ChinoApi,
    private val saves: ProgressSaves,
) : ChinoApi by api {
    /** Where the requests run: no screen's, and started where they are asked
     *  for. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    override suspend fun postWatched(id: String, account: RequestAccount) =
        counted { api.postWatched(id, account) }

    override suspend fun deleteWatched(id: String, account: RequestAccount) =
        counted { api.deleteWatched(id, account) }

    private suspend fun counted(request: suspend () -> Unit) {
        val answer = CompletableDeferred<Unit>()
        saves.send(scope) {
            runCatching { request() }.fold(answer::complete, answer::completeExceptionally)
        }
        answer.await()
    }
}
