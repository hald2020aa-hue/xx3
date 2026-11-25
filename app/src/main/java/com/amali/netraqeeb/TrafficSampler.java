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
        sample.dayStartMs = from;
        try {
            read(sample, ConnectivityManager.TYPE_WIFI, from, sample.epochMs);
            sample.wifiSuccess = true;
        } catch (SecurityException e) {
            sample.warning += "تعذّر قراءة الواي فاي: تحقق من إذن الاستخدام. ";
        } catch (RemoteException | RuntimeException e) {
            sample.warning += "تعذّر قراءة الواي فاي. ";
        }
        try {
            read(sample, ConnectivityManager.TYPE_MOBILE, from, sample.epochMs);
            sample.mobileSuccess = true;
        } catch (SecurityException e) {
            sample.warning += "تعذّر قراءة بيانات الهاتف: تحقق من إذن الاستخدام. ";
        } catch (RemoteException | RuntimeException e) {
            sample.warning += "تعذّر قراءة بيانات الهاتف على هذا الجهاز. ";
        }
        return sample;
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
