# CURRENT_STATUS — 项目当前状态

> 本页记录当前试用范围和仍影响发布的问题。产品规则见 [PRODUCT](PRODUCT.md)，缺陷台账见 [KNOWN_ISSUES](KNOWN_ISSUES.md)，分版本实测见 [TESTING](TESTING.md#第-16-版)。

## 现在可以怎样使用

**第 16 版可供知情、自愿的小范围工程试用。** Android 7 起可安装，目标 Android 16。版本 `trial-native-fc44bdd`，版本号 16，可调试，Android Debug 测试证书。国内版带可选无障碍强阻断，Play 版不含此服务。只装一种，升级沿用原有渠道。安装冲突请停止，不卸载、不清数据、不降级。

- 本机交付目录 `D:\AI_code\flowbreak-delivery\20261229-native-trial-fc44bdd\`，含两份 APK、国内版试用压缩包与安装说明。[文件和校验](TESTING.md#本轮本地工件与可安装交付) · [使用指南](USER_GUIDE.md) · [反馈模板](TRIAL_FEEDBACK.md)
- 首次启动和升级都从本机首页开始。直接休息 2、3、5 分钟无需授权。选「设置使用限额」可开启只提醒，或在支持的机型上选择提醒与拦截。两种模式的应用与时长分别保存，切换前先暂停。
- **vivo / iQOO** 在「设置自动提醒」选择应用与限额，允许使用情况访问和通知。可用 1 分钟试验，只提醒暂不支持微信。不会自动拦截，不引导额外授权。后台受限时提醒可能迟到或漏发。需要每日总量限制可参考[手机自带设置](OEM_COMPATIBILITY.md#vivo-和-iqoo-可以做什么)。
- **小米 / Redmi** 有历史计时及休息异常。其他机型尚未逐台验证。需要可靠限制时不要依赖工程包。发现误拦或保护失效时，请先暂停保护，必要时从 Android 设置撤销有关权限。
- 不再要求固定 24 小时或占用日常手机，`FIXED_24H_ACCEPTANCE=NOT_REQUIRED`。不把历史未执行改成通过。**Gate F = FAIL，G/H/I = PENDING，STORE_READY=NO，PRODUCTION_RELEASE_APPROVED=NO。**

## 这次改善了什么

- **首次流量**。日常设置、计时、休息和本机记录不再依赖网页内核。点「更多功能与备份」先查看收发量，允许取消。确认进入扩展时仍有约 2.9 MB 的风险。建议使用不计费的 Wi-Fi。详见[最终安装包](TESTING.md#第-16-版交付包复测)及[中间包双向对照](TESTING.md#第-16-版首次流量)。
- **Android 13**。同一模拟器、同一设置，国内版从启动至完整绘制报告的五次中位数由第 15 版 2,572 毫秒降到第 16 版中间包 770 毫秒。最终包在另一台模拟器上五次中位数 735 毫秒，首帧最长 667.5 毫秒，切页仍有慢帧。主机图形渲染时部分截图异常，切到软件渲染后未复现。见[对照条件及跟踪](TESTING.md#第-16-版启动耗时)。
- **自动提醒**。到达限额只提醒一次。本轮重置后撤下到时通知，暂停清除两条通知。遇到长时间调度空档，只按可核对的使用记录补回。没有可用的官方云测登录会话或授权项目，没有上传 APK 或占用个人手机。[品牌模拟](TESTING.md#第-16-版-vivo-与-iqoo-自动提醒)不代表 OriginOS 真机通过。
- **引导休息**。同一轮从首页继续时，进程内保留已选择的动作。未核对通过不放行。原生首页在已有访问时间结束后再提供新的引导休息入口。暂停保护后仍可休息，完成一次不擅自恢复保护。

## 源码、分支与云端

- [PR #29](https://github.com/guo6x/flowbreak/pull/29) 的 `fix/fb-p1-08-protection-integrity` 是交付候选。包含主线 `67d1b7c3ee82ef4f6dd275299d51969869d7db4d`（PR #42）及 OEM 文档节点 `707c59d`。保留原工作区、备份分支和 [Draft PR #43](https://github.com/guo6x/flowbreak/pull/43)。
- 两个 APK 的应用源码为 [`fc44bdd01ff7628a5ea3c368fc7a7675d8e12f78`](https://github.com/guo6x/flowbreak/commit/fc44bdd01ff7628a5ea3c368fc7a7675d8e12f78)。交付前的[对照版](https://github.com/guo6x/flowbreak/commit/81a3d104ca4fdcbcac75af633283b206aba8858d)不分发。文档提交有独立 SHA，精确 HEAD、自动化和复核结果见 [PR 检查](https://github.com/guo6x/flowbreak/pull/29/checks)与 PR 正文。GitHub 未签名工件用于工程验证，不作为试用安装包。

## 工程验证

- [第 16 版记录](TESTING.md#第-16-版)列出来源与复测范围。Web 测试 522 项、浏览器 86 个场景，Play / 国内 JVM 671 / 704 项。两渠道 Lint 无错误，仍有 30 / 31 个警告。两渠道 Debug、测试 APK、Play AAB 和国内未签名 APK 均已构建。静态隐私检查 176 个输入、0 违规。仅观察窗口内可判断运行时流量。
- 最终包在 Android 16 模拟器经历两轮到时提醒、暂停和引导休息。13 次原生采样跨度 588 秒，两渠道均无收发计数。另一套系统上确认打开 Play 版扩展后，该 UID 记录接收 2,867,756 字节、发送 21,751 字节。[独立对照](TESTING.md#第-16-版扩展流量与独立字体对照)未安装 FlowBreak、未加载网页，仅请求系统表情字体也记入 2,864,741 字节接收量。同版内核、不带 Google Play 服务的系统打开两个扩展后，133 秒内 6 次采样均为零。结果指向系统代取字体，无法证明每个字节的内容或推及所有设备。
- Android 11 模拟器升级后保留设置、当天记录和开启意图。连续使用 4、5、6 分钟分别观察到两级提醒和阻断。第一次休息中断后没有放行。第二次归零后须点完成才获得 10 分钟。Android 7 上旧网页内核无法进入扩展，仍能用原生计时和只提醒。
- 本地默认 npm 镜像的历史审计接口 404 为 BLOCKED / NOT_PASS。显式使用 npm 官方源的两档审计均为 0 vulnerabilities。云端结果按对应 HEAD 的 Actions 日志记录。

## 未关闭事项

| 项目 | 状态与剩余条件 |
| --- | --- |
| FB-P1-08 / [Issue #28](https://github.com/guo6x/flowbreak/issues/28) / Gate F | **OPEN_SUPPORTED_SCOPE_RELEASE_BLOCKER / FAIL**。后继 Redmi 报告及保存 APK 已锚定历史源码 `48aaf6a77ca6bae9f17f19e0210f5af3af745126`、APK SHA-256 `ff7225de9626ab20d29dade1fecdbc20b09917ae73f846a550338baad4e7f2c2`，不再称“全部身份缺失”。仍缺约 33 秒失败窗口的完整原生同期因果链，且不是本轮候选真机复验；不臆定根因 |
| FB-P1-05 | **OPEN_UNSUPPORTED_V1_1_0**。vivo/iQOO 后继因果审计缺失败窗口的绝对起止锚点，不能把调度 gap / 分类 / 累计判定为唯一根因；自动拦截继续关闭。第 16 版只提醒可试用，未通过 OriginOS 实机复验 |
| FB-P1-07 / PLATFORM-EXEC-001 | **MITIGATED_ACCEPTED_PLATFORM_LIMITATION**。保留真实历史失败；Android/OEM 不给执行时间期间不保证实时提醒/阻断 |
| FB-P2-02 | **已缓解**。累计毫秒与恢复位置同存，Room 按整秒补足，重放同一份记录不会重复增加。无法恢复所有尚未提交的样本，未做物理断电复测 |
| COMPAT-001 | HyperOS 尽力启动 BlockActivity 可能被拒；强阻断不以其成功为前提，保留兼容观察 |
| [Gate G / #35](https://github.com/guo6x/flowbreak/issues/35) | 两渠道已在模拟器用同一 Debug 证书分别验证 3 → 4 → 5、5 → 6、6 → 7、7 → 8、8 → 9、9 → 10 和 Android 13 上的 10 → 11 → 12 升级。第 14 版补做 Android 11 / 13 双渠道[工程包升级与数据保留](TESTING.md#实装与升级)。第 15 版在 Android 11 完成两轮[双渠道覆盖升级](TESTING.md#交付包安装与升级)。第 16 版中间包在 Android 13 模拟器[验证第 15 → 16 版覆盖](TESTING.md#第-16-版升级与-android-13)。[最终包](TESTING.md#第-16-版交付包复测)也在 Android 11 和 13 双渠道从第 15 版覆盖。正式签名的跨机器恢复及低版本升级仍分别为 NOT_YET_TESTED 和 NOT_TESTED |
| [Gate H / #34](https://github.com/guo6x/flowbreak/issues/34)、[#40](https://github.com/guo6x/flowbreak/issues/40) | 发行主体、公开政策 URL、账号、适用资质、最终素材/申报和运行时网络审查未齐备 |
| [Gate I / #36](https://github.com/guo6x/flowbreak/issues/36) | 真实自愿 Beta 尚未开始；整理候选安装包不等于已有试用者或反馈 |

## 历史证据与维护规则

- 2026-10-25 仓库清理：12 个已合并本地旧分支在独立 Git bundle 校验后删除；本地 master 仅快进到现有 origin/master。云端 3 个有效分支保留，未合并 PR。旧 Issue #22（晚到事件）和 #41（体验集成）按修复/证据关闭，#28/34/35/36/40 继续开放并更新。删除一次性/重复文档与两张无引用旧截图，真实验证历史归档保留；详见 [维护审计](docs-audit.md)。
- Redmi R1–R4、iQOO fail-closed、Gate E 支持范围与签名托管均有各自历史证据；详见 [TESTING](TESTING.md)、[RELEASE](RELEASE.md)、[KNOWN_ISSUES](KNOWN_ISSUES.md)。不自动转移为当前包通过。
- 旧 PR、自动化数和历史审计见 [历史目录](archive/progress/README.md)。当前入口不再重复累计旧状态流水账。
- 支持邮箱 `15015091629@163.com` 已获准公开，但收发未验证；公开隐私政策尚未托管。国内办理步骤见 [国内渠道指南](compliance/DOMESTIC_PUBLISHING_GUIDE.md)。
- 本轮在独立工作区整合计时与休息修复。保留原有本地修改、备份和体验分支。没有操作真实手机、生产签名、付费注册、打标签或发布应用。
