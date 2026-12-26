import { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'com.flowbreak.app',
  appName: 'FlowBreak',
  webDir: 'dist',
  android: {
    // Trial builds use a debug certificate. Keep device and usage data out
    // of the bridge console and disable WebView inspection in every build.
    loggingBehavior: 'none',
    webContentsDebuggingEnabled: false,
  },
};

export default config;
