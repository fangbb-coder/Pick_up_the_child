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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fbb.pickup.core.BeaconLiveState
import com.fbb.pickup.core.DistanceModel

@Composable
fun CalibrationScreen(
    states: List<BeaconLiveState>,
    model: DistanceModel,
    onSave: (DistanceModel) -> Unit,
    onBack: () -> Unit,
) {
    var selectedId by remember { mutableStateOf(states.firstOrNull()?.bindingId) }
    var nearRssi by remember { mutableStateOf<Int?>(null) }
    var farRssi by remember { mutableStateOf<Int?>(null) }
    var farDistance by remember { mutableStateOf("10") }
    var result by remember { mutableStateOf<DistanceModel?>(null) }

    val selected = states.firstOrNull { it.bindingId == selectedId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("距离标定") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier.fillMaxSize().padding(inner).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("第 1 步：选一个信标", fontWeight = FontWeight.Bold)
                    if (states.isEmpty()) {
                        Text("还没有绑定信标。", style = MaterialTheme.typography.bodyMedium)
                    }
                    states.forEach { st ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            OutlinedButton(onClick = { selectedId = st.bindingId }) {
                                Text((if (st.bindingId == selectedId) "● " else "○ ") + st.childName)
                            }
                            Text(
                                st.smoothedRssi?.let { it.toString() + " dBm" } ?: "无信号",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("第 2 步：信标放在 1 米处，记录 RSSI", fontWeight = FontWeight.Bold)
                    Text(
                        "把信标拿到离手机 1 米左右，手不要挡住信标，等仪表盘上的 RSSI 稳定后点记录。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(
                        onClick = { nearRssi = selected?.smoothedRssi },
                        enabled = selected != null && selected.smoothedRssi != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("记录 1 米处的 RSSI" + (nearRssi?.let { "（$it dBm）" } ?: ""))
                    }
                }
            }

            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("第 3 步：走到远处，记录 RSSI", fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = farDistance,
                        onValueChange = { farDistance = it },
                        label = { Text("这里大概多少米（建议 10 到 30 米之间）") },
                        singleLine = true,
                    )
                    Button(
                        onClick = { farRssi = selected?.smoothedRssi },
                        enabled = selected != null && selected.smoothedRssi != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("记录远处的 RSSI" + (farRssi?.let { "（$it dBm）" } ?: ""))
                    }
                }
            }

            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("第 4 步：计算并保存", fontWeight = FontWeight.Bold)
                    val n1 = nearRssi
                    val n2 = farRssi
                    val d2 = farDistance.toDoubleOrNull()
                    val computed = if (n1 != null && n2 != null && d2 != null && d2 > 1.0) {
                        DistanceModel.fitTwoPoints(1.0, n1, d2, n2)
                    } else {
                        null
                    }
                    Text(
                        if (computed == null) "还差数据" else
                            "1 米参考值 " + computed.measuredPowerDbm + " dBm，路径损耗指数 " +
                                String.format("%.2f", computed.pathLossExponent),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (computed != null) {
                        Button(
                            onClick = { result = computed; onSave(computed) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("保存并使用这组参数") }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "当前参数：1 米参考值 " + model.measuredPowerDbm + " dBm，指数 " +
                            String.format("%.2f", model.pathLossExponent),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = { onSave(DistanceModel()) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("恢复默认值（信标自带 -61 dBm，指数 2.2）") }
                }
            }
        }
    }
}
