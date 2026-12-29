# KNOWN_ISSUES — 已知问题与缺陷

> 所有未解决问题统一登记在这里。缺陷只有在修复合入且相关验证通过后才能从 OPEN 转为 RESOLVED；OEM/运行时行为须提供对应真机证据，偏好默认值等可隔离验证的逻辑可由 JVM 回归与定向 AVD 证据覆盖。文档整理不得改变缺陷状态。平台边界可以使用单独的 `MITIGATED_ACCEPTED_PLATFORM_LIMITATION` 语义，但不等同于 RESOLVED。
> 
> - **Bug ID 唯一性**：一个 ID 在整个项目生命周期只能代表一个缺陷，禁止复用。已解决项保留原 ID 与完整历史，不删除。
> - **证据存储**：设备原始证据不入 Git 仓库，由测试工作区外部保存；下文 Evidence 中的 External device evidence: 路径为测试工作区报告名。
> - **状态语义**：RESOLVED 的判定标准 = 修复已合入 + 相关验证通过（附复测日期与适配该行为类型的证据）。`MITIGATED_ACCEPTED_PLATFORM_LIMITATION` 表示原始失败与严重性仍然有效、根因未必消除、已实现的缓解措施可降低或恢复影响、残余行为明确排除在当前支持保证之外，且是否阻塞发布由修订后的支持范围决定；它不重新定义 RESOLVED。`OPEN_NON_BLOCKING_V1_1_0` 表示问题仍保持 OPEN、未声称已解决，但当前证据与支持范围不使其成为 v1.1.0 release blocker。非阻塞的兼容性观察使用 `COMPAT-xxx` 编号，状态为 OPEN OBSERVATION，不得在无真实用户可见失败证据时升级为 P1/P2。
> 历史 Bug 不删除；已解决项保留在下方「Resolved」区。

## 缺陷格式

| 字段 | 说明 |
| ---- | ---- |
| ID | `FB-<severity>-<seq>`（缺陷）/ `COMPAT-xxx`（兼容性观察） |
| Severity | P0（最高严重级，当前为 0）/ P1（核心保护失效）/ P2（一致性/体验）/ P1候选 / NON-BLOCKING COMPATIBILITY OBSERVATION |
| Status | OPEN / RESOLVED（附复测日期与证据）/ OPEN OBSERVATION / MITIGATED_ACCEPTED_PLATFORM_LIMITATION / OPEN_NON_BLOCKING_V1_1_0 |
| Affected version/SHA | 复现时的代码基线 |
| Environment | 设备/系统/渠道 |
| Observed | 现象 |
| Expected | 目标产品语义（以 `PRODUCT.md` 为准） |
| Evidence | 证据位置 |
| Suspected root cause | 根因判断 |
| Next action | 下一步 |

## Open

> Redmi R1–R4 复测后，原 `FB-P1-01/02/03`、`FB-P2-01` 全部 RESOLVED；`FB-P1-05` 仍开放，并在 v1.1.0 被明确纳入 vivo/iQOO fail-closed 支持边界。Issue #28 / `FB-P1-08` 也仍为 OPEN，阻塞 Gate F。

### FB-P1-08 Protection Integrity can report active while required runtime capability is absent

- Severity：**P1（supported-scope 核心保护完整性）**
- Status：**OPEN_SUPPORTED_SCOPE_RELEASE_BLOCKER**；GitHub [Issue #28](https://github.com/guo6x/flowbreak/issues/28) 当前仍 OPEN，`GATE_F=FAIL`。
- Affected version/SHA：2026-10-25 找到并复核后继的 2026-09-14 最终报告及保存的安装 APK：源码 `48aaf6a77ca6bae9f17f19e0210f5af3af745126`，Domestic `1.1.0 / 1001000`，APK SHA-256 `ff7225de9626ab20d29dade1fecdbc20b09917ae73f846a550338baad4e7f2c2`。本轮独立复算保存 APK 的哈希并读取包内 provenance，与报告一致；不再沿用仅凭早期摘要的“身份均未记录”结论。它仍不是当前候选的设备验收。
- Environment：上述最终报告记录 Xiaomi Redmi Note 13 Pro 5G（2312DRA50C）/ Android 16 / SDK 36 / HyperOS `OS3.0.306.0.WNRCNXM`。报告记录同证书覆盖安装及数据保留；本轮未操作设备或生产签名，也没有重新认证安装过程。
- Observed（设备摘要）：Bilibili 前台约 33 秒后，REST 界面仍显示倒计时。摘要中没有同时保存的原生持久状态、服务 tick、前台分类器或取消判定证据，因此无法判定当时是原生休息状态未取消，还是原生状态已变化而 Web 页面显示过期。此观察保留为真实设备失败，不将其解释成已确定的 native `cancelRest` 失败。
- Investigation（2026-10-25）：后继报告确认约 33 秒 Bilibili 前台及返回时 REST 倒计时仍在，真实失败不变。配套根因审计指出，当时 `recordTick` 位于 paused-REST 分支之后，因此既有 detector/classifier 计数不覆盖失败路径；最大 45,811ms gap 没有同时绑定测试窗和服务代际，不能据此把原因归于 OEM 调度或某一内部层。本轮设置适配/自动化不构成根因已修复或 Gate F 关闭的证据。
- 2026-12-27 第 7 版 `9174bad` 把核对延伸到完成提交，覆盖多次短访问、数据恢复和页面重新进入。Android 16（API 36）模拟器上，暂停保护后手动休息，使用受限的时钟应用约 33 秒。约 7、16、33 秒采样都为 `IDLE`，中断标识与本次休息相符，首页显示原因。前序构建也有正常中断的样本，另测归零后未确认再次使用，以及页面进程重建时的提示。见 [模拟器记录](TESTING.md#第-10-版模拟器实测)。这组数据不覆盖红米、哔哩哔哩或 HyperOS 调度。
- 第 8 版 `12439b0` 在另一台同版本模拟器上以保护开启状态验证。休息时进入受限应用，在约 7、16、33 秒均已持久化中断，回到首页有原因，窗口和完成次数均为 0。本轮没有操作真实手机，仍需保留 #28。
- 第 10 版 `92a469e` 重测单次持续和两次短访问。国内版模拟器在第 7、16、33 秒都已中断，跨两个应用也能累计中断。补齐了第 9 版在中断时少记的当次区间。没有复测 Redmi，未证明真实设备上的历史故障原因。
- 第 11 版补充运行自检和服务恢复，区分有心跳但时长停滞、记录保存失败及暂时无法判断。修复同一中断后的首次重试。见[本次模拟器与自动化记录](TESTING.md#第-14-版)。这些结果不能确认原 Redmi 故障的因果关系。
- Additional code-audit findings in Issue #28（仍须在最终候选验证，不代表设备根因已定位）：必要的 Usage Access / Overlay 缺失时，保护状态 UI 与实际运行能力可能不一致；实时 UsageEvents 查询失败可能继续沿用旧前台包名；Domestic 无障碍在监控关闭后可能依赖过期的持久 `BLOCKED` 状态继续执行。无障碍是可选能力，缺失时应如实降级，不能因它缺失而禁用所有保护。通知、电池优化豁免与 OEM 自启动不是新增硬性前置条件。
- Expected：遵守 **UI promise ≤ actual protection capability**。缺少硬性权限或当前原生运行能力时，不显示“保护有效”，不沿用过期前台状态累计使用；停止监控后 Domestic 无障碍不得继续依靠旧状态执行强阻断。恢复能力时只能按可验证、无虚构时长的路径恢复。
- Evidence：[Issue #28](https://github.com/guo6x/flowbreak/issues/28)；External device evidence: `D:\AI_code\flowbreak-device-evidence\pr29-fb-p1-08-device-revalidation-2026-09-13\PR29_FB_P1_08_DEVICE_REVALIDATION_FINAL_REPORT.txt`、同目录 `PR29_FB_P1_08_CUMULATIVE_CHEAT_ROOT_CAUSE_REPORT.txt` 与 `installed-after-exact-head.apk`。当前没有新的真实设备复测，也没有证据关闭该问题。
- **休息中断提示重复**。第 15 版中间包 `8616a14` 曾在 Android 13 同一次中断后五次重新展示提示。`99e9db2` 将提示标记绑定原生中断会话，默认入口和返回计时页两条路径均有回归。模拟器上两次新中断各出现一次，四次重新打开均无重复。详见[复查](TESTING.md#中断提示与重新打开)。不改变旧的计时判断或本缺陷状态。
- **服务仍在、使用权限失效**。第 15 版交付国内 APK 在 Android 16 模拟器撤销使用情况访问。服务和心跳都在，页面显示降级，时钟不累计。恢复授权后重新计时，手动暂停后服务退出。详见[权限实测](TESTING.md#自然计时和单次放行)。这些情况不同于历史 Redmi 失败场景。
- 第 15 版 `f0f7672` 的 Play 版在 Android 16 从时钟前台约 7.9 秒起已见中断记录，国内版在 Android 13 模拟进程停顿后约 36.38 秒首次取样也读到同一轮中断。中间源码 `8616a14` 的国内版在 Android 13 模拟停顿后，从时钟前台起约 36.11 秒首次读取，也已中断。均保持监控暂停，未增加访问时间。见[人工停顿复查](TESTING.md#android-13-人工停顿复查)。
- 第 16 版[交付国内包](TESTING.md#第-16-版交付包复测)在 Android 11 模拟器从第 15 版升级。达到阻断后开始休息，再切回时钟，7.5 秒后读取到同轮中断、无访问窗口。重新休息到 0:00 仍未放行，点完成才获得 10 分钟。[中间包](TESTING.md#第-16-版升级与-android-13)在 Android 13 模拟器上手动暂停应用进程，时钟前台约 33.66 秒，恢复后也读取到中断。仅证明这些有记录的场景，没有复现历史 Redmi 的完整运行条件。
- 第 17 版[覆盖升级复测](TESTING.md#第-17-版在-android-11-的覆盖升级与严格模式)中，暂停页短按紧急不放行，引导中切回时钟使本轮中断。重新开始完成后回到桌面，下一轮从零开始，没有普通休息附赠的 10 分钟。真实 Redmi 的历史失败仍未复验。
- Next action：若要关闭 Gate F，需在实际运行兼容候选的获授权真机上，把源码/构建产物/安装包身份绑定起来，并同步记录最小化原生 REST/session 状态与前台分类结果；隐私边界见[设备验收交接](FB-P1-08-FINAL-DEVICE-HANDOFF.md)。AVD 与模拟 UsageEvents 仅覆盖可控自动化，不计为真机通过。负责人已于 2026-10-25 取消固定 24 小时验收，改由日常使用反馈，不要求连续时长任务；该决定不改变缺陷状态。

### FB-P1-05 vivo/iQOO native tick path may fail to accumulate foreground usage

- Severity：**P1（核心保护失效）**
- Status：**OPEN — UNSUPPORTED IN V1.1.0**（本次变更不修复根因，也不将其标记为 RESOLVED）
- Affected version/SHA：`d61d2439c3cbc7b347b7af483916670e35c08805`
- Environment：vivo iQOO V2073A / OriginOS 13.5 / Android 13 (SDK 33) / Domestic final-production-signed APK
- Observed：B站实际包名 `tv.danmaku.bili` 已被选择为目标应用，FlowForegroundService 保持存活且设备当前前台为 B站；持续使用约 92.4 秒后，仪表盘仍显示连续使用 0 分钟。历史材料没有同期原始 native `sessionSeconds` 或逐 tick 状态值，不能把显示的 0 分钟等同于原始毫秒计数为 0。
- Expected：在受支持设备上，连续目标应用前台 tick 应推动 `BlockStateMachine.getSessionMs()` 增长，并按既有阈值进入递进状态。v1.1.0 对 vivo/iQOO 不启动保护，不把“已开启”显示为可用保护。
- Suspected root cause：仍未判定。2026-10-25 重新核对后继原始材料：主线程时期曾捕获 122,128ms 监控调度间隙；PR #19 移到 worker 后，后续因果审计仍找到 124,574ms / 100,635ms 大间隙。但两次 Bilibili 窗口缺绝对起止锚点，不能把 retained tick 的 self/non-target、session 增长和 gap 归到同一真实窗口。最终因果裁定仍为 `INSUFFICIENT_EVIDENCE_FOR_CAUSAL_ORDERING`；不能声称“仅调度”或“仅分类器”已是唯一根因，也不能忽略自身包名来制造计时增长。
- Investigation and boundary (2026-10-25)：本轮调查已完成，但根因未定位。没有“删除一条设备拒绝规则即可安全兼容”的证据；不得移除 vivo/iQOO fail-closed、不得宣称兼容或 RESOLVED。v1.1.0 仍不支持 vivo/iQOO runtime，已有拒绝行为是当前明确的安全边界。
- 第 16 版提供独立的「只提醒」。在 Android 13 模拟器分别替换制造商和品牌后，vivo 路径发出过到时通知。iQOO 路径能在 111 秒空档后按系统切换记录核对，150 秒无记录的空档没有补计。原生拦截、受保护休息和强阻断仍受限。未接入 OriginOS 云真机，不能据此判定后台保活或拦截已经恢复。见[只提醒实测](TESTING.md#第-16-版-vivo-与-iqoo-自动提醒)。
- 第 17 版补充通知进入自由休息、提醒后停下和主动记录。自动提醒仍受系统调度影响。没有恢复 vivo / iQOO 自动拦截，不要求额外权限解锁。[第 17 版模拟记录](TESTING.md#第-17-版的-vivo-与-iqoo-提醒路径)。
- 第 18 版在 Android 13 模拟器上[同机复现并修复一种漏提醒](TESTING.md#第-18-版的漏提醒对照)。进程停顿超过 180 秒后，若有刚进入所选应用的可靠证据，可从恢复时重新计时。系统持续限制后台或缺少切换记录时仍可能漏发。此轮使用通用镜像，未测试 OriginOS，也未解除自动拦截限制。
- 2026-12-28 候选提供独立计时、系统应用限额指引和后台自检。制造商或品牌命中即可识别。保护服务、系统恢复及手动请求均保留限制。合成回放中的可核对区间不能补全旧机时间线，独立检查也不能据以解除限制。两个[模拟品牌测试包](TESTING.md#vivo-与-iqoo-的模拟范围)分别验证品牌和制造商。国内品牌模拟包人工暂停约 100 秒后，中间包显示 101.4 秒未采样，中间包 `8616a14` 对应的模拟包显示 102.6 秒。交付源码 `99e9db2` 再测两个模拟品牌，入口及权限行为正常，国内模拟包人工停顿后显示 102.2 秒未采样。仅为模拟结果。
- Next action：保持 OPEN 与 fail-closed。若将来重新评估支持，必须作为独立兼容性工作重新取得可归因的逐 tick 证据并完成对应设备验收；S6–S13 本轮未执行，不以代码审查或模拟测试替代。
- Evidence：External device evidence: `D:\AI_code\flowbreak-device-evidence\iqoo-signed-sanity\2026-09-07-live-disambiguation-retry-2\sanity-report.md`
- 后继因果证据：External device evidence: `D:\AI_code\flowbreak-device-evidence\iqoo-signed-sanity\2026-09-08-final-root-cause\root-cause.txt`、`D:\AI_code\flowbreak-device-evidence\iqoo-signed-sanity\2026-09-08-worker-loop-fix\FB_P1_05_CAUSAL_TIMELINE_REPORT.md`。后继审计优先于早期单层归因；本次只读复核不增加新的设备 PASS。
- 2026-09-08 v1.1.0 final-scope acceptance：PR #20 已合入 master；最终签名 Domestic APK 通过 `adb install -r` 覆盖安装，未清除数据。iQOO 上 `unsupportedDevice=true`、`protectionRuntimeAvailable=false`，启动保护入口保持禁用并显示不支持原因；诊断未检测到保护服务心跳，未观察到活动保护 FGS。启用 Accessibility 后，B 站 `tv.danmaku.bili` 在短时检查中保持可用，未观察到 HOME、`BlockedTargetBanner` 或 `BlockActivity`。本次按范围未执行 S6–S13，因此不改变该问题的 OPEN 状态。
- Final-scope evidence：External device evidence: `D:\AI_code\flowbreak-device-evidence\iqoo-signed-sanity\2026-09-08-final-scope-acceptance\`

### COMPAT-001 HyperOS may reject best-effort BlockActivity background launch

- Severity：**NON-BLOCKING / COMPATIBILITY OBSERVATION**（不是产品缺陷，不是 P1/P2）
- Status：**OPEN OBSERVATION**
- Environment：Redmi Note 13 Pro 5G / Android 16 / HyperOS 3.0 / domestic debug APK（com.flowbreak.app.cn）
- Observed：`tryStartBlockActivity(...)` 尽力而为路径在 HyperOS 上仍可能被「后台弹出界面」限制拒绝（2026-08-14 R3 轮次 logcat 记录 4 条 `MIUILOG- Permission Denied Activity` 系统级记录）。
- Impact（无用户可见失败）：强阻断核心行为已 PASS——Accessibility 立即执行 HOME、`TYPE_ACCESSIBILITY_OVERLAY` 顶部横幅可见且含「开始休息」入口、横幅单实例不堆叠、非目标应用正常使用、无全手机锁死、连续三次重进目标应用均继续阻断；核心强阻断**不依赖** BlockActivity 成功启动（修复 `3600d97`）。
- Next action：多 OEM 矩阵中决定：删除 `tryStartBlockActivity` / OEM 条件化 / 继续作为 best-effort compatibility path。**不要**在无真实用户可见失败证据时升级为新的 P1/P2。
- Evidence：External device evidence: `reports/R1-R4-retest-2026-08-14.md`（R3）、`reports/T38-strong-blocking.md`（§3 历史）

### 工程候选观察

- **第 18 版**减少重复创建首页、静态插画重绘和隐藏时的动画回调。Android 13 模拟器的[同机对照](TESTING.md#第-18-版的-android-13-耗时)中，首帧中位数稍短，完整绘制和滚动未改善。从首页打开「本机记录」时发生 1 次失焦事件超时（5,177 ms）。主线程栈取自恢复之后，不能确认根因。长帧、无响应与扩展流量风险继续保留。
- **第 17 版**。在 Android 13 模拟器上复现并修正了系统横幅遮住第一层提示的问题。浮层可见时降低通知打扰，覆盖失败时仍可通知。首屏、滚动与动画仍有长帧。Android 16 模拟器上确认进入两个渠道的扩展，281 秒内未见应用收发，不能关闭历史流量风险。详见[第 17 版记录](TESTING.md#第-17-版)。
- **第 16 版日常路径与扩展需分开判断**。中间包在两台新系统上[轮换先开扩展的渠道](TESTING.md#第-16-版首次流量)，原生窗口内两渠道读数为零，确认后先开的分别记入 2,872,329 和 2,864,820 字节接收量。交付包在另一台先开 Play 扩展时也出现 2,867,756 字节。[单独请求字体](TESTING.md#第-16-版扩展流量与独立字体对照)复现同量级计数，支持系统代取表情字体的解释。通信载荷与目的地未确认，不能承诺扩展零流量。
- **第 16 版 Android 13 冷启动仍有长帧**。[同一配置](TESTING.md#第-16-版启动耗时)五次启动至完整绘制报告的中位数从 2,572 降至 770 毫秒。最终国内包在[另一台模拟器](TESTING.md#第-16-版交付包复测)五次中位数为 735 毫秒，最长启动帧 667.5 毫秒。部分页面在主机渲染模式下抓屏异常，同设备切换软件渲染未重现。保留显示与慢帧问题，不能推断所有机型流畅。

第 15 版把首次打开、完整功能和升级分开观察。新数据与旧失败的对照见[本轮实测](TESTING.md#第-15-版)。下列历史非零流量、慢帧和无响应记录仍保留。

- **第 15 版首次流量尚未消除**。`99e9db2` 在计费模拟网络退回独立计时、做后台检查，237 秒内两个渠道均未观察到收发。另两台全新模拟器直接打开完整功能，国内先开时两边均为零，Play 先开时系统把接收 2,865,062 字节、发送 18,977 字节计给了 Play。另在断网打开完整功能、恢复网络后重开时，国内版也被计入接收 2,860,966 字节、发送 17,562 字节。不同系统和启动顺序的结果不能相互抵消。建议先用本地计时，连非计费 Wi-Fi 后再打开完整功能。
- **中间包的对照结果**。`8616a14` 在两台全新 Android 16 模拟器上都未读到应用无响应或崩溃，系统有其他异常。国内版先开的一台，Play UID 后续接收 2,872,369 字节，发送 20,960 字节。另一台 Play 先开，两边均未观察到流量。不能据此确定来源，亦不能据此保证启动流畅。见[首次流量](TESTING.md#第-15-版首次流量)。
- **第 15 版中间包在同次检查复现无响应和流量**。`f0f7672`、全新 API 36 Google Play 模拟器。先开国内版，后开 Play。Play 进入完整功能后系统记录一次失去焦点事件超时 5001 毫秒，后续 Play UID 接收 2,872,330 字节、发送 15,478 字节。两个问题发生时间接近，未证明因果。后续改用 [AndroidX 异步准备](https://developer.android.com/develop/ui/views/layout/webapps/optimize-webview-startup)，首次主动加载时对可能计费的网络先询问。不能取消已发起的系统工作或保证所有设备不再卡顿。详情见[启动](TESTING.md#第-15-版启动耗时)和[流量](TESTING.md#第-15-版首次流量)。

- **旧系统网页内核**。最低安装版本 Android 7.0。API 24 默认镜像的 WebView 52 无法执行扩展页面。第 16 版仍能从原生首页设置限额、累计用时及发出通知。扩展出现更新说明时，按系统返回键会显示独立计时，再点「关闭」可回到首页。第 15 版在 API 30 的 WebView 83 适配后也能进入完整界面。需区分内核和系统版本，不鼓励安装来历不明的内核或清数据。
- **时间回拨后错计前台**。第 11 版在 Android 13 模拟器把时钟应用切到后台后，仍在 FlowBreak 和桌面累计时钟用时。第 12 版重置指向未来的 UsageEvents 游标和旧前台，重新读取系统历史，同时修正持久化心跳。第 14 版在同一模拟器复测，切出时钟后三次读取用时未再增加。无法重建的历史误差不自动改写。与 Redmi 旧问题的关系未知。见[调时回归](TESTING.md#调时与前台归属)。
- **休息中断后首次点击失效**。第 11 版开发过程在 API 30 复现。旧休息路由拒绝新的阻断入口。现强制匹配中断会话，并在 API 30、33、36 上观察到单击产生新会话。该改动留在候选分支。
- **第 15 版启动仍可能卡顿**。`99e9db2` 在同一 Android 13 模拟器启动和快退共 13 次，8 张常规画面正确，未见应用无响应或崩溃。未配置入口就绪中位数约 1.06 秒，完整首页约 3 秒。完整首页常规和快速返回各见约 0.8 秒长帧，单独录制系统跟踪时出现约 1.2 秒长帧。不能声称全面提速或消除卡顿。
- **Android 13 屏幕复查**。`8616a14` 首轮两张国内版冷启动截图为旧页面或白色，另一次跟踪也有旧画面。切换渲染方式再复原后，5 次完整首页和 3 次统计切换未复现。未能判定是画面问题还是模拟器截屏问题，不能将就绪事件视为画面验收。详见[启动与窗口检查](TESTING.md#第-15-版启动耗时)。
- **启动和帧耗时**。第 12 版在 Android 13 软件渲染模拟器启动并快速回桌面，两次因丢失焦点事件超时被系统判定无响应。第 13 版在构建时生成插画，简化卡片阴影。第 14 版三次快速返回未见新的无响应记录，另一次停留前台观察到最长约 11.3 秒的慢帧，仍可能卡顿。应用窗口出现不代表首屏已可交互。仍需留意旧 WebView 和低性能机型。第 15 版中间包 `8616a14` 在 Android 13 软件渲染环境仍有 1467.6 毫秒长帧，首个就绪报告最慢 4361 毫秒。第 15 版中间包 `f0f7672` [同机对照](TESTING.md#第-15-版启动耗时)中，原生入口可跳过首次网页渲染。完整首页仍有一次 4675 毫秒才报告就绪，快退最长有效帧 1468.2 毫秒，尚未证明所有环境下都流畅。
- **第 14 版两个渠道及部分旧包出现非零 UID 流量**。Android 16 全新模拟器首次打开 Play 版时，尚未授权或选择应用，已观察到接收 2,872,369 字节、发送 16,650 字节。另一台新机先打开国内版，接收 2,865,261 字节、发送 18,466 字节。两包都没有联网权限。无 FlowBreak 的本地网页对照也出现同类计数。第 11 版两渠道的 33 个零计数样本仅代表当时窗口。来源、内容和目的地未确认，不能推断发生数据上传或没有联网。见[运行时观察](TESTING.md#双渠道运行时观察)，跟进 [#40](https://github.com/guo6x/flowbreak/issues/40)。

## Platform limitations

### FB-P1-07 / PLATFORM-EXEC-001 OEM/Android execution suspension can delay real-time enforcement

- Severity：**P1（原始 supported-scope 核心保护失效）**
- Status：**MITIGATED_ACCEPTED_PLATFORM_LIMITATION**
- Release blocking：**NO — under the documented v1.1.0 supported scope**
- Original evidence：supported Redmi 设备上约 `500241ms` 的 monitor execution gap；目标应用持续前台；未及时进入 BLOCKED，未及时显示 overlay，也没有及时产生 `block_attempt`。原始失败仍然有效。
- Root cause boundary：scheduler/process/worker suspension 的具体原因没有被证明或消除。PR #26 不声称修复 HyperOS/Android execution suspension。
- Mitigation：已验证的 UsageEvents historical reconciliation、machine-session recovery、target usage recovery、GRACE/reset replay correctness、RESTING cheat recovery、5–10s live fallback、bounded publication safety tail，以及 stale REST completion precommit guard。
- Residual：当 FlowBreak 没有获得执行时间时，无法执行实时 overlay 或状态迁移。该残余行为不是单纯的「10s tail uncertainty」。
- Evidence interpretation：healthy-runtime E2、execution-gap recovery 与 Test A accounting precision 必须分别报告；Test A accounting precision = **INCONCLUSIVE**。
- Evidence：External device evidence: `D:\AI_code\flowbreak-device-evidence\redmi-fb-p1-07\2026-09-11-final-revalidation\gap-result.txt`

### FB-P2-02 使用时长写入与恢复位置不同步

- **P2 · 已缓解，保留平台边界（2026-12-27）**。旧实现分别推进 Room 增量和偏好中的恢复位置。任意一侧先落盘再异常退出都可能重复或遗漏这段使用。
- 当前按日期和应用保留累计毫秒，先和恢复位置一起提交，再在 Room 事务中补足整秒。偏好已经提交而 Room 未更新时重新读取可补齐。重复恢复同一份记录不会再叠加。首次升级继承旧的整秒统计。
- 已有针对提交失败、重复恢复、毫秒余量、跨午夜和清除后旧实例失效的代码回归。双存储仍无单一原子事务。未提交且无法通过系统历史核对的间隙仍可能缺失，未做物理掉电验证。
- 不重开 Gate E。重放不能补发错过的实时阻断，也不证明 FB-P1-08 已关闭。

## 观察项（非缺陷，需要更多证据）

- 早期版本曾观察到首页预估倒计时与实际触发相差约 6 分钟（`progress-17-05.md`）。当前提醒与阻断阈值固定为限额的 80%、100%、120%，按原生有效使用时长判断。模拟器上已实测三阶段，厂商调度仍可能造成延迟。
- 后台 WebView innerText 冻结：后台时界面文本不随状态更新，需前台读取（证据：`progress-17-05.md`）。
- 微信视频号识别：实现存在，未真机专项验证。
- 第 6 版 `df636c2` 在高负载 Android 16（API 36）模拟器上出现过一次国内版焦点事件超时。第 7 版 `9174bad` 调整了回前台的权限查询和资源变更处理。升级机重启和冷、热启动时没有再看到应用无响应。两轮的模拟器资源不同，首次启动仍有等待，未证明真机已消除这类风险。见[模拟器实测](TESTING.md#第-10-版模拟器实测)。

## Resolved（按项记录历史修复与复验）

> 以下历史项均已合入 master；具体复验设备、日期和范围按项记录，包括 Redmi R1–R4 与历史 iQOO 针对性复测，不代表当前候选或该品牌全面通过。新问题按文首状态规则选择适配证据，不把某项历史设备范围机械套用到偏好默认值等非 OEM 行为。

### FB-P2-03 Domestic strong-blocking default differs from the documented opt-in UI

- Severity：**P2（默认设置与产品规范一致性）**
- Status：**RESOLVED IN MASTER — merged by PR #42**。修复提交 `154a7cfab7da1c7924ae1acb53acd63a931c2626` 已进入当前 master；针对性 Domestic/Play JVM 与 API 36 AVD 证据见下方。此结论仅关闭默认值一致性缺陷，不代表 Redmi/OEM 或 Gate F 验收。
- Affected scope：Domestic 原生偏好读取、保护状态展示、设置加载和无障碍执行门禁。未保存时按关闭处理；显式保存的用户选择不因读取缺省值而改变。
- Observed before fix：`NativeFlowPlugin.loadSettings()` 在未存储该选项时按 Domestic 渠道返回 `strongBlockingEnabled=true`；`BlockingSettings` 成功读取后显示为开启。系统无障碍授权仍独立、可选，不能由这个布尔值推断已授权或正在执行强阻断。
- Expected：`PRODUCT.md` 的默认 UI 关闭目标，与实际初始值和可选授权表述应一致，且不得覆盖用户已有选择。
- Evidence：修复点为 `PreferenceUtils.isStrongBlockingEnabled()`；设置读取、`getProtectionStatus()` 与 Domestic `FlowAccessibilityService.canEnforce()` 共用关闭缺省。源码提交 `154a7cfab7da1c7924ae1acb53acd63a931c2626`；Domestic/Play JVM 分别 412/382 项通过，覆盖缺失值不写入、显式开/关保留、Play 不启用及 Accessibility 缺失值不执行。2026-10-18 在 `Medium_Phone_API_36.0`（Android 16 / API 36）以 `install -r` 覆盖安装后，`FlowBreakPrefs.xml` 仍无 `strongBlockingEnabled` 键；权限页为 0/2，系统“使用情况访问”设置返回后仍为 0/2。APK SHA-256：`41de12d1eecbcd3778d72bafca3d0824d5d8fb720d17638e5e180464ffd4c64a`。截图：`D:\temp\flowbreak-avd-evidence-20261018\flowbreak-final-154a7cf-settings-return.png`。AVD 结果不代表 Redmi/OEM 真机验收。
- Next action：本缺陷无待合并动作。更广泛的受支持手机/OEM smoke、Gate F 稳定性及既有 Gate D/E 证据继续按各自范围执行，不随本项关闭而自动通过。

### FB-P1-04 vivo/iQOO 后台冻结导致连续使用计时停止

- 原 Severity：**P1（核心保护失效）**；现 Status：**RESOLVED**（2026-09-07，最终签名 iQOO S6 PASS）
- Affected version/SHA：`da11623a84ad05af9824f260f85dd2003bbd6688`
- Environment：vivo iQOO V2073A / OriginOS 13.5 / Android 13 (SDK 33) / Domestic final-production-signed APK
- Observed（原现象）：B站（设备实测包名 `tv.danmaku.bili`）保持前台使用时，FlowBreak 服务进程被 OriginOS 冻结，连续使用累计停止，递进阻断无法可靠开始。
- Root cause：OriginOS 在未开启系统“允许后台高耗电”时把 FlowBreak 进程置于 `freezer:/frozen` / `State: D`，即使前台服务仍显示存活也不执行 2 秒监控心跳；UsageEvents、目标判定和累计器不是根因。
- Fix SHA：`dde0bc57d03575d2314f13a6feb8004b695fd392`；已合入 master `6c6385fbc4da9f07c76a498abbfcf23954aea4e8`。该历史版本当时把 vivo/iQOO 后台稳定性/电池优化豁免作为启动、重载和开机恢复前置；后续独立缺陷 `FB-P1-05` 未解决，因此当前 vivo/iQOO 仍明确不支持并拒绝启动保护，不能按本项历史结案绕过。
- Automated regression coverage：新增 vivo/iQOO 后台稳定性判定与权限门禁测试；前端全量 155 tests、Android targeted unit tests、release validation 8/8、GitHub verify 均 PASS。
- Signed candidate：workflow run `34086540524`，source SHA `6c6385fbc4da9f07c76a498abbfcf23954aea4e8`；Domestic fingerprint `8d69d1786ea63b05ff3b8d1f5a78266a2fa1eda7b823af0c295cbfdc10e77f20`。
- iQOO S6 evidence：最终签名 APK `adb install -r` 保留数据；2026-09-07 14:30:27–14:32:29 B站持续为实际前台；终点诊断 `sessionSeconds=191`、`serviceAlive=true`、`isIgnoringBattery=true`。
- Security boundary：production JKS、GitHub signing secrets、age vault、USB backup、certificate fingerprints 和 signing policy allowlist 均未改变。
- Evidence：External device evidence: `D:\AI_code\flowbreak-device-evidence\iqoo-signed-sanity\2026-09-06-repair\root-cause.txt`、`s6-retest.txt`、`sanity-report.md`。

### FB-P1-01 前台追踪冷启动失效（ForegroundAppTracker 同包 Activity 切换误清前台）

- 原 Severity：P1；现 Status：**RESOLVED**（2026-08-14，R1 ×3 PASS）
- Affected version/SHA：`a06a772bd0b12bc6a31e78d91a4d634ec7027437`（复现基线）
- Environment：Redmi Note 13 Pro 5G / Android 16 / HyperOS 3.0 / domestic debug APK
- Observed（原现象）：目标应用（夸克等）冷启动且含启动页同包 Activity 跳转时，`sessionMs` 恒为 0，轻提醒/强提醒/阻断全部不触发；从最近任务热切换后恢复计时。08-10 15:05、08-11 17:23、08-12 13:28、08-12 14:18 共 4 次复现。
- Root cause：`ForegroundAppTracker.accept()` 以包名为键处理 ACTIVITY 级事件，同包新 Activity RESUMED 后旧 Activity 的 PAUSED/STOPPED 仍按包名匹配清空前台。
- Fix SHA：`027af94` fix(android): harden foreground usage bootstrap tracking —— 按 Activity 实例（package + className）跟踪，旧实例 PAUSED/STOPPED 不清当前实例；`ForegroundUsageDetector` 增加 bootstrap 60s 回看重试。
- Automated regression coverage：ForegroundAppTracker / ForegroundUsageDetector 单测（Play 244 / Domestic 254 JVM 套件内）。
- Redmi evidence：R1 ×3 冷启动（MainActivity→BrowserActivity 同包跳转事件形态完全复现），sessionMs 均 1:1 连续增长，不再卡 0。
- Evidence：External device evidence: `reports/BUG-P1-foreground-tracker.md`（历史 + RESOLVED 标记）、`reports/R1-R4-retest-2026-08-14.md`（R1）

### FB-P1-02 BLOCKED 可被「离开目标应用 30 秒」绕过

- 原 Severity：P1；现 Status：**RESOLVED**（2026-08-14，R2 PASS）
- Affected version/SHA：`a06a772bd0b12bc6a31e78d91a4d634ec7027437`（复现基线）
- Environment：Redmi Note 13 Pro 5G / Android 16 / HyperOS 3.0 / domestic debug APK
- Observed（原现象）：BLOCKED 状态下离开目标应用满 30 秒即被 `BlockStateMachine.LEAVE_RESET_MS=30_000` reset 为 IDLE/sessionMs=0，无需完成休息即可重新获得全新会话（13:46:44 BLOCKED → 13:49:3X 离开 → 重置 → 13:49:35 重进获得全新 18 分钟会话）。
- Root cause：`BlockStateMachine.update()` 在 `targetInForeground=false` 且离开满 `LEAVE_RESET_MS` 时无条件 `reset()`，未豁免 BLOCKED/RESTING 状态。
- Fix SHA：`9c34fe9` fix(android): make blocked state sticky after threshold —— BLOCKED 状态豁免 LEAVE_RESET_MS。
- Automated regression coverage：`BlockStateMachineTest` 新增 BLOCKED sticky 测试（`9c34fe9`，+90 行）。
- Redmi evidence：R2 同一个真实 BLOCKED 状态下：离开 29s、31s、64s、约 2min 重进均仍 BLOCKED，sessionMs 冻结（1158988）未被 30 秒规则重置；正式休息 completeRest → GRACE 10min 正常；Emergency 长按约 11s → GRACE 5min，emergencyUnlockDay 正常更新，DB emergency_unlock 正常记录。
- Evidence：External device evidence: `reports/T38-strong-blocking.md`（§6 历史）、`reports/R1-R4-retest-2026-08-14.md`（R2）

### FB-P1-03（候选）BlockActivity 后台启动被 HyperOS 拒绝

- 原 Severity：P1 候选（兼容性）；现 Status：**RESOLVED**（2026-08-14，R3 ×3 PASS）
- Affected version/SHA：`a06a772bd0b12bc6a31e78d91a4d634ec7027437`（复现基线）
- Environment：Redmi Note 13 Pro 5G / Android 16 / HyperOS 3.0 / domestic debug APK
- Observed（原现象）：悬浮窗权限缺失或 addView 失败时回退的 `BlockActivity` 阻断页无法显示——MIUI「后台弹出界面」限制拒绝后台 startActivity（logcat：`MIUILOG- Permission Denied Activity` / `Abort background activity starts from 10473`）；`FlowAccessibilityService.startBlockActivity` 的 `catch (Exception ignored)` 静默吞掉异常；应用内无「后台弹出界面」权限引导。
- Root cause：产品把 BlockActivity 当成强阻断后可见引导入口，而 HyperOS 拒绝后台启动该 Activity（厂商后台弹出限制），造成引导链路失效风险。
- Fix SHA：`3600d97` fix(domestic): remove background-activity dependency from strong blocking —— 强阻断改为 HOME + 无障碍顶部横幅（`BlockedTargetBanner`，TYPE_ACCESSIBILITY_OVERLAY）独立可靠入口；`tryStartBlockActivity` 降级为尽力而为（失败 `Log.w`，不再静默）。
- Automated regression coverage：新增 Accessibility 强阻断回归测试（Domestic 比 Play 多出的测试，Play 244 vs Domestic 254）。
- Redmi evidence：R3 ×3：真实 BLOCKED → 打开目标 App → Accessibility 立即执行 HOME → 回到桌面 → TYPE_ACCESSIBILITY_OVERLAY 顶部横幅可见 +「开始休息」入口存在；横幅单实例、重复命中不堆叠、非目标 App 可正常使用、没有全手机锁死、连续三次重新进入目标 App 都继续阻断；核心强阻断不依赖 BlockActivity 成功启动。
- 遗留：`COMPAT-001`（见 Open 区，NON-BLOCKING 观察）。
- Evidence：External device evidence: `reports/T38-strong-blocking.md`（§3 历史 + 第二轮复测补充）、`reports/R1-R4-retest-2026-08-14.md`（R3）

### FB-P2-01 系统返回键不拦截未保存修改

- 原 Severity：P2；现 Status：**RESOLVED**（2026-08-14，R4 PASS）
- Affected version/SHA：`a06a772bd0b12bc6a31e78d91a4d634ec7027437`（复现基线）
- Environment：Redmi Note 13 Pro 5G / Android 16 / HyperOS 3.0 / domestic debug APK
- Observed（原现象）：目标应用选择页存在未保存修改时，页面内返回按钮正常弹「有未保存的修改」对话框；系统返回键/手势返回直接退出到桌面，修改静默丢失。
- Root cause：拦截逻辑只绑定在自定义返回按钮上，未接入系统返回事件。
- Fix SHA：`99fdcc2` fix(android): correct device back navigation —— `MainActivity.onBackPressed` 经 `evaluateJavascript` 询问 `window.__flowbreakHandleBack`；`TargetApps` 注册全局钩子，dirty 时弹确认框并返回 true 消费按键。涉及 `MainActivity.java`、`TargetApps.tsx`、`TargetApps.test.tsx`。
- Automated regression coverage：frontend tests 148 → 151（+3 back-key 测试）。
- Redmi evidence：R4：KEYCODE_BACK 与手势返回在未保存修改时均弹「有未保存的修改 / 保存并返回 / 放弃修改 / 继续编辑」且应用不退；「放弃修改」正常返回、配置未保存；无修改时保持系统默认退出。
- 附注（非本 Bug）：复测中发现 08-12 16:14 本地 APK 的 web 资产为旧包（钩子未进 bundle），重建后通过——产物溯源问题，见 `TESTING.md` 与 `RELEASE.md` GATE C。
- Evidence：External device evidence: `reports/BUG-P2-back-key.md`（历史 + RESOLVED 标记）、`reports/R1-R4-retest-2026-08-14.md`（R4）

## 历史已解决项（旧机制修复，保留简要记录）

> 解决判定标准：修复合入 + 相关验证通过。

- **HIST-001 前台识别改用 UsageEvents**（历史已解决项，不占用 Bug ID）：原「`queryUsageStats` lastTimeUsed 不可靠」问题已通过 UsageEvents 重构（`ForegroundUsageDetector`/`ForegroundAppTracker`）解决。后续的同包 Activity 切换缺陷 `FB-P1-01` 为独立缺陷，已于 2026-08-14 RESOLVED。
- **屏幕时间暴涨（曾出现 59 小时）**：已通过 UsageEvents 配对算法 + 当日 0 点物理上限解决（`progress_report_usage_events.md`，2026-06-07；真机 T40 无跳变）。
- **无悬浮窗权限时层级不回传/不复位**：已修复（通知兜底设层级 + 清零分支显式复位，2026-06-07）。
- **成就解锁不发分 / videoTime 只增不减**：已修复（统一发分入口 + 直接赋值，`progress-achievements-unification.md`，2026-06-07）。
- **定时提醒服务重建后立即补发**：功能入口本身已随「定时提醒」移除而不再适用（CHANGELOG）；内部机制相关修复见归档。
- **首次休息积分 0→20、再次休息 +10**：逻辑核验通过（2026-06-07）。
