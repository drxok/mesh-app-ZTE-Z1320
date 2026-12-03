package com.drxok.meshzte;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Widget da tela inicial: internet, nº de aparelhos e canais do Z1320. */
public class MeshWidget extends AppWidgetProvider {

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int id : ids) m.updateAppWidget(id, build(c));
    }

    @Override
    public void onEnabled(Context c) {
        // widget colocado: liga a checagem em segundo plano se ainda estiver desligada
        SharedPreferences p = Store.prefs(c);
        if (!p.getBoolean("mon_on", false) && p.getString("pass", null) != null) {
            p.edit().putBoolean("mon_on", true).apply();
            Monitor.schedule(c);
        }
    }

    static void refreshAll(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, MeshWidget.class));
        if (ids == null || ids.length == 0) return;
        RemoteViews v = build(c);
        for (int id : ids) m.updateAppWidget(id, v);
    }

    static RemoteViews build(Context c) {
        SharedPreferences p = Store.prefs(c);
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        long t = p.getLong("w_time", 0);
        if (t == 0) {
            v.setTextViewText(R.id.w_title, "Mesh ZTE");
            v.setTextViewText(R.id.w_sub, "Abra o app uma vez");
            v.setTextViewText(R.id.w_devices, "—");
            v.setTextViewText(R.id.w_ch, "");
        } else {
            boolean ok = p.getBoolean("w_ok", false);
            v.setTextViewText(R.id.w_title, ok ? "Internet ok" : "Sem internet");
            v.setTextColor(R.id.w_title, ok ? Ui.ON_PRI_C : Ui.ERR);
            v.setTextViewText(R.id.w_devices, String.valueOf(p.getInt("w_devices", 0)));
            String ch24 = p.getString("w_ch24", ""), ch5 = p.getString("w_ch5", "");
            v.setTextViewText(R.id.w_ch, ch24.isEmpty() ? "" : "Canais " + ch24 + " / " + ch5);
            v.setTextViewText(R.id.w_sub, "aparelhos · " + new SimpleDateFormat("HH:mm", Locale.US).format(new Date(t)));
        }
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.w_root, pi);
        return v;
    }
}
