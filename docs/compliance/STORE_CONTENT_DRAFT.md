# FlowBreak 双渠道商品介绍与审核材料

**内部核验稿 · 2026-12-29 · 未上传、未提交、未获批准。** 当前工程包为第 17 版。旧商店候选图和操作视频来自第 14 版 `cc065f5`，不覆盖新入口。上架前应按实际版本重录。第 11 至 13 版只留作内部记录。使用前核对最终版、开发者信息及实际平台要求。版本号由渠道构建决定，不能把工程版本号填进正式上架材料。

支持邮箱由负责人指定为 `15015091629@163.com`，未验证收发。公开隐私政策网页尚未部署。第 14 版两个渠道均在首次引导时出现过[未归因流量](../TESTING.md#双渠道运行时观察)，第 15 版[另测原生页和完整功能](../TESTING.md#第-15-版首次流量)，试用包在 Play 版首次打开完整功能、国内版离线使用完整功能后联网重开时分别出现过未归因流量。第 16 版[分开检查日常流程与扩展](../TESTING.md#第-16-版首次流量)。第 17 版在 [Android 13 的原生流程](../TESTING.md#第-17-版在-android-13-的两次选择)与 [Android 16 的扩展操作](../TESTING.md#第-17-版在-android-16-的原生和扩展流量)均未复现，仍无法排除历史风险。`ACCESS_NETWORK_STATE` 用于判断进入扩展时的计费风险，仅在本地展示本应用流量。暂不承诺「完全离线」或「绝无网络传输」。另见[拟公开政策](PRIVACY_PUBLICATION_DRAFT.md)和[国内渠道办理指南](DOMESTIC_PUBLISHING_GUIDE.md)。

## 1. Google Play 商品详情（待发行方选定默认语言）

**App name（≤30 字符）：** FlowBreak

**短说明（≤80 字符）**　给容易刷过头的应用设个限额，留几分钟休息，再看看这周的变化。

**完整说明草稿**

本来只想看两分钟，回过神却刷了半小时？选几个你想少用的应用，给它们一起设个连续使用限额。FlowBreak 会在接近限额、到达限额时提醒你。继续使用一段时间后，屏幕上会出现休息入口。

- 从一小段自由休息开始。看远处、跟着光圈呼吸，或者轻轻松松肩。无需授权，结束后可以选择记下来。
- 选标准或严格时，先看到已用多久，到了限额再选休息或收尾，最后才暂停访问。选择标准后，锁屏或离开所选应用满设定时长，系统记录完整就会重新计时。严格模式需要开始引导并确认完成。
- 临时有事时，如果已开启紧急使用，每天可以长按一次，获得 5 分钟使用时间。首页可随时暂停保护。
- 查看本机的使用趋势、休息记录，留下一天的感受。无须注册账号，换手机时可手动保存并导入备份。备份文件未加密，请妥善保管。
- 自己决定是否授权。只提醒需要使用情况访问与通知，在所选应用用满限额时提示一次。标准和严格需要使用情况访问和悬浮窗，通知可选。各模式均可从首页暂停。

保护依赖系统提供的使用记录和后台运行条件，提醒或阻断可能延迟或中断。vivo 与 iQOO 只能试用自动提醒，暂不支持自动拦截。部分旧设备要更新系统 WebView 才能打开扩展功能。FlowBreak 用于日常自我管理，不提供医疗诊断或治疗。

**不得直接发布的附加保证**：不写“所有安卓设备”、“不可绕过”、“毫秒级精准”、“解决手机成瘾”、“系统后台无法关闭”、“100% 保护”等描述。禁止展示尚未通过真机验证的微信视频号能力为普适能力。

## 2. 国内渠道商品详情

**应用名：** FlowBreak

**一句话说明**　少刷一会儿，给眼睛和身体留几分钟。

**详情简介**

自由休息无需授权。只提醒在到时发通知，一点就可以歇两分钟。需要拦截时，在支持的手机上选出容易让你忘记时间的应用，给它们设置共用的连续使用限额。先轻提醒，再让你选择休息或收尾，最后才暂停。标准模式可凭完整的系统记录认可自然休息。严格模式需要引导休息，到时确认，下一轮从零开始。你可以随时暂停保护。

在统计页回看每天的使用变化和休息次数。数据保存在本机，无须注册。换机可用私人备份文件，恢复后自行检查应用、授权并开启保护。保护效果受系统限制，提醒或阻断可能延迟。vivo 与 iQOO 可试用只提醒，暂不支持自动拦截。

**权限提示：**
使用情况访问用于识别所选应用与前台时间；悬浮窗用于显示阻断界面；通知及前台服务用于展示运行状态和到时提醒。只提醒需要通知，无需悬浮窗和无障碍。**仅国内版**提供可选“无障碍强阻断”辅助功能：经用户单独知情后，通过窗口切换事件中的应用包名及必要的窗口类名识别目标应用，在阻断条件触发时返回桌面；不会读取或保存页面正文、聊天内容、输入文本。该功能可拒绝，也可在系统设置中随时关闭。实际保护效果取决于手机系统权限与后台限制。

国内渠道最终描述须在法律与应用商店审核要求下审定，不含编造的备案号、版权登记、政府背书或医疗功效。

## 3. Google Play FGS `specialUse` 填报说明草案

**Use case:** A user-configured, persistent digital well-being reminder that observes foreground durations of apps selected by the user (with Usage Access) and presents a visible ongoing status notification while protection is enabled. The foreground task is necessary to deliver timely reminders and screen-blocking cues that depend on changing foreground app activity. The current source is designed to keep product usage data on-device and does not implement uploading it to a FlowBreak backend. This is a source-level statement only: do not submit it as a verified final-binary/network claim until the exact release candidate's merged manifest, SDK/dependency inventory, and runtime network behavior have been reviewed.

**Why does deferring the task matter?** Delaying the task may make a configured time threshold or reminder late or miss it entirely; the on-screen promise must reflect actual detection ability. Delaying tasks is not a critical safety hazard and should not be described as an emergency use case.

**What happens if interrupted?** Android/OEM restrictions can delay or suspend monitoring, so reminders and blocking may be late or unavailable. Check the implementation and verification state in [`CURRENT_STATUS.md`](../CURRENT_STATUS.md) against the exact release candidate before making runtime-health claims. Real-device validation is separate from source review and automated checks; until the final candidate has been independently reviewed and the required device evidence recorded, do not claim that reopening the app always diagnoses or immediately reports every degraded state. Never claim monitoring continued when the OS suspended execution.

**User initiated and perceptible:** The user explicitly selects targets and enables protection; the ongoing foreground notification indicates that monitoring is active. Revoking usage/overlay privileges removes necessary protection capabilities; user-visible status must be accurate.

**Video evidence — internal review only.** Local file `Play-FGS-cc065f5.mp4` (2 min 53 s, silent, Chinese and English captions). Captured on Android 16 in an isolated emulator with Play trial 14 (`cc065f5`), using Clock as the only selected app. The recording omits waiting periods. It explicitly identifies the emulator restart between the blocking prompt and the break sequence. The clip shows permissions, user initiation, an ongoing notification, both reminders, the blocking overlay, an interrupted rest, retry and confirmed completion, then pausing the service and the notification disappearing. It does not demonstrate OEM background survival or a signed production build. Review against the final build, replace any outdated footage and supply a reviewer-accessible link before submitting. No video URL has been published.

FGS subtype manifest currently says “健康提醒：监控连续使用时长”; no corresponding Play policy approval has been issued. Play variant does not request AccessibilityService.

## 4. Domestic 无障碍单独告知与操作核对

**标题**　开启无障碍强阻断前，请了解用途

**应用内原文**

> 这是国内版的可选功能。启用后，FlowBreak 通过 Android 无障碍服务监听窗口切换事件中的应用包名，以及识别特定页面所需的窗口类名。
>
> 遇到微信窗口时，本机会保存“是否为视频号页面”的判断值及最近检测时间，用于短时间内的目标识别。仅在命中你选定的受限应用且达到阻断条件时，尝试返回桌面并显示阻断提示。
>
> 不会读取、保存或上传页面文字、聊天内容或输入内容。你可以拒绝，也可以随时从 Android 系统设置关闭，基础保护仍可使用。具体效果受系统与设备后台限制影响。

**确认按钮：** 「我理解，前往系统设置」 / 「暂不开启」。必须在用户主动确认后打开系统设置；不得预勾选、静默开启或用隐私政策链接代替此项告知。此项只是披露/用户选择，不会绕过 Android 系统的无障碍权限界面。

**Play 渠道：** 不显示国内版无障碍开关或相应功能宣传，不在包中声明无障碍 service。

## 5. 素材与上架前复核

第 14 版试用包旁的「上架准备」目录保留了当时的离线预览。第 17 版原生设置、提醒、暂停和休息请使用对应版本的界面预览，旧版材料只供参考。只向审核人员提交相应渠道内容。应用中没有使用真实参与者的数据。测试目标为模拟器时钟，截图中的记录只代表这次操作，不得作为用户效果宣传。

| 本地材料 | 内容和限制 |
|---|---|
| `icon-512.png` | 512 × 512 RGBA PNG，来自品牌母版，不预裁圆角 |
| `feature-1024x500.png` | 1024 × 500 RGB PNG，来自应用森林背景与原始图标 |
| 两渠道各自的手机截图 | Android 16 模拟器，1080 × 1920，首页、休息、限额、统计等。按渠道选择 2–8 张，建议至少 4 张，禁止混用国内无障碍内容 |
| 国内单独告知截图 | 仅供核验选择、拒绝与系统设置入口，不表示已授权或获批 |
| 前台服务演示 | 见第 3 节。供 Play 审核准备，非公开广告片 |

配图命令见[品牌说明](../BRAND.md)。提交前复核[图形规范](https://support.google.com/googleplay/android-developer/answer/9866151?hl=en)、[前台服务声明](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en)与拟投放国内商店要求。如果正式版本、权限或交互不同，重新拍摄。

**可选更新说明**　限额到了，可以马上休息，也可以用剩下的时间收尾。新加入自然休息、呼吸光圈和肩颈放松图示。首页和本机记录会告诉你，有几次在拦截前就停了下来。

## 6. 发行方补充字段（不得使用测试占位信息提交）

- 发布主体法定名称/类型/地区：**未提供**。
- 面向公众的支持邮箱：**负责人已提供** — `15015091629@163.com`；尚未执行收发验证，不据此推断手机号、商店账号或主体身份。
- 公开隐私政策 HTTPS 地址：**未配置/未部署**；是网页地址，不是个人住址，可先评估静态托管。
- 备案编号、APP 主办者、版权归属或授权：**未提供 / 待发行条件核验**。
- 商店账号所有权、发行地区和具体渠道：**未核实**。
- 第 14 版的工程截图与审核视频已在本地制作，另有 28 张模拟器原始画面与 93 张浏览器预览。以上仅供历史对照，不能代表第 17 版。正式提交前请用最终安装版本核对截图与录像，完成托管和渠道审核。

若任何一项依照对应渠道为硬性要求而缺失，`GATE_H=BLOCKED_OWNER_ACTION`，不允许签署“可上架”。

**官方字段限制：** https://support.google.com/googleplay/android-developer/answer/9859152?hl=zh-Hans
