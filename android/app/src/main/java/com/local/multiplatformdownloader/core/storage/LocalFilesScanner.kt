package com.local.multiplatformdownloader.core.storage

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.BaseColumns
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.local.multiplatformdownloader.core.compat.ProductIdentity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.ArrayDeque
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Singleton
internal class LocalFilesScanner @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun scan(customTreeUri: String?): LocalFilesIndex = withContext(Dispatchers.IO) {
        val rootKey = downloadFolderRootKey(customTreeUri)
        try {
            when {
                !customTreeUri.isNullOrBlank() -> scanTree(customTreeUri, rootKey)
                StorageInspector.hasAllFilesAccess() ->
                    scanLocalDirectory(StorageInspector.newDefaultTaskDirectory(""), rootKey)
                else -> scanIndexedDefault(rootKey)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            LocalFilesIndex(rootKey, FolderScanAccess.UNAVAILABLE)
        }
    }

    private data class TreeChild(val uri: Uri, val name: String, val directory: Boolean, val size: Long, val modified: Long)
    private data class TreeChildren(val children: List<TreeChild>, val partial: Boolean)

    // 直接查詢 SAF 子項目，分辨讀取失敗、供應商仍讀取緊同真正空目錄。
    private suspend fun treeChildren(directory: Uri): TreeChildren? {
        val scope = currentCoroutineContext()
        return try {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                directory, DocumentsContract.getDocumentId(directory),
            )
            context.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                ),
                null, null, null,
            )?.use { cursor ->
                val children = mutableListOf<TreeChild>()
                var partial = cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING)
                while (cursor.moveToNext()) {
                    scope.ensureActive()
                    val id = cursor.getString(0)
                    val name = cursor.getString(1)
                    if (id.isNullOrBlank() || name.isNullOrBlank() || !validLocalFileName(name)) {
                        partial = true
                        continue
                    }
                    children += TreeChild(
                        DocumentsContract.buildDocumentUriUsingTree(directory, id),
                        name,
                        cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                        cursor.getLong(3).coerceAtLeast(0L), cursor.getLong(4).coerceAtLeast(0L),
                    )
                }
                TreeChildren(children, partial)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun scanTree(treeUri: String, rootKey: String): LocalFilesIndex {
        val tree = Uri.parse(treeUri)
        // Local Files 只讀取；有持久讀取授權即可，唔需要額外寫入授權。
        if (context.contentResolver.persistedUriPermissions.none { it.uri == tree && it.isReadPermission }) {
            return LocalFilesIndex(rootKey, FolderScanAccess.UNAVAILABLE)
        }
        val root = DocumentFile.fromTreeUri(context, tree)?.uri
            ?: return LocalFilesIndex(rootKey, FolderScanAccess.UNAVAILABLE)
        val builder = LocalFilesIndexBuilder(rootKey)
        val queue = ArrayDeque<Pair<Uri, String>>().apply { add(root to "") }
        val visited = hashSetOf(root.toString())
        var partial = false
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (directory, relative) = queue.removeFirst()
            val listing = treeChildren(directory)
            if (listing == null) {
                if (relative.isEmpty()) return LocalFilesIndex(rootKey, FolderScanAccess.UNAVAILABLE)
                partial = true
                continue
            }
            builder.addFolder(relative, directory.toString())
            partial = partial || listing.partial
            val folderNames = listing.children.filter { it.directory }.groupingBy { it.name }.eachCount()
            for (child in listing.children) {
                if (child.directory) {
                    // SAF 供應商可能有同名目錄，唔將模糊嘅路徑合併成一個資料夾。
                    if (folderNames[child.name] != 1 || !visited.add(child.uri.toString())) {
                        partial = true
                        continue
                    }
                    val path = listOf(relative, child.name).filter(String::isNotEmpty).joinToString("/")
                    builder.addFolder(path)
                    queue.add(child.uri to path)
                } else if (visibleLocalFileName(child.name)) {
                    builder.addFile(relative, LocalFileEntry(child.uri.toString(), child.name, child.uri.toString(), child.size, child.modified))
                }
            }
        }
        return builder.snapshot(if (partial) FolderScanAccess.PARTIAL else FolderScanAccess.COMPLETE)
    }

    // 冇所有檔案權限時，只顯示系統授權而且仍然可讀嘅已索引檔案。
    // 每次重新查詢，唔依賴舊任務；對未索引、空目錄同 PC 新搬入內容只能報告部分存取。
    private suspend fun scanIndexedDefault(rootKey: String): LocalFilesIndex {
        val base = "${Environment.DIRECTORY_DOWNLOADS}/${ProductIdentity.DEFAULT_DOWNLOAD_DIRECTORY}/"
        val builder = LocalFilesIndexBuilder(rootKey)
        val scope = currentCoroutineContext()
        val columns = arrayOf(
            BaseColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
        val selection = buildString {
            append("${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING}=0")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) append(" AND ${MediaStore.MediaColumns.IS_TRASHED}=0")
        }
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val collections = listOf(
            MediaStore.Downloads.getContentUri(volume),
            MediaStore.Files.getContentUri(volume),
            MediaStore.Images.Media.getContentUri(volume),
            MediaStore.Video.Media.getContentUri(volume),
            MediaStore.Audio.Media.getContentUri(volume),
        )
        var readableCollections = 0
        for (collection in collections) {
            scope.ensureActive()
            try {
                val read = context.contentResolver.query(collection, columns, selection, arrayOf("$base%"), null)
                    ?.use { cursor ->
                        while (cursor.moveToNext()) {
                            scope.ensureActive()
                            val name = cursor.getString(1) ?: continue
                            val folder = indexedLocalDirectory(base, cursor.getString(2).orEmpty()) ?: continue
                            if (!visibleLocalFileName(name)) continue
                            val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                            // 舊索引可能仲有已搬走或刪除嘅檔案，確認仍有讀取權先計入。
                            val readable = runCatching {
                                context.contentResolver.openFileDescriptor(uri, "r")?.use { true } == true
                            }.getOrDefault(false)
                            if (!readable) continue
                            // 同一檔案可能同時存在於 Downloads 同 Images/Videos 索引，以完整路徑去重。
                            val id = listOf(folder, name).filter(String::isNotEmpty).joinToString("/")
                            builder.addFile(folder, LocalFileEntry(id, name, uri.toString(), cursor.getLong(3).coerceAtLeast(0L), cursor.getLong(4).coerceAtLeast(0L) * 1000))
                        }
                        true
                    } ?: false
                if (read) readableCollections++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 某個 collection 冇權限，繼續讀取其他可用嘅 collection。
            }
        }
        return builder.snapshot(if (readableCollections == 0) FolderScanAccess.UNAVAILABLE else FolderScanAccess.PARTIAL)
    }
}

