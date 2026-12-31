package cloud.nalet.chino.tv.data.api

import cloud.nalet.chino.tv.data.model.FileMember
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.play.OpenPlaySession
import cloud.nalet.chino.tv.data.play.OpenedPlaySession
import cloud.nalet.chino.tv.data.play.PlayBeat
import cloud.nalet.chino.tv.data.play.TakePlaySession
import cloud.nalet.chino.tv.data.play.TookPlaySession
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KeepGeneratedSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming
import retrofit2.http.Tag

/**
 * Mirrors chino-api/internal/http/router.go. Keep methods in lock-step with that file —
 * if the API gets codegen later, drop this interface for the generated one.
 */
interface ChinoApi {
    /**
     * One page of a catalog list. chino-api pages by `offset` + `limit`
     * (default 50, at most 200) and answers `{ items }` with no cursor or
     * total: a page shorter than `limit` is the last.
     * [cloud.nalet.chino.tv.data.OffsetPager] walks it.
     */
    @GET("v1/items")
    suspend fun listItems(
        @Query("offset") offset: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("q") q: String? = null,
        @Query("type") type: String? = null,
        @Query("genre") genre: String? = null,
        @Query("year_min") yearMin: Int? = null,
        @Query("year_max") yearMax: Int? = null,
        @Query("rating_min") ratingMin: Double? = null,
        @Query("sort") sort: String? = null,
        // When true, chino-api hides items the user finished and backfills from
        // later pages so a Home rail still returns up to `limit` fresh titles.
        // Set only by the Home surface's rails + hero pool — Browse and Search
        // leave it false so watched titles stay findable for a rewatch.
        @Query("unwatched") unwatched: Boolean = false,
    ): ItemsPage

    @GET("v1/genres")
    suspend fun listGenres(): GenresResponse

    @GET("v1/items/{id}")
    suspend fun getItem(@Path("id") id: String): Item

    /** "More like this" — katalog-scored recommendations for the detail page. */
    @GET("v1/items/{id}/similar")
    suspend fun similar(@Path("id") id: String, @Query("limit") limit: Int? = 12): ItemsPage

    /**
     * One search of the catalog: the titles of [types] (comma separated:
     * movie, series, episode) ranked TOGETHER by how they match [q], best
     * first, and the people whose names match it, ranked apart — [limit]
     * titles (at most 100) and [people] people (at most 50). Render both in
     * the order chino-api returns them: no client re-rank, no grouping by
     * type. A chino-api older than this route answers 404, and
     * [cloud.nalet.chino.tv.ui.search.searchCatalog] searches as before.
     */
    @GET("v1/search")
    suspend fun search(
        @Query("q") q: String,
        @Query("types") types: String,
        @Query("limit") limit: Int? = null,
        @Query("people") people: Int? = null,
    ): SearchResponse

    /**
     * People search — accent/case-insensitive name match, server-ranked.
     * The Search "Cast & crew" row's people from a chino-api older than
     * [search], which answers them itself. `credits` is the number of
     * titles the person is credited on. Render the returned order as-is (no
     * client re-rank), same as the title search.
     */
    @GET("v1/people")
    suspend fun searchPeople(
        @Query("q") q: String,
        @Query("limit") limit: Int? = null,
    ): PeopleResponse

    /**
     * A person: what the catalog knows about them (portrait flag, birth and
     * death, birthplace, known for, biography) and their filmography — the
     * standard Item objects they're credited on, each with their roles on it.
     * The biography comes in the first of [acceptLanguage]'s languages the
     * catalog has it in, else English, else any. 404 when the id is unknown.
     * Reached from the Search people row + tappable cast chips.
     */
    @GET("v1/people/{id}")
    suspend fun getPerson(
        @Path("id") id: String,
        @Query("limit") limit: Int? = null,
        @Header("Accept-Language") acceptLanguage: String? = null,
    ): PersonDetail

    @GET("v1/me")
    suspend fun me(): Me

    /** The settings the account keeps, the same on every device it signs in
     *  on (change 16.C25 of the specification), read for the account they
     *  are of ([RequestAccount]). */
    @GET("v1/me/settings")
    suspend fun accountSettings(@Tag account: RequestAccount): AccountSettingsResponse

    /** Changes the fields [body] names, for the account the change was made
     *  under ([RequestAccount]): the settings as kept. A refusal (400, with a
     *  code) changes nothing. */
    @PATCH("v1/me/settings")
    suspend fun changeAccountSettings(
        @Body body: AccountSettingsChange,
        @Tag account: RequestAccount,
    ): AccountSettingsResponse

    /**
     * What addons contribute to a named UI slot
     * ([cloud.nalet.chino.tv.data.SLOT_SEARCH_EMPTY]), read from portal-api's
     * registry with the bearer: always 200 with an array, empty for a server
     * with no addon or no portal-api. The JSON as it came — every row is
     * checked field by field before it is shown
     * ([cloud.nalet.chino.tv.data.slotButtons]).
     */
    @GET("v1/extensions")
    suspend fun extensions(@Query("slot") slot: String): JsonElement

    // ── Notices ─────────────────────────────────────────────────────────
    // What addons tell the signed-in person, kept by portal-api; chino-api
    // forwards the bearer and keeps nothing. The path parameter is noticeId:
    // on chino-api's routes {id} is a title's.

    /** The person's notices, newest first, how many are unread, and whether
     *  portal-api answered (`available`). Always 200: with no portal-api the
     *  list is empty and available false. The JSON as it came — every notice
     *  is checked field by field ([cloud.nalet.chino.tv.data.noticeListOf]). */
    @GET("v1/notices")
    suspend fun notices(): JsonElement

    /** One of the person's notices, read — once: reading it again keeps when
     *  it was first read. 404 for a notice they do not have; 502 or 503 when
     *  portal-api did not change it. */
    @POST("v1/notices/{noticeId}/read")
    suspend fun readNotice(
        @Path("noticeId") noticeId: String,
        /** Whose notice it is: the change is sent under that account
         *  ([RequestAccount]). */
        @Tag account: RequestAccount,
    ): retrofit2.Response<Unit>

    /** Every notice of the person, read: the person is the one whose bearer
     *  it carries, the account it is marked with. */
    @POST("v1/notices/read-all")
    suspend fun readAllNotices(
        /** As [readNotice]'s. */
        @Tag account: RequestAccount,
    ): retrofit2.Response<Unit>

    /** One of the person's notices, deleted: 204. */
    @DELETE("v1/notices/{noticeId}")
    suspend fun deleteNotice(
        @Path("noticeId") noticeId: String,
        /** As [readNotice]'s. */
        @Tag account: RequestAccount,
    ): retrofit2.Response<Unit>

    /**
     * Deletes the signed-in person's data and their account — the app stores
     * ask every app that makes accounts to offer it. The bearer rides in the
     * Authorization header, as on every call (chino-api refuses one in the
     * URL). The raw answer, not a decoded body: every status says something
     * here, and [cloud.nalet.chino.tv.data.deleteAccount] reads it.
     */
    @DELETE("v1/me")
    suspend fun deleteMe(
        /** The account to delete, the one on screen ([RequestAccount]): the
         *  request goes out with its bearer, whoever is active by then, and
         *  not at all where it is no longer signed in here. */
        @Tag account: RequestAccount,
    ): retrofit2.Response<okhttp3.ResponseBody>

    /**
     * Mints a 6-hour HMAC-signed token used as `?stream=<token>` on playback URLs.
     * The OIDC bearer rotates on silent renew; the stream token doesn't, so the
     * `<video src>` URL stays stable across renews and the HLS pipeline isn't
     * restarted mid-playback. See chino-api/internal/http/router.go postStreamToken.
     */
    @POST("v1/me/stream-token")
    suspend fun mintStreamToken(): StreamTokenResponse

    /** Returns `{ position_sec }`, 0 if never watched. */
    @GET("v1/items/{id}/progress")
    suspend fun getProgress(@Path("id") id: String): ProgressResponse

    /** Continue-watching shelf: ordered list of in-progress items for this user. */
    @GET("v1/me/continue-watching")
    suspend fun continueWatching(): ContinueWatchingResponse

    /** Upserts resume position. Called every ~10s + once on player dispose. */
    @POST("v1/items/{id}/progress")
    suspend fun postProgress(
        @Path("id") id: String,
        @Body body: ProgressBody,
        /** The account the title plays for, or the screen was opened for:
         *  the save is sent under it ([RequestAccount]). */
        @Tag account: RequestAccount,
    )

    /** Marks the item as fully watched. Drives the green "watched" badge on
     *  posters + lets continue-watching substitute the next episode. Player
     *  calls this when the user enters credits OR crosses 95 % of duration,
     *  whichever fires first. Idempotent — re-firing just bumps watched_at. */
    @POST("v1/me/items/{id}/watched")
    suspend fun postWatched(
        @Path("id") id: String,
        /** As [postProgress]'s. */
        @Tag account: RequestAccount,
    )

    /** Marks the item as watched on a day the viewer names (16.C30): the
     *  server records the viewing at noon of [body]'s day in the zone [tz]
     *  (the TV's), and a title already marked gets another viewing. 400 with
     *  `watched_on_in_future` for a later day than today there. */
    @POST("v1/me/items/{id}/watched")
    suspend fun postWatchedOn(
        @Path("id") id: String,
        @Query("tz") tz: String,
        @Body body: WatchedOnBody,
        /** As [postProgress]'s. */
        @Tag account: RequestAccount,
    )

    /** Un-marks the item as watched — clears the server-side watched_history
     *  row so watched_at becomes null again. Mirrors web's useWatchedToggle
     *  DELETE branch. Drives the detail watched TOGGLE (un-watch) + the
     *  per-episode un-watch. Idempotent — DELETE on an already-unwatched item
     *  is a no-op server-side. */
    @DELETE("v1/me/items/{id}/watched")
    suspend fun deleteWatched(
        @Path("id") id: String,
        /** As [postProgress]'s. */
        @Tag account: RequestAccount,
    )

    /** Batched playback telemetry — chino-api logs each event for observability. */
    @POST("v1/play/events")
    suspend fun postTelemetry(
        @Body body: TelemetryBatch,
        /** The account a batch the player queued was queued under, the one
         *  the title plays for ([RequestAccount]): it goes out with that
         *  account's bearer, and not at all where it is no longer signed in
         *  here. None for an event sent on its own: the active account's. */
        @Tag account: RequestAccount? = null,
    )

    /** Flat list of item ids in the user's DEFAULT watchlist. Back-compat:
     *  unchanged from before named lists existed; == the default list's items. */
    @GET("v1/me/watchlist")
    suspend fun getWatchlist(): UserFlagList

    /** Adds to the DEFAULT list (back-compat). */
    @PUT("v1/me/watchlist/{id}")
    suspend fun addToWatchlist(@Path("id") id: String, @Tag account: RequestAccount)

    /** Removes from the DEFAULT list (back-compat). */
    @DELETE("v1/me/watchlist/{id}")
    suspend fun removeFromWatchlist(@Path("id") id: String, @Tag account: RequestAccount)

    // ── Named watchlists ────────────────────────────────────────────────
    // Mirrors chino-api's /me/watchlists routes. Every user has exactly one
    // default list named "Watchlist" (isDefault=true), created lazily server-
    // side on first access; the default list is always returned FIRST.

    /** All of the user's lists — default first, then others by createdAt asc. */
    @GET("v1/me/watchlists")
    suspend fun getWatchlists(): WatchlistsResponse

    /** Creates a new named list. 409 on duplicate name / too many lists,
     *  400 on empty name (trimmed; 1..60 chars). */
    @POST("v1/me/watchlists")
    suspend fun createWatchlist(
        @Body body: WatchlistNameBody,
        /** The account whose lists are shown, as for a press ([RequestAccount]). */
        @Tag account: RequestAccount,
    ): Watchlist

    /** Renames a list. Renaming the default keeps isDefault=true. */
    @PATCH("v1/me/watchlists/{listId}")
    suspend fun renameWatchlist(
        @Path("listId") listId: String,
        @Body body: WatchlistNameBody,
        /** As [createWatchlist]'s. */
        @Tag account: RequestAccount,
    ): Watchlist

    /** Deletes a list (cascades its items). 409 when it's the default list. */
    @DELETE("v1/me/watchlists/{listId}")
    suspend fun deleteWatchlist(
        @Path("listId") listId: String,
        /** As [createWatchlist]'s. */
        @Tag account: RequestAccount,
    )

    /** A single list with its item ids (newest-added first). */
    @GET("v1/me/watchlists/{listId}")
    suspend fun getWatchlistDetail(@Path("listId") listId: String): WatchlistDetail

    /**
     * A list's titles of one [kind], in the list's order: `movie` its movies,
     * `series` everything else it holds - its shows, its episodes, any other
     * kind (section 8.8.1 of the specification). Only where /api/config says
     * `features.watchlist_kinds`; 502 where the catalog could say none of the
     * titles' kinds.
     */
    @GET("v1/me/watchlists/{listId}")
    suspend fun getWatchlistOfKind(
        @Path("listId") listId: String,
        @Query("kind") kind: String,
    ): WatchlistDetail

    /** Idempotent add of an item to a specific list. */
    @PUT("v1/me/watchlists/{listId}/items/{itemId}")
    suspend fun addItemToWatchlist(
        @Path("listId") listId: String,
        @Path("itemId") itemId: String,
        /** The account the press was made under ([RequestAccount]). */
        @Tag account: RequestAccount,
    )

    /** Idempotent remove of an item from a specific list. */
    @DELETE("v1/me/watchlists/{listId}/items/{itemId}")
    suspend fun removeItemFromWatchlist(
        @Path("listId") listId: String,
        @Path("itemId") itemId: String,
        /** The account the press was made under ([RequestAccount]). */
        @Tag account: RequestAccount,
    )

    /** Per-item → which of the caller's lists contain it. Powers the add-to-
     *  list picker checkmarks and the "saved" badge on cards. `ids` is a
     *  comma-joined item-id list. */
    @GET("v1/me/watchlists/memberships")
    suspend fun watchlistMemberships(@Query("ids") ids: String): MembershipsResponse

    /** Flat list of item ids the user has liked. */
    @GET("v1/me/likes")
    suspend fun getLikes(): UserFlagList

    @PUT("v1/me/likes/{id}")
    suspend fun addLike(@Path("id") id: String, @Tag account: RequestAccount)

    @DELETE("v1/me/likes/{id}")
    suspend fun removeLike(@Path("id") id: String, @Tag account: RequestAccount)

    /** Returns seasons + episodes for a series. Empty seasons list for non-series. */
    @GET("v1/series/{id}/episodes")
    suspend fun seriesEpisodes(@Path("id") id: String): SeriesEpisodes

    /**
     * The episode of series [id] after [after]; without [after], after the
     * episode of the series the user last touched (its newest progress row),
     * or the series' first episode when they touched none.
     */
    @GET("v1/series/{id}/next-episode")
    suspend fun nextEpisode(
        @Path("id") id: String,
        @Query("after") after: String? = null,
    ): NextEpisodeResponse

    /** Analyzer-detected segments (intro / credits / etc.) keyed by start/end ms. */
    @GET("v1/items/{id}/segments")
    suspend fun itemSegments(@Path("id") id: String): SegmentsResponse

    /** Sidecar subtitle tracks (packaged-pipeline / PVC), separate from HLS embedded text tracks. */
    @GET("v1/items/{id}/subtitles")
    suspend fun itemSubtitles(@Path("id") id: String): SubtitlesResponse

    /**
     * The subtitle languages the server is set up for, BCP 47 tags in its
     * setting's order (`{"languages": ["en", "de", "zh-Hans"]}`, empty when
     * none is set): what the subtitle menu lists first. Asked once a session
     * ([cloud.nalet.chino.tv.data.SubtitleLanguages]); a server older than
     * the route answers 404, which is no languages.
     */
    @GET("v1/subtitles/languages")
    suspend fun subtitleLanguages(): SubtitleLanguagesResponse

    /** The server's self-description (GET /api/config): here, what it offers
     *  that a client shows only where it does ([ServerConfigResponse.features]). */
    @GET("config")
    suspend fun serverConfig(): ServerConfigResponse

    /**
     * Pre-playback probe: chino-stream's transcode decision + container/codec
     * metadata + the ladder of qualities the server can serve. Result is
     * dispatched off `caps=` (same vocabulary the master URL uses), so we
     * pass the same beacon — and the master's `q`, so a packaged title's
     * video fields are the rung that q starts on.
     */
    @GET("v1/items/{id}/play/info")
    suspend fun playInfo(
        @Path("id") id: String,
        @Query("caps") caps: String? = null,
        @Query("q") quality: String? = null,
        /** The play session's pass, where one is open. */
        @Query("stream") stream: String? = null,
    ): PlayInfo

    /** Raw WebVTT trickplay (scrub-preview thumbnail) cue file for a packaged
     *  item. chino-api proxies this through chino-stream
     *  (router.go GET /items/&#123;id&#125;/play/trickplay/thumbnails.vtt), which
     *  authenticates via the same `?stream=&lt;token&gt;` the master.m3u8 uses.
     *  Returns the body verbatim (no JSON decode) so the caller can run the
     *  WebVTT parser on it; the caller swallows a 404 (non-packaged items have
     *  no sprites) and degrades to segment-stripes-only scrubbing. The sprite
     *  JPGs the cues reference live at the sibling
     *  `…/play/trickplay/&#123;sprite&#125;?stream=&lt;token&gt;` path, loaded by Coil. */
    @Streaming
    @GET("v1/items/{id}/play/trickplay/thumbnails.vtt")
    suspend fun trickplayVtt(
        @Path("id") id: String,
        @Query("stream") stream: String,
    ): okhttp3.ResponseBody

    /** Ids of items with a finished CMAF package (instant first segment, no
     *  cold transcode). Zap filters its candidate pool to these so the muted
     *  channel-surf teaser never stalls on a 0:00 ffmpeg cold-start.
     *  chino-api proxies this to chino-stream (router.go GET /v1/play/packaged-ids). */
    @GET("v1/play/packaged-ids")
    suspend fun packagedIds(): PackagedIdsResponse

    /** Fire-and-forget warm of the next Zap card's transcode pipeline. chino-
     *  stream returns 202 immediately and warms the requested window on its
     *  warm-only ffmpeg pool. Mirrors chino-web's ZapSection / chino-mobile's
     *  ChinoApi.prewarm POST; best-effort — a 404 (older chino-stream without
     *  the endpoint) is swallowed by the caller. `caps` + `q` must match the
     *  card's actual play URL so the warm primes the right rung, and `t`
     *  (seek seconds) hints the mid-scene segment Zap will start on rather than
     *  segment 0. Body is empty (params carry everything). */
    @POST("v1/items/{id}/play/prewarm")
    suspend fun prewarm(
        @Path("id") id: String,
        @Query("caps") caps: String? = null,
        @Query("q") quality: String? = null,
        @Query("t") seekSec: Int? = null,
        /** The play session's pass, where one is open. */
        @Query("stream") stream: String? = null,
    )

    /** Full Item objects the current user has watched end-to-end (each carries
     *  watched_at). Zap dedups its pool against these ids. Mirrors web
     *  GET /v1/me/watched ({ items: [Item] }); reuses ItemsPage. */
    @GET("v1/me/watched")
    suspend fun watched(@Query("limit") limit: Int? = null): ItemsPage

    /** The months of the watch history with a count each, newest first, zero
     *  months left out; [kind] is all, movies or shows, [tz] the device's zone
     *  (change 16.C29). */
    @GET("v1/me/viewings/months")
    suspend fun viewingMonths(@Query("kind") kind: String, @Query("tz") tz: String): ViewingMonths

    /** One month's viewings, newest first, one row for each viewing, a title
     *  appearing as often as it was watched; each row carries watched_at in the
     *  zone's offset. [limit] is 1..200 (chino-api falls back to 60 outside). */
    @GET("v1/me/viewings")
    suspend fun viewings(
        @Query("month") month: String,
        @Query("kind") kind: String,
        @Query("tz") tz: String,
        @Query("limit") limit: Int,
        @Query("offset") offset: Int,
    ): ItemsPage

    /** The titles the account watched in [period] (this_year, last_year or
     *  all_time, in the zone [tz]) under [kind], each once, the most watched
     *  first (change 16.C32), a page of [limit] (1..200) from [offset]; each
     *  carries times_watched and last_watched_at. Only where the server says
     *  features.history_most_watched. */
    @GET("v1/me/viewings/most-watched")
    suspend fun mostWatchedHistory(
        @Query("period") period: String,
        @Query("kind") kind: String,
        @Query("tz") tz: String,
        @Query("limit") limit: Int,
        @Query("offset") offset: Int,
    ): ItemsPage

    /** Moves one viewing of the watch history to the day [body] names (16.C31),
     *  read in the zone [tz] (the TV's). The viewing is named by the
     *  `viewing_id` of its row, not by the title's id. 204; 400 with
     *  `watched_on_in_future` for a later day than today there; 404 for a
     *  viewing the account doesn't have (already deleted). */
    @PATCH("v1/me/viewings/{viewingId}")
    suspend fun patchViewing(
        @Path("viewingId") viewingId: Long,
        @Query("tz") tz: String,
        @Body body: WatchedOnBody,
    )

    /** Deletes one viewing of the watch history (16.C31): 204; 404 for a
     *  viewing the account doesn't have. */
    @DELETE("v1/me/viewings/{viewingId}")
    suspend fun deleteViewing(@Path("viewingId") viewingId: Long)

    /** How many times this account watched a title and on which days, the
     *  days those of the zone [tz] (the TV's), for its page (6.C27). The
     *  server counts; a chino-api without it answers 404. */
    @GET("v1/me/items/{id}/viewings")
    suspend fun itemViewings(@Path("id") id: String, @Query("tz") tz: String): TitleViewings

    /** Raw multipart POST behind [submitFeedback] — Retrofit needs the parts
     *  pre-built (the "report" model is a multipart part, not a request body,
     *  so the converter factory doesn't apply). Call the extension, not this. */
    @Multipart
    @POST("v1/feedback")
    suspend fun submitFeedbackParts(
        @Part("report") report: RequestBody,
        @Part screenshot: MultipartBody.Part?,
    ): FeedbackResponse

    /** Opens a play session for the account the play is for: 201. 409
     *  `too_many_streams`, 404 `title_not_found`; a plain 404 where the
     *  server keeps no sessions. */
    @POST("v1/play/sessions")
    suspend fun openPlaySession(
        @Body body: OpenPlaySession,
        @Tag account: RequestAccount?,
    ): OpenedPlaySession

    /** Says a session is alive, and what it plays: 204, or 410
     *  `session_ended`. */
    @POST("v1/play/sessions/{id}/beat")
    suspend fun beatPlaySession(
        @Path("id") id: String,
        @Body body: PlayBeat,
        @Tag account: RequestAccount?,
    ): retrofit2.Response<Unit>

    /** Ends a session of the account: the player's own, or another one of
     *  the same person. 204. */
    @DELETE("v1/play/sessions/{id}")
    suspend fun endPlaySession(
        @Path("id") id: String,
        @Tag account: RequestAccount?,
    ): retrofit2.Response<Unit>

    /** The session [body] names, opened to do so, takes [old] over. The server
     *  asks the device that plays it first, so the answer may take seconds. */
    @POST("v1/play/sessions/{id}/take")
    suspend fun takePlaySession(
        @Path("id") old: String,
        @Body body: TakePlaySession,
        @Tag account: RequestAccount?,
    ): TookPlaySession
}

/**
 * Files a bug report — chino-api opens (or dedup-appends to) a ticket on the
 * connected server's issue tracker and answers 201 (new) / 200 (duplicate,
 * comment appended).
 * Multipart: "report" JSON part + optional "screenshot" image part (server
 * rejects > 3 MB). Non-2xx surfaces as retrofit2.HttpException so BugReporter
 * can swallow auto-report failures silently while the Settings picker maps
 * 429/503 onto plain-language errors.
 */
suspend fun ChinoApi.submitFeedback(
    report: FeedbackReport,
    screenshot: ByteArray? = null,
    screenshotMime: String = "image/jpeg",
): FeedbackResponse = submitFeedbackParts(
    report = feedbackJson.encodeToString(FeedbackReport.serializer(), report)
        .toRequestBody("application/json".toMediaType()),
    screenshot = screenshot?.let { bytes ->
        val ext = if (screenshotMime == "image/png") "png" else "jpg"
        MultipartBody.Part.createFormData(
            "screenshot",
            "screenshot.$ext",
            bytes.toRequestBody(screenshotMime.toMediaType()),
        )
    },
)

/** Serializes the feedback "report" part by hand (see [submitFeedbackParts]).
 *  explicitNulls=false omits the optional title/fingerprint instead of
 *  sending JSON nulls. */
private val feedbackJson = Json { explicitNulls = false }

@Serializable
data class Episode(
    override val id: String,
    val title: String,
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") override val episodeNumber: Int? = null,
    @SerialName("parent_id") val parentId: String? = null,
    // RFC3339; non-null when the current user has watched this episode
    // end-to-end. chino-api stamps it in seriesEpisodes() per 4f693fe.
    @SerialName("watched_at") val watchedAt: String? = null,
    // katalog emits the episode synopsis as JSON `description` (same as the
    // main Item). A bare `overview` never bound; map it explicitly.
    @SerialName("description") val overview: String? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
    val year: Int? = null,
    // One file that holds several episodes ([FileMember]): chino-api's names.
    @SerialName("coveredBy") override val coveredBy: String? = null,
    override val covers: List<String> = emptyList(),
    @SerialName("episodeEnd") override val episodeEnd: Int? = null,
    /** On a holder: how long its file is, as measured — the length of the
     *  one thing that plays, not of any one episode it holds. */
    @SerialName("file_duration_ms") val fileDurationMs: Long? = null,
) : FileMember

@Serializable
data class Season(
    val season: Int,
    val episodes: List<Episode> = emptyList(),
)

@Serializable
data class SeriesEpisodes(
    val seasons: List<Season> = emptyList(),
)

/**
 * GET /v1/series/{id}/next-episode. The episode is wrapped in `next` — the
 * client used to read an `id` at the top level, which is never there, so it
 * always fell back to the first episode. chino-api answers one of:
 *  - `{ next, anchor }` — the episode after `anchor`, the one it went from;
 *  - `{ next: null, reason: "end_of_series" }` — the anchor was the last
 *    episode (its id is left out);
 *  - `{ next }` — no anchor: the user touched no episode, `next` is the
 *    series' first (specials, season 0, sort first).
 */
@Serializable
data class NextEpisodeResponse(
    val next: Item? = null,
    val anchor: String? = null,
    val reason: String? = null,
)

@Serializable
data class Segment(
    val kind: String,
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    val label: String? = null,
)

@Serializable
data class SegmentsResponse(
    val segments: List<Segment> = emptyList(),
)

@Serializable
data class SidecarSubtitle(
    val id: String,
    // chino-api leaves `label` out when the catalog has none (omitempty). As a
    // required field, one unlabelled track failed the whole list's decode —
    // and with it every sidecar subtitle of the title.
    val label: String = "",
    val lang: String,
    val url: String,
    val default: Boolean? = null,
    // `format` selects the renderer. `webvtt`/`srt` flow through the
    // native text-track pipeline; `pgs`/`vobsub`/`dvb` bind a Media3
    // image-subtitle decoder (a .sup file's SupParser for `pgs`; Media3
    // has none for `vobsub`). Optional for
    // backward compatibility with older manager-api builds that
    // didn't emit the field — those rows are assumed webvtt.
    val format: String? = null,
    /** A forced subtitle, the catalog's forced: chino-api sends true and
     *  leaves the field out otherwise; an older chino-api never sends it,
     *  and the label is all there is to go by (sidecarKinds). */
    val forced: Boolean = false,
)

@Serializable
data class SubtitlesResponse(
    val subtitles: List<SidecarSubtitle> = emptyList(),
)

/** GET /api/config, the part the app reads once signed in: what the server
 *  offers. A server older than the field offers nothing. */
@Serializable
data class ServerConfigResponse(val features: Features = Features()) {
    @Serializable
    data class Features(
        /** POST /v1/feedback files bug reports (it answers 503 without). */
        val feedback: Boolean = false,
        /** The account keeps Separate movies and shows, and a list is
         *  answered by kind (changes 8.C18 and 16.C25). */
        @SerialName("watchlist_kinds") val watchlistKinds: Boolean = false,
        /** The account keeps which rows of home are shown, as home_rows_hidden
         *  of its settings (change 16.C28). */
        @SerialName("home_rows") val homeRows: Boolean = false,
        /** The account keeps audio, subtitles, auto-skip intros, auto-play
         *  next and the countdown (change 16.C33). */
        @SerialName("playback_settings") val playbackSettings: Boolean = false,
        /** portal-api serves what the server's addons add to the apps
         *  (docs/chino, addons in the apps, 19.4.1): without it the app asks
         *  for no list of them. */
        val extensions: Boolean = false,
        /** The server orders movies and shows by how often they were watched
         *  and says the number (change 5.C23): without it the two sorts
         *  aren't offered. */
        @SerialName("most_watched") val mostWatched: Boolean = false,
        /** The server ranks an account's watch history by how often each
         *  title was watched (change 16.C32): without it the watch history
         *  offers no "most watched". */
        @SerialName("history_most_watched") val historyMostWatched: Boolean = false,
        /** The account's devices know each other (section 14.7): the app
         *  keeps a connection, and its play sessions' beats say more. */
        val devices: Boolean = false,
        /** A title is started on another of the account's devices, and moved
         *  there (14.C24). */
        @SerialName("device_moves") val deviceMoves: Boolean = false,
    )
}

/** GET and PATCH /v1/me/settings: what the account keeps. */
@OptIn(ExperimentalSerializationApi::class)
@KeepGeneratedSerializer
@Serializable(with = AccountSettingsAnswer::class)
data class AccountSettingsResponse(
    /** Every list shows its movies and its shows apart; false while nothing
     *  is set. */
    @SerialName("watchlist_by_kind") val watchlistByKind: Boolean = false,
    /** The ids of the home rows switched off (change 16.C28); none while
     *  nothing is set: every row shows. */
    @SerialName("home_rows_hidden") val homeRowsHidden: List<String> = emptyList(),
    /** The playback settings (change 16.C33), null while nothing is chosen. */
    @SerialName("audio_language") val audioLanguage: String? = null,
    @SerialName("subtitle_language") val subtitleLanguage: String? = null,
    @SerialName("auto_skip_intro") val autoSkipIntro: Boolean? = null,
    @SerialName("auto_play_next") val autoPlayNext: Boolean? = null,
    @SerialName("countdown_seconds") val countdownSeconds: Int? = null,
    /** False where the answer lacks any of the five above, which a server
     *  that keeps them always names: it does not (any more). */
    @SerialName(KEEPS_PLAYBACK) val keepsPlayback: Boolean = true,
)

private const val KEEPS_PLAYBACK = "keeps_playback"
private val PLAYBACK_FIELDS = listOf(
    "audio_language", "subtitle_language", "auto_skip_intro", "auto_play_next", "countdown_seconds",
)

/** Tells a field answered null from one not answered at all. */
@OptIn(ExperimentalSerializationApi::class)
object AccountSettingsAnswer :
    JsonTransformingSerializer<AccountSettingsResponse>(AccountSettingsResponse.generatedSerializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        val answer = element as? JsonObject ?: return element
        return JsonObject(answer + (KEEPS_PLAYBACK to JsonPrimitive(PLAYBACK_FIELDS.all { it in answer })))
    }
}

/** PATCH /v1/me/settings: the field a switch sets; a field left null is
 *  not sent, so the server keeps what it holds. */
@Serializable
data class AccountSettingsChange(
    @SerialName("watchlist_by_kind") val watchlistByKind: Boolean? = null,
    @SerialName("home_rows_hidden") val homeRowsHidden: HomeRowsChange? = null,
    @SerialName("audio_language") val audioLanguage: String? = null,
    @SerialName("subtitle_language") val subtitleLanguage: String? = null,
    @SerialName("auto_skip_intro") val autoSkipIntro: Boolean? = null,
    @SerialName("auto_play_next") val autoPlayNext: Boolean? = null,
    @SerialName("countdown_seconds") val countdownSeconds: Int? = null,
)

/** The rows a device changed, and no others: the server applies it to the
 *  list it holds (change 16.C28). */
@Serializable
data class HomeRowsChange(
    val add: List<String>,
    val remove: List<String>,
)

/** GET /v1/subtitles/languages: the server's subtitle languages, its order. */
@Serializable
data class SubtitleLanguagesResponse(
    val languages: List<String> = emptyList(),
)

/**
 * A track /play/info lists (`subtitle_tracks`): for a title played from its
 * original file, a stream of the file - its [index] among the file's
 * subtitle streams, which /items/{id}/play/subtitles/{index}.vtt extracts as
 * WebVTT - its codec, language and the [name] chino-stream gives it
 * ("English · SDH", "Chinese · Simplified"). A packaged title's rows are its
 * manifest's and carry no index: its subtitles are its sidecars.
 */
@Serializable
data class InfoTrack(
    val index: Int? = null,
    val codec: String? = null,
    val language: String? = null,
    val name: String? = null,
    val title: String? = null,
    val forced: Boolean = false,
    val default: Boolean = false,
)

/** An audio track /play/info lists (`audio_tracks`): [original] where it is
 *  in the language the title was made in (change 12.C10) and no commentary or
 *  described track beside a plain one. [name] is its NAME in the master. */
@Serializable
data class InfoAudio(
    val language: String? = null,
    val original: Boolean = false,
    val name: String? = null,
    val codec: String? = null,
    val channels: Int? = null,
    /** The tracks of one group are one track in several forms: a 5.1 track
     *  and its stereo twin right after it. */
    val group: String? = null,
    /** The track's name to the players: the folder of its playlist. What a
     *  remote asks another device for. */
    val rendition: String? = null,
    /** A commentary, or a track that describes the picture (11.C56). */
    val commentary: Boolean = false,
    val described: Boolean = false,
)

/**
 * An entry of /play/info's qualities: what ?q= the master is asked with to
 * get it, and what a menu calls it. A packaged title lists Auto ("auto")
 * then its rungs ("v1", "720p"), each with its picture size, codec and
 * bitrate (the variant's BANDWIDTH); an on-the-fly transcode "high" /
 * "medium" / "low" with labels only.
 */
@Serializable
data class QualityRung(
    val name: String,
    val label: String,
    val id: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val codec: String? = null,
    val bitrate: Long? = null,
    @SerialName("video_range") val videoRange: String? = null,
)

@Serializable
data class PlayInfo(
    /** The audio tracks, those in the title's original language marked. */
    @SerialName("audio_tracks") val audioTracks: List<InfoAudio> = emptyList(),
    val filename: String? = null,
    val container: String? = null,
    @SerialName("video_codec") val videoCodec: String? = null,
    @SerialName("audio_codec") val audioCodec: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    /** ffprobe-derived authoritative duration — beats item-level rounded-to-the-minute. */
    @SerialName("duration_ms") val durationMs: Long? = null,
    /** "passthrough" / "remux" / "transcode" / "packaged". */
    val mode: String? = null,
    val reason: String? = null,
    /** "libx264" / "h264_nvenc" when mode=transcode; null otherwise. */
    val encoder: String? = null,
    /** null (empty here) when there is nothing to pick: see [QualityRung]. */
    val qualities: List<QualityRung> = emptyList(),
    @SerialName("default_quality") val defaultQuality: String? = null,
    /** The file's subtitle streams ([InfoTrack]); a packaged title's rows
     *  have no index. */
    @SerialName("subtitle_tracks") val subtitleTracks: List<InfoTrack> = emptyList(),
)

@Serializable
data class PackagedIdsResponse(val ids: List<String> = emptyList())

@Serializable
data class UserFlagList(val items: List<String> = emptyList())

/** One named watchlist. The default list (name "Watchlist", isDefault=true)
 *  always exists per user and is returned first. */
@Serializable
data class Watchlist(
    val id: String,
    val name: String,
    @SerialName("itemCount") val itemCount: Int = 0,
    @SerialName("isDefault") val isDefault: Boolean = false,
    @SerialName("createdAt") val createdAt: String? = null,
)

@Serializable
data class WatchlistsResponse(val lists: List<Watchlist> = emptyList())

@Serializable
data class WatchlistNameBody(val name: String)

/** A single list with its item ids, newest-added first. */
@Serializable
data class WatchlistDetail(
    val id: String,
    val name: String,
    @SerialName("isDefault") val isDefault: Boolean = false,
    val items: List<String> = emptyList(),
)

@Serializable
data class MembershipsResponse(
    val memberships: Map<String, List<String>> = emptyMap(),
)

@Serializable
data class GenresResponse(val genres: List<String> = emptyList())

/** A person row in the Search "Cast & crew" results. `credits` is the count of
 *  titles they're credited on (rendered "· N titles"), left out when 0.
 *  `profile_url` — chino-api's portrait route, set only when `has_profile` —
 *  loads with the stream token, as posters do; without one the UI shows an
 *  initials avatar. `match`, how the name matched the query, comes with
 *  v1/search's people only and is shown nowhere. */
@Serializable
data class Person(
    val id: String,
    val name: String,
    val credits: Int = 0,
    @SerialName("has_profile") val hasProfile: Boolean = false,
    @SerialName("profile_url") val profileUrl: String? = null,
    val match: String? = null,
)

@Serializable
data class PeopleResponse(
    val people: List<Person> = emptyList(),
    val total: Int = 0,
)

/** GET /v1/search: the titles, films and series ranked together (best first,
 *  whatever the type), each the [Item] the lists send plus how it matched;
 *  and the people, ranked apart, as /v1/people sends them. Both lists are in
 *  the order to show them. */
@Serializable
data class SearchResponse(
    val items: List<Item> = emptyList(),
    val people: List<Person> = emptyList(),
)

/** Person surface payload: the person, what the catalog knows about them —
 *  each field omitted when unknown, dates YYYY-MM-DD — and the standard
 *  catalog Items they're credited on (each with its `roles`), rendered with
 *  the existing poster card. */
@Serializable
data class PersonDetail(
    val id: String,
    val name: String,
    @SerialName("has_profile") val hasProfile: Boolean = false,
    /** /api/v1/people/{id}/profile, set only when [hasProfile]. */
    @SerialName("profile_url") val profileUrl: String? = null,
    @SerialName("birth_date") val birthDate: String? = null,
    @SerialName("death_date") val deathDate: String? = null,
    val birthplace: String? = null,
    /** "Acting", "Directing", "Writing", … */
    @SerialName("known_for_department") val knownForDepartment: String? = null,
    val biography: String? = null,
    /** The biography's language, a primary subtag ("en"). */
    @SerialName("biography_lang") val biographyLang: String? = null,
    val items: List<Item> = emptyList(),
)

/** GET /v1/me echoes the caller's OIDC subject and nothing else; name and
 *  email come from the IdP's userinfo (OidcDeviceClient.UserInfo). */
@Serializable
data class Me(
    val sub: String,
)

@Serializable
data class StreamTokenResponse(
    @SerialName("stream_token") val token: String,
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class ProgressResponse(
    /** The resume point: 0 where there is none - never begun, or finished. */
    @SerialName("position_sec") val positionSec: Int = 0,
    /** chino-api's finished: the title saved in its last 5 % or 2 minutes,
     *  which has no resume point and is watched (false from a chino-api
     *  older than its one rule). */
    val finished: Boolean = false,
    /** What was picked for the title, kept with its resume point (11.C56):
     *  null without one, and from an older chino-api. */
    val tracks: TrackPicks? = null,
)

/** The audio and the subtitles picked for a title (11.C56), as progress
 *  carries them both ways. A member left null is not sent, and the server
 *  keeps what it holds. */
@Serializable
data class TrackPicks(val audio: AudioTrackPick? = null, val subtitle: SubtitleTrackPick? = null)

/** An audio track as it is found again: its language, in the short form the
 *  account settings use ("und" when not known), and its kind. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AudioTrackPick(
    /** Sent also as "und": the server drops a pick without a language. */
    @EncodeDefault val language: String = "und",
    val commentary: Boolean? = null,
    val described: Boolean? = null,
)

/** A subtitle as it is found again, as [AudioTrackPick]; subtitles off is the
 *  [language] "off" alone. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SubtitleTrackPick(
    @EncodeDefault val language: String = "und",
    val sdh: Boolean? = null,
    val forced: Boolean? = null,
    val commentary: Boolean? = null,
)

@Serializable
data class ProgressBody(
    @SerialName("position_sec") val positionSec: Int,
    @SerialName("duration_sec") val durationSec: Int,
    /** Taking the title off Continue Watching: saved at its end, but not
     *  marked watched - chino-api marks a title saved there watched
     *  otherwise. Sent only when true (the app's JSON leaves defaults out). */
    val dismiss: Boolean = false,
    /** The play session it was played in, where there was one: the server
     *  writes no place of one another device took over (410, moved). */
    val session: String? = null,
    /** What the viewer picked, or the server kept of it (11.C56). */
    val tracks: TrackPicks? = null,
)

@Serializable
data class TelemetryEvent(
    val ts: Long,
    val kind: String,
    val itemId: String? = null,
    val payload: Map<String, String> = emptyMap(),
)

@Serializable
data class TelemetryBatch(
    val sessionId: String,
    val events: List<TelemetryEvent>,
)

@Serializable
data class ContinueWatchingItem(
    val id: String,
    val title: String,
    @SerialName("position_sec") val positionSec: Int = 0,
    @SerialName("duration_sec") val durationSec: Int = 0,
    /** True when chino-api substituted the next episode after one finished. */
    @SerialName("up_next") val upNext: Boolean = false,
    @SerialName("series_title") val seriesTitle: String? = null,
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") val episodeNumber: Int? = null,
    /** The last episode number of a file that holds several: the card is
     *  the file's, under its first episode (S03E18–21). */
    @SerialName("episodeEnd") val episodeEnd: Int? = null,
    /** The series of an episode row — what ties a row to a series' Play. */
    @SerialName("parent_id") val parentId: String? = null,
    val type: String? = null,
    // The server embeds the full catalog item in each continue-watching row,
    // so `year` + `rating` are already in the JSON — parsed here so the card
    // can show web's movie meta line ("<year> • <rating>", rating in accent).
    val year: Int? = null,
    /** Numeric TMDB-style 0.0–10.0, rendered "%.1f" like web/PosterCard. */
    val rating: Double? = null,
    // RFC3339; non-null once the user finished this item. Web's
    // ContinueWatchingEntry carries it too. Parsed here so the home shelf can
    // reflect watched-ness — and so the "Remove from Continue Watching" action
    // (which POSTs watched) can optimistically drop a card without a refetch.
    @SerialName("watched_at") val watchedAt: String? = null,
)

@Serializable
data class ContinueWatchingResponse(
    val items: List<ContinueWatchingItem> = emptyList(),
)

/** The "report" JSON part of POST /v1/feedback. Shape matches the contract
 *  shared with chino-web/chino-mobile field-for-field: source is "tv" here,
 *  kind is "manual" | "error" | "crash" | "player", fingerprint is the
 *  lowercase sha-256 of the normalized error signature (omitted for manual
 *  reports), context is a flat string map. */
@Serializable
data class FeedbackReport(
    val source: String,
    val kind: String,
    val title: String? = null,
    val description: String,
    val fingerprint: String? = null,
    val context: Map<String, String> = emptyMap(),
)

@Serializable
data class FeedbackResponse(
    /** Server-side bug ticket id. */
    val id: Long,
    /** The ticket's link, where the server names it: absent, null or empty
     *  where its tracker is not to be named to the app (16.C26) - the
     *  report was filed all the same. Nothing in the app depends on it. */
    val url: String? = null,
    /** True when the server deduplicated onto an existing ticket (HTTP 200)
     *  instead of opening a new one (HTTP 201). */
    val duplicate: Boolean = false,
)

/** A month of the watch history and its number of viewings: "2026-11". */
@Serializable
data class ViewingMonth(val month: String, val count: Int)

@Serializable
data class ViewingMonths(val months: List<ViewingMonth> = emptyList())

/** A title's viewings (6.C27): a movie's or an episode's [count] and [days],
 *  `YYYY-MM-DD` newest first; a series' count of full run-throughs with the
 *  day each was completed, and its [episodes]' own by episode id. */
@Serializable
data class TitleViewings(
    val count: Int = 0,
    val days: List<String> = emptyList(),
    val episodes: Map<String, EpisodeViewings> = emptyMap(),
    /** The viewings of all accounts (6.C29): a movie's or an episode's
     *  number of them, a show's per episode; null where there is none. */
    @SerialName("all_accounts") val allAccounts: Double? = null,
    /** A series' episodes' viewings of all accounts by episode id, also of
     *  those this account never watched (6.C29). */
    @SerialName("episodes_all_accounts") val episodesAllAccounts: Map<String, Int> = emptyMap(),
)

/** One episode's of a series' [TitleViewings]. */
@Serializable
data class EpisodeViewings(val count: Int = 0, val days: List<String> = emptyList())

/** The body of [ChinoApi.postWatchedOn]: the day, `YYYY-MM-DD`. */
@Serializable
data class WatchedOnBody(@SerialName("watched_on") val watchedOn: String)
