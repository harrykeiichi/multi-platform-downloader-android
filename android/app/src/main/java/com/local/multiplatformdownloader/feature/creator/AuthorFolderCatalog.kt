package com.local.multiplatformdownloader.feature.creator

import com.local.multiplatformdownloader.core.database.DownloadTaskRepository
import com.local.multiplatformdownloader.core.model.ParseResult
import com.local.multiplatformdownloader.core.model.StorageMode
import com.local.multiplatformdownloader.core.model.TaskSpec
import com.local.multiplatformdownloader.core.settings.AuthorFolderBinding
import com.local.multiplatformdownloader.core.settings.SettingsRepository
import com.local.multiplatformdownloader.core.settings.pathsForAuthor
import com.local.multiplatformdownloader.core.storage.DownloadFolderEntry
import com.local.multiplatformdownloader.core.storage.DownloadFolderScan
import com.local.multiplatformdownloader.core.storage.DownloadFolderScanner
import com.local.multiplatformdownloader.core.storage.OtherFolderSelection
import com.local.multiplatformdownloader.core.storage.downloadFolderRootKey
import com.local.multiplatformdownloader.core.storage.validDownloadFolderPath
import javax.inject.Inject
import javax.inject.Singleton

internal data class AuthorFolderOptions(
    val authorKey: String,
    val originalFolder: String?,
    val knownAuthorFolders: List<DownloadFolderEntry>,
    val scan: DownloadFolderScan,
)

@Singleton
internal class AuthorFolderCatalog @Inject constructor(
    private val scanner: DownloadFolderScanner,
    private val creators: CreatorLibraryRepository,
    private val tasks: DownloadTaskRepository,
    private val settings: SettingsRepository,
) {
    // 先以平台同完整 Stable ID 搵收藏紀錄，改名唔會影響身份。
    suspend fun isKnownAuthor(result: ParseResult): Boolean {
        if (result.authorStableId.isBlank()) return false
        val key = creatorKey(result.platform, result.authorStableId)
        return creators.getCreator(key) != null ||
            settings.authorFolderBindings().any { it.authorKey == key }
    }

    suspend fun originalFolder(result: ParseResult): String? {
        if (result.authorStableId.isBlank()) return null
        val key = creatorKey(result.platform, result.authorStableId)
        val profile = creators.getCreator(key) ?: CreatorProfile(
            key = key,
            platform = result.platform,
            stableId = result.authorStableId,
            accountId = result.authorAccountId,
            nickname = result.author.ifBlank { result.authorAccountId.ifBlank { result.authorStableId } },
            profileUrl = result.authorProfileUrl,
        )
        return creatorAuthorFolder(profile.copy(directoryName = creators.proposedDirectory(profile)))
    }

    suspend fun scan(result: ParseResult, customTreeUri: String?): AuthorFolderOptions {
        val scanned = scanner.scan(customTreeUri)
        val key = result.authorStableId.takeIf(String::isNotBlank)
            ?.let { creatorKey(result.platform, it) }.orEmpty()
        val original = originalFolder(result)
        if (key.isBlank()) return AuthorFolderOptions(key, original, emptyList(), scanned)
        val recognized = pathsForAuthor(settings.authorFolderBindings(), scanned.rootKey, key).toMutableSet()
        // 新作者未有可信配對紀錄時，唔單憑相同資料夾名當成已辨認作者。
        if (creators.getCreator(key) != null) original?.let { recognized.add(it) }

        // 舊版資料仍然可以配對已記錄嘅作者目錄，唔靠名稱或 ID 尾八位猜測身份。
        for (task in tasks.listForAuthor(key)) {
            val spec = tasks.getSpec(task.id) ?: continue
            recordedAuthorFolder(spec, key, scanned.rootKey)?.let { recognized.add(it) }
        }
        return AuthorFolderOptions(key, original, matchExistingAuthorFolders(scanned.folders, recognized), scanned)
    }

    suspend fun prepareManualFolder(customTreeUri: String?, selection: OtherFolderSelection): String =
        scanner.prepareManualFolder(customTreeUri, selection)

    suspend fun remember(result: ParseResult, customTreeUri: String?, relativePath: String) {
        if (result.authorStableId.isBlank()) return
        require(validDownloadFolderPath(relativePath))
        settings.rememberAuthorFolder(
            AuthorFolderBinding(
                rootKey = downloadFolderRootKey(customTreeUri),
                authorKey = creatorKey(result.platform, result.authorStableId),
                relativePath = relativePath,
            ),
        )
    }
}

// 只提供真實掃描到且可以寫入、完整身份配對成功嘅作者資料夾。
internal fun matchExistingAuthorFolders(
    folders: List<DownloadFolderEntry>,
    knownPaths: Set<String>,
): List<DownloadFolderEntry> = folders.filter { it.writable && it.relativePath in knownPaths }

internal fun recordedAuthorFolder(spec: TaskSpec, authorKey: String, rootKey: String): String? {
    if (spec.explicitIndependentDestination) return null
    val key = spec.authorKey.ifBlank {
        spec.result.authorStableId.takeIf(String::isNotBlank)
            ?.let { creatorKey(spec.result.platform, it) }.orEmpty()
    }
    if (key != authorKey) return null
    val customRoot = if (spec.storageMode == StorageMode.SAF ||
        (spec.storageMode == StorageMode.LEGACY && spec.storageRoot.isNotBlank())) spec.storageRoot else null
    if (downloadFolderRootKey(customRoot) != rootKey) return null

    val path = if (spec.sharedDestination) spec.taskFolder else {
        // 舊作品路徑最後一層係日期或影片分 P，只保留原來三層作者路徑。
        val parts = spec.taskFolder.split('/')
        if (parts.size < 4 || parts[0] != "作者" ||
            parts[1] != sanitizeFolderSegment(spec.result.platform.displayName)) return null
        parts.take(3).joinToString("/")
    }
    return path.takeIf(::validDownloadFolderPath)
}

// 避免兩個不同完整 ID 恰巧有相同暱稱、帳戶名及 ID 尾八位時共用原作者資料夾。
internal fun resolveCreatorDirectoryName(profile: CreatorProfile, existing: List<CreatorProfile>): String {
    existing.firstOrNull { it.key == profile.key }?.directoryName?.takeIf(String::isNotBlank)?.let { return it }
    val preferred = profile.directoryName.ifBlank { creatorDirectoryName(profile) }
    val used = existing.asSequence()
        .filter { it.platform == profile.platform && it.key != profile.key }
        .map { it.directoryName.ifBlank { creatorDirectoryName(it) }.lowercase(java.util.Locale.ROOT) }
        .toSet()
    if (preferred.lowercase(java.util.Locale.ROOT) !in used) return preferred
    for (index in 2..100_000) {
        val candidate = "${preferred}_$index"
        if (candidate.lowercase(java.util.Locale.ROOT) !in used) return candidate
    }
    error("Too many author folders with the same name")
}
