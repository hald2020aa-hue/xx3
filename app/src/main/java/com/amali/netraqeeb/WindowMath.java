package com.amali.netraqeeb;

/** Testable interval arithmetic for locally recorded traffic. */
public final class WindowMath {
    private WindowMath() {}

    public static long overlap(long start, long end, long from, long to) {
        if (end <= start || to <= from) return 0L;
        return Math.max(0L, Math.min(end, to) - Math.max(start, from));
    }

    /** Traffic within a sampling interval is distributed evenly as an estimate. */
    public static double fractionalBytes(long bytes, long start, long end, long from, long to) {
        if (bytes <= 0L || end <= start) return 0d;
        return bytes * (double) overlap(start, end, from, to) / (double) (end - start);
    }

    public static long positiveDelta(long after, long before) {
        return (after <= before) ? 0L : after - before;
    }
}
