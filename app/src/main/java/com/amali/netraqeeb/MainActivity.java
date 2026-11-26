package com.amali.netraqeeb;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native neon dashboard matching the supplied two visual references.
 * Source of truth remains Android NetworkStats; no demo app names or fake data.
 * Java UI has no native ABI dependencies: both variants share this implementation.
 */
public class MainActivity extends Activity {
    private static final long INTERVAL_MS = BuildConfig.POLL_INTERVAL_MS;
    private static final long GAP_RESETS_RATE_MS = 60_000L;
    private static final long UI_REFRESH_MS = 1_000L;
    private static final long HISTORY_REFRESH_MS = 120_000L;
    private static final long ACTIVE_ROW_GRACE_MS = 600_000L;
    private static final int MAX_VISIBLE_APPS = 350;
    private final Runnable pollAction = this::poll;
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if (!running) return;
            refreshHeartbeat();
            handler.postDelayed(this, UI_REFRESH_MS);
        }
    };
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Integer, AppLabel> labels = new HashMap<>();
    private TrafficSampler sampler;
    private TrafficSampler.Sample latest, before, weekUsage, monthUsage;
    private long lastCalendarQueryMs;
    private final Map<Integer, AppCard> cardCache = new LinkedHashMap<>();
    private final ActivityVisibility activeTracker = new ActivityVisibility(ACTIVE_ROW_GRACE_MS);
    private TextView lastReadText;
    private long lastMeasuredAt;
    private final Map<Integer, Row> lastRows = new HashMap<>();
    private TextView emptyStateText;
    private boolean running, busy, activeOnly = true;
    private int selectedNetwork = 0;
    private LinearLayout screen, listBox, permissionBox;
    private TextView totalDown, totalUp, stateText, hintText;
    private TextView allNetwork, wifiNetwork, mobileNetwork, activeFilter, dayFilter;
    private TextView downCaption, upCaption, periodHelp, recordButton;
    private final Map<Integer, TextView> windowButtons = new HashMap<>();
    private HistoryStore historyStore;
    private HistoryStore.Result periodResult;
    private int selectedWindowMinutes = 0; // 0 = today via Android, otherwise rolling 3..60 min
    private static final int NOTIFICATION_REQUEST = 700;
    // -1 = this calendar week; -2 = this calendar month.
    private static final int[] WINDOWS = {3,5,10,15,30,60,0,-1,-2};

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(NeonSkin.BACKGROUND);
        getWindow().setNavigationBarColor(NeonSkin.BACKGROUND);
        sampler = new TrafficSampler(this);
        historyStore = new HistoryStore(this);
        buildUi();
    }

    @Override protected void onResume() {
        super.onResume();
        running = true;
        updatePermissionCard();
        updateRecordingButton();
        if (latest != null && android.os.SystemClock.elapsedRealtime()-latest.elapsedMs > GAP_RESETS_RATE_MS) before = null;
        handler.removeCallbacks(heartbeat);
        handler.post(heartbeat);
        schedule(0);
    }

    @Override protected void onPause() {
        running = false;
        handler.removeCallbacks(pollAction);
        handler.removeCallbacks(heartbeat);
        super.onPause();
    }

    @Override protected void onDestroy() {
        running = false;
        handler.removeCallbacks(pollAction);
        handler.removeCallbacks(heartbeat);
        worker.shutdown();
        if (historyStore != null) historyStore.close();
        super.onDestroy();
    }

    private boolean hasUsageAccess() {
        AppOpsManager ops = (AppOpsManager)getSystemService(Context.APP_OPS_SERVICE);
        if (ops == null) return false;
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    private void schedule(long delay) {
        // Never cancel the one-second UI heartbeat when scheduling an expensive sample.
        handler.removeCallbacks(pollAction);
        if (running && hasUsageAccess()) handler.postDelayed(pollAction, delay);
    }

    private void refreshHeartbeat() {
        if (lastReadText == null) return;
        if (latest == null || lastMeasuredAt <= 0) {
            lastReadText.setText("السرعة لكل تطبيق: بانتظار أول قراءة من أندرويد");
            return;
        }
        long age = Math.max(0L, (android.os.SystemClock.elapsedRealtime() - lastMeasuredAt) / 1000L);
        lastReadText.setText("تحديث الشاشة كل ثانية • آخر قراءة متاحة منذ " + age + " ث • السرعة تقديرية");
        // If the sampler stalls, do not keep displaying a stale speed as current.
        if (age * 1000L > Math.max(15_000L, INTERVAL_MS * 3L)) {
            for (AppCard card : cardCache.values()) {
                card.speed.setText("↓ — (قراءة متأخرة)");
                card.uploadSpeed.setText("↑ — (قراءة متأخرة)");
            }
        }
    }

    private void poll() {
        if (!running || busy || !hasUsageAccess()) return;
        busy = true;
        worker.execute(() -> {
            TrafficSampler.Sample result;
            try { result = sampler.sample(); }
            catch (Exception e) {
                result = new TrafficSampler.Sample();
                result.warning = "تعذّرت قراءة بيانات الشبكة: " + e.getClass().getSimpleName();
            }
            final TrafficSampler.Sample safe = result;
            final boolean calendarRefresh = lastCalendarQueryMs == 0 ||
                    System.currentTimeMillis() - lastCalendarQueryMs >= HISTORY_REFRESH_MS ||
                    (latest != null && latest.dayStartMs != safe.dayStartMs);
            TrafficSampler.Sample week = null, month = null;
            if (calendarRefresh && (safe.wifiSuccess || safe.mobileSuccess)) {
                long time = safe.epochMs;
                week = sampler.sampleRange(PeriodBounds.weekStart(time),time);
                month = sampler.sampleRange(PeriodBounds.monthStart(time),time);
            }
            final TrafficSampler.Sample safeWeek = week;
            final TrafficSampler.Sample safeMonth = month;
            final int queryWindow = selectedWindowMinutes;
            final int queryNetwork = selectedNetwork;
            final boolean queryPeriod = !activeOnly && queryWindow > 0;
            HistoryStore.Result history = null;
            if (queryPeriod) {
                try { history = historyStore.query(queryWindow, queryNetwork, System.currentTimeMillis()); }
                catch (RuntimeException e) { history = new HistoryStore.Result(); history.warning = "تعذّرت قراءة سجل الفترات."; }
            }
            final HistoryStore.Result safeHistory = history;
            runOnUiThread(() -> {
                busy = false;
                if (!running || isFinishing() || isDestroyed()) return;
                if (safe.wifiSuccess || safe.mobileSuccess) {
                    TrafficSampler.preserveFailedNetworks(safe, latest);
                    if (latest != null && safe.epochMs >= latest.epochMs) before = latest;
                    latest = safe;
                    lastMeasuredAt = android.os.SystemClock.elapsedRealtime();
                } else if (stateText != null) {
                    // Keep last valid cards on screen instead of replacing them with zeroes.
                    stateText.setText("تعذّرت قراءة جديدة؛ البيانات السابقة محفوظة حتى عودة الرصد");
                }
                if (safeWeek != null && (safeWeek.wifiSuccess || safeWeek.mobileSuccess))
                    weekUsage = TrafficSampler.preserveFailedNetworks(safeWeek, weekUsage);
                if (safeMonth != null && (safeMonth.wifiSuccess || safeMonth.mobileSuccess))
                    monthUsage = TrafficSampler.preserveFailedNetworks(safeMonth, monthUsage);
                if (safeWeek != null || safeMonth != null) lastCalendarQueryMs = System.currentTimeMillis();
                if (queryPeriod && selectedWindowMinutes == queryWindow && selectedNetwork == queryNetwork && !activeOnly)
                    periodResult = safeHistory;
                render();
                schedule(INTERVAL_MS);
            });
        });
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.addView(new NeonSkin.Backdrop(this),new FrameLayout.LayoutParams(-1,-1));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        screen = new LinearLayout(this);
        screen.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(dp(14),dp(18),dp(14),dp(30));
        scroll.addView(screen);
        setContentView(root);

        // Header with native shield graphic and title.
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.addView(text("رقيب النت",30,NeonSkin.WHITE,true),new LinearLayout.LayoutParams(0,-2,1f));
        titleRow.addView(icon("shield",NeonSkin.CYAN,47,47));
        screen.addView(titleRow);

        LinearLayout editionBar = new LinearLayout(this);
        editionBar.setGravity(Gravity.CENTER_VERTICAL);
        editionBar.setPadding(dp(12),dp(4),dp(10),dp(4));
        editionBar.setBackground(NeonSkin.label(this,NeonSkin.MINT,23));
        editionBar.addView(icon("chip",NeonSkin.CYAN,24,24));
        TextView edition = text(BuildConfig.EDITION_NAME,13,NeonSkin.MINT,true);
        edition.setGravity(Gravity.CENTER);
        editionBar.addView(edition);
        LinearLayout.LayoutParams editionLp = new LinearLayout.LayoutParams(-2,dp(34));
        editionLp.gravity = Gravity.RIGHT;
        editionLp.setMargins(0,dp(5),0,0);
        screen.addView(editionBar,editionLp);

        screen.addView(statusStrip("shield", "اعرف من يستهلك باقتك — بدون روت وبدون إرسال أي بيانات",NeonSkin.PURPLE),vertical(12,7));
        stateText = text("● رصد محلي • تحديث كل " + (INTERVAL_MS/1000) + " ثوانٍ",12,NeonSkin.MINT,true);
        stateText.setGravity(Gravity.CENTER);
        stateText.setPadding(dp(8),dp(9),dp(8),dp(9));
        stateText.setBackground(NeonSkin.label(this,NeonSkin.MINT,20));
        screen.addView(stateText,vertical(0,13));

        permissionBox = new LinearLayout(this);
        permissionBox.setOrientation(LinearLayout.VERTICAL);
        permissionBox.setPadding(dp(13),dp(13),dp(13),dp(13));
        permissionBox.setBackground(NeonSkin.panel(this,NeonSkin.PINK,18));
        screen.addView(permissionBox,vertical(0,12));

        LinearLayout totals = new LinearLayout(this);
        totals.setOrientation(LinearLayout.HORIZONTAL);
        screen.addView(totals,vertical(2,20));
        totalDown = metric(totals,"↓ التنزيل التقديري","cloud-down",NeonSkin.MINT);
        totalUp = metric(totals,"↑ الرفع التقديري","cloud-up",NeonSkin.PINK);

        screen.addView(section("نوع الاتصال","wifi",NeonSkin.CYAN),vertical(1,11));
        LinearLayout netFilters = new LinearLayout(this);
        netFilters.setOrientation(LinearLayout.HORIZONTAL);
        screen.addView(netFilters,vertical(0,18));
        allNetwork = filter(netFilters,"الكل",() -> setNetwork(0));
        wifiNetwork = filter(netFilters,"واي فاي",() -> setNetwork(1));
        mobileNetwork = filter(netFilters,"بيانات الهاتف",() -> setNetwork(2));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        screen.addView(row,vertical(0,12));
        row.addView(section("التطبيقات المستهلكة","grid",NeonSkin.PURPLE),new LinearLayout.LayoutParams(0,-2,1f));
        TextView refresh = text("⟳  تحديث",13,NeonSkin.MINT,true);
        refresh.setGravity(Gravity.CENTER);
        refresh.setPadding(dp(12),dp(7),dp(12),dp(7));
        refresh.setBackground(NeonSkin.label(this,NeonSkin.MINT,17));
        refresh.setOnClickListener(v -> { if (hasUsageAccess()) schedule(0); else openUsageAccess(); });
        refresh.setContentDescription("تحديث إحصاءات استهلاك الإنترنت");
        row.addView(refresh);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        screen.addView(tabs,vertical(0,9));
        activeFilter = filter(tabs,"النشاط الحالي",() -> setActive(true));
        dayFilter = filter(tabs,"استهلاك الفترة",() -> setActive(false));

        screen.addView(section("اختر فترة الاستهلاك", "calendar",NeonSkin.CYAN),vertical(6,7));
        HorizontalScrollView periodScroller = new HorizontalScrollView(this);
        periodScroller.setFillViewport(false);
        periodScroller.setHorizontalScrollBarEnabled(false);
        periodScroller.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout periodChoices = new LinearLayout(this);
        periodChoices.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        periodChoices.setOrientation(LinearLayout.HORIZONTAL);
        periodScroller.addView(periodChoices);
        for (int minutes : WINDOWS) {
            String title = minutes == 0 ? "اليوم" : minutes == -1 ? "الأسبوع" :
                    minutes == -2 ? "الشهر" : "آخر " + minutes + " د";
            TextView option = text(title,12,NeonSkin.WHITE,true);
            option.setGravity(Gravity.CENTER);
            option.setPadding(dp(12),dp(10),dp(12),dp(10));
            LinearLayout.LayoutParams optionLp = new LinearLayout.LayoutParams(-2,dp(42));
            optionLp.setMargins(dp(3),0,dp(3),0);
            periodChoices.addView(option,optionLp);
            windowButtons.put(minutes,option);
            option.setOnClickListener(v -> setWindow(minutes));
        }
        screen.addView(periodScroller,vertical(0,9));
        recordButton = text("بدء تسجيل الفترات في الخلفية",13,NeonSkin.MINT,true);
        recordButton.setGravity(Gravity.CENTER);
        recordButton.setPadding(dp(12),dp(12),dp(12),dp(12));
        recordButton.setBackground(NeonSkin.label(this,NeonSkin.CYAN,18));
        recordButton.setOnClickListener(v -> toggleRecording());
        screen.addView(recordButton,vertical(0,5));
        periodHelp = text("الفترات القصيرة تتطلب تسجيل الخلفية؛ اليوم والأسبوع والشهر من إحصاءات أندرويد.",11,NeonSkin.MUTED,false);
        screen.addView(periodHelp,vertical(0,7));

        hintText = text("التقاط القراءة الأولى. انتظر القراءة الثانية لحساب السرعات.",11,NeonSkin.MUTED,false);
        screen.addView(hintText,vertical(1,5));
        lastReadText = text("واجهة متجددة كل ثانية • عدادات التطبيقات حسب بيانات أندرويد",11,NeonSkin.MINT,true);
        screen.addView(lastReadText,vertical(1,13));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        screen.addView(listBox);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(11),dp(12),dp(11),dp(12));
        footer.setBackground(NeonSkin.panel(this,NeonSkin.PURPLE,18));
        footer.setElevation(dp(3));
        footer.addView(icon("info",NeonSkin.PURPLE,28,28));
        TextView note = text("مهم: تتحدث الشاشة كل ثانية، لكن أندرويد قد يؤخر عدادات كل تطبيق. اليوم والأسبوع والشهر تشمل التنزيل والرفع. تسجيل الخلفية يعمل بإشعار ظاهر وقد يستهلك بطارية. «إيقاف / تقييد» يفتح إعدادات النظام ولا يحظر التطبيق مباشرة.",11,NeonSkin.WHITE,false);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(0,-2,1f);
        noteLp.setMargins(dp(9),0,0,0);
        footer.addView(note,noteLp);
        screen.addView(footer,vertical(19,3));
        paintFilters();
        updatePermissionCard();
        listBox.addView(emptyPanel("التقاط القراءة الأولى. انتظر قراءة بيانات الشبكة."));
    }

    private LinearLayout statusStrip(String symbol, String content, int accent) {
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPadding(dp(9),dp(6),dp(9),dp(6));
        strip.setBackground(NeonSkin.label(this,accent,18));
        strip.addView(icon(symbol,NeonSkin.CYAN,21,21));
        TextView text = text(content,12,NeonSkin.WHITE,false);
        text.setGravity(Gravity.CENTER);
        strip.addView(text,new LinearLayout.LayoutParams(0,-2,1f));
        return strip;
    }

    private LinearLayout section(String caption,String glyph,int accent) {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.addView(icon(glyph,accent,26,26));
        TextView label = text(caption,17,NeonSkin.WHITE,true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2,-2);
        lp.setMargins(dp(4),0,0,0);
        line.addView(label,lp);
        return line;
    }

    private TextView metric(LinearLayout parent,String caption,String glyph,int accent) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(10),dp(13),dp(10),dp(11));
        panel.setBackground(NeonSkin.panel(this,accent,21));
        panel.setElevation(dp(5));
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(0,dp(132),1f);
        boxLp.setMargins(dp(3),0,dp(3),0);
        parent.addView(panel,boxLp);
        TextView label = text(caption,12,NeonSkin.WHITE,true);
        if ("cloud-down".equals(glyph)) downCaption = label;
        else upCaption = label;
        label.setGravity(Gravity.CENTER);
        panel.addView(label,new LinearLayout.LayoutParams(-1,dp(30)));
        LinearLayout content = new LinearLayout(this);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setOrientation(LinearLayout.HORIZONTAL);
        panel.addView(content,new LinearLayout.LayoutParams(-1,0,1f));
        TextView number = text("انتظر…",20,accent,true);
        number.setGravity(Gravity.CENTER);
        number.setMaxLines(1);
        number.setAutoSizeTextTypeUniformWithConfiguration(13,22,1,TypedValue.COMPLEX_UNIT_SP);
        number.setPadding(dp(3),dp(8),dp(3),dp(8));
        number.setBackground(NeonSkin.label(this,accent,18));
        LinearLayout.LayoutParams numberLp = new LinearLayout.LayoutParams(0,-2,1f);
        numberLp.setMargins(dp(2),0,0,0);
        content.addView(number,numberLp);
        content.addView(icon(glyph,accent,47,47));
        return number;
    }

    private TextView filter(LinearLayout parent,String caption,Runnable press) {
        TextView t = text(caption,13,NeonSkin.MUTED,true);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(1);
        t.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,dp(47),1f);
        lp.setMargins(dp(3),0,dp(3),0);
        parent.addView(t,lp);
        t.setOnClickListener(v -> press.run());
        return t;
    }

    private void setNetwork(int value) {
        selectedNetwork = value;
        periodResult = null;
        paintFilters();
        if (!activeOnly && selectedWindowMinutes > 0) reloadHistory();
        clearCardsForFilter();
        render();
    }
    private void setActive(boolean value) {
        activeOnly = value;
        paintFilters();
        if (!activeOnly && selectedWindowMinutes > 0) reloadHistory();
        clearCardsForFilter();
        render();
    }
    private void setWindow(int minutes) {
        selectedWindowMinutes = minutes;
        activeOnly = false;
        periodResult = null;
        paintFilters();
        if (minutes > 0) reloadHistory();
        if (minutes == -1 && weekUsage == null || minutes == -2 && monthUsage == null) schedule(0);
        clearCardsForFilter();
        render();
    }

    private void clearCardsForFilter() {
        // Filtering is an explicit user action; live updates never discard/recreate cards.
        if (listBox != null) listBox.removeAllViews();
        cardCache.clear();
        lastRows.clear();
        activeTracker.clear();
        emptyStateText = null;
    }

    private void reloadHistory() {
        final int minutes = selectedWindowMinutes, network = selectedNetwork;
        if (minutes <= 0) return;
        worker.execute(() -> {
            HistoryStore.Result result;
            try { result = historyStore.query(minutes, network, System.currentTimeMillis()); }
            catch (RuntimeException ex) {
                result = new HistoryStore.Result();
                result.warning = "تعذّرت قراءة السجل؛ أعد فتح التطبيق.";
            }
            final HistoryStore.Result history = result;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed() && minutes == selectedWindowMinutes && network == selectedNetwork) {
                    periodResult = history;
                    render();
                }
            });
        });
    }

    private void toggleRecording() {
        if (MonitorService.isActive(this)) {
            startService(new Intent(this,MonitorService.class).setAction(MonitorService.ACTION_STOP));
            handler.postDelayed(this::updateRecordingButton,500);
            return;
        }
        if (!hasUsageAccess()) { openUsageAccess(); return; }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFICATION_REQUEST);
        } else startRecording();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);
        if (requestCode == NOTIFICATION_REQUEST) startRecording(); // notification denial must not prevent FGS
    }

    private void startRecording() {
        if (!hasUsageAccess()) return;
        try {
            startForegroundService(new Intent(this,MonitorService.class).setAction(MonitorService.ACTION_START));
            handler.postDelayed(this::updateRecordingButton,800);
        } catch (RuntimeException e) {
            new AlertDialog.Builder(this).setTitle("تعذّر تشغيل الرصد")
                    .setMessage("أندرويد منع بدء خدمة مراقبة الخلفية على هذا الجهاز. " + e.getClass().getSimpleName())
                    .setPositiveButton("موافق",null).show();
        }
    }

    private void updateRecordingButton() {
        if (recordButton == null) return;
        boolean active = MonitorService.isActive(this);
        recordButton.setText(active ? "● تسجيل الفترات يعمل — إيقاف الرصد" : "◯ بدء تسجيل الفترات في الخلفية");
        recordButton.setTextColor(active ? NeonSkin.MINT : NeonSkin.PINK);
        recordButton.setBackground(NeonSkin.label(this,active ? NeonSkin.MINT : NeonSkin.PINK,18));
    }

    private void paintFilters() {
        paint(allNetwork,selectedNetwork==0);
        paint(wifiNetwork,selectedNetwork==1);
        paint(mobileNetwork,selectedNetwork==2);
        paint(activeFilter,activeOnly);
        paint(dayFilter,!activeOnly);
        for (Map.Entry<Integer,TextView> e : windowButtons.entrySet())
            paint(e.getValue(), !activeOnly && selectedWindowMinutes == e.getKey());
    }

    private void paint(TextView button, boolean chosen) {
        if (button == null) return;
        button.setTextColor(chosen ? NeonSkin.BACKGROUND : NeonSkin.WHITE);
        button.setBackground(NeonSkin.pill(this,chosen,NeonSkin.CYAN,19));
        button.setElevation(dp(chosen ? 5 : 1));
        button.setSelected(chosen);
    }

    private void updatePermissionCard() {
        if (permissionBox == null) return;
        permissionBox.removeAllViews();
        if (hasUsageAccess()) { permissionBox.setVisibility(View.GONE); return; }
        permissionBox.setVisibility(View.VISIBLE);
        permissionBox.addView(text("السماح بالوصول إلى بيانات الاستخدام",15,NeonSkin.WHITE,true));
        permissionBox.addView(text("هذا الإذن مطلوب لقراءة استهلاك التطبيقات. اختر «رقيب النت» من إعدادات أندرويد ثم فعّل السماح.",12,NeonSkin.MUTED,false),vertical(7,10));
        TextView allow = text("فتح إعدادات الإذن",14,NeonSkin.BACKGROUND,true);
        allow.setGravity(Gravity.CENTER);
        allow.setBackground(NeonSkin.pill(this,true,NeonSkin.MINT,15));
        allow.setOnClickListener(v -> openUsageAccess());
        permissionBox.addView(allow,new LinearLayout.LayoutParams(-1,dp(45)));
        if (stateText!=null) stateText.setText("● الإذن غير مفعّل • الرصد متوقف");
    }

    private void openUsageAccess() {
        try { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }
        catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }

    private static final class Row {
        int uid;
        long rxToday, txToday, rxWeek, txWeek, rxMonth, txMonth, rxPeriod, txPeriod;
        double rxRate, txRate;
    }
    private static final class AppCard {
        LinearLayout root;
        TextView speed, period, upload, uploadSpeed, day, week, month;
    }
    private String periodName() {
        if (selectedWindowMinutes == 0) return "اليوم";
        if (selectedWindowMinutes == -1) return "الأسبوع";
        if (selectedWindowMinutes == -2) return "الشهر";
        return "آخر " + selectedWindowMinutes + " دقائق";
    }

    private void render() {
        updatePermissionCard();
        updateRecordingButton();
        if (listBox == null) return;
        if (downCaption != null) downCaption.setText(activeOnly ? "↓ التنزيل التقديري" : "↓ تنزيل " + periodName());
        if (upCaption != null) upCaption.setText(activeOnly ? "↑ الرفع التقديري" : "↑ رفع " + periodName());
        if (latest == null || !hasUsageAccess()) {
            totalDown.setText("انتظر…");totalUp.setText("انتظر…");
            if (cardCache.isEmpty()) {
                listBox.removeAllViews();
                listBox.addView(emptyPanel(hasUsageAccess() ? "التقاط القراءة الأولى. انتظر تحديث البيانات." : "فعّل الإذن لعرض استهلاك التطبيقات."));
            }
            return;
        }
        long elapsed = before == null ? 0 : latest.elapsedMs-before.elapsedMs;
        if (elapsed <= 0 || elapsed > GAP_RESETS_RATE_MS || (before != null && latest.dayStartMs != before.dayStartMs)) elapsed = 0;
        boolean window = !activeOnly && selectedWindowMinutes > 0;
        if (!activeOnly && (selectedWindowMinutes == -1 && weekUsage == null ||
                selectedWindowMinutes == -2 && monthUsage == null)) {
            totalDown.setText("انتظر…"); totalUp.setText("انتظر…");
            showEmpty("جارٍ قراءة استهلاك " + periodName() + " من إحصاءات أندرويد…");
            return;
        }
        if (window && periodResult == null) {
            totalDown.setText("انتظر…");totalUp.setText("انتظر…");
            periodHelp.setText("يجري حساب استهلاك " + periodName() + " من السجل المحلي…");
            if (cardCache.isEmpty()) {
                listBox.removeAllViews();
                listBox.addView(emptyPanel("جاري قراءة سجل الاستهلاك المحلي."));
            }
            return;
        }
        List<Row> rows = new ArrayList<>();
        Set<Integer> ids = new HashSet<>(latest.perUid.keySet());
        if (window) ids.addAll(periodResult.perUid.keySet());
        if (!activeOnly && selectedWindowMinutes == -1 && weekUsage != null) ids.addAll(weekUsage.perUid.keySet());
        if (!activeOnly && selectedWindowMinutes == -2 && monthUsage != null) ids.addAll(monthUsage.perUid.keySet());
        // Keep the active list stable across Android's intermittent zero-rate samples.
        if (activeOnly) ids.addAll(cardCache.keySet());
        long nowElapsed = android.os.SystemClock.elapsedRealtime();
        double overallDown = 0, overallUp = 0;
        for (int uid : ids) {
            TrafficSampler.ByteCount now = latest.perUid.get(uid);
            Row row = new Row();row.uid = uid;
            row.rxToday = now == null ? 0 : now.rx(selectedNetwork);
            row.txToday = now == null ? 0 : now.tx(selectedNetwork);
            if (now == null && lastRows.containsKey(uid)) {
                Row previousRow = lastRows.get(uid);
                row.rxToday = previousRow.rxToday;
                row.txToday = previousRow.txToday;
            }
            TrafficSampler.ByteCount old = before == null ? null : before.perUid.get(uid);
            if (elapsed > 0 && old != null && now != null) {
                row.rxRate = RateMath.bytesPerSecond(RateMath.positiveDelta(row.rxToday,old.rx(selectedNetwork)),elapsed);
                row.txRate = RateMath.bytesPerSecond(RateMath.positiveDelta(row.txToday,old.tx(selectedNetwork)),elapsed);
            }
            TrafficSampler.ByteCount weekly = weekUsage == null ? null : weekUsage.perUid.get(uid);
            TrafficSampler.ByteCount monthly = monthUsage == null ? null : monthUsage.perUid.get(uid);
            row.rxWeek = weekly == null ? (lastRows.containsKey(uid) ? lastRows.get(uid).rxWeek : 0) : weekly.rx(selectedNetwork);
            row.txWeek = weekly == null ? (lastRows.containsKey(uid) ? lastRows.get(uid).txWeek : 0) : weekly.tx(selectedNetwork);
            row.rxMonth = monthly == null ? (lastRows.containsKey(uid) ? lastRows.get(uid).rxMonth : 0) : monthly.rx(selectedNetwork);
            row.txMonth = monthly == null ? (lastRows.containsKey(uid) ? lastRows.get(uid).txMonth : 0) : monthly.tx(selectedNetwork);
            if (window) {
                HistoryStore.Bytes usage = periodResult.perUid.get(uid);
                row.rxPeriod = usage == null ? 0 : usage.rx();
                row.txPeriod = usage == null ? 0 : usage.tx();
            } else if (selectedWindowMinutes == -1 && !activeOnly) {
                row.rxPeriod = row.rxWeek; row.txPeriod = row.txWeek;
            } else if (selectedWindowMinutes == -2 && !activeOnly) {
                row.rxPeriod = row.rxMonth; row.txPeriod = row.txMonth;
            } else {
                row.rxPeriod = row.rxToday;
                row.txPeriod = row.txToday;
            }
            if (activeOnly) {
                overallDown += row.rxRate;overallUp += row.txRate;
            } else {
                overallDown += row.rxPeriod;overallUp += row.txPeriod;
            }
            if (activeOnly) {
                if (activeTracker.shouldShow(uid, nowElapsed, row.rxRate > 0 || row.txRate > 0)) rows.add(row);
            } else if (row.rxPeriod > 0 || row.txPeriod > 0) rows.add(row);
        }
        totalDown.setText(activeOnly ? (elapsed == 0 ? "انتظر…" : RateMath.rate(overallDown)) : RateMath.formatBytes(overallDown));
        totalUp.setText(activeOnly ? (elapsed == 0 ? "انتظر…" : RateMath.rate(overallUp)) : RateMath.formatBytes(overallUp));
        stateText.setText(latest.wifiSuccess || latest.mobileSuccess ?
                "● رصد محلي • تحديث كل " + (INTERVAL_MS/1000) + " ثوانٍ • عدد التطبيقات: " + rows.size() :
                "● تعذّر الحصول على بيانات الشبكة");
        if (!latest.warning.isEmpty()) stateText.setText(latest.warning);
        hintText.setText(elapsed == 0 ? "التقاط القراءة الأولى. انتظر القراءة الثانية لحساب السرعات." :
                "السرعة = فرق الاستهلاك خلال " + Math.round(elapsed/1000d) + " ثوانٍ. أندرويد قد يؤخر تحديث الأرقام.");
        if (window) {
            HistoryStore.Result result = periodResult;
            long covered = result.coveredMs / 1000L;
            long totalSec = selectedWindowMinutes * 60L;
            int pct = (int) (Math.min(covered,totalSec) * 100 / totalSec);
            String warning = result.partialNetwork ? " • بعض بيانات الشبكة غير متاحة" : "";
            periodHelp.setText("تغطية سجل " + periodName() + ": " + pct + "% (" + covered + " من " + totalSec + " ثانية)" + warning +
                    ". الأرقام تقديرية وقد يؤخرها أندرويد. " + result.warning);
        } else {
            periodHelp.setText(activeOnly ? "الأرقام تتجدد عند وصول بيانات أندرويد. التطبيقات الخاملة تبقى ظاهرة 10 دقائق لمنع الوميض." :
                    "إحصاءات " + periodName() + " مقدمة من أندرويد، وقد يتأخر تحديثها. الأسبوع يبدأ حسب تقويم هاتفك.");
        }
        rows.sort((a,b)->{
            if (!activeOnly) return Long.compare(b.rxPeriod + b.txPeriod,a.rxPeriod + a.txPeriod);
            int rate = Double.compare(b.rxRate + b.txRate,a.rxRate + a.txRate);
            return rate == 0 ? Long.compare(b.rxToday + b.txToday,a.rxToday + a.txToday) : rate;
        });
        // Patch the existing views, never remove and recreate app cards each poll.
        Set<Integer> shown = new HashSet<>();
        int visible = 0;
        for (Row row : rows) {
            if (visible >= MAX_VISIBLE_APPS) break;
            shown.add(row.uid);
            AppCard card = cardCache.get(row.uid);
            if (card == null) {
                card = createAppCard(row);
                cardCache.put(row.uid, card);
                if (cardCache.size() == 1) {
                    listBox.removeAllViews(); // remove empty-state only
                    emptyStateText = null;
                }
                listBox.addView(card.root, vertical(0,12));
            }
            updateAppCard(card,row);
            lastRows.put(row.uid,row);
            visible++;
        }
        List<Integer> stale = new ArrayList<>();
        for (Map.Entry<Integer, AppCard> entry : cardCache.entrySet()) {
            if (!shown.contains(entry.getKey())) {
                listBox.removeView(entry.getValue().root);
                stale.add(entry.getKey());
            }
        }
        for (int uid : stale) {
            cardCache.remove(uid);
            lastRows.remove(uid);
        }
        if (visible == 0 && cardCache.isEmpty()) {
            showEmpty(activeOnly ?
                "لا يوجد نشاط مرصود حاليًا. عند وصول قراءة سيظهر التطبيق ويظل ظاهرًا أثناء التوقف القصير." :
                (window && periodResult.coveredMs == 0 ?
                "لم يُسجّل استهلاك لهذه الفترة بعد. شغّل تسجيل الخلفية لتجميع البيانات." :
                "لا يوجد استهلاك مسجل في " + periodName() + " لهذا النوع من الاتصال."));
        }
    }

    private void showEmpty(String message) {
        if (emptyStateText != null && emptyStateText.getParent() != null) {
            emptyStateText.setText(message);
            return;
        }
        listBox.removeAllViews();
        listBox.addView(emptyPanel(message));
    }

    private LinearLayout emptyPanel(String message) {
        LinearLayout box=new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(16),dp(20),dp(16),dp(20));
        box.setBackground(NeonSkin.panel(this,NeonSkin.PURPLE,23));
        box.setElevation(dp(5));
        box.addView(icon("gauge",NeonSkin.PURPLE,62,62));
        TextView desc=text(message,15,NeonSkin.WHITE,true);
        emptyStateText = desc;
        desc.setGravity(Gravity.CENTER);
        box.addView(desc,vertical(13,0));
        box.setMinimumHeight(dp(170));
        return box;
    }

    /** Stable UID keyed views. A new system traffic sample changes TEXT only. */
    private AppCard createAppCard(Row row) {
        AppLabel app = findApp(row.uid);
        AppCard holder = new AppCard();
        LinearLayout card = new LinearLayout(this);
        holder.root = card;
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(11),dp(12),dp(11),dp(12));
        card.setBackground(NeonSkin.panel(this,NeonSkin.CYAN,21));
        card.setElevation(dp(4));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top);
        FrameLayout iconFrame = new FrameLayout(this);
        iconFrame.setBackground(NeonSkin.label(this,NeonSkin.CYAN,13));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(48),dp(48));
        iconLp.setMargins(0,0,dp(7),0);
        top.addView(iconFrame,iconLp);
        if (app.icon != null) {
            ImageView appIcon = new ImageView(this);
            appIcon.setImageDrawable(app.icon);
            iconFrame.addView(appIcon,new FrameLayout.LayoutParams(dp(36),dp(36),Gravity.CENTER));
        } else {
            iconFrame.addView(icon("chip",NeonSkin.CYAN,34,34),new FrameLayout.LayoutParams(dp(34),dp(34),Gravity.CENTER));
        }
        LinearLayout appInfo = new LinearLayout(this);
        appInfo.setOrientation(LinearLayout.VERTICAL);
        top.addView(appInfo,new LinearLayout.LayoutParams(0,-2,1f));
        TextView title = text(app.name,15,NeonSkin.WHITE,true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        appInfo.addView(title);
        TextView subtitle = text(app.subtitle,10,NeonSkin.MUTED,false);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        appInfo.addView(subtitle,vertical(2,0));
        holder.speed = badge("↓ انتظر…",NeonSkin.MINT);
        holder.speed.setMaxLines(1);
        holder.speed.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams speedLp = new LinearLayout.LayoutParams(dp(108),-2);
        speedLp.setMargins(dp(4),0,0,0);
        top.addView(holder.speed,speedLp);

        LinearLayout middle = new LinearLayout(this);
        middle.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(middle,vertical(9,3));
        holder.period = badge("",NeonSkin.MINT);
        holder.period.setMaxLines(1);
        holder.period.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,TypedValue.COMPLEX_UNIT_SP);
        middle.addView(holder.period,new LinearLayout.LayoutParams(0,-2,1f));
        holder.upload = badge("",NeonSkin.PINK);
        LinearLayout.LayoutParams upLp = new LinearLayout.LayoutParams(-2,-2);
        upLp.setMargins(dp(6),0,0,0);
        middle.addView(holder.upload,upLp);

        // Independent per-app calendar totals. Always visible, even in active-speed mode.
        LinearLayout calendarTotals = new LinearLayout(this);
        calendarTotals.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(calendarTotals,vertical(9,3));
        holder.day = calendarTotal(calendarTotals,NeonSkin.MINT);
        holder.week = calendarTotal(calendarTotals,NeonSkin.CYAN);
        holder.month = calendarTotal(calendarTotals,NeonSkin.PURPLE);

        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(footer,vertical(5,0));
        holder.uploadSpeed = badge("↑ انتظر…",NeonSkin.SOFT_BLUE);
        holder.uploadSpeed.setTextSize(10);
        footer.addView(holder.uploadSpeed,new LinearLayout.LayoutParams(0,-2,1f));
        if (!app.packages.isEmpty() && row.uid != Process.myUid()) {
            TextView stop=text("⊘  إيقاف / تقييد",12,NeonSkin.PINK,true);
            stop.setGravity(Gravity.CENTER);
            stop.setPadding(dp(10),dp(9),dp(10),dp(9));
            stop.setBackground(NeonSkin.label(this,NeonSkin.PINK,14));
            stop.setContentDescription("فتح إعدادات إيقاف أو تقييد " + app.name);
            stop.setOnClickListener(v -> openStopInfo(app));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);
            lp.setMargins(dp(7),0,0,0);
            footer.addView(stop,lp);
        }
        return holder;
    }

    private TextView calendarTotal(LinearLayout parent,int accent) {
        TextView total=badge("…",accent);
        total.setMinLines(2);
        total.setMaxLines(2);
        total.setTextSize(11);
        total.setAutoSizeTextTypeUniformWithConfiguration(9,11,1,TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(55),1f);
        lp.setMargins(dp(2),0,dp(2),0);
        parent.addView(total,lp);
        return total;
    }

    private void updateAppCard(AppCard card,Row row) {
        card.speed.setText("↓ " + RateMath.rate(row.rxRate));
        card.uploadSpeed.setText("سرعة الرفع: " + RateMath.rate(row.txRate));
        card.period.setText(periodName() + " ↓ " + RateMath.formatBytes(row.rxPeriod));
        card.upload.setText("↑ " + RateMath.formatBytes(row.txPeriod));
        card.day.setText("اليوم\n" + RateMath.formatBytes(row.rxToday + row.txToday));
        card.week.setText(weekUsage == null ? "الأسبوع\nغير متاح" :
                "الأسبوع\n" + RateMath.formatBytes(row.rxWeek + row.txWeek));
        card.month.setText(monthUsage == null ? "الشهر\nغير متاح" :
                "الشهر\n" + RateMath.formatBytes(row.rxMonth + row.txMonth));
    }

    private TextView badge(String value,int color) {
        TextView t=text(value,12,color,true);
        t.setPadding(dp(8),dp(7),dp(8),dp(7));
        t.setBackground(NeonSkin.label(this,color,12));
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private static final class AppLabel {
        String name,subtitle;
        Drawable icon;
        List<String> packages=new ArrayList<>();
    }

    private AppLabel findApp(int uid) {
        AppLabel cached=labels.get(uid);
        if (cached!=null) return cached;
        AppLabel a=new AppLabel();
        PackageManager pm=getPackageManager();
        String[] packages=pm.getPackagesForUid(uid);
        if (packages!=null) Collections.addAll(a.packages,packages);
        if (a.packages.isEmpty()) {
            a.name="خدمة النظام أو عملية غير معروفة";
            a.subtitle="UID: "+uid;
        } else {
            String first=a.packages.get(0);
            a.name=first;a.subtitle=first;
            try {
                ApplicationInfo ai=pm.getApplicationInfo(first,0);
                a.name=pm.getApplicationLabel(ai).toString();
                a.icon=pm.getApplicationIcon(ai);
            } catch(PackageManager.NameNotFoundException ignored) {}
            if (a.packages.size()>1) {
                a.name+=" (مجموعة تطبيقات)";
                a.subtitle="مُعرّف مشترك مع "+a.packages.size()+" تطبيقات";
            }
        }
        labels.put(uid,a);
        return a;
    }

    private void openStopInfo(AppLabel a) {
        if (a.packages.size()==1) {showStopNotice(a.packages.get(0));return;}
        String[] choices=new String[a.packages.size()];
        PackageManager pm=getPackageManager();
        for (int i=0;i<choices.length;i++) {
            String pkg=a.packages.get(i);choices[i]=pkg;
            try { choices[i]=pm.getApplicationLabel(pm.getApplicationInfo(pkg,0))+" — "+pkg; }
            catch(PackageManager.NameNotFoundException ignored) {}
        }
        new AlertDialog.Builder(this)
                .setTitle("الاستهلاك مشترك بين عدة تطبيقات؛ اختر التطبيق")
                .setItems(choices,(dialog,index)->showStopNotice(a.packages.get(index)))
                .setNegativeButton("إلغاء",null).show();
    }

    private void showStopNotice(String pkg) {
        new AlertDialog.Builder(this)
                .setTitle("إيقاف أو تقييد التطبيق")
                .setMessage("سيُفتح قسم معلومات التطبيق في إعدادات أندرويد. اختر «فرض الإيقاف» لإيقافه مؤقتًا، أو إعدادات بيانات الهاتف والواي فاي لتقييد بيانات الخلفية إن كان جهازك يدعم ذلك. لا يستطيع رقيب النت حظر تطبيق آخر مباشرة دون صلاحيات إضافية.")
                .setPositiveButton("فتح الإعدادات",(dialog,which)->{
                    Intent intent=new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",pkg,null));
                    try {startActivity(intent);} catch(ActivityNotFoundException e){startActivity(new Intent(Settings.ACTION_SETTINGS));}
                })
                .setNegativeButton("إلغاء",null).show();
    }

    private TextView text(String value,int size,int color,boolean bold) {
        return NeonSkin.text(this,value,size,color,bold);
    }
    private NeonSkin.Icon icon(String type,int color,int width,int height) {
        NeonSkin.Icon i=new NeonSkin.Icon(this,type,color);
        i.setLayoutParams(new LinearLayout.LayoutParams(dp(width),dp(height)));
        return i;
    }
    private LinearLayout.LayoutParams vertical(int top,int bottom) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(0,dp(top),0,dp(bottom));
        return lp;
    }
    private int dp(float value) {return NeonSkin.dp(this,value);}
}
