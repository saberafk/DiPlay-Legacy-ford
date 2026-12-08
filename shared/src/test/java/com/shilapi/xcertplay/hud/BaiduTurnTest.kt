package com.shilapi.xcertplay.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Apple -> instrument icon table; a wrong row shows the driver the wrong arrow. */
class BaiduTurnTest {
    @Test fun mappedTypesKeepTheirIcon() {
        assertEquals(10, BaiduTurn.code(7))
        assertEquals(10, BaiduTurn.code(28))
        assertEquals(10, BaiduTurn.code(46))
        assertEquals(0, BaiduTurn.code(4))
        assertEquals(0, BaiduTurn.code(18))
        assertEquals(0, BaiduTurn.code(19))
        assertEquals(0, BaiduTurn.code(26))
        assertEquals(3, BaiduTurn.code(2))
        assertEquals(7, BaiduTurn.code(1))
        assertEquals(7, BaiduTurn.code(20))
        assertEquals(7, BaiduTurn.code(47))
        assertEquals(8, BaiduTurn.code(13))
        assertEquals(8, BaiduTurn.code(22))
        assertEquals(8, BaiduTurn.code(49))
        assertEquals(8, BaiduTurn.code(52))
        assertEquals(9, BaiduTurn.code(6))
        assertEquals(2, BaiduTurn.code(14))
        assertEquals(2, BaiduTurn.code(21))
        assertEquals(2, BaiduTurn.code(23))
        assertEquals(2, BaiduTurn.code(48))
        assertEquals(2, BaiduTurn.code(50))
        assertEquals(2, BaiduTurn.code(53))
        assertEquals(24, BaiduTurn.code(10))
        assertEquals(24, BaiduTurn.code(12))
        assertEquals(24, BaiduTurn.code(24))
        assertEquals(24, BaiduTurn.code(25))
        assertEquals(24, BaiduTurn.code(27))
    }

    @Test fun unmappedTypesFallBackToStraight() {
        assertEquals(1, BaiduTurn.code(99))
        assertEquals(1, BaiduTurn.code(0))
        assertFalse(BaiduTurn.isKnown(99))
        assertFalse(BaiduTurn.isKnown(0))
    }

    @Test fun everyKnownTypeMapsToANamedIcon() {
        for (apple in 0..120) {
            if (!BaiduTurn.isKnown(apple)) continue
            val name = BaiduTurn.name(BaiduTurn.code(apple))
            assertTrue("type " + apple + " has no icon name", name.isNotEmpty())
        }
    }

    @Test fun iconNamesExistOnlyForMappedCodes() {
        val named = (0..200).filter { BaiduTurn.name(it).isNotEmpty() }
        assertEquals(listOf(0, 1, 2, 3, 7, 8, 9, 10, 24), named)
        assertEquals("turn_dest", BaiduTurn.name(24))
        assertEquals("", BaiduTurn.name(99))
    }
}
