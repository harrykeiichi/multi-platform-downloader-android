package com.local.multiplatformdownloader

import com.local.multiplatformdownloader.core.database.TaskEntity
import com.local.multiplatformdownloader.core.database.toRecord
import com.local.multiplatformdownloader.core.model.DownloadMode
import com.local.multiplatformdownloader.core.model.MediaKind
import com.local.multiplatformdownloader.core.model.ParseResult
import com.local.multiplatformdownloader.core.model.SourcePlatform
import com.local.multiplatformdownloader.core.model.StorageMode
import com.local.multiplatformdownloader.core.model.TaskSpec
import com.local.multiplatformdownloader.core.settings.AppSettings
import com.local.multiplatformdownloader.core.settings.FolderManagementMode
import com.local.multiplatformdownloader.core.storage.OtherFolderSelection
import com.local.multiplatformdownloader.core.storage.downloadFolderRootKey
import com.local.multiplatformdownloader.core.storage.validNewDownloadFolderName
import com.local.multiplatformdownloader.core.storage.validOtherFolderSelection
import com.local.multiplatformdownloader.feature.creator.recordedAuthorFolder
import com.local.multiplatformdownloader.feature.creator.taskCreatorKey
import com.local.multiplatformdownloader.feature.home.AuthorDestinationSelection
import com.local.multiplatformdownloader.feature.home.canUseOtherFolder
import com.local.multiplatformdownloader.feature.home.validAuthorDestination
import com.local.multiplatformdownloader.platform.bilibili.BilibiliPartInfo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderManagementTest {
    private val root = downloadFolderRootKey(null)
    private val media = ParseResult(ok = true, platform = SourcePlatform.INSTAGRAM, authorStableId = "123456789")
    private val existing = OtherFolderSelection(root, "Photos/收藏")

    @Test
    fun automaticIsBackwardCompatibleDefault() {
        assertEquals(FolderManagementMode.AUTOMATIC, AppSettings().folderManagement)
        assertEquals(FolderManagementMode.AUTOMATIC, FolderManagementMode.fromPersisted(null))
        assertEquals(FolderManagementMode.AUTOMATIC, FolderManagementMode.fromPersisted("unknown"))
        for (mode in FolderManagementMode.entries) {
            assertEquals(mode, FolderManagementMode.fromPersisted(mode.name))
        }
    }

    @Test
    fun authorDestinationCombinationsRespectModeAndStableIdentity() {
        for (mode in FolderManagementMode.entries) {
            assertTrue(validAuthorDestination(media, mode, AuthorDestinationSelection(false), root))
            assertTrue(validAuthorDestination(media, mode, AuthorDestinationSelection(true), root))
            assertFalse(validAuthorDestination(media, mode, AuthorDestinationSelection(false, existing), root))
            assertFalse(validAuthorDestination(media.copy(authorStableId = ""), mode, AuthorDestinationSelection(true), root))
        }
        assertFalse(validAuthorDestination(media, FolderManagementMode.AUTOMATIC, AuthorDestinationSelection(true, existing), root))
        assertTrue(validAuthorDestination(media, FolderManagementMode.MANUAL, AuthorDestinationSelection(true, existing), root))
        assertFalse(validAuthorDestination(media, FolderManagementMode.MANUAL, AuthorDestinationSelection(true, existing), downloadFolderRootKey("content://new/root")))
    }

    @Test
    fun newNamesAndPathsCannotEscapeAuthorizedRoot() {
        assertTrue(validOtherFolderSelection(existing, root))
        assertFalse(validOtherFolderSelection(existing.copy(relativePath = "Photos/../Other"), root))
        assertFalse(validOtherFolderSelection(existing.copy(relativePath = "/Downloads"), root))
        assertTrue(validNewDownloadFolderName("ANNA 收藏"))
        for (bad in listOf("", ".", "..", "a/b", "a\\b", "a:b", " name ", "a\n", "a.", "a*")) {
            assertFalse(bad, validNewDownloadFolderName(bad))
        }
        assertTrue(validOtherFolderSelection(OtherFolderSelection(root, "New folder", true), root))
        assertFalse(validOtherFolderSelection(OtherFolderSelection(root, "Parent/Child", true), root))
    }

    @Test
    fun specialDocumentsAndMultipartRetainOriginalStructure() {
        val document = media.copy(kind = MediaKind.DOCUMENT)
        val multipart = media.copy(platform = SourcePlatform.BILIBILI, bilibiliParts = listOf(
            BilibiliPartInfo("1", 1, "Part 1", 10),
            BilibiliPartInfo("2", 2, "Part 2", 20),
        ))
        for (result in listOf(document, multipart)) {
            assertFalse(canUseOtherFolder(result, FolderManagementMode.MANUAL))
            assertTrue(validAuthorDestination(result, FolderManagementMode.MANUAL, AuthorDestinationSelection(true), root))
            assertFalse(validAuthorDestination(result, FolderManagementMode.MANUAL, AuthorDestinationSelection(true, existing), root))
        }
    }

    @Test
    fun explicitIndependentChoiceSurvivesSerializationAndLegacyAuthorFallback() {
        val spec = TaskSpec(
            taskId = "task",
            createdAt = 1L,
            result = media,
            variantIndex = 0,
            mode = DownloadMode.MP4_ONLY,
            storageMode = StorageMode.DEFAULT,
            taskFolder = "独立作品/Instagram/task",
            explicitIndependentDestination = true,
        )
        val restored = TaskSpec.fromJson(spec.toJson())
        assertTrue(restored.explicitIndependentDestination)
        assertEquals(media.authorStableId, restored.result.authorStableId)
        val oldJson = JSONObject(spec.toJson()).apply { remove("explicit_independent_destination") }.toString()
        assertFalse(TaskSpec.fromJson(oldJson).explicitIndependentDestination)
        val entity = TaskEntity(
            id = "task", createdAt = 1L, status = "COMPLETE", stage = "", progress = 100,
            title = "Media", spec = spec.toJson(), outputs = "[]", error = "",
            fileStatus = "UNKNOWN", authorKey = "", batchId = "", creatorChild = false,
        )
        assertEquals("", taskCreatorKey(entity.toRecord()))
        assertEquals("instagram:123456789", taskCreatorKey(entity.copy(spec = oldJson).toRecord()))
        assertNull(recordedAuthorFolder(spec.copy(taskFolder = "Photos", sharedDestination = true),
            "instagram:123456789", root))
    }
}
