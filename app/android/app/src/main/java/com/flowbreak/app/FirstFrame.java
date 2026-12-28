package com.flowbreak.app;

import android.app.Activity;
import android.os.Build;
import android.view.View;

/** Report the first usable screen, not the splash or a React redirect. */
final class FirstFrame {
    private FirstFrame() {}

    static void reportAfterDraw(Activity activity, View content) {
        if (activity.isFinishing() || activity.isDestroyed() || !content.isAttachedToWindow()) return;
        Runnable report = () -> {
            if (!activity.isFinishing() && !activity.isDestroyed() && content.isShown()
                    && content.getWindowVisibility() == View.VISIBLE) activity.reportFullyDrawn();
        };
        if (Build.VERSION.SDK_INT >= 29 && content.isHardwareAccelerated()) {
            content.getViewTreeObserver().registerFrameCommitCallback(report);
        } else {
            // Earlier Android versions expose traversal, not buffer submission.
            content.postOnAnimation(() -> content.post(report));
        }
        content.invalidate();
    }
}
