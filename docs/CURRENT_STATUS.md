# CURRENT_STATUS — 项目当前状态

> 本页记录当前试用范围和仍影响发布的问题。产品规则见 [PRODUCT](PRODUCT.md)，缺陷台账见 [KNOWN_ISSUES](KNOWN_ISSUES.md)，分版本实测见 [TESTING](TESTING.md#第-17-版)。

## 现在可以怎样使用

**第 17 版可供知情、自愿的小范围工程试用。** Android 7 起可安装，目标 Android 16。版本 `trial-pause-85ffffb`，版本号 17，可调试，Android Debug 测试证书。国内版带可选无障碍强阻断，Play 版不含此服务。只装一种，升级沿用原有渠道。安装冲突请停止，不卸载、不清数据、不降级。

- 本机交付目录 `D:\AI_code\flowbreak-delivery\20261229-pause-trial-85ffffb\`，有两份 APK、中文安装说明、反馈模板和离线界面预览。首次给朋友试用可单独转发 `FlowBreak-国内版试用-v17-85ffffb.zip`，已有 Play 版请沿用 Play。[文件和校验](TESTING.md#第-17-版交付包) · [使用指南](USER_GUIDE.md) · [反馈模板](TRIAL_FEEDBACK.md)
- 标准和严格的首页能看今天的用时、当前状态和拦截前停下的次数。只提醒显示「提醒后停下」，不累计保护用时。自由休息 2、3、5 分钟无需授权。支持拦截的手机从「设置使用限额」选择模式。旧版已配置的保护升级后保留严格规则。
- **vivo / iQOO** 在「设置自动提醒」选择应用与限额，允许使用情况访问和通知。可用 1 分钟试验，只提醒暂不支持微信。到点展开通知，点「自由休息 2 分钟」，完成后由自己决定是否记下。不会自动拦截，不引导额外授权。后台受限时提醒可能迟到或漏发。需要每日总量限制可参考[手机自带设置](OEM_COMPATIBILITY.md#vivo-和-iqoo-可以做什么)。
- **小米 / Redmi** 有历史计时及休息异常。其他机型尚未逐台验证。需要可靠限制时不要依赖工程包。发现误拦或保护失效时，请先暂停保护，必要时从 Android 设置撤销有关权限。
- 不再要求固定 24 小时或占用日常手机，`FIXED_24H_ACCEPTANCE=NOT_REQUIRED`。不把历史未执行改成通过。**Gate F = FAIL，G/H/I = PENDING，STORE_READY=NO，PRODUCTION_RELEASE_APPROVED=NO。**

## 这次改善了什么

- **先感知，再选择。** 标准或严格模式下，以 25 分钟为例，约 20 分钟出现短暂的边缘光和剩余时间。25 分钟时，底部卡片让你现在休息或用最后 5 分钟收尾。选择收尾或不点都不会增加时长。连续用到 30 分钟才暂停所选应用。
- **暂停以后。** 标准模式在有完整记录时认可离开所选应用或锁屏满所设时长的自然休息。严格模式需完成引导并确认。引导可切换远眺、呼吸和肩颈动作，结束轻振默认关闭。完成确认后正常回到桌面，下轮从零计时。取消新发的 10 分钟访问奖励，旧窗口和每天一次的紧急使用保留。
- **看自己何时停下。** 标准或严格发出提醒后、暂停访问前，连续离开所选应用或锁屏满 30 秒，或开始并完成引导，同一轮最多记一次。提示前自行完成引导只记完成。只提醒、自然休息、主动记录的自由休息分别呈现，不能相加当作净收益。记录在本机，尚无真实群体使用效果数据。
- **首页和扩展。** 首页与本机记录都能直接看变化，后台检查和扩展集中在「设置与工具」。初次打开扩展仍会先显示收发量并允许取消。原生设置、计时和休息不必加载网页。

## 源码、分支与云端

- [PR #29](https://github.com/guo6x/flowbreak/pull/29) 的 `fix/fb-p1-08-protection-integrity` 是交付候选。包含主线 `67d1b7c3ee82ef4f6dd275299d51969869d7db4d`（PR #42）及 OEM 文档节点 `707c59d`。保留原工作区、备份分支和 [Draft PR #43](https://github.com/guo6x/flowbreak/pull/43)。
- 第 17 版应用代码为 [`85ffffbe3440cf942c4ca6d742bd5b80e7f01114`](https://github.com/guo6x/flowbreak/commit/85ffffbe3440cf942c4ca6d742bd5b80e7f01114)。中间包 `b89a573` 有提示遮挡，`13665f0` 有首页首次累计刷新延迟。`d07abc2` 之后修正了提醒重入、取消引导重复计数、遮挡停留误判和确认失败时的退出入口。`8852dbf` 在 Android 11 升级后仍遇到重复横幅，`c7f5ae0` 修正了提醒出现的先后顺序。最终包 `85ffffb` 还修正了补算使用记录时可能漏掉当前提醒的问题。这些中间包均已替换。文档提交有独立 SHA，精确 HEAD、对应运行及复核结果见 [PR 说明](https://github.com/guo6x/flowbreak/pull/29)和[检查](https://github.com/guo6x/flowbreak/pull/29/checks)。

## 工程验证

- [第 17 版实测](TESTING.md#第-17-版)绑定到上述 APK。Web 532 项、浏览器 96 场景、Play / 国内 JVM 713 / 746 项通过。两渠道构建、清单和来源校验通过。Lint 无错误，仍有 38 / 39 条警告。本机工程试用包与 CI 未签名产物分开核对。
- Android 13 模拟器连续两轮实测。第一轮在第 5 分钟选择休息，完成后回到桌面，拦截前停下记 1 次。另一轮选择收尾，第 6 分钟暂停，直接锁屏满 2 分钟后已重置。Play 版从只提醒通知完成自由休息，记录分开显示。国内版另采 5 次冷启动，系统完整绘制事件中位数 904 毫秒，最长 980 毫秒，仍看到长帧和滚动卡顿。
- Android 11 模拟器从第 16 版覆盖升级。已开启的国内版保留严格模式，Play 版保留已暂停的只提醒。严格模式锁屏超过 2 分钟仍保持暂停，短按紧急和中断引导都没放行，重新休息确认后从零开始。另一次在第一层提示后回桌面，36 秒后从零开始。拦截前停下增加 1 次，本机首页、记录与扩展页一致。同机从国内版备份到 Play 版，取消保留原设置，确认恢复后计数一致，保护仍关闭。
- Android 7 模拟器首次从系统时钟切回首页，今天累计和本轮已用均为 22 秒。在暂停保护的状态下手动引导，回到时钟使用后本轮中断，只提示一次，未记为完成。系统 WebView 52 无法运行扩展，能返回原生界面。
- 采样中，Android 13 原生操作 1,401 秒，Android 16 含扩展操作 281 秒，均未观察到计入两应用的收发。第 16 版曾在打开扩展后记录约 2.9 MB，归因仍未确证。扩展加载仍有长帧，介意流量时建议只用原生功能。
- 本地默认 npm 镜像的历史审计接口 404 为 BLOCKED / NOT_PASS。显式使用 npm 官方源的两档审计均为 0 vulnerabilities。云端结果按对应 HEAD 的 Actions 日志记录。

## 未关闭事项

| 项目 | 状态与剩余条件 |
| --- | --- |
| FB-P1-08 / [Issue #28](https://github.com/guo6x/flowbreak/issues/28) / Gate F | **OPEN_SUPPORTED_SCOPE_RELEASE_BLOCKER / FAIL**。后继 Redmi 报告及保存 APK 已锚定历史源码 `48aaf6a77ca6bae9f17f19e0210f5af3af745126`、APK SHA-256 `ff7225de9626ab20d29dade1fecdbc20b09917ae73f846a550338baad4e7f2c2`，不再称“全部身份缺失”。仍缺约 33 秒失败窗口的完整原生同期因果链，且不是本轮候选真机复验；不臆定根因 |
| FB-P1-05 | **OPEN_UNSUPPORTED_V1_1_0**。vivo/iQOO 后继因果审计缺失败窗口的绝对起止锚点，不能把调度 gap / 分类 / 累计判定为唯一根因；自动拦截继续关闭。第 17 版只提醒可试用，未通过 OriginOS 实机复验 |
| FB-P1-07 / PLATFORM-EXEC-001 | **MITIGATED_ACCEPTED_PLATFORM_LIMITATION**。保留真实历史失败；Android/OEM 不给执行时间期间不保证实时提醒/阻断 |
| FB-P2-02 | **已缓解**。累计毫秒与恢复位置同存，Room 按整秒补足，重放同一份记录不会重复增加。无法恢复所有尚未提交的样本，未做物理断电复测 |
| COMPAT-001 | HyperOS 尽力启动 BlockActivity 可能被拒；强阻断不以其成功为前提，保留兼容观察 |
| [Gate G / #35](https://github.com/guo6x/flowbreak/issues/35) | [历史记录](TESTING.md#实装与升级)保留同一 Debug 测试证书的历次模拟器升级。第 17 版国内和 Play 渠道在 Android 11 模拟器从第 16 版覆盖，分别核对开启保护和暂停提醒。正式签名的跨机器恢复及低版本升级仍分别为 NOT_YET_TESTED 和 NOT_TESTED |
| [Gate H / #34](https://github.com/guo6x/flowbreak/issues/34)、[#40](https://github.com/guo6x/flowbreak/issues/40) | 发行主体、公开政策 URL、账号、适用资质、最终素材/申报和运行时网络审查未齐备 |
| [Gate I / #36](https://github.com/guo6x/flowbreak/issues/36) | 真实自愿 Beta 尚未开始；整理候选安装包不等于已有试用者或反馈 |

## 历史证据与维护规则

- 2026-10-25 仓库清理：12 个已合并本地旧分支在独立 Git bundle 校验后删除；本地 master 仅快进到现有 origin/master。云端 3 个有效分支保留，未合并 PR。旧 Issue #22（晚到事件）和 #41（体验集成）按修复/证据关闭，#28/34/35/36/40 继续开放并更新。删除一次性/重复文档与两张无引用旧截图，真实验证历史归档保留；详见 [维护审计](docs-audit.md)。
- Redmi R1–R4、iQOO fail-closed、Gate E 支持范围与签名托管均有各自历史证据；详见 [TESTING](TESTING.md)、[RELEASE](RELEASE.md)、[KNOWN_ISSUES](KNOWN_ISSUES.md)。不自动转移为当前包通过。
- 旧 PR、自动化数和历史审计见 [历史目录](archive/progress/README.md)。当前入口不再重复累计旧状态流水账。
- 支持邮箱 `15015091629@163.com` 已获准公开，但收发未验证；公开隐私政策尚未托管。国内办理步骤见 [国内渠道指南](compliance/DOMESTIC_PUBLISHING_GUIDE.md)。
- 本轮仅在独立工作区改动，保留原有本地修改、备份和体验分支。未操作真实手机、使用生产签名、付费注册、合并主线、打标签或发布应用。
