package com.amali.netraqeeb;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

/** Reusable, native Android neon theme. Everything is rendered live, not a screenshot. */
final class NeonSkin {
    static final int BACKGROUND = Color.rgb(5, 13, 36);
    static final int NIGHT = Color.rgb(8, 23, 53);
    static final int CARD = Color.rgb(15, 34, 72);
    static final int WHITE = Color.rgb(244, 251, 255);
    static final int MUTED = Color.rgb(180, 210, 230);
    static final int CYAN = Color.rgb(37, 233, 245);
    static final int MINT = Color.rgb(45, 248, 208);
    static final int PURPLE = Color.rgb(194, 105, 255);
    static final int PINK = Color.rgb(255, 147, 230);
    static final int SOFT_BLUE = Color.rgb(100, 178, 255);

    static int dp(Context c, float value) {
        return (int) (c.getResources().getDisplayMetrics().density * value + .5f);
    }

    static GradientDrawable panel(Context c, int tint, int radius) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{blend(CARD, tint, .18f), NIGHT, blend(BACKGROUND, tint, .15f)});
        d.setCornerRadius(dp(c, radius));
        d.setStroke(dp(c, 1), blend(tint, Color.WHITE, .12f));
        return d;
    }

    static GradientDrawable pill(Context c, boolean selected, int tint, int radius) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                selected ? new int[]{MINT, CYAN} : new int[]{Color.rgb(25, 55, 101), Color.rgb(10, 29, 65)});
        d.setCornerRadius(dp(c, radius));
        d.setStroke(dp(c, 1), selected ? Color.rgb(139, 255, 242) : blend(SOFT_BLUE, tint, .36f));
        return d;
    }

    static GradientDrawable label(Context c, int tint, int radius) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(9, 20, 48), Color.rgb(5, 12, 34)});
        d.setCornerRadius(dp(c, radius));
        d.setStroke(dp(c, 1), blend(tint, BACKGROUND, .60f));
        return d;
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
        t.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        t.setIncludeFontPadding(true);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    static int blend(int a, int b, float fraction) {
        float f = Math.min(1f, Math.max(0f, fraction));
        return Color.rgb(Math.round(Color.red(a) * (1-f) + Color.red(b) * f),
                Math.round(Color.green(a) * (1-f) + Color.green(b) * f),
                Math.round(Color.blue(a) * (1-f) + Color.blue(b) * f));
    }

    static final class Backdrop extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Backdrop(Context context) { super(context); }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth(), h = getHeight();
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, 0, w, h, new int[]{BACKGROUND, Color.rgb(7, 25, 65), BACKGROUND}, null, Shader.TileMode.CLAMP));
            c.drawRect(0,0,w,h,p);
            p.setShader(null);
            drawWave(c, w, h, true, CYAN, .15f);
            drawWave(c, w, h, false, PURPLE, .15f);
            p.setStyle(Paint.Style.FILL);
        }
        private void drawWave(Canvas c, int w, int h, boolean top, int color, float alpha) {
            Path wave = new Path();
            if (top) {
                wave.moveTo(0,0); wave.lineTo(w * .60f,0);
                wave.cubicTo(w * .43f, h*.08f, w*.22f,h*.06f,0,h*.16f);
            } else {
                wave.moveTo(0,h); wave.lineTo(w,h);
                wave.lineTo(w,h*.78f);
                wave.cubicTo(w*.65f,h*.88f,w*.35f,h*.91f,0,h);
            }
            wave.close();
            p.setColor(color);
            p.setAlpha((int)(255*alpha));
            c.drawPath(wave,p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(getContext(),1.6f));
            p.setAlpha(180);
            c.drawPath(wave,p);
            p.setStyle(Paint.Style.FILL);
            p.setAlpha(255);
        }
    }

    /** Tiny hand-drawn vector icons; no heavy image asset or internet connection needed. */
    static final class Icon extends View {
        private final String type;
        private final int color;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Icon(Context context, String type, int color) {
            super(context);
            this.type = type;
            this.color = color;
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        }
        @Override protected void onDraw(Canvas original) {
            super.onDraw(original);
            Canvas c = original;
            int save = c.save();
            float unit = Math.min(getWidth(),getHeight())/100f;
            c.translate((getWidth()-unit*100)/2,(getHeight()-unit*100)/2);
            c.scale(unit,unit);
            p.setColor(color); p.setAlpha(255); p.setShader(null);
            p.setStrokeWidth(7); p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeCap(Paint.Cap.ROUND); p.setStyle(Paint.Style.STROKE);
            p.setShadowLayer(8,0,0,color);
            switch (type) {
                case "wifi":
                    arc(c,14,27,86,91,212,116); arc(c,29,45,71,91,216,108);
                    p.setStyle(Paint.Style.FILL); c.drawCircle(50,80,6,p); break;
                case "shield": {
                    Path s = new Path();
                    s.moveTo(50,8);s.lineTo(82,23);s.lineTo(79,55);
                    s.cubicTo(76,77,61,88,50,93);s.cubicTo(28,82,18,64,18,47);
                    s.lineTo(18,23);s.close();c.drawPath(s,p);
                    p.setStrokeWidth(5);arc(c,34,37,66,68,208,124);
                    c.drawCircle(50,67,3,p);break;
                }
                case "cloud-down": case "cloud-up": {
                    Path cloud = new Path();
                    cloud.moveTo(22,75); cloud.cubicTo(5,72,8,48,25,46);
                    cloud.cubicTo(28,15,70,14,76,45);cloud.cubicTo(95,48,97,73,78,75);
                    cloud.lineTo(22,75);c.drawPath(cloud,p);
                    p.setStrokeWidth(8);c.drawLine(50,43,50,84,p);
                    if ("cloud-down".equals(type)) {c.drawLine(37,71,50,84,p);c.drawLine(63,71,50,84,p);}
                    else {c.drawLine(37,57,50,43,p);c.drawLine(63,57,50,43,p);}
                    break;
                }
                case "gauge":
                    p.setStrokeWidth(9);arc(c,14,16,86,89,185,170);
                    c.drawLine(50,68,73,36,p);p.setStyle(Paint.Style.FILL);c.drawCircle(50,68,7,p);break;
                case "pulse": {
                    Path d = new Path();d.moveTo(9,53);d.lineTo(31,53);d.lineTo(41,25);d.lineTo(55,78);d.lineTo(66,50);d.lineTo(91,50);c.drawPath(d,p);break;
                }
                case "refresh":
                    arc(c,21,21,79,79,38,290);
                    c.drawLine(80,25,80,48,p);c.drawLine(80,48,60,39,p);break;
                case "calendar":
                    c.drawRoundRect(18,26,82,86,9,9,p);c.drawLine(18,44,82,44,p);
                    c.drawLine(35,15,35,33,p);c.drawLine(65,15,65,33,p);break;
                case "mobile":
                    p.setStyle(Paint.Style.FILL);
                    for(int i=0;i<4;i++)c.drawRoundRect(17+i*18,70-i*15,27+i*18,87,3,3,p);break;
                case "grid":
                    for (int x=0;x<2;x++)for(int y=0;y<2;y++)c.drawRoundRect(15+39*x,15+39*y,43+39*x,43+39*y,5,5,p);break;
                case "info":
                    c.drawCircle(50,50,37,p);c.drawLine(50,45,50,69,p);p.setStyle(Paint.Style.FILL);c.drawCircle(50,30,5,p);break;
                case "chip":
                    c.drawRoundRect(25,25,75,75,5,5,p);
                    for(int i=0;i<3;i++){
                        int v=34+i*16;c.drawLine(v,15,v,25,p);c.drawLine(v,75,v,85,p);
                        c.drawLine(15,v,25,v,p);c.drawLine(75,v,85,v,p);
                    }break;
                case "lock":
                    c.drawRoundRect(25,44,75,87,7,7,p);arc(c,32,12,68,65,180,180);break;
                case "layers":
                    Path q = new Path();q.moveTo(50,15);q.lineTo(86,36);q.lineTo(50,57);q.lineTo(14,36);q.close();c.drawPath(q,p);
                    c.drawLine(15,54,50,75,p);c.drawLine(50,75,85,54,p);break;
                default: c.drawCircle(50,50,28,p);break;
            }
            p.clearShadowLayer();c.restoreToCount(save);
        }
        private void arc(Canvas c,float a,float b,float d,float e,float start,float sweep) {
            c.drawArc(new RectF(a,b,d,e),start,sweep,false,p);
        }
    }
}
