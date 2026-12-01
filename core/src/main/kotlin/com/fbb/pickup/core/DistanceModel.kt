package com.fbb.pickup.core

import kotlin.math.log10
import kotlin.math.pow

/**
 * 对数距离模型：rssi = A - 10 * n * log10(d)
 *
 *  - A：1 米处的参考 RSSI（iBeacon 广播里的 tx power 字节就是它，但最好现场标定）
 *  - n：路径损耗指数。自由空间约 2.0，穿墙或人体遮挡约 2.2 到 3.0
 *
 * 注意：绝对 RSSI 阈值不可跨设备移植，n 和 A 必须在这台手机加这个信标上标定。
 */
data class DistanceModel(
    val measuredPowerDbm: Int = -61,
    val pathLossExponent: Double = 2.2,
) {

    fun distanceMeters(rssi: Int): Double {
        if (rssi !in -120..0) return Double.NaN
        val n = pathLossExponent.coerceIn(1.0, 4.0)
        val d = 10.0.pow((measuredPowerDbm - rssi) / (10.0 * n))
        return d.coerceIn(0.3, 300.0)
    }

    companion object {

        /** 用「已知距离 + 对应 RSSI」样本做最小二乘拟合，样本不足返回 null */
        fun fit(samples: List<Pair<Double, Int>>): DistanceModel? {
            val pts = samples.filter { it.first > 0.0 && it.second in -120..0 }
            if (pts.size < 2) return null
            val xs = pts.map { log10(it.first) }
            val ys = pts.map { it.second.toDouble() }
            val xBar = xs.average()
            val yBar = ys.average()
            var num = 0.0
            var den = 0.0
            for (i in pts.indices) {
                num += (xs[i] - xBar) * (ys[i] - yBar)
                den += (xs[i] - xBar) * (xs[i] - xBar)
            }
            if (den == 0.0) return null
            val slope = num / den
            val intercept = yBar - slope * xBar
            val exponent = (-slope / 10.0).coerceIn(1.0, 4.0)
            return DistanceModel(Math.round(intercept).toInt(), exponent)
        }

        /** 两点法：1 米处 + 已知远处各一条 */
        fun fitTwoPoints(
            distance1: Double,
            rssi1: Int,
            distance2: Double,
            rssi2: Int,
        ): DistanceModel? = fit(listOf(distance1 to rssi1, distance2 to rssi2))
    }
}
