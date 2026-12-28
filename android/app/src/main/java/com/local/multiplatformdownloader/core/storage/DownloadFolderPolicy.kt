package com.local.multiplatformdownloader.core.storage

import com.local.multiplatformdownloader.core.compat.ProductIdentity
import java.util.Locale

// 路徑必須相對於已授權嘅下載根目錄，保留真實資料夾名，禁止跳出根目錄。
internal fun validDownloadFolderPath(path: String): Boolean =
    path.isNotBlank() && !path.startsWith('/') &&
        '\\' !in path &&
        path.split('/').all { it.isNotBlank() && it != "." && it != ".." && '\u0000' !in it }

internal fun downloadFolderRootKey(customTreeUri: String?): String =
    if (customTreeUri.isNullOrBlank()) "default:${ProductIdentity.DEFAULT_DOWNLOAD_DIRECTORY}"
    else "saf:$customTreeUri"

internal fun folderAncestors(path: String): List<String> =
    if (!validDownloadFolderPath(path)) emptyList()
    else path.split('/').let { parts -> parts.indices.map { index -> parts.take(index + 1).joinToString("/") } }

internal data class DownloadFolderEntry(val relativePath: String, val writable: Boolean = true)

internal enum class FolderScanAccess { COMPLETE, PARTIAL, UNAVAILABLE }

internal data class DownloadFolderScan(
    val rootKey: String,
    val folders: List<DownloadFolderEntry> = emptyList(),
    val access: FolderScanAccess = FolderScanAccess.COMPLETE,
)

internal fun orderedDownloadFolders(entries: Iterable<DownloadFolderEntry>): List<DownloadFolderEntry> =
    entries.filter { validDownloadFolderPath(it.relativePath) }
        .distinctBy { it.relativePath }
        .sortedWith(compareBy<DownloadFolderEntry> { it.relativePath.lowercase(Locale.ROOT) }.thenBy { it.relativePath })
