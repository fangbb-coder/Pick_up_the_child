package com.fbb.pickup.core

/**
 * Apple iBeacon 广播帧。
 *
 * 字节序提醒：iBeacon 的 major/minor 是大端（网络字节序），
 * 而同一个 AD 结构里的厂商 ID 是小端。混读会把 20000:933 读成 8270:42243。
 */
data class IBeaconFrame(
    val uuid: String,
    val major: Int,
    val minor: Int,
    /** 广播里的 measured power（1 米参考值），按有符号字节解释 */
    val txPower: Int,
) {
    val uuidKey: String get() = Uuid.key(uuid)

    /** 人类可读标识：UUID:major:minor */
    val tag: String get() = "$uuid:$major:$minor"

    override fun toString(): String = "IBeacon($tag, tx=$txPower)"
}
