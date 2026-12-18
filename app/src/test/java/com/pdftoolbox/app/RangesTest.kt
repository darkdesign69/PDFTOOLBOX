package com.pdftoolbox.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RangesTest {
    @Test fun blankMeansAll() = assertEquals(listOf(1, 2, 3), parsePages("", 3))
    @Test fun rangesAndSingles() = assertEquals(listOf(1, 2, 3, 5), parsePages("1-3, 5", 5))
    @Test fun orderAndRepeatsKept() = assertEquals(listOf(3, 1, 1), parsePages("3,1,1", 3))
    @Test fun descendingRange() = assertEquals(listOf(3, 2, 1), parsePages("3-1", 3))
    @Test fun groups() = assertEquals(listOf(listOf(1, 2), listOf(3)), parseGroups("1-2,3", 3))
    @Test fun outOfRangeRejected() { assertThrows(IllegalArgumentException::class.java) { parsePages("4", 3) } }
    @Test fun junkRejected() { assertThrows(IllegalArgumentException::class.java) { parsePages("a-b", 3) } }
}
