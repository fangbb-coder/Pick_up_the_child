@file:OptIn(ExperimentalMaterial3Api::class)

package com.fbb.pickup.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.fbb.pickup.core.BeaconLiveState
import com.fbb.pickup.core.DistanceModel
import com.fbb.pickup.core.ProximityConfig
import com.fbb.pickup.data.AppFlags
import com.fbb.pickup.data.Binding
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
    var showManual by remember { mutableStateOf(false) }
    var manualTarget by remember { mutableStateOf("") }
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
                    Text("手动输入信标 MAC")
                }
                Text(
                    "扫描列表里找不到时，可以直接把信标 MAC 地址填进来。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "只能按 MAC 地址绑定：这块信标的 iBeacon 帧在这台手机上解析不出来，" +
                        "按 UUID 绑定会绑上一个永远不会触发的项。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    label = "预警档（接近中）：" + config.warnMeters.toInt() + " 米 " + rssiHint(model, config.warnMeters),
                    value = config.warnMeters.toFloat(),
                    range = 10f..60f,
                    steps = 10,
                ) { v -> onConfigChange(config.copy(warnMeters = v.toDouble())) }
                LabeledSlider(
                    label = "到达档（已到附近）：" + config.closeMeters.toInt() + " 米 " + rssiHint(model, config.closeMeters),
                    value = config.closeMeters.toFloat(),
                    range = 2f..40f,
                    steps = 19,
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
            }
        }

        item {
            SectionCard("故障记录") {
                var crashText by remember { mutableStateOf(CrashLog.last(ctx)) }
                if (crashText.isBlank()) {
                    Text("没有记录到崩溃。", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("上次崩溃记录：", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        crashText.take(800),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = {
                        CrashLog.clear(ctx)
                        crashText = ""
                    }) { Text("清除") }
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
                        "填信标的 MAC 地址，格式 AA:BB:CC:DD:EE:FF，例如 D9:4B:54:01:1C:01。",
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
                        label = { Text("信标 MAC 地址") },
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
                        manualError = "格式不对：只能填 MAC 地址，格式为 AA:BB:CC:DD:EE:FF"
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

/**
 * 阈值对应的信号强度，附带「是否收得到」的提示。
 *
 * 距离是估算值，用户真正能感知的是「这个距离对应多少 dBm」。
 * 多数手机接收底噪约 -95dBm，低于这个值的阈值等于永远不会触发 ——
 * 把这层换算摆在设置页上，用户自己就能判断阈值设得合不合理。
 */
private fun rssiHint(model: DistanceModel, meters: Double): String {
    val n = model.pathLossExponent.coerceIn(1.0, 4.0)
    val rssi = model.measuredPowerDbm - 10.0 * n * Math.log10(meters.coerceAtLeast(0.1))
    val rounded = Math.round(rssi).toInt()
    return if (rssi < -95.0) {
        "（≈ $rounded dBm，已低于多数手机接收底噪，可能收不到）"
    } else {
        "（≈ $rounded dBm）"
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
