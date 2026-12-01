package com.fbb.pickup.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 宽松解析（不依赖 AD 结构，直接扫 02 15 标记）。
 * 定制系统（鸿蒙）上报格式可能不标准，这一层是兜底。
 */
class LooseParseTest {

    @Test
    fun `标准广播字节也能宽松解出来`() {
        val f = requireNotNull(IBeaconParser.parseLoose(REAL_ADVERTISEMENT))
        assertEquals(REAL_UUID, f.uuid)
        assertEquals(REAL_MAJOR, f.major)
        assertEquals(REAL_MINOR, f.minor)
        assertEquals(-61, f.txPower)
    }

    @Test
    fun `前面有垃圾 AD 结构也能捞出来`() {
        // 模拟系统把长度写错 / 塞了未知结构的情况
        val junk = hex("07 01 04 00 FF 00 00 00") + REAL_ADVERTISEMENT
        val f = requireNotNull(IBeaconParser.parseLoose(junk))
        assertEquals(REAL_MAJOR, f.major)
        assertEquals(REAL_MINOR, f.minor)
    }

    @Test
    fun `厂商段前面多一个 type 字节也能解出来`() {
        val f = requireNotNull(IBeaconParser.parseLoose(hex("FF") + REAL_PAYLOAD))
        assertEquals(REAL_UUID, f.uuid)
    }

    @Test
    fun `没有 02 15 标记时返回 null`() {
        assertNull(IBeaconParser.parseLoose(hex("02 01 06 1A FF 4C 00 01 02 03")))
        assertNull(IBeaconParser.parseLoose(ByteArray(0)))
    }

    @Test
    fun `长度不够时返回 null`() {
        assertNull(IBeaconParser.parseLoose(hex("02 15 01 12 23")))
    }
}
