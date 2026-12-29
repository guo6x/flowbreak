import { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'com.flowbreak.app',
  appName: 'FlowBreak',
  webDir: 'dist',
  android: {
    // Same backdrop as the splash and HTML while the WebView starts.
    backgroundColor: '#F4F7F3',
    // Trial builds use a debug certificate. Keep device and usage data out
    // of the bridge console and disable WebView inspection in every build.
    loggingBehavior: 'none',
    webContentsDebuggingEnabled: false,
  },
};

export default config;
