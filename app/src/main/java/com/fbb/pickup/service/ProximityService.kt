package com.fbb.pickup.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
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
        //
        // 扫描器固定两个并行：
        //  ① 传统广播扫描器 —— 全量扫，负责发现周围设备
        //  ② 定向 MAC 扫描器 —— 只扫已绑定信标的地址，系统过滤全量时仍能收到
        //     （实测四个扫描器会撞系统扫描名额，连带搞挂传统扫描，所以只留两个）
        val macs = Engine.boundMacs.value.toList()
            .map { it.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .distinct()
        val plans = ArrayList<ScanPlan>()
        plans.add(ScanPlan("全量扫描", emptyList()))
        if (macs.isNotEmpty()) {
            plans.add(ScanPlan("定向扫描", macs))
        }
        for (p in plans) {
            val scan = BleScanner(
                context = this,
                iBeaconOnly = false,
                onResult = { mac, name, rssi, frame ->
                    Engine.onScanResult(mac, name, rssi, frame)
                },
                onError = { msg ->
                    Log.w("ProximityService", msg)
                    Engine.noteScanError(msg)
                },
                macFilters = p.macs,
            )
            if (scan.start()) scanners.add(scan)
        }
        Log.i("ProximityService", "扫描器启动 " + scanners.size + "/" + plans.size)
        startForegroundCompat()
        val ok = scanners.isNotEmpty()
        Engine.setMonitoring(ok)
        if (!ok) {
            Engine.noteScanError("扫描器启动失败：确认蓝牙已打开并已授权「附近设备」")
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
        // 注意：不能在遍历 gattMonitors 的同时 remove —— ArrayList 的迭代器会抛
        // ConcurrentModificationException，而这个协程跑在 Dispatchers.Default 上、
        // 没有异常处理器，会直接带崩进程。先收集再删除。
        val current = gattMonitors.map { it.mac }
        for (m in wanted) {
            if (current.contains(m)) continue
            val monitor = GattRssiMonitor(
                context = this,
                mac = m,
                onSample = { rssi -> Engine.onRssiSample(m, rssi) },
                onState = { state -> Engine.noteGattState(m, state) },
            )
            gattMonitors.add(monitor)
            monitor.start()
        }
        val stale = gattMonitors.filter { !wanted.contains(it.mac) }
        stale.forEach { mon ->
            mon.stop()
            gattMonitors.remove(mon)
            Engine.noteGattState(mon.mac, "已解绑")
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

    /** 一个扫描器的配置：标签 + 定向地址 */
    private class ScanPlan(
        val label: String,
        val macs: List<String>,
    )

    companion object {
        const val ACTION_STOP = "com.fbb.pickup.action.STOP"
    }
}
