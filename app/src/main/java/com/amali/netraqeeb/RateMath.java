package com.amali.netraqeeb;

import java.util.Locale;

/** Pure, testable rate and byte helpers. */
public final class RateMath {
    private RateMath() {}

    public static long positiveDelta(long newer, long older) {
        return Math.max(0L, newer - older);
    }

    public static double bytesPerSecond(long deltaBytes, long deltaMillis) {
        return deltaMillis <= 0 ? 0d : positiveDelta(deltaBytes, 0) * 1000d / deltaMillis;
    }

    public static String formatBytes(double bytes) {
        if (bytes < 0 || Double.isNaN(bytes) || Double.isInfinite(bytes)) bytes = 0;
        String[] units = {"بايت", "ك.ب", "م.ب", "ج.ب", "ت.ب"};
        int i = 0;
        while (bytes >= 1024 && i < units.length - 1) { bytes /= 1024; i++; }
        if (i == 0) return String.format(Locale.US, "%.0f %s", bytes, units[i]);
        return String.format(Locale.US, "%.1f %s", bytes, units[i]);
    }

    public static String rate(double bytesPerSecond) {
        return formatBytes(bytesPerSecond) + "/ث";
    }
}
