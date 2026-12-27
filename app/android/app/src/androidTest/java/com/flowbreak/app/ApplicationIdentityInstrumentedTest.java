package com.flowbreak.app;

import static org.junit.Assert.*;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.pm.ProviderInfo;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.getcapacitor.CapConfig;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Installed-binary smoke only; this does not certify OEM enforcement behavior. */
@RunWith(AndroidJUnit4.class)
public class ApplicationIdentityInstrumentedTest {
    @Test
    public void systemResourceOverlayChangesKeepTheMainWebViewOnApi36() throws Exception {
        if (android.os.Build.VERSION.SDK_INT < 36) return;
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ActivityInfo activity = context.getPackageManager().getActivityInfo(
                new ComponentName(context, MainActivity.class), 0);
        assertTrue((activity.configChanges & ActivityInfo.CONFIG_ASSETS_PATHS) != 0);
    }

    @Test
    public void automaticFontDownloadsAreDisabledWithoutRemovingLifecycleStartup() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ProviderInfo startup = context.getPackageManager().resolveContentProvider(
                context.getPackageName() + ".androidx-startup", PackageManager.GET_META_DATA);
        assertNotNull(startup);
        assertNotNull(startup.metaData);
        assertTrue(startup.metaData.containsKey("androidx.lifecycle.ProcessLifecycleInitializer"));
        assertFalse(startup.metaData.containsKey("androidx.emoji2.text.EmojiCompatInitializer"));
    }

    @Test
    public void installedIdentityMatchesTheSelectedChannel() {
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String expected = "domestic".equals(BuildConfig.CHANNEL)
                ? "com.flowbreak.app.cn" : "com.flowbreak.app";
        assertEquals(expected, appContext.getPackageName());
        assertEquals(24, appContext.getApplicationInfo().minSdkVersion);
        assertEquals(36, appContext.getApplicationInfo().targetSdkVersion);
    }

    @Test
    public void applicationDoesNotRequestOrHoldInternetPermission() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        PackageInfo info = context.getPackageManager().getPackageInfo(
                context.getPackageName(), PackageManager.GET_PERMISSIONS
        );
        assertNotNull(info.requestedPermissions);
        assertFalse(java.util.Arrays.asList(info.requestedPermissions)
                .contains(android.Manifest.permission.INTERNET));
        assertEquals(PackageManager.PERMISSION_DENIED,
                context.checkSelfPermission(android.Manifest.permission.INTERNET));
    }

    @Test
    public void bridgeDoesNotLogDeviceDataOrExposeWebViewInspection() {
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        CapConfig config = CapConfig.loadDefault(appContext);
        assertFalse(config.isLoggingEnabled());
        assertFalse(config.isWebContentsDebuggingEnabled());
    }

    @Test
    public void accessibilityServiceIsPackagedOnlyForDomestic() throws Exception {
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        PackageInfo info = appContext.getPackageManager().getPackageInfo(
                appContext.getPackageName(), PackageManager.GET_SERVICES
        );
        boolean accessibilityPresent = false;
        boolean foregroundServicePresent = false;
        if (info.services != null) {
            for (ServiceInfo service : info.services) {
                if ("com.flowbreak.app.FlowAccessibilityService".equals(service.name)) {
                    accessibilityPresent = true;
                    assertEquals("android.permission.BIND_ACCESSIBILITY_SERVICE", service.permission);
                }
                if ("com.flowbreak.app.FlowForegroundService".equals(service.name)) {
                    foregroundServicePresent = true;
                    assertFalse(service.exported);
                }
            }
        }
        assertTrue(foregroundServicePresent);
        assertEquals("domestic".equals(BuildConfig.CHANNEL), accessibilityPresent);
    }
}
