package com.drxok.meshzte;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Planta + mancha de cor do sinal (interpolação pelos pontos medidos). */
class HeatMapView extends View {

    interface OnTap { void tap(float x, float y); }
    interface OnPoint { void point(int index); }

    private Bitmap plan;
    private final List<SignalMaps.Point> pts = new ArrayList<>();
    private Bitmap heat;
    private final RectF area = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint heatPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private OnTap onTap;
    private OnPoint onLong, onPointTap;
    private final GestureDetector gd;
    private float pending = -1, pendingY = -1;
    private final List<SignalMaps.Node> nodes = new ArrayList<>();
    private OnPoint onNodeTap;
    private boolean placing = false;

    HeatMapView(Context c) {
        super(c);
        text.setTypeface(Ui.font(650));
        text.setTextAlign(Paint.Align.CENTER);
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }

            @Override public boolean onSingleTapUp(MotionEvent e) {
                if (!placing) {
                    int nh = nearestNode(e.getX(), e.getY());
                    if (nh >= 0 && onNodeTap != null) {
                        onNodeTap.point(nh);
                        return true;
                    }
                }
                int hit = placing ? -1 : nearest(e.getX(), e.getY());
                if (hit >= 0 && onPointTap != null) {
                    onPointTap.point(hit);
                    return true;
                }
                if (onTap == null || !area.contains(e.getX(), e.getY())) return false;
                onTap.tap((e.getX() - area.left) / area.width(), (e.getY() - area.top) / area.height());
                return true;
            }

            @Override public void onLongPress(MotionEvent e) {
                int i = nearest(e.getX(), e.getY());
                if (i >= 0 && onLong != null) onLong.point(i);
            }
        });
    }

    void setOnTap(OnTap t) { onTap = t; }
    void setOnLongPoint(OnPoint p) { onLong = p; }
    void setOnPointTap(OnPoint p) { onPointTap = p; }
    void setOnNodeTap(OnPoint p) { onNodeTap = p; }

    void setNodes(List<SignalMaps.Node> list) {
        nodes.clear();
        if (list != null) nodes.addAll(list);
        invalidate();
    }

    /** No modo "posicionar", o toque só devolve a posição (não abre pontos). */
    void setPlacing(boolean on) {
        placing = on;
        invalidate();
    }

    private int nearestNode(float tx, float ty) {
        float best = Ui.dp(getContext(), 24);
        int idx = -1;
        for (int i = 0; i < nodes.size(); i++) {
            SignalMaps.Node n = nodes.get(i);
            float x = area.left + n.x * area.width(), y = area.top + n.y * area.height();
            float d = (float) Math.hypot(x - tx, y - ty);
            if (d < best) { best = d; idx = i; }
        }
        return idx;
    }

    void setData(Bitmap plan, List<SignalMaps.Point> points) {
        this.plan = plan;
        pts.clear();
        pts.addAll(points);
        heat = null;
        requestLayout();
        invalidate();
    }

    /** Marca o lugar que está sendo medido (anel piscando). */
    void setPending(float x, float y) {
        pending = x;
        pendingY = y;
        invalidate();
    }

    /** Proporção altura/largura da planta (grade em branco = 4:3 em pé). */
    float aspect() {
        if (plan != null && plan.getWidth() > 0) return plan.getHeight() / (float) plan.getWidth();
        return 1.25f;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        int h = Math.round(w * Math.min(1.6f, Math.max(0.5f, aspect())));
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        heat = null;
    }

    private int nearest(float px, float py) {
        int best = -1;
        float bd = Ui.dp(getContext(), 28);
        for (int i = 0; i < pts.size(); i++) {
            SignalMaps.Point p = pts.get(i);
            float x = area.left + p.x * area.width(), y = area.top + p.y * area.height();
            float d = (float) Math.hypot(x - px, y - py);
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        return best;
    }

    private static int lerp(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        return Color.rgb(
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    /** dBm → cor contínua: vermelho (-85) → laranja (-75) → amarelo (-67) → verde (-55). */
    static int heatColor(double rssi) {
        int red = Ui.ERR, orange = Ui.TER, yellow = Color.parseColor("#C9D86A"), green = Ui.GOOD;
        if (rssi <= -85) return red;
        if (rssi <= -75) return lerp(red, orange, (float) ((rssi + 85) / 10));
        if (rssi <= -67) return lerp(orange, yellow, (float) ((rssi + 75) / 8));
        if (rssi <= -55) return lerp(yellow, green, (float) ((rssi + 67) / 12));
        return green;
    }

    private void buildHeat() {
        int gw = Math.max(8, Math.round(area.width() / Ui.dp(getContext(), 6)));
        int gh = Math.max(8, Math.round(area.height() / Ui.dp(getContext(), 6)));
        heat = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888);
        if (pts.isEmpty()) return;
        float asp = area.height() / Math.max(1f, area.width());
        int[] px = new int[gw * gh];
        for (int j = 0; j < gh; j++) {
            float ny = (j + 0.5f) / gh;
            for (int i = 0; i < gw; i++) {
                float nx = (i + 0.5f) / gw;
                double sw = 0, sv = 0, dmin = 9;
                for (SignalMaps.Point p : pts) {
                    double dx = nx - p.x, dy = (ny - p.y) * asp;
                    double d2 = dx * dx + dy * dy;
                    dmin = Math.min(dmin, Math.sqrt(d2));
                    double w = 1.0 / (d2 * d2 + 1e-6);
                    sw += w;
                    sv += w * p.rssi;
                }
                double v = sv / sw;
                // some longe dos pontos medidos: não inventa sinal onde ninguém mediu
                double a = Math.max(0, Math.min(1, 1.0 - (dmin - 0.08) / 0.30));
                int col = heatColor(v);
                px[j * gw + i] = Color.argb((int) Math.round(150 * a), Color.red(col), Color.green(col), Color.blue(col));
            }
        }
        heat.setPixels(px, 0, gw, 0, 0, gw, gh);
    }

    @Override
    protected void onDraw(Canvas cv) {
        Context c = getContext();
        float w = getWidth(), h = getHeight();
        area.set(0, 0, w, h);
        // fundo / planta
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(plan != null ? Color.WHITE : Ui.S1);
        float r = Ui.dp(c, 24);
        cv.drawRoundRect(area, r, r, paint);
        if (plan != null) {
            float s = Math.min(w / plan.getWidth(), h / plan.getHeight());
            float iw = plan.getWidth() * s, ih = plan.getHeight() * s;
            area.set((w - iw) / 2, (h - ih) / 2, (w + iw) / 2, (h + ih) / 2);
            cv.drawBitmap(plan, null, area, heatPaint);
        } else {
            paint.setColor(Ui.S3);
            paint.setStrokeWidth(Ui.dp(c, 1));
            float step = w / 10f;
            for (float x = step; x < w; x += step) cv.drawLine(x, 0, x, h, paint);
            for (float y = step; y < h; y += step) cv.drawLine(0, y, w, y, paint);
        }
        // mancha
        if (heat == null || heat.isRecycled()) buildHeat();
        if (heat != null) cv.drawBitmap(heat, null, area, heatPaint);
        // pontos
        text.setTextSize(Ui.dp(c, 11));
        float pr = Ui.dp(c, 9);
        for (SignalMaps.Point p : pts) {
            float x = area.left + p.x * area.width(), y = area.top + p.y * area.height();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(heatColor(p.rssi));
            cv.drawCircle(x, y, pr, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(c, 2));
            paint.setColor(Color.parseColor("#0F1514"));
            cv.drawCircle(x, y, pr, paint);
            String lab = (p.label == null || p.label.isEmpty() ? "" : p.label + " ") + p.rssi;
            float tw = text.measureText(lab) + Ui.dp(c, 10);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(200, 15, 21, 20));
            RectF lb = new RectF(x - tw / 2, y + pr + Ui.dp(c, 3), x + tw / 2, y + pr + Ui.dp(c, 19));
            cv.drawRoundRect(lb, Ui.dp(c, 8), Ui.dp(c, 8), paint);
            text.setColor(Color.WHITE);
            cv.drawText(lab, x, lb.bottom - Ui.dp(c, 4.5f), text);
        }
        // pontos do mesh
        float s2 = Ui.dp(c, 15);
        for (SignalMaps.Node n : nodes) {
            float x = area.left + n.x * area.width(), y = area.top + n.y * area.height();
            RectF box = new RectF(x - s2, y - s2, x + s2, y + s2);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.PRI);
            cv.drawRoundRect(box, Ui.dp(c, 9), Ui.dp(c, 9), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(c, 2.5f));
            paint.setColor(Color.parseColor("#0F1514"));
            cv.drawRoundRect(box, Ui.dp(c, 9), Ui.dp(c, 9), paint);
            // símbolo de Wi-Fi (3 arcos + ponto)
            paint.setColor(Ui.ON_PRI);
            paint.setStrokeWidth(Ui.dp(c, 1.8f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            float cy = y + Ui.dp(c, 5);
            for (int k = 1; k <= 3; k++) {
                float rr = Ui.dp(c, 3.2f) * k;
                cv.drawArc(new RectF(x - rr, cy - rr, x + rr, cy + rr), 225, 90, false, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            cv.drawCircle(x, cy, Ui.dp(c, 1.6f), paint);
            String lab = n.name;
            float tw = text.measureText(lab) + Ui.dp(c, 12);
            paint.setColor(Ui.PRI_C);
            RectF lb = new RectF(x - tw / 2, y - s2 - Ui.dp(c, 20), x + tw / 2, y - s2 - Ui.dp(c, 3));
            cv.drawRoundRect(lb, Ui.dp(c, 8), Ui.dp(c, 8), paint);
            text.setColor(Ui.ON_PRI_C);
            cv.drawText(lab, x, lb.bottom - Ui.dp(c, 4.5f), text);
        }
        if (placing) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(c, 3));
            paint.setColor(Ui.PRI);
            cv.drawRoundRect(new RectF(Ui.dp(c, 1.5f), Ui.dp(c, 1.5f), w - Ui.dp(c, 1.5f), h - Ui.dp(c, 1.5f)),
                    r, r, paint);
        }
        if (pending >= 0) {
            float x = area.left + pending * area.width(), y = area.top + pendingY * area.height();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(c, 3));
            paint.setColor(Ui.PRI);
            cv.drawCircle(x, y, Ui.dp(c, 16), paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        return gd.onTouchEvent(e) || super.onTouchEvent(e);
    }
}
