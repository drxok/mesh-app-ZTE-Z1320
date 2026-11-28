package com.drxok.meshzte;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Pequenos construtores de tela (sem XML, sem bibliotecas). */
final class Ui {

    static final int BG = Color.parseColor("#111418");
    static final int CARD = Color.parseColor("#1C2128");
    static final int CARD2 = Color.parseColor("#232A33");
    static final int TEXT = Color.parseColor("#E8EAED");
    static final int MUTED = Color.parseColor("#9AA4B1");
    static final int ACCENT = Color.parseColor("#2BB6A8");
    static final int OK = Color.parseColor("#4CC37A");
    static final int WARN = Color.parseColor("#E8B04B");
    static final int BAD = Color.parseColor("#E8615B");

    private Ui() {}

    static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    static GradientDrawable round(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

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

    static LinearLayout card(Context c) {
        LinearLayout l = vbox(c);
        l.setBackground(round(c, CARD, 14));
        int p = dp(c, 14);
        l.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(c, 10));
        l.setLayoutParams(lp);
        return l;
    }

    static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    static TextView title(Context c, String s) {
        TextView t = text(c, s, 17, TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, 0, 0, dp(c, 6));
        return t;
    }

    static TextView section(Context c, String s) {
        TextView t = text(c, s.toUpperCase(), 12, ACCENT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(c, 4), dp(c, 8), 0, dp(c, 6));
        return t;
    }

    /** Linha "rótulo ........ valor". */
    static LinearLayout row(Context c, String label, String value) {
        return row(c, label, value, TEXT);
    }

    static LinearLayout row(Context c, String label, String value, int valueColor) {
        LinearLayout h = hbox(c);
        h.setPadding(0, dp(c, 3), 0, dp(c, 3));
        TextView l = text(c, label, 14, MUTED);
        h.addView(l, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = text(c, value == null || value.isEmpty() ? "—" : value, 14, valueColor);
        v.setGravity(Gravity.END);
        v.setTextIsSelectable(true);
        h.addView(v, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f));
        return h;
    }

    static Button button(Context c, String s, boolean primary) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTextColor(primary ? Color.parseColor("#0B1F1D") : TEXT);
        b.setBackground(round(c, primary ? ACCENT : CARD2, 10));
        int p = dp(c, 12);
        b.setPadding(p, 0, p, 0);
        b.setMinHeight(dp(c, 42));
        b.setMinimumHeight(dp(c, 42));
        return b;
    }

    static LinearLayout.LayoutParams weight(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(c, 42), 1f);
        lp.setMargins(dp(c, 3), dp(c, 8), dp(c, 3), 0);
        return lp;
    }

    static LinearLayout.LayoutParams full(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 42));
        lp.setMargins(0, dp(c, 8), 0, 0);
        return lp;
    }

    static EditText input(Context c, String hint, String value, boolean password) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setSingleLine(true);
        e.setBackground(round(c, CARD2, 10));
        int p = dp(c, 12);
        e.setPadding(p, p, p, p);
        e.setInputType(password
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(c, 4), 0, dp(c, 8));
        e.setLayoutParams(lp);
        return e;
    }

    static View space(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, dp)));
        return v;
    }

    static String uptime(String secs) {
        try {
            long s = Long.parseLong(secs.trim());
            long d = s / 86400, h = (s % 86400) / 3600, m = (s % 3600) / 60;
            if (d > 0) return d + "d " + h + "h " + m + "min";
            if (h > 0) return h + "h " + m + "min";
            return m + "min";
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
            return String.format(java.util.Locale.US, i == 0 ? "%.0f %s" : "%.1f %s", v, u[i]);
        } catch (Exception e) {
            return b;
        }
    }

    static int rssiColor(String rssi) {
        try {
            int r = Integer.parseInt(rssi.trim());
            if (r >= -60) return OK;
            if (r >= -72) return WARN;
            return BAD;
        } catch (Exception e) {
            return MUTED;
        }
    }
}
