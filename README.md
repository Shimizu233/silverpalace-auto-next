# 白银红藤助手 (silverpalace-auto-next)

纯 Kotlin 实现的《白银之城》「红藤秘弈」安卓独立自动化应用

## 主要特性

- **全栈纯 Kotlin**：`:core`（规则、策略、状态机）、`:vision-core`（无 OpenCV 依赖的手牌点数模板与 HSV 花色识别）、`:driver`（无障碍/录屏/Shizuku/ONNX OCR/`:runner` 保活）、`:app`（Jetpack Compose 控制台）
- **默认启用 `E_s` 新策略**：内置完整牌型评估、出牌/弃牌期望搜索与商店知情者估值/换卡逻辑，可在界面随时切换回旧策略
- **离线内置 OCR**：随包封入 PP-OCRv6 small ONNX 模型（首次运行释放至应用私有目录并校验 SHA-256），不依赖外部服务或联网
- **简繁中文兼容**：内置 OpenCC `TSCharacters.txt`（Apache-2.0）字符映射表与常见术语规则，自动将繁体中文 OCR 输出归一化为简体中文
- **默认录屏捕获与无障碍兜底**：在权限区单独点击「授权录屏」即可开启 `MediaProjection` 录屏（选择「整个屏幕」或单个应用《白银之城》均可，授权一次可跨多局复用，不用时点「关闭录屏」释放），无障碍截屏仅作兜底并在降级时明确提示排障；悬浮急停球停靠在左下角安全区并自动从 OCR 中过滤，无需每帧隐藏
- **完整推关与领奖**：默认按「当前角色当前关 → 通关后自动切下一未通关角色 → 全部角色通关绕回一圈自动停机」执行，支持按体力上限调整最大可负担领奖倍率与库拉蒂月亮/羽毛牌组识别；另提供「循环当前关卡直到体力耗尽」模式（与「当前角色全通后停止」互斥）

## 分辨率自适应

- 运行时自动读取当前横屏分辨率，按 Unreal UMG 缩放规则 `s = min(W / 1920, H / 1080)` 计算全部锚点坐标并自动双线性缩放点数模板，无需逐设备手动标定
- 已实机验证：`2688×1216`（nubia NX741J，Android 16）与 `2560×1600`（Pixel Tablet，Android 17）；其他常见横屏比例（16:9 / 16:10 / 20:9 / 21:9 等）开箱即用

## 编译与安装

可直接从 [GitHub Releases](https://github.com/Shimizu233/silverpalace-auto-next/releases) 下载预编译的 `arm64-v8a` APK，或按以下步骤从源码构建

需要 JDK 21 与 Android SDK（`compileSdk 36`，`targetSdk 35`，`minSdk 26`，仅打包 `arm64-v8a`）

```bash
./gradlew :core:test :vision-core:test :driver:testDebugUnitTest
./gradlew :app:assembleDebug :app:assembleRelease
```

安装到已开启 USB 调试的手机，并可选授予自愈与通知权限：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant io.github.silverpalace.auto android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant io.github.silverpalace.auto android.permission.POST_NOTIFICATIONS
adb shell dumpsys deviceidle whitelist +io.github.silverpalace.auto
```

若使用侧载安装且 Android 13+ 限制了无障碍开关，可打开「应用详情 → 右上角 ⋮ → 允许受限制的设置」后再开启「白银红藤助手」无障碍服务

## 说明与日志

- **截屏通道与兜底排障**：默认使用系统 `MediaProjection` 录屏抓帧，需在主页权限区独立点击「授权录屏」（建议直接选「整个屏幕」，更省心；选单个应用时请确认选的是《白银之城》），停止任务不会撤销录屏授权以便连续运行，结束使用后可点「关闭录屏」释放；若未授权、录屏被系统中断或持续无画面，会自动降级到无障碍兜底截屏（限速约 1 秒/帧），并在通知栏、悬浮球、Toast 与日志中给出明确排障提示
- **调试日志**：可在应用内「运行日志 → 复制日志」一键复制，debug 包也支持 `adb shell run-as io.github.silverpalace.auto cat files/runner.log` 与 `adb logcat -s SpRunner SpA11y SpProjection`

## 许可证

- 本仓库原创代码采用 **[MIT + NO CLAUDE License (MITNC-1.0)](LICENSE)**（`LicenseRef-MITNC-1.0`，属于 source-available 协议，非 OSI 定义的开源协议）
- 第三方算法来源、PP-OCRv6 模型（Apache-2.0）、OpenCC 字典（Apache-2.0）与构建依赖的原始版权及许可证声明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
