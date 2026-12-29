// src/pages/Profile.tsx

import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import {
  User, Bell, Shield, ChevronRight,
  RotateCcw, Palette, Target, AppWindow, SlidersHorizontal, Activity, BookOpen
} from 'lucide-react';
import Brand from '../components/Brand';
import { version } from '../../package.json';
import Landscape from '../components/Landscape';
import LocalBreakLink from '../components/LocalBreakLink';
import { NativeFlow } from '../backend/nativeFlow';
import { useStore } from '../hooks/useStore';
import { useNativePermissions } from '../hooks/useNativePermissions';

interface MenuItem {
  icon: typeof Bell;
  label: string;
  desc?: string;
  color: string;
  action?: () => void;
  disabled?: boolean;
}

function formatGoal(minutes: number) {
  if (minutes < 60) return `${minutes}分钟`;
  const hours = minutes / 60;
  if (Number.isInteger(hours)) return `${hours}小时`;
  return `${hours.toFixed(1)}小时`;
}

export default function Profile() {
  const navigate = useNavigate();
  const profile = useStore(s => s.profile);
  const points = useStore(s => s.points);
  const streak = useStore(s => s.streak);
  const { isNative, permissions, checking, error: permissionError, refresh: refreshPermissions } = useNativePermissions();
  const [actionError, setActionError] = useState('');
  const [notifGranted, setNotifGranted] = useState(
    typeof Notification !== 'undefined' && Notification.permission === 'granted',
  );
  const bgName = ['森林', '海洋', '山脉', '花园', '日落'][profile.selectedBackground] || '森林';
  const [buildLabel, setBuildLabel] = useState('');
  useEffect(() => {
    if (!isNative) return;
    let active = true;
    void NativeFlow.getBuildInfo().then(info => {
      if (active && info.versionName) {
        const edition = info.channel === 'domestic' ? '国内版' : info.channel === 'play' ? 'Play 版' : 'Android';
        setBuildLabel(`${edition} · ${info.versionName}`);
      }
    }).catch(() => {});
    return () => { active = false; };
  }, [isNative]);

  const requestNotifications = async () => {
    if (isNative && (checking || permissions.unsupportedDevice)) return;
    setActionError('');
    try {
      if (isNative) {
        if (permissionError) {
          await refreshPermissions();
          return;
        }
        await NativeFlow.requestNotificationPermission();
        void refreshPermissions();
      } else if (typeof Notification !== 'undefined') {
        const result = await Notification.requestPermission();
        setNotifGranted(result === 'granted');
      }
    } catch {
      setActionError('无法打开通知权限设置，请稍后重试。');
    }
  };
  const notificationStatus = isNative && checking ? '检测中…'
    : isNative && permissionError ? '重新检测'
    : (isNative ? permissions.hasNotification : notifGranted) ? '已开启' : '未开启';
  const sections: { title: string; items: MenuItem[] }[] = [
    {
      title: '保护与提醒',
      items: [
        { icon: AppWindow, label: '受限应用', desc: `${profile.targetApps.length} 个`, color: '#247353', action: () => navigate('/target-apps') },
        { icon: SlidersHorizontal, label: '阻断设置', desc: `${profile.allowNaturalRest ? '标准' : '严格'} · ${profile.sessionLimit} 分钟`, color: '#367C98', action: () => navigate('/blocking-settings') },
        { 
          icon: Target, 
          label: '每日目标与偏好',
          desc: `${formatGoal(profile.dailyGoal)}/天`,
          color: '#247353',
          action: () => navigate('/profile-preferences') 
        },
        ...(isNative && permissions.unsupportedDevice ? [] : [
          { icon: Bell, label: '通知权限', desc: notificationStatus, disabled: isNative && checking, color: '#A36519', action: requestNotifications },
        ]),
      ],
    },
    {
      title: '帮助与数据',
      items: [
        { icon: BookOpen, label: '使用指南', color: '#247353', action: () => navigate('/help') },
        { icon: Activity, label: '效果验证与运行诊断', desc: '近 7 天', color: '#7C7893', action: () => navigate('/validation') },
        { icon: Shield, label: '隐私与数据', desc: '备份 · 清除 · 许可', color: '#367C98', action: () => navigate('/privacy') },
      ],
    },
  ];

  return (
    <div className="flex flex-col pb-28 px-4 min-[360px]:px-5 pt-6 sm:px-8 full-screen">
      <div className="flex items-center justify-between gap-3 mb-4">
        <h1 className="page-heading">我的</h1>
        <button className="text-[14px] font-semibold text-primary min-h-11 px-3 rounded-full hover:bg-white"
          onClick={() => navigate('/profile-preferences')}>编辑资料</button>
      </div>

      <div className="card flex items-center gap-4 p-4 mb-3">
        <div className="shrink-0 grid place-items-center w-14 h-14 rounded-full bg-primary/10 text-primary">
          <User size={27} aria-hidden="true" />
        </div>
        <div className="min-w-0">
          <h2 className="text-[19px] font-bold text-gray-900 truncate">{(profile.name || '').trim() || 'FlowBreak 用户'}</h2>
          <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-[13px] text-gray-600 mt-1.5">
            {profile.type !== 'other' && <span>{profile.type === 'student' ? '学生' : '上班族'}</span>}
            <span>{points} 积分</span>
            <span>连续 {streak} 天</span>
          </div>
        </div>
      </div>

      {/* Background Preview */}
      <button
        type="button"
        aria-label={`更换休息背景，当前${bgName}`}
        onClick={() => navigate('/profile-preferences#background')}
        className="relative overflow-hidden rounded-[20px] text-left text-white mb-6 bg-primary-dark"
      >
        <div className="absolute inset-0"><Landscape theme={profile.selectedBackground} /></div>
        <div className="relative scene-fade px-5 py-6 min-h-[clamp(126px,40vw,224px)] flex flex-col justify-center">
          <p className="flex items-center gap-1.5 text-[13px]"><Palette size={15} aria-hidden="true" />休息背景</p>
          <p className="flex items-center gap-2 text-[22px] font-semibold mt-1">{bgName}<ChevronRight size={18} aria-hidden="true" /></p>
        </div>
      </button>

      {/* Menu Sections */}
      {isNative && <LocalBreakLink />}
      {sections.map((section, si) => (
        <div key={si} className="mb-5">
          <h3 className="text-[15px] font-bold text-gray-700 mb-2 px-1">{section.title}</h3>
          <div className="card overflow-hidden">
            {section.items.map((item, i) => {
              const Icon = item.icon;
              return (
                <button
                  key={i}
                  onClick={item.action}
                  disabled={item.disabled}
                  className="flex items-center gap-3 w-full px-4 py-3.5 border-b border-gray-300/20 last:border-b-0 active:bg-gray-50 transition-colors text-left"
                >
                  <div className="w-9 h-9 rounded-xl flex items-center justify-center shrink-0" style={{ backgroundColor: item.color + '15' }}>
                    <Icon size={19} aria-hidden="true" style={{ color: item.color }} />
                  </div>
                  <span className="flex-1 min-w-0 flex items-center justify-between gap-x-3 gap-y-0.5 flex-wrap">
                    <span className="block text-[15px] font-medium text-gray-900">{item.label}</span>
                    {item.desc && <span className="block text-[13px] text-gray-500 leading-relaxed">{item.desc}</span>}
                  </span>
                  <ChevronRight size={16} className="text-gray-400 shrink-0" />
                </button>
              );
            })}
          </div>
        </div>
      ))}

      {actionError && <p role="alert" className="text-[13px] text-error text-center mb-3">{actionError}</p>}

      <button
        onClick={() => {
          navigate('/onboarding');
        }}
        className="flex items-center justify-center gap-2 min-h-12 py-3 text-gray-500 text-[14px] font-medium mt-2"
      >
        <RotateCcw size={16} aria-hidden="true" />
        <span>重新体验引导</span>
      </button>

      {/* Footer */}
      <div className="flex flex-col items-center justify-center gap-3 mt-6 mb-4">
        <Brand compact />
        <span className="text-[12px] text-center text-gray-500">{isNative ? buildLabel || 'Android' : `网页预览 · v${version}`}</span>
      </div>

    </div>
  );
}
