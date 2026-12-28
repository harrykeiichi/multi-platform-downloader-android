package com.local.multiplatformdownloader.core.storage

import com.local.multiplatformdownloader.core.download.mediaMimeType
import com.local.multiplatformdownloader.core.model.StorageMode
import com.local.multiplatformdownloader.core.model.TaskOutput
import com.local.multiplatformdownloader.core.model.TaskSpec
import com.local.multiplatformdownloader.core.model.sharedDestinationFileName
import com.local.multiplatformdownloader.core.model.sharedDestinationTimestamp
import com.local.multiplatformdownloader.core.model.uniqueDestinationFileName

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.local.multiplatformdownloader.core.compat.ProductIdentity
import java.io.File

object PublicStorage {
    // 只鎖住建立資料夾及預留檔名嘅短步驟，下載大型媒體時仍然可以並行寫入。
    private val destinationLock = Any()

    fun ensureDestination(context: Context, spec: TaskSpec) {
        val mode = effectiveMode(spec)
        if (mode == StorageMode.SAF) {
            val root = DocumentFile.fromTreeUri(context, Uri.parse(effectiveRoot(spec)))
                ?.takeIf { it.exists() && it.canWrite() }
                ?: error("自定义保存目录授权已经失效")
            synchronized(destinationLock) {
                root.findRelativeDirectory(spec.taskFolder, create = true)
                    ?: error("无法创建任务目录 ${spec.taskFolder}")
            }
        } else if (StorageInspector.hasAllFilesAccess()) {
            val directory = StorageInspector.newDefaultTaskDirectory(spec.taskFolder)
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
                error("无法创建默认下载目录")
            }
        }
    }

    fun publish(
        context: Context,
        source: File,
        spec: TaskSpec,
        displayName: String,
        relativeDirectory: String = "",
    ): TaskOutput {
        val safeDirectory = validatedRelativeDirectory(relativeDirectory)
        // 喺最後寫入公共儲存空間時先命名，唔改變下載器內部暫存檔嘅規則。
        val requestedName = if (spec.sharedDestination) {
            val timestamp = spec.destinationTimestamp.takeIf { it > 0L }
                ?: sharedDestinationTimestamp(spec.result.publishedAt, spec.createdAt)
            sharedDestinationFileName(displayName, timestamp)
        } else displayName

        if (effectiveMode(spec) == StorageMode.SAF) {
            val (uri, actualName) = publishToTree(
                context,
                Uri.parse(effectiveRoot(spec)),
                source,
                spec.taskFolder,
                requestedName,
                safeDirectory,
                spec.sharedDestination,
            )
            return publishedOutput(uri, actualName, source, safeDirectory)
        }

        val relativeFolder = listOf(spec.taskFolder, safeDirectory)
            .filter(String::isNotBlank).joinToString("/")
        val mediaStorePath = "${Environment.DIRECTORY_DOWNLOADS}/${ProductIdentity.DEFAULT_DOWNLOAD_DIRECTORY}/$relativeFolder/"
        val resolver = context.contentResolver
        val (uri, allocatedName) = synchronized(destinationLock) {
            // 掃描已知媒體及可見嘅實際檔案，避免手動搬入嘅相片出現同名。
            val name = if (spec.sharedDestination) {
                val existing = existingMediaNames(resolver, mediaStorePath) +
                    runCatching { StorageInspector.newDefaultTaskDirectory(relativeFolder).list().orEmpty() }
                        .getOrDefault(emptyArray())
                uniqueDestinationFileName(requestedName, existing)
            } else requestedName
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mediaMimeType(name))
                put(MediaStore.Downloads.RELATIVE_PATH, mediaStorePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            // 由 MediaStore 建立新 URI，而非開啟同名舊檔。
            val newUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("无法在公共下载目录创建 $name")
            newUri to name
        }
        try {
            resolver.openOutputStream(uri, "w")?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: error("无法写入 $allocatedName")
            val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, values, null, null)
            // 系統可能因為同名衝突調整檔名；記錄實際檔名同 URI。
            val actualName = mediaDisplayName(resolver, uri).ifBlank { allocatedName }
            return publishedOutput(uri, actualName, source, safeDirectory)
        } catch (error: Throwable) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    private fun publishToTree(
        context: Context,
        treeUri: Uri,
        source: File,
        relativeFolder: String,
        displayName: String,
        relativeDirectory: String,
        sharedDestination: Boolean,
    ): Pair<Uri, String> {
        val (target, allocatedName) = synchronized(destinationLock) {
            val root = DocumentFile.fromTreeUri(context, treeUri)
                ?: error("自定义保存目录授权已经失效")
            val taskFolder = root.findRelativeDirectory(relativeFolder, create = true)
                ?: error("无法创建任务目录 $relativeFolder")
            val destination = relativeDirectory.split('/').filter(String::isNotBlank).fold(taskFolder) { parent, name ->
                parent.findFile(name)?.takeIf(DocumentFile::isDirectory)
                    ?: parent.createDirectory(name)
                    ?: error("无法创建子目录 $relativeDirectory")
            }
            val existing = if (sharedDestination) destination.listFiles().toList() else emptyList()
            val name = if (sharedDestination) {
                // 共用資料夾絕對唔刪同名舊檔，只分配另一個安全檔名。
                uniqueDestinationFileName(displayName, existing.mapNotNull { it.name })
            } else {
                // 舊版獨立任務保留原有兼容行為。
                destination.findFile(displayName)?.delete()
                displayName
            }
            val created = destination.createFile(mediaMimeType(name), name)
                ?: error("无法在自定义目录创建 $name")
            check(existing.none { it.uri == created.uri }) { "Destination returned an existing file" }
            created to name
        }
        try {
            context.contentResolver.openOutputStream(target.uri, "w")?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: error("无法写入 $allocatedName")
            return target.uri to (target.name ?: allocatedName)
        } catch (error: Throwable) {
            // 只清理今次新建立嘅不完整檔案，唔會影響其他相片。
            runCatching { target.delete() }
            throw error
        }
    }

    private fun publishedOutput(uri: Uri, actualName: String, source: File, relativeDirectory: String): TaskOutput {
        val relativePath = listOf(relativeDirectory, actualName).filter(String::isNotBlank).joinToString("/")
        return TaskOutput(uri.toString(), actualName, mediaMimeType(actualName), source.length(), relativePath)
    }

    private fun existingMediaNames(resolver: ContentResolver, relativePath: String): List<String> =
        runCatching {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                "${MediaStore.Downloads.RELATIVE_PATH}=?",
                arrayOf(relativePath),
                null,
            )?.use { cursor ->
                buildList { while (cursor.moveToNext()) cursor.getString(0)?.let { add(it) } }
            }.orEmpty()
        }.getOrDefault(emptyList())

    private fun mediaDisplayName(resolver: ContentResolver, uri: Uri): String =
        runCatching {
            resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
            }.orEmpty()
        }.getOrDefault("")

    private fun effectiveMode(spec: TaskSpec): StorageMode =
        if (spec.storageMode != StorageMode.LEGACY) spec.storageMode
        else if (effectiveRoot(spec).isNotBlank()) StorageMode.SAF else StorageMode.DEFAULT

    private fun effectiveRoot(spec: TaskSpec): String = spec.storageRoot

    private fun validatedRelativeDirectory(value: String): String {
        val normalized = value.trim().trim('/').replace('\\', '/')
        if (normalized.isBlank()) return ""
        require(normalized.split('/').all { segment ->
            segment.isNotBlank() && segment != "." && segment != ".." && '\u0000' !in segment
        }) { "保存子目录不合法" }
        return normalized
    }
}

internal fun DocumentFile.findRelativeDirectory(path: String, create: Boolean): DocumentFile? {
    val segments = path.trim('/').split('/').filter(String::isNotBlank)
    if (segments.isEmpty() || segments.any { it == "." || it == ".." }) return null
    return segments.fold(this as DocumentFile?) { parent, name ->
        parent?.findFile(name)?.takeIf(DocumentFile::isDirectory)
            ?: if (create) parent?.createDirectory(name) else null
    }
}
