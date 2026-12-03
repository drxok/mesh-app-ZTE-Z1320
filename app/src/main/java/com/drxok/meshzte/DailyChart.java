package com.drxok.meshzte;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Barras de consumo por dia (download cheio, upload por cima em tom mais claro). */
class DailyChart extends View {

    private final List<String> labels = new ArrayList<>();
    private final List<long[]> values = new ArrayList<>();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    DailyChart(Context c) {
        super(c);
        t.setTextAlign(Paint.Align.CENTER);
        t.setTypeface(Ui.font(600));
    }

    void setData(List<String> lab, List<long[]> val) {
        labels.clear();
        labels.addAll(lab);
        values.clear();
        values.addAll(val);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas cv) {
        int n = values.size();
        if (n == 0) return;
        Context c = getContext();
        float w = getWidth(), h = getHeight();
        float labelH = Ui.dp(c, 18), chartH = h - labelH - Ui.dp(c, 4);
        float slot = w / n, bw = slot * (n > 10 ? 0.6f : 0.55f);
        long max = 1;
        for (long[] v : values) max = Math.max(max, v[0] + v[1]);
        t.setTextSize(Ui.dp(c, n > 10 ? 9 : 11));
        float rad = Math.min(bw / 2, Ui.dp(c, 6));
        for (int i = 0; i < n; i++) {
            long[] v = values.get(i);
            float cx = slot * i + slot / 2;
            float total = (float) ((v[0] + v[1]) / (double) max * (chartH - Ui.dp(c, 4)));
            float down = (float) (v[0] / (double) max * (chartH - Ui.dp(c, 4)));
            boolean last = i == n - 1;
            if (v[0] + v[1] == 0) {
                p.setColor(Ui.S3);
                r.set(cx - bw / 2, chartH - Ui.dp(c, 4), cx + bw / 2, chartH);
                cv.drawRoundRect(r, rad, rad, p);
            } else {
                p.setColor(Ui.alpha(last ? Ui.TER : Ui.PRI, .45f));
                r.set(cx - bw / 2, chartH - Math.max(total, Ui.dp(c, 4)), cx + bw / 2, chartH);
                cv.drawRoundRect(r, rad, rad, p);
                p.setColor(last ? Ui.TER : Ui.PRI);
                r.set(cx - bw / 2, chartH - Math.max(down, Ui.dp(c, 4)), cx + bw / 2, chartH);
                cv.drawRoundRect(r, rad, rad, p);
            }
            boolean show = n <= 10 || i % 5 == 0 || last;
            if (show) {
                t.setColor(last ? Ui.TER : Ui.ONV);
                cv.drawText(labels.get(i), cx, h - Ui.dp(c, 3), t);
            }
        }
    }
}
