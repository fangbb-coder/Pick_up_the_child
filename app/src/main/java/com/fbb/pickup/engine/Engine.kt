package com.fbb.pickup.engine

import com.fbb.pickup.core.BeaconLiveState
import com.fbb.pickup.core.BeaconTarget
import com.fbb.pickup.core.BindingMatcher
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
 * 扫描计数。
 * 只留一个「收到多少个广播包」：它是判断蓝牙/权限/扫描是否正常的唯一硬指标，
 * 0 包时前台服务会给出明确提示（见 ProximityService）。
 */
data class ScanStats(
    val packets: Long = 0L,
)

/** 扫描链路健康状况：用于在界面上说明「为什么没在跑」 */
data class ScanHealth(
    /** 前台服务的扫描是否在跑 */
    val running: Boolean = false,
    val startedAt: Long = 0L,
    /** 最近一次扫描错误（蓝牙没开 / 权限不足 / 扫描器启动失败） */
    val lastError: String? = null,
    val lastErrorAt: Long = 0L,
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

    /**
     * GATT 直连状态：MAC -> 状态文字。
     * 直连是这块信标唯一稳定的信号来源，界面上要能一眼看出「连上了没」。
     */
    private val _gattStates = MutableStateFlow<Map<String, String>>(emptyMap())
    val gattStates = _gattStates.asStateFlow()

    /** 已绑定信标对应的 MAC 集合：检测页据此筛「我的信标」，服务据此建定向扫描 */
    private val _boundMacs = MutableStateFlow<Set<String>>(emptySet())
    val boundMacs = _boundMacs.asStateFlow()

    /**
     * 状态锁。
     *
     * 广播包来自两个扫描器（各自一条 Binder 回调线程），GATT 采样来自蓝牙回调线程，
     * tick() 来自服务协程 —— 三个来源同时读写 trackers/found/bindingMac。
     * 这些是 LinkedHashMap/HashMap，并发扩容时可能读到脏数据甚至死循环。
     * 所有对这三个容器的访问都在这个锁内完成。
     */
    private val lock = Any()

    /** 广播包计数：两个扫描器并发自增，用原子变量避免丢计数 */
    private val statPackets = java.util.concurrent.atomic.AtomicLong(0)

    private val trackers = LinkedHashMap<String, Tracker>()
    private val found = LinkedHashMap<String, DiscoveryItem>()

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
        synchronized(lock) {
            _bindings.value = list
            store.saveBindings(list)
            trackers.keys.retainAll(list.map { it.id }.toSet())
            bindingMac.keys.retainAll(list.map { it.id }.toSet())
            publishBoundMacs()
            rebuildStates()
        }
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

    /** 记录某个信标的 GATT 直连状态 */
    fun noteGattState(mac: String, status: String) {
        val key = mac.uppercase()
        if (_gattStates.value[key] == status) return
        _gattStates.value = _gattStates.value + (key to status)
    }

    fun startDiscovery() {
        synchronized(lock) {
            found.clear()
            discoveryActive = true
            lastDiscoveryPublish = 0L
            _discovered.value = emptyList()
        }
    }

    fun stopDiscovery() {
        synchronized(lock) {
            discoveryActive = false
            publishDiscovery(force = true)
        }
    }

    /**
     * 收到一个广播包。
     *
     * @param frame 解析出的 iBeacon 帧；这块信标在部分机型上永远解析不出来，
     *              所以在场判定最终看的是地址，帧只用来确认身份。
     */
    fun onScanResult(
        mac: String?,
        name: String?,
        rssi: Int,
        frame: IBeaconFrame?,
    ) {
        val now = System.currentTimeMillis()
        val count = statPackets.incrementAndGet()
        if (count % 20L == 0L || count == 1L) {
            _scanStats.value = ScanStats(packets = count)
        }

        var macsChanged = false
        var touched = false
        synchronized(lock) {
            if (discoveryActive) updateDiscovery(mac, name, rssi, frame, now)

            // 匹配规则统一走 core 的 BindingMatcher（纯函数，core 里有一整套测试）
            _bindings.value.forEach { b ->
                if (!b.enabled) return@forEach
                val target = b.target
                val hit = BindingMatcher.matches(target, frame, mac, bindingMac[b.id])
                if (!hit) return@forEach
                BindingMatcher.confirmMac(target, frame, mac)?.let { key ->
                    if (bindingMac[b.id] != key) {
                        bindingMac[b.id] = key
                        macsChanged = true
                    }
                }
                val t = trackers.getOrPut(b.id) { Tracker() }
                handleSample(t, b, now, rssi)
                touched = true
            }
            // 只在绑定地址真的变了才重算集合 —— 现场上百个包/秒，每次都重建 Set 是纯浪费
            if (macsChanged) publishBoundMacs()
            if (touched) rebuildStates()
        }
    }

    /**
     * GATT 直连读到的 RSSI：走和扫描完全一样的匹配与判定逻辑。
     * 这样「扫不到但连得上」的设备也能正常触发接近预警。
     */
    fun onRssiSample(mac: String, rssi: Int) {
        val now = System.currentTimeMillis()
        var touched = false
        synchronized(lock) {
            _bindings.value.forEach { b ->
                if (!b.enabled) return@forEach
                val hit = BindingMatcher.matches(b.target, null, mac, bindingMac[b.id])
                if (!hit) return@forEach
                val t = trackers.getOrPut(b.id) { Tracker() }
                handleSample(t, b, now, rssi)
                touched = true
            }
            if (touched) rebuildStates()
        }
    }

    /** 每秒调用：检查失联超时 */
    fun tick(now: Long) {
        var changed = false
        synchronized(lock) {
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
    }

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

    /** 把已确认的地址同步给界面与服务。调用方必须已持有 lock。 */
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

    /** 调用方必须已持有 lock。 */
    private fun updateDiscovery(
        mac: String?,
        name: String?,
        rssi: Int,
        frame: IBeaconFrame?,
        now: Long,
    ) {
        val id = mac?.uppercase() ?: frame?.tag ?: name ?: "unknown"
        val old = found[id]
        val item = if (old == null) {
            DiscoveryItem(id, mac, name, rssi, frame, 1, now, emptyList())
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

    private data class DiscoveryItem(
        val id: String,
        val mac: String?,
        val name: String?,
        val rssi: Int,
        val ibeacon: IBeaconFrame?,
        val count: Int,
        val lastSeen: Long,
        val intervals: List<Long>,
    )
}

internal fun List<Long>.medianOrNull(): Long? {
    if (isEmpty()) return null
    val s = sorted()
    return s[s.size / 2]
}
