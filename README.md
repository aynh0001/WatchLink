# WatchLink · WearOS 手表助手

一款运行在 **Android 手机**上的三星 Galaxy Watch（Wear OS）无线调试助手。手机直接与手表建立 ADB over Wi-Fi 连接，**不需要电脑中转**，即可查看手表状态、管理应用、执行 shell 命令。

> 目标机型：一加 13 / ColorOS 17（Android 17，API 37），兼容 Android 8.0（API 26）及以上。

## 下载

已编译的 APK 见 [Releases](https://github.com/aynh0001/WatchLink/releases/latest)：`WatchLink-1.0.5.apk`（同一签名证书，可覆盖安装旧版本）。

## 功能

| 模块 | 能力 |
|---|---|
| 无线配对 | 自实现 mDNS（UDP 5353）扫描 `_adb-tls-pairing` / `_adb-tls-connect`，可绑定热点网卡；首次输入 6 位配对码完成 SPAKE2 配对 |
| 连接管理 | **配对一次后免配对码**：先用记住的端口直连，端口变了自动靠 mDNS 找回新端口；10s 心跳探活；**启动时不联网**，点「连接手表」才访问局域网 |
| 设备面板 | 型号、系统版本、电量、存储占用、屏幕分辨率与密度、音量 |
| 应用库 | 列出手表已安装应用（含系统应用开关）、卸载、强制停止、清理缓存 |
| 应用安装 | 从手机文件选择器选 APK，校验 minSdk 后推送到手表安装，支持覆盖安装与降级提示 |
| 终端 | 内置 adb shell 终端，支持历史命令上下翻、危险命令拦截、60s 看门狗与手动中止 |
| 后台保活 | `dataSync` 前台服务 + 常驻通知，切到后台不断连 |

## 技术要点

- **协议层不重复造轮子**：接入 [`kadb`](https://github.com/flyfishxu/Kadb)（TLS + SPAKE2 配对、shell v2、sync、install），在其上做会话管理与 UI。
- **自己实现 DNS-SD**：系统 `NsdManager` 只能绑默认网络，手机开热点时完全收不到报文。改为自收发 UDP 5353、自行解析 PTR/SRV/A/AAAA，显式绑定每张网卡（wlan0、ap0），并支持运行中新增网卡补 join；系统 NsdManager 作为第二通道并行兜底。
- **ADB 主机私钥加密落盘**：使用 Android Keystore 的 AES-256-GCM 加密存储，重启手机后无需重新配对。
- **终端流式输出**：走 shell v2 原始字节流，边读边回调；对端不支持 v2 时降级为一次性 `shell()`。输出按字节累积后统一 UTF-8 解码，避免中文被协议分包切断产生乱码；带 60s 看门狗、32K 字符上限、手动 `abortShell()` 三重刹车。
- **危险命令拦截**：`rm -rf /`、`dd of=/dev/block`、`mkfs`、`pm uninstall` 系统包等规则前置校验，纯函数实现并配单元测试。
- **Compose + Material 3**：单 Activity，5 个底部标签，状态集中在 `WatchViewModel`。

## 构建

环境要求：

- JDK 17
- Android SDK Platform 37（`compileSdk = 37` / `targetSdk = 37`）
- Gradle 由 wrapper 提供（9.5.0），无需手动安装

```bash
# 1. 配置 SDK 路径
echo "sdk.dir=/your/android-sdk" > local.properties

# 2. 配置签名（可选，缺失时 release 自动回退 debug 签名）
cp keystore.properties.example keystore.properties
# 编辑 keystore.properties，指向你自己的 .jks

# 3. 构建
./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk

# 单元测试
./gradlew :app:testDebugUnitTest
```

## 使用流程

1. 手表：设置 → 关于手表 → 连点「版本号」7 次开启开发者选项。
2. 手表：开发者选项 → 打开「ADB 调试」「无线调试」，确保手表与手机在**同一 Wi-Fi**。
3. 手表：无线调试 → 使用配对码配对 → 记下 IP、端口和 6 位配对码。
4. 手机：打开 WatchLink → 连接页 → 扫描到设备后输入配对码 → 配对。
5. 配对成功后自动连接，连接页会显示设备卡片；随后可在「应用」「终端」等标签操作。

详细说明见 [docs/使用说明.md](docs/使用说明.md)。

## 项目结构

```
app/src/main/java/com/wearlink/assistant/
├── MainActivity.kt              入口 Activity
├── WatchApp.kt                  Application，初始化通知渠道
├── WatchViewModel.kt            全局状态机：连接/心跳/安装/终端
├── core/
│   ├── AdbRepository.kt         ADB 会话封装（连接、shell、安装、设备信息）
│   ├── AdbSessionService.kt     前台服务，保活与超时处理
│   ├── DnsSd.kt                 mDNS 报文编解码（PTR/SRV/A/AAAA、名称压缩）
│   ├── MdnsScanner.kt           UDP 5353 扫描器，按网卡绑定，支持热点
│   ├── EncryptedKeyStore.kt     Keystore AES-GCM 加密的私钥存储
│   └── MdnsDiscovery.kt         双通道发现（自实现 + NsdManager），合并去重
├── data/
│   ├── CommandGuard.kt          危险命令规则（纯函数，可单测）
│   ├── ShellInput.kt            命令行编辑（历史、光标、补全）
│   ├── Terminal.kt              终端会话数据模型
│   ├── Models.kt / Prefs.kt     数据模型与偏好存储
│   └── AppLabels.kt / WatchNames.kt
└── ui/                          Compose 界面（连接/手表/应用库/应用/终端）
```

## 已知限制

- 本项目在无真机环境下开发，**配对、连接、安装、终端均未在真实手表上验证**，首次使用请从只读命令开始试（如 `getprop ro.product.model`、`dumpsys battery`）。
- 依赖 `kadb` 的 shell v2 实现，部分 Wear OS 版本可能不支持 v2 特性，会自动降级但输出为一次性返回。
- 同一时间只支持连接一台手表。
- 部分系统应用卸载/停止会因权限不足失败，属预期行为。
- Android 16+ 必须授予「本地网络」权限（`ACCESS_LOCAL_NETWORK`）；热点场景下若有 ROM 拦截 ap0 组播，需手动填写 IP + 端口。

## 免责声明

本项目仅供个人学习与设备调试使用。请勿用于未经授权的设备。卸载系统应用、修改系统设置可能导致手表异常，操作前请自行评估风险。

## 许可

未指定开源许可证，版权归作者所有。如需引用或分发请联系作者。
