package com.flowbreak.app;

import android.content.Intent;
import android.content.Context;
import android.os.Bundle;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        // CrashLogger 已在 FlowBreakApplication.onCreate 中安装，覆盖所有进程（含服务进程）
        // 必须在 super.onCreate() 之前注册, BridgeActivity 在 onCreate 中通过 bridgeBuilder.create() 创建 Bridge,
        // super.onCreate() 之后再往 builder 加 plugin 不会被包含进去
        registerPlugin(NativeFlowPlugin.class);
        super.onCreate(savedInstanceState);
        getOnBackPressedDispatcher().addCallback(this, webBack);
        if (savedInstanceState == null) handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    // Android gesture navigation and physical Back both enter the dispatcher.
    private final OnBackPressedCallback webBack = new OnBackPressedCallback(true) {
        private boolean waiting;

        @Override public void handleOnBackPressed() {
            if (waiting) return;
            if (getBridge() == null || getBridge().getWebView() == null) {
                fallBack();
                return;
            }
            waiting = true;
            getBridge().getWebView().evaluateJavascript(
                    "(window.__flowbreakHandleBack && window.__flowbreakHandleBack()) || "
                            + "(window.__flowbreakNavigateBack && window.__flowbreakNavigateBack()) || false",
                    value -> {
                        waiting = false;
                        if (!isFinishing() && !isDestroyed() && !"true".equals(value)) fallBack();
                    }
            );
        }

        private void fallBack() {
            setEnabled(false);
            try {
                getOnBackPressedDispatcher().onBackPressed();
            } finally {
                setEnabled(true);
            }
        }
    };

    private final Runnable refreshPermissions = () ->
            dispatchToPage("window.dispatchEvent(new Event('flow-permissions-changed'))");
    private final Runnable openPendingRoute = () ->
            dispatchToPage("window.dispatchEvent(new Event('flow-navigate'))");

    private void dispatchToPage(String script) {
        if (isFinishing() || isDestroyed() || getBridge() == null || getBridge().getWebView() == null) return;
        getBridge().getWebView().evaluateJavascript(script, null);
    }

    @Override public void onResume() {
        super.onResume();
        if (getBridge() != null && getBridge().getWebView() != null) {
            getBridge().getWebView().removeCallbacks(refreshPermissions);
            getBridge().getWebView().postDelayed(refreshPermissions, 250);
        }
    }

    @Override public void onPause() {
        if (getBridge() != null && getBridge().getWebView() != null) {
            getBridge().getWebView().removeCallbacks(refreshPermissions);
        }
        super.onPause();
    }

    @Override public void onDestroy() {
        if (getBridge() != null && getBridge().getWebView() != null) {
            getBridge().getWebView().removeCallbacks(openPendingRoute);
            getBridge().getWebView().removeCallbacks(refreshPermissions);
        }
        super.onDestroy();
    }

    static String takeNavigation(Intent intent) {
        if (intent == null) return null;
        String destination = intent.getStringExtra("navigateTo");
        intent.removeExtra("navigateTo");
        if (destination == null) return null;
        String path = destination.startsWith("/") ? destination : "/" + destination;
        return "/rest".equals(path) || "/dashboard".equals(path) ? path : null;
    }

    private void handleIntent(Intent intent) {
        String path = takeNavigation(intent);
        if (path == null) return;
        // Persist before touching the WebView. A cold start may still be loading React.
        synchronized (NativeFlowDataManager.NAVIGATION_LOCK) {
            getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE)
                    .edit().putString("pendingNavigation", path).apply();
        }
        dispatchPendingNavigation();
    }

    private void dispatchPendingNavigation() {
        if (getBridge() == null || getBridge().getWebView() == null) return;
        getBridge().getWebView().removeCallbacks(openPendingRoute);
        getBridge().getWebView().postDelayed(openPendingRoute, 100);
    }
}
