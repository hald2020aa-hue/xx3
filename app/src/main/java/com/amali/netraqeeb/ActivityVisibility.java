package com.amali.netraqeeb;

import java.util.HashMap;
import java.util.Map;

/** Holds recently active app UIDs across intermittent zero-rate platform samples. */
public final class ActivityVisibility {
    private final Map<Integer,Long> lastActivity = new HashMap<>();
    private final long retentionMs;

    public ActivityVisibility(long retentionMs) {
        if (retentionMs < 0) throw new IllegalArgumentException("retentionMs");
        this.retentionMs = retentionMs;
    }

    public boolean shouldShow(int uid, long elapsedMs, boolean hasNewTraffic) {
        if (hasNewTraffic) lastActivity.put(uid, elapsedMs);
        Long seen = lastActivity.get(uid);
        if (seen == null) return false;
        if (elapsedMs < seen) {
            lastActivity.remove(uid); // device reboot / invalid timestamp
            return false;
        }
        if (elapsedMs - seen > retentionMs) {
            lastActivity.remove(uid);
            return false;
        }
        return true;
    }

    public void clear() { lastActivity.clear(); }
}
