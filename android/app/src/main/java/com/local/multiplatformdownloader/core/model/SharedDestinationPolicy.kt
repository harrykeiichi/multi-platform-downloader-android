package com.local.multiplatformdownloader.core.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// 一般相片、影片及混合媒體可以共用作者資料夾；保留文件及多分 P 作品原有結構。
internal fun usesSharedAuthorDestination(result: ParseResult): Boolean =
    result.kind != MediaKind.DOCUMENT &&
        !(result.platform == SourcePlatform.BILIBILI && result.bilibiliParts.size > 1)

// 優先用作品發佈日期；平台冇提供時間先用建立任務嘅日期。
internal fun sharedDestinationTimestamp(publishedAt: Long, createdAt: Long): Long =
    publishedAt.takeIf { it > 0L } ?: createdAt

internal fun sharedDestinationFileName(
    originalName: String,
    timestamp: Long,
    timeZone: TimeZone = TimeZone.getDefault(),
): String {
    val date = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).apply {
        this.timeZone = timeZone
    }.format(Date(timestamp))
    return appendFileNameSuffix(originalName, "_$date")
}

// 有同名先附加順序編號；副檔名保持原樣，兼顧唔分大小寫嘅儲存裝置。
internal fun uniqueDestinationFileName(requestedName: String, existingNames: Iterable<String>): String {
    val used = existingNames.mapTo(hashSetOf()) { it.lowercase(Locale.ROOT) }
    if (requestedName.lowercase(Locale.ROOT) !in used) return requestedName
    for (index in 2..100_000) {
        val candidate = appendFileNameSuffix(requestedName, "_$index")
        if (candidate.lowercase(Locale.ROOT) !in used) return candidate
    }
    error("Too many files with the same name")
}

private fun appendFileNameSuffix(name: String, suffix: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot > 0 && dot < name.lastIndex) {
        name.substring(0, dot) + suffix + name.substring(dot)
    } else {
        name + suffix
    }
}

// 重新下載共用目錄內嘅檔案，先另存新檔再由交易流程清理舊檔。
internal fun redownloadDestinationFolder(spec: TaskSpec, createdAt: Long, taskId: String): String =
    if (spec.sharedDestination) spec.taskFolder else redownloadTaskFolderName(spec.taskFolder, createdAt, taskId)
