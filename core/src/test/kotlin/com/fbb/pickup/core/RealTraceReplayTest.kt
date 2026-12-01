package com.fbb.pickup.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 回放 2026-11-30 真实采集的 RSSI 轨迹（EW-BCN05L，含真实关机静默窗口）。
 * 这是唯一能证明失联判定在真实数据上成立的测试。
 */
class RealTraceReplayTest {

    private data class Row(val tsMs: Long, val rssi: Int, val uuid: String, val mm: String)

    private fun load(): List<Row> {
        val f = File("src/test/resources/trace/ew-bcn05l-20261130.csv")
        assertTrue("缺少轨迹夹具: " + f.absolutePath, f.exists())
        return f.readLines().drop(1).filter { it.isNotBlank() }.map { line ->
            val p = line.split(',')
            Row((p[0].toDouble() * 1000.0).toLong(), p[3].trim().toInt(), p[4].trim(), p[5].trim())
        }
    }

    @Test
    fun `真实轨迹里信标身份全程一致`() {
        val rows = load()
        assertTrue(rows.size > 500)
        assertEquals(listOf(REAL_UUID), rows.map { it.uuid }.distinct())
        assertEquals(listOf("$REAL_MAJOR:$REAL_MINOR"), rows.map { it.mm }.distinct())
    }

    @Test
    fun `真实关机窗口触发失联判定`() {
        val rows = load()
        val machine = ProximityStateMachine(ProximityConfig(staleTimeoutMs = 8_000))
        var lostAt: Long? = null
        var lastSeen = 0L
        var maxGap = 0L
        rows.forEach { r ->
            if (r.rssi in -120..0) {
                maxGap = maxOf(maxGap, r.tsMs - lastSeen)
                lastSeen = r.tsMs
                machine.onSample(r.tsMs, r.rssi, 1.0)
            }
            machine.checkStale(r.tsMs)?.let { if (it is ProximityEvent.Lost) lostAt = r.tsMs }
        }
        assertTrue("真实轨迹应存在超过 8 秒的静默窗口", maxGap > 8_000)
        assertNotNull("静默窗口内应判定失联", lostAt)
    }

    @Test
    fun `负 127 哨兵被过滤 不污染滤波`() {
        val rows = load()
        val filter = RssiFilter()
        rows.forEach { filter.add(it.tsMs, it.rssi) }
        assertTrue("轨迹里应有 -127 哨兵", filter.invalidCount > 0)
        assertTrue(filter.validCount > 500)
        assertTrue("滤波后 RSSI 应在合理范围", (filter.smoothed() ?: -127) in -120..0)
    }
}
