package com.fbb.pickup.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BeaconTargetTest {

    private val frame = IBeaconFrame(REAL_UUID, REAL_MAJOR, REAL_MINOR, -61)

    @Test
    fun `解析 MAC 模式`() {
        val t = BeaconTarget.parse(REAL_MAC)
        assertTrue(t is BeaconTarget.Mac)
        assertEquals(REAL_MAC, (t as BeaconTarget.Mac).mac)
    }

    @Test
    fun `MAC 解析忽略大小写与首尾空格`() {
        val t = requireNotNull(BeaconTarget.parse("  " + REAL_MAC.lowercase() + "  "))
        assertEquals(REAL_MAC, (t as BeaconTarget.Mac).mac)
    }

    @Test
    fun `UUID 绑定串不再被接受`() {
        // 这块信标的 iBeacon 厂商段在扫描响应里，本机公开 API 解析不出来，
        // UUID + major + minor 绑上去永远不会命中 —— 所以新建绑定只认 MAC。
        assertNull(BeaconTarget.parse(REAL_UUID))
        assertNull(BeaconTarget.parse("$REAL_UUID:$REAL_MAJOR:$REAL_MINOR"))
        assertNull(BeaconTarget.parse("0112233445566778899aabbccddeeff0:20000:933"))
    }

    @Test
    fun `MAC 模式只比地址`() {
        val t = requireNotNull(BeaconTarget.parse(REAL_MAC))
        assertTrue(t.matches(null, REAL_MAC))
        assertTrue(t.matches(null, REAL_MAC.lowercase()))
        assertFalse(t.matches(null, "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun `MAC 序列化后能原样解析回来`() {
        val t = requireNotNull(BeaconTarget.parse(REAL_MAC))
        val again = requireNotNull(BeaconTarget.parse(t.serialize()))
        assertEquals(t, again)
    }

    @Test
    fun `旧绑定串仍能读回来 但不会被当成新绑定`() {
        val legacy = requireNotNull(BeaconTarget.parseStored("$REAL_UUID:$REAL_MAJOR:$REAL_MINOR"))
        assertTrue(legacy is BeaconTarget.IBeacon)
        assertEquals("$REAL_UUID:$REAL_MAJOR:$REAL_MINOR", legacy.serialize())
        assertNull(BeaconTarget.parse(legacy.serialize()))
    }

    @Test
    fun `非法绑定串返回 null`() {
        assertNull(BeaconTarget.parse(""))
        assertNull(BeaconTarget.parse("not-a-uuid"))
        assertNull(BeaconTarget.parse("D9:4B:54:01:1C"))
    }
}
