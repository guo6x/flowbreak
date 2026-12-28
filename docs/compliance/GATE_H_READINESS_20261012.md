# FlowBreak — Gate H 发布合规准备与证据矩阵

**调查/文件准备日期：2026-10-12 · 工程复核日期 2026-12-29 · DOCUMENTATION_PREPARED / STORE_SUBMISSION_NOT_APPROVED。**

**发行资料补记（2026-10-25，不是政策实时复核）：** 负责人提供的支持邮箱为 `15015091629@163.com`，尚未执行收发验证；主体、开发者账号与公开政策网页地址仍未确认。实际国内办理步骤见 [国内发行指南](DOMESTIC_PUBLISHING_GUIDE.md)。当前只准备供负责人决定的资料，没有注册、认证、付费、备案或商店提交。

本文件是审查用工作底稿，不构成法律意见或商店审批。**GATE H 仍为 PENDING。** 开发/自动化能完成的事实核查与文案草拟与必须由发行主体提交的资质、商店后台操作严格分开；任何未证实的事实保留为 **UNVERIFIED**。

## 1. 从代码提取、待最终打包复核的发行边界

| 项 | 代码事实与证据 | 申报判断 |
|---|---|---|
| 应用 | 工程第 16 版，Android 7/API 24 起、目标 API 36。Play 与 Domestic 双渠道。旧版 WebView 另有兼容限制 | 已核工程包。正式版本名和版本号以实际构建为准 |
| 核心用途 | 用户选择应用，基于 Android 使用情况事件估算前台时长，超时提示/拦截，经休息恢复访问；统计存设备本地；`docs/PRODUCT.md`、`PRIVACY.md` | CONFIRMED_SOURCE；不宣传系统限制下的实时绝对保证 |
| 账号/广告/云同步 | 当前公开隐私声明为不设账号、不接广告/第三方统计、不主动向服务器上传本地使用数据；`PRIVACY.md` | SOURCE_CLAIM；最终 AAB/APK 的 SDK 行为和网络动态检查 **PENDING** |
| 本地使用信息 | 目标包名、用时、休息和阻断、反馈、积分、成就、偏好等。完整导出与换机备份是两种不同文件。完整导出仍可能含 `restStartForegroundPackage`，排除内部恢复及导航字段。便携备份选取可迁移字段，不含临时访问、紧急资格、监控状态或系统授权 | 仅在用户请求时打开系统分享或文件选择器。文件未加密，可能经所选应用或存储服务离端。隐私政策中说明删除、保存、导入及外部文件风险 |
| 脱敏诊断 | 当前本机运行时诊断对象包含 `runtimeTracking.restCheatEvidence`；`shareDiagnostics` 按固定字段白名单构造分享 JSON，排除整个 `runtimeTracking`，因此该字段不进入脱敏分享 JSON；不导出目标包名/UsageEvents 明细。仍可能包含设备环境、状态原因、查询失败计数及导出时间 | “脱敏”不等于不可关联或绝对无敏感信息；用户主动分享后接收方可能获得白名单中的运行状态 |
| Android Manifest | 通用 PACKAGE_USAGE_STATS、SYSTEM_ALERT_WINDOW、RECEIVE_BOOT_COMPLETED、FOREGROUND_SERVICE、FOREGROUND_SERVICE_SPECIAL_USE、POST_NOTIFICATIONS、VIBRATE；`app/android/app/src/main/AndroidManifest.xml` | 当前候选移除 INTERNET，发行包需逐项复核权限与实际用途 |
| FGS | `FlowForegroundService` 声明 `specialUse`，manifest 的 subtype 字符串为“健康提醒：监控连续使用时长” | 须提供 Play 特殊用途说明、用户可感知通知、演示视频、任务推迟/中断影响；**PLAY_APPROVAL=UNVERIFIED** |
| Accessibility | **仅 Domestic manifest** 声明 FlowAccessibilityService；Play manifest 应当完全不包含该 service。实际 service 读取窗口切换事件中的 `packageName` 与必要的 `className`；针对微信视频号从类名派生 `wechatInVideoChannel` 布尔值并在 SharedPreferences 保留检测时间戳（不获取页面文字、聊天内容或输入文本） | 国内版须独立明确披露窗口类名及本地派生信号；不能把辅助阻断表述为残障辅助工具；最终两渠道 manifest CI 审核 |
| 设备支持边界 | Redmi/Xiaomi 有历史成功和未关闭失败。vivo/iQOO 可选自动提醒，自动拦截仍不可用，提醒可能延迟。其余 OEM 未逐一通过 | 不承诺覆盖全机型或始终精准阻断 |
| 隐私政策 | 仓库 `PRIVACY.md` 已有中文文稿；支持邮箱 `15015091629@163.com` 已由负责人提供，收发尚未验证；**公开可访问政策 URL 未配置** | 补齐发行主体与公开 URL，验证邮箱能收信，再确认实际表单 |
| 合规资质 | APP 主办者、账号/实体、版权授权、备案编号、渠道材料均未由当前仓库提供 | **OWNER_REQUIRED**；不得伪造备案号、应用资质、主体或审核截图 |

仅代码审查不能证明某个第三方 SDK 或生成后的 APK 从不联网。正式 Data safety 表需要结合 **最终 AAB 实际依赖扫描 + 运行时离端流量验证 + 所有分发渠道实际 SDK 清单** 确认。

## 2. Google Play 材料与决定

### Data safety（草案，不可直接当作已确认表单）

- 关键定义：Google Play 将“收集”定义为将数据从设备传送到设备外；只在设备上访问与处理且不离端的数据，不按「已收集」报告。**前提是最终安装包不存在 SDK/联网例外。**
- **暂拟工作假设：** FlowBreak 基础保护数据只在设备上处理，工程候选已移除联网权限。第 14 版两个渠道以及第 15 版双渠道试用包 `99e9db2`、Play 中间包 `f0f7672` 与 `8616a14` 均有未归因的收发计数。第 16 版保留 `ACCESS_NETWORK_STATE` 判断进入扩展的计费风险，按需读取本应用 UID 流量。最终工程试用包确认进入扩展后，系统曾给 Play 版计入 2,867,756 字节接收量。[独立实验](../TESTING.md#第-16-版扩展流量与独立字体对照)支持系统代取字体这一解释，未核实载荷。须说明只提醒与拦截两种前台服务、计时所需权限、数据用途、停止入口及各自的通知。仍不能直接据此选择 *collected = No*。用户主动导出/分享、WebView 或三方 SDK 的传输行为必须单独核实。不存在最终网络证据前，不签字确认“无收集/无分享”。
- 用户主动调用 Android 分享面板是重要边界。Google 官方定义还讨论“设备上向另一 App 转交”及用户明确发起的转交例外；需按实际实现、Play Console 问答判断，不得直接将“主动分享”误报为“自动向服务端收集”。
- **数据访问事实**：使用情况、用户所选目标包、设置和反馈保存在本地；至少在隐私政策与权限前置说明中解释访问、使用、保存及用户控制方式，即使 Data safety 不要求标为离端收集。
- 按最终 Play 安装集复核依赖与 SDK、用户选择的文件提供方/分享、崩溃日志、WebView 的实际行为以及离端连接。记录构建来源、签名、版本、安装哈希、UID、对照组和操作窗口。第 16 版试用证据见[本轮复验](../TESTING.md#第-16-版)，不能代替正式签名产物。
- Google Play 隐私政策须提供可公开访问、不要求登录的链接，并且在应用内可找到该政策；最终应包括开发者/主体联系、访问的数据、用途、共享/留存、用户删除方法、政策更新时间。

### 前台服务声明（specialUse）

- 当前声明目的：在用户主动启用后，持续观察用户选择的应用使用情况，提示长时间使用并维持正在运行的保护状态通知。
- 不能承诺“永久后台运行/永不被系统杀死”；Android/OEM 限制会使前台服务延迟、中断。当前已实现能力及其验证状态以 [`CURRENT_STATUS.md`](../CURRENT_STATUS.md) 和提交时核验的最终发行候选为准；在最终候选与 Gate F 实机证据确认前，不得把“每次恢复时自动准确报告故障”作为已验证能力。
- Play Console 中要解释为何这项任务需要前台服务、任务延迟或中断的实际影响，并提供操作演示视频（由**真实可发行包/模拟器录屏**，不能将静态图冒充视频）。
- `specialUse` 是需 Google Play 审查的类型，不因为项目的 Manifest/CI PASS 就代表获批。
- Google Play 版应维持**无 AccessibilityService 申报**，与实际打包 Manifest 对照。

### Store listing / App content

- 填写 app name、short/full description、分类标签、联系方式、隐私政策 URL、内容分级、目标受众等实际表单；姓名、电话/邮箱不得伪造。
- 官方帮助列明应用名称最多 **30 字符**，简短说明最多 **80 字符**，完整说明最多 **4,000 字符**；商店需要符合要求的图标、实际应用截图和必要预览资源。
- 文案与截图必须体现实际已实现功能。禁止夸大“100% 拦截”“所有设备兼容”“后台绝不失效”“解决沉迷症”等未经支持的主张。见 `STORE_CONTENT_DRAFT.md`。
- 已在独立 Android 16 模拟器录制 Play 服务操作，核验版截图及视频仅本地保存。无视频 URL，未上传 Console 或提交审核。

## 3. 国内渠道合规

- 官方工信部 `工信部信管〔2023〕105号` 规定**在境内从事互联网信息服务的 APP 主办者**按其条款履行 APP 备案；公布备案号、公开备案编号等要求适用时应遵守；网络接入/分发平台需核验。FlowBreak 属纯本地功能是否及如何适用、拟发行渠道所要求的备案范围，应由主办者/渠道按实际部署经营方式正式核对。**不能仅凭离线工具属性就自行断言豁免，也不能擅称已备案。**
- 主办者类型（个人/企业）、实名及注册地址、拟投放平台、应用包名、签名证书、网站/域名/托管及实际分发地区、版权归属等均需发行方确定，形成 `OWNER_REQUIRED` 材料。
- Domestic Accessibility 行为的用途：监听窗口切换事件中的应用包名及必要的窗口类名，在本机保存微信视频号识别派生的布尔值和检测时间戳；在被选目标达到阻断条件时辅助返回桌面，不读页内文本或按键，用户可在设置中拒绝/撤销。PR #33 已合并共享的独立告知与明确选择入口；仍需在最终 Domestic 候选复核呈现和用户主动授权，并按渠道审核，不代表已获商店批准。
- 需要隐私政策公开地址与客服渠道、应用基本信息、权限逐项用途清单、截图/录屏、SDK清单、同主体版权授权及按发行渠道要求准备申请。ICP备案/APP备案编号只有获得确认后才进入 UI 与商店页面，不得预置假号码。
- 无障碍能力与隐私用途以实际 manifest + service 代码为准，最终出包之后复查；Domestic 与 Play 使用不同声明，不互相借用资质。

## 4. 责任与审核阻塞矩阵

| 工作项 | 已完成的无手机工作 | 当前状态 | 下一事件 |
|---|---|---|---|
| 规则/代码对照及申报草案 | 读取现有 Manifest、隐私政策、发行机制；本文件与商店文案 | PREPARED | 非手机的安全/法务复核 |
| Google Play Data safety 草表 | 本地/离端判定准则及可复查清单 | DRAFT_UNVERIFIED | 最终 AAB 网络/SDK证据后人工提交 |
| FGS `specialUse` 说明 | 用途、影响、中英文字幕实录和录制环境 | INTERNAL_DRAFT | 与正式包核对，必要时重录，提供审核可访问的链接，等待 Play 审查 |
| 用户隐私政策 | 政策草稿已写、支持邮箱已由负责人提供 | REVIEW_REQUIRED | 核验邮箱收信，确认发行主体并准备/验证公开政策 URL |
| 网络行为 | 核对 Manifest、运行依赖和[原生入口与扩展](../TESTING.md#第-16-版首次流量)。[第 14 版](../TESTING.md#双渠道运行时观察)两渠道和第 15 版试用包的两个渠道均有非零计数，尚未归因。[旧版非零记录](../TESTING.md#运行时网络观察)仍保留 | FINAL_BINARY_RUNTIME_NETWORK_PENDING | 核对发行安装集的 SDK、操作路径和网络行为 |
| 商店图文 | [双渠道文案](STORE_CONTENT_DRAFT.md)、图标、宣传图、模拟器应用截图和视频 | INTERNAL_DRAFT | 核对授权、最终版本与渠道实际表单，未提交 |
| 国内版无障碍披露 | PR #33 已合并共享的独立告知及明确选择，含窗口类名用途 | IMPLEMENTED_IN_MERGED_SOURCE; final candidate verification pending | 在最终 Domestic 候选核验两个入口及授权路径；不等于国内商店审核批准 |
| APP 备案、主体、版权、资质 | 官方要求与待提交材料清单 | OWNER_REQUIRED | 发行主体/渠道决定并提供真实证据 |
| 商店账号、审核结果 | 无权代替用户核实账号、支付或申请 | NOT_EXECUTED | 发行方授权并完成申报/审批 |

## 5. 官方依据（初次检索于 2026-10-12，2026-12-27 补充）

- [Google Play 目标 API](https://support.google.com/googleplay/android-developer/answer/11926878?hl=en)及[Android 16 行为变更](https://developer.android.com/about/versions/16/behavior-changes-16)。目标 36 已用于两渠道构建，后续仍以实际发行日期和平台要求为准。
- [Android 文件选择器](https://developer.android.com/training/data-storage/shared/documents-files)及[系统备份规则](https://developer.android.com/identity/data/autobackup)。有意导出的文件、系统备份和第三方文件同步分别核对。

- Google Play Data safety 规则：https://support.google.com/googleplay/android-developer/answer/10787469?hl=en
- Google Play User Data / privacy policy：https://support.google.com/googleplay/android-developer/answer/10144311?hl=en
- Google Play FGS 声明：https://support.google.com/googleplay/android-developer/answer/13392821?hl=en
- Android `specialUse` 类别与 subtype：https://developer.android.com/develop/background-work/services/fgs/service-types
- Google Play Accessibility 说明：https://support.google.com/googleplay/android-developer/answer/10964491?hl=en
- Google Play 上架字段/限制：https://support.google.com/googleplay/android-developer/answer/9859152?hl=zh-Hans
- Google Play 截图/图标资源：https://support.google.com/googleplay/android-developer/answer/9866151?hl=en
- 工信部 APP 备案官方通知：https://www.miit.gov.cn/jgsj/xgj/wjfb/art/2023/art_dd783a581c9644a4aee10afa582811db.html

**裁决：`GATE_H_DOCUMENTATION = PREPARED`; `GATE_H_STORE_APPROVAL = NOT_EXECUTED`; `GATE_H = PENDING`.** 不应将审查准备、代码检查或政策研究等同于发行许可。
