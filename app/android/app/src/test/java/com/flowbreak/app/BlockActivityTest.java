package com.flowbreak.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import androidx.test.core.app.ApplicationProvider;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class BlockActivityTest {
    private SharedPreferences prefs;
    private ActivityController<TestableBlockActivity> controller;

    @Before public void setUp() {
        prefs = ApplicationProvider.getApplicationContext()
                .getSharedPreferences(FlowServiceStateStore.PREFS, Context.MODE_PRIVATE);
        prefs.edit()
                .clear()
                .putString("blockState", BlockStateMachine.State.BLOCKED.name())
                .commit();
    }

    @After public void tearDown() {
        if (controller != null) controller.destroy();
        prefs.edit().clear().commit();
    }

    @Test public void holdShowsProgressAndCannotFinishAfterActivityIsPaused() {
        TestableBlockActivity activity = launch();
        BlockPromptView prompt = (BlockPromptView) ((ViewGroup)
                activity.findViewById(android.R.id.content)).getChildAt(0);
        java.util.concurrent.atomic.AtomicInteger submitted = new java.util.concurrent.atomic.AtomicInteger();
        prompt.onEmergencyHold(submitted::incrementAndGet);
        touch(prompt, android.view.MotionEvent.ACTION_DOWN);
        advance(4);
        assertTrue(prompt.emergency.getText().toString().contains("6 秒"));
        controller.pause();
        advance(7);
        assertEquals(0, submitted.get());
        assertTrue(prompt.emergency.getText().toString().contains("每日一次"));
    }

    @Test public void holdingRequiresTenUninterruptedSecondsAndDoesNotSubmitTwice() {
        BlockPromptView prompt = new BlockPromptView(
                ApplicationProvider.getApplicationContext(), "test.app", 30_000L, true);
        java.util.concurrent.atomic.AtomicInteger submitted = new java.util.concurrent.atomic.AtomicInteger();
        prompt.onEmergencyHold(submitted::incrementAndGet);
        touch(prompt, android.view.MotionEvent.ACTION_DOWN);
        advance(9);
        assertEquals(0, submitted.get());
        touch(prompt, android.view.MotionEvent.ACTION_UP);
        advance(1);
        assertEquals(0, submitted.get());
        touch(prompt, android.view.MotionEvent.ACTION_DOWN);
        advance(1);
        prompt.setEmergencyAllowed(false);
        advance(10);
        assertEquals(0, submitted.get());
        prompt.setEmergencyAllowed(true);
        touch(prompt, android.view.MotionEvent.ACTION_DOWN);
        advance(10);
        touch(prompt, android.view.MotionEvent.ACTION_DOWN);
        advance(10);
        assertEquals(1, submitted.get());
    }

    @Test public void accessibilityRequiresSeparateConfirmationAndExpires() {
        BlockPromptView prompt = new BlockPromptView(
                ApplicationProvider.getApplicationContext(), "test.app", 30_000L, true);
        java.util.concurrent.atomic.AtomicInteger submitted = new java.util.concurrent.atomic.AtomicInteger();
        prompt.onEmergencyHold(submitted::incrementAndGet);
        int click = android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK;
        assertTrue(prompt.emergency.performAccessibilityAction(click, null));
        advance(9);
        prompt.emergency.performAccessibilityAction(click, null);
        advance(2);
        assertEquals(0, submitted.get());
        prompt.emergency.performAccessibilityAction(click, null);
        advance(10);
        assertTrue(prompt.emergency.getText().toString().contains("确认紧急使用"));
        advance(31);
        assertTrue(prompt.emergency.getText().toString().contains("每日一次"));
        prompt.emergency.performAccessibilityAction(click, null);
        advance(10);
        assertEquals(0, submitted.get());
        prompt.emergency.performAccessibilityAction(click, null);
        prompt.emergency.performAccessibilityAction(click, null);
        assertEquals(1, submitted.get());
    }

    @Test public void keyboardHoldStopsOnKeyUpOrWindowLoss() {
        BlockPromptView prompt = new BlockPromptView(
                ApplicationProvider.getApplicationContext(), "test.app", 30_000L, true);
        java.util.concurrent.atomic.AtomicInteger submitted = new java.util.concurrent.atomic.AtomicInteger();
        prompt.onEmergencyHold(submitted::incrementAndGet);
        android.view.KeyEvent down = new android.view.KeyEvent(0, android.view.KeyEvent.KEYCODE_SPACE);
        android.view.KeyEvent up = new android.view.KeyEvent(1, android.view.KeyEvent.KEYCODE_SPACE);
        prompt.emergency.dispatchKeyEvent(down);
        advance(8);
        prompt.emergency.dispatchKeyEvent(up);
        advance(3);
        prompt.emergency.dispatchKeyEvent(down);
        advance(8);
        prompt.onWindowFocusChanged(false);
        advance(4);
        assertEquals(0, submitted.get());
        prompt.emergency.dispatchKeyEvent(down);
        advance(10);
        prompt.emergency.dispatchKeyEvent(up);
        assertEquals(1, submitted.get());
    }

    private static void advance(long seconds) {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(seconds, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static void touch(BlockPromptView prompt, int action) {
        android.view.MotionEvent event = android.view.MotionEvent.obtain(0L, 0L, action, 0f, 0f, 0);
        try {
            assertTrue(prompt.emergency.dispatchTouchEvent(event));
        } finally {
            event.recycle();
        }
    }

    @Test public void staleRuntimeClosesActivityBeforeRestEntry() {
        TestableBlockActivity activity = launch();
        Button rest = findButton(activity.getWindow().getDecorView());
        assertNotNull(rest);

        activity.coreRuntimeHealthy = false;
        rest.performClick();

        assertTrue(activity.isFinishing());
        assertEquals(0, activity.startActivityAttempts);
    }

    @Test public void resumedActivityClosesWhenRuntimeBecomesStale() {
        TestableBlockActivity activity = launch();

        activity.coreRuntimeHealthy = false;
        activity.onResume();

        assertTrue(activity.isFinishing());
    }

    @Test public void healthyBlockedEntryStillNavigatesToRest() {
        TestableBlockActivity activity = launch();
        Button rest = findButton(activity.getWindow().getDecorView());
        assertNotNull(rest);

        rest.performClick();

        assertEquals(1, activity.startActivityAttempts);
        assertNotNull(activity.startedIntent);
        assertEquals("rest", activity.startedIntent.getStringExtra("navigateTo"));
    }

    @Test public void resolvedBlockedStateDoesNotRenderFallbackActivity() {
        prefs.edit().putString("blockState", BlockStateMachine.State.GRACE.name()).commit();

        controller = Robolectric.buildActivity(TestableBlockActivity.class).create();

        assertTrue(controller.get().isFinishing());
    }

    private TestableBlockActivity launch() {
        controller = Robolectric.buildActivity(TestableBlockActivity.class)
                .create()
                .start()
                .resume()
                .visible();
        return controller.get();
    }

    private static Button findButton(View view) {
        if (view instanceof Button) return (Button) view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            Button button = findButton(group.getChildAt(i));
            if (button != null) return button;
        }
        return null;
    }

    static class TestableBlockActivity extends BlockActivity {
        boolean coreRuntimeHealthy = true;
        int startActivityAttempts;
        Intent startedIntent;

        @Override boolean currentCoreRuntimeHealthy() {
            return coreRuntimeHealthy;
        }

        @Override public void startActivity(Intent intent) {
            startActivityAttempts++;
            startedIntent = intent;
        }
    }
}
