# LensLink 项目结构与构建总结

> 版本：V2.0  
> 日期：2026-08-02  
> 包名基准：`com.hpu.lenslink.*`

---

## 1. 架构总览

本项目采用 **Android 多模块（Multi-Module）** 架构，将通用能力下沉至公共库，两个独立 App 基于此库构建差异化业务。

```mermaid
graph TD
    A[common-core<br>公共库（Library）] --> B[lenslink-home<br>摄像头端 App]
    A --> C[lenslink-viewer<br>观看端 App]
    
    style A fill:#f9f,stroke:#333,stroke-width:2px
    style B fill:#bbf,stroke:#333,stroke-width:2px
    style C fill:#bbf,stroke:#333,stroke-width:2px
```

| 模块名称 | 类型 | 核心职责 | 输出产物 |
| :--- | :--- | :--- | :--- |
| **`common-core`** | Android Library | 封装网络通信（WebSocket/WebRTC）、通用工具类（日志/存储/文件）、数据模型（Bean），供上下两个 App 共享调用。 | `common-core.aar` |
| **`lenslink-home`** | Android Application | 手机A（摄像头端）。负责音视频采集、本地录像存储、双模网络服务（Wi-Fi Direct + WebRTC）的启动与维持。 | `LensLink Home.apk` |
| **`lenslink-viewer`** | Android Application | 手机B（观看端）。负责提供三档手动连接开关，拉取实时流和历史录像文件，并具备完善的播放控制能力。 | `LensLink Viewer.apk` |

---

## 2. common-core 公共库

这是整个项目的"地基"，所有跨模块复用的代码沉淀于此。包路径基准：`com.hpu.lenslink.common.*`

### 2.1 utils — 通用工具类

| 文件 | 职责 |
|:---|:---|
| `LogUtil.kt` | 统一日志输出，支持分级（DEBUG/INFO/WARN/ERROR），可通过 `isLoggable` 开关在 Release 包中自动剔除日志。 |
| `PrefsUtil.kt` | 基于 SharedPreferences 封装，管理设备唯一 ID（UUID）、分辨率偏好、录像容量上限、信令服务器地址等轻量级数据。 |
| `NetworkUtil.kt` | 网络类型判断（Wi-Fi / 蜂窝 / 无连接）、`isWifiConnected()`、`bindProcessToNetwork()` 双栈网络绑定。 |
| `FileUtil.kt` | 文件大小格式化、录像文件按时间排序、循环删除最旧文件、生成录像文件名、传输速率格式化。 |

### 2.2 models — 数据模型

| 文件 | 包含类型 | 职责 |
|:---|:---|:---|
| `SignalMessage.kt` | `SignalMessage`、`SignalType`、`SignalData` | 标准 WebSocket 信令协议 Bean，支持 OFFER/ANSWER/CANDIDATE/LEAVE/REGISTER/PAIR/PING/PONG 等消息类型。 |
| `DeviceInfo.kt` | `DeviceInfo`、`DeviceRole`、`PairInfo` | 设备信息与配对关系，信令服务器仅记录配对关系，不记录 IP 历史。 |
| `IceCandidateData.kt` | `IceCandidateData`、`RecordFileInfo`、`FileListResponse` | ICE Candidate 数据 + HTTP API 响应体模型。 |

### 2.3 network — WebSocket 信令客户端

| 文件 | 职责 |
|:---|:---|
| `SignalCallback.kt` | 信令回调接口，定义 `onOffer`、`onAnswer`、`onCandidate`、`onLeave`、`onPairRequest`、`onDeviceOnline` 等回调方法。 |
| `SignalClient.kt` | WebSocket 信令客户端封装，支持自动重连（指数退避：1s→2s→4s→...→30s）、心跳保活（Ping/Pong，15 秒间隔）、设备注册、SDP/ICE 消息发送。 |

### 2.4 webrtc — WebRTC 辅助

| 文件 | 职责 |
|:---|:---|
| `IceServerConfig.kt` | 统一 STUN/TURN 服务器配置管理，支持 Builder 模式构建，默认使用 Google 公开 STUN。 |

---

## 3. lenslink-home 摄像头端（服务端）

手机A作为 24 小时资源提供方，同时保持低功耗与稳定性。包路径基准：`com.hpu.lenslink.home.*`

### 3.1 capture — 音视频采集与编码

| 文件 | 职责 |
|:---|:---|
| `CameraCapturer.kt` | 使用 CameraX 获取后置摄像头数据，支持 720P@15fps ~ 1080P@30fps 可调。绑定 LifecycleOwner，提供 Preview 供 UI 显示。 |
| `VideoEncoder.kt` | 使用 MediaCodec 硬编码 H.264（AVC），关键帧间隔 ≤ 2 秒保证不丢帧，支持 VBR 码率模式，独立输出线程。 |
| `AudioCapturer.kt` | 使用 AudioRecord 采集麦克风音频（44.1kHz / 16bit / 单声道），独立采集线程。 |
| `AudioEncoder.kt` | 使用 MediaCodec 硬编码 AAC-LC，64kbps 码率，独立输出线程。 |
| `MediaMuxerManager.kt` | 将 H.264 + AAC 混流为 MP4 文件，等待视频和音频编码器格式就绪后启动 muxer，支持写入视频帧和音频帧。 |

### 3.2 storage — 本地循环存储

| 文件 | 职责 |
|:---|:---|
| `RecordingManager.kt` | 循环录像管理器。实现 50GB 容量上限循环覆盖策略（超出后自动删除最早文件），10 分钟分段录制避免单文件过大，协调采集→编码→混流→存储完整链路。 |

### 3.3 http — 本地 HTTP 文件服务

| 文件 | 职责 |
|:---|:---|
| `HttpFileServer.kt` | 基于 NanoHTTPD 的轻量级 HTTP Server。提供 `GET /api/files`（录像列表 JSON）、`GET /api/video/{filename}`（支持 HTTP Range 头，实现边下边播与拖拽）、`GET /api/status`（设备状态）。 |

### 3.4 network — 双模网络

| 文件 | 职责 |
|:---|:---|
| `WifiDirectManager.kt` | Wi-Fi Direct 群组管理器。开机自动创建群组（GO 模式），广播服务名 `LensLink-Home-{DeviceID}`，监听 P2P 连接状态变化，创建失败自动延迟重试。 |
| `WebRtcManager.kt` | WebRTC 连接管理器。作为被动端监听远程 Offer 请求，接收 SDP Offer 后创建 Answer 回复，交换 ICE Candidate，强制启用 DTLS 加密。提供 `isRelayMode()` 判断是否处于 TURN 中继转发模式。 |
| `NetworkBinder.kt` | 网络双栈绑定管理器。通过 `ConnectivityManager.bindProcessToNetwork()` 区分 Wi-Fi 接口（信令通信）和 Wi-Fi Direct 接口（P2P 直连），注册 NetworkCallback 监听网络变化。 |

### 3.5 power — 功耗与温控

| 文件 | 职责 |
|:---|:---|
| `PowerManager.kt` | 功耗管理器。当无观看端连接且不在录像时，自动暂停编码器进入"待机省电"模式，仅保留 Service 与网络广播。使用 PARTIAL_WAKE_LOCK 保持 CPU 运行。提供 `isIgnoringBatteryOptimizations()` 检查电池优化白名单状态。 |

### 3.6 service — 前台服务

| 文件 | 职责 |
|:---|:---|
| `LensLinkService.kt` | 前台服务编排器，继承 `LifecycleService`。统一管理所有模块的生命周期。启动顺序：SignalClient → WifiDirectManager → WebRtcManager → CameraCapturer → RecordingManager → HttpFileServer → NetworkBinder → PowerManager。停止逆序释放。实现 SignalCallback 处理信令消息。 |

### 3.7 ui — 界面

| 文件 | 职责 |
|:---|:---|
| `MainActivity.kt` | 入口界面。负责申请相机/麦克风权限，引导用户加入电池优化白名单，显示设备信息（ID/名称/IP）、运行状态（服务/网络/录像/观看端），提供启动/停止服务按钮。 |
| `activity_main.xml` | 主界面布局。包含设备信息卡片、运行状态卡片、启停按钮、权限提示区域。 |

---

## 4. lenslink-viewer 观看端（客户端）

手机B是交互核心，重点在于**手动切换逻辑**与**播放体验**。包路径基准：`com.hpu.lenslink.viewer.*`

### 4.1 connection — 三档手动连接开关

| 文件 | 职责 |
|:---|:---|
| `ConnectionMode.kt` | 连接模式枚举。定义三档：`LOCAL`（近程，强制 Wi-Fi Direct）、`REMOTE`（远程，强制 WebRTC）、`SMART`（智能，默认，先 Wi-Fi Direct 超 5 秒降级）。提供 `usesWifiDirect()` 和 `usesWebRtc()` 判断方法。 |
| `ConnectionManager.kt` | 连接调度核心。管理三档模式的互斥切换、状态流转（Idle/Scanning/Connecting/Connected/Disconnected/Failed）。通过回调注入点（`onLocalModeStart`、`onRemoteModeStart` 等）与 Wi-Fi Direct 和 WebRTC 模块解耦。实现 `ConnectionListener` 接口向 UI 层推送状态变化、模式切换、速率更新、设备在线状态。 |
| `SmartConnectionHandler.kt` | 智能模式超时降级计时器。启动后 5 秒内若 Wi-Fi Direct 未成功发现设备，触发降级回调切换至远程模式。使用 `Handler` + `AtomicBoolean` 保证线程安全，支持 `cancel()` 在 Wi-Fi Direct 成功后取消降级。 |

### 4.2 preview — 实时预览解码

| 文件 | 职责 |
|:---|:---|
| `VideoDecoder.kt` | H.264 视频解码器。使用 MediaCodec 硬解码，输出渲染到指定 Surface。独立输出线程从输出缓冲区取帧并渲染。实时码率统计（每秒更新），通过 `onBitrateUpdate` 回调通知 UI。性能目标：近程延迟 < 200ms，远程延迟 < 500ms。 |
| `AudioDecoderPlayer.kt` | AAC 音频解码器与播放器。使用 MediaCodec 硬解码 AAC 为 PCM，通过 AudioTrack 实时播放。44.1kHz / 单声道 / 16bit。独立输出线程处理解码→播放管道。 |

### 4.3 playback — 历史录像回放

| 文件 | 职责 |
|:---|:---|
| `HttpPlaybackManager.kt` | 近程 HTTP 回放管理器。基于 ExoPlayer（Media3），通过 HTTP 协议访问手机A局域网 IP 实现极速拖拽播放。功能：`fetchFileList()` 拉取录像列表（`GET /api/files`）、`playFile()` 播放指定录像（支持 Range 头拖拽跳转）、`updateBaseUrl()` 动态更新 Home 端地址。使用 OkHttp 拉取文件列表 JSON。 |
| `DataChannelPlaybackManager.kt` | 远程 DataChannel 回放管理器。通过 WebRTC DataChannel 分块接收录像文件数据，重组为完整 MP4 后播放。功能：`startTransfer()` 初始化传输、`onChunkReceived()` 接收分块数据写入临时文件、传输进度回调、传输完成后校验文件大小。低带宽检测：3 秒后若速率 < 100KB/s 触发 `onLowBandwidth` 回调提示用户"当前为远程低带宽模式"。 |

### 4.4 network — 双模网络

| 文件 | 职责 |
|:---|:---|
| `WifiDirectScanner.kt` | Wi-Fi Direct 设备扫描器。初始化 WifiP2pManager 和 Channel，注册广播接收器监听 PEERS_CHANGED 事件。`startScan()` 发起 `discoverPeers`，扫描结果中筛选设备名包含 "LensLink-Home" 的摄像头端。`connectToDevice()` 向目标设备发起 P2P 连接。使用 `WifiP2pConfig`（非 API 33+ 的 `Config` 类）保证 minSdk 26 兼容。 |
| `WebRtcClient.kt` | WebRTC 客户端（主动端）。作为 WebRTC 连接的主动方：连接信令服务器注册为 VIEWER 角色、接收 Home 端的配对响应后发起 SDP Offer、处理 Answer 和 ICE Candidate。实现 `SignalCallback` 接口处理信令消息。`signalClient` 使用 `lateinit` 后置注入，避免与 `SignalClient` 的循环依赖。`closeConnection()` 关闭 PeerConnection 并释放 UDP 端口（网络切换容错关键步骤）。`requestFileViaDataChannel()` 通过 DataChannel 请求录像文件传输。 |
| `NetworkSwitchHandler.kt` | 网络切换容错处理器。处理远程→近程切换的容错流程：①立即断开 WebRTC 连接（`closeConnection()`）→ ②等待 500ms 确保 UDP 端口释放 → ③启动 Wi-Fi Direct 扫描。避免 Socket 占用导致 Wi-Fi Direct 扫描失败。近程→远程切换则直接停止 Wi-Fi Direct 并启动 WebRTC。 |

### 4.5 viewmodel — 状态管理

| 文件 | 职责 |
|:---|:---|
| `MainViewModel.kt` | 状态管理中枢，继承 `AndroidViewModel`。协调 `ConnectionManager`、`WifiDirectScanner`、`WebRtcClient`、`NetworkSwitchHandler` 四大模块。初始化顺序：WebRtcClient → SignalClient（注入 WebRtcClient 的信令回调）→ 后置注入 signalClient → WifiDirectScanner → NetworkSwitchHandler。通过 LiveData 暴露 UI 状态：`connectionMode`（当前模式）、`connectionState`（连接状态）、`deviceOnline`（在线状态）、`speedKbps`（传输速率）、`isRelayMode`（中继模式）、`toast`（提示消息）。`switchMode()` 处理模式切换逻辑，包括网络切换容错触发。 |

### 4.6 service — 前台扫描保活

| 文件 | 职责 |
|:---|:---|
| `ViewerScanService.kt` | 前台服务，在近程模式下维持 Wi-Fi Direct 扫描保活。防止系统在后台杀掉扫描进程。仅在近程模式（或智能模式尝试 Wi-Fi Direct 阶段）运行，切换到远程模式后可停止。继承 `Service`，使用 `FOREGROUND_SERVICE_TYPE_LOCATION`（Android 14+）。 |

### 4.7 ui — 界面

| 文件 | 职责 |
|:---|:---|
| `MainActivity.kt` | 入口界面。负责申请位置权限（Wi-Fi Direct 扫描必需）和通知权限。展示三档连接开关（近程/智能/远程，使用 `MaterialButton` 互斥选中）、顶部状态栏（连接模式/设备状态/传输速率）、视频预览区域（`SurfaceView` 供 `VideoDecoder` 渲染）、底部操作区（录像列表/历史回放入口）。通过 LiveData `observe` 观察 ViewModel 状态变化。中继模式/低带宽提示通过 `tvRelayHint` 显示。 |
| `activity_main.xml` | 主界面布局。包含状态栏卡片（三列：模式/设备状态/速率）、三档开关卡片（近程/智能/远程 MaterialButton）、中继提示 TextView（默认隐藏）、SurfaceView 预览区域、底部操作按钮区。 |

---

## 5. 构建配置

### 5.1 版本目录（gradle/libs.versions.toml）

| 依赖类别 | 库 | 版本 |
|:---|:---|:---|
| AGP | com.android.application / com.android.library | 9.1.0（内置 Kotlin 编译器） |
| AndroidX 基础 | core-ktx / appcompat / material / activity / constraintlayout | 1.10.1 / 1.6.1 / 1.10.0 / 1.8.0 / 2.1.4 |
| 网络通信 | OkHttp（含 WebSocket） | 4.12.0 |
| JSON | Gson | 2.10.1 |
| 协程 | kotlinx-coroutines-core / -android | 1.7.3 |
| CameraX | camera-core / -camera2 / -lifecycle / -view | 1.3.4 |
| HTTP Server | NanoHTTPD | 2.3.1 |
| WebRTC | io.getstream:stream-webrtc-android | 1.3.9 |
| Lifecycle | lifecycle-runtime-ktx / -viewmodel-ktx / -service | 2.7.0 |
| Media3 (ExoPlayer) | media3-exoplayer / media3-ui / media3-common | 1.3.1 |
| 图片加载 | Glide | 4.16.0 |

### 5.2 各模块 SDK 配置

| 配置项 | common-core | lenslink-home | lenslink-viewer |
|:---|:---|:---|:---|
| namespace | com.hpu.lenslink.common | com.hpu.lenslink.home | com.hpu.lenslink.viewer |
| minSdk | 24 | 26 | 26 |
| targetSdk | 36 | 36 | 36 |
| Java | 11 | 11 | 11 |

> 注意：AGP 9.1.0 内置 Kotlin 编译器，不需要单独应用 `org.jetbrains.kotlin.android` 插件或配置 `kotlinOptions`。Kotlin 源文件由 AGP 自动编译，JVM 目标通过 `compileOptions` 配置。

### 5.3 各模块依赖声明

| 依赖 | common-core | lenslink-home | lenslink-viewer |
|:---|:---|:---|:---|
| project(:common-core) | — | ✅ | ✅ |
| OkHttp | ✅ | ✅ | ✅ |
| Gson | ✅ | ✅ | ✅ |
| Coroutines | ✅ | ✅ | ✅ |
| CameraX | — | ✅ | — |
| NanoHTTPD | — | ✅ | — |
| WebRTC | — | ✅ | ✅ |
| Lifecycle | — | ✅ (runtime/viewmodel/service) | ✅ (runtime/viewmodel) |
| Media3 | — | — | ✅ |
| Glide | — | ✅ | ✅ |

### 5.4 AndroidManifest 权限声明

#### lenslink-home

| 权限 | 用途 |
|:---|:---|
| INTERNET / ACCESS_NETWORK_STATE / ACCESS_WIFI_STATE / CHANGE_WIFI_STATE | 网络通信与状态查询 |
| CHANGE_NETWORK_STATE | Wi-Fi Direct 网络切换 |
| CAMERA / RECORD_AUDIO | 音视频采集 |
| FOREGROUND_SERVICE / FOREGROUND_SERVICE_CAMERA / FOREGROUND_SERVICE_MICROPHONE | 前台服务保活 |
| POST_NOTIFICATIONS | Android 13+ 通知权限 |
| WRITE_EXTERNAL_STORAGE (maxSdk 28) | Android 10 及以下存储 |
| READ_EXTERNAL_STORAGE (maxSdk 32) | 读取录像文件 |
| WAKE_LOCK | 保持 CPU 运行 |

#### lenslink-viewer

| 权限 | 用途 |
|:---|:---|
| INTERNET / ACCESS_NETWORK_STATE / ACCESS_WIFI_STATE / CHANGE_WIFI_STATE / CHANGE_NETWORK_STATE | 网络通信与 Wi-Fi Direct |
| ACCESS_FINE_LOCATION / ACCESS_COARSE_LOCATION | Wi-Fi Direct 扫描（Android 12+ 必需） |
| FOREGROUND_SERVICE | 前台扫描保活 |
| POST_NOTIFICATIONS | Android 13+ 通知权限 |
| READ_EXTERNAL_STORAGE (maxSdk 32) | 读取录像文件 |
| usesCleartextTraffic="true" | HTTP 明文传输（局域网访问 Home 端文件服务） |

---

## 6. 文件目录结构

```
LensLink/
├── build.gradle.kts                          # 根构建文件
├── settings.gradle.kts                      # 模块声明
├── gradle/
│   └── libs.versions.toml                    # 版本目录
├── PROJECT_STRUCTURE.md                      # 本文档
├── common-core/
│   ├── build.gradle.kts
│   └── src/main/java/com/hpu/lenslink/common/
│       ├── utils/
│       │   ├── LogUtil.kt
│       │   ├── PrefsUtil.kt
│       │   ├── NetworkUtil.kt
│       │   └── FileUtil.kt
│       ├── models/
│       │   ├── SignalMessage.kt
│       │   ├── DeviceInfo.kt
│       │   └── IceCandidateData.kt
│       ├── network/
│       │   ├── SignalCallback.kt
│       │   └── SignalClient.kt
│       └── webrtc/
│           └── IceServerConfig.kt
├── lenslink-home/
│   ├── build.gradle.kts
│   ├── src/main/
│   │   ├── AndroidManifest.xml
│   │   ├── java/com/hpu/lenslink/home/
│   │   │   ├── MainActivity.kt
│   │   │   ├── capture/
│   │   │   │   ├── CameraCapturer.kt
│   │   │   │   ├── VideoEncoder.kt
│   │   │   │   ├── AudioCapturer.kt
│   │   │   │   ├── AudioEncoder.kt
│   │   │   │   └── MediaMuxerManager.kt
│   │   │   ├── storage/
│   │   │   │   └── RecordingManager.kt
│   │   │   ├── http/
│   │   │   │   └── HttpFileServer.kt
│   │   │   ├── network/
│   │   │   │   ├── WifiDirectManager.kt
│   │   │   │   ├── WebRtcManager.kt
│   │   │   │   └── NetworkBinder.kt
│   │   │   ├── power/
│   │   │   │   └── PowerManager.kt
│   │   │   └── service/
│   │   │       └── LensLinkService.kt
│   │   └── res/layout/
│   │       └── activity_main.xml
│   └── proguard-rules.pro
├── lenslink-viewer/
│   ├── build.gradle.kts
│   ├── src/main/
│   │   ├── AndroidManifest.xml
│   │   ├── java/com/hpu/lenslink/viewer/
│   │   │   ├── MainActivity.kt
│   │   │   ├── connection/
│   │   │   │   ├── ConnectionMode.kt
│   │   │   │   ├── ConnectionManager.kt
│   │   │   │   └── SmartConnectionHandler.kt
│   │   │   ├── preview/
│   │   │   │   ├── VideoDecoder.kt
│   │   │   │   └── AudioDecoderPlayer.kt
│   │   │   ├── playback/
│   │   │   │   ├── HttpPlaybackManager.kt
│   │   │   │   └── DataChannelPlaybackManager.kt
│   │   │   ├── network/
│   │   │   │   ├── WifiDirectScanner.kt
│   │   │   │   ├── WebRtcClient.kt
│   │   │   │   └── NetworkSwitchHandler.kt
│   │   │   ├── viewmodel/
│   │   │   │   └── MainViewModel.kt
│   │   │   └── service/
│   │   │       └── ViewerScanService.kt
│   │   └── res/layout/
│   │       └── activity_main.xml
│   └── proguard-rules.pro
└── readme.md
```

---

## 7. 模块依赖关系

### 7.1 编译期依赖

```
lenslink-home ──depends on──> common-core
lenslink-viewer ──depends on──> common-core
```

### 7.2 Home 端运行时模块编排（LensLinkService 内）

```
                    ┌─────────────────────────────────────────────┐
                    │              LensLinkService                │
                    │         (前台服务 / 生命周期编排)            │
                    └──────┬──────┬──────┬──────┬──────┬──────────┘
                           │      │      │      │      │
                     ┌─────▼──┐ ┌─▼────┐ │ ┌────▼───┐ │
                     │SignalCli│ │WifiDi│ │ │WebRtcMn│ │
                     │  ent.kt │ │ rectM│ │ │  .kt   │ │
                     │  (信令) │ │ anager│ │ │(WebRTC)│ │
                     └─────────┘ └──────┘ │ └────────┘ │
                                         │            │
                    ┌────────────────────▼──┐ ┌───────▼────────┐
                    │   CameraCapturer.kt    │ │ HttpFileServer │
                    │   (摄像头采集)          │ │  (HTTP 文件服务)│
                    └───────────────────────┘ └────────────────┘
                                         │            │
                    ┌────────────────────▼──┐ ┌───────▼────────┐
                    │   RecordingManager.kt  │ │ NetworkBinder  │
                    │   (循环录像存储)        │ │  (双栈网络绑定) │
                    └───────────────────────┘ └────────────────┘
                                         │
                    ┌────────────────────▼──┐
                    │    PowerManager.kt     │
                    │    (功耗与温控)         │
                    └───────────────────────┘
```

### 7.3 Viewer 端运行时模块编排（MainViewModel 内）

```
              ┌──────────────────────────────────────────────┐
              │              MainViewModel                   │
              │           (状态管理 / 模块协调)               │
              └──────┬──────────┬──────────┬─────────────────┘
                     │          │          │
               ┌─────▼──────┐ ┌─▼────────┐ │
               │ConnectionM │ │WifiDirect│ │
               │ anager.kt   │ │Scanner.kt│ │
               │(三档开关)    │ │(P2P扫描)  │ │
               └──────┬──────┘ └──────────┘ │
                      │                     │
               ┌──────▼──────┐ ┌────────────▼──────┐
               │SmartConnect │ │   WebRtcClient.kt  │
               │ Handler.kt  │ │ (WebRTC 主动端)    │
               │(5s超时降级)  │ └─────────┬─────────┘
               └─────────────┘           │
                               ┌─────────▼─────────┐
                               │NetworkSwitchHandler│
                               │   (切换容错)        │
                               └─────────────────────┘
                                        │
                     ┌────────────────────┴────────────────────┐
                     │                                         │
               ┌─────▼──────────┐                    ┌─────────▼──────────┐
               │HttpPlaybackMgr │                    │DataChannelPlayback │
               │ (近程HTTP回放)  │                    │ Manager.kt         │
               └────────────────┘                    │ (远程回放)         │
                                                     └────────────────────┘
```

### 7.4 信令消息流

```
Viewer 端                    信令服务器                    Home 端
   │                            │                           │
   │──── REGISTER (上线) ──────►│◄──── REGISTER (上线) ─────│
   │                            │                           │
   │──── PAIR_REQUEST ─────────►│──── PAIR_REQUEST ────────►│
   │                            │◄──── PAIR_RESPONSE ───────│
   │◄── PAIR_RESPONSE ──────────│                           │
   │                            │                           │
   │──── OFFER (SDP) ──────────►│──── OFFER (SDP) ─────────►│
   │                            │◄──── ANSWER (SDP) ────────│
   │◄── ANSWER (SDP) ───────────│                           │
   │                            │                           │
   │──── CANDIDATE (ICE) ──────►│──── CANDIDATE (ICE) ─────►│
   │                            │◄──── CANDIDATE (ICE) ─────│
   │◄── CANDIDATE (ICE) ────────│                           │
   │                            │                           │
   │──── LEAVE (离开) ─────────►│──── LEAVE (离开) ───────►│
```

---

## 8. 关键设计决策

### 8.1 通用

1. **AGP 9.1.0 内置 Kotlin**：项目使用 AGP 9.1.0，内置 Kotlin 编译器，不需要单独应用 `org.jetbrains.kotlin.android` 插件或配置 `kotlinOptions`。Kotlin 源文件由 AGP 自动编译。

2. **compileSdk 语法**：AGP 9.x 使用 `compileSdk { version = release(36) { minorApiLevel = 1 } }` 语法，不是标准的 `compileSdk = 36`。

3. **信令重连机制**：`SignalClient` 使用指数退避策略（1s → 2s → 4s → 8s → 16s → 30s），主动断开不触发重连。

### 8.2 Home 端

4. **LensLinkService 继承 LifecycleService**：CameraX 的 `bindToLifecycle()` 需要 LifecycleOwner，普通 Service 不满足，改用 `LifecycleService`（来自 `androidx.lifecycle:lifecycle-service`）。

5. **PowerManager 使用全限定类名**：自定义 `PowerManager` 与 `android.os.PowerManager` 同名，内部引用系统类时使用 `android.os.PowerManager` 全限定名避免冲突。

6. **循环存储策略**：`RecordingManager` 每 10 分钟分段录制，每段完成后检查总容量，超 50GB 时删除最旧文件。文件名格式 `yyyyMMdd_HHmmss.mp4` 便于时间排序。

7. **HTTP Range 支持**：`HttpFileServer` 通过 `RandomAccessFile` 跳转到指定字节位置，支持 `Range: bytes=START-END` 请求头，实现视频边下边播与拖拽跳转。

8. **双模网络并行**：Wi-Fi Direct 和 WebRTC 通过前台 Service 同时常驻运行，`NetworkBinder` 负责区分 Wi-Fi 接口（信令通信）和 Wi-Fi Direct 接口（P2P 直连）流量。

### 8.3 Viewer 端

9. **三档模式互斥设计**：`ConnectionManager` 在 `switchMode()` 中先断开当前连接再启动新模式，确保模式互斥。通过回调注入点（`onLocalModeStart`、`onRemoteModeStart` 等）与 Wi-Fi Direct 和 WebRTC 模块解耦，不直接持有引用。

10. **智能模式超时降级**：`SmartConnectionHandler` 使用 `Handler` + `AtomicBoolean` 实现 5 秒超时计时器。Wi-Fi Direct 成功时调用 `cancel()` 取消降级，超时则自动切换到 WebRTC 远程模式。

11. **网络切换容错**：`NetworkSwitchHandler` 处理远程→近程切换时，先调用 `closeConnection()` 断开 WebRTC，再等待 500ms 确保 UDP 端口释放，最后才启动 Wi-Fi Direct 扫描。避免 Socket 占用导致扫描失败。

12. **WebRtcClient 后置注入 signalClient**：为打破 `SignalClient`（需要 WebRtcClient 的回调）和 `WebRtcClient`（需要 SignalClient 发消息）的循环依赖，`WebRtcClient` 的 `signalClient` 使用 `lateinit var` 后置注入。

13. **近程/远程回放差异**：近程模式使用 ExoPlayer（Media3）通过 HTTP + Range 头实现极速拖拽播放；远程模式通过 WebRTC DataChannel 分块接收文件数据，重组为 MP4 后播放，带宽不足时提示"远程低带宽模式"。

14. **WifiP2pConfig 兼容性**：使用 `WifiP2pConfig`（API 1+）而非 `WifiP2pManager.Config`（API 33+），保证 minSdk 26 兼容。

15. **ViewModel 创建方式**：使用 `ViewModelProvider(this)[MainViewModel::class.java]` 替代 `by viewModels()` 委托，避免依赖 `activity-ktx` 扩展函数在 AGP 9.x 下的解析问题。

---

## 9. 待完成事项（TODO）

| 模块 | 待办 | 优先级 |
|:---|:---|:---|
| `WebRtcManager` (Home) | 接入 WebRTC SDK，实现 PeerConnectionFactory、VideoTrack、SDP 交换 | P0 |
| `WebRtcClient` (Viewer) | 接入 WebRTC SDK，实现 PeerConnectionFactory、主动发起 Offer、DataChannel 文件传输 | P0 |
| `CameraCapturer` (Home) | 接入 Surface 作为 MediaCodec 输入，替代当前 ImageAnalysis 方式 | P0 |
| `WebRtcManager` (Home) | 实现 DataChannel 接收端，配合 Viewer 的远程回放 | P1 |
| `MainActivity` (Viewer) | 实现录像列表对话框和回放播放器界面 | P1 |
| `LensLink-Signal` | 构建独立信令服务端（Node.js/Go，WebSocket 转发 + 设备配对） | P1 |
