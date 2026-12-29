package com.flowbreak.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.JSObject;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A native view of the existing service-owned REST protocol. Never grants access locally. */
public final class RestEntryActivity extends NativePage {
    private static final String BLOCKER = "fromBlocker";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::read;
    private NativeFlowServiceController controller;
    private TextView heading;
    private TextView clock;
    private TextView hint;
    private TextView message;
    // UI only. This process remembers a choice for the same verified session, never an access grant.
    private static long selectedSession;
    private static String sessionExercise = "eye";
    private RestGuide guide;
    private Button confirm;
    private Button cancel;
    private Button home;
    private Button repair;
    private boolean checkService;
    private boolean missingUsage;
    private long id;
    private String token = "";
    private long requestedAt;
    private boolean visible;
    private boolean busy;
    private boolean ready;
    private boolean confirmationFailed;
    private boolean done;
    private boolean interruptedResult;
    private int visit;
    private String exercise = "eye";

    static Intent intent(Context context) {
        return new Intent(context, RestEntryActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(BLOCKER, true);
    }

    static Intent fromPrompt(Context context, String key) {
        return new Intent(context, RestEntryActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("promptKey", key);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        createPage();
        controller = new NativeFlowServiceController(this);
        brand();
        RestScene scene = artwork();
        heading = text(page, "正在核对休息", 23, INK, 21, true);
        heading.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        guide = new RestGuide(this, scene, true, this::selectExercise);
        clock = text(page, "", 27, GREEN, 9, true);
        clock.setFontFeatureSettings("tnum");
        hint = text(page, "锁屏也能计时，结束后请回来确认。", 15, MUTED, 6, false);
        if (state != null) {
            id = state.getLong("id");
            token = state.getString("token", "");
            requestedAt = state.getLong("at");
            exercise = state.getString("exercise", "eye");
            interruptedResult = state.getBoolean("interruptedResult");
            confirmationFailed = state.getBoolean("confirmationFailed");
        }
        clock.setVisibility(View.GONE);
        message = text(page, "", 15, INK, 10, true);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        message.setVisibility(View.GONE);
        repair = action(page, "检查权限", true, 12, v -> {
            NativeFlowPermissionManager access = new NativeFlowPermissionManager(this);
            boolean opened = missingUsage ? navigate(access, usageDetails(), access.usageStatsSettingsIntent())
                    : navigate(access, access.overlaySettingsIntent());
            notice(opened ? "" : "无法打开设置，请从手机设置中手动检查权限。");
        });
        repair.setVisibility(View.GONE);
        confirm = action(page, "确认完成，回到桌面", true, 16, v -> complete());
        home = action(page, "返回首页", false, 12, v -> goHome());
        cancel = action(page, "结束本次休息", false, 10, v -> askToCancel());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { goHome(); }
        });
        buttons(false, false);
        if (state != null && state.containsKey("result")) {
            showResult(state.getString("result", ""), state.getString("note", ""));
        } else if (state == null) {
            // Only the non-exported accessibility route may already own a BEGIN command.
            String existingRequest = getIntent().getStringExtra("requestToken");
            if (existingRequest != null && !existingRequest.isEmpty()) {
                token = existingRequest;
                requestedAt = SystemClock.elapsedRealtime();
                return;
            }
            token = UUID.randomUUID().toString();
            requestedAt = SystemClock.elapsedRealtime();
            busy = true;
            boolean fromBlocker = getIntent().getBooleanExtra(BLOCKER, false);
            worker.execute(() -> enter(fromBlocker));
        }
    }

    private void selectExercise(String choice) {
        if (done || ready || id <= 0) return;
        selectedSession = id;
        exercise = sessionExercise = choice;
        update(heading, RestGuide.heading(choice));
    }

    private void goHome() {
        if (done && interruptedResult) {
            // Acknowledge only this result when the user leaves it. The controller
            // rechecks the session so an old screen cannot dismiss a newer notice.
            NativeFlowServiceController.acknowledgeRestInterruption(prefs(), id);
        }
        startActivity(MainActivity.home(this));
        finish();
    }

    private void notice(String value) {
        update(message, value);
        message.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void enter(boolean fromBlocker) {
        SharedPreferences p = prefs();
        String request = token;
        try {
            NativeFlowPermissionManager access = new NativeFlowPermissionManager(this);
            if (MainActivity.pendingRestore(p) || ReminderService.enabled(p) || ReminderService.running()
                    || !access.isProtectionRuntimeAvailable()) {
                end("暂时无法开始引导休息", "请回到首页核对当前模式。自由休息仍可使用。");
                return;
            }
            if (MainActivity.hasRest(p)) {
                long existing = p.getLong(FlowForegroundService.PREF_REST_SESSION_ID, 0L);
                String existingToken = p.getString(FlowForegroundService.PREF_REST_BEGIN_REQUEST_TOKEN, "");
                main.post(() -> {
                    id = existing;
                    token = existingToken;
                    resumeReading();
                });
                return;
            }
            String key = getIntent().getStringExtra("promptKey");
            if (key != null && (!FlowForegroundService.isCurrentPrompt(key) || !MainActivity.wantsProtection(p))) {
                end("这轮提醒已结束", "可以回到首页，按自己的节奏开始休息。");
                return;
            }
            String state = controller.blockState(p).optString("state", "IDLE");
            if ((fromBlocker && !"BLOCKED".equals(state))
                    || !FlowForegroundService.isRestEntryAllowedForState(state)
                    || "GRACE".equals(state) || !access.hasUsageStats()
                    || (MainActivity.wantsProtection(p) && !access.hasOverlay())) {
                end("休息还没有开始", "请核对使用情况访问和保护状态，或使用自由休息。");
                return;
            }
            synchronized (RestBeginRequestTokenStore.LOCK) {
                if (MainActivity.hasRest(p) || RestBeginRequestTokenStore.STATUS_PENDING.equals(
                        p.getString(RestBeginRequestTokenStore.PREF_STATUS, ""))) {
                    end("休息正在核对", "请稍后从首页继续。");
                    return;
                }
                if (!RestBeginRequestTokenStore.persistLatestRequest(p, request)) {
                    end("休息未能保存", "请检查手机剩余空间后重试。");
                    return;
                }
            }
            controller.sendAction(FlowForegroundService.ACTION_BEGIN_REST, null, request);
            main.post(this::resumeReading);
        } catch (RuntimeException error) {
            RestBeginRequestTokenStore.recordRejectedIfCurrent(p, request, "SERVICE_COMMAND_FAILED");
            end("还未确认休息", "请回到首页核对当前状态。");
        }
    }

    private void resumeReading() {
        busy = false;
        if (visible && alive()) read();
    }

    private void read() {
        main.removeCallbacks(poll);
        if (!visible || busy || done || !alive()) return;
        int version = visit;
        boolean check = checkService;
        checkService = false;
        worker.execute(() -> {
            try {
                SharedPreferences p = prefs();
                JSObject value = controller.blockState(p);
                NativeFlowPermissionManager access = new NativeFlowPermissionManager(this);
                boolean usage = access.hasUsageStats();
                boolean overlay = !MainActivity.wantsProtection(p) || access.hasOverlay();
                boolean active = FlowForegroundService.isProtectionServiceRuntimeActive();
                if (check && usage && overlay && !active && MainActivity.hasRest(p)
                        && !MainActivity.pendingRestore(p) && !ReminderService.enabled(p) && !ReminderService.running()
                        && access.isProtectionRuntimeAvailable()) {
                    controller.sendAction(FlowForegroundService.ACTION_RELOAD);
                }
                main.post(() -> {
                    if (!visible || !alive() || done || busy || version != visit) return;
                    render(value, active, usage, overlay);
                    if (!done) main.postDelayed(poll, 500L);
                });
            } catch (RuntimeException unavailable) {
                end("暂时无法核对", "请回到首页检查休息状态。");
            }
        });
    }

    private static void update(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    static long remainingSeconds(JSObject value) {
        long required = value.optLong("restRequiredSeconds");
        long seconds = value.optLong("restRemainingSeconds", -1L);
        return value.optBoolean("restClockValid") && !value.optBoolean("restCancellationPending")
                && required > 0L && seconds >= 0L && seconds <= required ? seconds : -1L;
    }

    void render(JSObject value, boolean active, boolean usage, boolean overlay) {
        if (done) return;
        long current = value.optLong("restSessionId");
        boolean matches = current > 0 && !token.isEmpty() && "RESTING".equals(value.optString("state"))
                && token.equals(value.optString("restBeginRequestToken"));
        if (id == 0 && matches) id = current;
        if (id == 0) {
            boolean rejected = token.equals(value.optString("restBeginRequestStatusToken"))
                    && "REJECTED".equals(value.optString("restBeginRequestStatus"));
            long age = SystemClock.elapsedRealtime() - requestedAt;
            if (rejected || age < 0L || age > 12_000L) {
                end("休息还未确认", "请返回首页，核对是否已经开始。");
            }
            return;
        }
        if (!matches || current != id) {
            if (id == value.optLong("completedRestSessionId")) {
                end("休息完成", "这次休息已记录。下次打开所选应用时重新计时。");
            } else if (id == value.optLong("interruptedRestSessionId")) {
                interruptedResult = true;
                end("本次休息中断了", "使用所选应用累计满 5 秒。准备好后，可以再试一次。");
            } else {
                end("休息状态已变化", "请返回首页查看当前状态。");
            }
            return;
        }
        if (selectedSession == id) exercise = sessionExercise;
        long seconds = remainingSeconds(value);
        boolean valid = seconds >= 0L;
        missingUsage = !usage;
        boolean permitted = usage && overlay;
        repair.setVisibility(permitted ? View.GONE : View.VISIBLE);
        if (!permitted) update(repair, !usage ? "检查使用情况访问" : "检查悬浮窗权限");
        ready = valid && seconds == 0L && active && permitted;
        clock.setVisibility(ready ? View.GONE : View.VISIBLE);
        boolean counting = seconds > 0L && active && permitted;
        if (counting) guide.show(exercise);
        else guide.hide();
        update(heading, !permitted ? "请先恢复权限" : !valid || !active ? "需要核对休息状态"
                : ready ? BreakPlan.duration(value.optLong("restRequiredSeconds")) + "到了"
                : RestGuide.heading(exercise));
        update(clock, valid ? MainActivity.time(seconds) : "—");
        update(hint, !permitted ? "回来后会重新核对本次休息。记录不完整时不会放行。"
                : !valid || !active ? "计时尚未确认，请返回首页检查。不会自动放行。"
                : ready ? "可以稍后确认。确认前使用所选应用累计满 5 秒，仍会中断休息。\n确认成功后，下次使用从零计时。"
                : "引导休息 · 锁屏也计时，到时回来确认。使用所选应用累计满 5 秒会中断。");
        update(cancel, counting ? "提前结束休息" : "结束本次休息");
        String destination = counting ? "返回首页，继续计时" : "返回首页";
        if (!destination.contentEquals(home.getText())) {
            home.setText(destination);
            style(home, counting);
        }
        // If completion cannot be verified, keep the user in control without granting access.
        boolean canLeave = !ready || confirmationFailed;
        home.setVisibility(canLeave ? View.VISIBLE : View.GONE);
        buttons(ready, canLeave && active && !token.isEmpty() && !value.optBoolean("restCancellationPending"));
    }

    private void buttons(boolean finish, boolean quit) {
        confirm.setVisibility(finish ? View.VISIBLE : View.GONE);
        cancel.setVisibility(quit ? View.VISIBLE : View.GONE);
    }

    private void complete() {
        if (busy || !visible || !ready || done || id <= 0L) return;
        final int confirmedVisit = visit;
        busy = true;
        buttons(false, false);
        notice("正在核对休息记录…");
        boolean queued = FlowForegroundService.requestRestCompletion(id, exercise,
                new NativeFlowRestCoordinator(this), new FlowForegroundService.RestCompletionCallback() {
                    @Override public void onSuccess(NativeFlowRestCoordinator.Result result) {
                        main.post(() -> {
                            if (!alive()) return;
                            showResult("休息完成", "这次休息已记录。下次打开所选应用时重新计时。");
                            if (visible && visit == confirmedVisit && hasWindowFocus()) returnToDesktop();
                        });
                    }
                    @Override public void onRejected(String reason, Exception error) { retry(reason); }
                    @Override public void onDeferred() { retry(RestCompletionIntegrityGate.RETRYABLE_MESSAGE); }
                });
        if (!queued) retry(RestCompletionIntegrityGate.RETRYABLE_MESSAGE);
    }

    private void askToCancel() {
        if (busy || done || !visible || id <= 0 || token.isEmpty()) return;
        new AlertDialog.Builder(this).setTitle("结束本次休息？")
                .setMessage("结束后不计入完成次数，并恢复原来的使用进度。")
                .setNegativeButton("继续休息", null)
                .setPositiveButton("确认结束", (dialog, which) -> cancelSession()).show();
    }

    private void cancelSession() {
        if (busy || done || !visible || id <= 0 || token.isEmpty()) return;
        busy = true;
        buttons(false, false);
        notice("正在确认…");
        boolean queued = FlowForegroundService.requestRestCancellation(id, token,
                new FlowForegroundService.RestCancellationCallback() {
                    @Override public void onCancelled() {
                        end("已结束本次休息", "这次没有计入完成次数。可以回到首页查看当前状态。");
                    }
                    @Override public void onRejected(String reason) { retry(reason); }
                    @Override public void onDeferred() { retry("还未确认退出，请稍后重试。"); }
                });
        if (!queued) retry("服务暂不可用，请回到首页核对。");
    }

    private void retry(String reason) {
        main.post(() -> {
            if (!alive()) return;
            if (ready) confirmationFailed = true;
            notice(reason);
            resumeReading();
        });
    }

    private void end(String title, String note) {
        main.post(() -> {
            if (alive()) showResult(title, note);
        });
    }

    private void showResult(String title, String note) {
        done = true;
        ready = busy = false;
        main.removeCallbacks(poll);
        buttons(false, false);
        repair.setVisibility(View.GONE);
        guide.hide();
        update(home, "返回首页");
        home.setVisibility(View.VISIBLE);
        clock.setVisibility(View.GONE);
        update(heading, title);
        update(hint, note);
        notice("");
        style(home, true);
    }

    @Override protected void onResume() {
        super.onResume();
        checkService = true;
        visible = true;
        read();
    }

    @Override protected void onPause() {
        visible = false;
        ready = false;
        visit++;
        guide.hide();
        buttons(false, false);
        main.removeCallbacks(poll);
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (done) {
            state.putString("result", heading.getText().toString());
            state.putString("note", hint.getText().toString());
            state.putBoolean("interruptedResult", interruptedResult);
        }
        state.putLong("id", id);
        state.putString("token", token);
        state.putBoolean("confirmationFailed", confirmationFailed);
        state.putLong("at", requestedAt);
        state.putString("exercise", exercise);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
