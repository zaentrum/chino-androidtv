package cloud.nalet.chino.tv.ui.player

/*
 * The stream token a play builds its links with, and what the player does
 * when the server refuses it. The links - the master, the sidecar subtitles,
 * the scrub previews - are built once, as the play starts, and asked for
 * until it ends, so the token has to outlive the play: what is left to play,
 * and half an hour more (the phone app's rule). Pure: SessionTokenTest runs
 * it on the JVM.
 */

/** Added to what is left to play: pauses, seeks back, a slow start. */
const val SESSION_MARGIN_MS = 30L * 60 * 1000

/** What is taken to be left to play when the title's length is not known. */
const val UNKNOWN_RUNTIME_MS = 4L * 60 * 60 * 1000

/**
 * How long a play's links must stay signed: what is left of [durationMs]
 * from [startMs], and [SESSION_MARGIN_MS]. Without a length,
 * [UNKNOWN_RUNTIME_MS] is taken to be left.
 */
fun sessionLifeMs(durationMs: Long?, startMs: Long): Long {
    val left = durationMs?.takeIf { it > 0 }?.let { (it - startMs).coerceAtLeast(0L) } ?: UNKNOWN_RUNTIME_MS
    return left + SESSION_MARGIN_MS
}

/** How long after the links were signed anew a 401 says the new token is not
 *  taken either, rather than that another pause outlived it. */
const val SIGN_ANEW_WINDOW_MS = 10L * 60 * 1000

/**
 * What a 401 on the media is: a token the server no longer takes - signed
 * anew, the play rebuilt where it stands - or, where the links were signed
 * anew [signedAnewAgoMs] ago, less than [SIGN_ANEW_WINDOW_MS], a token it
 * does not take at all, and the play stops. Null: never signed anew.
 */
fun signsAnew(signedAnewAgoMs: Long?): Boolean =
    signedAnewAgoMs == null || signedAnewAgoMs !in 0 until SIGN_ANEW_WINDOW_MS
