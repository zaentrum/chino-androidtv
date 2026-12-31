package cloud.nalet.chino.tv.data.play

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * What chino-api's play-session routes take and answer (the specification's
 * "A play session").
 */

/** This TV as its sessions name it: [id] the app's installation id
 *  ([InstallationId]), [name] the one its owner gave it, else its model. */
@Serializable
data class PlayDevice(val id: String, val name: String, val kind: String)

/** POST /v1/play/sessions. [kind] is "play" for a player with a title or one
 *  of its extras, "zap" for one visit to Zap. */
@Serializable
data class OpenPlaySession(
    val kind: String,
    val itemId: String,
    val extraId: String? = null,
    val device: PlayDevice,
    val client: String,
    /** The session of another device this one is opened to take over. */
    val from: String? = null,
)

/** Its 201: [stream] is the session's pass, the `?stream=` of everything
 *  played in it. [from]: the session it waits to take over; null where there
 *  is nothing to take. */
@Serializable
data class OpenedPlaySession(
    val id: String,
    val stream: String,
    val expiresAt: String? = null,
    val beatSeconds: Int = 30,
    val maxHeight: Int? = null,
    val from: String? = null,
)

/** POST /v1/play/sessions/{old}/take: [session] is the one that waits to take
 *  the old one over. */
@Serializable
data class TakePlaySession(val session: String)

/** Its 200: where the title goes on - null where nothing says - and whether
 *  it stands there. */
@Serializable
data class TookPlaySession(val positionSec: Int? = null, val state: String? = null)

/** POST /v1/play/sessions/{id}/beat. [state] is "playing", "paused" or - for
 *  a server with `features.devices`, which alone takes it and everything from
 *  [durationSec] on - "loading". The title is named only where it changed, and
 *  what is left out stays as it was; [subtitle] and [part] say "none" with a
 *  null that is written (kotlinx's JsonNull). */
@Serializable
data class PlayBeat(
    val state: String,
    val itemId: String? = null,
    val extraId: String? = null,
    val positionSec: Int? = null,
    val height: Int? = null,
    val durationSec: Int? = null,
    val rate: Float? = null,
    val audio: String? = null,
    val subtitle: JsonElement? = null,
    val part: JsonElement? = null,
)

/** One of the streams in the way of an opening (409 `too_many_streams`). */
@Serializable
data class OtherPlaySession(
    val id: String,
    val device: OtherPlayDevice = OtherPlayDevice(),
    val title: String? = null,
    /** "playing" or "paused"; left out before its first beat. */
    val state: String? = null,
    val startedAt: String? = null,
)

@Serializable
data class OtherPlayDevice(val name: String = "", val kind: String = "")

/** What a refusal of these routes and of a play request says: the code, and
 *  what comes with `too_many_streams` and `session_ended`. */
@Serializable
data class PlayAnswer(
    val error: String? = null,
    val maxStreams: Int = 1,
    val sessions: List<OtherPlaySession> = emptyList(),
    /** "admin", "self" or "timeout". */
    val by: String? = null,
    /** The admin's name, where the server says it. */
    val name: String? = null,
    /** With `session_ended`: another device of the person's took it over. */
    val moved: Boolean = false,
)
