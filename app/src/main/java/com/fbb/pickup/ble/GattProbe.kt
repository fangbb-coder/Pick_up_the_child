package com.fbb.pickup.ble

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * GATT 连通性 + RSSI 探针。
 *
 * 为什么需要它：Android 公开的扫描 API 只给广播数据(ADV)，不给扫描响应(SCAN_RSP)。
 * 这块 EW-BCN05L 的 iBeacon 厂商段在扫描响应里，于是 PC(WinRT 合并上报)看得见、
 * 手机 App 看不见，而手机系统蓝牙却能扫到并配对它 —— 说明**控制器够得着这个设备**，
 * 只是应用层的扫描回调没把它送上来。
 *
 * 连上它正好绕开这个差异：控制器发起连接时会主动发 SCAN_REQ，外设回完整广告数据；
 * 连上之后还能用 readRemoteRssi() 直接读信号强度。
 *
 * 一次性动作：连上 → 连采几次 RSSI → 断开 → 把结果写进诊断。
 * 不常驻，避免长期占住外设唯一的连接槽（信标一般只允许一个中心设备连着）。
 */
class GattProbe(
    private val context: Context,
    private val macs: List<String>,
    private val onReport: (String) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var currentMac: String = ""
    private var index = 0
    private var probeId = 0
    private val samples = ArrayList<Int>()

    fun start() {
        if (macs.isEmpty()) {
            onReport("GATT 探测：没有可测的 MAC 地址")
            return
        }
        probeNext()
    }

    private fun probeNext() {
        if (index >= macs.size) {
            onReport("GATT 探测结束")
            return
        }
        val myId = ++probeId
        currentMac = macs[index]
        samples.clear()
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = runCatching { bm?.adapter }.getOrNull()
        if (adapter == null) {
            onReport(currentMac + "：拿不到蓝牙适配器")
            index++
            handler.postDelayed({ probeNext() }, 300)
            return
        }
        val dev = runCatching { adapter.getRemoteDevice(currentMac) }.getOrNull()
        if (dev == null) {
            onReport(currentMac + "：不是合法 MAC 地址")
            index++
            handler.postDelayed({ probeNext() }, 300)
            return
        }
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (myId != probeId) return
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    onReport(currentMac + "：已连接")
                    handler.postDelayed({ readRssi(g, myId) }, 500)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    finishOne(myId, status)
                }
            }

            override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
                if (myId != probeId) return
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    samples.add(rssi)
                    onReport(currentMac + "：RSSI " + rssi + " dBm")
                }
            }
        }
        try {
            gatt = dev.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
            onReport(currentMac + "：正在连接…")
            handler.postDelayed({ if (myId == probeId) finishOne(myId, -1) }, 8000)
        } catch (e: Throwable) {
            Log.w("GattProbe", "连接异常", e)
            onReport(currentMac + "：连接异常 " + (e.message ?: e::class.java.simpleName))
            index++
            handler.postDelayed({ probeNext() }, 300)
        }
    }

    private fun readRssi(g: BluetoothGatt, myId: Int) {
        if (myId != probeId) return
        try {
            g.readRemoteRssi()
        } catch (e: Throwable) {
            Log.w("GattProbe", "readRemoteRssi 异常", e)
        }
        handler.postDelayed({ readRssi(g, myId) }, 1000)
    }

    private fun finishOne(myId: Int, status: Int) {
        if (myId != probeId) return
        probeId++
        try {
            gatt?.close()
        } catch (e: Throwable) {
            Log.w("GattProbe", "close 异常", e)
        }
        gatt = null
        val summary = if (samples.isEmpty()) {
            currentMac + "：失败，没读到 RSSI（status=" + status + "）"
        } else {
            currentMac + "：成功，RSSI " + samples.joinToString(",") + " dBm（" + samples.size + " 次）"
        }
        onReport(summary)
        index++
        handler.postDelayed({ probeNext() }, 800)
    }
}
