package com.flowbreak.app;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class NativeNavigationTest {
    private SharedPreferences prefs;
    private NativeFlowDataManager manager;

    @Before public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        manager = new NativeFlowDataManager(context);
        prefs = context.getSharedPreferences("notification-navigation-test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
    }

    @Test public void singleUseActivityExtraOnlyAllowsKnownPaths() {
        Intent open = new Intent().putExtra("navigateTo", "rest");
        assertEquals("/rest", MainActivity.takeNavigation(open));
        assertNull(MainActivity.takeNavigation(open));
        assertEquals("/dashboard", MainActivity.takeNavigation(
                new Intent().putExtra("navigateTo", "/dashboard")));
        assertNull(MainActivity.takeNavigation(new Intent().putExtra("navigateTo", "/other")));
        assertNull(MainActivity.takeNavigation(null));
    }

    @Test public void staleNotificationNeverStartsAnUnrelatedRest() {
        for (String state : new String[]{"GRACE", "IDLE", "PERCEPTION", "COGNITION"}) {
            prefs.edit().putString("pendingNavigation", "/rest").putString("blockState", state).apply();
            assertEquals("/dashboard", manager.consumePendingNavigation(prefs).optString("path"));
            assertEquals("", manager.consumePendingNavigation(prefs).optString("path"));
        }
    }

    @Test public void currentBlockOrOngoingRestCanReturnToTheRestPage() {
        for (String state : new String[]{"BLOCKED", "RESTING"}) {
            prefs.edit().putString("pendingNavigation", "/rest").putString("blockState", state).apply();
            assertEquals("/rest", manager.consumePendingNavigation(prefs).optString("path"));
        }
        prefs.edit().putString("pendingNavigation", "/other").apply();
        assertEquals("", manager.consumePendingNavigation(prefs).optString("path"));
    }

    @Test public void onlyANewBlockTapAfterThatSameInterruptionMayRestart() {
        String ended = FlowForegroundService.PREF_INTERRUPTED_REST_SESSION_ID;
        prefs.edit().putString("blockState", "RESTING").apply();
        NativeFlowDataManager.saveNavigation(prefs, "/rest");
        prefs.edit().putString("blockState", "BLOCKED").putLong(ended, 31L).apply();
        assertFalse(manager.consumePendingNavigation(prefs).has("interruptedSession"));
        NativeFlowDataManager.saveNavigation(prefs, "/rest");
        assertEquals(31L, manager.consumePendingNavigation(prefs).optLong("interruptedSession"));
        assertFalse(manager.consumePendingNavigation(prefs).has("interruptedSession"));
        NativeFlowDataManager.saveNavigation(prefs, "/rest");
        prefs.edit().putLong(ended, 32L).apply();
        assertFalse(manager.consumePendingNavigation(prefs).has("interruptedSession"));
        NativeFlowDataManager.saveNavigation(prefs, "/rest");
        prefs.edit().putString("blockState", "RESTING").apply();
        assertFalse(manager.consumePendingNavigation(prefs).has("interruptedSession"));
    }
}
