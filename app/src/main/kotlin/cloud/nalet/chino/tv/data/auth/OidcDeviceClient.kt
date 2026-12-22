package cloud.nalet.chino.tv.data.auth

import cloud.nalet.chino.tv.data.api.readableRetryAfter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * RFC 8628 OAuth 2.0 Device Authorization Grant against Keycloak.
 *
 * Flow:
 *   1) startDeviceAuthorization() — POST {issuer}/protocol/openid-connect/auth/device
 *      → returns a user_code we display on the TV plus a verification_uri the user
 *        opens on their phone.
 *   2) pollForTokens(deviceCode) — POST {issuer}/protocol/openid-connect/token
 *        grant_type=urn:ietf:params:oauth:grant-type:device_code, every `interval` seconds,
 *        until we either get tokens, hit "expired_token", or the user cancels.
 *
 * Keycloak requires the realm to have "OAuth 2.0 Device Authorization Grant" enabled and
 * the client (chino-tv-beta) to be public (no client secret) with the device flow option
 * checked. See README — chino-tv-beta client provisioning is out-of-band.
 */
class OidcDeviceClient(
    private val deviceAuthEndpoint: String,
    private val tokenEndpoint: String,
    private val userinfoEndpoint: String,
    private val clientId: String,
    /** Between renewals the sign-in service gives no answer to. */
    private val pauses: RenewalPauses = RenewalPauses(),
) {
    /**
     * Builds the standard Keycloak openid-connect endpoint paths
     * (auth/device, token, userinfo) from a realm issuer. Used when OIDC discovery hasn't populated
     * the endpoint set yet — preserves the original baked-in behaviour.
     */
    constructor(issuer: String, clientId: String) : this(
        deviceAuthEndpoint = "$issuer/protocol/openid-connect/auth/device",
        tokenEndpoint = "$issuer/protocol/openid-connect/token",
        userinfoEndpoint = "$issuer/protocol/openid-connect/userinfo",
        clientId = clientId,
    )

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .readableRetryAfter()
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    // PKCE for the device grant (the unified `chino` client enforces S256). The
    // verifier is minted at start and replayed on the token poll. Single-flight
    // (one sign-in at a time), so a plain field is fine.
    @Volatile private var codeVerifier: String? = null

    private fun newCodeVerifier(): String {
        val bytes = ByteArray(32)
        java.security.SecureRandom().nextBytes(bytes)
        return base64Url(bytes)
    }
    private fun codeChallengeS256(verifier: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        return base64Url(digest)
    }
    private fun base64Url(b: ByteArray): String =
        android.util.Base64.encodeToString(
            b,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP,
        )

    suspend fun startDeviceAuthorization(scope: String = DEFAULT_SCOPE): DeviceAuthorization =
        withContext(Dispatchers.IO) {
            val verifier = newCodeVerifier()
            codeVerifier = verifier
            val body = FormBody.Builder()
                .add("client_id", clientId)
                .add("scope", scope)
                .add("code_challenge", codeChallengeS256(verifier))
                .add("code_challenge_method", "S256")
                .build()
            val req = Request.Builder()
                .url(deviceAuthEndpoint)
                .post(body)
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                // The server answered no: its OAuth error, else the status.
                if (!resp.isSuccessful) {
                    val err = runCatching { json.decodeFromString(OauthError.serializer(), text) }.getOrNull()
                    throw DeviceAuthException(err?.error ?: "HTTP ${resp.code}")
                }
                runCatching { json.decodeFromString(DeviceAuthorization.serializer(), text) }.getOrNull()
                    ?: throw UnreadableSignInAnswer("HTTP ${resp.code} without a readable code")
            }
        }

    /**
     * Polls /token at `interval` seconds. Returns once the user has approved.
     * Throws on any non-recoverable error (expired_token, access_denied, server errors).
     * The caller is responsible for cancelling the coroutine if the user backs out.
     */
    /**
     * Trades a refresh_token for a fresh access_token (+ rotated refresh_token).
     * Keycloak's access token TTL is 5 min by default; without this every API call
     * past that boundary will 401. What it came to is its [Renewal], and a
     * request that got no answer is one of them, never an exception: the
     * caller tells a provider that refused from one that was not reached.
     *
     * Refused is the provider's word that the grant no longer holds, and
     * nothing else ([refusesTheGrant]): a 400 or a 401 whose OAuth error is
     * `invalid_grant`. Every other answer that carries no tokens is no answer
     * (issues 22 and 92): a 5xx - a gateway answers 502, 503 or 504 while the
     * provider restarts -, a 408 or a 429, a success that is no token
     * response, and any other status too, a 400 or a 401 of another error
     * among them. Those say nothing of the refresh token, which still holds once
     * the provider answers again; a sign-out for them would cost the person
     * a new sign-in on the phone for an outage that passes by itself.
     *
     * After no answer the next one is sent only once a pause has passed
     * ([RenewalPauses]), or a person has pressed something.
     */
    suspend fun refresh(refreshToken: String): Renewal = pauses.renewal(of = refreshToken) { send(refreshToken) }

    /** One renewal with [refreshToken], sent now ([refresh]). */
    private suspend fun send(refreshToken: String): Renewal = withContext(Dispatchers.IO) {
        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .build()
        val req = Request.Builder()
            .url(tokenEndpoint)
            .post(body)
            .build()
        var retryAfter: Duration? = null
        val (code, text) = try {
            http.newCall(req).execute().use {
                retryAfter = retryAfter(it.headers)
                it.code to (it.body?.string().orEmpty())
            }
        } catch (e: IOException) {
            return@withContext Renewal.NoAnswer(e)
        }
        if (code !in 200..299) {
            return@withContext if (refusesTheGrant(code, text)) {
                Renewal.Refused
            } else {
                Renewal.NoAnswer(
                    IOException("the token endpoint answered HTTP $code, which refuses no grant"),
                    retryAfter,
                    aboutService = code in SERVICE_STATUSES,
                )
            }
        }
        // A success that carries no tokens is not the provider's answer: a
        // page something on the way put in its place. The decoder's failure
        // is not kept as the cause: its words quote the answer.
        val tok = readableTokens(text)
            ?: return@withContext Renewal.NoAnswer(IOException("the token endpoint's HTTP $code carries no tokens"), retryAfter)
        Renewal.Renewed(
            Tokens(
                accessToken = tok.accessToken,
                refreshToken = tok.refreshToken ?: refreshToken,
                expiresAtEpochMillis = System.currentTimeMillis() + tok.expiresIn * 1000L,
            ),
        )
    }

    /** The time a Retry-After header of [headers] names, from now: seconds or
     *  an HTTP date (RFC 9110, section 10.2.3). Null where it names none: 0,
     *  a number below it and a date not in the future are no time either. */
    private fun retryAfter(headers: Headers): Duration? {
        val named = headers["Retry-After"]?.trim() ?: return null
        named.toLongOrNull()?.let { return if (it > 0) it.seconds else null }
        val at = headers.getDate("Retry-After")?.time ?: return null
        return (at - System.currentTimeMillis()).takeIf { it > 0 }?.milliseconds
    }

    /** The tokens a success of the token endpoint carries: null where [text]
     *  is no token response, or its access token is empty. An empty refresh
     *  token is none. */
    private fun readableTokens(text: String): TokenResponse? =
        runCatching { json.decodeFromString(TokenResponse.serializer(), text) }.getOrNull()
            ?.takeIf { it.accessToken.isNotBlank() }
            ?.let { it.copy(refreshToken = it.refreshToken?.takeIf(String::isNotBlank)) }

    /** Whether the token endpoint's answer [code] with [text] says the
     *  refresh token no longer holds: the OAuth error `invalid_grant` (RFC
     *  6749, section 5.2), with a 400 or a 401. Either without that error -
     *  another error, `invalid_client` say, or a page of something on the
     *  way - refuses nothing. */
    private fun refusesTheGrant(code: Int, text: String): Boolean =
        (code == 400 || code == 401) &&
            runCatching { json.decodeFromString(OauthError.serializer(), text) }.getOrNull()?.error == "invalid_grant"

    suspend fun pollForTokens(auth: DeviceAuthorization): Tokens = withContext(Dispatchers.IO) {
        var interval = auth.interval.coerceAtLeast(1)
        while (true) {
            delay(interval * 1000L)
            val b = FormBody.Builder()
                .add("client_id", clientId)
                .add("grant_type", DEVICE_GRANT)
                .add("device_code", auth.deviceCode)
            codeVerifier?.let { b.add("code_verifier", it) }   // PKCE
            val body = b.build()
            val req = Request.Builder()
                .url(tokenEndpoint)
                .post(body)
                .build()
            val (code, text) = http.newCall(req).execute().use { it.code to (it.body?.string().orEmpty()) }
            if (code in 200..299) {
                val tok = readableTokens(text) ?: throw UnreadableSignInAnswer("HTTP $code without readable tokens")
                return@withContext Tokens(
                    accessToken = tok.accessToken,
                    refreshToken = tok.refreshToken,
                    expiresAtEpochMillis = System.currentTimeMillis() + tok.expiresIn * 1000L,
                )
            }
            // OAuth device-flow uses 400 with an `error` field for pending/slow-down/expired,
            // and 4xx/5xx with a different shape for everything else. Parse defensively.
            val err = runCatching { json.decodeFromString(OauthError.serializer(), text) }.getOrNull()
            when (err?.error) {
                "authorization_pending" -> { /* keep polling */ }
                "slow_down" -> { interval += 5 }
                "expired_token", "access_denied" -> throw DeviceAuthException(err.error)
                // An answer of another shape: the server's, by its status.
                null -> throw DeviceAuthException("HTTP $code")
                else -> throw DeviceAuthException(err.error)
            }
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    /** Calls Keycloak's userinfo endpoint to extract identity claims. Used
     *  to populate the Account row after a fresh device-flow completion
     *  (sub → account id, name → displayName, email → the avatar's colour). */
    suspend fun fetchUserInfo(accessToken: String): UserInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(userinfoEndpoint)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        val (code, text) = http.newCall(req).execute().use { it.code to (it.body?.string().orEmpty()) }
        if (code !in 200..299) return@withContext null
        runCatching { json.decodeFromString(UserInfo.serializer(), text) }.getOrNull()
    }

    companion object {
        private const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
        private const val DEFAULT_SCOPE = "openid profile email offline_access"

        /** The statuses that are about the service, whoever asks
         *  ([Renewal.NoAnswer.aboutService]). */
        private val SERVICE_STATUSES = setOf(408, 429, 502, 503, 504)
    }
}

/** What a renewal of the sign-in came to ([OidcDeviceClient.refresh]). */
sealed interface Renewal {
    /** The provider gave fresh tokens. */
    data class Renewed(val tokens: Tokens) : Renewal

    /** The provider answered that the refresh token no longer holds -
     *  `invalid_grant`, with a 400 or a 401 -, and the sign-in lapsed. */
    data object Refused : Renewal

    /** No answer: the provider was not reached - an unknown host, no
     *  connection, a timeout -, what came back was not its answer, or an
     *  answer that says nothing of the grant - a 5xx, a 408, a 429, any
     *  status but a refusal's. Nothing is known of the sign-in, which
     *  stands. [retryAfter] is the time the provider named before the next
     *  try (Retry-After), where it named one. [aboutService]: it says nothing
     *  of the one sign-in that asked - no connection, a status of the service
     *  as a whole, a page in its answer's place ([RenewalPauses]). */
    data class NoAnswer(
        val cause: IOException,
        val retryAfter: Duration? = null,
        val aboutService: Boolean = true,
    ) : Renewal
}

@Serializable
data class UserInfo(
    val sub: String,
    val name: String? = null,
    @SerialName("preferred_username") val preferredUsername: String? = null,
    val email: String? = null,
    @SerialName("given_name") val givenName: String? = null,
    @SerialName("family_name") val familyName: String? = null,
) {
    /** Best-effort human label: name → preferred_username → email local-part → sub. */
    fun bestDisplayName(): String =
        name?.takeIf { it.isNotBlank() }
            ?: preferredUsername?.takeIf { it.isNotBlank() }
            ?: email?.substringBefore('@')?.takeIf { it.isNotBlank() }
            ?: sub
}

@Serializable
data class DeviceAuthorization(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_uri") val verificationUri: String,
    @SerialName("verification_uri_complete") val verificationUriComplete: String? = null,
    @SerialName("expires_in") val expiresIn: Int,
    @SerialName("interval") val interval: Int = 5,
)

@Serializable
private data class TokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long = 0L,
    @SerialName("token_type") val tokenType: String = "Bearer",
)

@Serializable
private data class OauthError(
    val error: String,
    @SerialName("error_description") val errorDescription: String? = null,
)

/** A success of the sign-in that the app can't read. [message] names the
 *  status and never quotes the answer, which may hold tokens; nor does it
 *  keep the decoder's failure, whose words do. */
class UnreadableSignInAnswer(message: String) : RuntimeException(message)

class DeviceAuthException(val errorCode: String) : RuntimeException("OIDC device-flow error: $errorCode")
