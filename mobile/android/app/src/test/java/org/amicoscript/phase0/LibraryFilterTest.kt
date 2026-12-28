package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFilterTest {
    private val clips = listOf("a", "b", "c", "d")
    private val library = LibraryOrganization(listOf(Folder("f", "Interviste"), Folder("g", "Vuota")), mapOf("a" to "f", "b" to "f", "c" to "f"),
        mapOf("a" to listOf("citazioni", "porto"), "b" to listOf("porto"), "c" to listOf("prova"), "d" to listOf("porto")))
    private val folder = LibraryPlace("f")
    private fun shown(filter: LibraryFilter) = clips.filter { library.includes(filter, it) }

    @Test fun tagsNarrowThePlaceTheyAreChosenIn() {
        assertEquals(clips, shown(LibraryFilter()))
        assertEquals(listOf("a", "b", "c"), shown(LibraryFilter(folder)))
        assertEquals(listOf("d"), shown(LibraryFilter(LibraryPlace(null))))
        assertEquals(listOf("a", "b", "d"), shown(LibraryFilter(tags = listOf("porto"))))
        assertEquals(listOf("a", "b"), shown(LibraryFilter(folder, listOf("porto"))))
        assertEquals(listOf("a"), shown(LibraryFilter(folder, listOf("porto", "citazioni"))))
    }

    @Test fun everyOfferedTagLeavesItsCount() {
        for (filter in listOf(LibraryFilter(), LibraryFilter(folder), LibraryFilter(folder, listOf("porto")))) {
            for ((tag, left) in library.tagChoices(filter, clips)) {
                assertTrue(left > 0)
                assertEquals(left, shown(if (tag in filter.tags) filter else filter.toggle(tag)).size)
            }
        }
        assertEquals(listOf("porto" to 2, "citazioni" to 1), library.tagChoices(LibraryFilter(folder, listOf("porto")), clips))
        assertTrue(library.tagChoices(LibraryFilter(LibraryPlace("g")), clips).isEmpty())
    }

    @Test fun aChosenTagCanAlwaysBeTakenOff() {
        val none = LibraryFilter(folder, listOf("porto", "prova"))
        assertEquals(setOf("porto" to 0, "prova" to 0), library.tagChoices(none, clips).toSet())
        assertEquals(listOf("prova"), none.toggle("porto").tags)
    }

    @Test fun deletedFoldersAndTagsLeaveTheFilter() {
        assertEquals(LibraryFilter(tags = listOf("porto")), library.kept(LibraryFilter(LibraryPlace("gone"), listOf("porto", "gone"))))
        val unfiled = LibraryFilter(LibraryPlace(null))
        assertEquals(unfiled, library.kept(unfiled))
        assertFalse(library.includes(LibraryFilter(LibraryPlace("g")), "a"))
    }
}
