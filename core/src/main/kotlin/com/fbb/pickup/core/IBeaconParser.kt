package com.fbb.pickup.core

/**
 * iBeacon 广播解析。
 *
 * 两种入口：
 *  - parseManufacturerData：Android ScanRecord.getManufacturerSpecificData(0x004C) 的字节
 *  - parseScanRecord：完整 ScanRecord 原始字节（自行遍历 AD 结构）
 */
object IBeaconParser {

    const val APPLE_COMPANY_ID = 0x004C
    const val BEACON_PREFIX = 0x02
    const val BEACON_LENGTH = 0x15

    /** 厂商数据段长度：02 15 + 16 uuid + 2 major + 2 minor + 1 tx */
    const val PAYLOAD_LEN = 23

    /** 整个 AD 结构长度门槛：1 type + 2 company + 23 payload */
    const val AD_STRUCT_MIN_LEN = 26

    /**
     * 解析厂商数据段。
     * 容忍前面多带一个 AD type 字节（0xFF）的情况。
     */
    fun parseManufacturerData(data: ByteArray): IBeaconFrame? {
        if (data.size < PAYLOAD_LEN) return null
        for (off in 0..1) {
            if (off + PAYLOAD_LEN > data.size) continue
            if ((data[off].toInt() and 0xFF) != BEACON_PREFIX) continue
            if ((data[off + 1].toInt() and 0xFF) != BEACON_LENGTH) continue
            return buildFrame(data, off)
        }
        return null
    }

    /** 遍历完整 ScanRecord 字节，找出 Apple 厂商段并解析 */
    fun parseScanRecord(raw: ByteArray): IBeaconFrame? {
        var i = 0
        while (i < raw.size) {
            val len = raw[i].toInt() and 0xFF
            if (len < 1) break
            if (i + 1 + len > raw.size) break
            val type = raw[i + 1].toInt() and 0xFF
            if (type == 0xFF && len >= 1 + 2 + PAYLOAD_LEN) {
                // 厂商 ID 小端：0x004C 存成 4C 00
                val companyId = (raw[i + 2].toInt() and 0xFF) or ((raw[i + 3].toInt() and 0xFF) shl 8)
                if (companyId == APPLE_COMPANY_ID) {
                    val payload = raw.copyOfRange(i + 4, i + 4 + PAYLOAD_LEN)
                    parseManufacturerData(payload)?.let { return it }
                }
            }
            i += 1 + len
        }
        return null
    }

    /**
     * 宽松解析：不管 AD 结构，直接在整段字节里找 02 15 标记，再取后面 21 字节。
     *
     * 定制系统（鸿蒙）有时不按标准 AD 结构上报厂商段，或者把 iBeacon 帧
     * 塞在扫描响应里，结构化遍历会漏掉；宽松扫一遍反而能捞出来。
     */
    fun parseLoose(raw: ByteArray): IBeaconFrame? {
        if (raw.size < PAYLOAD_LEN) return null
        for (i in 0..raw.size - PAYLOAD_LEN) {
            if ((raw[i].toInt() and 0xFF) != BEACON_PREFIX) continue
            if ((raw[i + 1].toInt() and 0xFF) != BEACON_LENGTH) continue
            return buildFrame(raw, i)
        }
        return null
    }

    private fun buildFrame(data: ByteArray, off: Int): IBeaconFrame? {
        val uuid = Uuid.fromBytes(data.copyOfRange(off + 2, off + 18)) ?: return null
        val major = ((data[off + 18].toInt() and 0xFF) shl 8) or (data[off + 19].toInt() and 0xFF)
        val minor = ((data[off + 20].toInt() and 0xFF) shl 8) or (data[off + 21].toInt() and 0xFF)
        val txPower = data[off + 22].toInt()
        return IBeaconFrame(uuid, major, minor, txPower)
    }
}
