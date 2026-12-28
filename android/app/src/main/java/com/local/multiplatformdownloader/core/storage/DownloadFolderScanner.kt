package com.local.multiplatformdownloader.core.storage

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.DocumentsContract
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

    // 確認下載前再檢查實際資料夾；只喺用戶明確要求時建立新目錄。
    suspend fun prepareManualFolder(customTreeUri: String?, selection: OtherFolderSelection): String =
        withContext(Dispatchers.IO) {
            val rootKey = downloadFolderRootKey(customTreeUri)
            require(validOtherFolderSelection(selection, rootKey)) { "Folder selection is no longer valid" }
            val path = selection.relativePath
            if (!customTreeUri.isNullOrBlank()) {
                check(inspector.isTreeAvailable(customTreeUri)) { "Download folder permission is unavailable" }
                val root = DocumentFile.fromTreeUri(context, Uri.parse(customTreeUri))
                    ?: error("Download folder is unavailable")
                if (selection.createNew) {
                    val children = treeChildren(root.uri) ?: error("Could not read the download root")
                    check(children.none { it.name.equals(path, ignoreCase = true) }) {
                        "A folder or file with this name already exists"
                    }
                    val created = DocumentsContract.createDocument(
                        context.contentResolver, root.uri, DocumentsContract.Document.MIME_TYPE_DIR, path,
                    ) ?: error("Could not create the folder")
                    check(treeChildren(root.uri)?.singleOrNull {
                        DocumentsContract.getDocumentId(it.uri) == DocumentsContract.getDocumentId(created) &&
                            it.name == path && it.directory && it.writable
                    } != null) { "The storage provider could not create the exact folder" }
                } else {
                    var directory = root.uri
                    var target: TreeChild? = null
                    for (segment in path.split('/')) {
                        // 精確比對每一層，唔會自動揀同名或大小寫不同嘅資料夾。
                        val matches = treeChildren(directory)?.filter { it.name == segment }
                            ?: error("Selected folder cannot be read")
                        val child = matches.singleOrNull()?.takeIf { it.directory }
                            ?: error("Selected folder no longer exists or is ambiguous")
                        target = child
                        directory = child.uri
                    }
                    check(target?.writable == true) { "Selected folder is not writable" }
                }
            } else if (StorageInspector.hasAllFilesAccess()) {
                val root = StorageInspector.newDefaultTaskDirectory("").canonicalFile
                val target = File(root, path)
                val canonical = target.canonicalFile
                check(canonical.path == target.absolutePath && canonical.path.startsWith(root.path + File.separator)) {
                    "Selected folder is outside the download root"
                }
                if (selection.createNew) {
                    check(root.isDirectory || root.mkdirs() || root.isDirectory) { "Could not create the download root" }
                    check(root.list()?.none { it.equals(path, ignoreCase = true) } == true) {
                        "A folder or file with this name already exists, or the root cannot be read"
                    }
                    check(target.mkdir()) { "Could not create the folder" }
                }
                check(target.isDirectory && target.canWrite()) { "Selected folder is missing or not writable" }
            } else {
                // 冇完整權限時只能透過 MediaStore 確認已索引目錄；唔可以聲稱已建立空目錄。
                check(!selection.createNew) { "Grant all files access or choose a folder to create a new directory" }
                val scan = scanIndexedDefault(rootKey)
                check(scan.access != FolderScanAccess.UNAVAILABLE &&
                    scan.folders.any { it.relativePath == path && it.writable }) {
                    "Selected folder is no longer available through MediaStore"
                }
            }
            path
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

    private data class TreeChild(
        val uri: Uri,
        val name: String,
        val directory: Boolean,
        val writable: Boolean,
    )

    // DocumentFile.listFiles 遇到供應商讀取錯誤可能回傳空陣列，容易誤當資料夾係空嘅。
    // 直接查詢 SAF 子項目，分辨真正空目錄及讀取失敗。
    private fun treeChildren(directory: Uri): List<TreeChild>? = try {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            directory, DocumentsContract.getDocumentId(directory),
        )
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_FLAGS,
            ),
            null, null, null,
        )?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: error("Missing document ID")
                    val name = cursor.getString(1) ?: error("Missing document name")
                    val directoryType = cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                    val flags = cursor.getInt(3)
                    add(TreeChild(
                        DocumentsContract.buildDocumentUriUsingTree(directory, id),
                        name,
                        directoryType,
                        directoryType && (flags and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0,
                    ))
                }
            }
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun scanTree(treeUri: String, rootKey: String): DownloadFolderScan {
        if (!inspector.isTreeAvailable(treeUri)) return DownloadFolderScan(rootKey, access = FolderScanAccess.UNAVAILABLE)
        val root = DocumentFile.fromTreeUri(context, Uri.parse(treeUri))
            ?: return DownloadFolderScan(rootKey, access = FolderScanAccess.UNAVAILABLE)
        val queue = ArrayDeque<Pair<Uri, String>>().apply { add(root.uri to "") }
        val visited = hashSetOf(root.uri.toString())
        val folders = mutableListOf<DownloadFolderEntry>()
        var partial = false
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (dir, relative) = queue.removeFirst()
            val children = treeChildren(dir)
            if (children == null) {
                if (relative.isEmpty()) return DownloadFolderScan(rootKey, access = FolderScanAccess.UNAVAILABLE)
                partial = true
                continue
            }
            val nameCounts = children.groupingBy { it.name }.eachCount()
            for (child in children) {
                if (!child.directory) continue
                val path = listOf(relative, child.name).filter(String::isNotBlank).joinToString("/")
                if (!validDownloadFolderPath(path) || !visited.add(child.uri.toString())) continue
                // 供應商有同名目錄時唔提供模糊路徑供選擇。
                if (nameCounts[child.name] != 1) {
                    partial = true
                    continue
                }
                folders += DownloadFolderEntry(path, writable = child.writable)
                queue.add(child.uri to path)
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
