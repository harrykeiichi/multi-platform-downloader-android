package com.local.multiplatformdownloader.core.settings

import com.local.multiplatformdownloader.core.storage.validDownloadFolderPath
import org.json.JSONArray
import org.json.JSONObject

// 用完整平台作者 ID 同根目錄識別碼配對，唔用作者暱稱推測身份。
internal data class AuthorFolderBinding(
    val rootKey: String,
    val authorKey: String,
    val relativePath: String,
)

internal fun parseAuthorFolderBindings(json: String): List<AuthorFolderBinding> {
    val array = runCatching { JSONArray(json) }.getOrElse { JSONArray() }
    return (0 until array.length()).mapNotNull { index ->
        val value = array.optJSONObject(index) ?: return@mapNotNull null
        val rootKey = value.optString("root")
        val authorKey = value.optString("author")
        val path = value.optString("path")
        if (rootKey.isBlank() || authorKey.isBlank() || !validDownloadFolderPath(path)) null
        else AuthorFolderBinding(rootKey, authorKey, path)
    }.distinct()
}

internal fun encodeAuthorFolderBindings(bindings: Collection<AuthorFolderBinding>): String =
    JSONArray().apply {
        bindings.distinct().forEach { binding ->
            put(JSONObject().apply {
                put("root", binding.rootKey)
                put("author", binding.authorKey)
                put("path", binding.relativePath)
            })
        }
    }.toString()

internal fun pathsForAuthor(
    bindings: Collection<AuthorFolderBinding>,
    rootKey: String,
    authorKey: String,
): Set<String> = bindings.asSequence()
    .filter { it.rootKey == rootKey && it.authorKey == authorKey }
    .map { it.relativePath }.toSet()
