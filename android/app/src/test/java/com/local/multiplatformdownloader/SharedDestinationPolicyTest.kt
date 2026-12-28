package com.local.multiplatformdownloader

import com.local.multiplatformdownloader.core.model.DownloadMode
import com.local.multiplatformdownloader.core.model.MediaKind
import com.local.multiplatformdownloader.core.model.ParseResult
import com.local.multiplatformdownloader.core.model.SourcePlatform
import com.local.multiplatformdownloader.core.model.TaskSpec
import com.local.multiplatformdownloader.core.model.redownloadDestinationFolder
import com.local.multiplatformdownloader.core.model.sharedDestinationFileName
import com.local.multiplatformdownloader.core.model.sharedDestinationTimestamp
import com.local.multiplatformdownloader.core.model.uniqueDestinationFileName
import com.local.multiplatformdownloader.core.model.usesSharedAuthorDestination
import com.local.multiplatformdownloader.feature.creator.CreatorProfile
import com.local.multiplatformdownloader.feature.creator.creatorAuthorFolder
import java.time.Instant
import java.util.TimeZone
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedDestinationPolicyTest {
    private val timestamp = Instant.parse("2026-12-26T00:13:11Z").toEpochMilli()
    private val utc = TimeZone.getTimeZone("UTC")

    @Test
    fun authorFolderUsesStableDirectoryWithoutPostSubfolder() {
        val profile = CreatorProfile(
            key = "instagram:40004225",
            platform = SourcePlatform.INSTAGRAM,
            stableId = "40004225",
            accountId = "annasmeovv",
            nickname = "ANNA MEOVV",
            profileUrl = "https://www.instagram.com/annasmeovv/",
            directoryName = "ANNA MEOVV_annasmeovv_40004225",
        )
        assertEquals("作者/Instagram/ANNA MEOVV_annasmeovv_40004225", creatorAuthorFolder(profile))
        // 作者改名時保留之前已記錄嘅資料夾。
        assertEquals(creatorAuthorFolder(profile), creatorAuthorFolder(profile.copy(nickname = "Changed")))
    }

    @Test
    fun fileNamesKeepOriginalPrefixAndExtension() {
        assertEquals("image_1_2026-12-26_00-13-11.jpg", sharedDestinationFileName("image_1.jpg", timestamp, utc))
        assertEquals("media_01_image_2026-12-26_00-13-11.webp", sharedDestinationFileName("media_01_image.webp", timestamp, utc))
        assertEquals("video_1_2026-12-26_00-13-11.mp4", sharedDestinationFileName("video_1.mp4", timestamp, utc))
        assertEquals("live_1_motion_2026-12-26_00-13-11.mp4", sharedDestinationFileName("live_1_motion.mp4", timestamp, utc))
        assertEquals("image_1_2026-12-26_00-13-12.jpg", sharedDestinationFileName("image_1.jpg", timestamp + 1000L, utc))
    }

    @Test
    fun collisionsOnlyAddASuffixWhenNecessary() {
        val name = "image_1_2026-12-26_00-13-11.jpg"
        assertEquals(name, uniqueDestinationFileName(name, emptyList()))
        assertEquals("image_1_2026-12-26_00-13-11_2.jpg", uniqueDestinationFileName(name, listOf(name)))
        assertEquals(
            "image_1_2026-12-26_00-13-11_3.jpg",
            uniqueDestinationFileName(name, listOf(name.uppercase(), "image_1_2026-12-26_00-13-11_2.jpg")),
        )
    }

    @Test
    fun usePublishedTimeAndFallbackToTaskCreationTime() {
        assertEquals(timestamp, sharedDestinationTimestamp(timestamp, timestamp + 1))
        assertEquals(timestamp + 1, sharedDestinationTimestamp(0L, timestamp + 1))
    }

    @Test
    fun sharedMediaTaskRoundTripsAndLegacyTasksStayIsolated() {
        val spec = TaskSpec(
            taskId = "task",
            createdAt = timestamp,
            result = ParseResult(ok = true, platform = SourcePlatform.INSTAGRAM, kind = MediaKind.IMAGE),
            variantIndex = 0,
            mode = DownloadMode.MP4_ONLY,
            taskFolder = "作者/Instagram/author",
            sharedDestination = true,
            destinationTimestamp = timestamp,
        )
        val restored = TaskSpec.fromJson(spec.toJson())
        assertTrue(restored.sharedDestination)
        assertEquals(timestamp, restored.destinationTimestamp)
        assertEquals(spec.taskFolder, redownloadDestinationFolder(restored, timestamp + 2000, "task"))

        // 確認舊任務冇新增設定都可以讀取，而且重新下載仍使用獨立目錄。
        val oldJson = JSONObject(spec.toJson()).apply {
            remove("shared_destination")
            remove("destination_timestamp")
            put("task_folder", "作者/Instagram/author/old_post")
        }
        val legacy = TaskSpec.fromJson(oldJson.toString())
        assertFalse(legacy.sharedDestination)
        assertEquals(0L, legacy.destinationTimestamp)
        val replacement = redownloadDestinationFolder(legacy, timestamp + 2000, "task")
        assertTrue(replacement.startsWith("作者/Instagram/author/"))
        assertFalse(replacement == legacy.taskFolder)
    }

    @Test
    fun mediaCanShareButDocumentsRetainTheirStructure() {
        val image = ParseResult(ok = true, platform = SourcePlatform.XIAOHONGSHU, kind = MediaKind.IMAGE)
        assertTrue(usesSharedAuthorDestination(image))
        assertTrue(usesSharedAuthorDestination(image.copy(kind = MediaKind.VIDEO)))
        assertFalse(usesSharedAuthorDestination(image.copy(kind = MediaKind.DOCUMENT)))
    }
}
