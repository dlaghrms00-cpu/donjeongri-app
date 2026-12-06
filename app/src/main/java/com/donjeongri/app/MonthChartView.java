package com.donjeongri.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 최근 몇 달의 지출을 막대로 그려요. 마지막 막대(보고 있는 달)는 진한 색이에요. */
public class MonthChartView extends View {

    private String[] labels = new String[0];
    private long[] values = new long[0];
    private int barColor, hiColor, textColor, mutedColor;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public MonthChartView(Context c) { super(c); }

    public void setColors(int bar, int hi, int text, int muted) {
        barColor = bar; hiColor = hi; textColor = text; mutedColor = muted;
    }

    public void setData(String[] labels, long[] values) {
        this.labels = labels;
        this.values = values;
        StringBuilder d = new StringBuilder("최근 월별 지출: ");
        for (int i = 0; i < labels.length; i++) d.append(labels[i]).append(' ').append(Notifier.won(values[i])).append(", ");
        setContentDescription(d.toString());
        invalidate();
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(getDefaultSize(getSuggestedMinimumWidth(), w), (int) dp(150));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int n = values.length;
        if (n == 0) return;
        long max = 1;
        for (long v : values) max = Math.max(max, v);
        float w = getWidth(), h = getHeight();
        float top = dp(22), bottom = h - dp(22);
        float slot = w / n, barW = Math.min(dp(28), slot * 0.55f);
        paint.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < n; i++) {
            float cx = slot * i + slot / 2f;
            float bh = (bottom - top) * values[i] / (float) max;
            if (values[i] > 0 && bh < dp(2)) bh = dp(2);
            boolean last = i == n - 1;
            paint.setColor(last ? hiColor : barColor);
            rect.set(cx - barW / 2f, bottom - bh, cx + barW / 2f, bottom);
            canvas.drawRoundRect(rect, dp(4), dp(4), paint);
            paint.setTextSize(dp(11));
            paint.setColor(last ? textColor : mutedColor);
            paint.setFakeBoldText(last);
            canvas.drawText(shortWon(values[i]), cx, bottom - bh - dp(6), paint);
            paint.setFakeBoldText(false);
            paint.setColor(mutedColor);
            canvas.drawText(labels[i], cx, h - dp(5), paint);
        }
    }

    /** 325000 → 32.5만, 1200000 → 120만 */
    static String shortWon(long v) {
        if (v <= 0) return "0";
        if (v < 10000) return Notifier.won(v).replace("원", "");
        double man = Math.round(v / 1000.0) / 10.0;
        String s = (man == Math.floor(man)) ? String.valueOf((long) man) : String.valueOf(man);
        return s + "만";
    }
}
