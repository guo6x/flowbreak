package com.flowbreak.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewOutcomeReceiver;
import androidx.webkit.WebViewStartUpConfig;
import androidx.webkit.WebViewStartUpResult;
import androidx.webkit.WebViewStartupException;
import java.lang.ref.WeakReference;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Called only after choosing the web UI or reopening an existing session. */
final class FullModeStartup {
    private FullModeStartup() {}

    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(
            0, 1, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
            task -> new Thread(task, "FlowBreak-WebView"));
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static void prepare(Context app, Consumer<Boolean> callback) {
        // A slow provider can outlive the window. The activity owns this callback
        // only until Back, timeout, successful navigation or destruction.
        WeakReference<Consumer<Boolean>> target = new WeakReference<>(callback);
        try {
            WebViewStartUpConfig config = new WebViewStartUpConfig.Builder(task ->
                    WORKER.execute(() -> {
                        try {
                            task.run();
                        } catch (RuntimeException | LinkageError unavailable) {
                            // Older providers may fail during class loading, before onError.
                            deliver(target, false);
                        }
                    })).build();
            WebViewCompat.startUpWebView(app, config,
                    new WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException>() {
                        @Override public void onResult(WebViewStartUpResult result) {
                            deliver(target, true);
                        }

                        @Override public void onError(WebViewStartupException error) {
                            deliver(target, false);
                        }
                    });
        } catch (RuntimeException | LinkageError unavailable) {
            deliver(target, false);
        }
    }

    private static void deliver(WeakReference<Consumer<Boolean>> target, boolean ready) {
        MAIN.post(() -> {
            Consumer<Boolean> callback = target.get();
            if (callback != null) callback.accept(ready);
        });
    }
}
