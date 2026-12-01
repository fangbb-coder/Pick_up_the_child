package com.fbb.pickup.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import android.bluetooth.le.ScanSettings
import com.fbb.pickup.ble.BleScanner
import com.fbb.pickup.ble.GattRssiMonitor
import com.fbb.pickup.core.BeaconTarget
import com.fbb.pickup.engine.Engine
import com.fbb.pickup.notify.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 常驻前台服务：持续扫描 BLE，跑接近度判定，出预警。
 * 切后台 / 锁屏都继续工作（Android 对后台 BLE 扫描有限制，前台服务是标准做法）。
 */
class ProximityService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val scanners = ArrayList<BleScanner>()
    private val gattMonitors = ArrayList<GattRssiMonitor>()
    private lateinit var notifier: Notifier

    override fun onCreate() {
        super.onCreate()
        notifier = Notifier(this)
        notifier.ensureChannels()

        // 关键：监听链路不按 iBeacon 帧过滤。
        // 鸿蒙上这个信标的帧可能解析不出来，但 BLE 地址任何 ROM 都会上报——
        // 在场判定靠地址，帧只用来确认身份。之前这里过滤成 iBeaconOnly=true，
        // 帧一出不来就等于彻底看不见信标。
        // 定向扫描的地址来源：手动候选列表 + 绑定里已确认过的地址。
        // 必须包含手填的候选：UUID 绑定只有在帧匹配成功后才记得地址，
        // 而帧从没匹配成功时 bindingMac 是空的 —— 只能靠手填打破这个死循环。
        val macs = (Engine.boundMacs.value.toList() +
            Engine.flags.value.targetMacs.split(',').map { it.trim().uppercase() })
            .filter { it.isNotEmpty() }
            .distinct()
        // 扫描范围三档（设置里可切）：
        //  0 平台默认 —— 不动 setLegacy，实测最稳（能稳定收到上千个包）
        //  1 只收传统广播
        //  2 同时收 BLE 5.0 扩展广播（信标发扩展广播时只有这一档看得到）
        //  3 两种都开：两个扫描器并行
        // 位掩码：1=传统 2=扩展 4=编码PHY 8=定向MAC
        val mask = Engine.flags.value.scanMode
        val plans = ArrayList<ScanPlan>()
        if (mask and 1 != 0) plans.add(ScanPlan("传统广播扫描器", null, null, emptyList()))
        if (mask and 2 != 0) plans.add(ScanPlan("扩展广播扫描器", false, null, emptyList()))
        if (mask and 4 != 0) {
            plans.add(ScanPlan("编码PHY扫描器", false, ScanSettings.PHY_LE_ALL_SUPPORTED, emptyList()))
        }
        if (mask and 8 != 0 && macs.isNotEmpty()) {
            plans.add(ScanPlan("定向MAC扫描器", null, null, macs))
        }
        if (plans.isEmpty()) plans.add(ScanPlan("传统广播扫描器", null, null, emptyList()))
        for (p in plans) {
            val scan = BleScanner(
                context = this,
                iBeaconOnly = false,
                onResult = { mac, name, rssi, frame, raw, legacy, phy ->
                    Engine.onScanResult(mac, name, rssi, frame, raw, p.label, legacy, phy)
                },
                onError = { msg ->
                    Log.w("ProximityService", msg)
                    Engine.noteScanError(msg)
                },
                macFilters = p.macs,
                legacyOnly = p.legacyOnly,
                phy = p.phy,
            )
            if (scan.start()) scanners.add(scan)
        }
        Log.i(
            "ProximityService",
            "扫描模式=" + Engine.flags.value.scanMode +
                " 启动=" + scanners.size + "/" + plans.size +
                " 定向=" + macs.joinToString(",")
        )
        startForegroundCompat()
        val ok = scanners.isNotEmpty()
        Engine.setMonitoring(ok)
        if (!ok) {
            Engine.noteScanError("所有扫描模式都没启动成功")
            stopSelf()
            return
        }
        Engine.noteScanStarted()

        scope.launch {
            var tick = 0
            while (isActive) {
                delay(1000)
                Engine.tick(System.currentTimeMillis())
                notifier.updateService(Engine.summary())
                tick++
                if (tick % 5 == 0) syncGattMonitors()
                // 自证：扫描确实在跑，但一个包都没收到 —— 主动记下原因，别让用户猜
                val h = Engine.scanHealth.value
                if (Engine.scanStats.value.packets == 0L && h.startedAt > 0L &&
                    System.currentTimeMillis() - h.startedAt > 15000L && h.lastError == null
                ) {
                    Engine.noteScanError(
                        "扫描已启动 15 秒仍没收到任何广播包：确认蓝牙开着、已授权「附近设备」，" +
                            "并且手机就在信标旁边 1 米内"
                    )
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    /**
     * 为「按 MAC 绑定的信标」维持 GATT 连接并周期读 RSSI。
     * 绑定变了（用户中途加/解绑）也能跟上。
     */
    private fun syncGattMonitors() {
        val wanted = Engine.bindings.value
            .filter { it.enabled }
            .mapNotNull { (it.target as? BeaconTarget.Mac)?.mac?.uppercase() }
            .distinct()
        val current = gattMonitors.map { it.mac }
        for (m in wanted) {
            if (current.contains(m)) continue
            val monitor = GattRssiMonitor(
                context = this,
                mac = m,
                onSample = { rssi -> Engine.onRssiSample(m, rssi) },
                onState = { line -> Engine.noteGattReport(line) },
            )
            gattMonitors.add(monitor)
            monitor.start()
            Engine.noteGattReport("已为绑定 " + m + " 建立 GATT 直连监控")
        }
        for (mon in gattMonitors) {
            if (!wanted.contains(mon.mac)) {
                mon.stop()
                gattMonitors.remove(mon)
            }
        }
    }

    override fun onDestroy() {
        scanners.forEach { it.stop() }
        scanners.clear()
        gattMonitors.forEach { it.stop() }
        gattMonitors.clear()
        scope.cancel()
        Engine.setMonitoring(false)
        Engine.noteScanStopped()
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val n = notifier.serviceNotification(Engine.summary())
        try {
            ServiceCompat.startForeground(
                this,
                Notifier.ID_SERVICE,
                n,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
            return
        } catch (e: Throwable) {
            Log.w("ProximityService", "带类型的 startForeground 失败：" + e.message)
        }
        try {
            // 清单里已经声明了 foregroundServiceType，这一路通常能过
            startForeground(Notifier.ID_SERVICE, n)
        } catch (e: Throwable) {
            // 兜底再失败就让服务安静退出，绝不能把进程带崩
            Log.e("ProximityService", "startForeground 失败，停止服务", e)
            stopSelf()
        }
    }

    /** 一个扫描器的配置：标签 + 广播范围 + PHY + 定向地址 */
    private class ScanPlan(
        val label: String,
        val legacyOnly: Boolean?,
        val phy: Int?,
        val macs: List<String>,
    )

    companion object {
        const val ACTION_STOP = "com.fbb.pickup.action.STOP"
    }
}
