package com.local.multiplatformdownloader

import com.local.multiplatformdownloader.core.model.DownloadMode
import com.local.multiplatformdownloader.core.model.ParseResult
import com.local.multiplatformdownloader.core.model.SourcePlatform
import com.local.multiplatformdownloader.core.model.StorageMode
import com.local.multiplatformdownloader.core.model.TaskSpec
import com.local.multiplatformdownloader.core.settings.AuthorFolderBinding
import com.local.multiplatformdownloader.core.settings.encodeAuthorFolderBindings
import com.local.multiplatformdownloader.core.settings.parseAuthorFolderBindings
import com.local.multiplatformdownloader.core.settings.pathsForAuthor
import com.local.multiplatformdownloader.core.storage.DownloadFolderEntry
import com.local.multiplatformdownloader.core.storage.downloadFolderRootKey
import com.local.multiplatformdownloader.core.storage.folderAncestors
import com.local.multiplatformdownloader.core.storage.orderedDownloadFolders
import com.local.multiplatformdownloader.core.storage.validDownloadFolderPath
import com.local.multiplatformdownloader.feature.creator.CreatorProfile
import com.local.multiplatformdownloader.feature.creator.resolveCreatorDirectoryName
import com.local.multiplatformdownloader.feature.creator.matchExistingAuthorFolders
import com.local.multiplatformdownloader.feature.creator.recordedAuthorFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadFolderCatalogTest {
    @Test
    fun validatesRootRelativePathsWithoutChangingUnicodeFolderNames() {
        assertTrue(validDownloadFolderPath("作者/Instagram/ANNA MEOVV (안나)"))
        assertTrue(validDownloadFolderPath("My Collection/Favourites"))
        for (path in listOf("", "/external", "../escape", "A/../B", "A//B", "A/.", "A\\B")) {
            assertFalse(path, validDownloadFolderPath(path))
        }
        assertEquals(listOf("A", "A/B", "A/B/C"), folderAncestors("A/B/C"))
        assertEquals(emptyList<String>(), folderAncestors("A/../C"))
    }

    @Test
    fun selectsExactAuthorAndRootWithoutGuessingFromNickname() {
        val root = downloadFolderRootKey(null)
        val anotherRoot = downloadFolderRootKey("content://example/root")
        val bindings = listOf(
            AuthorFolderBinding(root, "instagram:123456789", "My Collection"),
            AuthorFolderBinding(root, "instagram:123456789", "作者/Instagram/ANNA"),
            AuthorFolderBinding(root, "instagram:223456789", "ANNA 2"),
            AuthorFolderBinding(root, "xiaohongshu:123456789", "RedNote/ANNA"),
            AuthorFolderBinding(anotherRoot, "instagram:123456789", "Another Drive"),
        )
        val restored = parseAuthorFolderBindings(encodeAuthorFolderBindings(bindings + bindings.first()))
        assertEquals(bindings, restored)
        assertEquals(setOf("My Collection", "作者/Instagram/ANNA"), pathsForAuthor(restored, root, "instagram:123456789"))
        assertEquals(setOf("Another Drive"), pathsForAuthor(restored, anotherRoot, "instagram:123456789"))
        assertEquals(emptySet<String>(), pathsForAuthor(restored, root, "instagram:unknown"))
        assertEquals(emptyList<AuthorFolderBinding>(), parseAuthorFolderBindings("bad json"))
    }

    @Test
    fun knownFoldersMustBeActuallyPresentAndWritable() {
        val folders = orderedDownloadFolders(listOf(
            DownloadFolderEntry("Anna 2"),
            DownloadFolderEntry("Anna"),
            DownloadFolderEntry("Anna/Collection", writable = false),
            DownloadFolderEntry("Anna"),
            DownloadFolderEntry("Other/Nested"),
        ))
        assertEquals(listOf("Anna", "Anna 2", "Anna/Collection", "Other/Nested"), folders.map { it.relativePath })
        assertEquals(listOf("Anna"), matchExistingAuthorFolders(folders, setOf("Anna", "Anna/Collection", "Missing")).map { it.relativePath })
    }

    @Test
    fun differentStableIdsDoNotClaimSameGeneratedDirectory() {
        val old = CreatorProfile(
            key = "instagram:112345678", platform = SourcePlatform.INSTAGRAM, stableId = "112345678",
            accountId = "same", profileUrl = "", nickname = "ANNA", directoryName = "ANNA_same_12345678",
        )
        val different = old.copy(key = "instagram:212345678", stableId = "212345678", directoryName = "")
        assertEquals("ANNA_same_12345678_2", resolveCreatorDirectoryName(different, listOf(old)))
        assertEquals(old.directoryName, resolveCreatorDirectoryName(old.copy(nickname = "New Name"), listOf(old)))
    }

    @Test
    fun historicalTasksAreMatchedByIdentityAndRoot() {
        val key = "instagram:123456789"
        val result = ParseResult(ok = true, platform = SourcePlatform.INSTAGRAM, authorStableId = "123456789")
        val legacy = TaskSpec(
            taskId = "one", createdAt = 1, result = result, variantIndex = 0, mode = DownloadMode.MP4_ONLY,
            taskFolder = "作者/Instagram/ANNA/2026-12-26_post",
            authorKey = key,
            storageMode = StorageMode.DEFAULT,
        )
        val root = downloadFolderRootKey(null)
        assertEquals("作者/Instagram/ANNA", recordedAuthorFolder(legacy, key, root))
        assertNull(recordedAuthorFolder(legacy, "instagram:223456789", root))
        assertNull(recordedAuthorFolder(legacy, key, downloadFolderRootKey("content://other")))
        assertNull(recordedAuthorFolder(legacy.copy(taskFolder = "独立作品/Instagram/one"), key, root))
        val flat = legacy.copy(sharedDestination = true, taskFolder = "Custom/ANNA favourites")
        assertEquals("Custom/ANNA favourites", recordedAuthorFolder(flat, key, root))
    }
}
