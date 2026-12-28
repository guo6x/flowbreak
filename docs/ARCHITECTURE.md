# ARCHITECTURE — 当前技术架构

> 描述当前选定源码的架构；候选身份、是否已合并及具体验收基线见 `CURRENT_STATUS.md`，不能默认候选已进入 master 或发布包。历史架构描述一律见 `docs/archive/`。
> 业务状态语义见 `docs/PRODUCT.md`，本文档不重复业务规则。

## 1. 分层总览

```text
┌─────────────────────────────────────────────────────────────┐
│ React 19 + TypeScript + Vite (Capacitor WebView)            │
│  App.tsx / pages / hooks / components                       │
│  localStorage = Web 界面层缓存（UI Projection）               │
└───────────────┬─────────────────────────────────────────────┘
                │ Capacitor 插件调用（@capacitor/core）
┌───────────────▼─────────────────────────────────────────────┐
│ NativeFlowPlugin (Java, Capacitor 原生插件)                  │
│  权限 / 设置 / 状态查询 / 休息结算 / 导出 / 清除 / 诊断        │
└───────────────┬─────────────────────────────────────────────┘
┌───────────────▼─────────────────────────────────────────────┐
│ FlowForegroundService (前台服务, START_STICKY)               │
│  名义约 2s monitor cadence（获得调度时）：检测前台 → 累计会话   │
│  → 状态机 → 干预/通知/落库                                  │
└─────────────────────────────────────────────────────────────┘
```

## 2. 组件职责与数据流

### 2.1 前台检测链（Source of Truth：系统 UsageEvents）

```text
UsageStatsManager.queryEvents(游标, now)
        │
        ▼
ForegroundUsageDetector ──► ForegroundAppTracker（内存态）
        │  （游标推进、36h 初始回看、60s bootstrap 重试、异常降级）
        ▼
当前前台包名 foregroundPackage
        │
        ▼
TargetAppClassifier（目标应用判断，channel 相关）
        │
        ▼
BlockStateMachine.update(targetInForeground, pkg, now, limitMs)
```

- `ForegroundUsageDetector` 首次回看 36 小时的 UsageEvents，后续增量查询，首次识别不到前台时用最近 60 秒重试。系统时间回拨导致游标或最后事件晚于当前时间时，丢弃旧游标、前台状态和去重缓存，从新时间重新读取历史。只恢复当前前台归属，跨越时钟跳变的时段仍不直接累计。
- `ForegroundAppTracker`：按 **Activity 实例（package + className）** 跟踪前台；仅当前实例的 `MOVE_TO_BACKGROUND` / `ACTIVITY_PAUSED` / `ACTIVITY_STOPPED` 才清空前台，同包旧实例的 PAUSED/STOPPED 不清当前前台（`027af94`；历史缺陷 `FB-P1-01` 已 RESOLVED，见 `KNOWN_ISSUES.md`）。

### 2.1.1 异常长间隔恢复

```text
持久化 monitor checkpoint
        ↓
异常执行间隔
        ↓
UsageEvents 已闭合安全窗口
        ↓
TargetSessionGapReconciler
        ↓
已验证的 machine/session + usage replay
        ↓
最近 10 秒内的尾段和当前前台交叉核对
```

- 两个连续采样点之间也可能发生多次切换。前台检测保留最近的 UsageEvents，重放有效区间并核对末端前台。超过正常间隔时先补可验证的历史，再处理与当前前台一致的尾段，避免重复累计。会话限额跨应用共享，逐应用统计按包名及本地日期切分。
- 事件不全、时钟跳变或末端不一致时不虚构访问。重放只处理历史，无法在系统没有给执行时间的时段实时提醒。

### 2.2 状态机与累计（Source of Truth：原生）

- `BlockStateMachine`：纯 Java 状态机（IDLE/PERCEPTION/COGNITION/BLOCKED/RESTING/GRACE），阈值 80/100/120%，`LEAVE_RESET_MS=30s` 仅重置尚未进入 BLOCKED 的连续会话；BLOCKED 豁免离开重置（sticky，`9c34fe9`；历史缺陷 `FB-P1-02` 已 RESOLVED，见 `KNOWN_ISSUES.md`）。
- `UsageAccumulator` 保留待记账的毫秒。在约 10 秒的检查点及离开、熄屏、配置变更等边界，`UsageCheckpoint` 按日期和应用把绝对累计毫秒与状态、观察位置一起写入偏好，再由 `FlowDao.applyUsageFloors` 事务把 Room 补到至少对应的整秒值。重试同一份记录不会重复加时。首次升级用既有 Room 值作起点。Room 与偏好仍是两个存储，不能保证尚未提交的采样在进程退出后可恢复。
- `BLOCKED` 时仍读取前台变化。`FlowOverlayController` 在全屏层实际挂载后才报告遮挡，服务重置可计时区间的起点，避免把遮挡时间记到当前会话、历史补算和逐应用统计中。遮挡失效或离开后重新判断。
- `RestStateCommit` 处理同步写失败后 Android 内存偏好已变化的情况，只回滚当前会话涉及的字段。重试取消时先核对 session id，新请求不继承旧标记。清除本地数据先停用当前服务实例，防止旧任务回填。
- 开始休息前，在服务工作线程、运行状态锁外查询前台应用。取回结果后重新检查服务代次、清除状态和请求身份，旧请求不能覆盖新会话。
- 以休息开始时冻结的目标列表、前台、可交互状态和单调时钟为起点。服务核对到当前确认点，用已验证的累计值替换上一次结果，包含中途短访问和归零后的等待，去掉锁屏时段。累计达 5 秒先取消，证据不足时暂缓完成。成功时 `NativeFlowRestCoordinator` 以 `rest:<sessionId>:complete` 在一次 Room 事务中登记事件、完成次数和进度，再提交 GRACE。
- 自动中断在同一笔偏好提交中写入会话和检查点时间，开始新休息时清除。当前页面按同一会话提示。若进程中断，首页仅在 10 分钟内补看有原生依据且尚未展示的中断。WebView 用最近一次提示的会话号在本页去重，首页补看或休息页核对到本次中断时，再异步通知原生端。原生只对当前中断写入 `interruptionNoticeSeenId`，保留真实中断信息。迟到的旧请求无效。该标记不进入导出、备份和分享，开始新休息或清除本地数据时清掉。提示写入失败不改变计时、阻断或访问窗口。
- 保护开启时，自动中断、确认完成与恢复完成都会处理普通轮询尚未计入的区间。按上次检查点截断原生事件并按应用分配，先提交用时与起点再切换状态。自动中断先写会话对应的待中断标记。统计保存失败时保留待写数据和内存起点以便重试，不能发放访问窗口。
- `AccessWindowClock` 同时保存单调截止时刻、开机编号、时长和所属休息。紧急解锁的会话标识为 0。服务、恢复与桥接回读都用同一公式换算为 UsageEvents 所用的墙钟截止时间。缺损记录不会被当作单一旧截止时间，重启后不会重开窗口。完成回执与活动窗口分开保留。
- 普通会话离开目标时保存离开时刻。系统时间发生大幅跳变时，从检查点和实际经过时间折算已离开时长。重启导致单调时间回退时不额外推断已离开时长。已阻断的会话仍只能通过有效的休息或紧急解锁解除。
- `EmergencyUnlockManager`：每日一次紧急解锁（自然日 + 单调时钟 + 60s 时钟偏移容差）。
- `PullbackSessionCoordinator` 和 `PullbackOutcomeTracker` 负责跟踪休息后的使用。实时切换与历史重放都先按同一休息会话的实际截止时间裁切使用区间、结算观察，再由状态机清除访问窗口。再次打开只记一次，离开所有目标满 30 秒可提前结束观察。新休息和紧急解锁不替旧会话结算。
- `HeartbeatGate` 在同一时间基准上将诊断心跳写入限制为每 30 秒一次。时间回拨后，`FlowServiceStateStore` 重新开始节流，避免持久化时间停在未来。当前服务是否还在运行依照实时心跳判断。

### 2.3 干预呈现（UI Projection）

- `FlowOverlayController` 展示两级提示和阻断层。覆盖失败时尽力打开 `BlockActivity`。二者共用 `BlockPromptView`，长按进度可见，松手、控件移除或离开页面会取消操作，服务确认后才可放行。
- `FlowNotificationController` 区分保护中、暂停、休息、宽限与校验失败。React 首页单独更新连续时间和统计，设备读取超时可以重试，迟到结果不得覆盖新状态。写入操作等待原生确认。
- 轻提醒、加强提醒和访问窗口倒计时共用顶部窄条布局。两次提醒各显示约 6 秒。已显示的阶段浮层配静默通知，覆盖失败保留系统提醒。访问窗口最后两分钟仅在目标应用上显示顶部倒计时条。以剩余时长和单调时钟逐秒刷新，离开或到期即移除，旧回调不能覆盖新窗口。
- 截止时仍在同一受限应用上，使用事件可能没有新的切换记录。仅在时钟连续、前后台查询成功且窗口内的两端状态一致时，对跨过截止的短区间复用历史分段逻辑。每日用量记整段，连续限额只记截止后的部分。有切换时按事件时间划分，无可靠起点不向前补计。
- `FlowAccessibilityService`（仅 domestic source set）：业务处理仅接收 `TYPE_WINDOW_STATE_CHANGED` 事件（无障碍配置订阅窗口状态与窗口列表变化，代码只处理窗口状态变化）；BLOCKED + 目标应用在前台 → `GLOBAL_ACTION_HOME` + 无障碍顶部横幅 `BlockedTargetBanner`（`TYPE_ACCESSIBILITY_OVERLAY`，单实例、show 幂等，含「开始休息」入口）+ 尽力而为 `tryStartBlockActivity`（HyperOS 可能拒绝后台启动，失败记 `Log.w` 不静默、不影响强阻断，见 `KNOWN_ISSUES.md#COMPAT-001`）；微信视频号识别（className 关键词 + 60s TTL）。

### 2.4 持久化（Persistence）

| 存储 | 内容 | 谁写 |
| ---- | ---- | ---- |
| SharedPreferences `FlowBreakPrefs` | 设置（targetApps/limitMinutes/restDuration/emergency 开关/strongBlockingEnabled）、状态快照、每次休息固定的列表、`usageCheckpointMs`、心跳 | 原生服务/插件 |
| Room `FlowDatabase`（schema v4，迁移 1→2→3→4） | daily_usage、daily_summary、flow_events、progress 等；拉回统计事件按 session key 幂等 | 原生服务（前台扫描只在服务内执行） |
| localStorage | Web 界面层 profile/statistics/achievements/reflections 缓存（UI Projection） | React 层 |

- 原生统计/仪表盘/导出统一从 Room 读取；界面不再直接执行使用扫描。
- 统计读取：`NativeFlowStatisticsService` 不在页面查询时重新扫描 UsageEvents；当日总时长取 Room `daily_usage` 汇总与 `legacyScreenSeconds` 的较大值，历史统计按日期采用相同兼容规则。UsageEvents 检测、配对与目标使用累计由前台服务链路负责。
- 显示名称按包名读取本机应用标签。首页只查服务当前识别到的已选应用，统计页只查当日有记录的应用。读取和计时分开执行，名称不写入用时表。标签不可用时保留记录和原有展示兜底。

### 换机恢复

- 系统文档选择器只处理用户选中的 content URI。原生 `BackupFile` 校验字节数、字段、日期、整型范围、重复记录、结构和深度。v3 用 SHA-256 检损坏，旧 v2 完整导出不带校验。没有文件签名或加密。前端拿到摘要和单次、5 分钟有效的预览标识，不读取整个文件。
- `BackupRestore` 确认时重新核对设备可用应用、暂停状态、未决请求和临时窗口。先记准备标志，在 Room 事务内合并用时下限、汇总、事件和进度，并写入同一标识的回执。事务回滚不应用偏好。进程中断后只按匹配回执完成偏好更新，WebView 持久化成功后才确认。原生暂停保护、关闭强阻断，不导入系统授权与访问窗口。
- 保护数据与内部回执分开。换机备份不含运行配置快照、临时标识、原始事件元数据、崩溃日志或完整 Web 缓存。完整导出排除恢复与页面跳转临时字段。只有国内版声明可选无障碍服务。

### 2.5 生命周期与恢复

- `FlowForegroundService` 的正常启动使用 `START_STICKY` 和 `specialUse`。暂停不清除进行中的手动休息与已经获得的访问窗口。暂停时仅为未完成的休息保留检查，结束后退出服务。停止指令核对当前开关与 Android startId，避免覆盖后来的启动。
- 回到应用时，Capacitor 串行线程负责运行状态和权限查询，离开或销毁页面使迟到的任务失效。Activity 移除待执行的刷新与导航回调，原生处理 Android 16（API 36） 系统资源路径变更，减少 WebView 重建。前端用路由实例和本次休息的完成标记区分新请求与旧回调。
- `BootReceiver` 仅在设备支持并且已配置、启用保护时尝试恢复，服务自身再次核对。设备品牌或制造商命中 vivo / iQOO 时，前台服务、启动恢复、强阻断与直接发起受保护休息等入口均不可启动监控。
- `MainActivity` 是公开的原生桌面入口（singleTop）。不向内转发外部参数。全新安装不创建浏览器。已有配置、迁移、成功进入完整页面等本地状态决定下次启动路由。优先独立计时的选择不压过运行中保护、待核对的休息或备份恢复。vivo / iQOO 保持独立入口。完整界面和阻断页分别使用私有 singleTask 的 `FlowActivity` 和 `BlockActivity`，后者不进入最近任务。
- `FlowActivity` 通过 AndroidX 返回分发器与 WebView 协作。先处理当前弹窗，再执行当前页面返回动作，未保存修改和提前退出休息都要确认。通知导航只消费一次，旧通知不会自行开启新的休息。
- 进程重建或用户重开时按原生设置、权限、运行时能力和会话身份恢复。只有同一次开机内的时间与使用证据均可靠才可结算已到期休息。用户主动强制停止后需自行重开，应用不承诺后台自动复活。

- `TimingCheck` 在监控线程观察短间隔的连续目标采样。已确认的连续样本 10 秒未推进会提示计时停滞。锁屏、非目标、间隔超过 6 秒、暂停与访问窗口不会自行产生停滞结论。只保留短时进程内线索。诊断页把服务心跳、计时推进、连续落盘失败与休息会话核对分开。读数缺失不作成功处理。
- 休息在后台被中断时，阻断页新点击会带上进入时的中断会话号。原生仅在仍为同一阻断时交付，前端再核对页面与会话。不能凭旧通知重置活动中的休息。
- 从原生入口首次主动选择完整功能时，只用 [isActiveNetworkMetered](https://developer.android.com/reference/android/net/ConnectivityManager#isActiveNetworkMetered()) 判断计费风险。按流量计费或读取失败时先留在原生确认页。只使用 [ACCESS_NETWORK_STATE](https://developer.android.com/reference/android/Manifest.permission#ACCESS_NETWORK_STATE) 普通权限，不请求 INTERNET，不监听网络变化。既有配置恢复、通知和活动中的保护不被询问打断。
- 从桌面进入完整界面时，先在原生窗口内用 [AndroidX WebKit 的异步启动接口](https://developer.android.com/develop/ui/views/layout/webapps/optimize-webview-startup) 准备内核。只在宿主已恢复且当前请求仍有效时启动 `FlowActivity`。返回、20 秒超时、失败或销毁使旧回调失效。用户可返回独立计时，不能撤回系统已开始的工作。后台完成会等原窗口继续。超时依赖主线程可执行，不是响应时间保证。通知和阻断页可以直接进入完整界面，仍可能需要同步冷启动。
- 私有 `LocalBreakActivity` 与桌面入口共用原生界面。独立计时用 `elapsedRealtime`、开机计数和分钟数恢复，开机标识缺失时仅在内存中运行。临时计时和入口偏好不参与换机备份。后台检查只在主动离开后采样，返回时包括末尾间隔，结束或销毁后释放线程和屏幕接收器，不访问 UsageStats。 系统限额和后台检查说明页使用[系统返回分发](https://developer.android.com/guide/navigation/navigation-custom-back)退回原生首页。首页和独立计时页沿用系统行为，返回不会记为休息完成。
- 完整页面按本地初始路由渲染，首页使用预合成小图。过渡期保留原生图标，首个有效路由提交后用 WebView 的 [可视状态回调](<https://developer.android.com/reference/android/webkit/WebView#postVisualStateCallback(long,%20android.webkit.WebView.VisualStateCallback)>) 显示内容，另设 1.8 秒兜底以露出旧内核提示。API 29 起硬件渲染使用[提交回调](<https://developer.android.com/reference/android/view/ViewTreeObserver#registerFrameCommitCallback(java.lang.Runnable)>)后报告 `reportFullyDrawn`，其他场景用下一次界面遍历近似。该时间不测首次触摸响应。应用图标仅按近视区分批解码，常驻通知在显示内容变化时刷新，不变时最多每分钟补发一次。旧 WebView 使用构建时从同一份样式生成的兼容表，过旧内核显示更新方法。

前台服务的调度诊断与主动后台检查分开。`MonitorLivenessDiagnostics` 根据预计回调时间记录迟到，超过或等于 10 秒保留上一轮结束、实际恢复、两端交互状态和可核对的回放信息。最近 5 分钟且两端可交互的停顿才用于本机提醒，暂停或新一轮监控不继承旧告警。没有执行的时间无法凭心跳或回放推断持续前台，也不会把明细加进脱敏分享。

Android/OEM 执行调度限制的产品语义见 `PRODUCT.md` 与 `KNOWN_ISSUES.md`：当进程或 worker 没有获得执行时间时，历史 replay 不能替代实时调度，也不能产生实时覆盖层。

## 3. Play / Domestic source set

- `app/android/app/src/main/`：公共代码与 manifest（服务、接收器、权限、BlockActivity）。
- `app/android/app/src/play/`：Play 渠道资源（strings）。
- `app/android/app/src/domestic/`：国内版 manifest（声明 `FlowAccessibilityService`）、服务实现、无障碍配置与文案。
- 渠道判定：`BuildConfig.CHANNEL`（`play` / `domestic`）。

## 4. 构建与测试链路（详见 `TESTING.md`、`DEVELOPMENT.md`）

- 前端：`npm test`（Vitest）、`npm run build`、`npx cap sync android`。
- 目标 Android 16（API 36）。首页和备用阻断页通过 AndroidX 分派返回事件。应用禁用自动备份，另用 `flowbreak_data_extraction.xml` 对系统云备份和设备间传输排除九类存储。换机由系统文件选择器触发，服务意图和访问窗口不进入可移植备份。
- 原生：`testPlayDebugUnitTest` / `testDomesticDebugUnitTest`（JVM/Robolectric）、`lintPlayDebug` / `lintDomesticDebug`、`assemblePlayDebug` / `assembleDomesticDebug`、`assemblePlayDebugAndroidTest` / `assembleDomesticDebugAndroidTest`（仅构建 instrumentation APK）、Release（`bundlePlayRelease` / `assembleDomesticRelease`，未签名）。
- CI：`.github/workflows/android.yml`（Node 22.23.1、JDK 21 temurin、npm audit 门禁、Room schema drift 检查、R8 mapping 检查）。
- [模拟器工具](EMULATOR_LAB.md)用独立命名的虚拟设备，校验实装包、权限、状态时间线和 UID 采样。CI 中只运行其离线测试。

## 5. Source of Truth / Persistence / UI Projection / Fallback 汇总

| 角色 | 组件 |
| ---- | ---- |
| Source of Truth | 系统 UsageEvents（前台事实）、`BlockStateMachine`（状态事实）、Room（统计数据事实） |
| Persistence | SharedPreferences + Room（原生）、localStorage（界面层） |
| UI Projection | React 页面、`FlowOverlayController`、`FlowNotificationController` |
| Fallback | 无悬浮窗权限 → `BlockActivity`（尽力而为）；强阻断可见引导 → 无障碍顶部横幅（独立于 `BlockActivity`）；UsageEvents 异常时标记不可核验，不凭旧前台或界面计时授予窗口 |
