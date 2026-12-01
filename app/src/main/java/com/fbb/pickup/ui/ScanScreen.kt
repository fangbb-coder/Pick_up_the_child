@file:OptIn(ExperimentalMaterial3Api::class)

package com.fbb.pickup.ui

import android.bluetooth.le.ScanSettings
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fbb.pickup.ble.BleScanner
import com.fbb.pickup.core.DiscoveredDevice
import com.fbb.pickup.engine.Engine
import com.fbb.pickup.engine.RawPacket

@Composable
fun ScanScreen(
    discovered: List<DiscoveredDevice>,
    stats: com.fbb.pickup.engine.ScanStats,
    boundMacs: Set<String>,
    recentPackets: List<RawPacket>,
    granted: Boolean,
    onRequestPermission: () -> Unit,
    onBack: () -> Unit,
    onBind: (device: DiscoveredDevice, name: String, useUuid: Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    // 扫描策略：0 = 全量+扩展广播，1 = 全量但只收传统广播，2 = 定向 MAC
    var strategy by remember { mutableStateOf(0) }
    var macInput by remember { mutableStateOf("") }
    var macApplied by remember { mutableStateOf("") }

    DisposableEffect(granted, strategy, macApplied) {
        var scanner: BleScanner? = null
        if (granted) {
            error = null
            Engine.startDiscovery()
            scanner = BleScanner(
                context = ctx,
                iBeaconOnly = false,
                onResult = { mac, name, rssi, frame, rawHex, legacy, phy ->
                    Engine.onScanResult(mac, name, rssi, frame, rawHex, "检测页", legacy, phy)
                },
                onError = { msg ->
                    error = msg
                    Engine.noteScanError("检测页：" + msg)
                },
                legacyOnly = when (strategy) {
                    1 -> true
                    2 -> false
                    3 -> false
                    else -> null
                },
                phy = if (strategy == 3) ScanSettings.PHY_LE_ALL_SUPPORTED else null,
                macFilter = if (macApplied.isEmpty()) null else macApplied,
            )
            if (!scanner.start() && error == null) {
                error = "扫描启动失败"
            }
        } else {
            error = "还没有蓝牙权限，先授权才能扫描周围设备"
        }
        onDispose {
            scanner?.stop()
            Engine.stopDiscovery()
        }
    }

    var pending by remember { mutableStateOf<DiscoveredDevice?>(null) }
    var childName by remember { mutableStateOf("") }
    var useUuid by remember { mutableStateOf(true) }
    // 默认显示全部设备：只看信标时一旦本机没解析出 iBeacon 帧，列表会是空的，看着像坏了
    var onlyBeacon by remember { mutableStateOf(false) }
    var onlyMine by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    // 一键把扫描现状拼成纯文本复制出去，用户粘回来即可，不用截图
    fun copyDiagnostics() {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("BLE 诊断", Engine.diagnosticText()))
        } catch (e: Throwable) {
            error = "复制失败：" + (e.message ?: "未知错误")
        }
    }

    val beaconCount = discovered.count { it.isBeacon }
    val strongest = discovered.maxByOrNull { it.rssi }
    val filtered = discovered.filter { d ->
        (if (onlyMine) d.mac?.uppercase() in boundMacs else (if (onlyBeacon) d.isBeacon else true)) &&
            (
                query.isBlank() ||
                    d.displayName.contains(query, ignoreCase = true) ||
                    (d.mac?.contains(query, ignoreCase = true) ?: false) ||
                    (d.ibeacon?.uuid?.contains(query, ignoreCase = true) ?: false) ||
                    (d.ibeacon?.tag?.contains(query, ignoreCase = true) ?: false) ||
                    (d.rawHex?.contains(query, ignoreCase = true) ?: false)
                )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("检测新的蓝牙信标") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { inner ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(inner).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (granted) "正在扫描…" else "等待授权",
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "把学生身上的信标放在手机旁边 1 米内，一般几秒内出现。" +
                                "列表按「信标优先、信号最强」排序。",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (error != null) {
                            Text(
                                error!!,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (!granted) {
                            Button(onClick = onRequestPermission, modifier = Modifier.fillMaxWidth()) {
                                Text("去申请蓝牙权限")
                            }
                        }
                        Text(
                            "已发现 " + beaconCount + " 个信标，共 " + discovered.size + " 个设备",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "广播包 " + stats.packets + " · 信标帧 " + stats.beaconFrames,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (strongest != null) {
                            Text(
                                "当前最强信号：" + strongest.rssi + " dBm（" + strongest.displayName + "）",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            strongest.mac?.let {
                                Text("它的 MAC：" + it, style = MaterialTheme.typography.bodySmall)
                            }
                            strongest.rawHex?.let {
                                Text(
                                    "它的原始广播字节（排查用，发给我即可）：" + it,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = onlyBeacon,
                                onClick = { onlyBeacon = true },
                                label = { Text("只看信标") },
                            )
                            FilterChip(
                                selected = !onlyBeacon && !onlyMine,
                                onClick = { onlyBeacon = false; onlyMine = false },
                                label = { Text("全部设备") },
                            )
                            if (boundMacs.isNotEmpty()) {
                                FilterChip(
                                    selected = onlyMine,
                                    onClick = { onlyMine = true; onlyBeacon = false },
                                    label = { Text("我的信标") },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = strategy == 0,
                                onClick = { strategy = 0 },
                                label = { Text("平台默认") },
                            )
                            FilterChip(
                                selected = strategy == 1,
                                onClick = { strategy = 1 },
                                label = { Text("仅传统广播") },
                            )
                            FilterChip(
                                selected = strategy == 2,
                                onClick = { strategy = 2 },
                                label = { Text("含扩展广播") },
                            )
                            FilterChip(
                                selected = strategy == 3,
                                onClick = { strategy = 3 },
                                label = { Text("编码PHY") },
                            )
                        }
                        Text(
                            "平台默认 = 不动 setLegacy，实测最稳；含扩展广播 = 放行 BLE 5.0 扩展广播，" +
                                "信标发扩展广播时只有这一档能看到。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = macInput,
                            onValueChange = { macInput = it },
                            label = { Text("定向扫描：填信标 MAC（可选）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                macApplied = macInput.trim().uppercase()
                            }) { Text("应用定向") }
                            if (macApplied.isNotEmpty()) {
                                TextButton(onClick = { macApplied = "" }) { Text("取消定向") }
                            }
                        }
                        Text(
                            "定向扫描只上报这一个地址。有反应 = 全量扫描时被系统过滤掉了；" +
                                "没反应 = 设备没在广播，或它的地址变了。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { copyDiagnostics() }) { Text("复制诊断信息") }
                        }
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            label = { Text("按名字 / MAC / UUID / 原始字节过滤") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "找自己的信标：搜索框里输入 MAC 前缀 D9:4B 或 UUID 片段 01122334，" +
                                "命中后点开那一行看「原始广播字节」就能确认电波长什么样。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (recentPackets.isNotEmpty()) {
                item {
                    Card(shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "最近收到的广播包（最后 " + minOf(recentPackets.size, 12) + " 条，最新在上）",
                                fontWeight = FontWeight.Bold,
                            )
                            recentPackets.takeLast(12).reversed().forEach { p ->
                                Text(
                                    (p.mac ?: "MAC?") + "  " + p.rssi + "dBm  " + (p.rawHex ?: "-"),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
            if (beaconCount == 0 && discovered.isNotEmpty()) {
                item {
                    Card(shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("当前环境 0 个信标", fontWeight = FontWeight.Bold)
                            Text(
                                "两种可能：① 信标不在手机无线路径内（EW 信标在开阔地 30 到 50 米内一般都能扫到，" +
                                    "隔墙多、离电脑远就可能扫不到）——把信标拿到手机旁 1 米内再扫一次；" +
                                    "② 本机没有按标准上报 iBeacon 帧 —— " +
                                    "这种情况下把上面那段「原始广播字节」发给我，我按鸿蒙的实际上报格式适配。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            if (discovered.isEmpty()) {
                item {
                    Card(shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("还没扫到任何设备", fontWeight = FontWeight.Bold)
                            Text(
                                when {
                                    stats.packets == 0L ->
                                        "一个广播包都没收到：确认蓝牙已打开、已授权「附近设备」。"
                                    stats.beaconFrames == 0L ->
                                        "收到了 BLE 广播，但没解析出 iBeacon 帧。"
                                    else -> "设备列表被过滤条件挡掉了，试试切到「全部设备」或清空搜索词。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            if (filtered.isEmpty() && discovered.isNotEmpty()) {
                item {
                    Text(
                        "当前视图没有匹配的设备，试试切到「全部设备」或换个关键词。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            items(filtered, key = { it.id }) { d ->
                var showHex by remember(d.id) { mutableStateOf(false) }
                Card(
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.clickable {
                        pending = d
                        childName = d.displayName
                        // 没解析出 iBeacon 帧的设备，默认按 MAC 绑（帧不可用时只有这条路）
                        useUuid = d.isBeacon
                    },
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                d.displayName,
                                fontWeight = if (d.isBeacon) FontWeight.Bold else FontWeight.Normal,
                            )
                            Text(d.rssi.toString() + " dBm")
                        }
                        Text(
                            d.mac ?: "MAC 读不到（缺 BLUETOOTH_CONNECT 权限，不影响按信标绑定）",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        val frame = d.ibeacon
                        if (frame != null) {
                            Text(
                                "iBeacon " + frame.uuid + " :" + frame.major + ":" + frame.minor,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                            )
                        } else {
                            Text(
                                "不是 iBeacon 协议，只能用 MAC 方式绑定（稳定性略差）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "广播 " + d.broadcastCount + " 次 · 间隔约 " +
                                (d.intervalMs?.let { (it / 100.0).toInt().toString() + " ms" } ?: "—"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        d.rawHex?.let {
                            TextButton(
                                onClick = { showHex = !showHex },
                                contentPadding = PaddingValues(0.dp),
                            ) { Text(if (showHex) "收起原始字节" else "看原始广播字节") }
                            if (showHex) {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }

    val device = pending
    if (device != null) {
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("绑定信标") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(device.mac ?: "（读不到 MAC）", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = childName,
                        onValueChange = { childName = it },
                        label = { Text("给谁用（孩子的名字）") },
                        singleLine = true,
                    )
                    // 有 iBeacon 帧：可以按 UUID 绑，也可以按 MAC 绑
                    // 没有 iBeacon 帧：只能按 MAC 绑 —— 而在场判定本来就看地址，一样能预警
                    if (device.isBeacon) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = useUuid, onClick = { useUuid = true })
                            Text("按 iBeacon 绑定（推荐）")
                        }
                    }
                    if (device.canBindByMac) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = !useUuid, onClick = { useUuid = false })
                            Text("按 MAC 地址绑定（在场判定更可靠）")
                        }
                    }
                    Text(
                        if (device.isBeacon) {
                            "iBeacon 方式写全了 UUID + major + minor，不会误匹配邻居家同款信标，" +
                                "而且不依赖蓝牙连接权限。"
                        } else {
                            "这台设备没解析出 iBeacon 帧，按 MAC 绑定照样能预警：" +
                                "在场判定看的是 BLE 地址，iBeacon 帧只用来确认身份。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = childName.trim().ifEmpty { device.displayName }
                    onBind(device, name, useUuid)
                }) { Text("绑定") }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text("取消") }
            },
        )
    }
}
