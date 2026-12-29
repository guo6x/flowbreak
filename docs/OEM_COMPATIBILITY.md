# 后台设置与机型兼容参考

本文面向安装 FlowBreak 试用的 Android 用户，帮助查找后台设置、理解兼容性提示。首次安装和日常操作见 [使用指南](USER_GUIDE.md)；本文不替代产品规范或真机验收证据。

**品牌设置指引不能证明该机型兼容。** 两个渠道都提供后台设置帮助。vivo / iQOO 提供可选的自动提醒，仍不支持自动拦截。Redmi / Xiaomi 的历史记录不能证明当前版本已经通过。

仅支持可以安装并运行 Android APK 的系统。HarmonyOS NEXT 等非 Android 系统不支持本项目 APK；不能凭“华为”品牌名称推定支持。

最低 Android 7.0（API 24）。第 18 版的首页、日常设置、自动提醒、引导休息和本机记录不需要网页内核。扩展功能另有系统内核要求。旧 WebView 52 无法运行扩展，可看更新提示。见[测试记录](TESTING.md)。

如果只是倒计时未更新，先回到应用等设备核对，再看“我的 → 效果验证与运行诊断”。已选择暂停时不会自动重启日常保护。手动休息仍检查本轮选中的应用，提前切回这些应用累计满 5 秒会中断。厂商设置无法补回系统没有记录的使用事件。

## 操作：查看和调整后台设置

1. 先看本机首页的模式。只提醒需要使用情况访问和通知。标准与严格需要使用情况访问和悬浮窗。在有该选项的机型，可从扩展权限页展开「提升后台稳定性（可稍后设置）」。
2. 查看该设备的「后台设置」说明，再点「设置」。应用会尽力打开厂商入口；不可用时回退到 FlowBreak 应用详情，再回退到系统设置首页。
3. 如果打开的页面不是后台管理，按下表在系统设置中搜索。只调整 FlowBreak 对应的选项；没有该选项时不必反复授权。
4. 完成后返回应用，点「重新检测权限」。可读取的标准 Android 权限会刷新；厂商白名单无法可靠读取，后台设置项仍要求用户在系统中确认。
5. 按日常使用场景试用；如出现计时停滞、提醒延迟或返回目标应用后仍在休息倒计时，先关闭保护，保留问题发生时间、机型、系统版本和应用版本，并按 [使用指南](USER_GUIDE.md) 分享脱敏诊断。不要把不可靠的保护当成已经生效。

**打开设置不代表已经授权，也不代表保护服务能一直运行。** 省电、强行停止、系统调度和厂商清理仍可能中断保护；通知存在也不能单独证明计时正常。设置入口全部不可达时会如实报错，可手动在系统应用列表中查找 FlowBreak。

| 品牌 / 系统 | 手动查找建议 | 建议的证据边界 |
| ---- | ---- | ---- |
| 小米 / 红米 / 黑鲨 | 搜索「后台自启动」或「自启动管理」；在 FlowBreak 应用信息的电池 / 省电策略中，如有「无限制」可按需选择 | 通用搜索建议；本轮未取得当前系统具体路径的官方正文 |
| 华为（Android 兼容系统） | 搜索「应用启动管理」，对 FlowBreak 关闭自动管理并允许后台活动；电池优化中如有对应项，选择「不允许优化」 | 华为官方正文可核实这些设置方向；名称随版本变化，不证明 FlowBreak 已通过真机验收 |
| 荣耀 | 搜索「应用启动管理 / Launch」，对 FlowBreak 关闭自动管理并允许后台活动；电池优化中如有对应项，选择「不允许优化」 | 荣耀官方正文可核实这些设置方向；不是所有 MagicOS 版本的路径保证 |
| OPPO / 一加 / realme | FlowBreak 应用信息 → 电池使用情况 / 耗电管理，查找允许后台活动；系统如有自启动开关，再按需开启 | 当前路径是通用建议；realme 旧官方 FAQ 另有近期任务下滑锁定说明，不认证当前所有系统的电池路径 |
| 三星 | 「电池和设备维护 → 电池 → 后台使用限制」，从休眠 / 深度休眠中移出 FlowBreak；如有「从不休眠的应用」可加入 | 三星官方正文可核实此设置方向；休眠名单与 Android 电池优化豁免不是同一开关 |
| 魅族 / 华硕 / 中兴 / 努比亚 / 联想 / 摩托罗拉 / 乐视及其他品牌 | 系统应用列表 → FlowBreak → 电池 / 后台运行，避免选择「受限制」；另有自启动、后台管理或休眠名单时再搜索 | 通用建议；未核实这些品牌当前系统的专用路径 |
| vivo / iQOO | 点「设置自动提醒」，或用手机内置限额。自由休息、后台检查与历史仍可用 | 只发通知，不拦截。后台受限可能漏发，不通过额外授权解除拦截限制 |

不要求 root、清除应用或系统管理器数据、ADB 修改、关闭系统安全保护，或交出日常使用的手机。也不要求固定 24 小时验收。调整单个应用的电池策略可能增加耗电；不愿调整时可以保持可选设置关闭。

### vivo 和 iQOO 可以做什么

初次从首页点「设置自动提醒」，已暂停则点「检查并恢复提醒」，选择应用和连续上限，允许使用情况访问和通知，再点「开启自动提醒」。这项试用会显示常驻通知，达到上限再提醒一次。点通知中的「自由休息 2 分钟」可进入看远处、深呼吸或松肩颈，到时可记下这次。提醒后有完整记录的 30 秒离开在本机单列，不累计保护用时。离开所选应用满 30 秒或锁屏后，应用下次检查时撤下本轮提醒，常驻通知仍会保留。在首页暂停可关闭两种通知，单独设置的名单和时长会保留。不支持微信识别，不会使用悬浮窗、无障碍、强阻断或访问奖励。已有拦截设置不会自动启用提醒。

第 18 版在[通用 Android 13 模拟器](TESTING.md#第-18-版的漏提醒对照)复测过长时间停顿后的新一轮计时。只有刚发生的应用切换记录可信时才会重新计时。停顿时长不补计，系统不给执行时间或缺少记录时仍可能漏提醒。该结果不能说明 OriginOS 实机已经稳定。

手机长时间不给后台执行机会时，提醒可能延迟或未送达。回到首页可查看上次采样状态。看到「等待新的应用切换记录」时，先离开再重新进入所选应用。只有能核实的使用时间才会补计。只想休息或检查调度间隔时，无需开权限，「设置与工具 → 检查后台计时」也不会开启监控。

如想限制每天的总时长，点「如何设置系统应用限额 → 打开系统设置」，搜索「健康使用设备」，进入「应用限额 → 添加限额」，选应用和每日时长。入口只打开系统设置首页，没有自动更改限制。部分版本可能缺少该功能。

部分版本还可以在「健康使用设备 → 健康守护」中查找「使用时长提醒」。只想定时休息时可以先看这个选项。系统提醒按手机的规则运行，不一定区分正在使用的应用，也不会换取 FlowBreak 的访问时间。

资料核对于 2026-12-28。[vivo Y37 使用手册](https://www.vivo.com.cn/instructions/index?androidVersion=14.0&funtouchVersion=14.0&modelName=PD2357&modelNameExt=vivo+Y37&pageId=248103&scrollTop=)和 [vivo X200 使用手册](https://www.vivo.com.cn/instructions/index?androidVersion=15.0&funtouchVersion=15.0&modelName=PD2415&modelNameExt=vivo+X200&pageId=277632&scrollTop=)说明「健康使用设备」支持应用时长限制。更细的[提醒设置](https://bbs.vivo.com.cn/newbbs/thread/35070201)和[限额菜单](https://bbs.vivo.com.cn/newbbs/thread/38797902)来自 vivo 社区实用分享。两份手册仅对应列明机型，不能推定 iQOO V2073A 或所有系统都有相同菜单。

### 标准“后台受限”状态是什么意思

Android API 28 及以上可通过 `ActivityManager.isBackgroundRestricted()` 读取用户是否对该应用开启了标准后台限制。FlowBreak 暴露三种快照：

| 状态 | 能说明什么 | 不能说明什么 |
| ---- | ---- | ---- |
| `restricted` | 本次读取时标准后台限制已开启，应用显示警告和设置建议 | 不能单凭此值确定所有计时问题的根因 |
| `not_restricted` | 本次读取时该标准限制未开启 | 不证明厂商白名单、自启动、休眠策略均已放行，也不保证不会被挂起 |
| `unknown` | 系统低于 API 28、服务不可用或读取失败，无法判断 | 不能当成“未受限”或“保护正常” |

此状态与电池优化豁免、厂商后台设置及保护服务健康是不同维度，不新增一项必需权限。

### 无障碍与侧载提示

Play 版不提供无障碍强阻断；Domestic 版为可选实验性能力，必须先阅读应用内独立说明，再由用户到系统设置授权。后台设置引导可用于两个渠道，不能据此推导 Play 也有无障碍服务。

Android 13 及以上可能对侧载应用显示「受限设置」。只有确认安装来源、信任开发者并理解权限用途后，才按系统提示决定是否允许；不要求关闭全局安全保护，也不以可选无障碍作为使用产品的强制条件。官方安全说明见下方来源。

## 参考：实现、自动化与真机证据分别是什么

下表的“自动化覆盖”描述源码中测试的对象，不表示这些测试已在手机上运行。最新执行结果与工件绑定见 [TESTING.md](TESTING.md)，不能将新增测试或设置文案改动用作旧真机问题的结案证据。

| 品牌 | 适配实现 | 自动化覆盖范围 | 真机证据边界 |
| ---- | ---- | ---- | ---- |
| Xiaomi / Redmi / Blackshark | 品牌手动指引、尽力而为的厂商候选入口与标准回退 | 品牌映射、候选入口、两渠道界面及非授权状态 | Redmi / Xiaomi 仅历史参考；Blackshark 未验证；均不是当前候选本轮 PASS |
| vivo / iQOO | 自由休息、试用自动提醒与停下记录、保留历史，拒绝自动拦截 | [制造商与品牌分支](TESTING.md#第-17-版的-vivo-与-iqoo-提醒路径)、授权、时钟与停顿回放 | 未通过 OriginOS 实机验收，历史后台停顿原因未定 |
| Huawei / Honor | 品牌指引、候选入口与标准回退；仅 Android 兼容系统 | 品牌映射与候选入口 | 未真机验证 |
| OPPO / OnePlus / realme（含 Oplus 标识） | 品牌指引、候选入口与标准回退 | 品牌映射与候选入口 | 未真机验证 |
| Samsung | 休眠名单指引、候选入口与标准回退 | 休眠文案、品牌映射与候选入口 | 未真机验证 |
| Meizu / Asus / ZTE / Nubia | 通用后台指引、品牌候选入口与标准回退 | 品牌映射与候选入口 | 未真机验证 |
| Lenovo / Motorola / Letv / Leeco | 通用后台指引、品牌候选入口与标准回退 | 品牌映射与候选入口 | 未真机验证 |
| 未知品牌 | 通用应用后台指引，不依赖私有入口 | 未知 / 空品牌回退、权限页通用入口 | 未真机验证；未被拒绝不等于已验证支持 |

自动化对应源码：[`oemBackgroundGuide.test.ts`](../app/src/utils/__tests__/oemBackgroundGuide.test.ts)、[`Permissions.test.tsx`](../app/src/pages/__tests__/Permissions.test.tsx)、[`Dashboard.test.tsx`](../app/src/pages/__tests__/Dashboard.test.tsx)、[`AutoStartTargetTest.java`](../app/android/app/src/test/java/com/flowbreak/app/AutoStartTargetTest.java)、[`NativeFlowPermissionManagerTest.java`](../app/android/app/src/test/java/com/flowbreak/app/NativeFlowPermissionManagerTest.java)、[`NativeFlowSettingsNavigationTest.java`](../app/android/app/src/test/java/com/flowbreak/app/NativeFlowSettingsNavigationTest.java)、[`NativeFlowBackgroundRestrictionTest.java`](../app/android/app/src/test/java/com/flowbreak/app/NativeFlowBackgroundRestrictionTest.java)。页面合成场景见 [`oem-guidance-fixture.mjs`](../app/scripts/oem-guidance-fixture.mjs)。这些测试检查提示、分支逻辑或模拟环境，不提供厂商系统的执行调度保证。

## 参考：官方来源与核实范围

以下公开网页于 **2026-10-25** 核验。这里只确认网页能支持的设置或安全说明，不构成厂商对 FlowBreak 的认证；地区、机型和系统版本不同，菜单可能不同。

### 已取得正文并核对内容

| 官方来源 | 本次可核实的内容 |
| ---- | ---- |
| [Android：Doze 与 App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby) | 电池优化豁免是部分豁免，仍有系统限制；普通设置入口与直接申请豁免的政策边界 |
| [Android：ActivityManager.isBackgroundRestricted](https://developer.android.com/reference/android/app/ActivityManager#isBackgroundRestricted()) | API 28 起读取用户开启的标准后台限制，不是厂商保活接口 |
| [Android：受限设置](https://support.google.com/android/answer/12623953?hl=en) | Android 13 起敏感设置的安全提示；仅对信任的开发者、理解用途后再决定允许 |
| [华为：无法在后台运行应用](https://consumer.huawei.com/en/support/content/en-us00428704/) | App launch / 应用启动管理、Run in background、电池优化与近期任务锁定；仍有后台调度限制 |
| [荣耀：后台应用被强制关闭](https://www.honor.com/global/support/content/en-us00428704/) | Launch 自动管理、允许后台与电池优化；官方亦指出系统仍可能关闭后台应用 |
| [三星：Sleeping apps on your Galaxy device](https://www.samsung.com/us/support/answer/ANS10003442/) | 休眠 / 深度休眠 / 从不休眠名单及「后台使用限制」入口 |
| [realme：官方 FAQ](https://www.realme.com/in/support/faq) | 旧 FAQ 中“近期任务界面下滑至出现锁图标”的锁后台动作；未核实当前机型电池 / 自启动的精确路径 |

部分厂商文章还列出清数据等排障动作，本文不采用。不要为了后台运行清除应用或系统管理器数据。

### 仅核实官方入口，未核实专用后台路径

| 官方入口 | 本轮限制 |
| ---- | ---- |
| [Xiaomi 官方支持 FAQ](https://www.mi.com/global/support/faq/) | 能访问官方入口，未取得匹配当前系统的后台自启动专文；上方仅给通用搜索建议 |
| [OPPO 官方支持](https://support.oppo.com/en/) | 具体条目依赖动态页面，未取得后台 / 电池路径正文；不作为精确步骤认证 |
| [OnePlus 官方用户手册入口](https://service.oneplus.com/global/user-manual) | 取得手册入口，未核实具体机型手册的后台管理正文；不认证通用建议适用于所有 OxygenOS / ColorOS |

其他品牌尚未核实官方专用路径。新增品牌证据时应记录准确机型、系统、渠道、APK 来源与复现步骤，并更新 [TESTING.md](TESTING.md) 的设备证据；只新增映射或引用一篇厂商文章，不能把矩阵改成“真机通过”。
