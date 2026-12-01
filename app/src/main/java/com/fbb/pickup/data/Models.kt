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
            // 历史绑定：UUID 方式在这台手机上解析不出 iBeacon 帧，永远不会命中
            is BeaconTarget.IBeacon ->
                target.serialize() + "（旧绑定方式，本机不会触发 —— 请解绑后按 MAC 重新绑定）"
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

/** 通知与提醒偏好 */
data class AppFlags(
    val soundEnabled: Boolean = true,
    val vibrateEnabled: Boolean = true,
    /** 打开 App 自动开始监听（这是预警 App 的核心功能，默认就该开） */
    val monitorOnLaunch: Boolean = true,
)
