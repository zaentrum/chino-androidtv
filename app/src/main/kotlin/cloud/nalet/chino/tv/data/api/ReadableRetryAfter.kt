package cloud.nalet.chino.tv.data.api

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response

/**
 * OkHttp reads the Retry-After of a 503 and of a 408 itself, and throws a
 * NumberFormatException at a number of seconds above 2147483647 - on a thread
 * of its own, where nothing catches it: the app ends. As a network
 * interceptor this sits under that reading and says such a number as the
 * largest one it can read, still longer than any pause to what reads it
 * after. Every client has it whose caller does not catch the exception: all
 * but the two of the first setup, which catch whatever a call throws.
 */
internal object ReadableRetryAfter : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val named = response.header("Retry-After") ?: return response
        if (named.isEmpty() || !named.all { it in '0'..'9' } || named.toIntOrNull() != null) return response
        return response.newBuilder().header("Retry-After", Int.MAX_VALUE.toString()).build()
    }
}

internal fun OkHttpClient.Builder.readableRetryAfter(): OkHttpClient.Builder =
    addNetworkInterceptor(ReadableRetryAfter)
