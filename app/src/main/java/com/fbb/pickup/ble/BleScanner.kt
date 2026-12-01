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
 * 3. **MAC 读不到就是读不到，不糊弄**。绑定只认 BLE 地址，而读地址要
 *    BLUETOOTH_CONNECT 权限（Android 12+ 的「附近设备」）。缺权限时地址为 null，
 *    界面直接提示去授权，而不是绑一个永远不响的项。
 */
class BleScanner(
    private val context: Context,
    private val iBeaconOnly: Boolean,
    private val onResult: (mac: String?, name: String?, rssi: Int, frame: IBeaconFrame?) -> Unit,
    private val onError: (String) -> Unit = {},
    /** 额外的定向地址（监听时按已绑定的 MAC 过滤） */
    private val macFilters: List<String> = emptyList(),
    /**
     * 扫描范围：
     *  null = 不动 setLegacy，用平台默认（这一档实测能稳定收到上千个包）
     *  true = 只收传统广播
     *  false = 同时收 BLE 5.0 扩展广播
     */
    private val legacyOnly: Boolean? = null,
    /**
     * 扫描模式。默认 LOW_LATENCY：
     * 这块信标的实测广播间隔中位数 1.52 秒、p90 达 2.73 秒，
     * LOW_POWER 的 5 秒扫描窗口会漏掉大部分广播包 —— 而漏包 = 漏预警，
     * 所以不能用「省电模式 + 偶尔扫一下」的做法。
     *
     * 省电靠别的地方（少开扫描器、GATT 直连代替轮询），不靠降扫描档位。
     */
    private val scanMode: Int = ScanSettings.SCAN_MODE_LOW_LATENCY,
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
        // 用途是全量扫描被系统过滤时的备用路径 —— 只上报已绑定信标的地址。
        val wanted = macFilters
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
            .setScanMode(scanMode)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setReportDelay(0L)
        if (legacyOnly != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setLegacy(legacyOnly)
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
            // 只用公开 API 给的广播数据(ADV)。
            // 早先这里还反射调过隐藏的 getScanResponse() 想拿扫描响应(SCAN_RSP)，
            // 但在卓易通容器里那个方法根本不存在，帧照样解析不出来 —— 而绑定早就改成
            // 只认 MAC 地址，iBeacon 帧只是附加信息。所以这整段隐藏 API 反射删掉：
            // 不碰非 SDK 接口，也少一处静默降级。
            val adv = safeAdvBytes(result.scanRecord)
            val frame = parseFrame(result.scanRecord)
            // 监听模式只要信标帧，其余设备直接丢
            if (iBeaconOnly && frame == null) return
            val mac = safeAddress(result)
            // 设备名优先从合并字节里取：厂商常把名字也放在扫描响应里，
            // 而 BluetoothRecord.getDeviceName() 只看广播数据，会取不到。
            val name = nameFromBytes(adv) ?: safeRecordName(result) ?: safeDeviceName(result)
            val rssi = result.rssi
            handler.post {
                try {
                    onResult(mac, name, rssi, frame)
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
     *  ① 系统按标准给了 Apple 厂商段（公开 API，系统会把扫描响应也并进这张表）
     *  ② 按标准 AD 结构遍历广播数据
     *  ③ 不管结构，全字节扫 02 15 标记（鸿蒙这类系统上报格式可能不标准）
     */
    private fun parseFrame(record: ScanRecord?): IBeaconFrame? {
        return try {
            if (record != null) {
                val data = record.manufacturerSpecificData
                val bytes = data[IBeaconParser.APPLE_COMPANY_ID]
                if (bytes != null) {
                    val f = IBeaconParser.parseManufacturerData(bytes)
                    if (f != null) return f
                }
                val adv = safeAdvBytes(record)
                if (adv != null && adv.isNotEmpty()) {
                    IBeaconParser.parseScanRecord(adv)?.let { return it }
                    IBeaconParser.parseLoose(adv)?.let { return it }
                }
            }
            null
        } catch (t: Throwable) {
            Log.w(TAG, "解析广播帧出错", t)
            null
        }
    }

    /** 广播数据(ADV)：公开 API，个别 ROM 上会抛异常，按 null 处理 */
    private fun safeAdvBytes(record: ScanRecord?): ByteArray? = try {
        record?.bytes
    } catch (e: Throwable) {
        null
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
        } catch (e: Throwable) {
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
    }
}
