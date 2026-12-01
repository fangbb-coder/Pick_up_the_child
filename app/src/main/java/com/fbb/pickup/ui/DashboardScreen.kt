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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fbb.pickup.core.BeaconLiveState
import com.fbb.pickup.core.ProximityTier
import com.fbb.pickup.data.ArrivalRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    modifier: Modifier,
    monitoring: Boolean,
    states: List<BeaconLiveState>,
    records: List<ArrivalRecord>,
    stats: com.fbb.pickup.engine.ScanStats,
    health: com.fbb.pickup.engine.ScanHealth,
    gattReport: List<String>,
    granted: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (monitoring) "监听中" else "已停止",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        when {
                            monitoring -> "切后台、锁屏都会继续扫描，接近时弹通知提醒"
                            !granted -> "需要蓝牙扫描权限才能工作，点下面的按钮授权"
                            else -> "开始后会在锁屏时用通知提醒你孩子接近"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (monitoring) {
                            OutlinedButton(onClick = onStop) { Text("停止监听") }
                        } else {
                            Button(
                                onClick = onStart,
                                colors = ButtonDefaults.buttonColors(),
                            ) { Text(if (granted) "开始监听" else "授权并开始") }
                        }
                    }
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("扫描诊断", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "广播包 " + stats.packets + " · 信标帧 " + stats.beaconFrames + " · 命中绑定 " + stats.matched,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "监听=" + (if (monitoring) "运行中" else "已停止") +
                            " · 扫描启动 " + (if (health.startedAt > 0L) timeText(health.startedAt) else "—"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    health.lastError?.let {
                        Text(
                            "最近错误：" + it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (gattReport.isNotEmpty()) {
                        Text(
                            "GATT 直连：" + gattReport.last(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        when {
                            stats.packets == 0L && !monitoring ->
                                "监听根本没在跑：点上面的「开始监听」。这是最常见的原因。"
                            stats.packets == 0L ->
                                "扫描已启动但一个广播包都没收到：确认蓝牙开着、已授权「附近设备」，" +
                                    "并且手机就在信标旁边 1 米内；还是 0 就去设置里换「扫描范围」试试。"
                            stats.beaconFrames == 0L ->
                                "收到了 BLE 广播，但一个 iBeacon 帧都没解析出来：把信标贴到手机旁 1 米内再试；" +
                                    "仍然是 0，说明本机没有上报 Apple 厂商数据。"
                            stats.matched == 0L ->
                                "识别出信标了，但没和你的绑定串对上：核对绑定串的 UUID / major / minor 是否一致。"
                            else ->
                                "链路正常：广播 → 解析 → 匹配都通了。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (states.isEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("还没有绑定信标", fontWeight = FontWeight.Bold)
                        Text(
                            "去「设置 → 绑定管理 → 检测新的蓝牙信标」，把学生身上的信标绑上。",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedButton(onClick = onOpenSettings) { Text("去绑定") }
                    }
                }
            }
        }

        items(states, key = { it.bindingId }) { st ->
            BeaconCard(st)
        }

        if (records.isNotEmpty()) {
            item {
                Text(
                    "事件记录",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            item { HorizontalDivider() }
            items(records.takeLast(12).reversed(), key = { it.ts.toString() + it.kind }) { r ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(r.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(
                        timeText(r.ts),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun BeaconCard(st: BeaconLiveState) {
    val (tierColor, tierText) = when (st.tier) {
        ProximityTier.FAR -> MaterialTheme.colorScheme.surfaceVariant to "较远"
        ProximityTier.MID -> MaterialTheme.colorScheme.tertiaryContainer to "接近中"
        ProximityTier.NEAR -> MaterialTheme.colorScheme.errorContainer to "已到附近"
    }
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = tierColor),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(st.childName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(tierText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(
                st.distanceText,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "距离是估算值，用于相对判断，不是精确测距",
                style = MaterialTheme.typography.bodySmall,
            )
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text(
                "原始 RSSI " + (st.rawRssi?.toString() ?: "—") +
                    " dBm · 平滑 " + (st.smoothedRssi?.toString() ?: "—") + " dBm",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "广播 " + st.seenCount + " 次 · 间隔约 " +
                    (st.intervalMs?.let { (it / 100.0).toInt().toString() + " ms" } ?: "—") +
                    " · " + (if (st.present) "在线" else "未见广播"),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "绑定串 " + st.target.serialize(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun timeText(ts: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ts))
