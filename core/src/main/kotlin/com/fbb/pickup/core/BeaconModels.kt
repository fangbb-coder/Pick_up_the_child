package com.fbb.pickup.core

/**
 * 扫描到的一个设备（用于「检测新的蓝牙信标」列表）。
 *
 * mac 可能为 null：Android 12+ / 鸿蒙上读 MAC 需要 BLUETOOTH_CONNECT，
 * 没授权时读不到，但 iBeacon 的 UUID/major/minor 不需要权限，照样能绑。
 */
data class DiscoveredDevice(
    /** 列表唯一键：MAC，没有就用 iBeacon 标识 */
    val id: String,
    val mac: String?,
    val name: String?,
    val rssi: Int,
    val ibeacon: IBeaconFrame?,
    val broadcastCount: Int,
    val lastSeenMs: Long,
    val intervalMs: Long?,
    /** 原始广播字节（十六进制），只在本机没解析出 iBeacon 帧时才有，用于排查系统上报格式 */
    val rawHex: String? = null,
) {
    val displayName: String
        get() = name?.takeIf { it.isNotBlank() } ?: mac ?: ibeacon?.tag ?: "未知设备"

    val isBeacon: Boolean get() = ibeacon != null

    /** 没拿到 MAC 就不能按 MAC 绑定 */
    val canBindByMac: Boolean get() = mac != null
}

/** 一个已绑定信标的实时状态 */
data class BeaconLiveState(
    val bindingId: String,
    val childName: String,
    val target: BeaconTarget,
    val tier: ProximityTier,
    val distanceMeters: Double?,
    val rawRssi: Int?,
    val smoothedRssi: Int?,
    val lastSeenMs: Long,
    val seenCount: Int,
    val intervalMs: Long?,
    val present: Boolean,
) {
    val distanceText: String
        get() = when {
            !present -> "信号丢失"
            distanceMeters == null -> "—"
            distanceMeters < 10 -> String.format("%.1f 米", distanceMeters)
            else -> String.format("约 %d 米", distanceMeters.toInt())
        }
}
