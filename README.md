# FlowBreak

<img src="app/src/assets/icon.svg" alt="FlowBreak 标志" width="72" height="72" />

给注意力，留一点空白。

A local-first Android digital-wellbeing tool that helps reduce continuous use of short-video and social apps through progressive reminders and optional strong blocking.

一款本地运行的 Android 数字健康工具，通过渐进式提醒和可选强阻断，帮助用户减少连续使用短视频和社交应用的时间。

## 当前阶段

- 处于**发布准备阶段（RELEASE PREPARATION）**（MVP，尚未发布；不是 STORE READY）。
- 第 15 版可供知情、自愿的小范围工程试用。新装首次打开先用本地计时器。需要连续使用提醒时点「打开完整功能」。[安装说明](docs/USER_GUIDE.md) · [版本与 APK 指纹](docs/TESTING.md#本轮本地工件与可安装交付)。Gate F 仍未通过。
- 2026-08-14 Redmi R1–R4 通过的是历史基线及当时指定缺陷，不认证后继候选；历史证据与当前问题见 [docs/KNOWN_ISSUES.md](docs/KNOWN_ISSUES.md)。vivo / iQOO 可独立计时、检查后台停顿、查看设置和历史，并参考系统应用限额指引。自动保护仍不可用。其他机型也未逐一验证。
- 详细状态与发布门禁见 [docs/CURRENT_STATUS.md](docs/CURRENT_STATUS.md) 与 [docs/RELEASE.md](docs/RELEASE.md)。

## 核心机制

- 独立计时不申请权限、不解锁应用、不计入休息记录。需要强制休息或提醒时再设置保护。
- 最多选择 30 个受限应用，共享同一个连续使用限额。中途换应用会接着计时，离开所有目标满 30 秒可重置未阻断的连续会话。
- 连续使用达到限额的 80% 时轻提醒，100% 时加强提醒，120% 时阻断。达到阻断后，单纯离开不会解锁。
- 完整功能中的休息可选 2、3、5 分钟。设备确认完成后获得 10 分钟访问窗口，确认前在受限应用中累计使用满 5 秒则中断。打开紧急使用选项后，每天可长按 10 秒申请一次 5 分钟窗口。
- 首页和诊断页区分服务失效、计时停滞、证据不够和保护暂停，提供对应的恢复入口。暂停保护保留进行中的手动休息和已有访问窗口，重新开启不会把暂停时段算成新的连续使用。
- 只统计目标应用时长，设置和用时保存在本机。无账号、无广告、无第三方统计。安装包没有联网权限。第 15 版在模拟器上首次打开 Play 版完整功能、断网用过完整功能后联网重开国内版，都曾有约 2.9 MB 接收量记在应用名下，来源未确认。首次主动进入完整功能会检查网络是否按流量计费，可能计费时可选择「先用独立计时」。详见[隐私说明](PRIVACY.md)和[运行时观察](docs/TESTING.md#第-15-版)。
- 可通过 Android 系统文件选择器手动备份与恢复。导入前先预览，新设备的保护默认暂停。备份含使用明细且未加密，请妥善保存。

产品行为规范（唯一规范）：[docs/PRODUCT.md](docs/PRODUCT.md)

## Play / Domestic 差异

| 项目 | Play 版 | 国内版 |
| ---- | ---- | ---- |
| applicationId | `com.flowbreak.app` | `com.flowbreak.app.cn` |
| 无障碍强阻断 | 不包含 | 可选、实验性 |
| 微信视频号识别 | 不支持 | 实验性（依赖可选无障碍服务） |

## 技术栈

- 前端：React 19 / TypeScript / Vite / Zustand / Tailwind CSS v4 / Framer Motion / Capacitor 8
- 原生：Java / Foreground Service（START_STICKY）/ UsageEvents / WindowManager / Room（schema v4）/ SharedPreferences / 可选 AccessibilityService（仅国内版）

架构说明：[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)

## 快速开发

```bash
cd app
npm ci
npm run dev        # 前端开发
npm test           # 前端测试
npm run build      # 生产构建
npx cap sync android
cd android
./gradlew testPlayDebugUnitTest testDomesticDebugUnitTest
./gradlew assemblePlayDebug assembleDomesticDebug
```

> Windows 使用 `gradlew.bat`；需要 JDK 21；CI 使用 Node 22.23.1。
> 详见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

## 文档入口

- 第一次使用与自愿试用：[使用指南](docs/USER_GUIDE.md)；先阅读安装、更新与支持范围，再开始设置。应用内也可进入“我的 → 使用指南”。
- [自愿试用反馈](docs/TRIAL_FEEDBACK.md)和[多版本模拟器检查](docs/EMULATOR_LAB.md)。Android 最低 API 24，目标 API 36。旧系统若无法加载请先检查系统 WebView 或 Chrome。
- 维护界面与图标：[品牌与设计参考](docs/BRAND.md)。
- 浏览器开发预览不具备 Android 跨应用保护能力，不应当作真机验证。

新接手项目请按 [docs/README.md](docs/README.md) 的阅读顺序阅读。文档目录：`docs/PRODUCT.md`、`docs/ARCHITECTURE.md`、`docs/CURRENT_STATUS.md`、`docs/KNOWN_ISSUES.md`、`docs/TESTING.md`、`docs/RELEASE.md`、`docs/DEVELOPMENT.md`。

## 其他文档

- [PRIVACY.md](PRIVACY.md) — 产品隐私说明（正式政策网页尚未托管）
- [CHANGELOG.md](CHANGELOG.md) — 版本变更记录
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) — 第三方许可

## License

当前仓库尚未添加开源许可证。在正式确定许可证前，默认保留所有权利。
