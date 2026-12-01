package com.fbb.pickup.data

import com.fbb.pickup.core.BeaconTarget

/** 一个绑定：某个孩子的某个信标 */
data class Binding(
    val id: String,
    val childName: String,
    val target: BeaconTarget,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val targetText: String
        get() = when (target) {
            is BeaconTarget.IBeacon ->
                if (target.isFullyQualified) target.serialize()
                else target.serialize() + "（未限定 minor，可能同时匹配邻居同款信标）"
            is BeaconTarget.Mac -> target.serialize()
        }
}

/** 一条事件记录 */
data class ArrivalRecord(
    val ts: Long,
    val bindingId: String,
    val childName: String,
    val kind: Kind,
    val text: String,
) {
    enum class Kind { APPROACH, ARRIVED, LEFT, LOST, FOUND }
}

/** 通知与扫描偏好 */
data class AppFlags(
    val soundEnabled: Boolean = true,
    val vibrateEnabled: Boolean = true,
    /** 打开 App 自动开始监听（这是预警 App 的核心功能，默认就该开） */
    val monitorOnLaunch: Boolean = true,
    /** 定向监听：只上报已绑定信标的 MAC，全量扫描被系统过滤时的备用路径 */
    val targetedScan: Boolean = false,
    /**
     * 扫描范围：
     *  0 = 平台默认（不调用 setLegacy，实测最稳）
     *  1 = 只收传统广播
     *  2 = 同时收 BLE 5.0 扩展广播
     *  3 = 两种都开（两个扫描器并行）
     */
    val scanMode: Int = 15,
    /**
     * 定向扫描用的候选 MAC（逗号分隔）。
     * 必须能手填：UUID 绑定只有在帧匹配成功后才记得地址，
     * 而帧从没匹配成功时就拿不到地址 —— 死循环。
     */
    val targetMacs: String = "D9:4B:54:01:1C:01",
)
