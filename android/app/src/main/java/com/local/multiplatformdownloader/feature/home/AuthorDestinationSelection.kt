package com.local.multiplatformdownloader.feature.home

import com.local.multiplatformdownloader.core.model.ParseResult
import com.local.multiplatformdownloader.core.model.usesSharedAuthorDestination
import com.local.multiplatformdownloader.core.settings.FolderManagementMode
import com.local.multiplatformdownloader.core.storage.OtherFolderSelection
import com.local.multiplatformdownloader.core.storage.validOtherFolderSelection

internal data class AuthorDestinationSelection(
    val organizeByAuthor: Boolean,
    val otherFolder: OtherFolderSelection? = null,
)

// 未知作者保持獨立；手動其他資料夾必須有可信作者身份及支援共用媒體目錄。
internal fun canUseOtherFolder(result: ParseResult, mode: FolderManagementMode): Boolean =
    mode == FolderManagementMode.MANUAL && result.authorStableId.isNotBlank() &&
        result.question == null && usesSharedAuthorDestination(result)

internal fun validAuthorDestination(
    result: ParseResult,
    mode: FolderManagementMode,
    choice: AuthorDestinationSelection,
    rootKey: String,
): Boolean {
    if (choice.organizeByAuthor && (result.authorStableId.isBlank() || result.question != null)) return false
    val other = choice.otherFolder ?: return true
    return choice.organizeByAuthor && canUseOtherFolder(result, mode) &&
        validOtherFolderSelection(other, rootKey)
}
