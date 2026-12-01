package com.fbb.pickup.core

import kotlin.math.exp

/**
 * RSSI 滤波：按时间窗而不是按样本数。
 *
 * 为什么要按时间：广播间隔不同的信标，固定样本数会得到完全不同的延迟
 * （1s 间隔 + 10 个样本 = 10 秒才判「到达」）。这里用「中值窗 + 时间常数 EMA」，
 * 延迟与广播间隔解耦。
 *
 * 脏数据过滤：RSSI == -127 是「本轮没收到」哨兵，RSSI > 0 是垃圾值，一律丢弃。
 */
class RssiFilter(
    private val medianWindowMs: Long = 2_500L,
    private val emaTauMs: Long = 4_000L,
) {

    private data class Sample(val tsMs: Long, val rssi: Int)

    private val samples = ArrayDeque<Sample>()
    private var ema: Double? = null
    private var lastTs: Long = 0L

    var validCount: Int = 0; private set
    var invalidCount: Int = 0; private set

    /** 返回 true 表示这条样本有效并被采纳 */
    fun add(tsMs: Long, rssi: Int): Boolean {
        if (rssi !in -120..0) {
            invalidCount++
            return false
        }
        validCount++
        samples.addLast(Sample(tsMs, rssi))
        evictOld(tsMs)
        val alpha = alpha(tsMs)
        ema = if (ema == null) rssi.toDouble() else ema!! + alpha * (rssi - ema!!)
        lastTs = tsMs
        return true
    }

    /** 中值（窗口内样本的中间值，去毛刺） */
    fun median(): Int? {
        if (samples.isEmpty()) return null
        val arr = samples.map { it.rssi }.sorted()
        return arr[arr.size / 2]
    }

    /** 平滑后的 RSSI（时间常数 EMA） */
    fun smoothed(): Int? = ema?.let { Math.round(it).toInt() }

    fun latest(): Int? = samples.lastOrNull()?.rssi

    fun reset() {
        samples.clear()
        ema = null
        lastTs = 0L
        validCount = 0
        invalidCount = 0
    }

    private fun evictOld(nowMs: Long) {
        while (samples.isNotEmpty() && nowMs - samples.first().tsMs > medianWindowMs) {
            samples.removeFirst()
        }
    }

    private fun alpha(tsMs: Long): Double {
        if (ema == null) return 1.0
        val dt = (tsMs - lastTs).coerceAtLeast(1L)
        return 1.0 - exp(-dt.toDouble() / emaTauMs.toDouble())
    }
}
