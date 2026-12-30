package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Test

class PillTabsTest {
    @Test fun tabsStayEvenWhenAllLabelsFit() {
        val rows = pillTabRows(336, minimums = listOf(108, 57, 92), preferred = listOf(108, 109, 92))
        assertEquals(listOf(PillTabRow(0..2, listOf(1f, 1f, 1f))), rows)
    }

    @Test fun aLongLabelGetsMoreRoomBeforeWrapping() {
        val row = pillTabRows(336, minimums = listOf(90, 95, 84), preferred = listOf(90, 150, 84)).single()
        assertEquals(listOf(94f, 154f, 88f), row.weights)
    }

    @Test fun wordsCanWrapBeforeAddingASecondRow() {
        val rows = pillTabRows(336, minimums = listOf(108, 57, 92), preferred = listOf(108, 160, 92))
        assertEquals(listOf(PillTabRow(0..2, listOf(1f, 1f, 1f))), rows)
    }

    @Test fun largeWordsMoveTheLastTabToASecondRow() {
        val rows = pillTabRows(336, minimums = listOf(174, 85, 145), preferred = listOf(174, 180, 145))
        assertEquals(listOf(0..1, 2..2), rows.map { it.tabs })
    }

    @Test fun aWideFirstTabCanHaveTheFirstRowToItself() {
        val rows = pillTabRows(210, minimums = listOf(130, 100, 100), preferred = listOf(130, 100, 100))
        assertEquals(listOf(0..0, 1..2), rows.map { it.tabs })
    }

    @Test fun twoTabsCanAlsoSplitAtLargeText() {
        val widths = listOf(175, 170)
        val rows = pillTabRows(336, minimums = widths, preferred = widths)
        assertEquals(listOf(0..0, 1..1), rows.map { it.tabs })
    }
}
