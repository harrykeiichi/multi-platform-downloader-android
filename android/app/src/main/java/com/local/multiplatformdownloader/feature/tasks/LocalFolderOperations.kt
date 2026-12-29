package com.local.multiplatformdownloader.feature.tasks

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.local.multiplatformdownloader.core.download.mediaMimeType
import com.local.multiplatformdownloader.core.storage.*
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class LocalFolderSelection(
    val folder: LocalFolderFiles,
    val subtree: List<LocalFolderFiles>,
)

// SAF 係 Android 授權資料夾存取方式；所有操作沿用同一個已授權 tree。
private class SafFolderGateway(private val context: Context, private val root: Uri) : FolderTreeGateway {
    private val resolver = context.contentResolver
    private val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)

    private fun uri(id: String): Uri {
        check(localCanWrite(context, root.toString())) { "Write access is required." }
        val parsed = Uri.parse(id)
        check(parsed.authority == root.authority &&
            DocumentsContract.getTreeDocumentId(parsed) == DocumentsContract.getTreeDocumentId(root))
        return parsed
    }

    private fun read(cursor: android.database.Cursor): FolderNode {
        val id = cursor.getString(0) ?: error("Missing document identity.")
        val name = cursor.getString(1) ?: error("Missing document name.")
        val mime = cursor.getString(2) ?: error("Missing document type.")
        val directory = mime == Document.MIME_TYPE_DIR
        return FolderNode(DocumentsContract.buildDocumentUriUsingTree(root, id).toString(), name, directory,
            if (directory) 0 else cursor.getLong(3).coerceAtLeast(0),
            if (directory) 0 else cursor.getLong(4).coerceAtLeast(0),
            mime)
    }

    fun node(id: String): FolderNode =
        resolver.query(uri(id), columns, null, null, null)?.use { cursor ->
            check(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            check(cursor.moveToFirst()) { "Folder is no longer available." }
            read(cursor)
        } ?: error("Cannot read folder.")

    override fun children(parent: FolderNode): List<FolderNode> {
        check(parent.directory)
        val u = uri(parent.id)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(u, DocumentsContract.getDocumentId(u))
        return resolver.query(children, columns, null, null, null)?.use { cursor ->
            check(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) { "Folder listing is incomplete." }
            buildList { while (cursor.moveToNext()) add(read(cursor)) }
        } ?: error("Cannot read folder contents.")
    }

    override fun create(parent: FolderNode, name: String, directory: Boolean, mime: String): FolderNode {
        check(validLocalFileName(name))
        val previous = children(parent)
        check(previous.none { it.name.equals(name, true) }) { "Destination already exists." }
        val new = DocumentsContract.createDocument(resolver, uri(parent.id),
            if (directory) Document.MIME_TYPE_DIR else mediaMimeType(name, mime), name)
            ?: error("Could not create destination.")
        val id = DocumentsContract.buildDocumentUriUsingTree(root, DocumentsContract.getDocumentId(new)).toString()
        check(previous.none { it.id == id }) { "Storage provider returned an existing document." }
        // 確認供應商冇自動改名或錯誤返回其他文件。
        val created = children(parent).singleOrNull { it.id == id && it.name == name && it.directory == directory }
        if (created == null) {
            val actual = runCatching { children(parent).singleOrNull { it.id == id } }.getOrNull()
            if (actual != null && (!actual.directory || children(actual).isEmpty())) {
                runCatching { delete(actual) }
            }
            error("Storage provider changed the destination name. Refresh and try again.")
        }
        return created
    }

    override fun input(node: FolderNode): InputStream =
        resolver.openInputStream(uri(node.id)) ?: error("Cannot read file.")
    override fun output(node: FolderNode): OutputStream =
        resolver.openOutputStream(uri(node.id), "w") ?: error("Cannot write file.")

    override fun rename(node: FolderNode, parent: FolderNode, name: String) {
        val result = DocumentsContract.renameDocument(resolver, uri(node.id), name)
            ?: error("Storage provider could not rename the folder.")
        val id = DocumentsContract.buildDocumentUriUsingTree(root, DocumentsContract.getDocumentId(result)).toString()
        check(children(parent).any { it.id == id && it.name == name && it.directory }) {
            "Storage provider changed the folder name. Refresh to check."
        }
    }

    override fun move(node: FolderNode, parent: FolderNode, destination: FolderNode): Boolean {
        val result = try {
            DocumentsContract.moveDocument(resolver, uri(node.id), uri(parent.id), uri(destination.id))
        } catch (_: UnsupportedOperationException) {
            return false
        } ?: return false
        val id = DocumentsContract.buildDocumentUriUsingTree(root, DocumentsContract.getDocumentId(result)).toString()
        check(children(destination).any { it.id == id && it.name == node.name && it.directory }) {
            "Storage provider changed the destination. Refresh to check."
        }
        return true
    }

    override fun delete(node: FolderNode): Boolean {
        if (node.directory && children(node).isNotEmpty()) return false
        return DocumentsContract.deleteDocument(resolver, uri(node.id))
    }
}

internal class LocalFolderOperations(private val context: Context) {
    suspend fun editBatch(
        root: String?,
        selections: List<LocalFolderSelection>,
        action: LocalEdit,
        newName: String = "",
        destination: String = "",
    ): String = localStorageOperationMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                check(localCanWrite(context, root)) { "Write access is required." }
                val paths = selections.map { it.folder.relativePath }
                check(paths.isNotEmpty() && topLevelSelectedFolders(paths).size == paths.size) {
                    "Invalid or overlapping folder selection."
                }
                check(action != LocalEdit.RENAME || paths.size == 1) { "Select one item to rename." }
                val transferring = action == LocalEdit.COPY || action == LocalEdit.MOVE
                if (transferring) check(paths.all { folderDestinationAllowed(it, destination, action == LocalEdit.MOVE) }) {
                    "Choose a destination outside every selected folder."
                }
                val snapshot = LocalFilesScanner(context).scan(root)
                check(snapshot.rootKey == downloadFolderRootKey(root))

                // 由新掃描結果獲取準確地址，而唔係自行拼合 SAF 文件 ID。
                val gateway: FolderTreeGateway
                val resolve: (LocalFolderFiles) -> FolderNode
                if (root.isNullOrBlank()) {
                    val disk = DiskFolderGateway(StorageInspector.newDefaultTaskDirectory("")) { files ->
                        runCatching { MediaScannerConnection.scanFile(context, files.map { it.absolutePath }.toTypedArray(), null, null) }
                    }
                    gateway = disk
                    resolve = { folder -> disk.node(File(requireNotNull(Uri.parse(requireNotNull(folder.directoryUri)).path))) }
                } else {
                    val saf = SafFolderGateway(context, Uri.parse(root))
                    gateway = saf
                    resolve = { folder -> saf.node(requireNotNull(folder.directoryUri)) }
                }
                val manager = FolderTreeManager(gateway)
                val target = if (transferring) snapshot.folders.singleOrNull { it.relativePath == destination }
                    ?: error("Destination folder is unavailable.") else null
                var succeeded = 0
                var firstFailure: String? = null
                for (selection in selections) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    try {
                        val sourcePath = selection.folder.relativePath
                        val fresh = snapshot.folders.singleOrNull { it.relativePath == sourcePath }
                        check(fresh != null && fresh.directoryUri != null && fresh.directoryUri == selection.folder.directoryUri) {
                            "Folder has changed. Refresh and try again."
                        }
                        val subtree = snapshot.folders.filter { folderIsWithin(sourcePath, it.relativePath) }
                        check(subtree == selection.subtree) { "Folder contents changed. Refresh and select again." }
                        val parent = snapshot.folders.singleOrNull { it.relativePath == browserParent(sourcePath) }
                            ?: error("Parent folder is unavailable.")
                        val sourceNode = resolve(fresh)
                        val parentNode = resolve(parent)
                        when (action) {
                            LocalEdit.RENAME -> manager.rename(sourceNode, parentNode, newName)
                            LocalEdit.COPY -> manager.copy(sourceNode, parentNode, resolve(requireNotNull(target)))
                            LocalEdit.MOVE -> check(manager.move(sourceNode, parentNode, resolve(requireNotNull(target)))) {
                                "A verified copy was created, but some source files remain. Refresh to check."
                            }
                            LocalEdit.DELETE -> manager.delete(sourceNode, parentNode)
                        }
                        succeeded++
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        // 某個資料夾失敗仍保留已成功結果；唔會誤報批次全部成功。
                        if (firstFailure == null) firstFailure = error.message?.takeIf { it.isNotBlank() }
                            ?: "Check access and refresh."
                    }
                }
                "Folders: $succeeded succeeded, ${selections.size - succeeded} failed." +
                    (firstFailure?.let { " $it" } ?: "")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                "Folder operation stopped. ${error.message.orEmpty().ifBlank { "Check access and refresh." }}"
            }
        }
    }
}
