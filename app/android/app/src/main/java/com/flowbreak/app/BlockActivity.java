package com.flowbreak.app;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;

public class BlockActivity extends ComponentActivity {
    private BlockPromptView prompt;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!canContinueBlockedEntry()) {
            finish();
            return;
        }
        // Gesture and button Back must have the same outcome, without granting access.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                prompt.cancelHold();
                moveTaskToBack(true);
            }
        });
        androidx.core.view.WindowInsetsControllerCompat bars =
                androidx.core.view.WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(true);
        bars.setAppearanceLightNavigationBars(true);
        getWindow().setStatusBarColor(Color.rgb(244, 248, 244));
        getWindow().setNavigationBarColor(Color.rgb(244, 248, 244));
        SharedPreferences prefs = getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        prompt = new BlockPromptView(this, getIntent().getStringExtra("blockedPackage"),
                prefs.getLong("sessionMs", 0L), prefs.getBoolean("allowEmergencyUnlock", true));
        prompt.rest.setOnClickListener(v -> {
            prompt.cancelHold();
            // The activity may outlive the monitor tick that caused it to be
            // shown. Revalidate immediately before entering RestMode so a
            // stale persisted BLOCKED state cannot become RESTING.
            if (!canContinueBlockedEntry()) {
                finish();
                return;
            }
            Intent intent = new Intent(this, MainActivity.class);
            intent.putExtra("navigateTo", "rest");
            startActivity(intent);
            finish();
        });
        prompt.onEmergencyHold(() -> {
            if (!canContinueBlockedEntry() || isFinishing()) {
                finish();
                return;
            }
            // Use the same service-owned commit as the overlay. A stale fallback
            // must never consume the allowance before the monitor checks BLOCKED.
            FlowForegroundService.requestBlockedEmergency(unlocked -> runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (unlocked) finish();
                else prompt.unlockFailed();
            }));
        });
        setContentView(prompt);
    }

    @Override protected void onResume() {
        super.onResume();
        // Dismiss an already-created fallback activity as soon as it becomes
        // visible after the current core runtime has gone stale or the
        // BLOCKED state has been resolved elsewhere.
        if (!canContinueBlockedEntry()) finish();
        else if (prompt != null) prompt.setEmergencyAllowed(
                getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE)
                        .getBoolean("allowEmergencyUnlock", true));
    }

    @Override protected void onPause() {
        if (prompt != null) prompt.cancelHold();
        super.onPause();
    }

    /** Package-private seam keeps the lifecycle/action gate deterministic in JVM tests. */
    boolean currentCoreRuntimeHealthy() {
        return FlowForegroundService.isProtectionRuntimeHealthy();
    }

    private boolean canContinueBlockedEntry() {
        SharedPreferences prefs = getSharedPreferences(
                FlowServiceStateStore.PREFS,
                Context.MODE_PRIVATE
        );
        String state = prefs.getString(
                "blockState",
                BlockStateMachine.State.IDLE.name()
        );
        return BlockStateMachine.State.BLOCKED.name().equals(state)
                && BlockedRestEntryGate.isAllowed(state, currentCoreRuntimeHealthy());
    }
}
