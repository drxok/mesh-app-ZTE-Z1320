package com.drxok.meshzte;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Gráfico de barras simples: ocupação por canal. */
class BarChart extends View {

    private final List<Integer> channels = new ArrayList<>();
    private final List<Double> values = new ArrayList<>();
    private int best = -1, current = -1;
    private boolean markDfs;
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    BarChart(Context c) {
        super(c);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTypeface(Ui.font(600));
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Ui.dp(c, 2));
        ring.setColor(Ui.ON);
    }

    void setData(Map<Integer, Double> data, int best, int current, boolean markDfs) {
        channels.clear();
        values.clear();
        for (Map.Entry<Integer, Double> e : data.entrySet()) {
            channels.add(e.getKey());
            values.add(e.getValue());
        }
        this.best = best;
        this.current = current;
        this.markDfs = markDfs;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas cv) {
        int n = channels.size();
        if (n == 0) return;
        Context c = getContext();
        float w = getWidth(), h = getHeight();
        float labelH = Ui.dp(c, 18);
        float chartH = h - labelH - Ui.dp(c, 4);
        float slot = w / n;
        float bw = Math.max(Ui.dp(c, 4), slot * 0.62f);
        double max = 1;
        for (double v : values) max = Math.max(max, v);
        label.setTextSize(Ui.dp(c, n > 15 ? 8.5f : 11));
        for (int i = 0; i < n; i++) {
            int ch = channels.get(i);
            double v = values.get(i);
            float cx = slot * i + slot / 2;
            float bh = (float) Math.max(Ui.dp(c, 4), (v / max) * (chartH - Ui.dp(c, 4)));
            rect.set(cx - bw / 2, chartH - bh, cx + bw / 2, chartH);
            int color;
            if (ch == best) color = Ui.PRI;
            else if (markDfs && ChannelAdvisor.isDfs(ch)) color = Ui.alpha(Ui.TER, .55f);
            else color = Ui.S4;
            bar.setColor(color);
            float r = Math.min(bw / 2, Ui.dp(c, 6));
            cv.drawRoundRect(rect, r, r, bar);
            if (ch == current) {
                rect.inset(-Ui.dp(c, 2), -Ui.dp(c, 2));
                cv.drawRoundRect(rect, r + 2, r + 2, ring);
            }
            label.setColor(ch == best ? Ui.PRI : Ui.ONV);
            boolean show = n <= 15 || ch == best || ch == current || i % 2 == 0;
            if (show) cv.drawText(String.valueOf(ch), cx, h - Ui.dp(c, 3), label);
        }
    }
}
