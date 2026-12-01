# student-pickup-bt — 项目约定

> Android 原生 App：家长手机扫描孩子身上的 BLE 信标，接近时预警。

## 构建

```powershell
cd 'D:\程序\00-active-projects\student-pickup-bt'
$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot'
$env:ANDROID_HOME = 'C:\Users\win11\AppData\Local\Android\Sdk'

.\tools\run-core-tests.ps1       # 42 项断言；不要用 gradlew :core:test（中文路径会导致 worker 类加载失败）
.\gradlew.bat :app:assembleDebug
```

- Gradle 发行包必须走 **腾讯云镜像**（官方源被墙，见 `gradle/wrapper/gradle-wrapper.properties`）
- JDK 17（微软版已装）；AGP 8.13.0 / Gradle 8.14.3 / Kotlin 2.2.0
- **三个环境坑**（换机器照抄）：发行包源被墙 → 改腾讯云镜像；路径含中文 → `android.overridePathCheck=true`
  且测试走 `tools\run-core-tests.ps1`；系统 `JAVA_HOME=D:\tools\jdk-21` → 不用 `jvmToolchain(17)`

## 代码位置

| 关注点 | 文件 |
|---|---|
| iBeacon 字节序、帧解析 | `core/.../IBeaconParser.kt` |
| 绑定串语义（MAC vs UUID:minor:major） | `core/.../BeaconTarget.kt` |
| RSSI 滤波（时间窗，不是样本数） | `core/.../RssiFilter.kt` |
| 距离模型与拟合 | `core/.../DistanceModel.kt` |
| 三档迟滞状态机 | `core/.../ProximityStateMachine.kt` |
| 绑定/状态/预警事件总线 | `app/.../engine/Engine.kt` |
| 常驻前台服务 | `app/.../service/ProximityService.kt` |
| 通知与声音震动 | `app/.../notify/Notifier.kt` |

## 硬规矩

1. **iBeacon 的 major/minor 是大端**，厂商 ID 是小端。读反了绑定永远不匹配（历史事故，见 BEACON-FACTS.md §2）
2. **绑定串默认写全 UUID + major + minor**。EW 出厂 UUID 通用，只填 UUID 会撞邻居同款信标
3. **RSSI 阈值不可跨设备移植**。任何绝对 dBm 值必须在目标手机上标定
4. **RSSI = -127 是「没收到」哨兵，RSSI > 0 是垃圾值**，解析时一律丢弃
5. **滤波按时间窗不按样本数**。信标广播间隔变了，样本数窗口的延迟就全错
6. 改 core 模块必须跑 `:core:test`：里面用**真实采集的广播字节和 RSSI 轨迹**当夹具

## 外部资料

- 信标与固件背景：`D:\程序\08-utility-tools\xiaozhi-esp32-doubao\README.md` §13
- 物理可行性验证：同目录 `ble-arrival/README.md`
- 完整信标事实：`BEACON-FACTS.md`（附件）
