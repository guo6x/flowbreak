import { useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { motion, useReducedMotion } from 'framer-motion';
import { Accessibility, ArrowLeft, Battery, Bell, ChevronDown, ChevronUp, Clock, Eye, Power, RefreshCw, Shield } from 'lucide-react';
import { NativeFlow } from '../backend/nativeFlow';
import AccessibilityDisclosureDialog from '../components/AccessibilityDisclosureDialog';
import { useNativePermissions } from '../hooks/useNativePermissions';
import { getOemBackgroundGuide } from '../utils/oemBackgroundGuide';
import { useStore } from '../hooks/useStore';
import {
  UNSUPPORTED_DEVICE_DETAIL,
  UNSUPPORTED_DEVICE_MESSAGE,
} from '../utils/backgroundStability';

export default function Permissions() {
  const navigate = useNavigate();
  const returning = useStore(s => s.profile.onboardingDone);
  const { isNative, permissions: state, checking, error: checkError, refresh: refreshPermissions } = useNativePermissions(true);
  const [requesting, setRequesting] = useState<string | null>(null);
  const [actionError, setActionError] = useState('');
  const [autoStartOpened, setAutoStartOpened] = useState(false);
  const [optionalExpanded, setOptionalExpanded] = useState(false);
  const optionalHeading = useRef<HTMLButtonElement>(null);
  const revealBackgroundHelp = () => {
    setOptionalExpanded(true);
    requestAnimationFrame(() => optionalHeading.current?.scrollIntoView?.({ block: 'start' }));
  };
  const [accessibilityDisclosureOpen, setAccessibilityDisclosureOpen] = useState(false);
  const reduceMotion = useReducedMotion();
  const unsupportedDevice = isNative && state.unsupportedDevice === true;
  const backgroundGuide = getOemBackgroundGuide(state.manufacturer);
  const showBackgroundSettings = isNative && !unsupportedDevice;
  const permissionUnknown = isNative && (checking || !!checkError);

  const requiredItems = unsupportedDevice ? [] : [
      { key: 'usage', icon: Clock, title: '使用情况访问', desc: '统计所选应用的连续使用时长', granted: state.hasUsageStats },
      { key: 'overlay', icon: Eye, title: '悬浮窗权限', desc: '达到阻断条件时显示覆盖页', granted: state.hasOverlay },
    ];

  const optionalItems = unsupportedDevice ? [] : [
    { key: 'notification', icon: Bell, title: '通知权限', desc: '显示前台服务状态与阶段提醒', granted: state.hasNotification },
    {
      key: 'battery',
      icon: Battery,
      title: '电池优化豁免',
      desc: '降低厂商后台限制导致的漏检',
      granted: state.isIgnoringBattery,
    },
    ...(showBackgroundSettings ? [{
      key: 'autostart',
      icon: Power,
      title: `${backgroundGuide.label} 后台设置`,
      desc: autoStartOpened
        ? '已打开系统设置。若显示应用详情或系统首页，请按下方路径手动查找。'
        : '尝试打开厂商后台管理；入口不可用时回退到应用详情或系统设置。',
      granted: false,
    }] : []),
    ...(state.isDomestic ? [{
      key: 'accessibility',
      icon: Accessibility,
      title: '无障碍强阻断',
      desc: '仅监听前台应用切换，命中阻断后返回桌面',
      granted: state.hasAccessibility,
    }] : []),
  ];

  const request = async (key: string) => {
    if (requesting || unsupportedDevice || permissionUnknown) return;
    setActionError('');
    setRequesting(key);
    try {
      if (!isNative) {
        if (key === 'notification' && typeof Notification !== 'undefined') {
          const value = await Notification.requestPermission();
          if (value === 'granted') await refreshPermissions();
        }
        return;
      }
      if (key === 'usage') await NativeFlow.requestUsageStatsPermission();
      else if (key === 'overlay') await NativeFlow.requestOverlayPermission();
      else if (key === 'notification') await NativeFlow.requestNotificationPermission();
      else if (key === 'battery') await NativeFlow.requestIgnoreBatteryOptimizations();
      else if (key === 'accessibility') {
        // Disclosure must precede leaving the app for Android settings.
        // Do not request Accessibility on this preliminary click.
        setAccessibilityDisclosureOpen(true);
        return;
      } else if (key === 'autostart') {
        setAutoStartOpened(false);
        await NativeFlow.openAutoStartSettings();
        setAutoStartOpened(true);
      }
      void refreshPermissions(false);
    } catch (error) {
      setActionError(error instanceof Error ? error.message : '权限请求失败，请稍后重试。');
    } finally {
      setRequesting(null);
    }
  };

  const confirmAccessibilityDisclosure = async () => {
    if (requesting || !isNative || !state.isDomestic || unsupportedDevice) return;
    setActionError('');
    setRequesting('accessibility');
    try {
      await NativeFlow.requestAccessibilityPermission();
      setAccessibilityDisclosureOpen(false);
      void refreshPermissions(false);
    } catch (error) {
      setActionError(error instanceof Error ? error.message : '无法打开无障碍设置，请重试。');
    } finally {
      setRequesting(null);
    }
  };

  const usageGranted = state.hasUsageStats;
  const overlayGranted = state.hasOverlay;
  const canProceed = isNative
    ? !checking && !checkError && !unsupportedDevice && usageGranted && overlayGranted
    : true;

  let btnText = returning ? '返回首页' : '继续设置保护';
  if (isNative && !unsupportedDevice && !canProceed) {
    if (checking) btnText = '正在检测权限…';
    else if (checkError) btnText = '请重新检测权限';
    else if (!usageGranted) {
      btnText = '还需开启：使用情况访问';
    } else if (!overlayGranted) {
      btnText = '还需开启：悬浮窗权限';
    }
  }

  const getStatusText = (granted: boolean): string => {
    if (checking) return '检测中…';
    if (checkError) return '检测失败';
    return granted ? '已开启' : '未开启';
  };

  const getStatusClass = (granted: boolean): string => {
    if (checking) return 'text-gray-400';
    if (checkError) return 'text-error';
    return granted ? 'text-primary' : 'text-gray-500';
  };

  return (
    <div className="flex flex-col full-screen px-4 min-[360px]:px-5 pt-5 pb-8 sm:px-8">
      <div className="flex items-center justify-between mb-5">
        <button onClick={() => navigate(returning ? '/dashboard' : '/onboarding', { replace: true })} data-page-back aria-label={returning ? '返回仪表盘' : '返回引导页'} className="w-[44px] h-[44px] rounded-full bg-white card flex items-center justify-center">
          <ArrowLeft size={20} />
        </button>
        <span className="inline-flex items-center gap-2 text-[14px] font-semibold text-primary">
          {returning || unsupportedDevice ? '权限与支持' : <>保护设置 <span className="rounded-full bg-primary/10 px-3 py-1 tabular-nums">1 / 2</span></>}
        </span>
      </div>
      <motion.div initial={reduceMotion ? false : { opacity: 0, y: 14 }} animate={{ opacity: 1, y: 0 }} className="flex flex-col flex-1">
        <h1 className="text-[24px] font-bold tracking-tight mb-2">
          {unsupportedDevice ? UNSUPPORTED_DEVICE_MESSAGE : isNative && returning ? '检查保护权限' : '开始保护前需要两项权限'}
        </h1>
        <p className="text-[15px] text-gray-600 leading-relaxed mb-5">
          {unsupportedDevice ? UNSUPPORTED_DEVICE_DETAIL : '使用记录保存在本机。你可以随时在系统设置中撤销权限。'}
        </p>
        {!isNative && (
          <div className="mb-5 px-4 py-3 bg-secondary/5 rounded-2xl flex gap-2">
            <Shield size={18} className="text-secondary shrink-0 mt-0.5" aria-hidden="true" />
            <p className="text-[13px] text-gray-600 leading-relaxed">Web 仅用于界面预览，正式阻断能力只支持 Android。</p>
          </div>
        )}

        {unsupportedDevice && (
          <div className="card mb-6 overflow-hidden">
            <div className="px-5 pt-5 pb-1 text-[15px] font-semibold">已有设置会保留</div>
            <p className="px-5 pt-1 pb-4 text-[14px] leading-relaxed text-gray-600" role="alert">
              保护不会在这台设备上启动。已有的应用列表、限额和历史记录都保存在本机，无需继续开启权限。
            </p>
            <button type="button" className="w-full border-t border-gray-100 min-h-12 text-primary font-semibold"
              onClick={() => navigate('/help', { state: { fromPermissions: true } })}>查看使用指南和支持范围</button>
          </div>
        )}

        {showBackgroundSettings && !permissionUnknown && state.backgroundRestriction === 'restricted' && (
          <div className="mb-6 rounded-2xl border border-secondary/20 bg-secondary/5 p-4 text-[13px] text-gray-700 leading-relaxed" role="alert">
            <p>系统当前限制后台运行，可能延迟计时和提醒。厂商后台开关需要单独设置。</p>
            <button onClick={revealBackgroundHelp} className="mt-2 min-h-[44px] text-secondary font-semibold">
              查看后台设置建议
            </button>
          </div>
        )}

        {/* Required permissions */}
        {!unsupportedDevice && <div className="flex items-center justify-between mb-3">
          <p className="text-[15px] font-semibold text-gray-700">必需权限</p>
          {isNative && <p className="text-[14px] text-primary font-semibold" role="status">
            {checking ? '检测中…' : checkError ? '状态待确认' : `已开启 ${Number(usageGranted) + Number(overlayGranted)} / 2`}
          </p>}
        </div>}
        {!unsupportedDevice && <div className="flex flex-col gap-3 mb-6">
          {requiredItems.map(item => {
            const Icon = item.icon;
            const isGranted = !permissionUnknown && item.granted;
            const statusText = getStatusText(isGranted);
            const statusClass = getStatusClass(isGranted);
            const isReq = requesting === item.key;
            const disabled = !isNative || permissionUnknown || requesting !== null;
            return (
              <div
                key={item.key}
                className={`p-4 rounded-[22px] border ${isGranted ? 'border-primary/35 bg-primary/5' : 'border-gray-200 bg-white'}`}
              >
                <div className="flex items-start gap-3">
                  <div className={`w-11 h-11 shrink-0 rounded-2xl flex items-center justify-center ${isGranted ? 'bg-primary/10' : 'bg-secondary/10'}`}>
                    <Icon size={21} className={isGranted ? 'text-primary' : 'text-secondary'} aria-hidden="true" />
                  </div>
                  <div className="flex-1 min-w-0">
                    <p className="text-[16px] font-semibold">{item.title}</p>
                    <p className="text-[14px] text-gray-600 leading-relaxed mt-1">{item.desc}</p>
                  </div>
                </div>
                <div className="mt-3 min-[380px]:pl-14 flex items-center justify-between gap-3">
                  <span className={`text-[13px] font-medium ${statusClass}`}>{isNative ? statusText : '仅 Android 可设置'}</span>
                  <button
                    onClick={() => request(item.key)}
                    disabled={isReq || disabled}
                    aria-label={`${permissionUnknown ? '检测' : isGranted ? '查看' : '开启'}${item.title}`}
                    className={`min-h-[44px] shrink-0 px-4 rounded-xl text-[14px] font-semibold transition-colors disabled:opacity-50 ${isGranted ? 'bg-primary/10 text-primary' : 'bg-primary text-white'}`}
                  >
                    {isReq ? '请求中…' : permissionUnknown ? '待确认' : isGranted ? '查看设置' : '去开启'}
                  </button>
                </div>
              </div>
            );
          })}
        </div>}

        {/* Optional permissions - collapsible */}
        {!unsupportedDevice && <div className="mb-6">
          <button ref={optionalHeading}
            onClick={() => setOptionalExpanded(!optionalExpanded)}
            aria-expanded={optionalExpanded}
            aria-controls="optional-permissions"
            className="w-full min-h-[52px] flex items-center justify-between gap-3 scroll-mt-4 p-4 rounded-2xl bg-white border border-gray-200 hover:bg-gray-100 transition-colors text-left"
          >
            <span className="text-[14px] font-medium text-gray-800">提升后台稳定性（可稍后设置）</span>
            {optionalExpanded ? <ChevronUp size={18} className="text-gray-400" /> : <ChevronDown size={18} className="text-gray-400" />}
          </button>
          {optionalExpanded && (
            <div id="optional-permissions" className="flex flex-col gap-3 mt-3">
              {optionalItems.map(item => {
                const Icon = item.icon;
                const isGranted = !permissionUnknown && item.granted;
                const statusText = getStatusText(isGranted);
                const statusClass = getStatusClass(isGranted);
                const isReq = requesting === item.key;
                const disabled = permissionUnknown || requesting !== null || (!isNative && item.key !== 'notification');
                return (
                  <div
                    key={item.key}
                    className={`p-4 rounded-2xl border ${isGranted ? 'border-primary/30 bg-primary/[0.03]' : 'border-gray-200 bg-white'}`}
                  >
                    <div className="flex items-start gap-3">
                      <div className={`w-9 h-9 shrink-0 rounded-xl flex items-center justify-center ${isGranted ? 'bg-primary/10' : 'bg-gray-100'}`}>
                        <Icon size={18} className={isGranted ? 'text-primary' : 'text-gray-600'} aria-hidden="true" />
                      </div>
                      <div className="flex-1 min-w-0">
                        <p className="text-[15px] font-medium text-balance">{item.title}</p>
                        <p className="text-[13px] leading-relaxed text-gray-600 mt-1">{item.desc}</p>
                        {item.key === 'accessibility' && <p className="text-[13px] text-secondary mt-1">可选实验性能力，不读取页面内容。</p>}
                      </div>
                    </div>
                    {item.key === 'autostart' && (
                      <>
                        <ol className="mt-3 list-decimal pl-5 space-y-2 text-[13px] text-gray-600 leading-relaxed">
                          {backgroundGuide.steps.map(step => <li key={step}>{step}</li>)}
                        </ol>
                        <p className="mt-2 text-[13px] text-gray-500 leading-relaxed">打开设置不代表已授权，FlowBreak 无法读取厂商白名单。系统版本不同，入口名称可能不同。</p>
                      </>
                    )}
                    <div className="mt-2 min-[380px]:pl-12 flex items-center justify-between gap-3">
                      <span className={`text-[13px] font-medium ${statusClass}`}>{!permissionUnknown && item.key === 'autostart' ? (autoStartOpened ? '请在系统中确认' : '需手动设置') : statusText}</span>
                      <button
                        onClick={() => request(item.key)}
                        disabled={isReq || disabled}
                        aria-label={`${permissionUnknown ? '检测' : '设置'}${item.title}`}
                        className={`min-h-[44px] px-4 rounded-xl text-[13px] font-medium transition-colors disabled:opacity-50 ${isGranted ? 'bg-primary/10 text-primary' : 'bg-gray-100 text-gray-700'}`}
                      >
                        {isReq ? '请求中…' : permissionUnknown ? '待确认' : isGranted ? '查看设置' : '设置'}
                      </button>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>}
        <AccessibilityDisclosureDialog
          open={accessibilityDisclosureOpen && isNative && state.isDomestic && !unsupportedDevice}
          busy={requesting !== null}
          onDecline={() => setAccessibilityDisclosureOpen(false)}
          onConfirm={() => void confirmAccessibilityDisclosure()}
          error={actionError}
        />
        {(checkError || actionError) && !accessibilityDisclosureOpen && <p role="alert" className="text-[13px] text-error text-center mb-3">{actionError || checkError}</p>}

        {/* Bottom buttons */}
        <div className="mt-auto flex flex-col gap-3 pt-3">
          {unsupportedDevice ? (
            <button disabled aria-label={UNSUPPORTED_DEVICE_MESSAGE} className="btn-primary w-full disabled:opacity-50">此设备暂不支持保护</button>
          ) : (
            <button onClick={() => returning ? navigate('/dashboard', { replace: true }) : navigate('/personalize')}
              disabled={!canProceed} className="btn-primary w-full disabled:opacity-50">
              {btnText}
            </button>
          )}
          <button
            onClick={() => void refreshPermissions()}
            disabled={checking}
            className="flex items-center justify-center gap-2 rounded-2xl min-h-[44px] px-5 text-[13px] font-medium text-gray-600 disabled:opacity-50 transition-colors hover:bg-white"
          >
            <RefreshCw size={16} className={checking ? 'animate-spin' : ''} />
            重新检测权限
          </button>
        </div>
      </motion.div>
    </div>
  );
}
