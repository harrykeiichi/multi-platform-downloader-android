package com.local.multiplatformdownloader.core.storage

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.ArrayDeque

// 用實際儲存位置識別每個項目，唔靠顯示名稱猜測檔案。
internal data class FolderNode(
    val id: String,
    val name: String,
    val directory: Boolean,
    val size: Long = 0,
    val modified: Long = 0,
    val mime: String = "",
)

internal interface FolderTreeGateway {
    fun children(parent: FolderNode): List<FolderNode>
    fun create(parent: FolderNode, name: String, directory: Boolean, mime: String): FolderNode
    fun input(node: FolderNode): InputStream
    fun output(node: FolderNode): OutputStream
    fun rename(node: FolderNode, parent: FolderNode, name: String)
    // false 只代表供應商唔支援原位搬移，而且未改動來源或目的地。
    fun move(node: FolderNode, parent: FolderNode, destination: FolderNode): Boolean
    fun delete(node: FolderNode): Boolean
}

internal data class FolderTreeEntry(val path: String, val node: FolderNode)
internal data class FolderTreeSnapshot(val entries: List<FolderTreeEntry>) {
    val source: FolderNode get() = entries.first().node
}

internal fun folderIsWithin(source: String, candidate: String): Boolean =
    candidate == source || candidate.startsWith("$source/")

internal fun folderDestinationAllowed(source: String, destination: String, moving: Boolean): Boolean =
    validDownloadFolderPath(source) &&
        (destination.isEmpty() || validDownloadFolderPath(destination)) &&
        !folderIsWithin(source, destination) &&
        !(moving && destination == browserParent(source))

// 資料夾名稱唔當成檔案副檔名處理。
internal fun uniqueFolderName(preferred: String, names: Collection<String>): String {
    fun exists(name: String) = names.any { it.equals(name, ignoreCase = true) }
    if (!exists(preferred)) return preferred
    var i = 1
    while (exists("$preferred ($i)")) i++
    return "$preferred ($i)"
}

internal class FolderTreeManager(private val gateway: FolderTreeGateway) {
    // 真實讀取每一層，包括空目錄同隱藏檔；未知/重複身份/未完成下載就停止。
    fun capture(source: FolderNode): FolderTreeSnapshot {
        check(source.directory) { "Source is not a folder." }
        val queue = ArrayDeque<FolderTreeEntry>().apply { add(FolderTreeEntry("", source)) }
        val result = mutableListOf<FolderTreeEntry>()
        val seen = hashSetOf<String>()
        while (queue.isNotEmpty()) {
            val entry = queue.removeFirst()
            check(seen.add(entry.node.id)) { "Folder contains a repeated or linked item." }
            result += entry
            if (!entry.node.directory) continue
            val children = gateway.children(entry.node).sortedBy { it.name }
            check(children.map { it.name }.distinct().size == children.size) { "Ambiguous folder contents." }
            for (child in children) {
                check(validLocalFileName(child.name)) { "Folder contains an unsupported name." }
                check(!child.name.startsWith(".pending-") && !child.name.startsWith(".trashed-")) {
                    "Folder contains an incomplete or trashed file."
                }
                val path = listOf(entry.path, child.name).filter(String::isNotEmpty).joinToString("/")
                check(path.count { it == '/' } < 128) { "Folder nesting is too deep." }
                queue.add(FolderTreeEntry(path, child))
            }
        }
        return FolderTreeSnapshot(result)
    }

    // 確認來源仍然係父目錄下面同一個項目；避免對已經搬走或被替換嘅目錄操作。
    fun checkSource(source: FolderNode, parent: FolderNode) {
        check(gateway.children(parent).singleOrNull { it.id == source.id && it.name == source.name && it.directory } != null) {
            "Folder has changed. Refresh and try again."
        }
    }

    fun rename(source: FolderNode, parent: FolderNode, name: String) {
        check(validNewDownloadFolderName(name) && name != source.name) { "Invalid folder name." }
        checkSource(source, parent)
        check(gateway.children(parent).none { it.id != source.id && it.name.equals(name, true) }) {
            "A file or folder with that name already exists."
        }
        capture(source)
        gateway.rename(source, parent, name)
    }

    fun copy(source: FolderNode, parent: FolderNode, destination: FolderNode): FolderNode {
        checkSource(source, parent)
        val snapshot = capture(source)
        check(snapshot.entries.none { it.node.id == destination.id }) { "Cannot copy a folder into itself." }
        val name = uniqueFolderName(source.name, gateway.children(destination).map { it.name })
        return copySnapshot(snapshot, destination, name)
    }

    fun move(source: FolderNode, parent: FolderNode, destination: FolderNode): Boolean {
        checkSource(source, parent)
        check(parent.id != destination.id) { "Choose a different destination." }
        val snapshot = capture(source)
        check(snapshot.entries.none { it.node.id == destination.id }) { "Cannot move a folder into itself." }
        check(gateway.children(destination).none { it.name.equals(source.name, true) }) { "Destination already contains that name." }
        // 優先原位搬移；供應商唔支援才完整複製及驗證，再刪除來源。
        if (gateway.move(source, parent, destination)) return true
        checkSource(source, parent)
        check(capture(source) == snapshot) { "Source changed during move." }
        check(gateway.children(destination).none { it.name.equals(source.name, true) }) { "Destination has changed." }
        copySnapshot(snapshot, destination, source.name)
        // 副本完整先清除來源；若刪到一半失敗，保留完整副本，絕不回滾副本。
        return try {
            deleteSnapshot(snapshot, parent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun delete(source: FolderNode, parent: FolderNode) {
        checkSource(source, parent)
        deleteSnapshot(capture(source), parent)
    }

    private fun copySnapshot(snapshot: FolderTreeSnapshot, destination: FolderNode, name: String): FolderNode {
        val created = mutableListOf<FolderNode>()
        val directories = mutableMapOf<String, FolderNode>()
        try {
            val root = gateway.create(destination, name, true, "")
            created += root
            directories[""] = root
            for (entry in snapshot.entries.drop(1)) {
                val parent = directories.getValue(browserParent(entry.path))
                val node = gateway.create(parent, entry.node.name, entry.node.directory, entry.node.mime)
                created += node
                if (entry.node.directory) directories[entry.path] = node
                else {
                    gateway.input(entry.node).use { from -> gateway.output(node).use { to -> from.copyTo(to) } }
                    check(digest(entry.node).contentEquals(digest(node))) { "File copy verification failed." }
                }
            }
            check(capture(snapshot.source) == snapshot) { "Source changed during copy." }
            return root
        } catch (error: Exception) {
            var clean = true
            // 只清除今次建立嘅項目；唔會遞迴刪除其他程式新加入嘅內容。
            created.asReversed().forEach { node ->
                val deleted = runCatching {
                    (!node.directory || gateway.children(node).isEmpty()) && gateway.delete(node)
                }.getOrDefault(false)
                if (!deleted) clean = false
            }
            if (!clean) throw IllegalStateException("Copy failed; some destination items may remain. Source was kept.", error)
            throw error
        }
    }

    private fun deleteSnapshot(snapshot: FolderTreeSnapshot, parent: FolderNode) {
        checkSource(snapshot.source, parent)
        check(capture(snapshot.source) == snapshot) { "Folder contents changed. Refresh and try again." }
        val directories = snapshot.entries.filter { it.node.directory }.associate { it.path to it.node }
        // 先刪檔案、後刪空資料夾；如突然出現新檔案，保留其所在資料夾。
        for (entry in snapshot.entries.asReversed()) {
            val node = entry.node
            val currentParent = if (entry.path.isEmpty()) parent else directories.getValue(browserParent(entry.path))
            val current = gateway.children(currentParent).singleOrNull { it.id == node.id && it.name == node.name && it.directory == node.directory }
                ?: error("Folder contents changed; some items may already have been removed.")
            val unchanged = if (node.directory) gateway.children(current).isEmpty() else current == node
            check(unchanged && gateway.delete(current)) { "Delete stopped; some items may already have been removed." }
        }
    }

    private fun digest(node: FolderNode): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256")
        gateway.input(node).use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        return hash.digest()
    }
}

// 真實檔案系統實作可以喺電腦上單元測試，亦會喺 Android 完整檔案權限模式使用。
internal class DiskFolderGateway(
    root: File,
    private val mediaChanged: (List<File>) -> Unit = {},
) : FolderTreeGateway {
    private val root = root.canonicalFile

    fun node(file: File, allowRoot: Boolean = true): FolderNode {
        val raw = file.absoluteFile
        val canonical = raw.canonicalFile
        check(raw == canonical && ((allowRoot && canonical == root) ||
            canonical.path.startsWith(root.path + File.separator))) { "Item is outside the download root or is a link." }
        check(canonical.isDirectory || canonical.isFile) { "Item is unavailable." }
        return FolderNode(canonical.path, canonical.name, canonical.isDirectory,
            if (canonical.isDirectory) 0 else canonical.length(),
            if (canonical.isDirectory) 0 else canonical.lastModified())
    }

    private fun file(node: FolderNode, allowRoot: Boolean = true): File = File(this.node(File(node.id), allowRoot).id)
    override fun children(parent: FolderNode): List<FolderNode> =
        (file(parent).listFiles() ?: error("Cannot read folder contents.")).map { node(it, false) }

    override fun create(parent: FolderNode, name: String, directory: Boolean, mime: String): FolderNode {
        check(validLocalFileName(name))
        val target = File(file(parent), name)
        check(if (directory) target.mkdir() else target.createNewFile()) { "Destination already exists." }
        return node(target, false)
    }
    override fun input(node: FolderNode): InputStream = file(node, false).inputStream()
    override fun output(node: FolderNode): OutputStream {
        val target = file(node, false)
        return object : java.io.FilterOutputStream(target.outputStream()) {
            // 批量寫入，唔逐 byte 慢慢複製大型影片。
            override fun write(bytes: ByteArray, offset: Int, length: Int) = out.write(bytes, offset, length)
            override fun close() { super.close(); mediaChanged(listOf(target)) }
        }
    }
    override fun rename(node: FolderNode, parent: FolderNode, name: String) {
        val source = file(node, false)
        val target = File(file(parent), name)
        val oldFiles = FolderTreeManager(this).capture(this.node(source, false)).entries.filter { !it.node.directory }.map { it.path }
        Files.move(source.toPath(), target.toPath())
        mediaChanged(oldFiles.flatMap { listOf(File(source, it), File(target, it)) })
    }
    override fun move(node: FolderNode, parent: FolderNode, destination: FolderNode): Boolean {
        rename(node, destination, node.name)
        return true
    }
    override fun delete(node: FolderNode): Boolean {
        val target = file(node, false)
        if (node.directory && (target.list()?.isNotEmpty() != false)) return false
        return target.delete().also { if (it && !node.directory) mediaChanged(listOf(target)) }
    }
}
