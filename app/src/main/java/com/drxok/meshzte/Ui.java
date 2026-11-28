package com.drxok.meshzte;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** Tema Material 3 Expressive (escuro, base verde-água) feito à mão, sem bibliotecas. */
final class Ui {

    // ---- paleta (M3 tonal, semente #2BB6A8)
    static final int BG = Color.parseColor("#0F1514");
    static final int S1 = Color.parseColor("#1A2120");
    static final int S2 = Color.parseColor("#252B2A");
    static final int S3 = Color.parseColor("#2F3635");
    static final int S4 = Color.parseColor("#3F4947");
    static final int ON = Color.parseColor("#DDE4E2");
    static final int ONV = Color.parseColor("#BEC9C6");
    static final int OUTLINE = Color.parseColor("#899390");
    static final int PRI = Color.parseColor("#80D5C9");
    static final int ON_PRI = Color.parseColor("#003731");
    static final int PRI_C = Color.parseColor("#005048");
    static final int ON_PRI_C = Color.parseColor("#9CF2E5");
    static final int SEC_C = Color.parseColor("#334B47");
    static final int ON_SEC_C = Color.parseColor("#CCE8E2");
    static final int TER = Color.parseColor("#FFB59A");
    static final int TER_C = Color.parseColor("#6E2C14");
    static final int ON_TER_C = Color.parseColor("#FFDBCE");
    static final int ERR = Color.parseColor("#FFB4AB");
    static final int ON_ERR = Color.parseColor("#690005");
    static final int ERR_C = Color.parseColor("#93000A");
    static final int ON_ERR_C = Color.parseColor("#FFDAD6");
    static final int GOOD = Color.parseColor("#7FD99A");

    static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;

    private Ui() {}

    static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    static Typeface font(int weight) {
        if (Build.VERSION.SDK_INT >= 28) return Typeface.create(Typeface.SANS_SERIF, Math.min(1000, Math.max(1, weight)), false);
        if (weight >= 800) return Typeface.create("sans-serif-black", Typeface.NORMAL);
        if (weight >= 600) return Typeface.create("sans-serif", Typeface.BOLD);
        if (weight >= 500) return Typeface.create("sans-serif-medium", Typeface.NORMAL);
        return Typeface.create("sans-serif", Typeface.NORMAL);
    }

    // ---------------------------------------------------------------- formas

    /** Cantos em dp: superior-esq, superior-dir, inferior-dir, inferior-esq. */
    static GradientDrawable shape(Context c, int color, float tl, float tr, float br, float bl) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        float a = dp(c, tl), b = dp(c, tr), d = dp(c, br), e = dp(c, bl);
        g.setCornerRadii(new float[]{a, a, b, b, d, d, e, e});
        return g;
    }

    static GradientDrawable round(Context c, int color, float r) {
        return shape(c, color, r, r, r, r);
    }

    static GradientDrawable outlined(Context c, int stroke, float r, boolean dashed) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.TRANSPARENT);
        g.setCornerRadius(dp(c, r));
        if (dashed) g.setStroke(dp(c, 1.5f), stroke, dp(c, 6), dp(c, 4));
        else g.setStroke(dp(c, 1.5f), stroke);
        return g;
    }

    /** Fundo com efeito de toque. */
    static void bg(View v, Drawable d, int ripple) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), d, null));
    }

    static int alpha(int color, float a) {
        return Color.argb(Math.round(255 * a), Color.red(color), Color.green(color), Color.blue(color));
    }

    // ---------------------------------------------------------------- layout

    static LinearLayout vbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout hbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams lp(Context c, int w, int h, float topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(c, topDp);
        return p;
    }

    static LinearLayout.LayoutParams weighted(Context c, int hDp, float weight, float gapDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, hDp > 0 ? dp(c, hDp) : WRAP, weight);
        p.leftMargin = dp(c, gapDp / 2);
        p.rightMargin = dp(c, gapDp / 2);
        return p;
    }

    static View space(Context c, int h) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, h)));
        return v;
    }

    // ---------------------------------------------------------------- texto

    static TextView text(Context c, String s, float sp, int color, int weight) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(font(weight));
        t.setIncludeFontPadding(false);
        t.setLineSpacing(dp(c, 2), 1f);
        return t;
    }

    static TextView oneLine(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    /** Cabeçalho grande de cada tela: legenda + título + ação opcional. */
    static LinearLayout header(Context c, String caption, String title, View action) {
        LinearLayout h = hbox(c);
        h.setPadding(dp(c, 4), dp(c, 8), dp(c, 4), dp(c, 16));
        LinearLayout tt = vbox(c);
        tt.addView(oneLine(text(c, caption, 13, ONV, 400)));
        TextView big = oneLine(text(c, title, 34, ON, 750));
        big.setPadding(0, dp(c, 4), 0, 0);
        tt.addView(big);
        h.addView(tt, new LinearLayout.LayoutParams(0, WRAP, 1f));
        if (action != null) h.addView(action);
        return h;
    }

    /** Rótulo de grupo em caixa alta, cor primária. */
    static TextView groupLabel(Context c, String s) {
        TextView t = oneLine(text(c, s.toUpperCase(), 13, PRI, 700));
        t.setLetterSpacing(0.05f);
        t.setPadding(dp(c, 8), dp(c, 18), 0, dp(c, 8));
        return t;
    }

    static LinearLayout sectionTitle(Context c, String title, String right) {
        LinearLayout h = hbox(c);
        h.setPadding(dp(c, 6), dp(c, 22), dp(c, 6), dp(c, 10));
        h.addView(text(c, title, 18, ON, 700), new LinearLayout.LayoutParams(0, WRAP, 1f));
        if (right != null) h.addView(text(c, right, 13, ONV, 400));
        return h;
    }

    // ---------------------------------------------------------------- ícones

    static ImageView icon(Context c, int res, int color, int sizeDp) {
        ImageView iv = new ImageView(c);
        iv.setImageResource(res);
        iv.setImageTintList(ColorStateList.valueOf(color));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return iv;
    }

    /** Botão só com ícone. */
    static FrameLayout iconButton(Context c, int res, int bgColor, int fg, int sizeDp, float radius, String desc) {
        FrameLayout f = new FrameLayout(c);
        bg(f, round(c, bgColor, radius), alpha(fg, 0.2f));
        f.setClickable(true);
        f.setFocusable(true);
        f.setContentDescription(desc);
        f.addView(icon(c, res, fg, 22), new FrameLayout.LayoutParams(dp(c, 22), dp(c, 22), Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return f;
    }

    // ---------------------------------------------------------------- botões

    static final int FILLED = 0, TONAL = 1, OUTLINED = 2, DANGER = 3, ON_HERO = 4, HERO_OUTLINE = 5, NEUTRAL = 6, ERROR = 7;

    static TextView button(Context c, String s, int kind, float radius, int iconRes) {
        TextView b = text(c, s, 15, ON, 650);
        b.setGravity(Gravity.CENTER);
        b.setClickable(true);
        b.setFocusable(true);
        int fg;
        switch (kind) {
            case FILLED: fg = ON_PRI; bg(b, round(c, PRI, radius), alpha(ON_PRI, .2f)); break;
            case TONAL: fg = ON_SEC_C; bg(b, round(c, SEC_C, radius), alpha(ON_SEC_C, .2f)); break;
            case DANGER: fg = ON_ERR_C; bg(b, round(c, ERR_C, radius), alpha(ON_ERR_C, .2f)); break;
            case ERROR: fg = ON_ERR; bg(b, round(c, ERR, radius), alpha(ON_ERR, .2f)); break;
            case ON_HERO: fg = Color.parseColor("#00201C"); bg(b, round(c, ON_PRI_C, radius), alpha(ON_PRI, .2f)); break;
            case HERO_OUTLINE: fg = ON_PRI_C; bg(b, outlined(c, PRI, radius, false), alpha(PRI, .2f)); break;
            case NEUTRAL: fg = ON; bg(b, round(c, S4, radius), alpha(ON, .15f)); break;
            default: fg = ON; bg(b, outlined(c, OUTLINE, radius, false), alpha(ON, .15f)); break;
        }
        b.setTextColor(fg);
        if (kind == FILLED || kind == ON_HERO || kind == DANGER || kind == ERROR) b.setTypeface(font(750));
        if (iconRes != 0) {
            Drawable d = c.getDrawable(iconRes);
            if (d != null) {
                d = d.mutate();
                d.setTint(fg);
                d.setBounds(0, 0, dp(c, 20), dp(c, 20));
                b.setCompoundDrawables(d, null, null, null);
                b.setCompoundDrawablePadding(dp(c, 8));
            }
        }
        b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        return b;
    }

    /** Chip arredondado estático. */
    static TextView chip(Context c, String s, int bgColor, int fg) {
        TextView t = oneLine(text(c, s, 13, fg, 650));
        t.setBackground(round(c, bgColor, 999));
        t.setPadding(dp(c, 12), dp(c, 7), dp(c, 12), dp(c, 7));
        return t;
    }

    /** Chip pequeno de canal: "2.4 GHz · 9". */
    static TextView smallChip(Context c, String s, int bgColor, int fg) {
        TextView t = oneLine(text(c, s, 12, fg, 650));
        t.setBackground(round(c, bgColor, 999));
        t.setPadding(dp(c, 10), dp(c, 5), dp(c, 10), dp(c, 5));
        return t;
    }

    static TextView outlineChip(Context c, String s, int stroke, int fg) {
        TextView t = oneLine(text(c, s, 13, fg, 500));
        t.setBackground(outlined(c, stroke, 999, false));
        t.setPadding(dp(c, 12), dp(c, 7), dp(c, 12), dp(c, 7));
        return t;
    }

    /** Chip de filtro (selecionável). */
    static TextView filterChip(Context c, String s, boolean selected) {
        TextView t = oneLine(text(c, (selected ? "✓ " : "") + s, 13, selected ? ON_SEC_C : ON, selected ? 650 : 500));
        t.setGravity(Gravity.CENTER);
        bg(t, selected ? round(c, SEC_C, 12) : outlined(c, OUTLINE, 12, false), alpha(ON, .15f));
        t.setPadding(dp(c, 11), 0, dp(c, 11), 0);
        t.setClickable(true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(c, 36));
        p.rightMargin = dp(c, 6);
        t.setLayoutParams(p);
        return t;
    }

    // ---------------------------------------------------------------- cartões e listas

    static LinearLayout card(Context c, int color, float radius, float padDp) {
        LinearLayout l = vbox(c);
        l.setBackground(round(c, color, radius));
        int p = dp(c, padDp);
        l.setPadding(p, p, p, p);
        return l;
    }

    /** Linha de lista: avatar com letra, título, subtítulo e elemento à direita. */
    static LinearLayout listRow(Context c, String letter, boolean squareAvatar, int avBg, int avFg,
                                String title, String subtitle, View trailing) {
        return listRow(c, letter, squareAvatar, avBg, avFg, title, subtitle, trailing, null);
    }

    static LinearLayout listRow(Context c, String letter, boolean squareAvatar, int avBg, int avFg,
                                String title, String subtitle, View trailing, View below) {
        LinearLayout row = hbox(c);
        row.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        if (letter != null) {
            TextView av = text(c, letter, 15, avFg, 800);
            av.setGravity(Gravity.CENTER);
            av.setBackground(round(c, avBg, squareAvatar ? 14 : 21));
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(c, 42), dp(c, 42));
            ap.rightMargin = dp(c, 14);
            row.addView(av, ap);
        }
        LinearLayout tx = vbox(c);
        tx.setPadding(0, 0, dp(c, 8), 0);
        tx.addView(oneLine(text(c, title, 16, ON, 650)));
        if (subtitle != null) {
            TextView s = oneLine(text(c, subtitle, 13, ONV, 400));
            s.setPadding(0, dp(c, 4), 0, 0);
            tx.addView(s);
        }
        if (below != null) {
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(WRAP, WRAP);
            bp.topMargin = dp(c, 8);
            tx.addView(below, bp);
        }
        row.addView(tx, new LinearLayout.LayoutParams(0, WRAP, 1f));
        if (trailing != null) row.addView(trailing);
        return row;
    }

    /** Agrupa linhas com cantos "segmentados" do M3 Expressive (24 nas pontas, 6 no meio). */
    static LinearLayout group(Context c, List<? extends View> rows, int color) {
        LinearLayout g = vbox(c);
        int n = rows.size();
        for (int i = 0; i < n; i++) {
            View r = rows.get(i);
            float top = i == 0 ? 24 : 6, bottom = i == n - 1 ? 24 : 6;
            bg(r, shape(c, color, top, top, bottom, bottom), alpha(ON, .12f));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
            if (i > 0) p.topMargin = dp(c, 3);
            g.addView(r, p);
        }
        return g;
    }

    /** Interruptor no estilo M3 (só visual; o clique fica na linha). */
    static FrameLayout toggle(Context c, boolean on) {
        FrameLayout track = new FrameLayout(c);
        track.setBackground(on ? round(c, PRI, 16) : outlined(c, OUTLINE, 16, false));
        View thumb = new View(c);
        int s = dp(c, on ? 24 : 16);
        thumb.setBackground(round(c, on ? ON_PRI : OUTLINE, 12));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(s, s,
                Gravity.CENTER_VERTICAL | (on ? Gravity.END : Gravity.START));
        p.leftMargin = dp(c, on ? 0 : 7);
        p.rightMargin = dp(c, on ? 4 : 0);
        track.addView(thumb, p);
        track.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 52), dp(c, 32)));
        return track;
    }

    static EditText input(Context c, String hint, String value, boolean password) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setTextColor(ON);
        e.setHintTextColor(OUTLINE);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        e.setTypeface(font(500));
        e.setSingleLine(true);
        e.setBackground(round(c, S2, 28));
        e.setPadding(dp(c, 20), 0, dp(c, 20), 0);
        e.setInputType(password
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setOnFocusChangeListener((v, has) -> {
            GradientDrawable d = round(c, S2, 28);
            if (has) d.setStroke(dp(c, 2), PRI);
            v.setBackground(d);
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, dp(c, 56));
        p.bottomMargin = dp(c, 14);
        e.setLayoutParams(p);
        return e;
    }

    static TextView fieldLabel(Context c, String s) {
        TextView t = text(c, s, 13, ONV, 400);
        t.setPadding(dp(c, 16), 0, 0, dp(c, 6));
        return t;
    }

    // ---------------------------------------------------------------- selo "recortado" (forma cookie)

    static class Scallop extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Scallop(Context c, int color) {
            super(c);
            fill.setColor(color);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f;
            float ro = Math.min(w, h) / 2f, ri = ro * 0.86f;
            int n = 12;
            path.reset();
            for (int i = 0; i < n * 2; i++) {
                double a = Math.PI * i / n - Math.PI / 2;
                float r = (i % 2 == 0) ? ro : ri;
                float x = cx + (float) (Math.cos(a) * r), y = cy + (float) (Math.sin(a) * r);
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            path.close();
            cv.drawPath(path, fill);
        }
    }

    /** Selo com ícone no meio. */
    static FrameLayout badge(Context c, int color, int iconRes, int iconColor, int sizeDp) {
        FrameLayout f = new FrameLayout(c);
        f.addView(new Scallop(c, color), new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        int is = Math.round(sizeDp * 0.46f);
        f.addView(icon(c, iconRes, iconColor, is), new FrameLayout.LayoutParams(dp(c, is), dp(c, is), Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return f;
    }

    // ---------------------------------------------------------------- formatação

    static String uptime(String secs) {
        try {
            long s = Long.parseLong(secs.trim());
            long d = s / 86400, h = (s % 86400) / 3600, m = (s % 3600) / 60;
            if (d > 0) return d + " d " + h + " h";
            if (h > 0) return h + " h " + m + " min";
            return m + " min";
        } catch (Exception e) {
            return secs;
        }
    }

    static String bytes(String b) {
        try {
            double v = Double.parseDouble(b.trim());
            String[] u = {"B", "KB", "MB", "GB", "TB"};
            int i = 0;
            while (v >= 1024 && i < u.length - 1) {
                v /= 1024;
                i++;
            }
            String s = String.format(java.util.Locale.US, (i == 0 || v >= 100) ? "%.0f" : "%.1f", v);
            return s.replace('.', ',') + " " + u[i];
        } catch (Exception e) {
            return b;
        }
    }

    static int rssiColor(String rssi) {
        try {
            int r = Integer.parseInt(rssi.trim());
            if (r >= -60) return GOOD;
            if (r >= -70) return TER;
            return ERR;
        } catch (Exception e) {
            return ONV;
        }
    }
}
