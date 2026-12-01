@file:OptIn(ExperimentalMaterial3Api::class)

package com.fbb.pickup.ui

import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fbb.pickup.core.BeaconLiveState
import com.fbb.pickup.core.DistanceModel
import com.fbb.pickup.core.ProximityConfig
import com.fbb.pickup.data.AppFlags
import com.fbb.pickup.data.Binding
import com.fbb.pickup.ble.GattProbe
import com.fbb.pickup.diag.CrashLog
import com.fbb.pickup.engine.Engine

@Composable
fun SettingsScreen(
    modifier: Modifier,
    bindings: List<Binding>,
    config: ProximityConfig,
    model: DistanceModel,
    flags: AppFlags,
    states: List<BeaconLiveState>,
    onOpenScan: () -> Unit,
    onOpenCalibration: () -> Unit,
    onRemoveBinding: (String) -> Unit,
    onAddBinding: (Binding) -> Unit,
    onConfigChange: (ProximityConfig) -> Unit,
    onFlagsChange: (AppFlags) -> Unit,
) {
    val ctx = LocalContext.current
    var macText by remember { mutableStateOf(flags.targetMacs) }
    var showManual by remember { mutableStateOf(false) }
    var manualTarget by remember { mutableStateOf("01122334-4556-6778-899A-ABBCCDDEEFF0:20000:933") }
    var manualPrefill by remember { mutableStateOf("01122334-4556-6778-899A-ABBCCDDEEFF0:20000:933") }
    LaunchedEffect(manualPrefill) { manualTarget = manualPrefill }
    var manualName by remember { mutableStateOf("") }
    var manualError by remember { mutableStateOf<String?>(null) }
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard("绑定管理") {
                if (bindings.isEmpty()) {
                    Text("还没有绑定任何信标。", style = MaterialTheme.typography.bodyMedium)
                }
                bindings.forEach { b ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(b.childName, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { onRemoveBinding(b.id) }) { Text("解绑") }
                        }
                        Text(
                            b.targetText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Button(onClick = onOpenScan, modifier = Modifier.fillMaxWidth()) {
                    Text("检测新的蓝牙信标")
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { showManual = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("手动输入绑定串")
                }
                OutlinedButton(
                    onClick = {
                        manualPrefill = flags.targetMacs.split(',').firstOrNull { it.isNotBlank() }?.trim()?.uppercase()
                            ?: ""
                        showManual = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("按候选 MAC 绑定（推荐）")
                }
                Text(
                    "打开后请把信标放在手机旁边 1 米内，几秒内会出现。选一条 → 填名字 → 绑定。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "⚠ 这块信标在手机上扫不到 iBeacon 帧（厂商段在扫描响应里，Android 公开 API 不给）。" +
                        "所以请用「按候选 MAC 绑定」——MAC 绑定的信标由 GATT 直连读 RSSI，一样能预警。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        item {
            SectionCard("距离标定") {
                Text(
                    "1 米参考值 " + model.measuredPowerDbm + " dBm · 路径损耗指数 " +
                        String.format("%.2f", model.pathLossExponent),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "RSSI 推算的距离是估算值。这两个数必须在这台手机上、在实际接送场景里标定，" +
                        "换手机或换楼层都要重标。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenCalibration, modifier = Modifier.fillMaxWidth()) {
                    Text("打开标定向导")
                }
            }
        }

        item {
            SectionCard("预警阈值") {
                LabeledSlider(
                    label = "预警档（接近中）：" + config.warnMeters.toInt() + " 米",
                    value = config.warnMeters.toFloat(),
                    range = 10f..120f,
                    steps = 21,
                ) { v -> onConfigChange(config.copy(warnMeters = v.toDouble())) }
                LabeledSlider(
                    label = "到达档（已到附近）：" + config.closeMeters.toInt() + " 米",
                    value = config.closeMeters.toFloat(),
                    range = 2f..80f,
                    steps = 77,
                ) { v -> onConfigChange(config.copy(closeMeters = v.toDouble())) }
                LabeledSlider(
                    label = "迟滞带：" + config.hysteresisMeters.toInt() + " 米",
                    value = config.hysteresisMeters.toFloat(),
                    range = 1f..20f,
                    steps = 18,
                ) { v -> onConfigChange(config.copy(hysteresisMeters = v.toDouble())) }
                LabeledSlider(
                    label = "连续命中几次才算到达：" + config.hitCount + " 次",
                    value = config.hitCount.toFloat(),
                    range = 1f..6f,
                    steps = 4,
                ) { v -> onConfigChange(config.copy(hitCount = v.toInt())) }
                LabeledSlider(
                    label = "连续几次不算才判离开：" + config.missCount + " 次",
                    value = config.missCount.toFloat(),
                    range = 1f..8f,
                    steps = 6,
                ) { v -> onConfigChange(config.copy(missCount = v.toInt())) }
                LabeledSlider(
                    label = "同档位提醒冷却：" + (config.cooldownMs / 1000) + " 秒",
                    value = (config.cooldownMs / 1000).toFloat(),
                    range = 0f..300f,
                    steps = 29,
                ) { v -> onConfigChange(config.copy(cooldownMs = v.toLong() * 1000)) }
                Text(
                    "信标广播间隔约 1 秒时，判定延迟大致 = （中值窗 + 平滑窗 + 命中次数）秒级，" +
                        "这里默认命中 2 次，实际一般在 3 到 6 秒内给出「接近」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            SectionCard("提醒方式") {
                SwitchRow("提醒声音", flags.soundEnabled) { v -> onFlagsChange(flags.copy(soundEnabled = v)) }
                SwitchRow("震动", flags.vibrateEnabled) { v -> onFlagsChange(flags.copy(vibrateEnabled = v)) }
                SwitchRow("打开 App 自动开始监听", flags.monitorOnLaunch) {
                    v -> onFlagsChange(flags.copy(monitorOnLaunch = v))
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                SwitchRow("定向监听（只扫已绑定的信标）", flags.targetedScan) {
                    v -> onFlagsChange(flags.copy(targetedScan = v))
                }
                Text(
                    "默认关闭。打开后监听只上报已绑定信标的 MAC。" +
                        "如果这台手机在全量扫描里看不到信标、定向扫描却能看到，就开这个。" +
                        "改完需要在仪表盘上停止再启动监听才生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            SectionCard("扫描范围（排查用）") {
                Text(
                    "当前：" + scanModeText(flags.scanMode),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = (flags.scanMode and 1) != 0,
                        onClick = { onFlagsChange(flags.copy(scanMode = flags.scanMode xor 1)) },
                        label = { Text("传统") },
                    )
                    FilterChip(
                        selected = (flags.scanMode and 2) != 0,
                        onClick = { onFlagsChange(flags.copy(scanMode = flags.scanMode xor 2)) },
                        label = { Text("扩展") },
                    )
                    FilterChip(
                        selected = (flags.scanMode and 4) != 0,
                        onClick = { onFlagsChange(flags.copy(scanMode = flags.scanMode xor 4)) },
                        label = { Text("编码PHY") },
                    )
                    FilterChip(
                        selected = (flags.scanMode and 8) != 0,
                        onClick = { onFlagsChange(flags.copy(scanMode = flags.scanMode xor 8)) },
                        label = { Text("定向MAC") },
                    )
                }
                OutlinedTextField(
                    value = macText,
                    onValueChange = { macText = it },
                    label = { Text("候选 MAC（逗号分隔，定向扫描与 GATT 探测都用它）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        onFlagsChange(flags.copy(targetMacs = macText.trim()))
                    }) { Text("保存候选 MAC") }
                    OutlinedButton(onClick = {
                        val macs = macText.split(',').map { it.trim().uppercase() }
                            .filter { it.isNotEmpty() }
                        GattProbe(ctx, macs) { line -> Engine.noteGattReport(line) }.start()
                    }) { Text("GATT 连通性测试") }
                }
                Text(
                    "定向扫描走控制器层地址过滤；GATT 测试是直接连上去读 RSSI——" +
                        "扫描收不到某个信标时，这是唯一还能拿到信号强度的办法。" +
                        "跑完点上面的「复制扫描诊断」就能看到结果。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "可以多选，每个开关对应一个并行扫描器：" +
                        "传统广播 / BLE 5.0 扩展广播 / 编码 PHY / 定向 MAC（只扫已绑定的地址）。" +
                        "诊断里会分别给出每个扫描器的包数、传统/扩展分布和 PHY 分布。" +
                        "如果某个开关一开就别人的包都收不到，把它关掉即可。" +
                        "改完要在仪表盘上停止再启动监听才生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            SectionCard("诊断") {
                var crashText by remember { mutableStateOf(CrashLog.last(ctx)) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val extra = buildString {
                            append("权限: ")
                            append(
                                requiredPermissions().joinToString(", ") { p ->
                                    p.substringAfterLast('.') + "=" +
                                        if (ContextCompat.checkSelfPermission(ctx, p) ==
                                            PackageManager.PERMISSION_GRANTED
                                        ) "已授" else "未授"
                                }
                            )
                            append("\n蓝牙开关: ")
                            append(
                                runCatching {
                                    val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                                    bm?.adapter?.isEnabled?.toString() ?: "未知"
                                }.getOrDefault("未知")
                            )
                            append("\n监听中: ").append(Engine.monitoring.value)
                            append("  扫描模式: ").append(scanModeText(Engine.flags.value.scanMode))
                        }
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("BLE 诊断", Engine.diagnosticText(extra)))
                    }) { Text("复制扫描诊断") }
                }
                Text(
                    "扫描诊断 = 广播包计数 + 绑定串 + 最近 30 条原始广播字节，" +
                        "粘回来我就能直接判断这台手机到底收到了什么。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (crashText.isBlank()) {
                    Text("没有记录到崩溃。", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("上次崩溃记录：", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        crashText.take(800),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("crash", crashText))
                        }) { Text("复制") }
                        TextButton(onClick = {
                            CrashLog.clear(ctx)
                            crashText = ""
                        }) { Text("清除") }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }

    if (showManual) {
        AlertDialog(
            onDismissRequest = { showManual = false },
            title = { Text("手动绑定信标") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "扫描列表里找不到时，可以直接把绑定串填进来。" +
                            "写全 UUID + major + minor 最稳（也就是信标上的那串三元组）。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = manualName,
                        onValueChange = { manualName = it; manualError = null },
                        label = { Text("孩子的名字") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = manualTarget,
                        onValueChange = { manualTarget = it; manualError = null },
                        label = { Text("绑定串") },
                        singleLine = true,
                    )
                    if (manualError != null) {
                        Text(
                            manualError!!,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = com.fbb.pickup.core.BeaconTarget.parse(manualTarget)
                    if (parsed == null) {
                        manualError = "绑定串格式不对：要么是 AA:BB:CC:DD:EE:FF，" +
                            "要么是 UUID 或 UUID:major:minor"
                    } else {
                        onAddBinding(
                            Binding(
                                id = "b" + System.currentTimeMillis(),
                                childName = manualName.trim().ifEmpty { "我的孩子" },
                                target = parsed,
                            )
                        )
                        showManual = false
                    }
                }) { Text("绑定") }
            },
            dismissButton = {
                TextButton(onClick = { showManual = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
        )
    }
}

private fun scanModeText(mask: Int): String {
    val parts = ArrayList<String>()
    if ((mask and 1) != 0) parts.add("传统广播")
    if ((mask and 2) != 0) parts.add("扩展广播")
    if ((mask and 4) != 0) parts.add("编码PHY")
    if ((mask and 8) != 0) parts.add("定向MAC")
    return if (parts.isEmpty()) "全关（App 会退回只跑传统广播）" else parts.joinToString(" + ")
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
