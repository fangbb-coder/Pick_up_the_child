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
 * 持续 GATT 连接 + 周期读 RSSI —— 本机唯一能拿到这块信标信号强度的路径。
 *
 * 为什么必须走 GATT：这块 EW-BCN05L 的 iBeacon 厂商段在扫描响应(SCAN_RSP)里，
 * 而 Android 公开的扫描 API 只给广播数据(ADV)、不给扫描响应。
 * 于是 Windows(WinRT 合并上报)看得见、手机 App 看不见；
 * 但手机系统蓝牙能扫到它、还能跟它配对 —— 说明**控制器够得着这个设备**，
 * 只是应用层的扫描回调不把它送上来。
 *
 * 连上它就绕开这个差异：控制器发起连接时会主动发 SCAN_REQ，外设回完整广告数据；
 * 连上之后 readRemoteRssi() 直接读信号强度（实测 -61 dBm，与 PC 端 -38 dBm 的
 * 差异来自机身/人体遮挡，标定要用手机自己的值）。
 *
 * 省电：信号太弱（默认 -95 dBm 以下）就断开、20 秒后再试；够近时保持连接，每 2 秒读一次。
 */
class GattRssiMonitor(
    private val context: Context,
    val mac: String,
    private val farThresholdDbm: Int = -95,
    private val onSample: (Int) -> Unit,
    private val onState: (String) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var stopped = false

    /**
     * 重连退避。
     *
     * 信标在书包里、孩子在教室时，连接会一直失败。原来固定 10 秒重试，
     * 一天下来能试几千次，既费电又一直占着信标唯一的连接槽。
     * 现在按连续失败次数指数退避：10s → 20s → 40s → 80s，封顶 80 秒。
     * 一旦连上（拿到 RSSI）就重置回 10 秒 —— 接近时立刻恢复灵敏。
     */
    private var retryDelayMs = INITIAL_RETRY_MS
    private var consecutiveFailures = 0

    fun start() {
        stopped = false
        connect()
    }

    fun stop() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        closeGatt()
        onState("已停止")
    }

    private fun connect() {
        if (stopped) return
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = runCatching { bm?.adapter }.getOrNull()
        if (adapter == null) {
            onState("拿不到蓝牙适配器")
            scheduleRetry(15000)
            return
        }
        val dev = runCatching { adapter.getRemoteDevice(mac) }.getOrNull()
        if (dev == null) {
            onState("不是合法 MAC 地址")
            scheduleRetry(15000)
            return
        }
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (stopped) return
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    onState("已连接")
                    readRssi(g)
                } else {
                    onState("已断开")
                    closeGatt()
                    scheduleRetry(nextRetryDelay())
                }
            }

            override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
                if (stopped) return
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    onState("读 RSSI 失败")
                    scheduleRetry(5000)
                    return
                }
                onSample(rssi)
                // 连上了：退避重置，回到最灵敏的 10 秒重试
                consecutiveFailures = 0
                retryDelayMs = INITIAL_RETRY_MS
                if (rssi < farThresholdDbm) {
                    // 太远：断开省电，过一会儿再试
                    onState("信号太弱，已断开省电")
                    closeGatt()
                    scheduleRetry(INITIAL_RETRY_MS * 2)
                } else {
                    handler.postDelayed({ readRssi(g) }, 2000)
                }
            }
        }
        try {
            gatt = dev.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
            onState("正在连接…")
        } catch (e: Throwable) {
            Log.w("GattRssiMonitor", "连接异常", e)
            onState("连接异常")
            scheduleRetry(15000)
        }
    }

    private fun readRssi(g: BluetoothGatt) {
        if (stopped) return
        try {
            g.readRemoteRssi()
        } catch (e: Throwable) {
            Log.w("GattRssiMonitor", "readRemoteRssi 异常", e)
            scheduleRetry(5000)
        }
    }

    private fun scheduleRetry(delayMs: Long) {
        if (stopped) return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ connect() }, delayMs)
    }

    /** 连续失败时的重试间隔：10s → 20s → 40s → 80s（封顶） */
    private fun nextRetryDelay(): Long {
        consecutiveFailures++
        val d = INITIAL_RETRY_MS shl (consecutiveFailures - 1).coerceAtMost(3)
        return d.coerceAtMost(MAX_RETRY_MS)
    }

    private fun closeGatt() {
        try {
            gatt?.close()
        } catch (e: Throwable) {
            Log.w("GattRssiMonitor", "close 异常", e)
        }
        gatt = null
    }

    companion object {
        private const val INITIAL_RETRY_MS = 10_000L
        private const val MAX_RETRY_MS = 80_000L
    }
}
