package com.drxok.meshzte;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Dados guardados no celular: histórico de consumo, aparelhos conhecidos, status do widget. */
final class Store {

    private Store() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("mesh", Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------ histórico de consumo

    private static File histFile(Context c) {
        return new File(c.getFilesDir(), "consumo.json");
    }

    private static synchronized JSONArray readHist(Context c) {
        try {
            File f = histFile(c);
            if (!f.exists()) return new JSONArray();
            byte[] b = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int off = 0, n;
                while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            }
            return new JSONArray(new String(b, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static synchronized void writeHist(Context c, JSONArray a) {
        try (FileOutputStream out = new FileOutputStream(histFile(c))) {
            out.write(a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }

    /**
     * Guarda uma amostra dos contadores da WAN. Cada dia acumula a diferença entre amostras;
     * se o contador zerar (mesh reiniciou), conta o valor novo a partir do zero.
     * Formato: [{"d":"2026-12-03","rx":bytes,"tx":bytes}, ..., {"last":{"rx":..,"tx":..}}]
     */
    static synchronized void recordWan(Context c, Map<String, String> wan) {
        long rx, tx;
        try {
            rx = Long.parseLong(wan.get("eth.BytesReceived").trim());
            tx = Long.parseLong(wan.get("eth.BytesSent").trim());
        } catch (Exception e) {
            return;
        }
        SharedPreferences p = prefs(c);
        long lastRx = p.getLong("hist_last_rx", -1), lastTx = p.getLong("hist_last_tx", -1);
        p.edit().putLong("hist_last_rx", rx).putLong("hist_last_tx", tx).apply();
        if (lastRx < 0) return; // primeira amostra: só referência
        long dRx = rx >= lastRx ? rx - lastRx : rx;
        long dTx = tx >= lastTx ? tx - lastTx : tx;
        if (dRx == 0 && dTx == 0) return;
        String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().getTime());
        JSONArray a = readHist(c);
        try {
            JSONObject last = a.length() > 0 ? a.getJSONObject(a.length() - 1) : null;
            if (last != null && day.equals(last.optString("d"))) {
                last.put("rx", last.optLong("rx") + dRx);
                last.put("tx", last.optLong("tx") + dTx);
            } else {
                JSONObject o = new JSONObject();
                o.put("d", day);
                o.put("rx", dRx);
                o.put("tx", dTx);
                a.put(o);
            }
            while (a.length() > 120) a.remove(0);
        } catch (Exception ignored) { }
        writeHist(c, a);
    }

    /** Últimos N dias (inclui dias sem dado como zero). valor[0]=download, [1]=upload. */
    static LinkedHashMap<String, long[]> lastDays(Context c, int n) {
        Map<String, long[]> byDay = new LinkedHashMap<>();
        JSONArray a = readHist(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) byDay.put(o.optString("d"), new long[]{o.optLong("rx"), o.optLong("tx")});
        }
        LinkedHashMap<String, long[]> out = new LinkedHashMap<>();
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, -(n - 1));
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        for (int i = 0; i < n; i++) {
            String d = f.format(cal.getTime());
            long[] v = byDay.get(d);
            out.put(d, v != null ? v : new long[]{0, 0});
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        return out;
    }

    static boolean hasHistory(Context c) {
        return readHist(c).length() > 0;
    }

    // ------------------------------------------------------------ aparelhos conhecidos

    static Set<String> known(Context c) {
        return new HashSet<>(prefs(c).getStringSet("known_macs", new HashSet<>()));
    }

    static boolean knownInitialized(Context c) {
        return prefs(c).getBoolean("known_init", false);
    }

    /** Marca aparelhos como conhecidos; devolve os que eram novos. */
    static List<String> addKnown(Context c, List<String> macs) {
        Set<String> k = known(c);
        List<String> fresh = new ArrayList<>();
        for (String m : macs) {
            String mm = m.toLowerCase(Locale.US);
            if (k.add(mm)) fresh.add(mm);
        }
        prefs(c).edit().putStringSet("known_macs", k).putBoolean("known_init", true).apply();
        return fresh;
    }

    // ------------------------------------------------------------ widget

    static void saveStatus(Context c, boolean internetOk, int devices, String ch24, String ch5) {
        prefs(c).edit()
                .putBoolean("w_ok", internetOk)
                .putInt("w_devices", devices)
                .putString("w_ch24", ch24 == null ? "" : ch24)
                .putString("w_ch5", ch5 == null ? "" : ch5)
                .putLong("w_time", System.currentTimeMillis())
                .apply();
        MeshWidget.refreshAll(c);
    }
}
