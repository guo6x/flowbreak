package com.flowbreak.app;

import android.net.TrafficStats;
import android.os.Process;
import java.util.Locale;

/** Counter observations for our own UID only. Never persisted or included in an export. */
final class LocalTraffic {
    private static volatile LocalTraffic beforeExtension;
    private final long received;
    private final long sent;

    LocalTraffic(long received, long sent) {
        this.received = received;
        this.sent = sent;
    }

    static LocalTraffic read() {
        try {
            int self = Process.myUid();
            return new LocalTraffic(TrafficStats.getUidRxBytes(self), TrafficStats.getUidTxBytes(self));
        } catch (RuntimeException unavailable) {
            return new LocalTraffic(-1, -1);
        }
    }

    static void remember(LocalTraffic reading) { beforeExtension = reading; }

    private static String amount(long value) {
        if (value < 1000L) return value + " 字节";
        if (value < 1_000_000L) return String.format(Locale.US, "%.1f KB", value / 1000.0);
        return String.format(Locale.US, "%.2f MB", value / 1_000_000.0);
    }

    private static String totals(long rx, long tx) {
        return "接收 " + amount(rx) + "　发送 " + amount(tx);
    }

    private boolean known() { return received >= 0L && sent >= 0L; }

    String display() {
        if (!known()) return "手机暂未提供流量统计。";
        LocalTraffic previous = beforeExtension;
        String total = totals(received, sent);
        if (previous == null || !previous.known()) return total + "\n本次运行暂无打开扩展前的读数。";
        if (received < previous.received || sent < previous.sent) return total + "\n系统计数已变化，无法与上次比较。";
        return total + "\n自上次确认打开扩展前的读数起新增\n"
                + totals(received - previous.received, sent - previous.sent);
    }
}
