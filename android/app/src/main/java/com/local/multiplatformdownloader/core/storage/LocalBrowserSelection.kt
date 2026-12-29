package com.local.multiplatformdownloader.core.storage

// 檔案用實際 ID，資料夾用根目錄內相對路徑；兩類身份分開，唔會撞名。
internal data class LocalBrowserSelection(
    val files: Set<String> = emptySet(),
    val folders: Set<String> = emptySet(),
) {
    val size: Int get() = files.size + folders.size
    fun toggleFile(id: String): LocalBrowserSelection =
        copy(files = if (id in files) files - id else files + id)

    fun coveredByParent(path: String): Boolean =
        folders.any { it != path && folderIsWithin(it, path) }

    fun toggleFolder(path: String): LocalBrowserSelection {
        if (!validDownloadFolderPath(path) || coveredByParent(path)) return this
        return copy(folders = if (path in folders) folders - path
            else topLevelSelectedFolders(folders + path))
    }

    companion object {
        fun all(files: Iterable<String>, folders: Iterable<String>) =
            LocalBrowserSelection(files.toSet(), topLevelSelectedFolders(folders))
    }
}

// 搜尋可能同時顯示父及子目錄；如果選父目錄，子目錄已包含，絕不重覆操作。
internal fun topLevelSelectedFolders(paths: Iterable<String>): Set<String> {
    val selected = paths.filter(::validDownloadFolderPath).toSet()
    return selected.filterTo(linkedSetOf()) { path ->
        folderAncestors(path).dropLast(1).none { it in selected }
    }
}

internal fun localSelectionDestinationAllowed(
    folderPaths: Set<String>,
    hasFiles: Boolean,
    currentPath: String,
    destination: String,
    moving: Boolean,
): Boolean =
    (destination.isEmpty() || validDownloadFolderPath(destination)) &&
        (!moving || !hasFiles || currentPath != destination) &&
        folderPaths.all { folderDestinationAllowed(it, destination, moving) }
