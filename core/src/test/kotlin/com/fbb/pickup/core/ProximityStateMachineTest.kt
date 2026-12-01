package com.fbb.pickup.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProximityStateMachineTest {

    private val cfg = ProximityConfig(
        warnMeters = 50.0,
        closeMeters = 15.0,
        hysteresisMeters = 5.0,
        hitCount = 2,
        missCount = 3,
        cooldownMs = 60_000L,
        staleTimeoutMs = 8_000L,
    )

    @Test
    fun `连续命中 hitCount 次才升级档位`() {
        val m = ProximityStateMachine(cfg)
        assertNull(m.onSample(0, -70, 45.0))
        assertEquals(ProximityTier.FAR, m.tier)
        val ev = m.onSample(1000, -70, 45.0)
        assertNotNull(ev)
        assertEquals(ProximityTier.MID, m.tier)
        assertTrue(ev is ProximityEvent.TierChanged && ev.to == ProximityTier.MID)
    }

    @Test
    fun `迟滞带内不降档`() {
        val m = ProximityStateMachine(cfg)
        m.onSample(0, -70, 45.0)
        m.onSample(1000, -70, 45.0)
        assertEquals(ProximityTier.MID, m.tier)
        m.onSample(2000, -72, 52.0)
        m.onSample(3000, -72, 52.0)
        m.onSample(4000, -72, 52.0)
        assertEquals(ProximityTier.MID, m.tier)
        m.onSample(5000, -75, 56.0)
        m.onSample(6000, -75, 56.0)
        val ev = m.onSample(7000, -75, 56.0)
        assertNotNull(ev)
        assertEquals(ProximityTier.FAR, m.tier)
    }

    @Test
    fun `冷却期内同档位不重复提醒`() {
        val m = ProximityStateMachine(cfg)
        m.onSample(0, -70, 45.0)
        m.onSample(1000, -70, 45.0)
        repeat(3) { m.onSample(2000L + it * 1000, -95, 80.0) }
        assertEquals(ProximityTier.FAR, m.tier)
        m.onSample(10000, -70, 45.0)
        assertNull(m.onSample(11000, -70, 45.0))
        assertEquals(ProximityTier.MID, m.tier)
    }

    @Test
    fun `冷却期结束后同档位可以再提醒`() {
        val m = ProximityStateMachine(cfg)
        m.onSample(0, -70, 45.0)
        m.onSample(1000, -70, 45.0)
        repeat(3) { m.onSample(2000L + it * 1000, -95, 80.0) }
        m.onSample(70000, -70, 45.0)
        val ev = m.onSample(71000, -70, 45.0)
        assertNotNull(ev)
        assertTrue(ev is ProximityEvent.TierChanged && ev.to == ProximityTier.MID)
    }

    @Test
    fun `超时没广播判失联`() {
        val m = ProximityStateMachine(cfg)
        m.onSample(0, -45, 2.0)
        m.onSample(1000, -45, 2.0)
        assertEquals(ProximityTier.NEAR, m.tier)
        assertNull(m.checkStale(5000))
        val ev = m.checkStale(9001)
        assertNotNull(ev)
        assertTrue(ev is ProximityEvent.Lost)
        assertEquals(ProximityTier.FAR, m.tier)
    }

    @Test
    fun `从 FAR 直接跳到 NEAR 也可以`() {
        val m = ProximityStateMachine(cfg)
        m.onSample(0, -45, 2.0)
        val ev = m.onSample(1000, -45, 2.0)
        assertNotNull(ev)
        assertEquals(ProximityTier.NEAR, m.tier)
    }
}
