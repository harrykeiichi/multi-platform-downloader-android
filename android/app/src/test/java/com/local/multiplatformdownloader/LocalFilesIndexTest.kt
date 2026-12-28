package com.local.multiplatformdownloader

import com.local.multiplatformdownloader.core.storage.FolderScanAccess
import com.local.multiplatformdownloader.core.storage.LocalFileEntry
import com.local.multiplatformdownloader.core.storage.LocalFilesIndexBuilder
import com.local.multiplatformdownloader.core.storage.indexedLocalDirectory
import com.local.multiplatformdownloader.core.storage.scanLocalDirectory
import com.local.multiplatformdownloader.core.storage.visibleLocalFileName
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalFilesIndexTest {
    @get:Rule val temp = TemporaryFolder()
    private val rootKey = "default:MultiPlatformDownloaderCustom"

    @Test
    fun physicalRefreshReflectsCopyMoveDeleteAndEmptyFolders() = runBlocking {
        val root = temp.newFolder("downloads")
        val old = File(root, "作者/Anna").apply { mkdirs() }
        val empty = File(root, "Empty").apply { mkdirs() }
        val original = File(old, "original.jpg").apply { writeText("original file") }
        File(root, "root.mp4").writeText("root file")
        val first = scanLocalDirectory(root, rootKey)
        assertEquals(FolderScanAccess.COMPLETE, first.access)
        assertEquals(2, first.fileCount)
        assertEquals(old.toURI().toString(), first.folders.first { it.relativePath == "作者/Anna" }.directoryUri)
        val entry = first.folders.first { it.relativePath == "作者/Anna" }.files.single()
        assertEquals(original.toURI().toString(), entry.sourceUri)
        assertEquals(original.length(), entry.sizeBytes)
        assertEquals(setOf("", "Empty", "作者", "作者/Anna"), first.folders.map { it.relativePath }.toSet())
        assertTrue(first.folders.first { it.relativePath == "Empty" }.files.isEmpty())

        // 模擬用戶喺 PC/File Manager 搬入、搬走及刪除內容，全部唔需要 App 下載紀錄。
        val next = File(root, "Collection/2026").apply { mkdirs() }
        val moved = File(next, "moved.jpg")
        assertTrue(original.renameTo(moved))
        File(next, "from PC.png").writeText("copied file")
        assertTrue(File(root, "root.mp4").delete())
        assertTrue(empty.delete())
        val second = scanLocalDirectory(root, rootKey)
        assertEquals(FolderScanAccess.COMPLETE, second.access)
        assertEquals(2, second.fileCount)
        assertFalse(second.folders.any { it.relativePath == "Empty" })
        assertTrue(second.folders.first { it.relativePath == "作者/Anna" }.files.isEmpty())
        assertEquals(listOf("from PC.png", "moved.jpg"),
            second.folders.first { it.relativePath == "Collection/2026" }.files.map { it.name })
        // 掃描只讀取，唔會搬動、改名或刪除檔案。
        assertEquals("original file", moved.readText())
        assertEquals("copied file", File(next, "from PC.png").readText())
        assertEquals(2, first.fileCount)
    }

    @Test
    fun inaccessibleLinksDoNotEscapeRootOrInventCounts() = runBlocking {
        val root = temp.newFolder("inside")
        val outside = temp.newFolder("outside")
        File(outside, "private.jpg").writeText("outside")
        try {
            Files.createSymbolicLink(File(root, "outside-link").toPath(), outside.toPath())
            Files.createSymbolicLink(File(root, "cycle").toPath(), root.toPath())
        } catch (error: Exception) {
            assumeNoException(error)
        }
        File(root, "normal.jpg").writeText("inside")
        val scanned = scanLocalDirectory(root, rootKey)
        assertEquals(FolderScanAccess.PARTIAL, scanned.access)
        assertEquals(listOf("normal.jpg"), scanned.folders.flatMap { it.files }.map { it.name })
        assertTrue(File(outside, "private.jpg").exists())
    }

    @Test
    fun missingRootIsEmptyAndNonDirectoryIsUnavailable() = runBlocking {
        val missing = File(temp.root, "missing")
        val empty = scanLocalDirectory(missing, rootKey)
        assertEquals(FolderScanAccess.COMPLETE, empty.access)
        assertTrue(empty.folders.isEmpty())
        assertFalse(missing.exists())
        val regularFile = temp.newFile("not-a-folder")
        val unavailable = scanLocalDirectory(regularFile, rootKey)
        assertEquals(FolderScanAccess.UNAVAILABLE, unavailable.access)
        assertEquals(0, unavailable.fileCount)
    }

    @Test
    fun mediaStorePathsAndDuplicatesAreHandledExactly() {
        val base = "Download/MultiPlatformDownloaderCustom/"
        assertEquals("", indexedLocalDirectory(base, base))
        assertEquals("收藏/Anna", indexedLocalDirectory(base, base + "收藏/Anna/"))
        assertNull(indexedLocalDirectory(base, "Download/Other/Anna/"))
        assertNull(indexedLocalDirectory(base, base + "../Other/"))
        assertNull(indexedLocalDirectory(base, base + "A//B/"))
        val builder = LocalFilesIndexBuilder(rootKey)
        builder.addFile("收藏/Anna", LocalFileEntry("收藏/Anna/image.jpg", "image.jpg"))
        builder.addFile("收藏/Anna", LocalFileEntry("收藏/Anna/image.jpg", "image.jpg"))
        builder.addFile("Other", LocalFileEntry("Other/image.jpg", "image.jpg"))
        builder.addFile("../Outside", LocalFileEntry("bad", "bad.jpg"))
        builder.addFile("Other", LocalFileEntry("bad", "../bad.jpg"))
        val scan = builder.snapshot(FolderScanAccess.PARTIAL)
        assertEquals(2, scan.fileCount)
        assertEquals(setOf("", "收藏", "收藏/Anna", "Other"), scan.folders.map { it.relativePath }.toSet())
        assertEquals(FolderScanAccess.PARTIAL, scan.access)
    }

    @Test
    fun systemIndexMarkersAreNotDownloadableContent() {
        assertFalse(visibleLocalFileName(".nomedia"))
        assertFalse(visibleLocalFileName(".pending-123-clip.mp4"))
        assertFalse(visibleLocalFileName(".trashed-123-photo.jpg"))
        assertTrue(visibleLocalFileName("圖片.jpg"))
        assertTrue(visibleLocalFileName("article.md"))
        assertTrue(visibleLocalFileName("clip.mp4"))
    }
}

