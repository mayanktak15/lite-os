package com.litetv.app.update

import com.litetv.app.BuildConfig
import com.litetv.app.sdui.AppUpdateConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * Metadata for a GitHub Release fetched from the GitHub Releases API.
 */
data class GitHubRelease(
    val tagName: String,
    val name: String,
    val body: String,
    val apkDownloadUrl: String?,
    val htmlUrl: String
)

/**
 * Result of checking GitHub Releases for an application update.
 */
sealed class GitHubUpdateResult {
    data class UpdateAvailable(
        val currentVersion: String,
        val latestVersion: String,
        val release: GitHubRelease
    ) : GitHubUpdateResult()

    data class UpToDate(val currentVersion: String) : GitHubUpdateResult()
    data class Error(val message: String) : GitHubUpdateResult()
}

/**
 * Checks https://api.github.com/repos/mayanktak15/lite-os/releases/latest
 * for newer releases compared to [BuildConfig.VERSION_NAME].
 */
class GitHubUpdateChecker(
    private val currentVersionName: String = BuildConfig.VERSION_NAME
) {
    companion object {
        const val LATEST_RELEASE_API_URL =
            "https://api.github.com/repos/mayanktak15/lite-os/releases/latest"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000

        /**
         * Compare two semantic version strings (e.g. "v1.0.1" vs "1.0.0").
         * Returns > 0 if [remoteTag] is newer than [localVersion], 0 if equal, < 0 if older.
         */
        fun compareVersions(remoteTag: String, localVersion: String): Int {
            val remoteParts = parseVersionParts(remoteTag)
            val localParts = parseVersionParts(localVersion)
            val maxLen = maxOf(remoteParts.size, localParts.size)
            for (i in 0 until maxLen) {
                val r = remoteParts.getOrElse(i) { 0 }
                val l = localParts.getOrElse(i) { 0 }
                if (r != l) return r.compareTo(l)
            }
            return 0
        }

        private fun parseVersionParts(version: String): List<Int> {
            val cleaned = version.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore("-")
                .substringBefore("+")
            if (cleaned.isBlank()) return listOf(0)
            return cleaned.split(".").map { part ->
                part.filter { it.isDigit() }.toIntOrNull() ?: 0
            }
        }
    }

    suspend fun checkForUpdate(): GitHubUpdateResult = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(LATEST_RELEASE_API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "LiteTV/$currentVersionName")
            }

            val code = connection.responseCode
            if (code == 403 || code == 429) {
                return@withContext GitHubUpdateResult.Error(
                    "GitHub API rate limit exceeded. Please try again later."
                )
            }
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext GitHubUpdateResult.UpToDate(currentVersionName)
            }
            if (code != HttpURLConnection.HTTP_OK) {
                return@withContext GitHubUpdateResult.Error(
                    "GitHub API returned HTTP $code"
                )
            }

            val responseBody = connection.inputStream.bufferedReader().use { it.readText() }
            val release = parseReleaseJson(responseBody)

            if (compareVersions(release.tagName, currentVersionName) > 0) {
                if (release.apkDownloadUrl.isNullOrBlank()) {
                    return@withContext GitHubUpdateResult.Error(
                        "New release ${release.tagName} found, but no APK asset is attached."
                    )
                }
                GitHubUpdateResult.UpdateAvailable(
                    currentVersion = currentVersionName,
                    latestVersion = release.tagName.removePrefix("v").removePrefix("V"),
                    release = release
                )
            } else {
                GitHubUpdateResult.UpToDate(currentVersionName)
            }
        } catch (_: UnknownHostException) {
            GitHubUpdateResult.Error("No internet connection. Please check your network.")
        } catch (_: SocketTimeoutException) {
            GitHubUpdateResult.Error("Connection timed out while checking for updates.")
        } catch (_: JSONException) {
            GitHubUpdateResult.Error("Invalid response received from GitHub Releases API.")
        } catch (e: IOException) {
            GitHubUpdateResult.Error("Network error: ${e.message ?: "Unable to reach GitHub"}")
        } finally {
            connection?.disconnect()
        }
    }

    internal fun parseReleaseJson(jsonString: String): GitHubRelease {
        val json = JSONObject(jsonString)
        val tagName = json.optString("tag_name", "").trim()
        if (tagName.isEmpty()) {
            throw JSONException("Missing tag_name in GitHub release JSON")
        }
        val name = json.optString("name", tagName).ifBlank { tagName }
        val body = json.optString("body", "").ifBlank { "No release notes provided." }
        val htmlUrl = json.optString(
            "html_url",
            "https://github.com/mayanktak15/lite-os/releases"
        )

        var apkUrl: String? = null
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val assetName = asset.optString("name", "")
                val downloadUrl = asset.optString("browser_download_url", "")
                if (assetName.endsWith(".apk", ignoreCase = true) &&
                    downloadUrl.startsWith("https://")
                ) {
                    apkUrl = downloadUrl
                    break
                }
            }
        }

        return GitHubRelease(
            tagName = tagName,
            name = name,
            body = body,
            apkDownloadUrl = apkUrl,
            htmlUrl = htmlUrl
        )
    }
}

/**
 * Convert a [GitHubRelease] into [AppUpdateConfig] so [AppUpdateManager.downloadAndInstallApk]
 * can download and trigger the Android package installer.
 */
fun GitHubRelease.toAppUpdateConfig(): AppUpdateConfig = AppUpdateConfig(
    latestVersionCode = Int.MAX_VALUE,
    latestVersionName = tagName.removePrefix("v").removePrefix("V"),
    minRequiredVersionCode = 1,
    forceUpdate = false,
    releaseNotes = body,
    updateUrl = htmlUrl,
    apkDownloadUrl = apkDownloadUrl,
    apkSha256 = null
)
