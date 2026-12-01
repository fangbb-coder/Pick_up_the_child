package com.fbb.pickup.core

/**
 * 绑定目标。两种模式：
 *  - IBeacon：UUID 全等，major/minor 填了才比
 *  - Mac：只比 6 字节地址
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
         * 解析绑定串：
         *  AA:BB:CC:DD:EE:FF                            -> MAC 模式
         *  01122334-4556-6778-899A-ABBCCDDEEFF0          -> UUID 模式（不限定 major/minor，会匹配所有同 UUID 信标）
         *  01122334-4556-6778-899A-ABBCCDDEEFF0:20000:933 -> UUID + major + minor（推荐）
         */
        fun parse(raw: String): BeaconTarget? {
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
