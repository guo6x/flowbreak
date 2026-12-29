import React from 'react';
import ReactDOM from 'react-dom/client';
import App from './App';
import { useStore } from './hooks/useStore';

// A cold start already has this local preference. Resolve it before the
// router mounts so the first paint doesn't render a throwaway redirect.
if (location.pathname === '/') {
  const path = useStore.getState().profile.onboardingDone ? '/dashboard' : '/onboarding';
  history.replaceState(history.state, '', path + location.search + location.hash);
}

ReactDOM.createRoot(document.getElementById('root') as HTMLElement).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
