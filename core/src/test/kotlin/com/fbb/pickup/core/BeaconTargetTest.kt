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
    fun `解析 UUID 加 major minor 模式`() {
        val t = BeaconTarget.parse("$REAL_UUID:$REAL_MAJOR:$REAL_MINOR")
        assertTrue(t is BeaconTarget.IBeacon)
        val ib = t as BeaconTarget.IBeacon
        assertEquals(REAL_UUID, ib.uuid)
        assertEquals(REAL_MAJOR, ib.major)
        assertEquals(REAL_MINOR, ib.minor)
        assertTrue(ib.isFullyQualified)
    }

    @Test
    fun `解析无连字符的 UUID`() {
        val t = BeaconTarget.parse("0112233445566778899aabbccddeeff0:20000:933")
        assertTrue(t is BeaconTarget.IBeacon)
        assertEquals(REAL_UUID, (t as BeaconTarget.IBeacon).uuid)
    }

    @Test
    fun `只填 UUID 时 major minor 为空`() {
        val t = BeaconTarget.parse(REAL_UUID) as BeaconTarget.IBeacon
        assertNull(t.major)
        assertNull(t.minor)
        assertFalse(t.isFullyQualified)
    }

    @Test
    fun `写全三段才匹配自己的信标`() {
        val t = requireNotNull(BeaconTarget.parse("$REAL_UUID:$REAL_MAJOR:$REAL_MINOR"))
        assertTrue(t.matches(frame, REAL_MAC))
        assertFalse(t.matches(frame.copy(minor = 934), REAL_MAC))
        assertFalse(t.matches(frame.copy(uuid = "E2C56DB5-DFFB-48D2-B060-D0F5A71096E0"), REAL_MAC))
        assertFalse(t.matches(null, REAL_MAC))
    }

    @Test
    fun `只填 UUID 会匹配所有同 UUID 信标 这是已知的撞车风险`() {
        val t = requireNotNull(BeaconTarget.parse(REAL_UUID))
        assertTrue(t.matches(frame.copy(minor = 999), REAL_MAC))
    }

    @Test
    fun `MAC 模式只比地址`() {
        val t = requireNotNull(BeaconTarget.parse(REAL_MAC))
        assertTrue(t.matches(null, REAL_MAC))
        assertTrue(t.matches(null, REAL_MAC.lowercase()))
        assertFalse(t.matches(null, "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun `序列化后能原样解析回来`() {
        listOf(
            REAL_MAC,
            "$REAL_UUID:$REAL_MAJOR:$REAL_MINOR",
            "$REAL_UUID:$REAL_MAJOR",
            REAL_UUID,
        ).forEach { raw ->
            val t = requireNotNull(BeaconTarget.parse(raw))
            val again = requireNotNull(BeaconTarget.parse(t.serialize()))
            assertEquals(t, again)
        }
    }

    @Test
    fun `非法绑定串返回 null`() {
        assertNull(BeaconTarget.parse(""))
        assertNull(BeaconTarget.parse("not-a-uuid"))
        assertNull(BeaconTarget.parse("D9:4B:54:01:1C"))
    }
}
