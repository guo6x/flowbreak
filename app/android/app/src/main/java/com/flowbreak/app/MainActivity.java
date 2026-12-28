package com.flowbreak.app;

import android.content.SharedPreferences;

/** The launcher never passes external intents or arbitrary extras to the WebView. */
public final class MainActivity extends LocalBreakActivity {
    @Override boolean openExistingSession(SharedPreferences prefs) {
        // Keep a useful entry point on devices without reliable monitoring.
        if (NativeFlowPermissionManager.isUnsupportedDevice()) return false;
        boolean configured = prefs.getBoolean("serviceConfigured", false);
        if ((configured && prefs.getBoolean("monitoringEnabled", true))
                || prefs.contains(BackupRestore.PREPARED) || prefs.contains(BackupRestore.PROFILE)
                || prefs.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L) > 0L) return true;
        if (prefs.getBoolean(LOCAL_FIRST, false)) return false;
        return prefs.getBoolean(FULL_MODE, false) || configured || prefs.getInt("migrationVersion", 0) > 0;
    }
}
