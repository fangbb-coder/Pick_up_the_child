@file:OptIn(ExperimentalMaterial3Api::class)

package com.fbb.pickup.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.fbb.pickup.data.Binding
import com.fbb.pickup.engine.AlertEvent
import com.fbb.pickup.engine.Engine
import com.fbb.pickup.notify.Notifier
import com.fbb.pickup.service.ProximityService
import kotlinx.coroutines.flow.collectLatest

private enum class Overlay { SCAN, CALIBRATION }

@Composable
fun AppRoot() {
    val ctx = LocalContext.current
    val bindings by Engine.bindings.collectAsState()
    val states by Engine.states.collectAsState()
    val records by Engine.records.collectAsState()
    val config by Engine.config.collectAsState()
    val model by Engine.model.collectAsState()
    val flags by Engine.flags.collectAsState()
    val monitoring by Engine.monitoring.collectAsState()
    val discovered by Engine.discovered.collectAsState()
    val stats by Engine.scanStats.collectAsState()
    val boundMacs by Engine.boundMacs.collectAsState()
    val scanHealth by Engine.scanHealth.collectAsState()
    val gattReport by Engine.gattReport.collectAsState()
    val recentPackets by Engine.recentPackets.collectAsState()

    var tab by remember { mutableStateOf(0) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }

    val notifier = remember { Notifier(ctx) }
    LaunchedEffect(Unit) { notifier.ensureChannels() }

    val needed = remember { requiredPermissions() }
    var granted by remember { mutableStateOf(checkPermissions(ctx, needed)) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted = checkPermissions(ctx, needed) }

    // 预警 -> 通知 + 声音 + 震动
    LaunchedEffect(Unit) {
        Engine.alerts.collectLatest { e: AlertEvent ->
            notifier.alert(
                id = 2000 + e.bindingId.hashCode().and(0x7FFF),
                title = e.title,
                text = e.text,
                sound = Engine.flags.value.soundEnabled,
                vibrate = Engine.flags.value.vibrateEnabled,
            )
        }
    }

    // 打开 App 自动开始监听
    LaunchedEffect(Unit) {
        if (Engine.flags.value.monitorOnLaunch && !Engine.monitoring.value && checkPermissions(ctx, needed)) {
            startService(ctx)
        }
    }

    when (overlay) {
        Overlay.SCAN -> ScanScreen(
            discovered = discovered,
            stats = stats,
            boundMacs = boundMacs,
            recentPackets = recentPackets,
            granted = granted,
            onRequestPermission = { launcher.launch(needed) },
            onBack = { overlay = null },
            onBind = { device, name, useUuid ->
                val frame = device.ibeacon
                val mac = device.mac
                val target = when {
                    useUuid && frame != null -> com.fbb.pickup.core.BeaconTarget.IBeacon(
                        frame.uuid,
                        frame.major,
                        frame.minor,
                    )
                    mac != null -> com.fbb.pickup.core.BeaconTarget.Mac(mac)
                    else -> null
                }
                if (target != null) {
                    Engine.addBinding(
                        Binding(
                            id = "b" + System.currentTimeMillis(),
                            childName = name,
                            target = target,
                        )
                    )
                }
                overlay = null
            },
        )
        Overlay.CALIBRATION -> CalibrationScreen(
            states = states,
            model = model,
            onSave = { m ->
                Engine.setModel(m)
                overlay = null
            },
            onBack = { overlay = null },
        )
        null -> Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (tab == 0) "接孩子" else "设置") },
                    actions = {
                        if (tab == 0) {
                            Icon(Icons.Default.Info, contentDescription = null)
                        }
                    },
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        icon = { Icon(Icons.Default.Info, contentDescription = null) },
                        label = { Text("仪表盘") },
                    )
                    NavigationBarItem(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = { Text("设置") },
                    )
                }
            },
        ) { inner ->
            if (tab == 0) {
                DashboardScreen(
                    modifier = Modifier.padding(inner),
                    monitoring = monitoring,
                    states = states,
                    records = records,
                    stats = stats,
                    health = scanHealth,
                    gattReport = gattReport,
                    granted = granted,
                    onStart = {
                        if (!granted) launcher.launch(needed) else startService(ctx)
                    },
                    onStop = { stopService(ctx) },
                    onOpenSettings = { tab = 1 },
                )
            } else {
                SettingsScreen(
                    modifier = Modifier.padding(inner),
                    bindings = bindings,
                    config = config,
                    model = model,
                    flags = flags,
                    states = states,
                    onOpenScan = { overlay = Overlay.SCAN },
                    onOpenCalibration = { overlay = Overlay.CALIBRATION },
                    onRemoveBinding = { id -> Engine.removeBinding(id) },
                    onAddBinding = { b -> Engine.addBinding(b) },
                    onConfigChange = { Engine.setConfig(it) },
                    onFlagsChange = { Engine.setFlags(it) },
                )
            }
        }
    }
}

private fun startService(ctx: Context) {
    val i = Intent(ctx, ProximityService::class.java)
    ContextCompat.startForegroundService(ctx, i)
}

private fun stopService(ctx: Context) {
    ctx.stopService(Intent(ctx, ProximityService::class.java))
}

fun requiredPermissions(): Array<String> {
    val list = ArrayList<String>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        list.add(Manifest.permission.BLUETOOTH_SCAN)
        list.add(Manifest.permission.BLUETOOTH_CONNECT)
    }
    // 鸿蒙这类定制系统上，BLE 扫描结果有时还要「位置信息」权限才吐数据。
    // Android 12+ 靠 neverForLocation 不需要它，但多申请一个不亏，拒绝了也不影响扫描。
    list.add(Manifest.permission.ACCESS_FINE_LOCATION)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        list.add(Manifest.permission.POST_NOTIFICATIONS)
    }
    return list.distinct().toTypedArray()
}

fun checkPermissions(ctx: Context, perms: Array<String>): Boolean =
    perms.all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }
