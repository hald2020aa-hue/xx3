package com.amali.netraqeeb;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** RTL, privacy-first network usage monitor. No VPN, no root, no Internet permission. */
public class MainActivity extends Activity {
    private static final int BACKGROUND = Color.rgb(9, 14, 30);
    private static final int CARD = Color.rgb(22, 31, 51);
    private static final int INNER = Color.rgb(29, 42, 65);
    private static final int WHITE = Color.rgb(239, 248, 255);
    private static final int MUTED = Color.rgb(158, 174, 194);
    private static final int CYAN = Color.rgb(67, 225, 208);
    private static final int PURPLE = Color.rgb(164, 137, 249);
    private static final int RED = Color.rgb(255, 129, 145);
    private static final long INTERVAL_MS = BuildConfig.POLL_INTERVAL_MS;
    private static final long GAP_RESETS_RATE_MS = 60_000L;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Integer, AppLabel> labels = new HashMap<>();
    private TrafficSampler sampler;
    private TrafficSampler.Sample latest, before;
    private boolean running, busy, activeOnly = true;
    private int selectedNetwork = 0; // 0 both, 1 Wi-Fi, 2 mobile
    private LinearLayout screen, listBox, permissionBox;
    private TextView totalDown, totalUp, stateText, hintText, listTitle;
    private Button allNetwork, wifiNetwork, mobileNetwork, activeFilter, dayFilter;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        sampler = new TrafficSampler(this);
        buildUi();
    }

    @Override protected void onResume() {
        super.onResume();
        running = true;
        updatePermissionCard();
        if (latest != null && android.os.SystemClock.elapsedRealtime() - latest.elapsedMs > GAP_RESETS_RATE_MS) before = null;
        schedule(0);
    }

    @Override protected void onPause() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    @Override protected void onDestroy() {
        running = false;
        worker.shutdown();
        super.onDestroy();
    }

    private boolean hasUsageAccess() {
        AppOpsManager appOps = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
        if (appOps == null) return false;
        int mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    private void schedule(long delay) {
        handler.removeCallbacksAndMessages(null);
        if (running && hasUsageAccess()) handler.postDelayed(this::poll, delay);
    }

    private void poll() {
        if (!running || busy || !hasUsageAccess()) return;
        busy = true;
        stateText.setText("جاري قراءة بيانات أندرويد…");
        worker.execute(() -> {
            TrafficSampler.Sample result;
            try { result = sampler.sample(); }
            catch (Exception e) {
                result = new TrafficSampler.Sample();
                result.warning = "تعذّرت قراءة بيانات الشبكة: " + e.getClass().getSimpleName();
            }
            final TrafficSampler.Sample safe = result;
            runOnUiThread(() -> {
                busy = false;
                if (!running || isFinishing() || isDestroyed()) return;
                if (latest != null && safe.epochMs >= latest.epochMs) before = latest;
                latest = safe;
                render();
                schedule(INTERVAL_MS);
            });
        });
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setClipToPadding(false);
        screen = new LinearLayout(this);
        screen.setPadding(dp(18), dp(20), dp(18), dp(30));
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        scroll.addView(screen);
        setContentView(scroll);

        TextView title = text("رقيب النت", 30, WHITE, true);
        screen.addView(title);
        TextView edition = text(BuildConfig.EDITION_NAME, 13, CYAN, true);
        screen.addView(edition, vertical(3, 0));
        TextView sub = text("اعرف من يستهلك باقتك — بدون روت وبدون إرسال أي بيانات", 13, MUTED, false);
        screen.addView(sub, vertical(0, 7));
        stateText = text("انتظار الإذن", 12, CYAN, false);
        screen.addView(stateText, vertical(12, 12));

        permissionBox = new LinearLayout(this);
        permissionBox.setOrientation(LinearLayout.VERTICAL);
        permissionBox.setPadding(dp(16), dp(13), dp(16), dp(13));
        permissionBox.setBackground(round(INNER, 16, 0));
        screen.addView(permissionBox, vertical(3, 15));

        LinearLayout totals = new LinearLayout(this);
        totals.setOrientation(LinearLayout.HORIZONTAL);
        screen.addView(totals, vertical(0, 18));
        totalDown = metric(totals, "↓ التنزيل التقديري", CYAN);
        totalUp = metric(totals, "↑ الرفع التقديري", PURPLE);

        screen.addView(text("نوع الاتصال", 15, WHITE, true), vertical(0, 7));
        LinearLayout netFilters = new LinearLayout(this);
        netFilters.setOrientation(LinearLayout.HORIZONTAL);
        screen.addView(netFilters, vertical(0, 17));
        allNetwork = filterButton(netFilters, "الكل", () -> setNetwork(0));
        wifiNetwork = filterButton(netFilters, "واي فاي", () -> setNetwork(1));
        mobileNetwork = filterButton(netFilters, "بيانات الهاتف", () -> setNetwork(2));

        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setOrientation(LinearLayout.HORIZONTAL);
        screen.addView(line, vertical(0, 9));
        listTitle = text("التطبيقات المستهلكة", 19, WHITE, true);
        line.addView(listTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView refresh = text("↻ تحديث", 13, CYAN, true);
        refresh.setPadding(dp(8), dp(6), dp(8), dp(6));
        refresh.setOnClickListener(v -> { if (hasUsageAccess()) schedule(0); else openUsageAccess(); });
        line.addView(refresh);

        LinearLayout filters = new LinearLayout(this);
        filters.setOrientation(LinearLayout.HORIZONTAL);
        screen.addView(filters, vertical(0, 8));
        activeFilter = filterButton(filters, "النشاط الحالي", () -> setActive(true));
        dayFilter = filterButton(filters, "استهلاك اليوم", () -> setActive(false));

        hintText = text("تظهر السرعة بعد قراءتين. قد يؤخر أندرويد تحديث الإحصاءات.", 12, MUTED, false);
        screen.addView(hintText, vertical(1, 12));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        screen.addView(listBox);

        TextView footer = text("مهم: ↓ تعني بيانات مستقبلة، ولا تعني بالضرورة تنزيل ملف. زر الإيقاف يفتح إعدادات النظام لتختار «فرض الإيقاف» أو تقييد بيانات الخلفية. بعض خدمات النظام لا تسمح بذلك.", 12, MUTED, false);
        footer.setPadding(dp(13), dp(13), dp(13), dp(13));
        footer.setBackground(round(INNER, 13, 0));
        screen.addView(footer, vertical(16, 0));
        paintFilters();
        updatePermissionCard();
    }

    private TextView metric(LinearLayout parent, String caption, int highlight) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(14), dp(14), dp(11), dp(14));
        container.setBackground(round(CARD, 18, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(103), 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        parent.addView(container, lp);
        container.addView(text(caption, 12, MUTED, false));
        TextView number = text("—", 23, highlight, true);
        container.addView(number, vertical(10, 0));
        return number;
    }

    private Button filterButton(LinearLayout parent, String name, Runnable onClick) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(name);
        button.setTextSize(12);
        button.setPadding(dp(7), 0, dp(7), 0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(39), 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        parent.addView(button, lp);
        return button;
    }

    private void setNetwork(int type) { selectedNetwork = type; paintFilters(); render(); }
    private void setActive(boolean active) { activeOnly = active; paintFilters(); render(); }

    private void paintFilters() {
        highlight(allNetwork, selectedNetwork == 0);
        highlight(wifiNetwork, selectedNetwork == 1);
        highlight(mobileNetwork, selectedNetwork == 2);
        highlight(activeFilter, activeOnly);
        highlight(dayFilter, !activeOnly);
    }

    private void highlight(Button b, boolean chosen) {
        if (b == null) return;
        b.setTextColor(chosen ? BACKGROUND : MUTED);
        b.setBackground(round(chosen ? CYAN : INNER, 12, 0));
    }

    private void updatePermissionCard() {
        if (permissionBox == null) return;
        permissionBox.removeAllViews();
        if (hasUsageAccess()) {
            permissionBox.setVisibility(View.GONE);
        } else {
            permissionBox.setVisibility(View.VISIBLE);
            permissionBox.addView(text("مطلوب تصريح الوصول إلى بيانات الاستخدام", 15, WHITE, true));
            permissionBox.addView(text("اضغط الزر، ثم اختر «رقيب النت» وفعّل السماح. هذا الإذن مطلوب لعرض استهلاك التطبيقات الأخرى.", 13, MUTED, false), vertical(7, 9));
            Button grant = new Button(this);
            grant.setAllCaps(false);
            grant.setText("فتح إعدادات الإذن");
            grant.setTextColor(BACKGROUND);
            grant.setBackground(round(CYAN, 11, 0));
            grant.setOnClickListener(v -> openUsageAccess());
            permissionBox.addView(grant, new LinearLayout.LayoutParams(-1, dp(45)));
            stateText.setText("الإذن غير مفعّل");
        }
    }

    private void openUsageAccess() {
        try { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }
        catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }

    private static final class Row {
        int uid;
        long rxToday, txToday;
        double rxRate, txRate;
    }

    private void render() {
        updatePermissionCard();
        if (latest == null || !hasUsageAccess()) {
            totalDown.setText("—"); totalUp.setText("—");
            listBox.removeAllViews();
            listBox.addView(text("فعّل الإذن لعرض التطبيقات.", 14, MUTED, false));
            return;
        }
        long elapsed = before == null ? 0 : latest.elapsedMs - before.elapsedMs;
        if (elapsed <= 0 || elapsed > GAP_RESETS_RATE_MS ||
                (before != null && latest.dayStartMs != before.dayStartMs)) elapsed = 0;
        List<Row> rows = new ArrayList<>();
        double overallDown = 0, overallUp = 0;
        for (Map.Entry<Integer, TrafficSampler.ByteCount> entry : latest.perUid.entrySet()) {
            int uid = entry.getKey();
            TrafficSampler.ByteCount now = entry.getValue();
            Row row = new Row(); row.uid = uid;
            row.rxToday = now.rx(selectedNetwork);
            row.txToday = now.tx(selectedNetwork);
            TrafficSampler.ByteCount old = before == null ? null : before.perUid.get(uid);
            if (elapsed > 0 && old != null) {
                row.rxRate = RateMath.bytesPerSecond(RateMath.positiveDelta(row.rxToday, old.rx(selectedNetwork)), elapsed);
                row.txRate = RateMath.bytesPerSecond(RateMath.positiveDelta(row.txToday, old.tx(selectedNetwork)), elapsed);
            }
            overallDown += row.rxRate;
            overallUp += row.txRate;
            if (row.rxToday > 0 || row.txToday > 0) rows.add(row);
        }
        totalDown.setText(elapsed == 0 ? "انتظر…" : RateMath.rate(overallDown));
        totalUp.setText(elapsed == 0 ? "انتظر…" : RateMath.rate(overallUp));
        stateText.setText(latest.wifiSuccess || latest.mobileSuccess
                ? "● رصد محلي • تحديث كل " + (INTERVAL_MS / 1000L) + " ثوانٍ • عدد التطبيقات: " + rows.size()
                : "● تعذر الحصول على بيانات الشبكة");
        if (!latest.warning.isEmpty()) stateText.setText(latest.warning);
        if (before == null || elapsed == 0) hintText.setText("التقاط القراءة الأولى. انتظر القراءة الثانية لحساب السرعات.");
        else hintText.setText("السرعة = فرق الاستهلاك خلال " + Math.round(elapsed / 1000d) + " ثوانٍ. أندرويد قد يؤخر تحديث الأرقام.");

        rows.sort((a, b) -> {
            int rate = Double.compare((b.rxRate + b.txRate), (a.rxRate + a.txRate));
            if (rate != 0) return rate;
            return Long.compare(b.rxToday + b.txToday, a.rxToday + a.txToday);
        });
        if (!activeOnly) rows.sort((a, b) -> Long.compare(b.rxToday + b.txToday, a.rxToday + a.txToday));
        listBox.removeAllViews();
        int visible = 0;
        for (Row row : rows) {
            if (activeOnly && row.rxRate == 0 && row.txRate == 0) continue;
            if (visible >= 70) break;
            addAppCard(row);
            visible++;
        }
        if (visible == 0) {
            String noData = activeOnly
                    ? "لا يوجد نشاط ظاهر الآن. جرّب «استهلاك اليوم»؛ فقد يتأخر تحديث عدّادات أندرويد."
                    : "لا توجد بيانات استخدام لهذا النوع من الاتصال حتى الآن.";
            TextView empty = text(noData, 14, MUTED, false);
            empty.setPadding(dp(15), dp(22), dp(15), dp(22));
            empty.setBackground(round(CARD, 16, 0));
            listBox.addView(empty);
        }
    }

    private void addAppCard(Row row) {
        AppLabel app = findApp(row.uid);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(13), dp(12), dp(13), dp(12));
        card.setBackground(round(CARD, 16, 0));
        listBox.addView(card, vertical(0, 9));

        LinearLayout heading = new LinearLayout(this);
        heading.setOrientation(LinearLayout.HORIZONTAL);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(heading);
        if (app.icon != null) {
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(app.icon);
            LinearLayout.LayoutParams imageLp = new LinearLayout.LayoutParams(dp(40), dp(40));
            imageLp.setMargins(dp(10), 0, 0, 0);
            heading.addView(icon, imageLp);
        }
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        heading.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
        info.addView(text(app.name, 15, WHITE, true));
        info.addView(text(app.subtitle, 11, MUTED, false));
        TextView now = text(row.rxRate > 0 ? "↓ " + RateMath.rate(row.rxRate) : "—", 13, row.rxRate > 0 ? CYAN : MUTED, true);
        heading.addView(now);

        LinearLayout metrics = new LinearLayout(this);
        metrics.setPadding(0, dp(11), 0, dp(5));
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(metrics);
        TextView down = text("اليوم ↓ " + RateMath.formatBytes(row.rxToday), 12, CYAN, false);
        metrics.addView(down, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView up = text("↑ " + RateMath.formatBytes(row.txToday), 12, PURPLE, false);
        metrics.addView(up);

        LinearLayout bottom = new LinearLayout(this);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(bottom, vertical(7, 0));
        TextView upload = text("سرعة الرفع: " + RateMath.rate(row.txRate), 11, MUTED, false);
        bottom.addView(upload, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!app.packages.isEmpty() && row.uid != Process.myUid()) {
            TextView button = text("إيقاف / تقييد  ‹", 12, RED, true);
            button.setPadding(dp(9), dp(8), dp(9), dp(8));
            button.setBackground(round(INNER, 10, 0));
            button.setOnClickListener(v -> openStopInfo(app));
            bottom.addView(button);
        }
    }

    private static final class AppLabel {
        String name, subtitle;
        Drawable icon;
        List<String> packages = new ArrayList<>();
    }

    private AppLabel findApp(int uid) {
        AppLabel cached = labels.get(uid);
        if (cached != null) return cached;
        AppLabel result = new AppLabel();
        PackageManager pm = getPackageManager();
        String[] packages = pm.getPackagesForUid(uid);
        if (packages != null) Collections.addAll(result.packages, packages);
        if (result.packages.isEmpty()) {
            result.name = "خدمة النظام أو عملية غير معروفة";
            result.subtitle = "UID: " + uid;
        } else {
            String main = result.packages.get(0);
            result.name = main;
            result.subtitle = main;
            try {
                ApplicationInfo ai = pm.getApplicationInfo(main, 0);
                result.name = pm.getApplicationLabel(ai).toString();
                result.icon = pm.getApplicationIcon(ai);
            } catch (PackageManager.NameNotFoundException ignored) { }
            if (result.packages.size() > 1) {
                result.name += " (مجموعة تطبيقات)";
                result.subtitle = "مُعرّف مشترك مع " + result.packages.size() + " تطبيقات";
            }
        }
        labels.put(uid, result);
        return result;
    }

    private void openStopInfo(AppLabel label) {
        if (label.packages.size() == 1) { showStopNotice(label.packages.get(0)); return; }
        String[] choices = new String[label.packages.size()];
        PackageManager pm = getPackageManager();
        for (int i = 0; i < choices.length; i++) {
            String pkg = label.packages.get(i);
            choices[i] = pkg;
            try { choices[i] = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)) + " — " + pkg; }
            catch (PackageManager.NameNotFoundException ignored) { }
        }
        new AlertDialog.Builder(this)
                .setTitle("هذا الاستهلاك مشترك بين تطبيقات؛ اختر التطبيق")
                .setItems(choices, (dialog, which) -> showStopNotice(label.packages.get(which)))
                .setNegativeButton("إلغاء", null).show();
    }

    private void showStopNotice(String pkg) {
        new AlertDialog.Builder(this)
                .setTitle("إيقاف أو تقييد التطبيق")
                .setMessage("سيُفتح الآن قسم معلومات التطبيق في إعدادات أندرويد. اختر «فرض الإيقاف» لإيقافه مؤقتًا، أو «بيانات الجوال والواي فاي» لتقييد بيانات الخلفية إن كان جهازك يدعم ذلك. لا يستطيع رقيب النت تنفيذ الحظر بنفسه دون صلاحيات إضافية.")
                .setPositiveButton("فتح الإعدادات", (dialog, which) -> {
                    Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", pkg, null));
                    try { startActivity(intent); }
                    catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
                })
                .setNegativeButton("إلغاء", null).show();
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(sp);
        view.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        view.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        view.setLineSpacing(dp(2), 1f);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private LinearLayout.LayoutParams vertical(int top, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(top), 0, dp(bottom));
        return lp;
    }

    private GradientDrawable round(int fill, int radius, int border) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        if (border != 0) drawable.setStroke(dp(1), border);
        return drawable;
    }

    private int dp(float value) { return (int) (getResources().getDisplayMetrics().density * value + .5f); }
}
