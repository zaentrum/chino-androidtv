package cloud.nalet.chino.tv.ui.addons

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import coil.ImageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import cloud.nalet.chino.tv.data.api.readableRetryAfter
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/*
 * An addon's pictures on a TV (docs/chino, addons in the apps, 19.4.6):
 * portal-api serves each one sealed for the person, for 24 hours, at an
 * address of the server's own origin. The TV shows it while its screen
 * shows and keeps nothing of it on the TV (19.8): not in the app's image
 * cache on disk - which keeps the library's posters - and not in an HTTP
 * cache. It goes without the person's bearer and without a stream token: a
 * loader of its own, beside the app's, which signs nothing and follows no
 * redirect.
 */

/** The client an addon's pictures are fetched with: no HTTP cache, no
 *  interceptor that signs, no redirect followed. */
internal fun addonPictureClient(): OkHttpClient = OkHttpClient.Builder()
    .cache(null)
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .readableRetryAfter()
    .build()

/** The loader of an addon's pictures: no disk cache, and only the client of
 *  [addonPictureClient]. One for the process. */
internal object AddonPictures {
    @Volatile
    private var loader: ImageLoader? = null

    fun loader(context: Context): ImageLoader = loader ?: synchronized(this) {
        loader ?: ImageLoader.Builder(context.applicationContext)
            .okHttpClient { addonPictureClient() }
            .diskCache(null)
            .diskCachePolicy(CachePolicy.DISABLED)
            .respectCacheHeaders(false)
            .build()
            .also { loader = it }
    }

    /** The request for the picture at [url]: read, drawn, and not kept on
     *  disk. */
    fun request(context: Context, url: String): ImageRequest = ImageRequest.Builder(context)
        .data(url)
        .diskCachePolicy(CachePolicy.DISABLED)
        .build()
}

/** The loader an addon's pictures are drawn through: [AddonPictures]'s, or
 *  a test's. */
val LocalAddonPictures = staticCompositionLocalOf<ImageLoader?> { null }
