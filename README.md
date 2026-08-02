---

# 项目需求文档：LensLink 纯P2P双模监控系统

**版本**：V2.0（适配多模块架构）    
**日期**：2026-08-02   
**包名基准**：`com.hpu.lenslink.*`

---

## 1. 项目架构总览

本项目采用 **Android 多模块（Multi-Module）** 架构，将通用能力下沉至公共库，两个独立 App 基于此库构建差异化业务。

### 1.1 模块依赖关系图

```mermaid
graph TD
    A[common-core<br>公共库（Library）] --> B[lenslink-home<br>摄像头端 App]
    A --> C[lenslink-viewer<br>观看端 App]
    
    style A fill:#f9f,stroke:#333,stroke-width:2px
    style B fill:#bbf,stroke:#333,stroke-width:2px
    style C fill:#bbf,stroke:#333,stroke-width:2px
```

### 1.2 各模块职责定义

| 模块名称 | 类型 | 核心职责 | 输出产物 |
| :--- | :--- | :--- | :--- |
| **`common-core`** | Android Library | 封装**网络通信（WebSocket/WebRTC）、通用工具类（日志/存储/文件）、数据模型（Bean）**，供上下两个 App 共享调用。 | `common-core.aar` |
| **`lenslink-home`** | Android Application | **手机A（摄像头端）**。负责音视频采集、本地录像存储、双模网络服务（Wi-Fi Direct + WebRTC）的启动与维持。 | `LensLink Home.apk` |
| **`lenslink-viewer`** | Android Application | **手机B（观看端）**。负责提供**三档手动连接开关**，拉取实时流和历史录像文件，并具备完善的播放控制能力。 | `LensLink Viewer.apk` |

> **外部服务（独立工程）**：`LensLink-Signal`（Node.js/Go 服务），仅提供 WebSocket 信令交换及可选 TURN 穿透保底，**严禁存储任何视频数据**。

---

## 2. 公共库（`common-core`）详细需求

这是整个项目的“地基”，所有跨模块复用的代码必须沉淀于此。

| 功能包路径 | 包含内容 | 详细说明 |
| :--- | :--- | :--- |
| **`com.hpu.lenslink.common.network`** | WebSocket 信令客户端 | 封装 WebSocket 连接、重连机制、心跳保活（Ping/Pong）。提供统一的信令消息发送与回调接口（如 `onOffer`、`onAnswer`、`onCandidate`）。 |
| | 数据模型（Model） | 定义标准信令协议 Bean（如 `SignalMessage`、`DeviceInfo`、`IceCandidate`），供 Home 和 Viewer 两端解析。 |
| **`com.hpu.lenslink.common.utils`** | 日志工具（LogUtil） | 统一日志输出，支持分级（DEBUG/INFO/ERROR），并可通过配置开关在 Release 包中自动剔除日志。 |
| | 本地存储（PrefsUtil） | 基于 `SharedPreferences` 封装，用于存储设备唯一 ID（UUID）、用户配置（如分辨率偏好）等轻量级数据。 |
| | 网络判断（NetworkUtil） | 判断当前网络类型（Wi-Fi / 蜂窝 / 无连接），并提供一个关键方法：**`isWifiConnected()`**。 |
| | 文件工具（FileUtil） | 提供文件大小格式化、录像文件按时间排序、循环删除最旧文件等通用文件操作。 |
| **`com.hpu.lenslink.common.webrtc`** | WebRTC 辅助类（可选） | 封装 SDP 交换的创建/解析逻辑，统一 ICE 服务器的配置管理（如 STUN/TURN 地址读取）。 |

---

## 3. `lenslink-home`（摄像头端）详细需求

手机A需作为 24 小时资源提供方，同时保持低功耗与稳定性。

| 功能模块 | 需求描述 | 优先级 |
| :--- | :--- | :--- |
| **音视频采集与编码** | 使用 CameraX 获取后置摄像头数据；使用 MediaCodec 硬编码为 H.264 格式；同时采集麦克风音频（AAC）。支持 720P@15fps ～ 1080P@30fps 可调。 | P0 |
| **本地循环存储** | 录像文件以 MP4 格式存储于手机内部存储。需实现**循环覆盖策略**（例如：设定总容量上限为 50GB，超出后自动删除最早的文件）。 | P0 |
| **本地 HTTP 文件服务** | 内置轻量级 HTTP Server（如 NanoHTTPD），提供以下 API：<br>1. `GET /api/files`：返回录像文件列表（JSON）。<br>2. `GET /api/video/{filename}`：支持 **HTTP Range** 头，实现边下边播与拖拽。 | P0 |
| **双模网络并行** | **Wi-Fi Direct**：开机自动创建群组（GO），广播服务名（如 `LensLink-Home-{DeviceID}`）。<br>**WebRTC**：同时连接信令服务器，监听远程 Offer 请求。<br>**要求**：两者必须同时常驻运行（利用前台 Service 保活）。 | P0 |
| **网络双栈绑定** | 当手机A连接着家庭路由器 WiFi 时，需正确处理**双网络接口**：WiFi 接口用于访问互联网（信令通信），Wi-Fi Direct 接口用于与手机B直连。需调用 `ConnectivityManager.bindProcessToNetwork()` 进行区分。 | P1 |
| **功耗与温控** | 当检测到无任何观看端连接，且不在录像状态下，自动暂停编码器，进入“待机省电”模式，仅保留 Service 与网络广播。 | P1 |

---

## 4. `lenslink-viewer`（观看端）详细需求

手机B是交互核心，重点在于**手动切换逻辑**与**播放体验**。

| 功能模块 | 需求描述 | 优先级 |
| :--- | :--- | :--- |
| **三档手动连接开关** | UI 层提供三个互斥按钮/滑块：<br>1. **近程模式**：强制扫描 Wi-Fi Direct，禁用 WebRTC。<br>2. **远程模式**：强制发起 WebRTC 信令，禁用 Wi-Fi Direct 扫描。<br>3. **智能模式（默认）**：先尝试 Wi-Fi Direct，超时 5 秒后自动降级至远程。 | P0 |
| **实时预览** | 根据当前模式解码并渲染 H.264 视频流。要求：<br>- 近程延迟 < 200ms<br>- 远程延迟 < 500ms（公网理想环境）。需显示实时码率。 | P0 |
| **历史录像回放（核心差异点）** | **近程模式**：直接通过 HTTP 协议访问手机A的局域网 IP，实现**极速拖拽播放**。<br>**远程模式**：通过 **WebRTC DataChannel** 分块传输录像文件数据，手机B接收后重组成 MP4 播放。若带宽不足，需提示“当前为远程低带宽模式”。 | P0 |
| **网络切换容错** | 当用户从“远程”拨到“近程”时，必须**立即断开** WebRTC 连接并释放 UDP 端口，再调用 `WifiP2pManager` 扫描，避免 Socket 占用导致扫描失败。 | P1 |
| **界面状态反馈** | 主页顶部常驻状态栏，显示：<br>- 当前连接模式（近程/远程）<br>- 手机A在线状态（在线/离线）<br>- 实时传输速率（KB/s） | P2 |

---

## 5. 信令服务端（外部工程 `LensLink-Signal`）需求

独立运行的纯后端服务，视频数据“0”存储。

| 功能模块 | 需求描述 | 优先级 |
| :--- | :--- | :--- |
| **WebSocket 信令交换** | 建立 WebSocket 服务，只负责转发 **SDP（Offer/Answer）** 和 **ICE Candidate** 文本数据。不解析内容，只做“邮差”。 | P0 |
| **设备绑定与鉴权** | 实现简单鉴权逻辑：手机A首次启动生成 UUID，手机B输入该 UUID 进行配对。服务端仅记录配对关系，不记录 IP 历史。 | P0 |
| **TURN 服务器（可选）** | 部署 Coturn 服务，仅当 P2P 打洞失败（如对称型 NAT）时启用。必须配置最大转发带宽（如 2Mbps），防止恶意流量攻击。 | P1 |
| **在线状态查询** | 提供简单的 HTTP 接口，供手机B在连接前查询手机A是否在线，以便给出“设备离线”的友好提示。 | P2 |

---

## 6. 关键协议定义

### 6.1 信令 WebSocket 消息体（JSON）
```json
{
  "type": "offer|answer|candidate|leave",
  "from": "device_uuid_of_sender",
  "to": "device_uuid_of_receiver",
  "data": { 
    "sdp": "...", 
    "candidate": "...", 
    "sdpMLineIndex": 0 
  }
}
```

### 6.2 本地 HTTP API（手机A 提供）
- `GET /api/files` 响应示例：
```json
{
  "code": 0,
  "data": [
    { "name": "20260802_140000.mp4", "size": 10485760, "time": "2026-08-02 14:00:00" }
  ]
}
```
- `GET /api/video/{filename}`：支持 `Range: bytes=0-` 头。

---

## 7. 非功能性需求

1.  **兼容性**：最低支持 Android 8.0 (API 26)，需适配国内主流 ROM（华为/小米/OV）的后台省电机制，首次启动时引导用户加入“允许后台活动”白名单。
2.  **安全性**：
    -   Wi-Fi Direct 强制使用 WPA2 加密（Android 原生机制）。
    -   WebRTC 强制启用 DTLS 加密，防止公网抓包泄露画面。
3.  **性能指标**：
    -   手机A连续运行 72 小时无内存泄漏（需借助 LeakCanary 检测）。
    -   手机A本地录像不丢帧（关键帧间隔 ≤ 2s）。

---

## 8. 开发约束与风险清单

-   **Wi-Fi Direct 断网风险**：当手机B切至近程模式并连接手机A热点时，手机B将暂时无法上网。解决方案：App 需在近程模式下尝试绑定蜂窝网络（`bindProcessToNetwork`）来维持信令心跳，或提示用户保持 4G/5G 开启。
-   **TURN 流量成本**：远程模式下，如果双方 NAT 过严，P2P 将完全依赖 TURN 服务器转发，这会消耗服务器带宽。需在 UI 上提示当前是否处于“中继转发模式”。

---
