package com.local.multiplatformdownloader.core.storage

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.local.multiplatformdownloader.core.compat.ProductIdentity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.ArrayDeque
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Singleton
internal class DownloadFolderScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val inspector: StorageInspector,
) {
    // 每次手動選擇目的地時讀取真實資料夾，唔依賴下載任務紀錄。
    suspend fun scan(customTreeUri: String?): DownloadFolderScan = withContext(Dispatchers.IO) {
        val rootKey = downloadFolderRootKey(customTreeUri)
        if (!customTreeUri.isNullOrBlank()) {
            scanTree(customTreeUri, rootKey)
        } else if (StorageInspector.hasAllFilesAccess()) {
            scanDefault(rootKey)
        } else {
            // 冇所有檔案權限，只能讀到系統已索引而且 App 有權讀取嘅路徑；
            // 唔假裝空資料夾同外部手動搬入嘅檔案已經全部掃描。
            scanIndexedDefault(rootKey)
        }
    }

    private suspend fun scanDefault(rootKey: String): DownloadFolderScan {
        val root = StorageInspector.newDefaultTaskDirectory("")
        if (!root.exists()) return DownloadFolderScan(rootKey)
        if (!root.isDirectory || !root.canRead()) return DownloadFolderScan(rootKey, access = FolderScanAccess.UNAVAILABLE)
        val canonicalRoot = runCatching { root.canonicalFile.path }.getOrNull()
            ?: return DownloadFolderScan(rootKey, access = FolderScanAccess.UNAVAILABLE)
        val queue = ArrayDeque<Pair<File, String>>().apply { add(root to "") }
        val visited = hashSetOf(canonicalRoot)
        val folders = mutableListOf<DownloadFolderEntry>()
        var partial = false
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (dir, relative) = queue.removeFirst()
            val children = runCatching { dir.listFiles() }.getOrNull()
            if (children == null) {
                partial = true
                continue
            }
            for (child in children) {
                if (!child.isDirectory) continue
                val path = listOf(relative, child.name).filter(String::isNotBlank).joinToString("/")
                if (!validDownloadFolderPath(path)) continue
                val canonical = runCatching { child.canonicalFile.path }.getOrNull() ?: continue
                // 防止透過符號連結掃描其他位置，或者無限循環。
                if (!canonical.startsWith(canonicalRoot + File.separator) || !visited.add(canonical)) continue
                folders += DownloadFolderEntry(path, writable = child.canWrite())
                if (child.canRead()) queue.add(child to path) else partial = true
            }
        }
        return DownloadFolderScan(rootKey, orderedDownloadFolders(folders), if (partial) FolderScanAccess.PARTIAL else FolderScanAccess.COMPLETE)
    }

    private suspend fun scanTree(treeUri: String, rootKey: String): DownloadFolderScan {
        if (!inspector.isTreeAvailable(treeUri)) return DownloadFolderScan(rootKey, access = FolderScanAccess.UNAVAILABLE)
        val root = DocumentFile.fromTreeUri(context, Uri.parse(treeUri))
            ?: return DownloadFolderScan(rootKey, access = FolderScanAccess.UNAVAILABLE)
        val queue = ArrayDeque<Pair<DocumentFile, String>>().apply { add(root to "") }
        val visited = hashSetOf(root.uri.toString())
        val folders = mutableListOf<DownloadFolderEntry>()
        var partial = false
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (dir, relative) = queue.removeFirst()
            val children = runCatching { dir.listFiles() }.getOrNull()
            if (children == null) {
                partial = true
                continue
            }
            for (child in children) {
                if (!child.isDirectory) continue
                val name = child.name ?: continue
                val path = listOf(relative, name).filter(String::isNotBlank).joinToString("/")
                if (!validDownloadFolderPath(path) || !visited.add(child.uri.toString())) continue
                folders += DownloadFolderEntry(path, writable = child.canWrite())
                if (child.canRead()) queue.add(child to path) else partial = true
            }
        }
        return DownloadFolderScan(rootKey, orderedDownloadFolders(folders), if (partial) FolderScanAccess.PARTIAL else FolderScanAccess.COMPLETE)
    }

    private suspend fun scanIndexedDefault(rootKey: String): DownloadFolderScan {
        val base = "${Environment.DIRECTORY_DOWNLOADS}/${ProductIdentity.DEFAULT_DOWNLOAD_DIRECTORY}/"
        val contextScope = currentCoroutineContext()
        val paths = mutableSetOf<String>()
        try {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads.RELATIVE_PATH),
                "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?",
                arrayOf("$base%"),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    contextScope.ensureActive()
                    val path = cursor.getString(0).orEmpty()
                    if (!path.startsWith(base)) continue
                    paths.addAll(folderAncestors(path.removePrefix(base).trimEnd('/')))
                }
            } ?: return DownloadFolderScan(rootKey, access = FolderScanAccess.UNAVAILABLE)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return DownloadFolderScan(rootKey, access = FolderScanAccess.UNAVAILABLE)
        }
        return DownloadFolderScan(rootKey, orderedDownloadFolders(paths.map { DownloadFolderEntry(it) }), FolderScanAccess.PARTIAL)
    }
}
