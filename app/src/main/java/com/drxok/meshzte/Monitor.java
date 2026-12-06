package com.drxok.meshzte;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import com.drxok.meshzte.core.ZteClient;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Checagem em segundo plano (JobScheduler): atualiza widget e histórico de consumo
 * e avisa quando aparece um aparelho novo na rede. Só roda em Wi-Fi.
 */
public class Monitor extends JobService {

    static final int JOB_ID = 1320;
    static final String CHANNEL = "novos_aparelhos";

    static boolean enabled(Context c) {
        return Store.prefs(c).getBoolean("mon_on", false);
    }

    static int intervalMin(Context c) {
        return Store.prefs(c).getInt("mon_min", 30);
    }

    static boolean alertsOn(Context c) {
        return Store.prefs(c).getBoolean("mon_alerts", true);
    }

    static void schedule(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        if (!enabled(c) || Store.prefs(c).getString("pass", null) == null) {
            js.cancel(JOB_ID);
            return;
        }
        long ms = Math.max(15, intervalMin(c)) * 60_000L;
        JobInfo info = new JobInfo.Builder(JOB_ID, new ComponentName(c, Monitor.class))
                .setPeriodic(ms)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPersisted(true)
                .build();
        js.schedule(info);
    }

    static void createChannel(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CHANNEL) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Aparelho novo na rede",
                NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("Avisa quando um aparelho desconhecido entra no Wi-Fi");
        nm.createNotificationChannel(ch);
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        final Context ctx = getApplicationContext();
        if (MainActivity.foreground) return false; // o app aberto já atualiza tudo
        if (!enabled(ctx)) return false;
        new Thread(() -> {
            try {
                runCheck(ctx);
            } catch (Throwable ignored) {
            } finally {
                jobFinished(params, false);
            }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }

    /** Faz a checagem completa. Pode ser chamado também de dentro do app. */
    static void runCheck(Context ctx) throws Exception {
        SharedPreferences p = Store.prefs(ctx);
        String pass = p.getString("pass", null);
        if (pass == null) return;
        ZteClient cl = new ZteClient(p.getString("host", "192.168.1.1"));
        cl.setCredentials(p.getString("user", ""), pass);
        try {
            cl.login();
            Map<String, String> wan = cl.wanStatus();
            String clients = cl.clientsJson();
            String nodes = cl.meshNodesJson();
            process(ctx, wan, clients, nodes, true);
        } finally {
            cl.logout();
        }
    }

    /** Usa os dados lidos (pelo job ou pelo app) para widget, histórico e avisos. */
    static void process(Context ctx, Map<String, String> wan, String clientsJson, String nodesJson, boolean notify) {
        if (wan != null) Store.recordWan(ctx, wan);
        int count = -1;
        List<String> macs = new ArrayList<>();
        Map<String, String> names = new java.util.HashMap<>();
        if (clientsJson != null) {
            try {
                JSONObject cd = new JSONObject(clientsJson).getJSONObject("clientsData");
                count = cd.optInt("MGET_INST_NUM", 0);
                Iterator<String> it = cd.keys();
                while (it.hasNext()) {
                    JSONObject o = cd.optJSONObject(it.next());
                    if (o == null) continue;
                    String m = o.optString("MacAddr").toLowerCase(Locale.US);
                    if (m.isEmpty()) continue;
                    macs.add(m);
                    names.put(m, o.optString("HostName"));
                }
            } catch (Exception ignored) { }
        }
        String ch24 = null, ch5 = null;
        if (nodesJson != null) {
            try {
                JSONObject ap = new JSONObject(nodesJson).getJSONObject("apData");
                Iterator<String> it = ap.keys();
                while (it.hasNext()) {
                    JSONObject n = ap.optJSONObject(it.next());
                    if (n != null && "controller".equals(n.optString("role"))) {
                        ch24 = n.optString("Channel0");
                        ch5 = n.optString("Channel1");
                    }
                }
            } catch (Exception ignored) { }
        }
        if (wan != null || count >= 0) {
            boolean ok = false;
            if (wan != null) {
                String ip = wan.get("IPAddress");
                ok = "ERROR_NONE".equals(wan.get("ConnError")) && ip != null && !ip.startsWith("0.");
            }
            SharedPreferences p = Store.prefs(ctx);
            Store.saveStatus(ctx, wan != null ? ok : p.getBoolean("w_ok", false),
                    count >= 0 ? count : p.getInt("w_devices", 0),
                    ch24 != null ? ch24 : p.getString("w_ch24", ""),
                    ch5 != null ? ch5 : p.getString("w_ch5", ""));
        }
        if (!macs.isEmpty()) {
            boolean first = !Store.knownInitialized(ctx);
            List<String> fresh = Store.addKnown(ctx, macs);
            if (!first && notify && alertsOn(ctx)) {
                for (String m : fresh) notifyNew(ctx, m, names.get(m));
            }
        }
    }

    private static void notifyNew(Context ctx, String mac, String name) {
        createChannel(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 33
                && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        Intent open = new Intent(ctx, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("open_mac", mac);
        PendingIntent pi = PendingIntent.getActivity(ctx, mac.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String title = "Aparelho novo no Wi-Fi";
        String text = (name == null || name.isEmpty() ? mac : name + " (" + mac + ")")
                + ". Toque para ver ou bloquear.";
        Notification n = new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_wifi)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(null, "Ver / bloquear", pi).build())
                .setAutoCancel(true)
                .build();
        nm.notify(mac.hashCode(), n);
    }
}
