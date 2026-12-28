package com.local.multiplatformdownloader.core.storage

// 共用導航只接受下載根目錄內嘅相對路徑；空字串代表根目錄。
internal fun browserParent(path: String): String = path.substringBeforeLast('/', "")

internal fun browserPaths(paths: Iterable<String>): Set<String> =
    paths.flatMap(::folderAncestors).toSet() + ""

// 冇搜尋時只展示目前一層；搜尋時先跨層級搵實際目錄，唔建立虛假結果。
internal fun browserFolders(paths: Iterable<String>, current: String, query: String): List<String> {
    val folders = browserPaths(paths) - ""
    val search = query.trim()
    return folders.filter {
        if (search.isEmpty()) browserParent(it) == current
        else it.contains(search, ignoreCase = true)
    }.sortedWith(compareBy<String> { it.lowercase(java.util.Locale.ROOT) }.thenBy { it })
}

// 刷新或外部刪除資料夾後，回到仍然可見嘅最近上級。
internal fun browserExistingPath(paths: Iterable<String>, current: String): String {
    val visible = browserPaths(paths)
    var path = current
    while (path !in visible) path = browserParent(path)
    return path
}

// 每個資料夾只計下一層實際子目錄，唔將孫目錄重複計入。
internal fun browserSubfolderCounts(paths: Iterable<String>): Map<String, Int> =
    (browserPaths(paths) - "").groupingBy(::browserParent).eachCount()
