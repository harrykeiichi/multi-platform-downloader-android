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


// 用戶揀定嘅路徑連同根目錄一齊記錄，避免切換根目錄後誤用舊選擇。
internal data class OtherFolderSelection(
    val rootKey: String,
    val relativePath: String,
    val createNew: Boolean = false,
)

// 新資料夾只接受單一名稱，唔容許利用名稱跳去其他路徑或建立額外層級。
internal fun validNewDownloadFolderName(name: String): Boolean =
    validDownloadFolderPath(name) && name == name.trim() && '/' !in name &&
        name.length <= 120 && name.toByteArray(Charsets.UTF_8).size <= 255 &&
        !name.endsWith('.') && name.none { it.isISOControl() || it in "<>:\"|?*" }

// 每次確認都檢查根目錄同選擇是否仍然相符。
internal fun validOtherFolderSelection(selection: OtherFolderSelection, rootKey: String): Boolean =
    selection.rootKey == rootKey && if (selection.createNew) {
        validNewDownloadFolderName(selection.relativePath)
    } else validDownloadFolderPath(selection.relativePath)
