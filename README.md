# WatchLink · WearOS 手表助手

运行在 **Android 手机**上的三星 Galaxy Watch（Wear OS）无线 ADB 调试助手：手机直连手表，**不需要电脑中转**，即可查看设备状态、管理应用、执行 shell 命令。

> 目标机型：一加 13 / ColorOS 17（Android 17，API 37），兼容 Android 8.0+。

## 下载

[Releases](https://github.com/aynh0001/WatchLink/releases/latest) 提供 `WatchLink-1.0.5.apk`（同签名可覆盖安装）。

## 功能

| 模块 | 能力 |
|---|---|
| 无线配对 | 自实现 mDNS（UDP 5353）扫描 `_adb-tls-pairing` / `_adb-tls-connect`，可绑定热点网卡；首次输入 6 位配对码完成 SPAKE2 配对 |
| 连接管理 | 配对一次后免配对码，端口变化自动找回；10s 心跳；启动不联网，点「连接手表」才访问局域网 |
| 设备面板 | 型号、系统版本、电量、存储、分辨率与密度、音量 |
| 应用库 | 列出已安装应用（含系统应用开关）、卸载、强制停止、清理缓存 |
| 应用安装 | 从手机选 APK，校验 minSdk 后推送安装，支持覆盖与降级提示 |
| 终端 | 内置 adb shell，历史命令上下翻、危险命令拦截、60s 看门狗与手动中止 |
| 后台保活 | `dataSync` 前台服务 + 常驻通知 |

## 技术要点

- 协议层接入 [`kadb`](https://github.com/flyfishxu/Kadb)（TLS + SPAKE2、shell v2、sync、install），上层做会话管理与 UI。
- 自实现 DNS-SD：系统 `NsdManager` 只能绑默认网络，开热点时收不到报文；改为自收发 UDP 5353、解析 PTR/SRV/A/AAAA 并显式绑定各网卡，系统 `NsdManager` 作兜底。
- ADB 主机私钥用 Android Keystore AES-256-GCM 加密落盘，重启手机无需重新配对。
- 终端走 shell v2 原始字节流边读边回调，统一 UTF-8 解码避免中文乱码；不支持 v2 时降级为一次性 `shell()`。
- 危险命令（`rm -rf /`、`dd of=/dev/block`、`mkfs`、`pm uninstall` 系统包等）前置校验，纯函数 + 单元测试。
- Compose + Material 3，单 Activity，状态集中在 `WatchViewModel`。

## 构建

需要 JDK 17、Android SDK Platform 37，Gradle 9.5.0 由 wrapper 提供。

```bash
echo "sdk.dir=/your/android-sdk" > local.properties
cp keystore.properties.example keystore.properties   # 可选，缺失时 release 回退 debug 签名
./gradlew :app:assembleRelease
./gradlew :app:testDebugUnitTest
# 产物：app/build/outputs/apk/release/app-release.apk
```

## 使用流程

1. 手表：设置 → 关于手表 → 连点「版本号」7 次开启开发者选项。
2. 手表：开发者选项 → 打开「ADB 调试」「无线调试」，确保与手机在**同一 Wi-Fi**。
3. 手表：无线调试 → 使用配对码配对 → 记下 IP、端口和 6 位配对码。
4. 手机：打开 WatchLink → 连接页 → 扫描到设备后输入配对码。

详细说明见 [docs/使用说明.md](docs/使用说明.md)。

## 已知限制

- 在无真机环境下开发，配对、连接、安装、终端均未在真实手表上验证，首次使用请从只读命令开始（如 `getprop ro.product.model`）。
- 依赖 `kadb` 的 shell v2，部分 Wear OS 版本会自动降级为一次性输出。
- 同一时间只支持连接一台手表；部分系统应用卸载/停止会因权限不足失败。
- Android 16+ 需授予「本地网络」权限；热点下若 ROM 拦截 ap0 组播，需手动填 IP + 端口。

## 免责声明 / 许可

仅供个人学习与设备调试，请勿用于未经授权的设备。未指定开源许可证，版权归作者所有。
