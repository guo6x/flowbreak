package com.flowbreak.app;

import android.content.SharedPreferences;

/** An independent stopwatch. It cannot create a protected rest, points or grace. */
final class LocalBreakTimer {
    private static final String START = "localTimerStartedElapsed";
    private static final String DURATION = "localTimerMinutes";
    private static final String BOOT = "localTimerBoot";
    private final SharedPreferences prefs;
    private final int boot;
    private long start = -1;
    private int minutes;

    static boolean isTimerKey(String key) {
        return START.equals(key) || DURATION.equals(key) || BOOT.equals(key);
    }

    LocalBreakTimer(SharedPreferences prefs, int boot, long now) {
        this.prefs = prefs;
        this.boot = boot;
        if (!prefs.contains(START)) return;
        start = prefs.getLong(START, -1);
        minutes = prefs.getInt(DURATION, 0);
        if (boot < 0 || prefs.getInt(BOOT, -1) != boot || !valid(minutes)
                || start < 0 || now < start || now - start > minutes * 60_000L + 600_000L) {
            dropStoredClock();
        }
    }

    private static boolean valid(int minutes) {
        return minutes == 2 || minutes == 3 || minutes == 5;
    }

    void start(int minutes, long now) {
        if (!valid(minutes) || now < 0) throw new IllegalArgumentException();
        this.minutes = minutes;
        start = now;
        // If Android does not expose a boot identifier, keep the timer in memory only.
        if (boot >= 0) prefs.edit().putLong(START, now).putInt(BOOT, boot)
                .putInt(DURATION, minutes).apply();
    }

    int minutes() { return minutes; }
    String identity() { return boot + ":" + start; }

    boolean ownsClock(long now) {
        return active() && now >= start && (boot < 0 || (prefs.getLong(START, -1L) == start
                && boot == prefs.getInt(BOOT, -1) && minutes == prefs.getInt(DURATION, -1)));
    }

    boolean active() {
        return start >= 0;
    }

    long secondsLeft(long now) {
        if (!active() || now < start) return 0;
        return Math.max(0, minutes * 60_000L - (now - start) + 999) / 1000;
    }

    void clear() {
        if (boot >= 0 && start >= 0 && prefs.getLong(START, -1L) == start
                && prefs.getInt(BOOT, -1) == boot && prefs.getInt(DURATION, -1) == minutes) {
            dropStoredClock();
        } else start = -1;
    }

    private void dropStoredClock() {
        start = -1;
        prefs.edit().remove(START).remove(DURATION).remove(BOOT).apply();
    }
}
