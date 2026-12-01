package com.fbb.pickup.core

internal fun hex(s: String): ByteArray =
    s.split(" ").filter { it.isNotBlank() }.map { it.toInt(16).toByte() }.toByteArray()

/** 真实 EW-BCN05L 广播帧（2026-11-30 实测） */
internal const val REAL_UUID = "01122334-4556-6778-899A-ABBCCDDEEFF0"
internal const val REAL_MAJOR = 20000
internal const val REAL_MINOR = 933
internal const val REAL_MAC = "D9:4B:54:01:1C:01"

/** 厂商数据段 23 字节：02 15 + uuid + major + minor + tx(-61) */
internal val REAL_PAYLOAD = hex(
    "02 15 01 12 23 34 45 56 67 78 89 9A AB BC CD DE EF F0 4E 20 03 A5 C3"
)

/** 完整 AD 结构 26 字节：1A FF 4C 00 + 23 字节载荷 */
internal val REAL_AD_STRUCT = hex(
    "1A FF 4C 00 02 15 01 12 23 34 45 56 67 78 89 9A AB BC CD DE EF F0 4E 20 03 A5 C3"
)

/** 完整广播帧 29 字节：Flags + AD 结构 */
internal val REAL_ADVERTISEMENT = hex(
    "02 01 06 1A FF 4C 00 02 15 01 12 23 34 45 56 67 78 89 9A AB BC CD DE EF F0 4E 20 03 A5 C3"
)
