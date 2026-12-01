package com.fbb.pickup.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用 2026-11-30 真实采集的 EW-BCN05L 广播字节钉死解析行为 */
class IBeaconParserTest {

    @Test
    fun `厂商数据段解析出正确的 uuid major minor tx`() {
        val frame = IBeaconParser.parseManufacturerData(REAL_PAYLOAD)
        assertNotNull(frame)
        requireNotNull(frame)
        assertEquals(REAL_UUID, frame.uuid)
        assertEquals(REAL_MAJOR, frame.major)
        assertEquals(REAL_MINOR, frame.minor)
        assertEquals(-61, frame.txPower)
    }

    @Test
    fun `major minor 必须按大端解析`() {
        val frame = requireNotNull(IBeaconParser.parseManufacturerData(REAL_PAYLOAD))
        // 小端读法会得到 8270:42243，这是历史上绑定永远匹配不上的根因
        val littleMajor = ((frame.major and 0xFF) shl 8) or ((frame.major and 0xFF00) shr 8)
        val littleMinor = ((frame.minor and 0xFF) shl 8) or ((frame.minor and 0xFF00) shr 8)
        assertTrue(littleMajor != frame.major)
        assertTrue(littleMinor != frame.minor)
        assertEquals(20000, frame.major)
        assertEquals(933, frame.minor)
    }

    @Test
    fun `带 AD type 字节的厂商段也能解析`() {
        val frame = IBeaconParser.parseManufacturerData(
            hex("FF 02 15 01 12 23 34 45 56 67 78 89 9A AB BC CD DE EF F0 4E 20 03 A5 C3")
        )
        assertNotNull(frame)
        requireNotNull(frame)
        assertEquals(REAL_MAJOR, frame.major)
        assertEquals(REAL_MINOR, frame.minor)
    }

    @Test
    fun `遍历完整广播帧能解析出 iBeacon`() {
        val frame = IBeaconParser.parseScanRecord(REAL_ADVERTISEMENT)
        assertNotNull(frame)
        requireNotNull(frame)
        assertEquals(REAL_UUID, frame.uuid)
        assertEquals(REAL_MAJOR, frame.major)
        assertEquals(REAL_MINOR, frame.minor)
        assertEquals(-61, frame.txPower)
    }

    @Test
    fun `单独解析 AD 结构也能解析`() {
        val frame = IBeaconParser.parseScanRecord(REAL_AD_STRUCT)
        assertNotNull(frame)
        requireNotNull(frame)
        assertEquals(REAL_MINOR, frame.minor)
    }

    @Test
    fun `长度不足的载荷返回 null`() {
        assertNull(IBeaconParser.parseManufacturerData(hex("02 15 01 12 23 34")))
        assertNull(IBeaconParser.parseManufacturerData(ByteArray(0)))
    }

    @Test
    fun `非 iBeacon 的 Apple 厂商数据返回 null`() {
        assertNull(
            IBeaconParser.parseManufacturerData(
                hex("01 16 4C 00 07 10 11 12 13 14 15 16 17 18 19 1A 1B 1C 1D 1E 1F 20")
            )
        )
    }

    @Test
    fun `长度门槛常量正确`() {
        assertEquals(26, IBeaconParser.AD_STRUCT_MIN_LEN)
        assertEquals(23, IBeaconParser.PAYLOAD_LEN)
    }
}
