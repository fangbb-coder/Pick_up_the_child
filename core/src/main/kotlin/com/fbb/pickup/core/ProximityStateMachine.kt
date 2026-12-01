package com.fbb.pickup.core

/** 三档接近度 */
enum class ProximityTier(val level: Int) {
    FAR(0),
    MID(1),
    NEAR(2);

    val label: String
        get() = when (this) {
            FAR -> "较远"
            MID -> "接近中"
            NEAR -> "已到附近"
        }
}

data class ProximityConfig(
    /**
     * 预警档边界：进入这个距离算「接近」。
     *
     * 默认 20m 而不是 50m：按 A=-61dBm、n=2.2 反算，
     * 50m 对应 -98.4dBm（多数手机接收不到），20m 对应 -89.6dBm（留 5dB 余量）。
     * 预警档设成物理上收不到的阈值，等于永远不会触发。
     */
    val warnMeters: Double = 20.0,
    /** 到达档边界 */
    val closeMeters: Double = 15.0,
    /** 迟滞带，防止在边界反复抖动 */
    val hysteresisMeters: Double = 5.0,
    /** 连续命中几次才升级档位 */
    val hitCount: Int = 2,
    /** 连续低于多少次才降档 */
    val missCount: Int = 3,
    /** 同一档位的重复提醒冷却时间 */
    val cooldownMs: Long = 60_000L,
    /** 多久没收到广播算「信标失联」 */
    val staleTimeoutMs: Long = 8_000L,
)

sealed interface ProximityEvent {
    data class TierChanged(
        val from: ProximityTier,
        val to: ProximityTier,
        val distanceMeters: Double,
        val rssi: Int,
        val tsMs: Long,
    ) : ProximityEvent

    data class Lost(val lastDistanceMeters: Double?, val tsMs: Long) : ProximityEvent
}

/**
 * 接近度判定：迟滞双阈值 + 连续命中计数 + 冷却期 + 失联超时。
 *
 * 与固件版 arrival_detector 同思路，差别是这里按时间而不是样本数做窗口，
 * 并且分成三档而不是两态。
 */
class ProximityStateMachine(private val config: ProximityConfig) {

    var tier: ProximityTier = ProximityTier.FAR; private set
    var lastDistanceMeters: Double? = null; private set
    var lastRssi: Int? = null; private set

    private var hitStreak = 0
    private var missStreak = 0
    private var lastSeenTs = 0L

    /** 每个目标档位各自的最近一次提醒时间：冷却期按档位分别计时，
     *  这样 FAR -> MID -> FAR -> MID 的抖动不会反复报「接近」 */
    private val lastAlertAt = HashMap<ProximityTier, Long>()

    fun onSample(tsMs: Long, rssi: Int, distanceMeters: Double): ProximityEvent? {
        lastSeenTs = tsMs
        lastRssi = rssi
        lastDistanceMeters = distanceMeters
        if (distanceMeters.isNaN()) return null

        val target = tierFor(distanceMeters, tier)
        if (target == tier) {
            hitStreak = 0
            missStreak = 0
            return null
        }
        if (target.level > tier.level) {
            hitStreak++
            missStreak = 0
            if (hitStreak < config.hitCount) return null
            val from = tier
            tier = target
            hitStreak = 0
            return emit(from, target, distanceMeters, rssi, tsMs)
        }
        missStreak++
        hitStreak = 0
        if (missStreak < config.missCount) return null
        val from = tier
        tier = target
        missStreak = 0
        return emit(from, target, distanceMeters, rssi, tsMs)
    }

    /** 超过 staleTimeout 没收到广播，判失联 */
    fun checkStale(nowMs: Long): ProximityEvent? {
        if (lastSeenTs == 0L) return null
        if (nowMs - lastSeenTs <= config.staleTimeoutMs) return null
        val wasNear = tier != ProximityTier.FAR
        val last = lastDistanceMeters
        tier = ProximityTier.FAR
        hitStreak = 0
        missStreak = 0
        lastSeenTs = 0L
        lastDistanceMeters = null
        return if (wasNear) ProximityEvent.Lost(last, nowMs) else null
    }

    private fun tierFor(d: Double, cur: ProximityTier): ProximityTier {
        val h = config.hysteresisMeters
        return when (cur) {
            ProximityTier.NEAR -> when {
                d <= config.closeMeters -> ProximityTier.NEAR
                d <= config.warnMeters + h -> ProximityTier.MID
                else -> ProximityTier.FAR
            }
            ProximityTier.MID -> when {
                d <= config.closeMeters -> ProximityTier.NEAR
                d <= config.warnMeters + h -> ProximityTier.MID
                else -> ProximityTier.FAR
            }
            ProximityTier.FAR -> when {
                d <= config.closeMeters -> ProximityTier.NEAR
                d <= config.warnMeters -> ProximityTier.MID
                else -> ProximityTier.FAR
            }
        }
    }

    private fun emit(
        from: ProximityTier,
        to: ProximityTier,
        distanceMeters: Double,
        rssi: Int,
        tsMs: Long,
    ): ProximityEvent? {
        val last = lastAlertAt[to]
        if (last != null && tsMs - last < config.cooldownMs) return null
        lastAlertAt[to] = tsMs
        return ProximityEvent.TierChanged(from, to, distanceMeters, rssi, tsMs)
    }
}
