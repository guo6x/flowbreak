# TESTING — 测试与验证

> 定义自动化测试层级、CI 范围、真机测试矩阵与证据标准。当前门禁和易变 HEAD/CI 状态以 [CURRENT_STATUS.md](CURRENT_STATUS.md) 为准；本文件保留本轮明确绑定到源码 SHA 或 workflow Run 的验证证据。较早的 PR #29、PR #42、体验分支和自动化计数已集中至 [历史验证快照](archive/progress/verification-snapshots-through-20261025.md)；Beta 1.1 记录另见 [VERIFICATION.md](archive/progress/VERIFICATION.md)。

## 现行验收范围（2026-12-27）

负责人已移除固定 24 小时连续运行验收，`FIXED_24H_ACCEPTANCE=NOT_REQUIRED`；稳定性改为日常使用反馈，不设置最低时长，不要求提供日常 Redmi。核心计时/提醒/休息/恢复、安全关闭、状态真实性与隐私仍要复验。以下历史快照中的 `24h NOT_EXECUTED` 不改成 PASS，也不再作为当前待补的固定时长任务。取消要求不关闭 `FB-P1-08` / `FB-P1-05`，不把模拟器结果升级为真机证据。

## 计时、休息与全页面复验（2026-12-27）

本轮 Android / Web / 工作流源码为 `92a469eec04ed5f5765367495f24cfa77359e30f`。在 `707c59d` 基础上整合 #43 代码和本地 REST 诊断原型。交付版本为 `trial-rest-92a469e`，`versionCode=10`。后继纯文档提交的 CI 对应独立 HEAD 与工作流 SHA，见 [PR #29 检查](https://github.com/guo6x/flowbreak/pull/29/checks)。以下均为本地结果。

### 关键场景

- 连续计时按已核对的区间推进，覆盖同一次采样间的短访问、逐应用分配、跨午夜、配置重载、系统时钟跳变、超过实时窗口的历史重放及尾段。使用时长按绝对毫秒存入检查点，Room 补足整秒，重放保留余量。
- 阻断页被系统当作底下应用仍在前台时，曾出现连续时间和每日用时继续增加。回归先复现，修复后以实际附着的整屏层为准。尚未挂载、失败和离开后的状态单独测试。两级浮条约 6 秒后隐藏，同一阶段不重复创建。无可见浮层时保留通知提醒。
- 休息开始时在锁外进行前台查询，锁内重新核对服务代次和请求身份。使用开始时的目标列表，包含归零到确认之间的使用，累计达到 5 秒即中断。覆盖前后台切换、进程恢复、时钟不可信、单次和累计中断、取消写入失败、过期请求、重复完成和暂停下的访问窗口。
- 首页区分真实运行、暂停、待确认、阻断、休息和窗口过期。测试覆盖设备回读失败、迟到读数、请求并发、未保存返回、权限返回及系统返回。模拟器另发现了启动图拉伸、桌面被误称为当前受限应用和未休息就写成已进入引导，均已修正。
- 普通与紧急访问窗口覆盖校时、跨重启、重载、旧格式、部分字段损坏、同一窗口内再次手动休息及取消。补测离开满 30 秒前后校时、完成页倒计时与到期提示、下一次阻断跳转及已销毁页面的回调。校时与损坏场景使用受控时钟和测试数据。
- 第 6 版启动观察后，应用将恢复查询移到后台。快速离开后不启动、向后台移交查询和页面销毁后丢弃回调三项回归在旧实现上失败，修改后通过。Android 36 安装检查增加资源路径变更配置。
- 第 8 版统一使用 Android 提供的应用名。首页与统计原来将 `Clock` 猜为 `Deskclock`，两个用例在旧实现均失败，修改后通过。另验证未选中应用不显示、已卸载应用名称不可读时仍保留用时。
- 中间提交 `6741cbf` 首次全量前端测试为 470/471。阻断设置打开无障碍授权页，离开后还有延迟 500 ms 的旧权限查询。独立用例在组件卸载后推进 1 秒，复现了额外调用。移除定时器，沿用系统返回事件和原生监听后，阻断设置及权限的 26 项用例通过。下表只列修复后重新构建的结果。
- 第 9 版修复休息后一直使用到期时，诊断遗漏结果和再次使用时长的问题。修复前 53 项定向原生测试有 5 项失败，诊断页 20 项有 1 项失败。修复后补测新会话不会结算旧观察、离开满 30 秒再回来不会改写结果。覆盖实时切换、延迟重放、跨过截止的一段、校时与紧急窗口。
- 第 10 版在休息结束前，先保存上次计时点之后已核实的受限应用用时和毫秒余量。保护暂停时不计入用时。自动中断先持久化中断决定，避免统计写入失败后误判为完成。两项模拟器相关回归先在旧代码失败，又用写入故障复现中断标记缺失。修复后增加使用跨过中断边界的回归，8 套定向测试共 130 项通过。

### 源码绑定检查

| 检查 | 实际结果 |
| --- | --- |
| Vitest | 30 文件，473/473 通过，2 workers |
| 页面与交互 | 63/63，通过 320、393、1280 三档宽度的 49 项 Web 检查及 14 项模拟原生桥接场景。无页面或控制台错误、异常请求或资源失败。人工检查 13 个页面和关键弹窗。模拟品牌场景只验证展示 |
| Android JVM | Play 53 套 576 项，Domestic 54 套 609 项，无失败、错误或跳过 |
| Lint | 两渠道均无错误或致命问题，Play 34、Domestic 35 条警告，包含资源、版本兼容、视图构造与长按可访问性等 |
| Web、Capacitor、Android | TypeScript 与 Vite 构建通过。48/48 份网页文件哈希一致，额外 2 份运行时文件。两渠道 Debug / AndroidTest 组装通过。双渠道 JVM、Lint、R8 和 unsigned 构建通过，Room schema 无差异 |
| 品牌与工程规则 | 27 份派生资源通过。11 份旧整屏图替换为方形启动矢量。Provenance 20/20，Release 8/8，签名安全负向回归 8/8，未使用生产密钥 |
| 隐私 | 静态测试 16/16，154 个文件，0 项违规。构建后独立验证两份 APK 及两份 unsigned 产物均无 `INTERNET` 及自动加载表情字体的初始化项，桥接日志和 WebView 调试关闭。静态检查不能证明运行时行为 |
| 依赖 | 显式使用 `https://registry.npmjs.org`，生产依赖 high 和全依赖 critical 两次均 `found 0 vulnerabilities`。历史本地 `registry.npmmirror.com` 返回 404 / NOT_IMPLEMENTED 仍为 **BLOCKED / NOT_PASS**。不把本地与 CI 的审计结果互换 |

### 本轮本地工件与可安装交付

目录 `D:\AI_code\flowbreak-delivery\20261227-rest-trial-92a469e\`，另附中文说明、离线页面预览、`trial-manifest.json` 与 `SHA256SUMS.txt`。本地试用版可调试，最低 API 24，目标 API 35。唯一 Android Debug 证书 SHA-256 为 `dcabfd7e9af8c996b48475269849ad6185d670bbb93c6212d924db9a24ed11a7`，APK v2 签名验证通过。证书或版本不兼容应停止更新，不清数据、不卸载、不降级。

| 用途 | 文件 | 包名 | 字节 | SHA-256 |
| --- | --- | --- | ---: | --- |
| 国内试用 | `FlowBreak-domestic-rest-trial-92a469e.apk` | `com.flowbreak.app.cn` | 4799549 | `7c0409752751748845bd27e2316a6ec725bd028714c2216c394eda3340f2d60c` |
| Play 试用 | `FlowBreak-play-rest-trial-92a469e.apk` | `com.flowbreak.app` | 4793751 | `88b29d1172781886ce55edb65adb89e3b930886762532dd1d01ccea0b40e7d2c` |
| 本地 unsigned，仅核验 | `app-domestic-release-unsigned.apk` | `com.flowbreak.app.cn` | 1324177 | `c71097a28fbd0c346bc0fe9127cb61798200df4a98c5a5c45ef6307d3e5f216a` |
| 本地 unsigned，仅核验 | `app-play-release.aab` | `com.flowbreak.app` | 2019343 | `eae368edd9a0d25b7dec76105d934166406c5d676f9f09461fe2982357a0aedf` |

两渠道 APK 拉回后与本地原文件哈希一致。国内版包含可选无障碍服务，Play 不含。另核对两份未签名 Release 的包内来源、实际版本、Manifest、R8 映射与运行时依赖清单，7/7 文件哈希一致。CI 工件与本地试用包使用不同版本和来源标识。

### Android 36 模拟器实测

本轮只使用独立 Android 36 模拟器、内置时钟与文件应用和正常时间流速。没有改动系统时间或操作真实手机。下文按源码分开记录。同类模拟器上的旧版也曾正确中断，不能据此认定 Redmi 或其他 OEM 已通过。

#### 第 10 版交付 `92a469e`

- 已核对第 9 版旧包，按渠道覆盖安装第 10 版。两份 APK 拉回后 SHA-256 与交付件一致，安装检查分别通过 6 项，测试 APK 哈希与第 7 版相同。国内版保留时钟 1,708,738 ms、文件 21,545 ms、两项目标、监控意图和原规则。安装前、安装后和首次启动后 Room 均为 1,729 秒、3 次完成、2 次已结束观察、1 次成功和 602 秒再次使用。Play 版仍未配置，统计为零。
- 国内版冷启动 `am start -W` 报告 2,141 ms。在与构建并行的模拟器上，约 7 秒的首次截图仍是启动页，随后进入首页并显示保护已开启。启动命令的返回时间不代表界面可用时间。
- 重测第 9 版跨应用中断问题。会话 `1798354471394` 中先访问时钟，返回桌面仍是 `RESTING`，再打开文件，累计达到 5 秒后中断。两项分别增加 3,035 和 4,835 ms，共 7,870 ms。Android 活动日志中时钟恢复至暂停约 3.03 秒，文件从首次启动到最后暂停约 4.97 秒，其间有一次切换。两个日志源的边界有细小差别。中断后的 2,565 ms 从中断点起算，今日统计从 1,729 增到 1,737 秒。无新窗口、无完成记录。
- 另一轮 `1798354526471` 进入时钟并持续约 33 秒，启动完成后 7.24、16.27、33.19 秒均已中断，完整使用增加 34,844 ms（含应用切换），与 Android 记录约 34.82 秒相符。中断前用时 6,877 ms，随后连续用时 27,967 ms，两项之和与完整增量一致。返回首页有中断原因。离开满 30 秒后连续时间归零，Room 保留 1,772 秒、3 次完成，未发新窗口。
- 会话 `1798354602083` 在 120 秒倒计时归零后仍等待确认，未增加休息次数。此时打开时钟约 2.67 秒再返回，未满 5 秒，状态仍为 `RESTING`。连点两次完成后，只增加 1 次休息（3 → 4），开启同一会话的 600 秒访问窗口。时钟累计从 1,746,617 增至 1,749,307 ms，文件保持 26,380 ms。两个应用按整秒汇总后共 1,775 秒。
- 在该窗口内再次使用时钟 11,911 ms。离开约 13 秒时已记录再次打开，仍未结算。约 39 秒时成功结算，已结束观察从 2 次增至 3 次，成功从 1 次增至 2 次，累计再次使用从 602 增至 613 秒。完成次数保持 4，访问截止始终为 `1798355485385`，今日累计 1,787 秒。统计页显示 29 分钟，文件显示不足 1 分钟。
- 已提前结算后又进入时钟，一直使用至同一窗口到期。剩余约 130 秒未显示条幅，随后可见倒计时，归零后收起。截止前连续用时为 0，今日累计继续增加。截止后的前三个新检查点分别为 804、10,892、21,054 ms，与检查点距截止的时间相同，与开机后经过时间相差至多 1 ms。此前的观察明细仍只有一次再次打开、一次成功（11 秒），未因再次进入或到期而重记。
- 同一轮继续使用时钟，5 分钟限额下，首次捕获两级提醒和阻断为 240,788、301,092、361,406 ms。两次提醒在 7.3 秒后的截图均已消失。整屏暂停页两次采样间隔 23,215 ms，持久化时间推进 20,129 ms，连续用时保持 361,406 ms。时钟 2,347,688 ms、文件 26,380 ms 均未增加。返回桌面并切换到 Play 版引导后，暂停页不再遮挡，国内版仍为 `BLOCKED`。数据库合计 2,373 秒，4 次完成，3 次结束观察。
- 实际查看应用选择、规则、偏好、首页、统计、休息引导与完成、中断提示、帮助、隐私和运行诊断。诊断显示 4 次完成、3 次结束观察、2 次停止刷屏（67%），与 Room 明细相符。Play 保留未配置状态启动，按系统设置依次开启两项必要权限，返回后分别为 1/2、2/2，进入保护规则页，没有启动第二套保护。国内版仍保持上述阻断计数。模拟器事件记录中未发现本轮应用崩溃或无响应。

#### 第 9 版 `238281c`

- 在第 8 版的同一 Android 36 模拟器上核验旧安装文件，从桌面按渠道覆盖升级。两份已安装 APK 与交付件 SHA-256 一致，两个渠道分别通过 6 项安装检查。测试 APK 哈希与第 7 版相同。
- 国内版保留时钟与文件的 1,072,826 和 19,238 ms、5 分钟限额、120 秒休息、监控意图和原完成标识。升级前、升级后和重开后 Room v4 都是 1,091 秒、1 次完成、1 次再次打开、0 次已结束观察。冷启动 `am start -W` 报告 1,453 ms，首页确认保护已开启。Play 版保留未配置状态，数据库汇总仍为 0。
- 在首页开启 120 秒手动休息。60、115、123 秒均为同一会话 `1798352046370`，未确认时没有新增完成记录，访问截止为 0。连点两次“完成休息”，完成次数从 1 增至 2，访问窗口归属本轮。开机后计时从 4,298,234 到 4,898,234 ms，正好 600 秒。
- 持续使用时钟至访问窗口到期。连续用时在截止前保持 0，截止后 3 次落盘为 153、10,215、20,246 ms，与墙钟相对截止的差值一致，与开机后经过时间相差至多 1 ms。回到完成页已提示到期。离开后连续用时从 30,188 ms 归零，Room 合计 1,712 秒。
- 与第 8 版相同场景，观察已结束。设备保存 `pullbackResolved=true`、`pullbackTargetMs=590882`，本次只生成 1 条再次打开和 1 条未停止刷屏的结果，记 590 秒。上轮未结束的记录未补写。
- 另一次手动休息中先开时钟、再开文件，单次均不足 5 秒。第一次返回桌面时仍在休息，第二次访问中断并显示原因。系统活动记录显示两次合计约 7.1 秒，使用检查点只增加 2,822 和 2,307 ms。中断判定正确，但少记了跨过中断的区间，触发第 10 版修复。
- 再次完成休息后使用时钟 12,020 ms。回到应用约 12 秒时观察未结束，约 39 秒时记录 1 次成功、12 秒，原访问截止不变。窗口结束后未重复入账。此时共 3 次休息、3 次再次打开、2 次已结束观察、1 次成功、602 秒。

#### 第 8 版 `12439b0`

- 这次从第 7 版的全新安装环境覆盖升级。两渠道先比对旧安装文件，从桌面执行同一 Debug 证书升级，保留数据，再拉回两包核对 SHA-256。每个渠道各 6 项安装检查通过，测试 APK 哈希与下文第 7 版相同。没有把第 7 版的全新安装写成第 8 版首装。
- 国内版原有的系统时钟目标、15 分钟限额、120 秒休息、监控意图、两项必要权限、中断标识、累计 33,613 ms 和 Room v4 的 33 秒、0 次休息均保留。Play 原先未配置，仍未授权，Room v4 的统计为 0。国内版冷启动的 `am start -W` 报告 1,612 ms，启动后的首次截图显示设备待确认，稍后进入保护已开启状态。
- 国内版在保护开启时手动休息，进入时钟应用。第 7.18、16.22、33.16 秒的持久状态均为 `IDLE`，中断标识均为本次 `1798349665738`，窗口为 0。首页显示累计使用满 5 秒的中断原因。用时增加到 66,077 ms，Room 为 66 秒，完成 0 次。离开满 30 秒后连续计时归零，今日累计不变。应用选择、首页最近识别和统计均显示 Clock。
- 打开国内版独立告知后前往 Android 无障碍设置，未授权即返回。系统无障碍总开关读取为 0，应用仍显示未授权。原页面保留修改，保存后读回 5 分钟限额与 120 秒休息。
- 国内版用同一时钟应用验证 5 分钟限额。提醒和阻断首次捕获的连续计时依次为 240,172、300,378 和 360,584 ms。两条提醒在 7.3 秒后的截图均已收起。全屏阻断后两次采样间隔 23,150 ms，写入时间推进 20,067 ms，连续使用保持 360,584 ms，今日累计保持 426,661 ms。
- 从阻断页直接进入 120 秒休息。约 60、115、123 秒仍是同一轮，归零后等待确认，数据库完成次数 0。连点两次后增加至 1，访问窗口与完成记录均归属会话 `1798350210037`。系统时间检查点与截止分别为 1,798,350,343,122 和 1,798,350,943,122 ms，开机后计时为 2,457,707 和 3,057,707 ms，差值均为 600,000 ms。
- 访问窗口里连续使用时钟，今日累计继续增加，连续用时保持 0。约剩 130 秒时没有浮条，110、63、14、4 秒时显示相应倒计时。到期约 6 秒后浮条已消失，最近一次保存的检查点仍在截止前 2,120 ms。随后两次保存时，连续使用 7,912 和 27,982 ms，均精确等于保存点距窗口截止的时间。返回完成页提示访问窗口已结束。离开目标满 30 秒后连续计时归零，累计保留 1,043,074 ms，Room 为 1,043 秒、1 次完成。
- 在时钟和文件两个受限应用间切换，连续用时依次为 7,286、27,209、47,269、48,990 ms。分别增加 29,752 和 19,238 ms，和连续用时一致。离开满 30 秒后连续用时归零。Room 从 1,043 秒增至 1,091 秒，按应用分别记 1,072 和 19 秒，检查点保留各自余量。
- 此时诊断显示已结束观察 0 次、再次使用 0 秒。`pullbackSawTarget` 和 `pullbackReturnReported` 为真，`pullbackTargetMs=585362`，`graceUntil=0` 但 `pullbackResolved=false`。原生已清空窗口，观察未能结算。第 9 版修复后不推算补填旧结果。

#### 第 7 版 `9174bad`

- 沿用第 6 版的 Google Play API 36 模拟器。先比对原安装文件，再从桌面同签覆盖升级，未清数据。拉回两个安装包并与本轮交付文件逐个比对。国内版和 Play 每个渠道均通过 6 项安装检查，覆盖应用身份、联网权限、启动项、桥接、渠道能力和资源路径配置。AndroidTest APK 的 SHA-256 分别为 `86ede4bd59495a0fc2fa539eb6bd760034fc20cd3d9076605a25331a1fd98a7a` 和 `a247414d2a9bd98beafe8bffccb5ee1084763171b54e1f8c4e9612aa9cd0bdca`。另在新建的干净系统确认两包均不存在后全新安装，并重做上述检查。再次拉回的两份 APK 哈希和测试 APK 身份一致。
- 两版的系统时钟目标、15 分钟限额、120 秒休息、国内版暂停和 Play 版开启意图均保留。国内版前一轮中断标识未丢。升级前后数据库均为 v4，历史累计和完成次数均为 0。非零数据的验证另列。
- 国内版暂停保护，手动休息后打开受限时钟。7.23、16.15、33.25 秒附近均为 `IDLE`，中断标识与本次休息一致。回首页显示累计使用 5 秒的中断原因，未获得窗口，休息次数为 0。Play 侧恢复同一段受限应用历史，连续用时 35,276 ms，离开后归零，今日累计仍为 35 秒。
- Play 版在保护开启时手动休息。120 秒归零后仍为 `RESTING`，完成次数 0。连点两次完成后仅增加到 1，完成标识、窗口归属与开始会话一致。开机编号为 4，墙钟和单调截止分别为 1,798,347,005,896 和 954,379 ms，与确认检查点差值均为 600,000 ms。切换应用后仍显示 06:34，回读剩余 393,611 ms。窗口内今日累计从 35,276 增至 177,332 ms，连续使用仍为 0。
- 国内版处于空闲暂停时，3 轮冷启动 `am start -W` 为 1,075 / 1,173 / 1,160 ms，热启动为 73 / 78 / 84 ms。6 张画面均为暂停状态，未见新增应用无响应。系统启动耗时不等于页面可操作耗时。首次启动约 5 至 7 秒截图仍可见启动图，稍后页面正常。模拟器改用 4 核、3,072 MB，与上一轮资源不同，不能作同条件性能对比。
- 持续使用时钟直至窗口自然到期，约剩 110、16、5 秒时顶部提示可见，到期后消失。到期后 5,981 ms 读取偏好时，最近保存的检查点仍在截止前 4,096 ms。随后两个新检查点距截止分别为 16,007、26,039 ms，连续用时正好为 16,007、26,039 ms。实时界面和最近一次写入的时间点需分开核对。返回完成页显示“访问窗口已结束”。离开目标满 30 秒后连续计时归零，累计仍为 431,762 ms，Room 为 431 秒和 1 次完成。
- 从桌面同版覆盖 Play 的第 7 版。安装前、安装后和重开时，累计毫秒、数据库整秒、休息次数、完成标识、目标和保护意图均未变化。该对照仅验证非零数据的同版覆盖，未使用正式证书。
- Play 版从设置页把限额由 15 分钟改为 5 分钟并保存，再打开受限的时钟。首次抓到 80%、100%、120% 阶段的检查点分别为 241,140、301,412、361,678 ms。两次提醒均在后续 7 秒多的截图中消失。整屏阻断时检查点继续前进 20,120 ms，连续用时和每日累计分别停在 361,678、793,440 ms。从阻断页进入新一轮，归零时计数仍为 1。再次连续点两次仅增加到 2，窗口仍为整 600,000 ms。
- 该窗口还剩 587,820 ms 时记下状态，随后保留数据重启。开机编号从 4 变为 5。先开国内版，仍暂停。Play 服务启动前读到旧偏好，随后无需打开 Play 版，服务即恢复心跳并把旧窗口清零。打开后连续用时 0、数据库 793 秒、2 次休息及原有毫秒余量全部一致。事件日志未见新增应用无响应、崩溃或资源变化导致的页面重建。
- 新系统上，国内版首次启动 `am start -W` 报告 8,297 ms，Play 版为 1,842 ms，两者打开顺序不同。通过系统设置逐一给国内版授权，界面从 0/2 变为 1/2、2/2。未开无障碍，选择 Clock，限额 15 分钟、休息 120 秒。归零约 5.2 秒后仍为 `RESTING`。未点完成即打开 Clock，第 7、16、33 秒均为 `IDLE`，中断标识与本轮匹配，没有窗口。首页和统计为 0 次完成。偏好里保留 33,613 ms，Room 为 33 秒。离开目标满 30 秒后连续使用归零。统计页把 Clock 显示成 Deskclock，由此补了第 8 版的回归测试。Play 版停在未授权的设置页。

#### 第 6 版 `df636c2`

- 全新安装和第 5 版升级两条路径上，两个渠道均逐包拉回，SHA-256 和对应文件一致。每条路径每个渠道各 5 项安装检查通过。国内版和 Play 分别保留暂停、开启状态。升级保留目标、配置、累计用时毫秒数和已完成的休息。系统安装时曾露出受限的时钟应用，Play 重新打开时增加 16,306 ms。另从桌面对照，同版覆盖前后均为 1,170 秒、2 次休息。
- 在新模拟器上，两渠道重新读取使用情况访问和悬浮窗权限，从 0/2 到 2/2。未启用无障碍。选时钟、限额 15 分钟、休息 120 秒。国内版暂停时，手动休息中打开时钟，7、16、33 秒均为 `IDLE`，中断会话匹配，无新窗口。Play 的脱敏分享和完整导出都核对了文件名与系统选择器，未外发。
- Play 另一台升级机上，120 秒休息后连点完成只增加一次，窗口长 600,000 ms。到期时保持时钟在前台。4 次读数中连续用时分别为 2,286、12,652、12,652、23,271 ms，均等于检查点减去截止时间。离开目标满 30 秒后连续时间归零，累计仍保留。返回旧完成页仍可见过期文案，导致下一版增加完成页回读。
- 2 核、2,560 MB 的 Google Play 镜像在高负载启动期间多次出现系统界面无响应。一次保留数据重启后，国内版有一次焦点事件超时 5 秒，系统 CPU 约 99%，抓取时主线程可运行。系统调整资源路径引起页面重建，向已退出的线程投递任务的两条警告均晚于超时，未证明因果。国内版暂停保护后做 3 轮冷、热启动，`am start -W` 分别为 2,205 / 1,654 / 1,686 ms 和 314 / 310 / 289 ms，无新增应用无响应。再重启仍观察到页面重建和系统界面无响应，未见第二次应用无响应。国内版保持暂停，Play 恢复心跳。

#### 第 5 版 `81f7862`

- 两渠道分别在第 4 版上升级，并在另一台模拟器全新安装。国内版将限额调为 5 分钟，首次看到两次提醒与整屏阻断时连续用时分别为 240,124、300,372、360,623 ms。整屏遮住目标期间连续用时保持 360,623 ms，累计保持 771,606 ms。阻断页可进入休息，归零后连点完成只记一次。
- 暂停保护后手动休息，进入时钟约 33 秒，第 7、16、33 秒均已中断，返回首页有原因。另一渠道完成两分钟休息，观察窗口最后两分钟的顶部提示和到期切换。该版发现跨过截止时刻的首段时间有漏记，第 6 版改为在截止处分段。

#### 第 4 版 `16d15ad` 与相邻构建

以下为历史对照。本轮分别做过同一证书第 3 版升第 4 版、使用中间构建覆盖安装、全新安装。表格记录第 4 版的行为，仅供和后续版本对照。

- 全新安装与保留数据覆盖安装均从设备拉回两渠道 APK，哈希与交付文件逐一相同。每种路径每个渠道的 5 项安装检查通过，覆盖身份、权限、启动项、桥接配置、无障碍渠道差异。全新安装时系统界面出现过一次无响应提示，选择等待后恢复，弹窗指向 System UI。
- 在已有中间版本的模拟器上覆盖安装，国内版保留时钟目标、开启意图、15 分钟限额与 120 秒休息。全新安装时模拟器经 AppOps 授予使用情况访问和悬浮窗，应用重新检测从 0/2 变成 2/2。未授权无障碍。

| 操作 | 观察 |
| --- | --- |
| Play，使用两段，中途短暂离开，再离开 30 秒以上 | 连续时间 16,292 → 28,933 → 0 ms。当天累计 16,292 → 28,933 → 28,933 ms |
| Play，5 分钟限额 | 首次捕获两次提醒和阻断时为 240,051、300,376、360,718 ms。两次浮条均自动收起。阻断层停留约 21 秒，检查点推进，连续时间和今日累计保持 360,718 和 389,651 ms。离开后仍显示受限应用已暂停 |
| Play，暂停保护，休息中进入受限应用约 11 秒 | 先核对中断标识与本次休息一致，未回页面前结束本应用进程。首次重开首页显示中断原因，再次重开没有重复提示 |
| 国内版，暂停保护，手动休息时使用目标约 33 秒 | 约 7、16、33 秒采样均为 `IDLE`，中断标识匹配，访问窗口为 0。返回首页显示中断原因，没有旧倒计时 |
| 国内版，暂停保护，手动休息 120 秒 | 系统返回弹窗确认，再按返回继续。暂回桌面后仍是同一会话。到 0 等待提交，连续点击两次完成，首页从 0 增至 1 次。完成与数据库标识一致，窗口为 600,000 ms，保护仍暂停 |
| 国内版，保护开启，休息结束尚未确认 | 超过 120 秒后仍是 `RESTING`。进入目标约 10 秒后中断标识匹配，未获访问窗口，返回首页有说明 |
| Play，保护开启，正常完成 120 秒休息 | 设备记录与完成标识一致，访问窗口恰为 600,000 ms，保护保持开启 |

### 运行时网络观察

[Issue #40](https://github.com/guo6x/flowbreak/issues/40) 仍未关闭。工程候选移除了 `INTERNET` 和 AndroidX 自动表情字体初始化项。分别检查源清单、合并清单、成品和安装态。构建中仍保留生命周期初始化。参见 [AndroidX Emoji2](https://developer.android.com/develop/ui/views/text-and-emoji/emoji2)、[Android WebView 网络加载规则](https://developer.android.com/reference/android/webkit/WebSettings#setBlockNetworkLoads(boolean))。

#### 第 8 至第 10 版

- 同一 Android 36 模拟器保留数据升级。第 8 版流程采样 13 次，升第 9 版前另测 1 次。第 9 版安装后 12 次，第 10 版安装后 17 次。第 10 版覆盖休息中断、完成、离开后再次使用、窗口截止、整屏阻断、诊断、隐私、Play 权限与初始设置。
- 在这些采样点，两渠道各自的应用 UID 及带标签计数均为收发 0 字节。其他 UID 有网络流量。这里只观察了指定系统的计数，无法据此排除系统代办请求，未定位早期版本流量来源。

#### 第 7 版

- 从第 6 版升级的系统上采样 14 次。新系统另采样 13 次，覆盖启动、授权、应用选择、开始保护、违规中断、统计、诊断、隐私和 Play 权限页。两台系统内两个应用 UID 的接收与发送始终为 0 字节，其他 UID 有流量。此结论仅限这些采样。

#### 第 6 版与第 5 版对照

- 第 6 版新机初始两渠道均为 0 / 0。第一次授权前国内版为 2,800,776 / 14,549，进入选择应用时为 2,864,940 / 15,248，之后至两轮重启和分享面板结束未再增加。带标签 `0x6001` 的数字与汇总相同，不重复相加。Play 全程为 0 / 0。当时字体查询涉及的进程和应用进程不同，无法归因。
- 第 5 版全新安装的 25 次采样中，两渠道均为 0 / 0。两轮结果不同，保留异常记录。

#### 第 4 版及更早构建

全新 API 36、Google Play 系统镜像、无个人账号或个人数据。先跑包身份测试，再首次打开页面。按两个包分别查 UID，核对应用进程和前台页面。强制刷新 Android 网络统计后，按各 UID 的 `tag=0x0` 汇总收发字节，另查带标签数据，避免重复相加。同机其他 UID 在采样期有流量。系统界面弹窗选“等待”后继续，不据此判断产品冷启动耗时。以下数字为从基线起的累计字节，采用接收 / 发送顺序。

| 阶段 | 国内版 | Play 版 |
| --- | ---: | ---: |
| 安装检查后、首次打开前 | 0 / 0 | 0 / 0 |
| 国内版引导、权限、选应用、开启保护、休息 | 0 / 0 | 0 / 0 |
| Play 首次进入引导，尚未授权 | 0 / 0 | 2,872,169 / 18,429 |
| Play 授权、选应用、国内版返回和分享面板、Play 开启保护并进入休息 | 0 / 0 | 2,872,169 / 18,429 |
| Play 完成休息、完整导出与脱敏诊断面板 | 0 / 0 | 2,872,282 / 18,469 |

- 两版完整导出及脱敏诊断均显示预期文件名和系统选择器，随后取消，没有挑选接收方或外发。两次进入 Play 分享面板均未观察到新增字节。
- 首次非零读数与 `tag=0x6001` 的收发数一致。系统的其他 UID 也有同一标签。Google Play 服务进程在同一时间段记录过字体查询与下载完成，现有信号无法把这次传输和某次字体访问一一对应。[Android TrafficStats](https://developer.android.com/reference/android/net/TrafficStats#setThreadStatsUid(int)) 支持有权限的组件将流量记到另一个 UID。
- 中间构建 `a51e109` 在另一台干净设备上表现不同。国内版首次设置阶段先后出现 689,369 / 9,246 和 798,889 / 9,486，Play 为 0 / 0。覆盖`16d15ad`后该设备上述数值未增长。这两次观察不足以锁定具体渠道、字体服务或页面为根因。
- 这里只测了授权模拟器的应用级计数、特定页面和时间窗。未获取可归因的目的地、请求内容或系统代办链。不能据此断言设备没有通信，也没有证据表明上传了使用记录。未验证实际发送后的第三方应用或生产签名成品，正式申报前需单独复核。

## 历史 OEM 体验与恢复保护复验（2026-10-25，b2e2d01）

当时的运行时源码为 `b2e2d011fce54ac415d8a058a2745c5e71c3bdba`，版本号 3，版本名 `trial-oem-b2e2d01`。该节中的“本轮”指 10 月的验证，不能用来认证 12 月的候选。后继文档提交 `707c59d` 的 [CI](https://github.com/guo6x/flowbreak/actions/runs/40199111915) 为 `verify=SUCCESS`、`release=SKIPPED`。

### 功能范围与独立复审

1. **两渠道后台指引**：Play / Domestic 的 Android 权限页均提供品牌手动步骤，未知品牌给通用指引；打开设置不算获得白名单。vivo/iQOO 仍拒绝保护，不继续引导权限。实现、自动化、真机三层矩阵及官方正文/仅入口的区别见 [OEM_COMPATIBILITY.md](OEM_COMPATIBILITY.md)。
2. **原生入口容错与真实状态**：私有或标准设置入口不可达时依次回退应用详情、系统首页；全部不可达则拒绝且仅结算一次。Play 无障碍与不适用 API 保持原有 no-op，不新增授权。API 28+ 的 `isBackgroundRestricted()` 是标准限制快照，缺服务/读失败/旧 API 为 `unknown`，不能当成厂商保活或原生服务健康。
3. **首页显式恢复**：仅对仍有本地与原生开启意图、配置/目标和硬权限满足但保护未生效的状态提供恢复；请求前复查，暂停/未配置/不支持不重启。恢复与开关互斥、单飞，不翻转 Zustand 意图来触发 GlobalMonitor 重复 start，也不自动循环。只有原生确认才显示 ACTIVE；请求成功但未确认只显示等待设备心跳。

独立只读复审覆盖本轮前端、原生入口/状态、测试夹具与文档，发现三项新增 P2；均先复现失败、再补最小修复与回归：

| 新增问题 | red→green 验证与修复边界 |
| --- | --- |
| 后台设置先成功再失败仍保留旧成功提示 | 旧实现残留「请在系统中确认」；本次请求前重置状态，失败保留真实错误和手动提示，不冒充打开成功 |
| 恢复中的旧启动请求覆盖新暂停意图 | 延迟 save → 其他入口暂停/已 stop → 旧 start 持久化后拒绝，旧实现缺补偿 stop；现无论恢复成功/失败均尊重新暂停，停止再失败保留原恢复错误及停止失败原因 |
| 不支持机型缺硬权限时仍显示「去授权」 | UNSUPPORTED + 两项权限 false 的组合在旧实现出现授权引导；现不支持状态优先，保护禁用且无授权/恢复入口 |

修复后本轮审查范围无剩余新增 P0/P1/P2。该结论不关闭历史 `FB-P1-08` / `FB-P1-05`，不提供新的 OEM 真机 PASS，也不提升 Gate F/G/H/I。

### 本轮检查结果

| 检查 | 当前结果与证据范围 |
| --- | --- |
| 最终全量 Vitest | **396/396 PASS**，29 files，`maxWorkers=2`，438.55s；绑定冻结后的本轮源码。日志 `.tmp/oem-frontend-source-final-20261025.log`。此前 393 项通过属于最后三项 P2 回归补齐前的阶段结果，不作为最终数量 |
| 定向前端回归 | Dashboard **74/74 PASS**；Permissions **28/28 PASS**，含上述失败组合。既有 single-flight 15s 用例曾在宿主争用下超时；保留该失败，不降低门禁。原样 74 项重跑及最终 396 项全量均通过，未修改 timeout |
| Play / Domestic JVM | **508/508 / 541/541 PASS**，51/52 suites；JUnit XML 0 failure、0 error、0 skipped。模拟原生设置启动与平台状态，不认证私有入口在真实 OEM 上可达 |
| Play / Domestic Lint | **0 error / 0 fatal**，44/45 warnings。warnings 如实保留，不称零告警 |
| 最终 TypeScript / Vite Web build | **PASS**，3m7s；Web、同步、原生构建和工件核验各自记录，不以 Web build 替代后续阶段 |
| Brand / Provenance / Release / Privacy static | **36/36 / 20/20 / 8/8 / 15/15 PASS**；第一方静态审计 **146 inputs / 0 violations**。机制回归不等于最终工件来源核验；声明 INTERNET，不推导零运行时联网 |
| Portable signing security | **8/8 PASS**；仅负向/安全机制回归，未读取、恢复或使用实际生产密钥，不关闭 Gate G |
| 官方 npm audit（本地） | 显式 `--registry=https://registry.npmjs.org`；`--omit=dev --audit-level=high` 与 `--audit-level=critical` 均 **0 vulnerabilities** |
| 默认镜像 npm audit（历史环境阻塞） | `registry.npmmirror.com` 的 404 / NOT_IMPLEMENTED 仍为 **BLOCKED / NOT_PASS**，不以官方端点成功抹去历史环境失败 |
| 最终源码绑定 UI smoke | **59/59 PASS**；使用绑定 b2e 的新 dist，45 项为 `WEB_PREVIEW_ONLY`，14 项为 `SYNTHETIC_NATIVE_BRIDGE_ONLY`（7 场景 × 320/393px）。证据目录 `.tmp/oem-ui-source-b2e2d01`；模拟桥接仍是浏览器，不是 Android/OEM 测试 |
| 最终 Web → Android assets / 构建 | **PASS**；串行同步后 dist 的 **51/51** 文件 SHA-256 一致（另有 2 个生成文件）。双渠道 Debug / AndroidTest 组装及 unsigned Release 矩阵全部成功，Gradle **36m47s / 395 tasks**（162 executed、233 up-to-date）；Room schema 无差异。日志 `.tmp/oem-source-build-b2e2d01.log`。组装不等于执行 instrumentation |
| 最终 APK/AAB 来源与交付清单 | **PASS**；最终二进制的 provenance、包名/版本、Manifest、R8、runtime inventory 与 unsigned 状态逐项通过，Release `SHA256SUMS` **7/7** 一致；Debug 交付身份与唯一 Debug 证书另行核对。准确 hash 与目录见下节，不复制上轮值 |
| API 36 AVD installed identity | **NOT_COMPLETED / INSTALL_ENVIRONMENT_ERROR**；首份 Play Debug 的 `adb install -r` 返回 `cmd: Failure calling service package: Broken pipe (32)`，本轮流程退出 1。未取得 b2e 新包的 installed APK hash，Play / Domestic 的 `ApplicationIdentityInstrumentedTest`（各 2 项）均未执行，不记 PASS。日志 `.tmp/oem-avd-identity-b2e2d01.log`。该安装环境错误不足以推断应用缺陷；AVD 范围仍仅 `SIMULATOR_ONLY`，不验收 OEM 计时/阻断/保活 |
| 后继文档 HEAD 云端 CI | 本表是推送前本地收据；对应提交的最新 hosted 状态、精确 HEAD 与 Run 见 [PR #29 checks](https://github.com/guo6x/flowbreak/pull/29/checks) 和最终 PR 回执，不手工缓存、继承旧 Run 或以本地核验代替 |

### 历史 b2e 本地工件与试用包

构建与工件均绑定完整 b2e 源码及 `versionCode=3` / `versionName=trial-oem-b2e2d01`。以下 Release 验证目录为本地收据，不是 GitHub hosted Run：

`.tmp/local-release-verification/b2e2d011fce54ac415d8a058a2745c5e71c3bdba-20261025T132100Z-6531d1cbe23448599992eef71e99d4bf/`

| 工件 | SHA-256 | 用途 |
| --- | --- | --- |
| `app-play-release.aab` | `b5a289b6dda850cec81b8d5faa54a67f25c3697680e6718e90f61c1c3414dcdc` | `signed=false`，构建/来源验证，不能直接安装 |
| `app-domestic-release-unsigned.apk` | `04b3deab68549a5d7edbe06e9d4e5535a34d7a2445310957dc915e7503e5491a` | `signed=false`，不能当作可安装分发包 |
| `FlowBreak-domestic-oem-trial-b2e2d01.apk` | `c742499fde0c2ecf3d9664350db27d0ebcabca77af4d15f1d6caa070859e9923` | Domestic Debug，`com.flowbreak.app.cn`，知情自愿工程试用 |
| `FlowBreak-play-oem-trial-b2e2d01.apk` | `df5f948897537d5d54dd69630e5c0cd690b326f43e0e30208ebccb8bd6f31350` | Play Debug，`com.flowbreak.app`，知情自愿工程试用 |

可安装的两份 Debug APK 位于仓库外 `D:\AI_code\flowbreak-delivery\20261025-oem-trial-b2e2d01\`，附 `trial-manifest.json` 和 `SHA256SUMS.txt`。两渠道使用同一个且唯一的 Android Debug 证书，SHA-256 为 `dcabfd7e9af8c996b48475269849ad6185d670bbb93c6212d924db9a24ed11a7`；不是正式发行证书，也不保证覆盖既有正式签名或更高版本安装。未读取或使用生产密钥，APK/签名材料不加入 Git。本轮 AVD 因安装环境错误收尾为 `NOT_COMPLETED / INSTALL_ENVIRONMENT_ERROR`，没有 installed hash 或已执行 instrumentation 收据，不能将工件核验当成已安装验证，更不能称作真机验收。

### 2026-10-25 云端基线与交付边界

- 2026 年 10 月 OEM 调整前的云端 `37e1f05ac2adeba9bd72d289a2b208fe18ca84d7` / [Run `40188434455`](https://github.com/guo6x/flowbreak/actions/runs/40188434455) 已核实 `verify=SUCCESS`、`release=SKIPPED`。这是历史 SHA 的记录；release 跳过属于 PR 策略，不表示完成签名或发布，也不认证 `b2e2d011…` 或后继文档 HEAD。
- 10 月的 `b2e2d01` 只完成了本地工件核验。该次 AVD 安装因环境错误未完成，未取得已安装包的哈希，未执行两渠道身份测试。`a15b54d…` 与 `dca4f205…` 的工件、签名和 AVD 结果仅适用于各自版本。
- 当时未操作真实手机、使用生产签名、创建 tag 或提交商店。**Gate F = FAIL，G/H/I = PENDING**；取消固定 24 小时要求不等于设备失败已解决。

## 上轮 a15 代码、页面与工程复验（历史，2026-10-25）

本节及下属小节均为 10 月更早的历史记录。历史源码/测试锚点：`a15b54d5e88ea59245a724c3cb29eb4820583ca9`，基于 `edf5def5af41e3daa9eceb318c55b8ada8bfd93f`。当时的后继资料提交未改变运行时代码；这些结果仅适用于当时的源码。

| 检查 | 上轮历史结果 |
| --- | --- |
| Vitest / TypeScript / Vite | **336/336 PASS**，28 files；`npm run build` PASS。新增测试包括 support mailto、慢查询单飞/快速 reject 后等待其他查询、无激活/无 API/抛错振动路径。测试环境已有 act/Recharts/AudioContext 提示与真实浏览器 console gate 分开记录，不称测试 stderr 为空。 |
| UI smoke | **45/45 PASS — WEB_PREVIEW_ONLY**；13 路由 × 320/393/1280px，另含导航、合成统计、Web 休息操作与完成态、小屏退出按钮可达性；0 `pageErrors`、0 `consoleErrors`、0 非本地请求、0 失败资源。帮助/隐私的六个视口场景均只包含精确无 query 的支持 mailto。 |
| Play / Domestic JVM | **495/495 / 528/528 PASS**；49/50 suites，JUnit XML 0 failure、0 error、0 skipped。新增 Activity 未附着时的异步成功/拒绝/延迟四项，以及 vivo/iQOO 保存而不调起服务两项。 |
| Lint / Debug / AndroidTest assemble | Play/Domestic Lint 均无 error/fatal，44/45 warnings；两个渠道 Debug 和 AndroidTest APK 均组装 PASS。仅组装不表示 instrumentation 已执行；实际安装执行另记。 |
| Brand / Provenance / Release / Privacy static | **36/36 / 20/20 / 8/8 / 15/15 PASS**；第一方静态审计 143 files / 0 violations，声明 INTERNET；不能据此推出最终二进制零联网。 |
| Portable signing security | **8/8 PASS**；测试密码不入 argv/log、不可信归档器被拒、无安全后端则 fail closed；没有读取或恢复实际生产 vault，不关闭 Gate G。 |
| 官方 npm audit（本地） | 显式 `--registry=https://registry.npmjs.org`，`--omit=dev --audit-level=high` 与 `--audit-level=critical` 都为 **0 vulnerabilities**。依赖文件未因本轮发生修改。 |
| 默认镜像 npm audit（历史环境阻塞） | `https://registry.npmmirror.com` 的 `404 / NOT_IMPLEMENTED` 保持 **BLOCKED / NOT_PASS**；官方 registry 的成功不修复镜像审计端点。 |

回归可信度记录：单飞测试在修复前确实出现 expected 1 / actual 6，普通慢请求与快速 reject+慢 sibling 两种路径均做了 red→green；目标保存测试在门禁修复前确实调起了不支持设备的服务。UI 新鲜度负测拒绝旧 dist，v2 新增 console gate 抓到无手势振动拦截（44 页面断言通过但总结果 FAIL）；修复后 v3 才是 45/45 与 0 console error。最初 TypeScript 对测试中直接删除 Navigator 非可选字段报错，改用 `Reflect.deleteProperty` 后 build 通过，未放宽编译或浏览器门禁。

最终页面证据：`C:\WINDOWS\TEMP\flowbreak-ui-smoke-20261025-final-v3\results.json` 及 53 张截图。320×740 REST 容器 `scrollHeight=767/clientHeight=740`；滚动后按钮 top/bottom 为 `691.69/739.69`、左右 `20/300`，完整可达。保留已有内层滚动，无需布局补丁；初始首屏裁边不记作不可达 P2。截图与合成统计不是 Android/OEM 验收或商店最终取材。

历史离线集成简报曾在 320/393/1280px **3/3 PASS**，不计入产品 45/45 或真机结果；该简报仅重复状态，已在文档清理中移除，原文和修正可从 Git 历史恢复，不作为现行入口继续维护。

上轮 Android 构建曾因 `cap sync` 与 Gradle 同时操作生成目录而失败（EBUSY / missing generated build.gradle），该失败不记 PASS；随后串行同步并重跑双渠道矩阵成功。该历史批次以如下源码绑定工件为准，不能用先前并行组装的 APK 冒充该批最终工件。

### 上轮源码绑定构建与 unsigned 工件（历史）

- 源码 `a15b54d5e88ea59245a724c3cb29eb4820583ca9`；本地工程版本 `versionCode=2` / `versionName=ci-local-a15b54d`，不表示正式发布版本。`SOURCE_COMMIT_SHA` 与 `GITHUB_SHA` 均绑定该完整 SHA；只允许资料文档 WIP，不把工作树说成全 clean。
- 顺序执行 Web build → provenance → `cap sync` → Web asset sync，`dist → Android assets` **51/51 SHA-256 一致**（另有 2 个 Capacitor 生成文件）。使用 JDK 21 / Gradle 8.13，最终同批 `testPlayDebugUnitTest testDomesticDebugUnitTest lintPlayDebug lintDomesticDebug assemblePlayDebug assembleDomesticDebug assemblePlayDebugAndroidTest assembleDomesticDebugAndroidTest bundlePlayRelease assembleDomesticRelease` 全部退出 0（395 tasks，5m49s）。JUnit/Lint 最终 XML 的数量与上表一致；Room schema 无新差异。
- 之后串行生成两渠道 `ReleaseRuntimeClasspath` inventory；Play AAB 与 Domestic APK 的内嵌 provenance、从二进制独立读取的包名/版本、合并 Manifest、R8 mapping、runtime 清单和 unsigned 状态均复核 PASS。Play 不含无障碍服务，Domestic 包含；两者均声明 FGS specialUse。没有读取、使用生产签名或恢复实际密钥。
- `artifact-manifest.json` 中两项 binary 均为 `signed=false`；`SHA256SUMS.txt` **7/7 独立复算一致**。本地 verifier 首次因 PowerShell 续行失败；修正本地 helper、显式调用 ZIP 扩展 API，并识别 apksigner 的精确 unsigned 输出后完整通过。未放宽生产源码、编译或发布门禁。

| 本地 unsigned 工件 | SHA-256 |
| --- | --- |
| Play AAB | `17a515266f5c7ff02010688c7a14cf04365ddf4161339c51bbce4ccb0476037f` |
| Domestic APK | `fe9ea1679bda146af6b88b1009437b040278b5b3f8d8c3f25a921983cca8d2de` |
| artifact-manifest.json | `bfd6642c949d75cb38b3240e167ebe9a3ed9fee95212cae37a63fbf3cae1a7e6` |

本地证据目录：`.tmp/local-release-verification/a15b54d5e88ea59245a724c3cb29eb4820583ca9-20261025T062714Z-e5791e36fb8d4cd794c5431f9d8709d3/`。这些不是签名发布包，也不是最终文档 HEAD 的 hosted artifact；最终推送必须独立确认对应 SHA 的云端检查与产物。

### 上轮 API 36 AVD 安装身份复验（历史，SIMULATOR_ONLY）

- `Medium_Phone_API_36.0`，Android 16 / API 36，显式 serial `emulator-5554`；每次安装、拉包和 instrumentation 前确认 `ro.kernel.qemu=1`、`sys.boot_completed=1`。未枚举或操作真实手机，没有 wipe、uninstall、clear、降级或权限变更。
- 同批最终 Debug / AndroidTest APK 用 `install -r` 安装，Play `com.flowbreak.app` 和 Domestic `com.flowbreak.app.cn` 均成功；只执行 `ApplicationIdentityInstrumentedTest`，两渠道各 **2/2 PASS**（实际包名、FGS 存在且不 exported、Accessibility 仅 Domestic 存在并受正确权限保护）。没有把其他 instrumentation 场景记为已执行。
- `pm path` 唯一定位已安装 base APK 并拉取逐一对账：Play SHA-256 `7a6968de18fa1ae0c15f4c7e1accfaafcb12a27a24ea47f3ebb4e6a16885027c`；Domestic `2d051f404d5347f2b9bea4383428cc9c2159945a209da982f945d1629dd5251c`；均与本地同批源码绑定 Debug APK 相同。这些是 Debug 工件，不与上表 unsigned Release 混用。
- 输出与安装回执保存在 `.tmp/avd-identity-20261025T062717Z-adf4fd4cc8ab494f87c5a4be1981d0d3/`，不入 Git。该检查不证明任意 OEM 的计时、阻断、后台恢复、签名升级或 Beta 结果；**Gate F 仍 FAIL，Gate G/H/I 仍 PENDING**。
- 核验后仅关闭本轮启动的 `emulator-5554`，保留模拟器数据，不停止其他项目进程或 ADB 服务。

### dca4f205 云端复验快照（历史，2026-10-25）

- 精确源码：`dca4f205412b17cd34d414d879d6857a21b16ae2`；[GitHub Actions Run `40170229748`](https://github.com/guo6x/flowbreak/actions/runs/40170229748) 的 `verify=SUCCESS`、`release=SKIPPED`。后者是 PR 签名策略的预期跳过，不表示完成签名或发布验收。
- 云端 unsigned artifact：`flowbreak-unsigned-dca4f205412b17cd34d414d879d6857a21b16ae2`，[artifact ID `12589874425`](https://github.com/guo6x/flowbreak/actions/runs/40170229748/artifacts/12589874425)。下载后独立复算 `SHA256SUMS.txt` **7/7 匹配**；Play AAB 与 Domestic APK 的内嵌 provenance **2/2 匹配该完整源码 SHA**，版本与清单一致，均为 `signed=false`。
- 该 Run 的 production-high / all-critical npm audit（含回归后的两项复跑）均报告 **0 vulnerabilities**。这是 GitHub CI 对该精确 SHA 的结果，不是本地镜像的审计通过。
- 本快照仅认证该 SHA 和该 Run 的工程范围，不将本地 `a15b54d…` 工件冒充云端包，也不关闭 Gate F/G/H/I。后继文档清理 HEAD 仍须核对其自身成功的 workflow 和 artifact；不能借此历史绿色 Run 认证新 HEAD。

### 上轮文档清理与 a15 工程试用交付复核（历史，2026-10-25）

该上轮清理批次不改运行时代码、依赖或 CI。对上述 `a15b54d…` 同批 Debug APK 再次运行 apksigner：两渠道 v2 签名 PASS，证书均为 `C=US, O=Android, CN=Android Debug`，证书 SHA-256 为 `dcabfd7e9af8c996b48475269849ad6185d670bbb93c6212d924db9a24ed11a7`；不是正式证书。独立读取包名、`versionCode=2` / `versionName=ci-local-a15b54d`、最低 API24 和包内 provenance，复制到仓库外日期交付目录后 **2/2 hash 一致**，值与上方 AVD 拉包记录相同。

清理后本地再次复跑：Vitest **336/336**（28 files，单 worker，265.63s）、品牌 **36/36**、Provenance **20/20**、Release policy **8/8**、隐私静态 **15/15** 全部通过；仍是 143 个第一方输入、0 静态违规。全仓 38 份现存 Markdown 的 **121/121 相对链接有效**，Git 暂存差异空白检查通过。独立文档复审发现并修正历史取证方案被误称现行协议、已解决 iQOO 旧门禁被误写为当前支持等表述，未改变缺陷裁定。

交付文件为 `FlowBreak-domestic-trial-a15b54d.apk`、`FlowBreak-play-trial-a15b54d.apk`，另附中文安装/限制/反馈说明、`trial-manifest.json` 和 `SHA256SUMS.txt`；不把 APK 或签名材料加入 Git。此批只是知情自愿工程试用，不是生产签名、真实设备复验、无损升级承诺或 Gate I 通过。

## 历史快照入口

旧 PR #29 首轮、PR #42、体验分支（含早期失败 Run）及 `99fdcc2` 自动化计数集中保存在 [历史验证快照](archive/progress/verification-snapshots-through-20261025.md)，不在本页重复；其中 FAIL、NOT_EXECUTED、SKIPPED 和镜像审计 BLOCKED 仍保留原有含义。下文带日期的 OEM 记录保留为支持范围与证据模型的历史参考，不认证本轮候选。

## 1. 自动化测试层级

| 层级 | 命令 | 覆盖 |
| ---- | ---- | ---- |
| Frontend | `cd app && npm test`（Vitest） | 页面、store、rest-mode、状态判定等 React/TS 逻辑 |
| 品牌一致性 | `cd app && npm run test:brand` | 单一 SVG 派生的浏览器图标、Android launcher/单色图标与启动图；PNG 按像素比较、文本忽略 CRLF 差异 |
| 网页视觉 / 交互 | `cd app && npm run build && npm run test:ui` | Chromium 的逐页身份、三种宽度、导航、统计样本、Web 休息流程、溢出与资源/网络检查；仅 `WEB_PREVIEW_ONLY` |
| Play JVM | `cd app/android && ./gradlew testPlayDebugUnitTest` | Robolectric：状态机、前台追踪、服务恢复、统计等（Play 渠道） |
| Domestic JVM | `./gradlew testDomesticDebugUnitTest` | 同上（Domestic 渠道，含无障碍强阻断回归测试） |
| RecoveryIntegration | 包含在上述 JVM 任务中 | 前台服务重建/重启恢复集成测试 |
| Room migrations | 包含在上述 JVM 任务中 | schema 1→2→3→4 升级与幂等重放测试 |
| Build/Lint | `./gradlew lintPlayDebug lintDomesticDebug assemblePlayDebug assembleDomesticDebug` | 源码分析 + 双渠道 Debug 构建 |
| AndroidTest APK 组装 | `./gradlew assemblePlayDebugAndroidTest assembleDomesticDebugAndroidTest` | 仅组装 Play / Domestic instrumentation APK，不执行 connected tests |
| Release 构建 | `./gradlew bundlePlayRelease assembleDomesticRelease` | R8、资源压缩、Release Lint Vital（**未签名**产物） |

## 2. CI 做什么 / 不做什么

CI（`.github/workflows/android.yml`）在 master push / PR / 手动 dispatch 时执行 verify；签名 release job 仅允许 master dispatch 或发布 tag：

- 做：`npm ci`、npm audit 门禁（生产依赖 high 级 + 全依赖 critical 级）、`npm test`、`npm run test:brand`、`npm run test:provenance`、`npm run test:release`、`npm run test:privacy-static`、签名安全回归、`npm run build`、安装 Chromium 后 `npm run test:ui`、`npx cap sync android`、双渠道单测 + lint + Debug 构建、`assemblePlayDebugAndroidTest` / `assembleDomesticDebugAndroidTest`、Release 双渠道构建、R8 mapping 检查、Room schema drift 检查。
- 网页检查使用一次性合成数据，不连接真实手机；截图与 `results.json` 作为独立 `flowbreak-web-preview-<sourceSha>` artifact 保存（14 天）。即使后续步骤失败也尝试上传已有截图。空态和样本态的页面身份、请求错误均必须通过；截图仍需人工审美复核，不能由退出码代替。
- 做（Artifact Provenance 链，GATE C）：source identity 校验（checkout HEAD = `SOURCE_COMMIT_SHA`、工作区干净）→ 生成 `dist/build-provenance.json` → cap sync → **Web asset sync 校验**（dist 每个文件在 Android assets 中 SHA-256 一致，缺失/mismatch 直接 FAIL）→ Release 构建 → **APK/AAB 内部 provenance 校验**（unzip + `aapt2 dump badging` + AAB 自身 manifest 经 wrapper zip + `aapt2 dump xmltree` 读版本）→ `artifact-manifest.json` + `SHA256SUMS.txt` → upload-artifact（`flowbreak-unsigned-<sourceSha>`，retention 90 天）。
- 不做：**不执行 connected instrumentation tests**。`assemblePlayDebugAndroidTest` / `assembleDomesticDebugAndroidTest` 只是构建两渠道 instrumentation APK（AndroidTest APK successfully ASSEMBLED），**不等于**在设备上执行测试；本页列明的 AVD 身份检查是独立的本地模拟器证据。
- 不做：真机验证（厂商后台限制、悬浮窗/无障碍行为、统计误差对照等只能真机做）。
- 历史缺口（已关闭）：Run `31577669420`（HEAD = `99fdcc2`）当时**未持久上传 artifacts**——「CI build success」≠「仍可从该 Run 下载正式 artifact」。该缺口已由 GATE C 实现关闭（artifact 已持久上传并实际下载复核）。

## 3. 真机测试矩阵与证据标准

### 结果标记

| 标记 | 含义 |
| ---- | ---- |
| PASS | 有可复核证据（截图/日志/DB/prefs）且符合 PRODUCT 语义 |
| FAIL | 复现出与 PRODUCT 语义不符的行为 |
| BLOCKED | 环境/系统限制导致不可测（如 `am kill` 对前台服务进程不生效） |
| NOT_RUN | 未执行 |

### 2026-08-14 Redmi R1–R4 复测记录（历史参考设备证据）

- 设备：Redmi Note 13 Pro 5G（`2312DRA50C` / garnet）/ Android 16 / SDK 36 / HyperOS 3.0（`OS3.0.306.0.WNRCNXM`）
- 被测 APK：domestic debug（com.flowbreak.app.cn，versionCode 2 / versionName 1.1.0）。复测前在代码工作区 `99fdcc2` 上重新执行前端 build → Capacitor sync → Android assemble 生成；该重建解决了此前旧 Web bundle 混入问题（`__flowbreakHandleBack` 缺失）。正式 Artifact Provenance 链已由 `RELEASE.md` GATE C 建立并通过（2026-08-15）。
- 报告：External device evidence: `reports/R1-R4-retest-2026-08-14.md`、`reports/final-report.md`（第二轮结论）
- 总结果：**PASSED**（R1 ×3 / R2 / R3 ×3 / R4 全部 PASS）
- R1 冷启动前台追踪 ×3：MainActivity→BrowserActivity 同包 Activity 切换事件形态完全复现，sessionMs 1:1 连续增长、不再卡 0。
- R2 BLOCKED sticky：同一真实 BLOCKED 下离开 29s/31s/64s/约 2min 重进均仍 BLOCKED，sessionMs 未被 30 秒规则重置；completeRest → GRACE 10min 正常；Emergency 长按约 11s → GRACE 5min，emergencyUnlockDay 更新、DB emergency_unlock 正常记录。
- R3 HyperOS 强阻断 ×3：真实 BLOCKED → 打开目标 App → Accessibility 立即执行 HOME → 回到桌面 → TYPE_ACCESSIBILITY_OVERLAY 顶部横幅可见且含「开始休息」入口；横幅单实例、重复命中不堆叠、非目标 App 正常使用、无全手机锁死、连续三次重进均继续阻断；核心强阻断不依赖 BlockActivity 成功启动。
- R4 系统返回键：物理 Back 与手势 Back 在未保存修改时均弹「有未保存的修改」且应用不退；无修改保持系统默认退出。
- Smoke：IDLE→PERCEPTION→COGNITION→BLOCKED→RESTING→GRACE 全链路走通；force-stop 后 20s 无自动重启（语义正确）；覆盖安装保留 prefs/DB/目标应用/权限数据。
- 遗留观察（非阻塞）：`tryStartBlockActivity` 仍可能产生 `MIUILOG Permission Denied Activity` 系统日志（R3 轮次 4 条），横幅兜底使其不影响功能（`KNOWN_ISSUES.md#COMPAT-001`）。

### 2026-09-08 v1.1.0 PR #20 final-scope acceptance（GATE D）

- Merge / master：PR #20 已合并，master SHA = `2af5e93e88687cdb8b7903f270ae67380773a200`；合并后的 master verify Run `34227077948` **SUCCESS**。
- Signed candidate：workflow dispatch Run `34227560491` 的 verify 与 release 均 **SUCCESS**；artifact = `flowbreak-signed-dry-run-v1.1.0-2af5e93e88687cdb8b7903f270ae67380773a200`；Domestic APK SHA-256 = `2ee7d2147b8d19a4f83e45dd85bc5eb3ea61504ab87e875260fedcdc1b0b1875`；Domestic fingerprint = `8d69d1786ea63b05ff3b8d1f5a78266a2fa1eda7b823af0c295cbfdc10e77f20`。
- iQOO 设备：vivo `V2073A` / OriginOS 13.5 / Android 13 / SDK 33；对 `com.flowbreak.app.cn` 执行 `adb install -r` 成功，未清除或卸载数据。已有目标应用（5 个）、限额（15 分钟）及 Room v3 数据仍可见。
- Fail-closed 结果：`unsupportedDevice=true`、`protectionRuntimeAvailable=false`；Dashboard 与 Diagnostics 均如实显示设备不支持，启动保护控件不可用；Diagnostics 显示保护服务未检测到心跳，未观察到活动保护 FGS。`IQOO_FAIL_CLOSED=PASS`，`IQOO_SUPPORTED=NO`。
- Accessibility sanity：已启用 FlowBreak Accessibility；`tv.danmaku.bili` 在短时前台检查中保持可用，未观察到 HOME 动作、`BlockedTargetBanner` 或 `BlockActivity`。本阶段没有执行计时，因此 `S6–S13=NOT_RUN`，也没有重新调查 `FB-P1-05` 根因。
- Redmi：当前未连接 Redmi，未执行新 signed build smoke；既有 Redmi R1–R4 外部证据仍为 **PASS**，因此 `REDMI_SUPPORTED_REFERENCE=PASS`、`REDMI_NEW_BUILD_SMOKE=NOT_EXECUTED`。
- 安全边界：production keys、GitHub signing secrets、age vault、USB backup、signing policy 均未修改。原始设备证据仍保存在仓库外：`D:\AI_code\flowbreak-device-evidence\iqoo-signed-sanity\2026-09-08-final-scope-acceptance\`。

### 2026-09-11 Gate E supported-scope evidence model

Gate E 的历史结论区分健康运行时、执行间隔恢复和 Android/OEM 无执行时间三种语义；下文的「当前」指该 2026-09-11 记录当时的候选，不是本轮 b2e。本节不把历史等价性证据写成一次新的完整物理复测。

- `E1_USAGE_ACCOUNTING = PASS_CARRIED_FORWARD_WITH_EQUIVALENCE`：依据为此前有效的 Redmi 真机 PASS（`54f6c54a313e96fb374514b2bb4bac8bfd689545`）与当前 master 的 normal-path equivalence。
- `E2A_HEALTHY_RUNTIME_BLOCKING_LATENCY = PASS_CARRIED_FORWARD_WITH_EQUIVALENCE`：依据为此前签名 Redmi 约 `361s` 进入 BLOCKED 的证据（`c79fa0...`）与当前 master 的 normal-path equivalence。
- `E2B_EXECUTION_GAP_RECOVERY = PASS_CURRENT_SIGNED_DEVICE_INTEGRATION`：当前签名 `ccacb6738a44d3bc08da9a4ceac75766316b2521` 已在 Redmi 上实际走过 reconciliation path，并恢复非零 machine session。
- `TEST_A_RECOVERY_SIGNAL = PASS`。
- `TEST_A_ACCOUNTING_PRECISION = INCONCLUSIVE`：精确 foreground transition timing 与 after-usage export 不完整，因此不能称为 exact accounting PASS；没有据此证明 overcount。
- `REALTIME_ENFORCEMENT_DURING_OS_EXECUTION_SUSPENSION = NOT_GUARANTEED_PLATFORM_LIMITATION`：当 Android/OEM 不给进程或 worker 执行时间时，实时 overlay 与状态迁移不属于 v1.1.0 保证。

当前 master 没有独立重新执行完整的 E1/E2 physical test sequence；本 Gate E 结论是 documented supported-scope evidence carry-forward，加上当前 signed execution-gap recovery integration。

### 2026-08-12 首轮验收记录（历史快照，不再代表当前状态）

- 设备：Redmi Note 13 Pro 5G（`2312DRA50C` / garnet）/ Android 16 / SDK 36 / HyperOS 3.0（`OS3.0.306.0.WNRCNXM`）
- APK：`app-domestic-debug.apk`（com.flowbreak.app.cn，versionCode 2 / versionName 1.1.0），代码基线 `a06a772`
- 当时结论：**FAILED**（`reports/final-report.md` 第一轮；T01–T42 矩阵）——P1 ×3、P2 ×1，缺陷明细见 `KNOWN_ISSUES.md` 各条目历史。
- 通过项摘要（第一轮已 PASS，第二轮未推翻）：Onboarding/权限/目标应用/个性化/Dashboard/暂停恢复、PERCEPTION/COGNITION/BLOCKED 触发、Overlay 专项、休息与后台恢复、锁屏恢复、GRACE 窗口、最近任务移除、进程重建（START_STICKY）、force-stop 语义、输入法、紧急使用（含每日一次）、覆盖安装、重启 T41/T42。
- 该快照发现的缺陷（FB-P1-01/02/03、FB-P2-01）已全部 RESOLVED（2026-08-14 R1–R4）。

### 证据标准

- 每个 PASS/FAIL 必须有可复核证据：截图、UI dump、logcat 片段、`FlowBreakPrefs.xml`、DB 查询、`dumpsys` 输出之一。
- 几十 MB 的 logcat 不入仓库；只保留 summary 与外部证据路径/报告名。
- 任务完成报告（progress-*）代表执行 AI 的自述，不等同于独立验收结果；独立验收以测试矩阵与证据为准。

### 构建产物溯源（Build Artifact Provenance）证据标准

- APK 同时包含原生 dex 与前端 Web bundle；两者必须来自**同一个 Git SHA**。不能只说「这个 APK 是最新的」，必须能证明 Native code、Web assets、BuildConfig / version metadata 来自同一 Git SHA。
- 复测暴露案例（2026-08-12 16:14 本地 APK）：dex 已含 R4 新代码（`__flowbreakHandleBack`），但 JS bundle 仍是旧版 → 钩子 undefined → 返回键直退应用无对话框。**这不是 R4 产品 Bug 本身**，而是产物溯源问题；重新执行 `npm build` → `cap sync` → `assemble` 后问题解决。
- 验收/发布用产物要求：
  1. 前端 build
  2. cap sync
  3. Android build
  4. 同一工作流连续完成
  5. 产物记录 Git SHA
  6. 对 APK / AAB 计算 SHA-256 并留档
  7. release artifact 不允许使用来源不明的旧本地产物
- 验证技巧：组装前确认 assets 中存在新代码特征字符串（如钩子名 `__flowbreakHandleBack`）。

### 已实现的 provenance 工具链（GATE C，PR #1 实测通过）

- 脚本（`app/scripts/`，Node 内置模块，无新增依赖；测试 `npm run test:provenance` 20/20、`npm run test:release` 8/8）：
  - `generate-build-provenance.mjs`：npm build 后生成 `dist/build-provenance.json`（allowlist 字段，缺 SHA/非法 SHA/非法版本号即 FAIL，绝不 dump 环境变量/secret）。
  - `verify-web-asset-sync.mjs`：cap sync 后校验 dist 每个文件在 Android web assets 中 SHA-256 一致（缺失/mismatch 即 FAIL），并校验 provenance 的 sourceGitSha/versionCode/versionName 与本轮声明一致。
  - `generate-artifact-manifest.mjs`：生成 `artifact-manifest.json`（binaries 的 filename/size/sha256）与 `SHA256SUMS.txt`（binaries + 双渠道 mapping + manifest 自身；manifest 不含自身 hash，无递归）。
- CI（`.github/workflows/android.yml`）：
  - PR 事件 checkout 固定到 `SOURCE_COMMIT_SHA`（PR head SHA）；manifest 区分 `sourceGitSha`（实际构建源码）与 `workflowSha`（github.sha，PR 为 merge SHA），并记录 `prHeadSha`——临时 merge commit 不冒充 source commit。
  - APK 版本独立读取：`aapt2 dump badging`；AAB 版本独立读取：其自身 `base/manifest/AndroidManifest.xml` 经 wrapper zip 由 `aapt2 dump xmltree` 解析（AGP 8.13 对 AAB 不产出 output-metadata.json，已注明）。
  - 产物命名：`flowbreak-unsigned-<sourceSha>`（UNSIGNED / TEST ONLY）；tag 签名发布复用同一链路（signing 属 GATE G）。
- 独立复核流程（验收标准）：下载 artifact ZIP → 解压 → `sha256sum -c SHA256SUMS.txt`（或 Get-FileHash）→ manifest sourceGitSha = 期望 SHA → 从 APK/AAB 内读取 `build-provenance.json` 的 sourceGitSha 与版本一致性。
- 实测记录：PR #1 CI Run `31900444404` verify SUCCESS；artifact `flowbreak-unsigned-ea53a22136dd58663291581763eb3614c4b10ba6` 下载后 5/5 校验一致，APK/AAB 内部 provenance sourceGitSha 均 = PR head SHA。

### 版本与签名验证（GATE G，更新至 2026-09-08）

- **版本策略（VERSION_POLICY）**：versionName 唯一 Source of Truth = `app/package.json` version（stable SemVer，无 prerelease/build）；versionCode = `MAJOR*1_000_000 + MINOR*1_000 + PATCH`（1.1.0 → 1001000；MINOR/PATCH < 1000，总量 ≤ 2100000000），确定性、单调、与 CI run_number 无关；正式 tag 必须精确 = `v<versionName>`（`vfoo`/`v1`/`v1.1.0-test` 一律 FAIL）。`scripts/release-version.mjs` 输出 `VERSION_NAME`/`VERSION_CODE` 供 GITHUB_ENV；release job 构建前还校验 tag 指向的 SHA 是 origin/master 的 ancestor（`TAG_ON_MASTER_LINE=PASS`）。
- **签名身份（SIGNING_IDENTITY_DECISION = SEPARATE）**：Play = upload key（`FLOWBREAK_PLAY_*`），Domestic = app-signing key（`FLOWBREAK_DOMESTIC_*`）；build.gradle 按 flavor 条件启用，env 缺失时保持 unsigned（CI verify 不受影响）。
- **签名验证（CI release job）**：在 decode/build signing 前读取 `app/release-signing-policy.json`；`provisioningStatus != PROVISIONED` 输出 `SIGNING_POLICY_NOT_PROVISIONED` 并立即 fail closed，两个 certificate fingerprint 还必须是合法的 64 位 lowercase SHA-256。之后才执行 Domestic APK `apksigner verify --verbose --print-certs`、Play AAB `jarsigner -verify` + `keytool -printcert -jarfile` 与 allowlist 对照；不允许 debug key、旧 fingerprint 或自动生成 key fallback。
- **signed artifact provenance**：signed AAB/APK + mappings + build-provenance + artifact-manifest（含 signed/signingRole/certificateSha256）+ SHA256SUMS 一并上传；命名 `flowbreak-signed-v<version>-<sha>`（dry-run 前缀 `flowbreak-signed-dry-run-`）；`if: always()` 清理 `$RUNNER_TEMP` keystore。
- **TEST ONLY 密钥纪律**：Stage A 的本地机制验证曾使用临时 TEST ONLY 密钥（keytool 生成于临时目录、不进仓库、不作为正式 fingerprint）；CI signed dry-run 在 secrets 缺失时清晰失败，**不**降级用 debug key 冒充 production signing。
- **生产身份当前状态**：首轮 technical dry-run（Run `31934183213`）仅证明签名工程链路可用，身份已标记 **SUPERSEDED_PRE_PRODUCTION**，禁止用于正式发行。最终身份已在 primary workstation 生成；当前 policy 为 `PROVISIONED`，两个最终 public certificate fingerprint 已写入 allowlist。
- **CI signing credentials**：旧 identity 的 8 个 secrets 已清理；最终 identity 对应的 8 个 production signing secrets 已由 owner provision。secret values 未读取、未写入仓库，也未进入 artifact 或日志。
- **Portable vault 工具边界**：仓库中的 `tools/New-PortableSigningVault.ps1` / `tools/Test-PortableSigningVault.ps1` 当前在触碰密钥、policy、剪贴板或 secret 前 fail closed（`BLOCKED_PENDING_SAFE_TOOL`），不提供创建/解密/验收能力；外部 archiver fallback 也被拒绝。已建立的 age 托管记录来自 `app/release-signing-policy.json` 和独立证据，不是这些占位脚本的执行结果。安全回归只证明拒绝路径，不证明密钥恢复成功。
- **当前剩余项**：`v1.1.0` 正式 tag / store release 尚未执行；历史 portable vault 本地恢复与 off-machine backup 已 PASS，但 `CROSS_MACHINE_SIGNING_RECOVERY=NOT_YET_TESTED`，使用正式证书的低版本 → 高版本升级仍 `NOT_TESTED`。跨机恢复与真实升级是两个独立缺项，GATE G 继续 PENDING；本轮安全负测与 AVD 身份检查不能替代。

### Protection Integrity（UI promise ≤ 实际保护能力）

- 原则：**界面不能显示「保护中」，而实际关键能力已经失效**。UI 承诺必须 ≤ 实际保护能力。
- 当前作为 TESTING / RELEASE ACCEPTANCE PRINCIPLE 执行（不是马上做大规模新功能）。
- 后续执行 OEM / 核心场景短测时，正常路径之外还应做失效注入；下列是验收要求，不是本轮已执行的真机结果：
  - 撤销 Usage Access
  - 撤销 Overlay
  - Domestic 关闭 Accessibility
  - service 被系统杀
  - battery saver / OEM 后台限制
  - force-stop 后重新手动打开
- 每项至少验证：A. 实际保护行为；B. 用户界面是否如实反映能力。
- force-stop 语义：force-stop 后**不要求** App 自动复活。正确测试：force-stop → 用户手动重新打开 FlowBreak → UI 不得谎称旧保护状态仍完全有效 → 合法恢复保护。
- 日常使用反馈不仅关注崩溃，也关注「**无 silent protection drift**」（保护能力无无声漂移）；不要求固定连续运行时长，出现异常按实际版本和现象登记。

### v1.1.0 OEM 支持边界与 fail-closed 验收

- Gate D 的 v1.1.0 定义是「声明明确的支持范围 + 对已知不可靠设备 fail closed」，不是把所有尚未测试的 OEM 宣布为支持。
- vivo / iQOO（大小写与空白归一化后）属于 v1.1.0 明确不支持的设备族；Play 与 Domestic 必须一致阻断。
- fail-closed 原因必须是 `UNSUPPORTED_DEVICE_FOR_RELIABLE_MONITORING`，不得退化成电池优化或其他权限提示。
- 已有 active config、目标应用、限额与历史数据必须保留；诊断必须分别报告 `monitoringConfigured` 与 `protectionRuntimeAvailable`，不能把保存过配置伪装成当前保护可用。
- 最小回归覆盖：vivo/iQOO 检测、Xiaomi/Redmi/Samsung/OPPO/Honor 不误判、启动/配置重载/BootReceiver/服务入口均阻断，以及两渠道共用该边界。Redmi 参考设备保留历史支持证据，不认证本轮候选。

### 尚未完成的设备验证

- 本次兼容候选的真机矩阵（权限、后台限制、计时、重启与恢复）；不预设必须提供某一部 Redmi。当前 vivo/iQOO 仍被代码拒绝启动，`FB-P1-05` 修复前不得宣称已支持；未来结果按实际机型/系统/候选记录，未覆盖品牌不宣称全面兼容。
- 与系统数字健康误差 ≤10% 的多设备对照（UsageStats 精度）。
- 阻断触发延迟 ≤2s 实测（blocking latency）。
- Protection Integrity 核心短测（含上述失效注入）及日常使用反馈；固定 24 小时任务已取消。
- 微信视频号识别真机专项。
- 小规模 Beta。
