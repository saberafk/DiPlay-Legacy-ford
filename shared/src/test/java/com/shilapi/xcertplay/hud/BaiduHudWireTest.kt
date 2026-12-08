package com.shilapi.xcertplay.hud

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Frame layout and the wording of the tip line; both are read by the instrument app as bytes. */
class BaiduHudWireTest {
    @Test fun frameIsLengthThenBodyThenCrLf() {
        val frame = BaiduHudWire.frame("abc")
        assertArrayEquals(byteArrayOf(0, 0, 0, 3, 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(), 0x0D, 0x0A), frame)
    }

    @Test fun lengthIsBigEndianAndRoundTrips() {
        val body = "x".repeat(300)
        val frame = BaiduHudWire.frame(body)
        assertEquals(300, BaiduHudWire.lengthOf(frame))
        assertEquals(306, frame.size)
        // The same value written into the middle of a larger buffer must be read at the offset.
        val padded = ByteArray(4) + frame
        assertEquals(300, BaiduHudWire.lengthOf(padded, 4))
    }

    @Test fun portsStartWithThePrimaryOne() {
        assertEquals(9293, BaiduHudWire.NAVIGATION_PORTS.first())
        assertEquals(listOf(9293, 9394, 9410) + (54321..54326), BaiduHudWire.NAVIGATION_PORTS)
    }

    @Test fun tipsReadLikeTheInstrumentAppExpects() {
        assertEquals("120米后", BaiduHudWire.tips(120, ""))
        assertEquals("120米后进入人民路", BaiduHudWire.tips(120, "人民路"))
        assertEquals("沿人民路 行驶", BaiduHudWire.tips(0, "人民路"))
        assertEquals("", BaiduHudWire.tips(0, " "))
    }

    @Test fun iconNamesCarryThePngSuffix() {
        assertEquals("", BaiduHudWire.iconOf(""))
        assertEquals("turn_left.png", BaiduHudWire.iconOf("turn_left"))
    }
}
