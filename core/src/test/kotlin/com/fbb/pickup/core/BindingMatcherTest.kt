package com.fbb.pickup.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BindingMatcherTest {

    private val frame = IBeaconFrame(REAL_UUID, REAL_MAJOR, REAL_MINOR, -61)
    private val macTarget = BeaconTarget.Mac(REAL_MAC)
    private val uuidTarget = BeaconTarget.IBeacon(REAL_UUID, REAL_MAJOR, REAL_MINOR)

    // ---- 地址归一化 ----

    @Test
    fun `地址归一化去空格转大写`() {
        assertEquals("D9:4B:54:01:1C:01", BindingMatcher.normalizeMac(" d9:4b:54:01:1c:01 "))
    }

    @Test
    fun `地址读不到时归一化返回 null`() {
        assertNull(BindingMatcher.normalizeMac(null))
        assertNull(BindingMatcher.normalizeMac("   "))
    }

    // ---- MAC 模式（本 App 唯一的绑定方式）----

    @Test
    fun `MAC 模式大小写无关`() {
        assertTrue(BindingMatcher.matches(macTarget, null, REAL_MAC.lowercase()))
        assertTrue(BindingMatcher.matches(macTarget, null, REAL_MAC))
    }

    @Test
    fun `MAC 模式解不出 iBeacon 帧照样命中`() {
        assertTrue(BindingMatcher.matches(macTarget, null, REAL_MAC))
    }

    @Test
    fun `MAC 模式读不到地址不命中`() {
        assertFalse(BindingMatcher.matches(macTarget, frame, null))
    }

    @Test
    fun `MAC 模式不认邻居的地址`() {
        assertFalse(BindingMatcher.matches(macTarget, null, "AA:BB:CC:DD:EE:FF"))
    }

    // ---- iBeacon 模式（历史绑定兼容）----

    @Test
    fun `iBeacon 模式帧匹配命中`() {
        assertTrue(BindingMatcher.matches(uuidTarget, frame, REAL_MAC))
    }

    @Test
    fun `iBeacon 模式帧解不出时退回已确认地址`() {
        assertTrue(BindingMatcher.matches(uuidTarget, null, REAL_MAC, knownMac = REAL_MAC))
        assertFalse(BindingMatcher.matches(uuidTarget, null, "AA:BB:CC:DD:EE:FF", knownMac = REAL_MAC))
    }

    @Test
    fun `iBeacon 模式既无帧也无确认地址不命中`() {
        assertFalse(BindingMatcher.matches(uuidTarget, null, REAL_MAC))
        assertFalse(BindingMatcher.matches(uuidTarget, null, null))
    }

    @Test
    fun `iBeacon 模式 minor 不符不命中`() {
        assertFalse(BindingMatcher.matches(uuidTarget, frame.copy(minor = 934), REAL_MAC))
    }

    // ---- 记住地址 ----

    @Test
    fun `MAC 模式确认地址`() {
        assertEquals(REAL_MAC, BindingMatcher.confirmMac(macTarget, null, REAL_MAC.lowercase()))
        assertNull(BindingMatcher.confirmMac(macTarget, null, "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun `iBeacon 模式只有帧匹配才认地址`() {
        assertEquals(REAL_MAC, BindingMatcher.confirmMac(uuidTarget, frame, REAL_MAC))
        assertNull(BindingMatcher.confirmMac(uuidTarget, frame.copy(minor = 934), REAL_MAC))
        assertNull(BindingMatcher.confirmMac(uuidTarget, null, REAL_MAC))
    }
}
