package com.local.multiplatformdownloader

import com.local.multiplatformdownloader.core.storage.*
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FolderTreeManagerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun emptyAndNonEmptyFolderOperationsPreserveTree() {
        val root = temp.newFolder("downloads")
        val source = File(root, "Author.v1").apply { mkdir() }
        val nested = File(source, "Nested").apply { mkdir() }
        File(nested, "photo.jpg").writeText("photo")
        File(source, "Empty").mkdir()
        File(source, ".nomedia").writeText("")
        val destination = File(root, "Destination").apply { mkdir() }
        val disk = DiskFolderGateway(root)
        val manager = FolderTreeManager(disk)
        val rootNode = disk.node(root)
        val targetNode = disk.node(destination)

        manager.rename(disk.node(source), rootNode, "Author.new")
        val renamed = File(root, "Author.new")
        assertFalse(source.exists())
        assertEquals("photo", File(renamed, "Nested/photo.jpg").readText())
        val copy = manager.copy(disk.node(renamed), rootNode, targetNode)
        assertEquals("Author.new", copy.name)
        assertTrue(File(destination, "Author.new/Empty").isDirectory)
        assertTrue(File(destination, "Author.new/.nomedia").isFile)
        assertEquals("photo", File(destination, "Author.new/Nested/photo.jpg").readText())
        val duplicate = manager.copy(disk.node(renamed), rootNode, targetNode)
        assertEquals("Author.new (1)", duplicate.name)
        assertTrue(renamed.exists())

        val another = File(root, "MoveTarget").apply { mkdir() }
        assertTrue(manager.move(disk.node(renamed), rootNode, disk.node(another)))
        assertFalse(renamed.exists())
        val moved = File(another, "Author.new")
        assertEquals("photo", File(moved, "Nested/photo.jpg").readText())
        manager.delete(disk.node(File(moved, "Empty")), disk.node(moved))
        assertFalse(File(moved, "Empty").exists())
        manager.delete(disk.node(moved), disk.node(another))
        assertFalse(moved.exists())
        assertEquals("photo", File(destination, "Author.new/Nested/photo.jpg").readText())
    }

    @Test fun preventsOwnDescendantsAndNameCollisions() {
        val root = temp.newFolder("downloads")
        val source = File(root, "A").apply { mkdir() }
        val nested = File(source, "B").apply { mkdir() }
        File(source, "image.jpg").writeText("data")
        File(root, "Other").mkdir()
        val disk = DiskFolderGateway(root)
        val manager = FolderTreeManager(disk)
        assertFalse(folderDestinationAllowed("A", "A/B", false))
        assertFalse(folderDestinationAllowed("A", "", true))
        assertTrue(folderDestinationAllowed("A", "AB", true))
        assertFalse(folderDestinationAllowed("", "Other", false))
        fails { manager.move(disk.node(source), disk.node(root), disk.node(nested)) }
        fails { manager.copy(disk.node(source), disk.node(root), disk.node(nested)) }
        fails { manager.rename(disk.node(source), disk.node(root), "Other") }
        fails { manager.rename(disk.node(source), disk.node(root), "../Escape") }
        assertEquals("data", File(source, "image.jpg").readText())
    }

    @Test fun unsupportedNativeMoveUsesVerifiedCopyAndKeepsCopyIfDeleteFails() {
        val root = temp.newFolder("downloads")
        val source = File(root, "Source").apply { mkdir() }
        File(source, "file.txt").writeText("verified")
        val destination = File(root, "Target").apply { mkdir() }
        val disk = DiskFolderGateway(root)
        val unavailableMove = object : FolderTreeGateway by disk {
            override fun move(node: FolderNode, parent: FolderNode, destination: FolderNode) = false
            override fun delete(node: FolderNode): Boolean = false
        }
        val manager = FolderTreeManager(unavailableMove)
        assertFalse(manager.move(disk.node(source), disk.node(root), disk.node(destination)))
        assertEquals("verified", File(source, "file.txt").readText())
        assertEquals("verified", File(destination, "Source/file.txt").readText())
    }

    @Test fun hiddenLinksAndIncompleteFilesPreventDestructiveOperation() {
        val root = temp.newFolder("downloads")
        val outside = temp.newFolder("outside")
        File(outside, "keep.jpg").writeText("keep")
        val source = File(root, "Source").apply { mkdir() }
        val pending = File(source, ".pending-123-photo.jpg").apply { writeText("pending") }
        val disk = DiskFolderGateway(root)
        val manager = FolderTreeManager(disk)
        fails { manager.delete(disk.node(source), disk.node(root)) }
        assertTrue(pending.exists())
        pending.delete()
        try { Files.createSymbolicLink(File(source, "Link").toPath(), outside.toPath()) }
        catch (error: Exception) { assumeNoException(error) }
        fails { manager.delete(disk.node(source), disk.node(root)) }
        assertEquals("keep", File(outside, "keep.jpg").readText())
        assertTrue(source.exists())
    }

    private fun fails(operation: () -> Unit) {
        var failed = false
        try { operation() } catch (_: Exception) { failed = true }
        assertTrue(failed)
    }
}
