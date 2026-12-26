// src/components/BottomNav.tsx
import { Home, BarChart3, User } from 'lucide-react';
import { useLocation, useNavigate } from 'react-router';
import { motion } from 'framer-motion';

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
      <div className="flex items-center justify-around h-[68px] px-4 mx-auto">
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
              {isActive && (
                <motion.div
                  layoutId="tab-indicator"
                  aria-hidden="true"
                  className="absolute top-2 w-14 h-8 rounded-full bg-[#ddf1e5]"
                  transition={{ type: 'spring', stiffness: 400, damping: 30 }}
                />
              )}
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
