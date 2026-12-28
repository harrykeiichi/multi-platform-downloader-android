package com.local.multiplatformdownloader

import com.local.multiplatformdownloader.core.storage.*
import org.junit.Assert.*
import org.junit.Test

class FolderBrowserPolicyTest {
    private val paths = listOf("作者/Anna/2026", "独立作品/Instagram", "Empty", "作者/Bob", "../Escape")

    @Test fun rootShowsOnlyImmediateFoldersAndNavigationWorks() {
        assertEquals(setOf("作者", "独立作品", "Empty"), browserFolders(paths, "", "").toSet())
        assertEquals(listOf("作者/Anna", "作者/Bob"), browserFolders(paths, "作者", ""))
        assertEquals(listOf("作者/Anna/2026"), browserFolders(paths, "作者/Anna", ""))
        assertEquals("作者/Anna", browserParent("作者/Anna/2026"))
        assertEquals("", browserParent("作者"))
        assertEquals(emptyList<String>(), browserFolders(paths, "Empty", ""))
    }

    @Test fun searchIsGlobalAndClearingSearchRestoresCurrentFolder() {
        assertEquals(listOf("作者/Anna", "作者/Anna/2026"), browserFolders(paths, "独立作品", "ANNA"))
        assertEquals(listOf("独立作品/Instagram"), browserFolders(paths, "独立作品", ""))
        assertFalse(browserPaths(paths).any { it.contains("Escape") })
    }

    @Test fun countsDirectSubfoldersWithoutCountingDescendantsTwice() {
        val counts = browserSubfolderCounts(paths + listOf("作者/Anna", "作者/Anna/2026"))
        assertEquals(3, counts[""])
        assertEquals(2, counts["作者"])
        assertEquals(1, counts["作者/Anna"])
        assertEquals(0, counts["作者/Anna/2026"] ?: 0)
        assertEquals(0, counts["Empty"] ?: 0)
    }

    @Test fun deletedFolderReturnsToNearestVisibleAncestor() {
        assertEquals("作者", browserExistingPath(listOf("作者/Bob"), "作者/Anna/2026"))
        assertEquals("", browserExistingPath(emptyList(), "作者/Anna"))
    }
}
