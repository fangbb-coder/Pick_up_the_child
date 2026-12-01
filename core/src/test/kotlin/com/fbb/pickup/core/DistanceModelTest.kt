package com.fbb.pickup.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10

class DistanceModelTest {

    @Test
    fun `两点法反解出路径损耗指数`() {
        val m = DistanceModel.fitTwoPoints(1.0, -40, 10.0, -60)
        assertNotNull(m)
        requireNotNull(m)
        assertEquals(-40, m.measuredPowerDbm)
        assertEquals(2.0, m.pathLossExponent, 0.01)
        assertEquals(10.0, m.distanceMeters(-60), 0.1)
    }

    @Test
    fun `多点最小二乘拟合能还原已知模型`() {
        // 用 A=-50、n=1.8 造点：距离取 10 的整数次幂，RSSI 正好落在直线上
        val distances = listOf(1.0, Math.pow(10.0, 0.5), 10.0, Math.pow(10.0, 1.5))
        val samples = distances.map { d -> d to (-50 - 18 * log10(d)).toInt() }
        val m = requireNotNull(DistanceModel.fit(samples))
        assertEquals(-50, m.measuredPowerDbm)
        assertEquals(1.8, m.pathLossExponent, 0.01)
    }

    @Test
    fun `真实场景样本拟合出的指数落在合理区间`() {
        val m = requireNotNull(DistanceModel.fit(listOf(1.0 to -50, 5.0 to -60, 10.0 to -64, 20.0 to -68)))
        assertEquals(-50, m.measuredPowerDbm)
        assertTrue(m.pathLossExponent in 1.2..2.0)
    }

    @Test
    fun `样本不足返回 null`() {
        assertTrue(DistanceModel.fit(listOf(1.0 to -50)) == null)
        assertTrue(DistanceModel.fit(emptyList()) == null)
    }

    @Test
    fun `距离被夹在合理区间`() {
        val m = DistanceModel(-61, 2.2)
        assertEquals(0.3, m.distanceMeters(0), 0.001)
        assertEquals(300.0, m.distanceMeters(-120), 0.001)
        assertTrue(m.distanceMeters(10).isNaN())
    }

    @Test
    fun `默认模型下 RSSI 与距离单调`() {
        val m = DistanceModel(-61, 2.2)
        assertTrue(m.distanceMeters(-50) < m.distanceMeters(-70))
        assertTrue(m.distanceMeters(-70) < m.distanceMeters(-90))
    }
}
