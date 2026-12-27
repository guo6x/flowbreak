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

- 默认 API 36 选 `google_apis_playstore`，其他选 `default`。可用 `--tag` 指定；镜像包名为 `system-images;android-<api>;<tag>;x86_64`。镜像要提前安装，工具不会下载。不同设备使用不同的空闲偶数端口，控制口与相邻端口都要可用。建议一次启动一台。SDK 默认的可写数据分区在部分镜像上会实际占用约 10 GiB，开始前检查剩余空间和已有实验机。
- `start` 使用 `FlowBreakLab_<api>_<port>`，已存在则沿用本目录的数据。无窗口、无音频、无快照，不执行 wipe。系统重启后用 `boot` 等待开机。`status` 验证本地路径、控制台名称、模拟器标志和系统版本。不接受 USB 序列号，不关闭全局 ADB。
- `install` 校验内嵌源码、覆盖安装、读回实际 APK 比对 SHA-256，核对版本号和联网权限。只给隔离机安装信任的本项目构建。脚本不会绕过签名冲突、卸载旧包或降级。
- 图片、已安装 Debug 包副本、状态和聚合值只写到 `.tmp/android-lab/<设备名>/receipts`。截图可能含本机界面，不应把整个目录上传。测试仅保存时长、数值状态和目标数量，不保存目标名单、偏好原文或恢复令牌。

## 按自然时间检查受限应用

先在干净镜像上分别打开系统时钟并处理其首次权限对话框。确认默认英文时钟名为 Clock。`clock` 只启动它，不授予时钟权限。检查不同渠道时，先在应用中暂停另一渠道。示例中 `case1` 用于一组网络采样，每轮使用新名字。

```powershell
Invoke-FlowBreakLab network --source $sha --label case1-baseline
Invoke-FlowBreakLab launch --channel play --label play-start
Invoke-FlowBreakLab network --source $sha --label case1-play-open
Invoke-FlowBreakLab performance --channel play --label play-start
Invoke-FlowBreakLab setup --channel play --label play-config
Invoke-FlowBreakLab network --source $sha --label case1-play-setup
Invoke-FlowBreakLab observe --channel play --label play-timer
Invoke-FlowBreakLab interrupt --channel play --label play-retry
Invoke-FlowBreakLab network --source $sha --label case1-play-retry
Invoke-FlowBreakLab sample --channel play --label play-rest
```

1. `setup` 限默认 720×1520、英文系统、全新 FlowBreak 引导页。先等待引导页可见并验证唯一的「跳过」按钮，再通过模拟器 AppOps 给当前包使用情况、悬浮窗和通知能力，用可见文案选择系统时钟，设置 5 分钟限额与 2 分钟休息。这不证明用户手动授权路径。旧版 WebView 的系统 UI 树可能不完整，此时停止自动操作，按实际截图在本台隔离机手工设置，记录差异。不要让脚本对未知界面盲点。
2. `observe` 要求保护开启、单一目标、状态空闲且连续用时为零。若未达条件，先离开受限应用至少 30 秒并查 `sample`。工具启动时钟，检查前台和持续可交互状态。按原始限额等约 6 分钟，依次核对 240、300、360 秒的状态与持久化累计值。日志有采样和落盘延迟，允许阈值后 12 秒内首次取到对应状态。**还要目视**两次提醒和整屏阻断的截图，状态转换本身不能证明提示可见。若操作耗时接近 6 秒，在预计阈值前约 3 秒开始连续截屏，覆盖阈值后约 8 秒，核对截图的前台窗口与同一份状态记录。仅使用预定的虚拟机。
3. `interrupt` 从已阻断且今日紧急次数仍可用开始。提前松开长按不应放行。开始 2 分钟休息后打开时钟约 10 秒，核对中断记录属于本次休息，确认重新阻断且没有新窗口。只点一次开始休息，应获得新会话。脚本停在第二次休息，等归零后手动确认，检查未重复记账、没有提前或延长放行。
4. `performance` 记录当前进程 PSS、可得帧统计和事件缓冲区内可见的本包崩溃/无响应条数。只向系统请求 `am_anr` / `am_crash`，读取中断会报错，不能当作零。`launch` 的 Activity 启动耗时不等于首屏可交互时间。另看 `gfxinfo framestats` 当前仍可读的帧数 `sampledFrames`、最长帧 `maxFrameMs` 和绘制命令到交换缓冲区最长间隔 `maxDrawToSwapMs`。按列名读取，未完成的帧不统计。未提供时长记为 null，不能视为零。它们只反映系统保留的窗口，并非全程记录，间隔也不能归因到单一函数。启动后试一次立即返回桌面再打开，查看页面与事件缓冲，不要只凭前台窗口判定通过。虚拟机软件渲染不可外推真实帧率、功耗或后台存活时间。
5. `sample` 与 `observe` 偶尔会撞上应用写入偏好文件。XML 为空或不完整时，工具会提示并重读，最多三次。持续失败直接退出，不写入旧值。ADB 错误不在这里重试。

### 系统回收和权限变化

在已有历史数据的隔离机上，先记录应用版本、已选目标数、监控意图、连续用时与历史统计。覆盖安装同证书的较新工程包，启动前再读一次。确认未配置的渠道不会因为更新而开启。下列操作只用于核准过身份的实验机，普通用户不需要执行。

1. 从首页开始手动休息。记下 `restSessionId`、`restStartedElapsedAt` 与 `restRequiredMs`。在同一会话模拟内存压力，锁屏约 20 秒，解锁后对照系统已过时间与剩余值。Android 接受内存提示只代表接收命令。
2. 强行停止测试包并确认旧进程消失，从启动器重开。通过「继续休息」核对原会话与开始时间。到期先观察，**未确认前**不得写入完成、积分和访问窗口。明确点击完成后核对同一会话只结算一次、放行 600000 毫秒。
3. 在访问时间内重启该虚拟设备。确认启动计数改变，历史用时、积分与完成记录保留，旧窗口不再生效，未额外放行。不要用进程重开代替设备重启。
4. 在空闲且监控生效时，记录当前使用情况访问授权。在实验机关闭此授权，回应用核对状态，打开时钟再检查有效用时。恢复先前权限，回到应用重新核实实际保护状态。操作后保留暂停退出路径。不能根据权限开关或只有服务心跳判定保护成功。

### 备份与恢复

1. 在系统时钟完成一次触发和休息。记下用时、次数、积分、选项和当前临时访问的截止。暂停后通过「我的 → 隐私与数据 → 备份与恢复」保存到此实验机的本地下载目录。不要使用云盘或登录账号，不上传备份。
2. 在同机的另一渠道首次启动时，从引导进入恢复。检查文件来源、校验、目标、条目及跳过数，先取消再重选或直接确认。两套应用有不同的 UID 和私有目录。恢复后核对用时和统计，必须仍未开启保护，不得带入另一套应用的权限、强阻断和临时放行。
3. 在引导页和目标选择页以外，也要核对页面标题。系统控件树可能包含底部导航后面的列表行。点击「效果验证与运行诊断」后，标题应为「效果与运行诊断」。只看到「使用统计」不能按诊断页记录。网络取样以实际页面和前台进程为准。

### 系统调时后的前台核对

只用一次性模拟器。先开启保护，选中系统时钟并观察正常累计，记下自动校时开关和基准时间。在同一天内先拨快一小时，再改为比基准慢一小时，最后恢复当前时间和自动校时设置。每次都取样，核对服务心跳与系统时间一致、连续计时没有按墙钟跳变成倍增加。回到 FlowBreak 和桌面，检查 `checkpointTargetActive` 变为 false，超过 30 秒后连续用时清零，全天用时不再增加。若在临时访问窗口内做上述操作，还要核对 `graceElapsedEnd` 和 `graceDurationMs` 未变。工具本身不修改系统时间。

## 两渠道独立 UID 观察

保留上述干净基线。补充目标使用、休息、诊断、备份文件选择器、手动分享面板及返回后台等节点。分享只需打开选择器后取消。暂停 Play，再打开国内版，走同样的适用场景。每次回到应用可见状态后取一次不同后缀的 `network`。下面是结尾示例。

```powershell
Invoke-FlowBreakLab launch --channel domestic --label domestic-start
Invoke-FlowBreakLab network --source $sha --label case1-domestic-open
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
3. 不修改系统服务、字体或网络缓存。判断是否出现相同量级与标签的计数，记录启动先后、字体服务日志是否显示缓存或下载，以及与应用样本的不同。不要把时间接近当作原因。交付目录「工程核验」附最小可复现程序的源码与两组数据。

参考 [Android 模拟器命令行](https://developer.android.com/studio/run/emulator-commandline)、[AVD Manager](https://developer.android.com/tools/avdmanager) 和 [dumpsys](https://developer.android.com/tools/dumpsys)。
