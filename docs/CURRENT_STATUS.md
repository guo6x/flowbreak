# CURRENT_STATUS — 项目当前状态

> 当前工程与发布状态的入口。产品规则见 [PRODUCT](PRODUCT.md)，缺陷台账见 [KNOWN_ISSUES](KNOWN_ISSUES.md)，源码绑定验证见 [TESTING](TESTING.md)。历史报告不认证后继候选。

## 现在可以怎样使用

**仅供知情、自愿的小范围工程试用。** 请使用 Debug 签名的 APK。CI 的未签名产物只供核验。安装、更新和反馈步骤见 [使用指南](USER_GUIDE.md#试用安装更新与反馈)。

- vivo/iQOO 的保护运行时仍明确不支持并安全拒绝启动；不要用额外权限绕过，不宣传已支持全品牌。
- Xiaomi/Redmi 有历史参考证据，不表示当前包或所有同品牌机型已验收。其他 OEM 未验证。
- 已取消固定 24 小时验收：`FIXED_24H_ACCEPTANCE=NOT_REQUIRED`。不设置最低时长，不要求占用日常 Redmi；历史未执行不改成通过。
- 试用包、模拟器或 CI 通过都不关闭真实设备缺陷。**Gate F = FAIL，G/H/I = PENDING；STORE_READY=NO，PRODUCTION_RELEASE_APPROVED=NO。**

本轮提供 `trial-care-cc065f5`，版本号 14。交付目录 `D:\AI_code\flowbreak-delivery\20261228-care-trial-cc065f5\`。选一种安装。国内版提供可选的无障碍强阻断，Play 版不含此服务。最低安装版本 Android 7，目标 Android 16。旧 WebView 52 只能打开更新提示，主界面需要兼容的内核。签名和文件指纹见[交付清单](TESTING.md#本轮本地工件与可安装交付)。

## 源码、分支与云端

- [PR #29](https://github.com/guo6x/flowbreak/pull/29) 的 `fix/fb-p1-08-protection-integrity` 是唯一交付候选。包含主线提交 `67d1b7c3ee82ef4f6dd275299d51969869d7db4d`（PR #42）及候选分支的 OEM 文档节点 `707c59d`。保留原工作区、备份分支及 [Draft PR #43](https://github.com/guo6x/flowbreak/pull/43) 的历史。
- 试用包对应 [`cc065f559e48d43b76eccf780a10ac3c3e413cb9`](https://github.com/guo6x/flowbreak/commit/cc065f559e48d43b76eccf780a10ac3c3e413cb9)。第 10 版已吸收 #43 的休息中断持久化处理及备份 `4794b74` 的诊断改进，保留分享白名单。无需再整条合入旧分支。
- 后续工具、文档提交各有自己的 SHA。精确云端 HEAD、构建和检查结果见 [PR 检查](https://github.com/guo6x/flowbreak/pull/29/checks)与 PR 正文。GitHub 的未签名产物供复核，不能直接发给试用者。

## 这次改善了什么

- 修复系统时钟回拨后切换应用仍可能继续多计、诊断心跳落在未来的问题。第 14 版在 Android 13 上调时，切回应用、回桌面和再次打开时统计均为 1224 秒。旧包已记入的偏差不会自动扣减。
- 第 13 版在构建时生成五套无损插画和缩略图，减轻首页和休息页的绘制负担。第 11 版有调时错误，第 12 版在 Android 13 模拟器冷启动后快速回桌面时两次无响应。第 14 版补上快速翻页时保留上一张图的处理。第 14 版三次快速返回未复现无响应，但另一次停留首页时出现约 11 秒的慢帧。第 11 至 13 版只留作内部复核。
- 保护状态现在区分「服务没回应」「服务仍运行，连续计时没推进」「记录可能未保存」等情况。休息进度按会话和单调时钟核对，停留、核验失败与真正完成分开显示。能恢复时提供手动入口。
- 修复从阻断页重新开始休息有时只能回首页的问题。中断的旧通知不能启动另一轮。紧急使用统一由原生服务核验并记录，提前松开不放行，已用完时明确提示。
- 引导页和隐私页都能导入本地备份。校验、预览后才合并。临时访问与授权不转移，恢复后默认暂停，已有紧急使用记录不被重置。文件未加密，勿公开分享。
- 改善旧 WebView 排版、窄屏与大字、键盘和辅助操作、返回手势、首屏资源与通知刷新。首次加载和运行流畅度仍受设备影响。
- 新增[可复用模拟器工具](EMULATOR_LAB.md)、[安装包核验方法](DEVELOPMENT.md)、[试用反馈](TRIAL_FEEDBACK.md)和[上架材料](compliance/STORE_CONTENT_DRAFT.md)。截图、视频、应用包与核验材料单独本地交付，不上传隐私数据。

## 工程验证

- [第 14 版测试记录](TESTING.md#第-14-版)区分最终源码、修复过程、系统版本和旧证据。前端 508 项，浏览器 80 个场景，Play / 国内 JVM 604 / 637。两渠道 Lint 无错误，有 31 / 32 条警告。构建、隐私静态检查、资源及未签名产物核对通过。
- 第 14 版在 Android 7、11、13、16 的独立模拟器核对双渠道安装。Android 7 自带 WebView 52 仅显示更新指引。Android 11 实测休息中重开进程、重启和权限撤销。Android 13 实测校时后离开目标。Android 16 实测计时、阻断、休息中断、重试、确认和 Play 备份恢复到国内版。国内版手动休息后打开受限的时钟，约 11.5 秒时已见中断，34.5 秒和 39.5 秒时仍无放行。无本轮真机或厂商保活结论。
- **运行时流量待查**。两台全新 Android 16 模拟器分别先打开第 14 版 Play 和国内版，都将一笔流量计入先打开的渠道。独立的本地 WebView 对照也出现同类计数。两渠道静态无联网权限和第 11 版的 33 个零计数样本均不能覆盖该现象，详见[运行时记录](TESTING.md#双渠道运行时观察)。
- npm 本地默认镜像此前拒绝审计接口，标记 BLOCKED。显式官方源本轮两档均为 0 vulnerabilities。云端结果只认对应 HEAD 的 Actions 日志。

## 未关闭事项

| 项目 | 状态与剩余条件 |
| --- | --- |
| FB-P1-08 / [Issue #28](https://github.com/guo6x/flowbreak/issues/28) / Gate F | **OPEN_SUPPORTED_SCOPE_RELEASE_BLOCKER / FAIL**。后继 Redmi 报告及保存 APK 已锚定历史源码 `48aaf6a77ca6bae9f17f19e0210f5af3af745126`、APK SHA-256 `ff7225de9626ab20d29dade1fecdbc20b09917ae73f846a550338baad4e7f2c2`，不再称“全部身份缺失”。仍缺约 33 秒失败窗口的完整原生同期因果链，且不是本轮候选真机复验；不臆定根因 |
| FB-P1-05 | **OPEN_UNSUPPORTED_V1_1_0**。vivo/iQOO 后继因果审计缺失败窗口的绝对起止锚点，不能把调度 gap / 分类 / 累计判定为唯一根因；继续 fail closed，不改称已修复 |
| FB-P1-07 / PLATFORM-EXEC-001 | **MITIGATED_ACCEPTED_PLATFORM_LIMITATION**。保留真实历史失败；Android/OEM 不给执行时间期间不保证实时提醒/阻断 |
| FB-P2-02 | **已缓解**。累计毫秒与恢复位置同存，Room 按整秒补足，重放同一份记录不会重复增加。无法恢复所有尚未提交的样本，未做物理断电复测 |
| COMPAT-001 | HyperOS 尽力启动 BlockActivity 可能被拒；强阻断不以其成功为前提，保留兼容观察 |
| [Gate G / #35](https://github.com/guo6x/flowbreak/issues/35) | 两渠道已在模拟器用同一 Debug 证书分别验证 3 → 4 → 5、5 → 6、6 → 7、7 → 8、8 → 9、9 → 10 和 Android 13 上的 10 → 11 → 12 升级。第 14 版补做 Android 11 / 13 双渠道[工程包升级与数据保留](TESTING.md#实装与升级)。正式签名的跨机器恢复及低版本升级仍分别为 NOT_YET_TESTED 和 NOT_TESTED |
| [Gate H / #34](https://github.com/guo6x/flowbreak/issues/34)、[#40](https://github.com/guo6x/flowbreak/issues/40) | 发行主体、公开政策 URL、账号、适用资质、最终素材/申报和运行时网络审查未齐备 |
| [Gate I / #36](https://github.com/guo6x/flowbreak/issues/36) | 真实自愿 Beta 尚未开始；整理候选安装包不等于已有试用者或反馈 |

## 历史证据与维护规则

- 2026-10-25 仓库清理：12 个已合并本地旧分支在独立 Git bundle 校验后删除；本地 master 仅快进到现有 origin/master。云端 3 个有效分支保留，未合并 PR。旧 Issue #22（晚到事件）和 #41（体验集成）按修复/证据关闭，#28/34/35/36/40 继续开放并更新。删除一次性/重复文档与两张无引用旧截图，真实验证历史归档保留；详见 [维护审计](docs-audit.md)。
- Redmi R1–R4、iQOO fail-closed、Gate E 支持范围与签名托管均有各自历史证据；详见 [TESTING](TESTING.md)、[RELEASE](RELEASE.md)、[KNOWN_ISSUES](KNOWN_ISSUES.md)。不自动转移为当前包通过。
- 旧 PR、自动化数和历史审计见 [历史目录](archive/progress/README.md)。当前入口不再重复累计旧状态流水账。
- 支持邮箱 `15015091629@163.com` 已获准公开，但收发未验证；公开隐私政策尚未托管。国内办理步骤见 [国内渠道指南](compliance/DOMESTIC_PUBLISHING_GUIDE.md)。
- 本轮在独立工作区整合计时与休息修复。保留原有本地修改、备份和体验分支。没有操作真实手机、生产签名、付费注册、打标签或发布应用。
