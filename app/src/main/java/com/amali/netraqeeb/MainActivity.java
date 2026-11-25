package com.amali.netraqeeb;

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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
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
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Integer, AppLabel> labels = new HashMap<>();
    private TrafficSampler sampler;
    private TrafficSampler.Sample latest, before;
    private boolean running, busy, activeOnly = true;
    private int selectedNetwork = 0;
    private LinearLayout screen, listBox, permissionBox;
    private TextView totalDown, totalUp, stateText, hintText;
    private TextView allNetwork, wifiNetwork, mobileNetwork, activeFilter, dayFilter;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(NeonSkin.BACKGROUND);
        getWindow().setNavigationBarColor(NeonSkin.BACKGROUND);
        sampler = new TrafficSampler(this);
        buildUi();
    }

    @Override protected void onResume() {
        super.onResume();
        running = true;
        updatePermissionCard();
        if (latest != null && android.os.SystemClock.elapsedRealtime()-latest.elapsedMs > GAP_RESETS_RATE_MS) before = null;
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
        AppOpsManager ops = (AppOpsManager)getSystemService(Context.APP_OPS_SERVICE);
        if (ops == null) return false;
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    private void schedule(long delay) {
        handler.removeCallbacksAndMessages(null);
        if (running && hasUsageAccess()) handler.postDelayed(this::poll,delay);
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
        dayFilter = filter(tabs,"استهلاك اليوم",() -> setActive(false));

        hintText = text("التقاط القراءة الأولى. انتظر القراءة الثانية لحساب السرعات.",11,NeonSkin.MUTED,false);
        screen.addView(hintText,vertical(1,14));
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
        TextView note = text("مهم: ↓ تعني بيانات مستقبلة، ولا تعني بالضرورة تنزيل ملف. زر «إيقاف / تقييد» يفتح إعدادات النظام؛ ولا يحظر الإنترنت آليًا. بعض خدمات النظام لا تسمح بتقييدها.",11,NeonSkin.WHITE,false);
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

    private void setNetwork(int value) { selectedNetwork = value; paintFilters(); render(); }
    private void setActive(boolean value) { activeOnly = value; paintFilters(); render(); }

    private void paintFilters() {
        paint(allNetwork,selectedNetwork==0);
        paint(wifiNetwork,selectedNetwork==1);
        paint(mobileNetwork,selectedNetwork==2);
        paint(activeFilter,activeOnly);
        paint(dayFilter,!activeOnly);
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

    private static final class Row { int uid; long rxToday,txToday; double rxRate,txRate; }

    private void render() {
        updatePermissionCard();
        if (listBox == null) return;
        if (latest==null || !hasUsageAccess()) {
            totalDown.setText("انتظر…");totalUp.setText("انتظر…");
            listBox.removeAllViews();
            listBox.addView(emptyPanel(hasUsageAccess() ? "التقاط القراءة الأولى. انتظر تحديث البيانات." : "فعّل الإذن لعرض استهلاك التطبيقات."));
            return;
        }
        long elapsed = before == null ? 0 : latest.elapsedMs-before.elapsedMs;
        if (elapsed<=0 || elapsed>GAP_RESETS_RATE_MS || (before!=null && latest.dayStartMs!=before.dayStartMs)) elapsed=0;
        List<Row> rows=new ArrayList<>();
        double overallDown=0,overallUp=0;
        for (Map.Entry<Integer,TrafficSampler.ByteCount> entry:latest.perUid.entrySet()) {
            int uid=entry.getKey();
            TrafficSampler.ByteCount now=entry.getValue();
            Row row=new Row();row.uid=uid;
            row.rxToday=now.rx(selectedNetwork);row.txToday=now.tx(selectedNetwork);
            TrafficSampler.ByteCount old=before==null?null:before.perUid.get(uid);
            if (elapsed>0 && old!=null) {
                row.rxRate=RateMath.bytesPerSecond(RateMath.positiveDelta(row.rxToday,old.rx(selectedNetwork)),elapsed);
                row.txRate=RateMath.bytesPerSecond(RateMath.positiveDelta(row.txToday,old.tx(selectedNetwork)),elapsed);
            }
            overallDown+=row.rxRate;overallUp+=row.txRate;
            if (row.rxToday>0 || row.txToday>0) rows.add(row);
        }
        totalDown.setText(elapsed==0?"انتظر…":RateMath.rate(overallDown));
        totalUp.setText(elapsed==0?"انتظر…":RateMath.rate(overallUp));
        stateText.setText(latest.wifiSuccess || latest.mobileSuccess ?
                "● رصد محلي • تحديث كل " + (INTERVAL_MS/1000) + " ثوانٍ • عدد التطبيقات: " + rows.size() :
                "● تعذّر الحصول على بيانات الشبكة");
        if (!latest.warning.isEmpty()) stateText.setText(latest.warning);
        hintText.setText(elapsed==0?
                "التقاط القراءة الأولى. انتظر القراءة الثانية لحساب السرعات.":
                "السرعة = فرق الاستهلاك خلال "+Math.round(elapsed/1000d)+" ثوانٍ. أندرويد قد يؤخر تحديث الأرقام.");
        rows.sort((a,b)->{
            if (!activeOnly) return Long.compare(b.rxToday+b.txToday,a.rxToday+a.txToday);
            int rate=Double.compare(b.rxRate+b.txRate,a.rxRate+a.txRate);
            return rate==0?Long.compare(b.rxToday+b.txToday,a.rxToday+a.txToday):rate;
        });
        listBox.removeAllViews();
        int visible=0;
        for (Row row:rows) {
            if (activeOnly && row.rxRate==0 && row.txRate==0) continue;
            if (visible>=70) break;
            addAppCard(row);
            visible++;
        }
        if (visible==0) listBox.addView(emptyPanel(activeOnly?
                "لا يوجد نشاط ظاهر الآن. جرّب «استهلاك اليوم»؛ فقد يتأخر تحديث عدّادات أندرويد.":
                "لا توجد بيانات استهلاك لهذا النوع من الاتصال حتى الآن."));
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
        desc.setGravity(Gravity.CENTER);
        box.addView(desc,vertical(13,0));
        box.setMinimumHeight(dp(170));
        return box;
    }

    private void addAppCard(Row row) {
        AppLabel app=findApp(row.uid);
        LinearLayout card=new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12),dp(12),dp(12),dp(12));
        card.setBackground(NeonSkin.panel(this,NeonSkin.CYAN,21));
        card.setElevation(dp(5));
        listBox.addView(card,vertical(0,12));

        LinearLayout top=new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top);
        FrameLayout iconFrame=new FrameLayout(this);
        iconFrame.setBackground(NeonSkin.label(this,NeonSkin.CYAN,13));
        LinearLayout.LayoutParams iconLp=new LinearLayout.LayoutParams(dp(51),dp(51));
        iconLp.setMargins(0,0,dp(8),0);
        top.addView(iconFrame,iconLp);
        if (app.icon!=null) {
            ImageView appIcon=new ImageView(this);
            appIcon.setImageDrawable(app.icon);
            FrameLayout.LayoutParams imgLp=new FrameLayout.LayoutParams(dp(39),dp(39),Gravity.CENTER);
            iconFrame.addView(appIcon,imgLp);
        } else {
            FrameLayout.LayoutParams imgLp=new FrameLayout.LayoutParams(dp(37),dp(37),Gravity.CENTER);
            iconFrame.addView(icon("chip",NeonSkin.CYAN,37,37),imgLp);
        }

        LinearLayout appInfo=new LinearLayout(this);
        appInfo.setOrientation(LinearLayout.VERTICAL);
        top.addView(appInfo,new LinearLayout.LayoutParams(0,-2,1f));
        TextView title=text(app.name,15,NeonSkin.WHITE,true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        appInfo.addView(title);
        TextView subtitle=text(app.subtitle,10,NeonSkin.MUTED,false);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        appInfo.addView(subtitle,vertical(2,0));
        TextView speed = badge("↓ " + RateMath.rate(row.rxRate),NeonSkin.MINT);
        speed.setMaxLines(1);
        speed.setAutoSizeTextTypeUniformWithConfiguration(10,13,1,TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams speedLp=new LinearLayout.LayoutParams(dp(111),-2);
        speedLp.setMargins(dp(5),0,0,0);
        top.addView(speed,speedLp);

        LinearLayout middle=new LinearLayout(this);
        middle.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(middle,vertical(12,3));
        TextView today=badge("اليوم ↓ "+RateMath.formatBytes(row.rxToday),NeonSkin.MINT);
        middle.addView(today,new LinearLayout.LayoutParams(0,-2,1f));
        TextView upload=badge("↑ "+RateMath.formatBytes(row.txToday),NeonSkin.PINK);
        LinearLayout.LayoutParams uplp=new LinearLayout.LayoutParams(-2,-2);
        uplp.setMargins(dp(9),0,0,0);
        middle.addView(upload,uplp);

        LinearLayout footer=new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(footer,vertical(6,0));
        TextView uploadSpeed=badge("سرعة الرفع: "+RateMath.rate(row.txRate),NeonSkin.SOFT_BLUE);
        uploadSpeed.setTextSize(10);
        footer.addView(uploadSpeed,new LinearLayout.LayoutParams(0,-2,1f));
        if (!app.packages.isEmpty() && row.uid!=Process.myUid()) {
            TextView stop=text("⊘  إيقاف / تقييد",12,NeonSkin.PINK,true);
            stop.setGravity(Gravity.CENTER);
            stop.setPadding(dp(12),dp(9),dp(12),dp(9));
            stop.setBackground(NeonSkin.label(this,NeonSkin.PINK,14));
            stop.setContentDescription("فتح إعدادات إيقاف أو تقييد " + app.name);
            stop.setOnClickListener(v -> openStopInfo(app));
            LinearLayout.LayoutParams stopLp=new LinearLayout.LayoutParams(-2,-2);
            stopLp.setMargins(dp(8),0,0,0);
            footer.addView(stop,stopLp);
        }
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
