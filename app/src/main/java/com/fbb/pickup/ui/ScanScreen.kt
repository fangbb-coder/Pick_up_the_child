@file:OptIn(ExperimentalMaterial3Api::class)

package com.fbb.pickup.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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

@Composable
fun ScanScreen(
    discovered: List<DiscoveredDevice>,
    boundMacs: Set<String>,
    granted: Boolean,
    onRequestPermission: () -> Unit,
    onBack: () -> Unit,
    onBind: (device: DiscoveredDevice, name: String, useUuid: Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(granted) {
        var scanner: BleScanner? = null
        if (granted) {
            error = null
            Engine.startDiscovery()
            scanner = BleScanner(
                context = ctx,
                iBeaconOnly = false,
                onResult = { mac, name, rssi, frame ->
                    Engine.onScanResult(mac, name, rssi, frame)
                },
                onError = { msg ->
                    error = msg
                    Engine.noteScanError("检测页：" + msg)
                },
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

    val beaconCount = discovered.count { it.isBeacon }
    val filtered = discovered.filter { d ->
        (if (onlyMine) d.mac?.uppercase() in boundMacs else (if (onlyBeacon) d.isBeacon else true)) &&
            (
                query.isBlank() ||
                    d.displayName.contains(query, ignoreCase = true) ||
                    (d.mac?.contains(query, ignoreCase = true) ?: false) ||
                    (d.ibeacon?.uuid?.contains(query, ignoreCase = true) ?: false) ||
                    (d.ibeacon?.tag?.contains(query, ignoreCase = true) ?: false)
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
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            label = { Text("按名字 / MAC / UUID 过滤") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "点一条即可绑定。绑定后由后台直连读取信号强度，接近时通知提醒。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (discovered.isEmpty()) {
                item {
                    Card(shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("还没扫到任何设备", fontWeight = FontWeight.Bold)
                            Text(
                                "确认蓝牙已打开、已授权「附近设备」，并把信标拿到手机旁 1 米内。",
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
