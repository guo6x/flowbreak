// src/components/BottomNav.tsx
import { Home, BarChart3, User } from 'lucide-react';
import { useLocation, useNavigate } from 'react-router';

const tabs = [
  { path: '/dashboard', icon: Home, label: '仪表盘' },
  { path: '/stats', icon: BarChart3, label: '统计' },
  { path: '/profile', icon: User, label: '我的' },
];

export default function BottomNav() {
  const location = useLocation();
  const navigate = useNavigate();

  if (!tabs.some(tab => tab.path === location.pathname)) return null;

  return (
    <nav aria-label="主导航" className="app-fixed-bottom fixed bottom-0 left-0 right-0 bg-white border-t border-gray-200 z-50" style={{ paddingBottom: 'max(env(safe-area-inset-bottom), 8px)' }}>
      <div className="relative flex items-center justify-around h-[68px] px-4 mx-auto">
        <div aria-hidden="true" className="absolute inset-x-4 top-2 pointer-events-none">
          <div className="w-1/3 flex justify-center nav-position"
            style={{ transform: `translateX(${tabs.findIndex(t => t.path === location.pathname) * 100}%)` }}>
            <span className="w-14 h-8 rounded-full bg-[#ddf1e5]" />
          </div>
        </div>
        {tabs.map(tab => {
          const isActive = location.pathname === tab.path;
          const Icon = tab.icon;
          return (
            <button
              key={tab.path}
              onClick={() => navigate(tab.path)}
              aria-current={isActive ? 'page' : undefined}
              aria-label={tab.label}
              className="relative flex flex-col items-center justify-center flex-1 h-full"
            >
              <Icon aria-hidden="true"
                size={22}
                className={`relative transition-colors ${isActive ? 'text-primary' : 'text-gray-500'}`}
                strokeWidth={isActive ? 2.5 : 1.8}
              />
              <span className={`text-[12px] mt-2 ${isActive ? 'text-primary font-semibold' : 'text-gray-500'}`}>
                {tab.label}
              </span>
            </button>
          );
        })}
      </div>
    </nav>
  );
}
