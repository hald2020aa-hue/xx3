package com.amali.netraqeeb;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.HashMap;
import java.util.Map;

/**
 * Entirely offline rolling traffic history. Only the background monitoring service
 * writes intervals. No false history is synthesized for time before monitoring.
 * NetworkStats is batched by Android, so short windows are estimates, not packet logs.
 */
public final class HistoryStore extends SQLiteOpenHelper {
    private static final String DB_NAME = "network_window_history.db";
    private static final int VERSION = 1;
    private static final long MAX_RECORDING_MS = 26L * 60 * 60 * 1000;
    private static final long MAX_GAP_MS = 100_000L;

    public HistoryStore(Context context) {
        super(context, DB_NAME, null, VERSION);
        // Allow simultaneous background writes and foreground reading without blocking the UI.
        setWriteAheadLoggingEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE intervals (_id INTEGER PRIMARY KEY AUTOINCREMENT, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, wifi_ok INTEGER NOT NULL, mobile_ok INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX idx_intervals_end ON intervals(end_ms)");
        db.execSQL("CREATE TABLE deltas (interval_id INTEGER NOT NULL, uid INTEGER NOT NULL, wifi_rx INTEGER NOT NULL, wifi_tx INTEGER NOT NULL, mobile_rx INTEGER NOT NULL, mobile_tx INTEGER NOT NULL, PRIMARY KEY(interval_id,uid))");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("History schema upgrade required: " + oldVersion);
    }

    /** Capture a bounded, valid interval; skips day resets and device idle gaps. */
    public void record(TrafficSampler.Sample previous, TrafficSampler.Sample current) {
        if (previous == null || current == null || current.epochMs <= previous.epochMs ||
                current.elapsedMs <= previous.elapsedMs ||
                current.elapsedMs - previous.elapsedMs > MAX_GAP_MS ||
                current.epochMs - previous.epochMs > MAX_GAP_MS ||
                current.dayStartMs != previous.dayStartMs) return;
        boolean wifi = previous.wifiSuccess && current.wifiSuccess;
        boolean mobile = previous.mobileSuccess && current.mobileSuccess;
        if (!wifi && !mobile) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues interval = new ContentValues();
            interval.put("start_ms", previous.epochMs);
            interval.put("end_ms", current.epochMs);
            interval.put("wifi_ok", wifi ? 1 : 0);
            interval.put("mobile_ok", mobile ? 1 : 0);
            long id = db.insertOrThrow("intervals", null, interval);
            for (Map.Entry<Integer, TrafficSampler.ByteCount> entry : current.perUid.entrySet()) {
                int uid = entry.getKey();
                TrafficSampler.ByteCount old = previous.perUid.get(uid);
                TrafficSampler.ByteCount now = entry.getValue();
                if (old == null) continue; // don't invent a baseline for new UIDs
                long wr = wifi ? WindowMath.positiveDelta(now.wifiRx, old.wifiRx) : 0;
                long wt = wifi ? WindowMath.positiveDelta(now.wifiTx, old.wifiTx) : 0;
                long mr = mobile ? WindowMath.positiveDelta(now.mobileRx, old.mobileRx) : 0;
                long mt = mobile ? WindowMath.positiveDelta(now.mobileTx, old.mobileTx) : 0;
                if (wr == 0 && wt == 0 && mr == 0 && mt == 0) continue;
                ContentValues delta = new ContentValues();
                delta.put("interval_id", id);
                delta.put("uid", uid);
                delta.put("wifi_rx", wr);
                delta.put("wifi_tx", wt);
                delta.put("mobile_rx", mr);
                delta.put("mobile_tx", mt);
                db.insertOrThrow("deltas", null, delta);
            }
            long cutoff = current.epochMs - MAX_RECORDING_MS;
            db.delete("deltas", "interval_id IN (SELECT _id FROM intervals WHERE end_ms < ?)", new String[]{Long.toString(cutoff)});
            db.delete("intervals", "end_ms < ?", new String[]{Long.toString(cutoff)});
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    public static final class Bytes {
        public double down, up;
        public long rx() { return Math.max(0L, Math.round(down)); }
        public long tx() { return Math.max(0L, Math.round(up)); }
    }

    public static final class Result {
        public final Map<Integer, Bytes> perUid = new HashMap<>();
        public long windowMs, coveredMs, newestEndMs;
        public boolean partialNetwork;
        public String warning = "";
    }

    /** selectedNetwork: 0=all, 1=Wi-Fi, 2=mobile. Run off UI thread. */
    public Result query(int minutes, int selectedNetwork, long nowMs) {
        if (minutes <= 0 || minutes > 60) throw new IllegalArgumentException("Unsupported window");
        Result result = new Result();
        result.windowMs = minutes * 60_000L;
        long fromMs = nowMs - result.windowMs;
        String sql = "SELECT i._id,i.start_ms,i.end_ms,i.wifi_ok,i.mobile_ok,d.uid,d.wifi_rx,d.wifi_tx,d.mobile_rx,d.mobile_tx " +
                "FROM intervals i LEFT JOIN deltas d ON i._id=d.interval_id " +
                "WHERE i.end_ms > ? AND i.start_ms < ? ORDER BY i._id ASC";
        int prevId = -1;
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[]{Long.toString(fromMs), Long.toString(nowMs)})) {
            while (c.moveToNext()) {
                int id = c.getInt(0);
                long start = c.getLong(1), end = c.getLong(2);
                boolean wifi = c.getInt(3) != 0, mobile = c.getInt(4) != 0;
                boolean allowed = selectedNetwork == 1 ? wifi : selectedNetwork == 2 ? mobile : wifi || mobile;
                if (!allowed) continue;
                long covered = WindowMath.overlap(start, end, fromMs, nowMs);
                if (id != prevId) {
                    result.coveredMs += covered;
                    result.newestEndMs = Math.max(result.newestEndMs, end);
                    if (selectedNetwork == 0 && (!wifi || !mobile)) result.partialNetwork = true;
                    prevId = id;
                }
                if (c.isNull(5)) continue;
                int uid = c.getInt(5);
                Bytes bytes = result.perUid.get(uid);
                if (bytes == null) { bytes = new Bytes(); result.perUid.put(uid,bytes); }
                long rx = (selectedNetwork == 1 ? c.getLong(6) : selectedNetwork == 2 ? c.getLong(8) : c.getLong(6) + c.getLong(8));
                long tx = (selectedNetwork == 1 ? c.getLong(7) : selectedNetwork == 2 ? c.getLong(9) : c.getLong(7) + c.getLong(9));
                bytes.down += WindowMath.fractionalBytes(rx, start, end, fromMs, nowMs);
                bytes.up += WindowMath.fractionalBytes(tx, start, end, fromMs, nowMs);
            }
        }
        result.coveredMs = Math.min(result.windowMs, result.coveredMs);
        return result;
    }
}
