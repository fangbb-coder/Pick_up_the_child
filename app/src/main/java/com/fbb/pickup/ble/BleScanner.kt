package com.fbb.pickup.ble

import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.fbb.pickup.core.IBeaconFrame
import com.fbb.pickup.core.IBeaconParser

/**
 * BLE 扫描器。
 *
 * 三个关键设计（都是为定制系统踩过的坑）：
 *
 * 1. **不在控制器层用 ScanFilter 过滤 iBeacon**。
 *    鸿蒙这类系统对「厂商数据过滤」的实现和 AOSP 不一致，容易出现过滤条件不生效、
 *    或者干脆收不到包。改成全量扫描 + 代码层判断：先看 manufacturerSpecificData
 *    里有没有 Apple 的 0x004C，有才解析。解析本身很轻，不影响续航。
 *
 * 2. **每一个蓝牙 API 调用都包 try/catch**。
 *    getDeviceName() / getAddress() 在 Android 12+ 和鸿蒙上需要 BLUETOOTH_CONNECT，
 *    缺权限抛 SecurityException；扫描回调跑在 Binder 线程，未捕获异常会直接杀掉进程。
 *
 * 3. **拿不到 MAC 也能用**。iBeacon 的 UUID/major/minor 不需要任何权限，
 *    按信标绑定不受 BLUETOOTH_CONNECT 影响。
 */
class BleScanner(
    private val context: Context,
    private val iBeaconOnly: Boolean,
    private val onResult: (
        mac: String?, name: String?, rssi: Int,
        frame: IBeaconFrame?, rawHex: String?,
        legacy: Boolean, phy: Int,
    ) -> Unit,
    private val onError: (String) -> Unit = {},
    /** 定向扫描：只报这个 MAC 的设备。null = 全量扫描 */
    private val macFilter: String? = null,
    /** 额外的定向地址（监听时按已绑定的 MAC 过滤） */
    private val macFilters: List<String> = emptyList(),
    /** 扫描用的 PHY：null = 不设置；255 = 全部支持（含编码 PHY）；3 = 只编码 PHY */
    private val phy: Int? = null,
    /**
     * 扫描范围：
     *  null = 不动 setLegacy，用平台默认（这一档实测能稳定收到上千个包）
     *  true = 只收传统广播
     *  false = 同时收 BLE 5.0 扩展广播
     */
    private val legacyOnly: Boolean? = null,
) {

    private val handler = Handler(Looper.getMainLooper())
    private var scanner: BluetoothLeScanner? = null
    private var callback: ScanCallback? = null

    val isBluetoothReady: Boolean
        get() {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = runCatching { bm?.adapter }.getOrNull() ?: return false
            return runCatching { adapter.isEnabled }.getOrDefault(false)
        }

    fun start(): Boolean {
        if (callback != null) return true
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = runCatching { bm?.adapter }.getOrNull()
        if (adapter == null) {
            onError("这台设备没有蓝牙适配器")
            return false
        }
        // 定制系统（鸿蒙等）对 isEnabled 的上报不一定准，不在这里一票否决，
        // 真正开不了扫描时 startScan 自己会报错。
        val btEnabled = runCatching { adapter.isEnabled }.getOrDefault(false)
        val le = runCatching { adapter.bluetoothLeScanner }.getOrNull()
        if (le == null) {
            onError(if (btEnabled) "拿不到蓝牙扫描器" else "蓝牙没开，请先在系统设置里打开蓝牙")
            return false
        }

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { handle(it) }
            }

            override fun onScanFailed(errorCode: Int) {
                // onScanFailed 跑在 Binder 线程，回调必须切回主线程
                val msg = "扫描失败：" + describeScanError(errorCode)
                handler.post { onError(msg) }
            }
        }

        // 定向扫描：只报指定 MAC。
        // 用途是一个对照实验——如果全量扫描看不到、定向扫描看得到，
        // 说明是系统在全量扫描时把目标设备过滤掉了，而不是设备没在广播。
        val wanted = (listOfNotNull(macFilter) + macFilters)
            .map { it.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .distinct()
        val filters = if (wanted.isEmpty()) null else runCatching {
            wanted.map { ScanFilter.Builder().setDeviceAddress(it).build() }
        }.getOrNull()

        val ok = attemptStart(le, cb, filters, legacyOnly)
        if (!ok && legacyOnly == false) {
            // 扩展广播模式在部分机型上直接起不来，回退到「只收传统广播」再试一次，
            // 免得一个参数不被支持就整条链路废掉。
            Log.w(TAG, "扩展广播模式启动失败，回退传统广播")
            return attemptStart(le, cb, filters, true)
        }
        return ok
    }

    /**
     * 低延迟 + 零延迟上报，并决定要不要放行 BLE 5.0 扩展广播。
     *
     * Android 的 setLegacy 默认是 true：只上报传统广播。
     * 如果某个信标发的是扩展广播（LE Extended Advertising），
     * 在 Windows 的 WinRT 上能看到、在 Android/鸿蒙上完全看不到，就是这个原因。
     */
    private fun buildSettings(legacyOnly: Boolean?): ScanSettings {
        val builder = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setReportDelay(0L)
        if (legacyOnly != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setLegacy(legacyOnly)
        }
        if (phy != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // PHY_LE_ALL_SUPPORTED = 255：让控制器在所有支持的 PHY 上扫（含编码 PHY）
            builder.setPhy(phy)
        }
        return builder.build()
    }

    private fun attemptStart(
        le: BluetoothLeScanner,
        cb: ScanCallback,
        filters: List<ScanFilter>?,
        legacyOnly: Boolean?,
    ): Boolean {
        return try {
            // 默认不传 ScanFilter：全量扫描 + 代码层过滤
            le.startScan(filters, buildSettings(legacyOnly), cb)
            scanner = le
            callback = cb
            true
        } catch (e: SecurityException) {
            onError("缺少蓝牙权限（" + (e.message ?: "SecurityException") + "）")
            false
        } catch (e: IllegalStateException) {
            onError("蓝牙状态异常（蓝牙可能没开）：" + (e.message ?: "IllegalStateException"))
            false
        } catch (e: IllegalArgumentException) {
            onError("系统不接受这组扫描参数：" + (e.message ?: "IllegalArgumentException"))
            false
        } catch (e: Throwable) {
            onError("启动扫描失败：" + (e.message ?: e::class.java.simpleName))
            false
        }
    }

    fun stop() {
        val cb = callback ?: return
        try {
            scanner?.stopScan(cb)
        } catch (e: Throwable) {
            Log.w(TAG, "stopScan 异常", e)
        }
        callback = null
        scanner = null
    }

    private fun handle(result: ScanResult) {
        try {
            // 关键：广播数据(ADV) + 扫描响应(SCAN_RSP) 合并。
            // Android 的 ScanRecord.getBytes() 只给广播数据，扫描响应在 getScanResponse() 里单独一份；
            // Windows 的 WinRT 会把两者合并上报。所以同一个信标 PC 上能解出 UUID，手机上解不出——
            // 十有八九是这个信标把 iBeacon 厂商段放在了扫描响应里。
            val merged = mergedBytesOf(result.scanRecord)
            val frame = parseFrame(result.scanRecord, merged)
            // 监听模式只要信标帧，其余设备直接丢
            if (iBeaconOnly && frame == null) return
            val mac = safeAddress(result)
            // 设备名优先从合并字节里取：厂商常把名字也放在扫描响应里，
            // 而 BluetoothRecord.getDeviceName() 只看广播数据，会取不到。
            val name = nameFromBytes(merged) ?: safeRecordName(result) ?: safeDeviceName(result)
            val rssi = result.rssi
            // 这一包是传统广播还是 BLE 5.0 扩展广播？走的是哪个 PHY？
            // 这两个值能直接判定「手机到底为什么看不见某个信标」。
            val legacy = try {
                result.isLegacy
            } catch (t: Throwable) {
                true
            }
            val phyOfPacket = try {
                result.primaryPhy
            } catch (t: Throwable) {
                0
            }
            // 每个包都带上原始字节：这样「这个设备的电波到底长什么样」随时能查
            val rawHex = rawHexOf(merged)
            handler.post {
                try {
                    onResult(mac, name, rssi, frame, rawHex, legacy, phyOfPacket)
                } catch (t: Throwable) {
                    Log.w(TAG, "处理扫描结果出错", t)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "扫描回调出错", t)
        }
    }

    /** MAC 需要 BLUETOOTH_CONNECT，缺权限时返回 null 而不是抛异常 */
    private fun safeAddress(result: ScanResult): String? = try {
        result.device?.address
    } catch (e: Throwable) {
        null
    }

    /** BluetoothRecord.getDeviceName() 在 Android 12+ / 鸿蒙上需要 BLUETOOTH_CONNECT */
    private fun safeRecordName(result: ScanResult): String? = try {
        result.scanRecord?.deviceName
    } catch (e: Throwable) {
        null
    }

    private fun safeDeviceName(result: ScanResult): String? = try {
        result.device?.name
    } catch (e: Throwable) {
        null
    }

    /**
     * 三级解析，逐级放宽：
     *  ① 系统按标准给了 Apple 厂商段
     *  ② 按标准 AD 结构遍历
     *  ③ 不管结构，全字节扫 02 15 标记（鸿蒙这类系统上报格式可能不标准）
     */
    private fun parseFrame(record: ScanRecord?, merged: ByteArray?): IBeaconFrame? {
        return try {
            if (record != null) {
                val data = record.manufacturerSpecificData
                val bytes = data[IBeaconParser.APPLE_COMPANY_ID]
                if (bytes != null) {
                    val f = IBeaconParser.parseManufacturerData(bytes)
                    if (f != null) return f
                }
            }
            if (merged != null) {
                val structured = IBeaconParser.parseScanRecord(merged)
                if (structured != null) return structured
                IBeaconParser.parseLoose(merged)
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "解析广播帧出错", t)
            null
        }
    }

    /**
     * 广播数据(ADV) + 扫描响应(SCAN_RSP) 合并成一段完整字节。
     *
     * Android 的 ScanRecord 把它俩分成两个字段：getBytes() 只有广播数据，
     * getScanResponse() 才是扫描响应。厂商把 iBeacon 厂商段放进扫描响应时，
     * 只读 getBytes() 就等于永远看不见那个信标。
     */
    private fun mergedBytesOf(record: ScanRecord?): ByteArray? {
        if (record == null) return null
        val adv: ByteArray? = try {
            record.bytes
        } catch (e: Throwable) {
            null
        }
        val rsp: ByteArray? = scanResponseOf(record)
        if (adv == null || adv.isEmpty()) return rsp
        if (rsp == null || rsp.isEmpty()) return adv
        return adv + rsp
    }

    /**
     * 取扫描响应(SCAN_RSP)。
     *
     * Android 的公开 SDK 里没有这个访问口：le.ScanRecord 只有 getBytes()（广播数据）
     * 和 getAdvertisingDataMap()。但系统框架里的 ScanRecord 保留了隐藏的 getScanResponse()，
     * native 层创建 ScanRecord 时就是按 (广播数据, 扫描响应) 两个数组传进去的。
     * 这里用反射拿：拿不到就退化成只有广播数据，绝不因此崩。
     *
     * 为什么重要：Windows 的 WinRT 会把广播数据和扫描响应合并上报，Android 分成两半。
     * 这个信标把 iBeacon 厂商段和设备名分成了两个广播 PDU 发，
     * 只要手机只拿到 ADV 那半，iBeacon 帧就永远解不出来。
     */
    private fun scanResponseOf(record: ScanRecord?): ByteArray? {
        if (record == null) return null
        return try {
            val m = record.javaClass.getMethod("getScanResponse")
            val v = m.invoke(record)
            if (v is ByteArray && v.isNotEmpty()) v else null
        } catch (t: Throwable) {
            null
        }
    }

    /** 从合并字节里取设备名：AD 类型 0x09 是完整名，0x08 是截断的短名 */
    private fun nameFromBytes(bytes: ByteArray?): String? {
        if (bytes == null) return null
        return try {
            var i = 0
            while (i < bytes.size) {
                val len = bytes[i].toInt() and 0xFF
                if (len < 1) break
                if (i + 1 + len > bytes.size) break
                val type = bytes[i + 1].toInt() and 0xFF
                if (type == 0x09 || type == 0x08) {
                    val sb = StringBuilder()
                    var j = i + 2
                    while (j < i + 1 + len) {
                        val c = bytes[j].toInt() and 0xFF
                        if (c == 0) break
                        sb.append(c.toChar())
                        j++
                    }
                    val s = sb.toString().trim()
                    if (s.isNotEmpty()) return s
                }
                i += 1 + len
            }
            null
        } catch (t: Throwable) {
            null
        }
    }

    /** 原始广播字节的十六进制（最多 64 字节），排查用 */
    private fun rawHexOf(raw: ByteArray?): String? {
        return try {
            if (raw == null || raw.isEmpty()) return null
            val sb = StringBuilder()
            var i = 0
            val n = if (raw.size < 64) raw.size else 64
            while (i < n) {
                if (i > 0) sb.append(' ')
                val v = raw[i].toInt() and 0xFF
                sb.append(HEX_CHARS[v shr 4])
                sb.append(HEX_CHARS[v and 0x0F])
                i++
            }
            sb.toString()
        } catch (t: Throwable) {
            null
        }
    }

    private fun describeScanError(code: Int): String = when (code) {
        1 -> "已经在扫描了"
        2 -> "超出系统允许的扫描应用数量"
        3 -> "蓝牙内部错误"
        4 -> "本机不支持 BLE 扫描"
        5 -> "系统资源不足"
        else -> "未知错误码 " + code
    }

    companion object {
        private const val TAG = "BleScanner"
        private val HEX_CHARS = "0123456789ABCDEF".toCharArray()
    }
}
