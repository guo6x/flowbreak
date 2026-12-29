# 用隔离模拟器检查安装、计时、休息与网络

[当前结论](CURRENT_STATUS.md) · [分版本记录](TESTING.md) · [工具](../tools/emulator_check.py)

适用于没有实机的开发和回归。工具使用项目内独立的模拟器数据目录，不要求个人账号。不要导入真实备份、联系人或其他个人资料。安装后、首次启动前做网络基线时要用**全新的系统和应用状态**，普通覆盖升级用另一台模拟器。

## 准备和启动

从仓库根运行。需要 Python 3.10+、Android SDK 的 platform-tools、emulator、cmdline-tools/latest、可用的硬件加速和 x86_64 系统镜像。设好 `ANDROID_HOME` 和 JDK。先按 [构建说明](TESTING.md) 生成两个 Debug 包、对应 AndroidTest 包和随包的 `build-provenance.json`。后续若只变更工具、测试或文档，仍传入 **APK 内** 的 `sourceGitSha`。下面以 PowerShell 为例。

```powershell
py -3 -B -m unittest discover -s tools/tests -p 'test_*.py'
$sha = (Get-Content -Raw app/dist/build-provenance.json | ConvertFrom-Json).sourceGitSha
$lab = @('--api', '36', '--port', '5574')
function Invoke-FlowBreakLab {
    py -3 -B -u tools/emulator_check.py @lab @args
    if ($LASTEXITCODE) { throw "模拟器检查失败 $args" }
}
Invoke-FlowBreakLab start
Invoke-FlowBreakLab status
foreach ($ch in 'domestic','play') {
    Invoke-FlowBreakLab install --source $sha --channel $ch --apk "app/android/app/build/outputs/apk/$ch/debug/app-$ch-debug.apk"
}
```

- 默认 API 36 选 `google_apis_playstore`，其他选 `default`。可用 `--tag` 指定；镜像包名为 `system-images;android-<api>;<tag>;x86_64`。镜像要提前安装，工具不会下载。不同设备使用不同的空闲偶数端口，控制口与相邻端口都要可用。建议一次启动一台。新实验机的数据分区设为 4 GiB，旧实验机不调整。系统镜像、临时数据和工具还会占用额外空间。
- `start` 使用 `FlowBreakLab_<api>_<port>`，已存在则沿用本目录的数据。无窗口、无音频、无快照，不执行 wipe。系统重启后用 `boot` 等待开机。`status` 验证本地路径、控制台名称、模拟器标志和系统版本。不接受 USB 序列号，不关闭全局 ADB。
- `install` 校验内嵌源码、覆盖安装、读回实际 APK 比对 SHA-256，核对版本号和联网权限。只给隔离机安装信任的本项目构建。脚本不会绕过签名冲突、卸载旧包或降级。
- 图片、已安装 Debug 包副本、状态和聚合值只写到 `.tmp/android-lab/<设备名>/receipts`。截图可能含本机界面，不应把整个目录上传。测试仅保存时长、数值状态和目标数量，不保存目标名单、偏好原文或恢复令牌。

## 单独检查首次打开

先选两台互相独立的全新系统，分别交换两个渠道的启动顺序。完成安装后先取基线，不先做安装测试、网页预热或配置权限。以下是国内版先开的例子。另一台交换两个 `launch` 和对应的采样名称。

```powershell
Invoke-FlowBreakLab network --source $sha --label native-baseline
foreach ($ch in 'domestic','play') {
    Invoke-FlowBreakLab launch --channel $ch --label "local-$ch"
    Invoke-FlowBreakLab network --source $sha --label "native-$ch"
}
Invoke-FlowBreakLab network --source $sha --label native-end
Invoke-FlowBreakLab verify-network --label native --local-entry-only
```

第 18 版的 `full` 从「设置与工具 → 更多功能与备份」进入，检查前台、唯一的继续按钮和「留在首页」。非计费时点「打开扩展功能」。计费或断网时默认停止，先在本台隔离机点「留在首页」或按返回，单独保存取消时的样本。要继续确认，在原生首页用 `full --accept-metered`。网络在确认前发生变化，或按钮不明确时先看界面。不要把系统弹窗或刚切换窗口的读数当作已经看到扩展页面。

逐张确认首屏确为本地页，核对采样记录的 `activity` 为 `MainActivity`，记录两个 UID 和其他 UID 增量。可在结束采样之前加入自由休息、锁屏重开或亮屏后台检查等步骤。要做紧接着进入扩展功能的对照时，用另一轮新系统，勿因先跑时钟等改变缓存。全程用同一开机次数和原始基线，**单列扩展功能结果**。`--local-entry-only` 要求具备开机次数，两渠道的应用前台样本均为 `MainActivity`。另用截图确认内容。采样间隙是否出现其他窗口仍不确定。

### 原生日常操作与只提醒

使用另一台全新、未配置、英文系统的实验机。以下仅在脚本创建的独立模拟器上操作。先验证两个应用各自的 UID 和启动前基线。每台单独起记录名。若系统时钟出现首次授权弹窗，先核对归属并处理，不能把其他窗口下的时间算在时钟内。

```powershell
Invoke-FlowBreakLab network --source $sha --label daily-baseline
Invoke-FlowBreakLab launch --channel domestic --label daily-d
Invoke-FlowBreakLab network --source $sha --label daily-d
Invoke-FlowBreakLab launch --channel play --label daily-p
Invoke-FlowBreakLab network --source $sha --label daily-p
Invoke-FlowBreakLab reminder-setup --channel play --label reminder-on
Invoke-FlowBreakLab clock
# 前台保持 Clock，核对 1 分钟前后的通知和原生使用时间
Invoke-FlowBreakLab launch --channel play --label reminder-seen
Invoke-FlowBreakLab network --source $sha --label daily-reminder
# 提示已发后回到原生首页，等 30 秒再等一次采样，确认 1012 撤下、1011 保留
# 再打开 Clock 跑满一轮，确认 1012 能再次出现。最后点暂停，两条通知和提醒服务均退出
Invoke-FlowBreakLab launch --channel domestic --label d-setup
Invoke-FlowBreakLab native-setup --channel domestic --label d-protect
Invoke-FlowBreakLab observe --channel domestic --label daily-clock
Invoke-FlowBreakLab interrupt --channel domestic --label daily-retry
Invoke-FlowBreakLab network --source $sha --label daily-retry
# 继续检查完成、访问窗口、本机记录与取消进入扩展
Invoke-FlowBreakLab network --source $sha --label daily-end
Invoke-FlowBreakLab verify-network --label daily --native-flow-only
```

`reminder-setup` 只给本次实验机中的应用授予使用情况访问和适用的通知权限。`native-setup` 另授悬浮窗权限。两个命令使用原生控件选择时钟并保存。只提醒需单独核实 1011 持续通知、到限额后 1012 到时通知、提醒服务和暂停状态。脚本配置成功不代表提醒成功。独立测试撤权、禁用通知类别和进程停顿，不改变交付包或真实手机。

第 18 版可从展开的到时通知点「自由休息 2 分钟」。检查「返回首页，继续计时」「继续自由休息」是否保留剩余时间与练习，锁屏后回来仍可查看。到时从首页点「自由休息已到时，查看结果」，核对不补振、不自动记入，主动记下后只能记一次。「提醒后停下」和自由休息分列。没有保护历史时不要显示全零保护图。

`--native-flow-only` 接受已知原生页面的前台样本，不能与 `--local-entry-only` 同用。检查两进程 WebViewFactory 记录与截图，标明中途无法观测的部分。以同一基线继续测扩展时另外命名，记录确认前后计数及变化，保留非零结果。若只测直接进入扩展的行为，另起新系统。

### 断网首次打开与恢复联网

另用一台空白测试系统，安装后先确认两个应用都没有进程。只在已核对名称和端口的临时模拟器内切换飞行模式，记录原有 Wi-Fi 状态，不切换电脑网络。用系统的连接状态确认飞行模式开启、没有默认网络、没有已连接的互联网通道。不能只凭飞行模式图标判断。

1. 依次从桌面打开两种渠道。留存原生入口和点「设置与工具 → 更多功能与备份」后的实际提示。网络状态未知时会保守提示，点「仍然打开」，核对引导页标题和插画，再点「下一步」检查页面是否真正改变。每步复核网络状态。
2. 可以在同一临时系统对一个渠道配置测试时钟并启停保护。区分通过测试命令授予权限和用户手动授权，检查首页、原生开关和服务状态是否一致。
3. 两个进程仍在时，先采集断网时的 UID 计数，再恢复原有网络状态。确认默认网络重建，连续采样，核对开机次数、身份、进程和其他 UID 的增长。这组只观察重新联网，不满足首次启动前未运行的基线要求，不纳入 `verify-network` 冷启结论。

## 按自然时间检查受限应用

以下为独立的一轮，从未启动过的两个包开始。时钟首次启动可能出现授权弹窗，做自然计时时先在模拟器上处理。确认默认英文时钟名为 Clock。`clock` 只启动它，不授予时钟权限。检查不同渠道时，先在应用中暂停另一渠道。示例中 `case1` 用于一组网络采样，每轮使用新名字。

```powershell
Invoke-FlowBreakLab network --source $sha --label case1-baseline
Invoke-FlowBreakLab launch --channel play --label play-start
Invoke-FlowBreakLab network --source $sha --label case1-play-open
Invoke-FlowBreakLab performance --channel play --label play-start
Invoke-FlowBreakLab full --channel play --label play-onboarding
Invoke-FlowBreakLab network --source $sha --label case1-play-full
Invoke-FlowBreakLab setup --channel play --label play-config
Invoke-FlowBreakLab network --source $sha --label case1-play-setup
Invoke-FlowBreakLab observe --channel play --label play-timer
Invoke-FlowBreakLab interrupt --channel play --label play-retry
Invoke-FlowBreakLab network --source $sha --label case1-play-retry
Invoke-FlowBreakLab sample --channel play --label play-rest
```

1. `full` 在本地首页进入并确认扩展选择，验证 `FlowActivity` 与截图。`setup` 限默认 720×1520、英文系统、全新 FlowBreak 引导页。先等待引导页可见并验证唯一的「跳过」按钮，再通过模拟器 AppOps 给当前包使用情况、悬浮窗和通知能力，用可见文案选择系统时钟，设置 5 分钟限额与 2 分钟休息。这不证明用户手动授权路径。旧版 WebView 的系统 UI 树可能不完整，此时停止自动操作，按实际截图在本台隔离机手工设置，记录差异。不要让脚本对未知界面盲点。
2. `observe` 要求保护开启、单一目标、状态空闲且连续用时为零。若未达条件，先离开受限应用至少 30 秒并查 `sample`。工具启动时钟，检查前台和持续可交互状态。按原始限额等约 6 分钟，依次核对 240、300、360 秒的状态与持久化累计值。日志有采样和落盘延迟，允许阈值后 12 秒内首次取到对应状态。**还要目视**两次提醒和整屏阻断的截图，状态转换本身不能证明提示可见。若操作耗时接近 6 秒，在预计阈值前约 3 秒开始连续截屏，覆盖阈值后约 8 秒，核对截图的前台窗口与同一份状态记录。仅使用预定的虚拟机。
3. `interrupt` 从已阻断且今日紧急次数仍可用开始。提前松开长按不应放行。点「引导休息 2 分钟」后打开时钟约 10 秒，核对中断记录属于本次休息，确认重新阻断且没有新窗口。只点一次开始休息，应获得新会话。脚本停在第二次休息，等归零后手动确认，检查未重复记账、没有提前或延长放行。确认后应为 IDLE、连续时间清零、没有新增访问窗口。再次打开时钟应重新计时。紧急窗口或旧窗口另测，使用同一次开机下的单调时间，不靠改系统时间加速。
4. 单独从 5 分钟限额验证选择卡。4 分钟查看时间与柔光，检查没有系统横幅遮住提示。用状态栏里的运行状态通知复核通道，不能仅凭一张晚到的截图判定。另测悬浮窗未显示时是否还有可用的通知提醒。5 分钟点「现在休息」进入引导，三种活动切换不中断，确认后回桌面。另一轮点收尾，确认仍在 6 分钟暂停。标准模式在暂停后锁屏超过所选时长，应核对自然休息记录与重置。严格模式相同操作不能重置。把提示后的 30 秒停下、引导、自然休息和紧急使用分开核对。
5. `performance` 记录当前进程 PSS、可得帧统计和事件缓冲区内可见的本包崩溃/无响应条数。只向系统请求 `am_anr` / `am_crash`，读取中断会报错，不能当作零。`launch` 的 Activity 启动耗时不等于首屏可交互时间。另看 `gfxinfo framestats` 当前仍可读的帧数 `sampledFrames`、最长帧 `maxFrameMs` 和绘制命令到交换缓冲区最长间隔 `maxDrawToSwapMs`。按列名读取，未完成的帧不统计。有 Realtime 的记录中，帧时长超过开机累计时长时另计为 `impossibleFrames` 并保留原始样本。其余长帧不设主观截断阈值。未提供时长记为 null，不能视为零。它们只反映系统保留的窗口，并非全程记录，间隔也不能归因到单一函数。启动后试一次立即返回桌面再打开，查看页面与事件缓冲，不要只凭前台窗口判定通过。虚拟机软件渲染不可外推真实帧率、功耗或后台存活时间。

   发生无响应后，全量 `dumpsys window` 可能在实际窗口前列出上次无响应快照。工具只读当前 `displays`，缺少焦点字段才查 `windows`。没有唯一焦点时不匹配页面，不操作。取证时结合实际画面和前台 Activity，不能用旧窗口猜测当前显示。若旧版工具在无响应后取过样，单独复核对应窗口。

   从第 16 版起，将原生冷启动与扩展加载分开比较。进入扩展可能跨两个窗口。对照冷启动时用同一台模拟器、同一配置，按包名和组件分别记录系统入口 `START`、`Displayed` 和唯一的 `Fully drawn`。用时间戳之差观察从桌面入口到报告的整段时间。不能把报告里的窗口用时当成全部等待，也不能用第一窗口出现时间代替完整首页。快速返回要另查应用是否抢回前台。没有就绪报告时记录缺失，保留原始窗口日志，不补零。
6. `sample` 与 `observe` 偶尔会撞上应用写入偏好文件。XML 为空或不完整时，工具会提示并重读，最多三次。持续失败直接退出，不写入旧值。ADB 错误不在这里重试。
7. 如果系统界面树采集退出 137 或没有生成文件，最多读取三次。每次先核实前台，用新的临时文件，结束后删除本次文件。不会自动重发点击或滑动。操作后的页面和持久化结果仍需单独核对。Android 7 通过 `adb pull` 读取本轮界面树，避免 `shell cat` 截断 XML 后退出 255。传输失败时不执行点击。

### 系统回收和权限变化

在已有历史数据的隔离机上，先记录应用版本、已选目标数、监控意图、连续用时与历史统计。为避免旧应用退出后露出后台的受限应用，先回系统桌面并确认前台。覆盖安装同证书的较新工程包，启动前再读一次。若有用量增量，核对同一时段的系统前台事件，再判断是否存在重复累计。确认未配置的渠道不会因为更新而开启。下列操作只用于核准过身份的实验机，普通用户不需要执行。

1. 从首页开始手动休息。记下 `restSessionId`、`restStartedElapsedAt` 与 `restRequiredMs`。在同一会话模拟内存压力，锁屏约 20 秒，解锁后对照系统已过时间与剩余值。Android 接受内存提示只代表接收命令。
2. 强行停止测试包并确认旧进程消失，从启动器重开。通过「继续引导休息」或「查看引导休息」核对原会话与开始时间。到期先观察，**未确认前**不得写入完成、积分和访问窗口。首页点「去确认完成」只回到引导页。确认成功后核对同一会话只结算一次、连续使用归零、未生成新的临时访问窗口。
3. 另起一次允许的紧急使用，在临时访问时间内重启该虚拟设备。确认启动计数改变，历史用时、积分与完成记录保留，旧窗口不再生效，未额外放行。不要用进程重开代替设备重启。
4. 在空闲且监控生效时，记录当前使用情况访问授权。在实验机关闭此授权，回应用核对状态，打开时钟再检查有效用时。恢复先前权限，回到应用重新核实实际保护状态。操作后保留暂停退出路径。不能根据权限开关或只有服务心跳判定保护成功。

### 备份与恢复

1. 在系统时钟完成一次触发和休息。记下用时、次数、积分、选项和当前临时访问的截止。暂停后通过「我的 → 隐私与数据 → 备份与恢复」保存到此实验机的本地下载目录。不要使用云盘或登录账号，不上传备份。
2. 在同机的另一渠道首次启动时，从引导进入恢复。检查文件来源、校验、目标、条目及跳过数，先取消再重选或直接确认。两套应用有不同的 UID 和私有目录。恢复后核对用时和统计，必须仍未开启保护，不得带入另一套应用的权限、强阻断和临时放行。 已走完引导也可以从隐私页选择文件。模拟器的文件选择器若不能通过点按选中文件，先核对名称、目录和可见焦点，再使用方向键和回车。
3. 在引导页和目标选择页以外，也要核对页面标题。系统控件树可能包含底部导航后面的列表行。点击「效果验证与运行诊断」后，标题应为「效果与运行诊断」。只看到「使用统计」不能按诊断页记录。网络取样以实际页面和前台进程为准。

### 复查后台停顿

在独立、已核对包名和签名的可调试模拟器上，区分以下场景。只暂停测试应用自身的进程，保持屏幕亮且解锁，记录停顿前后同一进程和开机次数。禁止暂停系统进程，不把强制停止、进程重建或锁屏当作同一场景。测试结束务必恢复被暂停的进程。

- **只提醒**。把系统时钟选为唯一目标，设为 1 分钟，确认常驻通知已出现。在桌面让测试包独立停顿超过 180 秒。恢复前约 1 秒打开时钟，核对前台进入记录，持续在原页面停留 70 秒以上。观察恢复后开始的新计时、到时通知、离开 30 秒后的撤回。分别记录通知入列、常驻提示、前台与采样时间，不把缓存通知当成新提醒。另测没有新进入记录、锁屏、冲突和时钟异常应等下一次切换。
- **检查后台计时**。回到桌面后保持 1 至 3 分钟。用系统调试器人工造成约 100 秒停顿，恢复后再打开应用。对比离开时长、最长未采样区间和界面提示。后台检查独立于自动保护，不申请权限。
- **累计使用**。先让系统时钟成为唯一受限应用。确认已在计时和最近保存点能取到前台，再让应用暂停约 124 秒，恢复后观察两个新的保存点。对比连续用时增量与单调时钟差。明确系统事件是否存在、设备是否可交互和能否核对，不能把回放当作按时提醒。取样后回「我的 → 效果验证与运行诊断」检查最近提醒。
- **手动休息**。记录开启前的暂停意图、访问窗口和休息编号。让测试应用退到桌面后暂停进程，保持其暂停，打开受限时钟，确认前台后观察至少 33 秒再恢复。检查中断记录是否属于本轮、是否仍维持暂停以及有无意外增加访问时间。缺少系统历史时不要推断精确触发时刻。

厂商识别可以在本地测试程序中替换制造商或品牌输入。使用独立包名和来源，禁止在交付包内加入调试开关。模拟器只能检验已知输入下的行为，不能复现完整厂商后台策略。

如具备已授权的 [vivo 云测](https://dev.vivo.com.cn/promote/cloudTest)会话，按[官方云真机调试介绍](https://developers.vivo.com/doc/d/0668af0141fb458ca254a80602da43e0)选择可用的 OriginOS 实机。只提交经校验的试用 APK，不上传个人数据、测试替身或签名凭据。记录机型、ROM、渠道和允许操作范围。先看无授权入口，开启使用情况访问与通知，选择系统时钟，测 1 分钟、切换应用 30 秒、锁屏、暂停和撤权，观察后台执行间隙与返回提示。无法授权或持续调试时对应项目留空。远程画面延迟会影响读秒，自动遍历报告不能证明前台计时或拦截可靠。

### 系统调时后的前台核对

只用一次性模拟器。先开启保护，选中系统时钟并观察正常累计，记下自动校时开关和基准时间。在同一天内先拨快一小时，再改为比基准慢一小时，最后恢复当前时间和自动校时设置。每次都取样，核对服务心跳与系统时间一致、连续计时没有按墙钟跳变成倍增加。回到 FlowBreak 和桌面，检查 `checkpointTargetActive` 变为 false，超过 30 秒后连续用时清零，全天用时不再增加。若在临时访问窗口内做上述操作，还要核对 `graceElapsedEnd` 和 `graceDurationMs` 未变。工具本身不修改系统时间。

## 两渠道独立 UID 观察

保留上述干净基线。补充目标使用、休息、诊断、备份文件选择器、手动分享面板及返回后台等节点。分享只需打开选择器后取消。暂停 Play，再打开国内版，走同样的适用场景。每次回到应用可见状态后取一次不同后缀的 `network`。下面是结尾示例。

```powershell
Invoke-FlowBreakLab launch --channel domestic --label domestic-start
Invoke-FlowBreakLab network --source $sha --label case1-domestic-open
Invoke-FlowBreakLab full --channel domestic --label domestic-onboarding
Invoke-FlowBreakLab network --source $sha --label case1-domestic-full
# 执行该渠道的配置、使用、休息、导出等步骤。给每一个采样节点单独命名。
Invoke-FlowBreakLab network --source $sha --label case1-end
Invoke-FlowBreakLab verify-network --label case1
foreach ($ch in 'domestic','play') {
    Invoke-FlowBreakLab instrument --channel $ch --source $sha
}
Invoke-FlowBreakLab stop
Invoke-FlowBreakLab remove
```

- 先做基线、最后做 instrumentation。后者会重启被测进程。基线两个进程都不能已运行，期间两个包都要有在前台且进程存在的样本。每次匹配完整包名、独立 UID、已安装 APK 指纹和版本，强制刷新 Android NetworkStats。只保留应用 UID 与带标签的收发字节/包、行数及其他 UID 的合计对照。带标签的值不可重复相加。
- 任意阶段应用计数非零，需要调查。标签重复、缺少首尾、源码、系统版本、包或 UID 变化、系统统计格式不认识、对照没有增长都不能判定通过。新增采样还核对开机次数。开机次数变化、采样时间倒序、对照收发倒退或只在部分样本包含开机次数时，请另建基线，保留原记录。老格式只允许单独复查，不据此排除重启。系统版本若不支持这些命令，则该窗口无结论。计数只回答本次观察是否见到**归在应用 UID 下**的流量，不识别目的地、内容、系统代办请求或未来行为。
- 安装、安装检测与网络观察都要比对已装 APK。API 26 起通过 `adb pull` 读到临时目录，API 24 / 25 走兼容读取。大小或 SHA-256 不符立即停止，不得补记成功。先记录失败与安装时间，确认设备、源文件和装机包后换新标签重测。
- `instrument` 对实装包再次比对哈希，运行 `ApplicationIdentityInstrumentedTest`。API 36 专用配置检查在低版本直接返回。`stop` 只关闭命名的实验机。确认已退出后 `remove` 仅移除当前实验机的可写克隆，保留收据和 SDK 镜像。删除操作不可逆。锁仍被占用时应等模拟器退出，不删锁。正常结束后仍有残留标记时，先核实该名称与目录、进程和端口已释放，确认没有其他使用者后再用 SDK 管理器移除此临时设备。不要清空共享 AVD 目录。
- CI 只运行这个工具的离线回归。模拟器不验证 OEM 调度、实体签名迁移或商店审核。已有的真机问题和反馈流程见 [已知问题](KNOWN_ISSUES.md)。

在仓库根目录用核验工具检查两个应用 UID 是否独立。核对系统完整软件包表时只保留两个应用的 UID，不保存其他包名。复查时间、进程与前台必须一致的条件。已知非零样本不能与另一台的零值相抵，也不能把相同的标签作为通信内容或目的地址。

### 本地 WebView 复现对照

除原生文字控件，另准备两个无第三方依赖的 Android 程序，各包独立、仅显示本地语言标题，不声明权限。界面代码如下。测试使用 Java、目标 API 36、最低 API 24，没有在应用中加入这些程序。

```java
WebView page = new WebView(this);
page.getSettings().setBlockNetworkLoads(true);
setContentView(page);
String html = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'>"
    + "<meta http-equiv='Content-Security-Policy' content=\"default-src 'none'\">"
    + "<h1>Local English page</h1>";
page.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null);
```

1. 使用相同的全新带 Google Play 的 SDK 36 镜像，不登录账号，不安装 FlowBreak。核对 WebView 版本，分别安装这三个包。以应用从未启动时的 UID 计数为基线，核对已装文件与测试包一致。
2. 第一台依次显示原生文字、本地英文页和本地中文页。第二台先开英文页，再显示原生文字和中文页。对每个前台画面查两次完整 UID 汇总、带标签项和其他 UID 的对照增量，核对进程、前台与截图。遇系统弹窗切走焦点，放弃该次采样，恢复后从原基线继续记录实际间隔。
3. 不修改系统服务、字体或网络缓存。判断是否出现相同量级与标签的计数，记录启动先后、字体服务日志是否显示缓存或下载，以及与应用样本的不同。不要把时间接近当作原因。第 14 版交付目录「工程核验」保留了当轮对照程序的源码与两组数据。

### 仅请求一种字体

第 16 版用一台新的 Google Play API 36 模拟器做独立对照。它与 FlowBreak 的安装、自检和日常工作无关。不要在用户设备或计费网络上触发这个实验。

1. 在全新、未登录且没有安装 FlowBreak 的镜像上，安装相互隔离的无权限测试包。分别核对每个包、UID、安装哈希、初始计数与开机次数。保留未运行的对照。首次只启动原生字体页，不创建 WebView，不清除任何缓存。
2. 在工作线程调用 [FontsContract.fetchFonts](https://developer.android.com/reference/android/provider/FontsContract#fetchFonts(android.content.Context,%20android.os.CancellationSignal,%20android.provider.FontRequest))，使用镜像内置的 Google Play 服务字体提供程序。参数为 `com.google.android.gms.fonts`、`com.google.android.gms` 和 `name=Noto Color Emoji Compat&weight=400&besteffort=false`。仅使用镜像自带提供方，实验没有打包字体或证书。程序只读状态码、文件个数、字节数与耗时，不导出字体文件。
3. 分开记录首次查询返回与较晚的网络记账。在同次开机下重复请求，再分别启动原生文字和只展示本地英文的 WebView 程序。记录每次前后台和收发字节、包数。普通条目与带标签条目不可相加。以 [Android 字体提供程序的共享缓存](https://developer.android.com/develop/ui/views/text-and-emoji/downloadable-fonts) 为可能解释，检查首次超时后重试能否直接取到文件。
4. 对照 [Perfetto 系统跟踪](https://perfetto.dev/docs/getting-started/android-trace-analysis) 中的工作线程、提供方线程及服务端起止时间。只保留与字体查询、缓存或超时有关的记号。另查其他预装进程是否也在请求字体。没有权限或系统不支持的字段留空。不要从一个标签、时间相近或文件大小推断网络载荷。

对照结果和限制见[第 16 版扩展流量与独立字体对照](TESTING.md#第-16-版扩展流量与独立字体对照)。工程核验目录中保留测试代码、来源散列和按时间顺序整理的数值，不含字体文件或测试证书。

参考 [Android 模拟器命令行](https://developer.android.com/studio/run/emulator-commandline)、[AVD Manager](https://developer.android.com/tools/avdmanager) 和 [dumpsys](https://developer.android.com/tools/dumpsys)。
