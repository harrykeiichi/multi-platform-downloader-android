package com.local.multiplatformdownloader

import com.local.multiplatformdownloader.core.storage.*
import org.junit.Assert.*
import org.junit.Test

class LocalBrowserSelectionTest {
    @Test fun folderAndFileUseOneSelectionWithoutIdentityCollision() {
        val selected = LocalBrowserSelection().toggleFile("A").toggleFolder("A").toggleFolder("B")
        assertEquals(3, selected.size)
        assertEquals(setOf("A"), selected.files)
        assertEquals(setOf("A", "B"), selected.folders)
        assertEquals(2, selected.toggleFolder("A").size)
        assertEquals(2, selected.toggleFile("A").size)
    }

    @Test fun parentIncludesDescendantEvenInGlobalSearch() {
        val selected = LocalBrowserSelection().toggleFolder("A/B").toggleFolder("A")
        assertEquals(setOf("A"), selected.folders)
        assertTrue(selected.coveredByParent("A/B"))
        assertEquals(selected, selected.toggleFolder("A/B"))
        assertEquals(setOf("A", "AB"), selected.toggleFolder("AB").folders)
        assertEquals(selected, selected.toggleFolder(""))
        assertEquals(selected, selected.toggleFolder("../outside"))
    }

    @Test fun selectAllIncludesBothTypesAndOnlyTopLevelSelectedFolders() {
        val all = LocalBrowserSelection.all(listOf("one.jpg", "two.mp4"),
            listOf("A/B", "A", "AB", "C/D", "C/D/E", "", "../bad"))
        assertEquals(5, all.size)
        assertEquals(setOf("A", "AB", "C/D"), all.folders)
        assertEquals(setOf("one.jpg", "two.mp4"), all.files)
        assertEquals(0, LocalBrowserSelection().size)
    }

    @Test fun destinationMustBeValidForEverySelectedItem() {
        val paths = setOf("A/X", "B/Y")
        assertFalse(localSelectionDestinationAllowed(paths, false, "", "A/X/Sub", false))
        assertFalse(localSelectionDestinationAllowed(paths, false, "", "B/Y", true))
        assertFalse(localSelectionDestinationAllowed(paths, false, "", "A", true))
        assertTrue(localSelectionDestinationAllowed(paths, false, "", "A", false))
        assertTrue(localSelectionDestinationAllowed(paths, false, "", "C", true))
        assertFalse(localSelectionDestinationAllowed(paths, true, "C", "C", true))
        assertTrue(localSelectionDestinationAllowed(paths, true, "C", "C", false))
        assertFalse(localSelectionDestinationAllowed(paths, true, "C", "../bad", false))
    }
}
