package com.fbb.pickup.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RssiFilterTest {

    @Test
    fun `哨兵值和垃圾值被丢弃`() {
        val f = RssiFilter()
        assertFalse(f.add(0, -127))
        assertFalse(f.add(0, 10))
        assertFalse(f.add(0, -200))
        assertEquals(3, f.invalidCount)
        assertEquals(0, f.validCount)
        assertNull(f.smoothed())
        assertTrue(f.add(0, -55))
        assertEquals(1, f.validCount)
        assertEquals(-55, f.smoothed())
    }

    @Test
    fun `中值滤掉毛刺`() {
        val f = RssiFilter(medianWindowMs = 10_000, emaTauMs = 10_000)
        listOf(-60, -60, -20, -60, -60).forEachIndexed { i, r -> f.add(i * 100L, r) }
        assertEquals(-60, f.median())
    }

    @Test
    fun `窗口外的样本被淘汰`() {
        val f = RssiFilter(medianWindowMs = 1000, emaTauMs = 10_000)
        f.add(0, -80)
        f.add(500, -70)
        f.add(2000, -50)
        assertEquals(-50, f.median())
    }

    @Test
    fun `恒定输入平滑后等于原值`() {
        val f = RssiFilter(medianWindowMs = 5000, emaTauMs = 4000)
        var ts = 0L
        repeat(10) { ts += 1000; f.add(ts, -42) }
        assertEquals(-42, f.smoothed())
    }

    @Test
    fun `EMA 从旧值逐步收敛到新值`() {
        val f = RssiFilter(medianWindowMs = 5000, emaTauMs = 4000)
        var ts = 0L
        ts += 1000
        f.add(ts, -60) // 先记一个旧值
        val values = mutableListOf<Int>()
        repeat(6) {
            ts += 1000
            f.add(ts, -30)
            values.add(f.smoothed()!!)
        }
        assertTrue("EMA 应单调上升: $values", values.zipWithNext().all { it.second > it.first })
        assertTrue("不应越过新值: $values", values.all { it <= -30 })
    }
}
