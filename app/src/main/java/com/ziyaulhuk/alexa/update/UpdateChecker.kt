package com.ziyaulhuk.alexa.update

import com.ziyaulhuk.alexa.BuildConfig
import com.ziyaulhuk.alexa.auth.AuthClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Checks GitHub for a newer version of the app.
 *
 * Uses the public GitHub API (no auth needed at this request rate) and
 * compares the latest release tag against the running build's versionName.
 * GitHub's /releases/latest endpoint returns the newest non-prerelease
 * release — i.e. the versioned v{versionName} tag, not the rolling
 * "latest" build — which is exactly what we want to compare against.
 *
 * All failures (network, API, parse) return null: an update check must
 * never disrupt the app.
 */
object UpdateChecker {

    private const val API_URL =
        "https://api.github.com/repos/ziyaulhuk/smart-home-tiles/releases/latest"
    const val FALLBACK_URL =
        "https://github.com/ziyaulhuk/smart-home-tiles/releases/latest"

    data class UpdateInfo(
        val version: String,
        val name: String,
        val downloadUrl: String,
        val publishedAt: String?,
    )

    private val client: OkHttpClient = AuthClient.defaultClient()
        .newBuilder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    /**
     * Returns [UpdateInfo] when a newer version is available, null otherwise
     * (up-to-date, or any failure).
     */
    suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "smart-home-tiles-app")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val body = response.body?.string() ?: return@runCatching null
                val root = JSONObject(body)
                val tag = root.optString("tag_name").removePrefix("v").trim()
                if (tag.isBlank()) return@runCatching null
                if (compareVersions(tag, BuildConfig.VERSION_NAME) <= 0) return@runCatching null
                UpdateInfo(
                    version = tag,
                    name = root.optString("name").ifBlank { "Version $tag" },
                    downloadUrl = root.optString("html_url")
                        .takeIf { it.isNotBlank() } ?: FALLBACK_URL,
                    publishedAt = root.optString("published_at")
                        .takeIf { it.isNotBlank() },
                )
            }
        }.getOrNull()
    }

    /**
     * Numeric semver comparison: 1.10.0 > 1.9.9. Returns negative, zero or
     * positive when [a] is older than, equal to, or newer than [b].
     */
    fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val pb = b.split('.').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }
}
