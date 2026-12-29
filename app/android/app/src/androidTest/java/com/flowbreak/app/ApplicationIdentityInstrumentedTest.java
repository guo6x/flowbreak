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
                new ComponentName(context, FlowActivity.class), 0);
        assertTrue((activity.configChanges & ActivityInfo.CONFIG_ASSETS_PATHS) != 0);
    }

    @Test
    public void onlyTheNativeLauncherCanBeOpenedFromOutside() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        PackageManager pm = context.getPackageManager();
        assertTrue(pm.getApplicationInfo(context.getPackageName(), PackageManager.GET_META_DATA)
                .metaData.getBoolean("android.webkit.WebView.MetricsOptOut"));
        ComponentName launcher = new ComponentName(context, MainActivity.class);
        assertEquals(launcher, pm.getLaunchIntentForPackage(context.getPackageName()).getComponent());
        assertTrue(pm.getActivityInfo(launcher, 0).exported);
        for (Class<?> type : new Class<?>[]{LocalBreakActivity.class, FlowActivity.class,
                AppPickerActivity.class, HistoryActivity.class, RestEntryActivity.class, SetupActivity.class}) {
            assertFalse(pm.getActivityInfo(new ComponentName(context, type), 0).exported);
        }
        ServiceInfo reminder = pm.getServiceInfo(new ComponentName(context, ReminderService.class), 0);
        assertFalse(reminder.exported);
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, reminder.getForegroundServiceType());
        }
        for (Class<?> page : new Class<?>[]{MainActivity.class, RestEntryActivity.class,
                AppPickerActivity.class, HistoryActivity.class, SetupActivity.class}) {
            assertTrue(NativePage.class.isAssignableFrom(page));
            assertFalse(com.getcapacitor.BridgeActivity.class.isAssignableFrom(page));
        }
    }

    @Test
    public void automaticFontDownloadsAreDisabledWithoutRemovingLifecycleStartup() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ProviderInfo startup = context.getPackageManager().resolveContentProvider(
                context.getPackageName() + ".androidx-startup", PackageManager.GET_META_DATA);
        assertNotNull(startup);
        assertFalse(startup.exported);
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
    public void privateRuntimeFilesAreExcludedFromAutomaticCloudAndDeviceTransfer() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals(0, context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP);
        java.util.Set<String> expected = new java.util.HashSet<>(java.util.Arrays.asList(
                "root", "file", "database", "sharedpref", "external",
                "device_root", "device_file", "device_database", "device_sharedpref"));
        java.util.Map<String, java.util.Set<String>> rules = new java.util.HashMap<>();
        try (android.content.res.XmlResourceParser parser = context.getResources()
                .getXml(R.xml.flowbreak_data_extraction)) {
            String section = null;
            while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (parser.getEventType() != org.xmlpull.v1.XmlPullParser.START_TAG) continue;
                if (parser.getDepth() == 2) {
                    section = parser.getName();
                    rules.put(section, new java.util.HashSet<>());
                } else if (parser.getDepth() == 3) {
                    assertEquals("exclude", parser.getName());
                    assertEquals(".", parser.getAttributeValue(null, "path"));
                    rules.get(section).add(parser.getAttributeValue(null, "domain"));
                }
            }
        }
        assertEquals(expected, rules.get("cloud-backup"));
        assertEquals(expected, rules.get("device-transfer"));
    }

    @Test
    public void applicationDoesNotRequestOrHoldInternetPermission() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        PackageInfo info = context.getPackageManager().getPackageInfo(
                context.getPackageName(), PackageManager.GET_PERMISSIONS
        );
        assertNotNull(info.requestedPermissions);
        assertTrue(java.util.Arrays.asList(info.requestedPermissions)
                .contains(android.Manifest.permission.ACCESS_NETWORK_STATE));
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
