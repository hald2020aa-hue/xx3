package com.amali.netraqeeb;

import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Process;

/** User-started, notification-visible background recorder. Never uploads data. */
public final class MonitorService extends Service {
    public static final String ACTION_START = "com.amali.netraqeeb.START_MONITOR";
    public static final String ACTION_STOP = "com.amali.netraqeeb.STOP_MONITOR";
    private static final String CHANNEL = "netraqeeb_recording";
    private static final int NOTIFICATION_ID = 101;
    private static final long SAMPLE_MS = 5_000L;
    private static final String PREFERENCES = "local_monitor_prefs";
    private static final String ENABLED = "user_enabled";
    private volatile boolean active;
    private static volatile boolean live;
    private HandlerThread thread;
    private Handler handler;
    private TrafficSampler sampler;
    private HistoryStore store;
    private TrafficSampler.Sample previous;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!active) return;
            if (!hasUsageAccess()) { stopSelf(); return; }
            try {
                TrafficSampler.Sample current = sampler.sample();
                store.record(previous, current);
                previous = current;
            } catch (RuntimeException ignored) {
                previous = null; // skip an invalid interval; never fabricate usage
            }
            if (active && handler != null) handler.postDelayed(this, SAMPLE_MS);
        }
    };

    public static boolean isActive(Context context) {
        // Static process state avoids a false "running" UI if Android killed the service.
        return live;
    }

    @Override public void onCreate() {
        super.onCreate();
        sampler = new TrafficSampler(this);
        store = new HistoryStore(this);
        thread = new HandlerThread("NetRaqibRecorder", Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit().putBoolean(ENABLED,false).apply();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_START.equals(intent.getAction())) {
            // Restore only monitoring that the user deliberately started.
            getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit().putBoolean(ENABLED,true).apply();
        }
        if (!getSharedPreferences(PREFERENCES, MODE_PRIVATE).getBoolean(ENABLED,false) || !hasUsageAccess()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!active) {
            try {
                startForeground(NOTIFICATION_ID,notification());
                active = true;
                live = true;
                handler.post(tick);
            } catch (RuntimeException e) { stopSelf(); return START_NOT_STICKY; }
        }
        return START_STICKY; // Android may restart after a system kill; never after force-stop.
    }

    private Notification notification() {
        NotificationManager nm = (NotificationManager)getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"تسجيل استهلاك الإنترنت",NotificationManager.IMPORTANCE_LOW));
        Intent open = new Intent(this,MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this,MonitorService.class).setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this,1,stop,PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("رقيب النت: تسجيل الفترات مفعل")
                .setContentText("يسجّل بيانات كل 5 ثوانٍ تقريبًا؛ حسب قيود أندرويد")
                .setContentIntent(openPending)
                .addAction(new Notification.Action.Builder(null,"إيقاف التسجيل",stopPending).build())
                .setOngoing(true).setOnlyAlertOnce(true).build();
    }

    private boolean hasUsageAccess() {
        AppOpsManager ops=(AppOpsManager)getSystemService(Context.APP_OPS_SERVICE);
        return ops != null && ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,Process.myUid(),getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    @Override public void onDestroy() {
        active = false;
        live = false;
        if (handler != null) handler.removeCallbacksAndMessages(null);
        if (thread != null) thread.quitSafely();
        if (store != null) store.close();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
