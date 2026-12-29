package com.local.multiplatformdownloader.feature.tasks

import android.content.Context
import android.net.Uri
import android.media.MediaScannerConnection
import android.provider.DocumentsContract
import com.local.multiplatformdownloader.core.download.mediaMimeType
import com.local.multiplatformdownloader.core.model.TaskOutput
import com.local.multiplatformdownloader.core.storage.*
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class LocalEdit { RENAME, COPY, MOVE, DELETE }

// 檔案同資料夾操作共用一把鎖，防止兩邊同時搬移同一項目。
internal val localStorageOperationMutex = Mutex()

internal fun LocalFileEntry.asManagedItem(): ManagedFileItem? {
    val uri = sourceUri?.let(Uri::parse) ?: return null
    if (uri.scheme != "file" && uri.scheme != "content") return null
    return ManagedFileItem(TaskOutput(uri.toString(), name, mediaMimeType(name, ""), sizeBytes), uri, true)
}

internal fun localCanWrite(context: Context, customTreeUri: String?): Boolean =
    if (customTreeUri.isNullOrBlank()) StorageInspector.hasAllFilesAccess()
    else context.contentResolver.persistedUriPermissions.any {
        it.uri.toString() == customTreeUri && it.isReadPermission && it.isWritePermission
    }

// 本地管理不建立 Task ID 或改寫下載歷史。每次操作前重新核對根目錄及檔案身份。
internal class LocalFileOperations(private val context: Context) {
    private val resolver = context.contentResolver
    private val originalGateway = AndroidManagedFileGateway(context)

    suspend fun edit(
        root: String?,
        currentPath: String,
        selected: List<LocalFileEntry>,
        action: LocalEdit,
        newBase: String = "",
        destination: String = "",
    ): String = localStorageOperationMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!localCanWrite(context, root)) return@withContext "Write access is required."
            if (selected.isEmpty()) return@withContext "No files selected."
            val snapshot = LocalFilesScanner(context).scan(root)
            val sourceFolder = snapshot.folders.singleOrNull { it.relativePath == currentPath }
                ?: return@withContext "Source folder is no longer available."
            if (snapshot.rootKey != downloadFolderRootKey(root)) return@withContext "Download root changed."
            val destinationFolder = snapshot.folders.singleOrNull { it.relativePath == destination }
            if (action in setOf(LocalEdit.COPY, LocalEdit.MOVE) && destinationFolder?.directoryUri == null) {
                return@withContext "Destination folder is no longer available."
            }
            if (action == LocalEdit.MOVE && currentPath == destination) return@withContext "Choose a different folder."
            var succeeded = 0
            var rollbackFailures = 0
            for (old in selected.distinctBy { it.id }) {
                // 唔以檔名猜測身份；選取後若檔案有改動，要求重新選取。
                val fresh = sourceFolder.files.singleOrNull { it == old } ?: continue
                val item = fresh.asManagedItem() ?: continue
                val source = item.output
                try {
                    validateSource(root, item.uri, fresh)
                    when (action) {
                        LocalEdit.RENAME -> {
                            val name = renamedDisplayName(fresh.name, newBase)
                                ?.takeIf { validLocalFileName(it) && it != fresh.name }
                                ?: error("Invalid name")
                            val parent = sourceFolder.directoryUri?.let(Uri::parse) ?: error("Missing parent")
                            check(name !in names(parent, root)) { "Name already exists" }
                            if (item.uri.scheme == "file") {
                                val renamed = originalGateway.rename(source, name)
                                updateMediaIndex(item.uri, Uri.parse(renamed.uri))
                            }
                            else {
                                checkedDocument(item.uri, root)
                                check(DocumentsContract.renameDocument(resolver, item.uri, name) != null)
                            }
                            succeeded++
                        }
                        LocalEdit.DELETE -> {
                            if (strictDelete(item.uri, root)) succeeded++
                        }
                        LocalEdit.COPY, LocalEdit.MOVE -> {
                            val target = Uri.parse(requireNotNull(destinationFolder?.directoryUri))
                            // 重用原有先複製、後刪除、刪除失敗回滾嘅搬移規則。
                            val gateway = object : ManagedFileGateway by originalGateway {
                                override fun copy(output: TaskOutput, destinationTree: String): TaskOutput =
                                    verifiedCopy(root, output, target, action == LocalEdit.MOVE)
                                override fun delete(output: TaskOutput): Boolean {
                                    // 刪除來源前再驗證一次，如果來源喺複製期間有改動就回滾。
                                    if (output.uri == source.uri) {
                                        try { validateSource(root, item.uri, fresh) } catch (_: Exception) { return false }
                                    }
                                    return strictDelete(Uri.parse(output.uri), root)
                                }
                            }
                            val result = executeManagedTransfer(gateway, source, target.toString(),
                                if (action == LocalEdit.COPY) ManagedTransferMode.COPY else ManagedTransferMode.MOVE)
                            if (result.success) succeeded++
                            if (result.rollbackFailed || result.error.contains("incomplete destination")) rollbackFailures++
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // 部分失敗唔會當成功；繼續處理其餘已選檔案。
                }
            }
            val failed = selected.distinctBy { it.id }.size - succeeded
            val label = when (action) {
                LocalEdit.RENAME -> "Rename"
                LocalEdit.DELETE -> "Delete"
                LocalEdit.COPY -> "Copy"
                LocalEdit.MOVE -> "Move"
            }
            "$label: $succeeded succeeded, $failed failed." +
                (if (rollbackFailures > 0) " $rollbackFailures destination copies may remain." else "") +
                (if (failed > 0) " Check access, file changes and available space." else "")
        }
    }

    // 每次實體操作再次檢查 canonical path（真正路徑），避免符號連結跳出根目錄。
    private fun checkedFile(uri: Uri, customRoot: String?, allowRoot: Boolean = false): File {
        check(customRoot.isNullOrBlank() && StorageInspector.hasAllFilesAccess())
        val root = StorageInspector.newDefaultTaskDirectory("").canonicalFile
        val raw = File(requireNotNull(uri.path)).absoluteFile
        val canonical = raw.canonicalFile
        check(raw == canonical && (canonical.path.startsWith(root.path + File.separator) ||
            (allowRoot && canonical == root))) { "Outside download root" }
        return canonical
    }

    private fun checkedDocument(uri: Uri, customRoot: String?) {
        check(!customRoot.isNullOrBlank() && localCanWrite(context, customRoot))
        val root = Uri.parse(customRoot)
        check(uri.authority == root.authority &&
            DocumentsContract.getTreeDocumentId(uri) == DocumentsContract.getTreeDocumentId(root))
    }

    private fun validateSource(root: String?, uri: Uri, entry: LocalFileEntry) {
        if (uri.scheme == "file") {
            val file = checkedFile(uri, root)
            check(file.isFile && file.canRead() && file.name == entry.name &&
                file.length() == entry.sizeBytes && file.lastModified() == entry.modifiedMillis)
        } else {
            checkedDocument(uri, root)
            check(originalGateway.describe(requireNotNull(entry.asManagedItem()).output).available)
        }
    }

    private fun names(uri: Uri, root: String?): Set<String> {
        if (uri.scheme == "file") {
            val folder = checkedFile(uri, root, allowRoot = true)
            check(folder.isDirectory && folder.canWrite())
            return folder.list()?.toSet() ?: error("Cannot read destination")
        }
        checkedDocument(uri, root)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
        return resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                check(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
                buildSet { while (cursor.moveToNext()) add(cursor.getString(0) ?: error("Unknown name")) }
            } ?: error("Cannot read destination")
    }

    private fun strictDelete(uri: Uri, root: String?): Boolean = runCatching {
        if (uri.scheme == "file") {
            val file = checkedFile(uri, root)
            (file.isFile && file.delete()).also { if (it) updateMediaIndex(uri) }
        } else {
            checkedDocument(uri, root)
            DocumentsContract.deleteDocument(resolver, uri)
        }
    }.getOrDefault(false)

    private fun input(uri: Uri, root: String?): InputStream =
        if (uri.scheme == "file") checkedFile(uri, root).inputStream()
        else {
            checkedDocument(uri, root)
            resolver.openInputStream(uri) ?: throw IOException("Cannot read file")
        }

    private fun digest(uri: Uri, root: String?): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256")
        input(uri, root).use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                hash.update(buffer, 0, read)
            }
        }
        return hash.digest()
    }

    private fun verifiedCopy(root: String?, source: TaskOutput, directory: Uri, moving: Boolean): TaskOutput {
        val sourceUri = Uri.parse(source.uri)
        val existingNames = names(directory, root)
        val name = uniqueDisplayName(source.displayName) { candidate ->
            existingNames.any { it.equals(candidate, ignoreCase = true) }
        }
        val mime = mediaMimeType(name, source.mimeType)
        val target = if (directory.scheme == "file") {
            val folder = checkedFile(directory, root, allowRoot = true)
            val file = File(folder, name)
            // 原子建立新檔；絕不覆寫既有檔案。
            check(file.createNewFile()) { "Destination already exists" }
            Uri.fromFile(file)
        } else {
            checkedDocument(directory, root)
            DocumentsContract.createDocument(resolver, directory, mime, name)
                ?: error("Cannot create destination")
        }
        try {
            val transferred = if (target.scheme == "file") {
                input(sourceUri, root).use { from ->
                    checkedFile(target, root).outputStream().use { to -> from.copyTo(to) }
                }
            } else {
                checkedDocument(target, root)
                input(sourceUri, root).use { from ->
                    val to = resolver.openOutputStream(target, "w") ?: error("Cannot open destination")
                    to.use { from.copyTo(it) }
                }
            }
            // 已知原始大小時，確保完整複製；檔案下載緊或外部改動會停低。
            check(source.sizeBytes == 0L || transferred == source.sizeBytes) { "Source size changed" }
            // 搬移前必須再讀取副本核對完整內容，確認冇損壞先容許刪除來源。
            if (moving) check(digest(sourceUri, root).contentEquals(digest(target, root))) { "Copy verification failed" }
            if (target.scheme == "file") updateMediaIndex(target)
            return TaskOutput(target.toString(), name, mime, source.sizeBytes)
        } catch (error: Exception) {
            if (!strictDelete(target, root)) throw IOException("Copy failed; incomplete destination may remain", error)
            throw error
        }
    }

    private fun updateMediaIndex(vararg uris: Uri) {
        // 只通知 Android 媒體索引，唔會寫入 Download History。
        runCatching {
            val paths = uris.mapNotNull { it.path }.toTypedArray()
            if (paths.isNotEmpty()) MediaScannerConnection.scanFile(context, paths, null, null)
        }
    }

}

