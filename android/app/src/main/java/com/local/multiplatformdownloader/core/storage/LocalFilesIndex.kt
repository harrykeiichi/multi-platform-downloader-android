package com.local.multiplatformdownloader.core.storage

import java.io.File
import java.util.ArrayDeque
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class LocalFileEntry(
    val id: String,
    val name: String,
    val sourceUri: String? = null,
    val sizeBytes: Long = 0L,
    val modifiedMillis: Long = 0L,
)

internal data class LocalFolderFiles(
    val relativePath: String,
    val files: List<LocalFileEntry>,
    val directoryUri: String? = null,
)

internal data class LocalFilesIndex(
    val rootKey: String,
    val access: FolderScanAccess,
    val folders: List<LocalFolderFiles> = emptyList(),
) {
    val fileCount: Int get() = folders.sumOf { it.files.size }
}

// 呢個索引只係記錄今次實際掃描到嘅內容，唔會建立下載任務或改動檔案。
internal class LocalFilesIndexBuilder(private val rootKey: String) {
    private val folders = linkedMapOf<String, MutableMap<String, LocalFileEntry>>()

    private val directoryUris = mutableMapOf<String, String>()

    fun addFolder(relativePath: String, directoryUri: String? = null) {
        if (relativePath.isNotEmpty() && !validDownloadFolderPath(relativePath)) return
        folders.getOrPut("") { linkedMapOf() }
        for (parent in folderAncestors(relativePath)) folders.getOrPut(parent) { linkedMapOf() }
        if (directoryUri != null) directoryUris[relativePath] = directoryUri
    }

    fun addFile(relativePath: String, file: LocalFileEntry) {
        if ((relativePath.isNotEmpty() && !validDownloadFolderPath(relativePath)) ||
            !validLocalFileName(file.name) || file.id.isBlank()) return
        addFolder(relativePath)
        folders.getValue(relativePath).putIfAbsent(file.id, file)
    }

    fun snapshot(access: FolderScanAccess): LocalFilesIndex {
        val order = compareBy<String> { it.lowercase(Locale.ROOT) }.thenBy { it }
        val byName = compareBy<LocalFileEntry> { it.name.lowercase(Locale.ROOT) }
            .thenBy { it.name }.thenBy { it.id }
        return LocalFilesIndex(rootKey, access, folders.keys.sortedWith(order).map { path ->
            LocalFolderFiles(path, folders.getValue(path).values.sortedWith(byName), directoryUris[path])
        })
    }
}

internal fun validLocalFileName(name: String): Boolean =
    validDownloadFolderPath(name) && '/' !in name

// 系統未完成或已放入垃圾桶嘅 MediaStore 檔案，以及媒體索引控制檔，唔當成可用內容。
internal fun visibleLocalFileName(name: String): Boolean =
    validLocalFileName(name) && name != ".nomedia" &&
        !name.startsWith(".pending-") && !name.startsWith(".trashed-")

// MediaStore 可能回傳其他目錄；只接受指定下載根目錄內嘅完整路徑。
internal fun indexedLocalDirectory(base: String, relativePath: String): String? {
    if (!base.endsWith('/') || !relativePath.startsWith(base)) return null
    val path = relativePath.removePrefix(base).trimEnd('/')
    return path.takeIf { it.isEmpty() || validDownloadFolderPath(it) }
}

// 使用真實檔案系統，唔依賴 MediaStore 或任務歷史；每次刷新都由零開始。
internal suspend fun scanLocalDirectory(root: File, rootKey: String): LocalFilesIndex {
    val builder = LocalFilesIndexBuilder(rootKey)
    if (!root.exists()) return builder.snapshot(FolderScanAccess.COMPLETE)
    val canonicalRoot = runCatching { root.canonicalFile }.getOrNull()
        ?: return builder.snapshot(FolderScanAccess.UNAVAILABLE)
    if (!canonicalRoot.isDirectory || !canonicalRoot.canRead()) {
        return builder.snapshot(FolderScanAccess.UNAVAILABLE)
    }
    val queue = ArrayDeque<Pair<File, String>>().apply { add(canonicalRoot to "") }
    val visited = hashSetOf(canonicalRoot.path)
    var partial = false
    while (queue.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val (directory, relative) = queue.removeFirst()
        builder.addFolder(relative, directory.toURI().toString())
        val children = runCatching { directory.listFiles() }.getOrNull()
        if (children == null) {
            if (relative.isEmpty()) return LocalFilesIndex(rootKey, FolderScanAccess.UNAVAILABLE)
            partial = true
            continue
        }
        for (child in children) {
            currentCoroutineContext().ensureActive()
            if (!validLocalFileName(child.name)) {
                partial = true
                continue
            }
            val canonical = runCatching { child.canonicalFile }.getOrNull()
            // 避免跟隨符號連結至其他位置、重覆掃描或無限循環。
            if (canonical == null || canonical != child.absoluteFile ||
                !canonical.path.startsWith(canonicalRoot.path + File.separator)) {
                partial = true
                continue
            }
            if (child.isDirectory) {
                val path = listOf(relative, child.name).filter(String::isNotEmpty).joinToString("/")
                if (!visited.add(canonical.path)) {
                    partial = true
                    continue
                }
                builder.addFolder(path)
                if (child.canRead()) queue.add(canonical to path) else partial = true
            } else if (child.isFile && visibleLocalFileName(child.name)) {
                if (child.canRead()) builder.addFile(relative, LocalFileEntry(canonical.path, child.name, canonical.toURI().toString(), child.length(), child.lastModified()))
                else partial = true
            }
        }
    }
    return builder.snapshot(if (partial) FolderScanAccess.PARTIAL else FolderScanAccess.COMPLETE)
}

