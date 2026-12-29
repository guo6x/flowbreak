# FlowBreak

<img src="app/src/assets/icon.svg" alt="FlowBreak 标志" width="72" height="72" />

给注意力，留一点空白。

A local-first Android digital-wellbeing tool that helps reduce continuous use of short-video and social apps through progressive reminders and optional strong blocking.

一款本地运行的 Android 数字健康工具。刷着刷着忘了时间，FlowBreak 先让你看到用了多久，再给你一次主动停下的机会。

![第 18 版国内工程包在 Android 13 模拟器中，第 4 分钟轻提醒、第 5 分钟选择、第 6 分钟暂停，再进入引导与确认](docs/images/flowbreak-v18.png)

## 当前阶段

- **第 18 版**可供知情、自愿的小范围工程试用，尚未正式发布。从首页就能设置提醒、休息、查看本机记录。支持拦截的设备还能选择标准或严格模式。日常使用不必加载网页内核。[安装说明](docs/USER_GUIDE.md) · [版本与 APK 指纹](docs/TESTING.md#第-18-版交付包)。Gate F 仍未通过。
- vivo / iQOO 可试用自动提醒和系统应用限额指引，仍不支持自动拦截。后台受限时提醒可能延迟或漏发。Redmi 早期实测不覆盖当前版本，其他机型未逐一验证。见[已知问题](docs/KNOWN_ISSUES.md)。
- 详细状态与发布门禁见 [docs/CURRENT_STATUS.md](docs/CURRENT_STATUS.md) 与 [docs/RELEASE.md](docs/RELEASE.md)。

## 核心机制

- **标准与严格**可选 1 到 30 个应用，共用一轮连续时间。换到另一个所选应用时接着计时。拦截前离开或锁屏满 30 秒，可以重新开始。
- **标准与严格的三个时点**。以 25 分钟为例，20 分钟轻轻提示，25 分钟可以现在休息或用剩余时间收尾，30 分钟才暂停访问。选择收尾不会加时。
- **标准**认可记录完整的锁屏或离开。**严格**需要主动开始引导并确认完成。二者都有看远处、深呼吸、松肩颈，可休息 2、3 或 5 分钟。引导中累计使用所选应用满 5 秒会中断。确认完成回到桌面，下一轮从零开始，不额外赠送时间。紧急使用仍可按设置每天长按 10 秒申请一次 5 分钟。
- **只提醒**需要使用情况访问和通知。展开到时通知，点「自由休息 2 分钟」开始。点通知正文只回首页。自由休息也能单独用，无需授权，到时可选择记录。
- 标准与严格的本机记录先看「拦截前停下」。只提醒先看「提醒后停下」，不累计保护用时。自然休息和自己记下的自由休息分别展示。不同记录可能重叠，不用次数推算节省时间。
- 首页和诊断页区分服务失效、计时停滞、证据不够和保护暂停，提供对应的恢复入口。暂停保护保留进行中的手动休息和已有访问窗口，重新开启不会把暂停时段算成新的连续使用。
- 本机保存，无账号、无广告、无第三方统计。安装包不申请联网权限。日常操作无需加载网页内核。点「设置与工具 → 更多功能与备份」先看本应用流量，确认进入后仍可能被系统记入约 2.9 MB，建议使用不计费的 Wi-Fi。详见[隐私说明](PRIVACY.md)和[第 17 版分开测量的结果](docs/TESTING.md#第-17-版)。
- 可通过 Android 系统文件选择器手动备份与恢复。导入前先预览，新设备的保护默认暂停。备份含使用明细且未加密，请妥善保存。

产品行为规范（唯一规范）：[docs/PRODUCT.md](docs/PRODUCT.md)

## Play / Domestic 差异

| 项目 | Play 版 | 国内版 |
| ---- | ---- | ---- |
| applicationId | `com.flowbreak.app` | `com.flowbreak.app.cn` |
| 无障碍强阻断 | 不包含 | 可选、实验性 |
| 微信视频号识别 | 不支持 | 实验性（依赖可选无障碍服务） |

## 技术栈

- 日常界面使用 Android 原生控件。扩展界面使用 React 19 / TypeScript / Vite / Zustand / Tailwind CSS v4 / Framer Motion / Capacitor 8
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
- [自愿试用反馈](docs/TRIAL_FEEDBACK.md)和[多版本模拟器检查](docs/EMULATOR_LAB.md)。Android 最低 API 24，目标 API 36。旧系统若无法打开扩展功能请先检查系统 WebView 或 Chrome。
- 维护界面与图标：[品牌与设计参考](docs/BRAND.md)。
- 浏览器开发预览不具备 Android 跨应用保护能力，不应当作真机验证。

新接手项目请按 [docs/README.md](docs/README.md) 的阅读顺序阅读。文档目录：`docs/PRODUCT.md`、`docs/ARCHITECTURE.md`、`docs/CURRENT_STATUS.md`、`docs/KNOWN_ISSUES.md`、`docs/TESTING.md`、`docs/RELEASE.md`、`docs/DEVELOPMENT.md`。

## 其他文档

- [PRIVACY.md](PRIVACY.md) — 产品隐私说明（正式政策网页尚未托管）
- [CHANGELOG.md](CHANGELOG.md) — 版本变更记录
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) — 第三方许可

## License

当前仓库尚未添加开源许可证。在正式确定许可证前，默认保留所有权利。
