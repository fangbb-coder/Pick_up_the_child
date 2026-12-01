package com.fbb.pickup.core

/**
 * 绑定目标。
 *
 * 现在只有 MAC 一种模式：
 *  - Mac：比 6 字节地址（新建绑定的唯一入口）
 *  - IBeacon：历史遗留，只为读回旧版本存下的绑定，不再作为新建绑定的入口
 */
sealed class BeaconTarget {

    abstract fun matches(frame: IBeaconFrame?, mac: String?): Boolean

    abstract fun serialize(): String

    data class IBeacon(
        val uuid: String,
        val major: Int?,
        val minor: Int?,
    ) : BeaconTarget() {

        override fun matches(frame: IBeaconFrame?, mac: String?): Boolean {
            val f = frame ?: return false
            if (f.uuidKey != Uuid.key(uuid)) return false
            if (major != null && f.major != major) return false
            if (minor != null && f.minor != minor) return false
            return true
        }

        override fun serialize(): String = buildString {
            append(uuid)
            if (major != null) {
                append(':').append(major)
                if (minor != null) append(':').append(minor)
            }
        }

        /** UUID + major + minor 写全才算「不会撞邻居同款信标」 */
        val isFullyQualified: Boolean get() = major != null && minor != null
    }

    data class Mac(val mac: String) : BeaconTarget() {

        override fun matches(frame: IBeaconFrame?, mac: String?): Boolean =
            mac != null && mac.equals(this.mac, ignoreCase = true)

        override fun serialize(): String = mac.uppercase()
    }

    companion object {
        private val MAC_REGEX = Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")

        /**
         * 解析**新建绑定**用的绑定串：只认 MAC 地址（AA:BB:CC:DD:EE:FF）。
         *
         * 为什么不再支持 UUID + major + minor：
         * 这块 EW-BCN05L 把 iBeacon 厂商段放在扫描响应(SCAN_RSP)里，
         * 而 Android 公开扫描 API 只给广播数据(ADV)，本机永远解析不出 iBeacon 帧。
         * 按 UUID 绑定等于绑上一个「永远不会命中」的静默失效项，比不绑还糟。
         * 只比地址，反而是这台手机上唯一真正能预警的路子。
         */
        fun parse(raw: String): BeaconTarget? {
            val s = raw.trim()
            if (s.isEmpty()) return null
            if (!MAC_REGEX.matches(s)) return null
            return Mac(s.uppercase())
        }

        /**
         * 解析**存盘里的**绑定串：除了 MAC，也认旧的 UUID 三元组。
         *
         * 旧绑定不自动删 —— 删了用户的绑定名就没了。留着并在界面上标出
         * 「旧绑定方式，本机不会触发」，让用户自己决定解绑重绑。
         */
        fun parseStored(raw: String): BeaconTarget? {
            val s = raw.trim()
            if (s.isEmpty()) return null
            if (MAC_REGEX.matches(s)) return Mac(s.uppercase())
            val parts = s.split(':')
            val uuid = Uuid.normalize(parts[0]) ?: return null
            if (parts.size == 1) return IBeacon(uuid, null, null)
            val major = parts[1].trim().toIntOrNull() ?: return null
            if (parts.size == 2) return IBeacon(uuid, major, null)
            val minor = parts[2].trim().toIntOrNull() ?: return null
            return IBeacon(uuid, major, minor)
        }
    }
}
