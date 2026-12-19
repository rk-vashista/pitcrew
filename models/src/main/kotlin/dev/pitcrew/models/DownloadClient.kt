package dev.pitcrew.models

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

private const val CONNECT_TIMEOUT_SECONDS = 15L
private const val READ_TIMEOUT_SECONDS = 30L

/**
 * The HTTP client for model downloads. Models are tens of megabytes, so there is no overall call
 * timeout; instead a connection that goes quiet for [readTimeoutSeconds] is treated as stalled
 * (and retried by [FileFetcher]). OkHttp's default of 10 s is too short for a CDN that pauses.
 *
 * Redirects from https to http are refused so a download cannot be downgraded. That is all
 * `followSslRedirects(false)` does: https to https redirects (GitHub releases to
 * `release-assets.githubusercontent.com`) are followed as usual.
 */
internal fun downloadClient(
    connectTimeoutSeconds: Long = CONNECT_TIMEOUT_SECONDS,
    readTimeoutSeconds: Long = READ_TIMEOUT_SECONDS,
): OkHttpClient = OkHttpClient.Builder()
    .followSslRedirects(false)
    .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
    .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
    .callTimeout(0, TimeUnit.SECONDS)
    .build()
