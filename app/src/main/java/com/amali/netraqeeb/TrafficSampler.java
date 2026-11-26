package com.amali.netraqeeb;

import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.content.Context;
import android.net.ConnectivityManager;
import android.os.SystemClock;
import android.os.RemoteException;

import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;

/**
 * Polls Android's authoritative per-UID accounting. Android batches/flushed these
 * counters at platform-defined intervals: this is NOT a packet sniffer or a promise
 * of second-by-second accounting. Always run outside the UI thread.
 */
public final class TrafficSampler {
    private final NetworkStatsManager manager;

    public TrafficSampler(Context context) {
        manager = (NetworkStatsManager) context.getSystemService(Context.NETWORK_STATS_SERVICE);
    }

    public static final class ByteCount {
        public long wifiRx, wifiTx, mobileRx, mobileTx;

        public long rx(int network) {
            return (network == 1 ? wifiRx : network == 2 ? mobileRx : wifiRx + mobileRx);
        }

        public long tx(int network) {
            return (network == 1 ? wifiTx : network == 2 ? mobileTx : wifiTx + mobileTx);
        }
    }

    public static final class Sample {
        public final Map<Integer, ByteCount> perUid = new HashMap<>();
        public long elapsedMs;
        public long epochMs;
        public long dayStartMs;
        public String warning = "";
        public boolean wifiSuccess, mobileSuccess;
    }

    public Sample sample() {
        Sample sample = new Sample();
        sample.epochMs = System.currentTimeMillis();
        sample.elapsedMs = SystemClock.elapsedRealtime();
        Calendar day = Calendar.getInstance();
        day.setTimeInMillis(sample.epochMs);
        day.set(Calendar.HOUR_OF_DAY, 0);
        day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0);
        day.set(Calendar.MILLISECOND, 0);
        long from = day.getTimeInMillis();
        return collect(sample, from, sample.epochMs);
    }

    /** Cumulative network data over any calendar range (day/week/month).
     * Android batches these figures and may account them after a delay.
     */
    public Sample sampleRange(long startMs, long endMs) {
        Sample sample = new Sample();
        sample.epochMs = endMs;
        sample.elapsedMs = SystemClock.elapsedRealtime();
        return collect(sample, Math.min(startMs, endMs), endMs);
    }

    private Sample collect(Sample sample, long from, long to) {
        sample.dayStartMs = from;
        try {
            read(sample, ConnectivityManager.TYPE_WIFI, from, to);
            sample.wifiSuccess = true;
        } catch (SecurityException e) {
            sample.warning += "تعذّر قراءة الواي فاي: تحقق من إذن الاستخدام. ";
        } catch (RemoteException | RuntimeException e) {
            sample.warning += "تعذّر قراءة الواي فاي. ";
        }
        try {
            read(sample, ConnectivityManager.TYPE_MOBILE, from, to);
            sample.mobileSuccess = true;
        } catch (SecurityException e) {
            sample.warning += "تعذّر قراءة بيانات الهاتف: تحقق من إذن الاستخدام. ";
        } catch (RemoteException | RuntimeException e) {
            sample.warning += "تعذّر قراءة بيانات الهاتف على هذا الجهاز. ";
        }
        return sample;
    }

    /** Retain last valid network counters if one Android network query fails transiently.
     * Prevents every app briefly dropping to zero when just one network read fails.
     */
    public static Sample preserveFailedNetworks(Sample fresh, Sample older) {
        if (fresh == null || older == null || fresh.dayStartMs != older.dayStartMs) return fresh;
        if (fresh.wifiSuccess && fresh.mobileSuccess) return fresh;
        for (Map.Entry<Integer, ByteCount> entry : older.perUid.entrySet()) {
            ByteCount old = entry.getValue();
            ByteCount now = fresh.perUid.get(entry.getKey());
            if (now == null) {
                now = new ByteCount();
                fresh.perUid.put(entry.getKey(),now);
            }
            if (!fresh.wifiSuccess && older.wifiSuccess) {
                now.wifiRx = old.wifiRx;
                now.wifiTx = old.wifiTx;
            }
            if (!fresh.mobileSuccess && older.mobileSuccess) {
                now.mobileRx = old.mobileRx;
                now.mobileTx = old.mobileTx;
            }
        }
        return fresh;
    }

    private void read(Sample sample, int type, long start, long end) throws RemoteException {
        NetworkStats stats = null;
        try {
            stats = manager.querySummary(type, null, start, end);
            if (stats == null) throw new IllegalStateException("null network statistics");
            NetworkStats.Bucket bucket = new NetworkStats.Bucket();
            while (stats.hasNextBucket()) {
                if (!stats.getNextBucket(bucket)) break;
                int uid = bucket.getUid();
                if (uid < 0) continue; // UID_REMOVED, tethering and similar virtual UIDs
                ByteCount count = sample.perUid.get(uid);
                if (count == null) {
                    count = new ByteCount();
                    sample.perUid.put(uid, count);
                }
                if (type == ConnectivityManager.TYPE_WIFI) {
                    count.wifiRx += Math.max(0L, bucket.getRxBytes());
                    count.wifiTx += Math.max(0L, bucket.getTxBytes());
                } else {
                    count.mobileRx += Math.max(0L, bucket.getRxBytes());
                    count.mobileTx += Math.max(0L, bucket.getTxBytes());
                }
            }
        } finally {
            if (stats != null) stats.close();
        }
    }
}
