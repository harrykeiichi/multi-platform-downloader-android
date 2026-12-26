package com.local.multiplatformdownloader.core.model

import java.net.URI
import org.json.JSONObject

enum class UpdateSource { MIRROR, GITHUB }

enum class UpdateStatus {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    VALIDATING,
    READY_TO_INSTALL,
    FAILED,
}

data class UpdateAsset(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String = "",
)

data class UpdateRelease(
    val versionName: String,
    val title: String,
    val changelog: String,
    val pageUrl: String,
    val asset: UpdateAsset?,
)

data class UpdateUiState(
    val status: UpdateStatus = UpdateStatus.IDLE,
    val release: UpdateRelease? = null,
    val source: UpdateSource? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val message: String = "Not checked yet",
) {
    val progress: Float?
        get() = totalBytes.takeIf { it > 0L }?.let {
            (downloadedBytes.toDouble() / it.toDouble()).coerceIn(0.0, 1.0).toFloat()
        }
}

internal object UpdateReleaseParser {
    fun parse(root: JSONObject): UpdateRelease? {
        if (root.optBoolean("draft") || root.optBoolean("prerelease")) return null
        val version = root.optString("tag_name").trim().removePrefix("v").removePrefix("V")
        if (version.isBlank()) return null
        val assets = root.optJSONArray("assets")
        val candidates = if (assets == null) emptyList() else (0 until assets.length()).mapNotNull { index ->
            val asset = assets.optJSONObject(index) ?: return@mapNotNull null
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            // 只接受自家 Release 嘅 APK 檔名同網址，避免未知來源或不安全檔名。
            if (!APK_FILENAME.matches(name) || !isOfficialUpdateAsset(url)) return@mapNotNull null
            UpdateAsset(
                name = name,
                url = url,
                sizeBytes = asset.optLong("size").coerceAtLeast(0L),
                sha256 = asset.optString("digest")
                    .substringAfter("sha256:", "")
                    .lowercase()
                    .takeIf { it.length == 64 && it.all(Char::isHexDigit) }
                    .orEmpty(),
            )
        }
        val arm64 = candidates.filter { "arm64" in it.name.lowercase() }
        val selected = when {
            arm64.size == 1 -> arm64.single()
            candidates.size == 1 -> candidates.single()
            else -> null
        }
        return UpdateRelease(
            versionName = version,
            title = root.optString("name").ifBlank { "Version $version" },
            changelog = root.optString("body").ifBlank { "No release notes." },
            pageUrl = RELEASES_PAGE,
            asset = selected,
        )
    }

    private val APK_FILENAME = Regex("[A-Za-z0-9._-]+\\.apk", RegexOption.IGNORE_CASE)
    private const val RELEASES_PAGE =
        "https://github.com/harrykeiichi/multi-platform-downloader-android/releases/latest"
}

internal fun compareReleaseVersions(first: String, second: String): Int {
    fun parts(value: String): List<Int> = value.trim()
        .removePrefix("v")
        .removePrefix("V")
        .split('.', '-', '_')
        .take(4)
        .map { component -> component.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val left = parts(first)
    val right = parts(second)
    val length = maxOf(left.size, right.size, 3)
    repeat(length) { index ->
        val comparison = (left.getOrNull(index) ?: 0).compareTo(right.getOrNull(index) ?: 0)
        if (comparison != 0) return comparison
    }
    return 0
}

internal fun shouldCheckForUpdate(
    manual: Boolean,
    todayEpochDay: Long,
    lastCheckEpochDay: Long,
): Boolean = manual || todayEpochDay != lastCheckEpochDay

internal fun isOfficialUpdateAsset(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return isSecureHttps(uri) &&
        uri.host.equals("github.com", ignoreCase = true) &&
        uri.path.orEmpty().startsWith("/harrykeiichi/multi-platform-downloader-android/releases/download/") &&
        uri.normalize().path == uri.path &&
        uri.path.orEmpty().split('/').none { it == "." || it == ".." }
}

// 所有更新跳轉只允許 GitHub 正式 Release 同 GitHub 資產伺服器。
internal fun isTrustedUpdateDownloadTarget(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return isOfficialUpdateAsset(url) || (isSecureHttps(uri) &&
        uri.host.orEmpty().lowercase() in setOf(
            "release-assets.githubusercontent.com",
            "objects.githubusercontent.com",
            "github-releases.githubusercontent.com",
        ))
}

private fun isSecureHttps(uri: URI): Boolean =
    uri.scheme.equals("https", ignoreCase = true) && uri.userInfo == null &&
        uri.port in setOf(-1, 443)

internal fun updateDownloadUrl(originalUrl: String, source: UpdateSource): String {
    require(isOfficialUpdateAsset(originalUrl)) { "Update is not from the official custom release." }
    require(source == UpdateSource.GITHUB) { "Only direct GitHub downloads are supported." }
    return originalUrl
}

internal fun validateUpdateIdentity(
    expectedPackage: String,
    currentVersionCode: Long,
    currentSigners: Set<String>,
    archivePackage: String,
    archiveVersionCode: Long,
    archiveSigners: Set<String>,
) {
    require(archivePackage == expectedPackage) { "APK package does not match." }
    require(archiveVersionCode > currentVersionCode) { "APK version is not newer." }
    require(archiveSigners.isNotEmpty() && archiveSigners == currentSigners) {
        "APK signing certificate does not match."
    }
}

private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f'
