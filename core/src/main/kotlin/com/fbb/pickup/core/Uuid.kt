package com.fbb.pickup.core

/** UUID 工具：统一大写带连字符格式，比较时去掉连字符。 */
object Uuid {

    /** 从 16 字节还原成 8-4-4-4-12 大写格式 */
    fun fromBytes(bytes: ByteArray): String? {
        if (bytes.size != 16) return null
        val sb = StringBuilder(32)
        for (b in bytes) {
            sb.append(HEX[(b.toInt() shr 4) and 0x0F])
            sb.append(HEX[b.toInt() and 0x0F])
        }
        return format(sb.toString())
    }

    /** 把任意输入规整成 8-4-4-4-12；非法返回 null */
    fun normalize(raw: String): String? {
        val hex = buildString {
            for (c in raw) if (c.isDigit() || c in 'a'..'f' || c in 'A'..'F') append(c)
        }
        if (hex.length != 32) return null
        return format(hex)
    }

    /** 去掉连字符的比较键 */
    fun key(uuid: String): String = uuid.filter { it != '-' }.uppercase()

    private fun format(hex32: String): String {
        val u = hex32.uppercase()
        return u.substring(0, 8) + "-" + u.substring(8, 12) + "-" + u.substring(12, 16) +
            "-" + u.substring(16, 20) + "-" + u.substring(20, 32)
    }

    private val HEX = "0123456789ABCDEF"
}
