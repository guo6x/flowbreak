package com.flowbreak.app;

import android.content.Intent;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.BridgeActivity;

public class FlowActivity extends BridgeActivity {
    // A task Intent can survive process death. A previous opt-in may not open a
    // fresh WebView after a restart, on what may be a different network.
    private static final String EXTRA_PROCESS = "flowbreak.extensionProcess";
    private static final String PROCESS = java.util.UUID.randomUUID().toString();
    private boolean requestedHere;
    private boolean routeCommitted;

    static Intent requested(Context context) {
        return new Intent(context, FlowActivity.class).putExtra(EXTRA_PROCESS, PROCESS);
    }

    static boolean requestedHere(Intent intent) {
        return intent != null && PROCESS.equals(intent.getStringExtra(EXTRA_PROCESS));
    }

    // Capacitor's BridgeActivity inflates a layout containing the WebView before
    // invoking load(). Gate both hooks while still calling super.onCreate once.
    @Override public void setContentView(int layout) {
        if (requestedHere) super.setContentView(layout);
    }

    @Override protected void load() {
        if (requestedHere) super.load();
    }
    private ImageView opening;
    private final Runnable reveal = () -> {
        if (opening == null || isDestroyed() || isFinishing()) return;
        android.view.ViewGroup root = (android.view.ViewGroup) opening.getParent();
        if (root != null) root.removeView(opening);
        opening = null;
        getBridge().getWebView().setVisibility(View.VISIBLE);
    };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        // CrashLogger 已在 FlowBreakApplication.onCreate 中安装，覆盖所有进程（含服务进程）
        // 必须在 super.onCreate() 之前注册, BridgeActivity 在 onCreate 中通过 bridgeBuilder.create() 创建 Bridge,
        // super.onCreate() 之后再往 builder 加 plugin 不会被包含进去
        requestedHere = requestedHere(getIntent());
        if (requestedHere) registerPlugin(NativeFlowPlugin.class);
        super.onCreate(requestedHere ? savedInstanceState : null);
        if (!requestedHere) {
            startActivity(MainActivity.home(this));
            finish();
            return;
        }
        if (getBridge() == null || getBridge().getWebView() == null) {
            // BridgeActivity can fall back to its no-WebView layout. The timer
            // still works on devices where the system renderer is disabled.
            openLocalFallback();
            return;
        }
        WebView web = getBridge().getWebView();
        // Attach and measure normally, but don't rasterize the interim HTML,
        // router fallback and splash before the first actual screen.
        web.setVisibility(View.INVISIBLE);
        opening = new ImageView(this);
        opening.setImageResource(R.drawable.ic_splash_flowbreak);
        opening.setBackgroundResource(R.color.splash_background);
        opening.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        opening.setContentDescription("正在打开 FlowBreak");
        addContentView(opening, new FrameLayout.LayoutParams(-1, -1));
        // Old providers or a failed JS load must still show the embedded help.
        web.postDelayed(reveal, 1800);
        getOnBackPressedDispatcher().addCallback(this, webBack);
        if (savedInstanceState == null) handleIntent(getIntent());
    }

    private void openLocalFallback() {
        try {
            startActivity(new Intent(this, LocalBreakActivity.class)
                    .putExtra(LocalBreakActivity.NO_WEBVIEW, true));
        } catch (RuntimeException unavailable) {
            android.widget.Toast.makeText(this, "请从桌面重新打开 FlowBreak。",
                    android.widget.Toast.LENGTH_LONG).show();
        }
        finish();
    }

    void firstRouteCommitted() {
        if (routeCommitted) return;
        routeCommitted = true;
        android.content.SharedPreferences prefs = getSharedPreferences(FlowServiceStateStore.PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(LocalBreakActivity.FULL_MODE, false)) {
            prefs.edit().putBoolean(LocalBreakActivity.FULL_MODE, true).apply();
        }
        WebView web = getBridge().getWebView();
        web.postVisualStateCallback(1, new WebView.VisualStateCallback() {
            @Override public void onComplete(long requestId) {
                if (isDestroyed() || isFinishing()) return;
                web.removeCallbacks(reveal);
                reveal.run();
                FirstFrame.reportAfterDraw(FlowActivity.this, web);
            }
        });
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
            if (!routeCommitted && opening == null) {
                openLocalFallback();
                return;
            }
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
            getBridge().getWebView().removeCallbacks(reveal);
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
        NativeFlowDataManager.saveNavigation(
                getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE), path);
        dispatchPendingNavigation();
    }

    private void dispatchPendingNavigation() {
        if (getBridge() == null || getBridge().getWebView() == null) return;
        getBridge().getWebView().removeCallbacks(openPendingRoute);
        getBridge().getWebView().postDelayed(openPendingRoute, 100);
    }
}
