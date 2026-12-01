package com.fbb.pickup.core

/**
 * 绑定匹配：判断「这个 BLE 样本属于哪个绑定」。
 *
 * 做成 core 里的纯函数有三个好处：
 *  - 匹配规则是最容易写错的部分（大小写、读不到地址、帧缺失），必须有测试兜底
 *  - Engine 里不再散落 if/when，改规则只改一处
 *  - 将来换检测路径（扫描 / 直连 / 网关）都复用同一套判定
 */
object BindingMatcher {

    /**
     * 归一化 BLE 地址：去首尾空白、转大写。
     * 读不到地址（缺「蓝牙连接」权限）时返回 null。
     */
    fun normalizeMac(mac: String?): String? {
        val s = mac?.trim()?.uppercase() ?: return null
        return if (s.isEmpty()) null else s
    }

    /** 两个地址是否同一个。兼容用户手输时的大小写与空格。 */
    fun sameMac(a: String?, b: String?): Boolean {
        val x = normalizeMac(a) ?: return false
        val y = normalizeMac(b) ?: return false
        return x == y
    }

    /**
     * 这个样本是否属于该绑定。
     *
     * @param target 绑定目标
     * @param frame 本样本解析出的 iBeacon 帧，可能为 null（解析不出来时）
     * @param mac 本样本的 BLE 地址，可能为 null（权限不足读不到时）
     * @param knownMac 该绑定历史上已确认过的地址，给 iBeacon 模式做兜底
     */
    fun matches(
        target: BeaconTarget,
        frame: IBeaconFrame?,
        mac: String?,
        knownMac: String? = null,
    ): Boolean = when (target) {
        // MAC 模式：只比地址，跟有没有解析出 iBeacon 帧没关系
        is BeaconTarget.Mac -> sameMac(target.mac, mac)
        // iBeacon 模式（历史绑定）：帧匹配优先；帧解不出来时退回用已确认过的地址
        is BeaconTarget.IBeacon -> target.matches(frame, null) || sameMac(knownMac, mac)
    }

    /**
     * 这个样本确认出来的地址：确认下来就记住，下次直接按地址追踪。
     *
     * - MAC 模式：地址对得上才认
     * - iBeacon 模式：只有帧匹配才认（帧不对就别乱认地址）
     */
    fun confirmMac(target: BeaconTarget, frame: IBeaconFrame?, mac: String?): String? = when (target) {
        is BeaconTarget.Mac -> if (sameMac(target.mac, mac)) normalizeMac(mac) else null
        is BeaconTarget.IBeacon -> if (target.matches(frame, null)) normalizeMac(mac) else null
    }
}
