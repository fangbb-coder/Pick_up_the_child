package com.fbb.pickup.engine

import com.fbb.pickup.core.BeaconLiveState
import com.fbb.pickup.core.BeaconTarget
import com.fbb.pickup.core.DistanceModel
import com.fbb.pickup.core.DiscoveredDevice
import com.fbb.pickup.core.IBeaconFrame
import com.fbb.pickup.core.ProximityConfig
import com.fbb.pickup.core.ProximityEvent
import com.fbb.pickup.core.ProximityStateMachine
import com.fbb.pickup.core.ProximityTier
import com.fbb.pickup.core.RssiFilter
import com.fbb.pickup.data.ArrivalRecord
import com.fbb.pickup.data.AppFlags
import com.fbb.pickup.data.Binding
import com.fbb.pickup.data.Store
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 扫描诊断计数。
 * 不依赖 logcat，页面上直接能看出「手机到底收到没收到广播包」：
 *  - packets = 0：没扫到任何东西（权限 / 蓝牙没开 / 手机离信标太远）
 *  - packets > 0 但 beaconFrames = 0：扫到了 BLE 但没识别出 iBeacon
 *  - matched = 0：识别出信标了，但和绑定串对不上
 */
data class ScanStats(
    val packets: Long = 0,
    val beaconFrames: Long = 0,
    val matched: Long = 0,
    val updatedAt: Long = 0L,
)

/** 扫描链路健康状况：App 要能自己回答「为什么一个包都没有」 */
data class ScanHealth(
    /** 前台服务的扫描是否在跑 */
    val running: Boolean = false,
    val startedAt: Long = 0L,
    /** 最近一次扫描错误（启动失败、被系统拒绝等） */
    val lastError: String? = null,
    val lastErrorAt: Long = 0L,
)

/** 一条原始广播包记录：排查「这台手机到底收到了什么」用 */
data class RawPacket(
    val at: Long,
    val mac: String?,
    val name: String?,
    val rssi: Int,
    val frame: IBeaconFrame?,
    val rawHex: String?,
)

/** 一次预警 */
data class AlertEvent(
    val bindingId: String,
    val childName: String,
    val tier: ProximityTier,
    val distanceMeters: Double,
    val kind: ArrivalRecord.Kind,
    val title: String,
    val text: String,
)

/**
 * 全局引擎：持有绑定、配置、每个信标的跟踪状态。
 * UI 与前台服务共用同一份状态。
 */
object Engine {

    private lateinit var store: Store

    private val _bindings = MutableStateFlow<List<Binding>>(emptyList())
    val bindings = _bindings.asStateFlow()

    private val _states = MutableStateFlow<List<BeaconLiveState>>(emptyList())
    val states = _states.asStateFlow()

    private val _records = MutableStateFlow<List<ArrivalRecord>>(emptyList())
    val records = _records.asStateFlow()

    private val _config = MutableStateFlow(ProximityConfig())
    val config = _config.asStateFlow()

    private val _model = MutableStateFlow(DistanceModel())
    val model = _model.asStateFlow()

    private val _flags = MutableStateFlow(AppFlags())
    val flags = _flags.asStateFlow()

    private val _monitoring = MutableStateFlow(false)
    val monitoring = _monitoring.asStateFlow()

    private val _discovered = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val discovered = _discovered.asStateFlow()

    private val _alerts = MutableSharedFlow<AlertEvent>(extraBufferCapacity = 32)
    val alerts = _alerts.asSharedFlow()

    private val _scanStats = MutableStateFlow(ScanStats())
    val scanStats = _scanStats.asStateFlow()

    private val _scanHealth = MutableStateFlow(ScanHealth())
    val scanHealth = _scanHealth.asStateFlow()

    /** 最近收到的原始广播包（最多 80 条） */
    private val _recentPackets = MutableStateFlow<List<RawPacket>>(emptyList())
    val recentPackets = _recentPackets.asStateFlow()
    private val packetLog = ArrayDeque<RawPacket>()

    /** 已绑定信标对应的 MAC 集合：检测页可以据此「只看我绑定的信标」 */
    private val _boundMacs = MutableStateFlow<Set<String>>(emptySet())
    val boundMacs = _boundMacs.asStateFlow()
    private var statPackets = 0L
    private var statFrames = 0L
    private var statMatched = 0L
    private var statGattSamples = 0L
    private var lastStatsPublish = 0L

    private val trackers = LinkedHashMap<String, Tracker>()
    private val found = LinkedHashMap<String, DiscoveryItem>()

    /** 设备台账：按 MAC 记录最近一次出现。任何 ROM 都会报地址，这是最可靠的在场依据 */
    private val devices = LinkedHashMap<String, DeviceSight>()

    /** 绑定 id -> 已确认的 MAC。iBeacon 模式匹配成功一次后记住地址，之后按地址追踪 */
    private val bindingMac = HashMap<String, String>()

    @Volatile
    private var discoveryActive = false

    private var lastDiscoveryPublish = 0L
    private val discoveryPublishIntervalMs = 400L

    fun init(store: Store) {
        this.store = store
        _bindings.value = store.loadBindings()
        _config.value = store.loadConfig()
        _model.value = store.loadModel()
        _flags.value = store.loadFlags()
        _records.value = store.loadRecords()
        rebuildStates()
    }

    fun setBindings(list: List<Binding>) {
        _bindings.value = list
        store.saveBindings(list)
        trackers.keys.retainAll(list.map { it.id }.toSet())
        bindingMac.keys.retainAll(list.map { it.id }.toSet())
        publishBoundMacs()
        rebuildStates()
    }

    fun addBinding(binding: Binding) {
        setBindings(_bindings.value + binding)
    }

    fun removeBinding(id: String) {
        setBindings(_bindings.value.filterNot { it.id == id })
    }

    fun setConfig(c: ProximityConfig) {
        if (c == _config.value) return
        _config.value = c
        store.saveConfig(c)
        trackers.values.forEach { it.machine = ProximityStateMachine(c) }
    }

    fun setModel(m: DistanceModel) {
        _model.value = m
        store.saveModel(m)
    }

    fun setFlags(f: AppFlags) {
        _flags.value = f
        store.saveFlags(f)
    }

    fun setMonitoring(on: Boolean) {
        _monitoring.value = on
    }

    fun noteScanStarted() {
        val h = _scanHealth.value
        _scanHealth.value = h.copy(
            running = true,
            startedAt = if (h.startedAt > 0L) h.startedAt else System.currentTimeMillis(),
        )
    }

    fun noteScanStopped() {
        _scanHealth.value = _scanHealth.value.copy(running = false)
    }

    /** 记录扫描错误；只保留最近一条，带时间戳 */
    fun noteScanError(msg: String) {
        _scanHealth.value = _scanHealth.value.copy(
            lastError = msg,
            lastErrorAt = System.currentTimeMillis(),
        )
    }

    fun startDiscovery() {
        found.clear()
        discoveryActive = true
        lastDiscoveryPublish = 0L
        _discovered.value = emptyList()
    }

    fun stopDiscovery() {
        discoveryActive = false
        publishDiscovery(force = true)
    }

    /** 各扫描器来源分别计数：分辨「扩展扫描器拿到了信标」和「扩展扫描器把传统扫描器搞挂了」 */
    private val sourcePackets = LinkedHashMap<String, Long>()

    /** GATT 直连探测的结果（扫描收不到时的兜底路径） */
    private val _gattReport = MutableStateFlow<List<String>>(emptyList())
    val gattReport = _gattReport.asStateFlow()

    fun noteGattReport(line: String) {
        _gattReport.value = (_gattReport.value + line).takeLast(15)
    }

    /** 传统广播 vs BLE 5.0 扩展广播 的包数 */
    private val advKindPackets = LinkedHashMap<String, Long>()

    /** 按 PHY 统计：1M / 2M / Coded */
    private val phyPackets = LinkedHashMap<String, Long>()

    fun onScanResult(
        mac: String?,
        name: String?,
        rssi: Int,
        frame: IBeaconFrame?,
        rawHex: String? = null,
        source: String = "主",
        legacy: Boolean = true,
        phy: Int = 0,
    ) {
        val now = System.currentTimeMillis()
        statPackets++
        sourcePackets[source] = (sourcePackets[source] ?: 0L) + 1L
        val kind = if (legacy) "传统广播" else "扩展广播"
        advKindPackets[kind] = (advKindPackets[kind] ?: 0L) + 1L
        val p = phyName(phy)
        phyPackets[p] = (phyPackets[p] ?: 0L) + 1L
        if (frame != null) statFrames++
        packetLog.addLast(RawPacket(now, mac, name, rssi, frame, rawHex))
        while (packetLog.size > 80) packetLog.removeFirst()
        if (discoveryActive) updateDiscovery(mac, name, rssi, frame, rawHex, now)

        // 设备台账：有地址就记一份。BLE 地址是判断「在不在场」最可靠的依据，
        // 不依赖 iBeacon 帧能不能被解析出来。
        if (mac != null) {
            val key = mac.uppercase()
            val old = devices[key]
            devices[key] = DeviceSight(
                mac, rssi, now, frame ?: old?.frame, (old?.count ?: 0) + 1,
                rawHex ?: old?.rawHex, name ?: old?.name,
            )
        }

        // 匹配：MAC 模式只看地址；iBeacon 模式先看帧，帧解不出来时退回用已确认过的地址
        var touched = false
        _bindings.value.forEach { b ->
            if (!b.enabled) return@forEach
            val hit = when (val target = b.target) {
                is BeaconTarget.Mac -> mac != null && target.matches(null, mac)
                is BeaconTarget.IBeacon ->
                    target.matches(frame, mac) ||
                        (mac != null && bindingMac[b.id]?.equals(mac.uppercase()) == true)
            }
            if (!hit) return@forEach
            if (mac != null) bindingMac[b.id] = mac.uppercase()
            val t = trackers.getOrPut(b.id) { Tracker() }
            handleSample(t, b, now, rssi)
            touched = true
        }
        publishBoundMacs()
        if (touched) {
            statMatched++
            rebuildStates()
        }
        publishStats(force = touched)
    }

    /** 诊断计数最多每秒刷一次，避免每个包都触发界面重组 */
    private fun publishStats(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastStatsPublish < 1000L) return
        lastStatsPublish = now
        _scanStats.value = ScanStats(
            packets = statPackets,
            beaconFrames = statFrames,
            matched = statMatched,
            updatedAt = now,
        )
        _recentPackets.value = packetLog.toList()
    }

    /**
     * GATT 直连读到的 RSSI：走和扫描完全一样的匹配与判定逻辑。
     * 这样「扫不到但连得上」的设备也能正常触发接近预警。
     */
    fun onRssiSample(mac: String, rssi: Int) {
        val now = System.currentTimeMillis()
        statGattSamples++
        var touched = false
        _bindings.value.forEach { b ->
            if (!b.enabled) return@forEach
            val hit = when (val target = b.target) {
                is BeaconTarget.Mac -> target.matches(null, mac)
                is BeaconTarget.IBeacon -> bindingMac[b.id]?.equals(mac.uppercase()) == true
            }
            if (!hit) return@forEach
            val t = trackers.getOrPut(b.id) { Tracker() }
            handleSample(t, b, now, rssi)
            touched = true
        }
        if (touched) rebuildStates()
    }

    /** 每秒调用：检查失联超时 */
    fun tick(now: Long) {
        var changed = false
        _bindings.value.forEach { b ->
            val t = trackers[b.id] ?: return@forEach
            t.machine.checkStale(now)?.let { ev ->
                t.present = false
                publish(b, ev)
                changed = true
            }
        }
        if (changed) rebuildStates()
    }

    /**
     * 把当前扫描状况拼成纯文本，用户复制粘贴就能回传，不用截图、不用对着界面描述。
     */
    fun diagnosticText(extra: String? = null): String {
        val sb = StringBuilder()
        sb.append("== 接孩子 BLE 诊断 ==").append('\n')
        sb.append("时间 ").append(fmtTime(System.currentTimeMillis())).append('\n')
        val h = _scanHealth.value
        sb.append("--- 扫描健康 ---").append('\n')
        sb.append("监听中=").append(h.running)
            .append("  扫描启动于=").append(if (h.startedAt > 0L) fmtTime(h.startedAt) else "-")
            .append("  监控中=").append(_monitoring.value).append('\n')
        sb.append("最近错误=").append(h.lastError ?: "无")
            .append(" @").append(if (h.lastErrorAt > 0L) fmtTime(h.lastErrorAt) else "-").append('\n')
        if (extra != null) sb.append(extra).append('\n')
        sb.append("广播包 ").append(statPackets)
            .append(" · 信标帧 ").append(statFrames)
            .append(" · 已匹配 ").append(statMatched).append('\n')
        sb.append("设备 ").append(found.size)
            .append(" 个 · 台账 ").append(devices.size).append(" 个").append('\n')
        sb.append("--- 绑定 ---").append('\n')
        if (_bindings.value.isEmpty()) sb.append("(无)").append('\n')
        _bindings.value.forEach { b ->
            sb.append(b.childName).append("  ").append(b.target.serialize()).append('\n')
        }
        sb.append("--- 最近 ").append(minOf(packetLog.size, 30)).append(" 条广播包 ---").append('\n')
        packetLog.toList().takeLast(30).forEach { p ->
            sb.append(fmtTime(p.at)).append("  ")
                .append(p.mac ?: "MAC?").append("  ")
                .append(p.rssi).append("dBm  ")
                .append(p.name ?: "").append("  ")
                .append(p.rawHex ?: "-").append('\n')
        }
        sb.append("--- 广播类型分布 ---").append('\n')
        if (advKindPackets.isEmpty()) {
            sb.append("(无)").append('\n')
        } else {
            advKindPackets.forEach { (k, v) -> sb.append(k).append("：").append(v).append(" 包").append('\n') }
        }
        sb.append("--- PHY 分布 ---").append('\n')
        if (phyPackets.isEmpty()) {
            sb.append("(无)").append('\n')
        } else {
            phyPackets.forEach { (k, v) -> sb.append(k).append("：").append(v).append(" 包").append('\n') }
        }
        sb.append("--- 各扫描器包数 ---").append('\n')
        if (sourcePackets.isEmpty()) {
            sb.append("(无)").append('\n')
        } else {
            sourcePackets.forEach { (k, v) -> sb.append(k).append("：").append(v).append(" 包").append('\n') }
        }
        sb.append("--- GATT 直连探测 ---").append('\n')
        sb.append("GATT 采样 ").append(statGattSamples).append(" 次").append('\n')
        val gr = _gattReport.value
        if (gr.isEmpty()) sb.append("(还没跑过)").append('\n') else gr.forEach { sb.append(it).append('\n') }
        sb.append("--- 目标核查 ---").append('\n')
        _bindings.value.forEach { b ->
            val mac = when (val t = b.target) {
                is BeaconTarget.Mac -> t.mac.uppercase()
                is BeaconTarget.IBeacon -> bindingMac[b.id]?.uppercase()
            }
            val byMac = mac?.let { m -> devices[m] }
            val byFrame = devices.values.firstOrNull { d -> b.target.matches(d.frame, d.mac) }
            sb.append(b.childName)
                .append(" 绑定=").append(b.target.serialize())
                .append(" 地址=").append(mac ?: "未知")
                .append(" | 按地址=").append(
                    byMac?.let { "在 " + fmtTime(it.lastSeen) + " " + it.rssi + "dBm " + it.count + "次 " + (it.rawHex ?: "") }
                        ?: "未出现"
                )
                .append(" | 按帧=").append(
                    byFrame?.let { "在 " + it.mac + " " + it.rssi + "dBm " + (it.rawHex ?: "") }
                        ?: "未出现"
                )
                .append(" | 按名=").append(
                    devices.values.firstOrNull { d -> d.name?.contains("LJ01536", ignoreCase = true) == true }
                        ?.let { "在 " + it.mac + " " + it.rssi + "dBm " + it.count + "次 " + (it.rawHex ?: "") }
                        ?: "未出现"
                )
                .append('\n')
        }
        sb.append("--- 设备台账 ").append(devices.size).append(" 个（按广播次数，最多 120）---").append('\n')
        devices.values.sortedByDescending { it.count }.take(120).forEach { d ->
            sb.append(d.mac).append("  ").append(d.rssi).append("dBm  ").append(d.count).append("次  ")
                .append(d.name ?: "-").append("  ").append(d.frame?.tag ?: "-").append("  ")
                .append(d.rawHex ?: "-").append('\n')
        }
        sb.append("--- 最强 15 个设备 ---").append('\n')
        _discovered.value.take(15).forEach { d ->
            sb.append(d.rssi).append("dBm  ")
                .append(d.mac ?: "MAC?").append("  ")
                .append(d.displayName).append("  广播").append(d.broadcastCount).append("次  ")
                .append(d.rawHex ?: "-").append('\n')
        }
        return sb.toString()
    }

    private fun fmtTime(t: Long): String =
        java.text.SimpleDateFormat("HH:mm:ss.SSS").format(java.util.Date(t))

    fun summary(): String {
        val list = _states.value
        if (list.isEmpty()) return "已绑定 " + _bindings.value.size + " 个信标，等待信号"
        val near = list.count { it.tier == ProximityTier.NEAR }
        val mid = list.count { it.tier == ProximityTier.MID }
        return "信标 " + list.size + " 个 · 接近 " + mid + " · 已到 " + near
    }

    private fun handleSample(t: Tracker, b: Binding, now: Long, rssi: Int) {
        if (!t.filter.add(now, rssi)) return
        t.count++
        if (t.lastSeen > 0L) {
            t.intervals.addLast(now - t.lastSeen)
            while (t.intervals.size > 12) t.intervals.removeFirst()
        }
        t.lastSeen = now
        t.present = true
        t.rawRssi = rssi
        val smoothed = t.filter.smoothed() ?: rssi
        t.smoothedRssi = smoothed
        val d = _model.value.distanceMeters(smoothed)
        t.distanceMeters = if (d.isNaN()) null else d
        t.machine.onSample(now, smoothed, d)?.let { publish(b, it) }
    }

    private fun publish(b: Binding, ev: ProximityEvent) {
        val now = System.currentTimeMillis()
        when (ev) {
            is ProximityEvent.TierChanged -> {
                val kind = when {
                    ev.to == ProximityTier.NEAR -> ArrivalRecord.Kind.ARRIVED
                    ev.to == ProximityTier.MID -> ArrivalRecord.Kind.APPROACH
                    ev.to == ProximityTier.FAR -> ArrivalRecord.Kind.LEFT
                    else -> ArrivalRecord.Kind.FOUND
                }
                val meters = String.format("%d", ev.distanceMeters.toInt())
                val title = when (kind) {
                    ArrivalRecord.Kind.ARRIVED -> "已到附近"
                    ArrivalRecord.Kind.APPROACH -> "接近提醒"
                    ArrivalRecord.Kind.LEFT -> "已离开"
                    else -> "状态变化"
                }
                val text = b.childName + " 距离约 " + meters + " 米"
                _alerts.tryEmit(AlertEvent(b.id, b.childName, ev.to, ev.distanceMeters, kind, title, text))
                addRecord(ArrivalRecord(now, b.id, b.childName, kind, title + " · " + text))
            }
            is ProximityEvent.Lost -> {
                _alerts.tryEmit(
                    AlertEvent(
                        b.id, b.childName, ProximityTier.FAR, ev.lastDistanceMeters ?: 0.0,
                        ArrivalRecord.Kind.LOST, "信号丢失", b.childName + " 的信标信号丢失"
                    )
                )
                addRecord(
                    ArrivalRecord(now, b.id, b.childName, ArrivalRecord.Kind.LOST, b.childName + " 的信标信号丢失")
                )
            }
        }
    }

    /** 把已确认的地址同步给界面（检测页可据此筛「我的信标」） */
    private fun publishBoundMacs() {
        val macs = LinkedHashSet<String>()
        _bindings.value.forEach { b ->
            when (val target = b.target) {
                is BeaconTarget.Mac -> macs.add(target.mac.uppercase())
                is BeaconTarget.IBeacon -> bindingMac[b.id]?.let { macs.add(it) }
            }
        }
        if (_boundMacs.value != macs) _boundMacs.value = macs
    }

    private fun addRecord(r: ArrivalRecord) {
        val list = (_records.value + r).takeLast(200)
        _records.value = list
        store.saveRecords(list)
    }

    private fun updateDiscovery(
        mac: String?,
        name: String?,
        rssi: Int,
        frame: IBeaconFrame?,
        rawHex: String?,
        now: Long,
    ) {
        val id = mac?.uppercase() ?: frame?.tag ?: name ?: "unknown"
        val old = found[id]
        val item = if (old == null) {
            DiscoveryItem(id, mac, name, rssi, frame, 1, now, emptyList(), rawHex)
        } else {
            val ints = if (old.lastSeen > 0) {
                (old.intervals + (now - old.lastSeen)).takeLast(12)
            } else {
                old.intervals
            }
            old.copy(
                mac = mac ?: old.mac,
                name = name ?: old.name,
                rssi = rssi,
                ibeacon = frame ?: old.ibeacon,
                rawHex = rawHex ?: old.rawHex,
                count = old.count + 1,
                lastSeen = now,
                intervals = ints,
            )
        }
        found[id] = item
        publishDiscovery(force = false)
    }

    /** 列表最多 400 ms 刷一次，避免每个广播包都触发一次整表重组 */
    private fun publishDiscovery(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastDiscoveryPublish < discoveryPublishIntervalMs) return
        lastDiscoveryPublish = now
        // 排序策略：**信标优先，其次信号最强**。
        // 之前按广播次数排 + 只留 60 条，结果每秒广播 1 次的 EW 信标
        // 会被周围广播频繁的设备挤出列表，用户根本看不到自己的信标。
        _discovered.value = found.values
            .sortedWith(
                compareByDescending<DiscoveryItem> { it.ibeacon != null }
                    .thenByDescending { it.rssi }
                    .thenByDescending { it.count }
            )
            .take(150)
            .map { d ->
                DiscoveredDevice(
                    id = d.id,
                    mac = d.mac,
                    name = d.name,
                    rssi = d.rssi,
                    ibeacon = d.ibeacon,
                    broadcastCount = d.count,
                    lastSeenMs = d.lastSeen,
                    intervalMs = d.intervals.medianOrNull(),
                    rawHex = d.rawHex,
                )
            }
    }

    private fun rebuildStates() {
        _states.value = _bindings.value.map { b ->
            val t = trackers[b.id]
            BeaconLiveState(
                bindingId = b.id,
                childName = b.childName,
                target = b.target,
                tier = t?.machine?.tier ?: ProximityTier.FAR,
                distanceMeters = t?.distanceMeters,
                rawRssi = t?.rawRssi,
                smoothedRssi = t?.smoothedRssi,
                lastSeenMs = t?.lastSeen ?: 0L,
                seenCount = t?.count ?: 0,
                intervalMs = t?.intervals?.medianOrNull(),
                present = (t?.present ?: false),
            )
        }
    }

    private class Tracker {
        val filter = RssiFilter()
        var machine = ProximityStateMachine(ProximityConfig())
        var lastSeen = 0L
        var count = 0
        var rawRssi: Int? = null
        var smoothedRssi: Int? = null
        var distanceMeters: Double? = null
        var present = false
        val intervals = ArrayDeque<Long>()
    }

    private data class DeviceSight(
        val mac: String,
        val rssi: Int,
        val lastSeen: Long,
        val frame: IBeaconFrame?,
        val count: Int,
        val rawHex: String? = null,
        val name: String? = null,
    )

    private data class DiscoveryItem(
        val id: String,
        val mac: String?,
        val name: String?,
        val rssi: Int,
        val ibeacon: IBeaconFrame?,
        val count: Int,
        val lastSeen: Long,
        val intervals: List<Long>,
        val rawHex: String? = null,
    )
}

/** BLE PHY 代码：1 = 1M，2 = 2M，3 = 编码 PHY */
internal fun phyName(phy: Int): String = when (phy) {
    1 -> "1M"
    2 -> "2M"
    3 -> "编码PHY"
    0 -> "未知"
    else -> "PHY" + phy
}

internal fun List<Long>.medianOrNull(): Long? {
    if (isEmpty()) return null
    val s = sorted()
    return s[s.size / 2]
}
