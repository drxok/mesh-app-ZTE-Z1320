package com.drxok.meshzte;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Mapas de sinal guardados no celular (maps.json + fotos das plantas). */
final class SignalMaps {

    static class Point {
        float x, y;          // 0..1 dentro da planta
        int rssi;            // dBm (média)
        int link;            // Mbps
        String band = "";    // "2.4 GHz" / "5 GHz"
        String node = "";    // ponto do mesh
        String label = "";   // cômodo
        long time;
    }

    /** Onde fica cada ponto do mesh na planta. */
    static class Node {
        String name = "";
        float x, y;
    }

    static class Map {
        String id, name, img = "";
        long created;
        List<Point> points = new ArrayList<>();
        List<Node> nodes = new ArrayList<>();
    }

    private SignalMaps() {}

    private static File file(Context c) {
        return new File(c.getFilesDir(), "maps.json");
    }

    static synchronized List<Map> load(Context c) {
        List<Map> out = new ArrayList<>();
        try {
            File f = file(c);
            if (!f.exists()) return out;
            byte[] b = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int off = 0, n;
                while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            }
            JSONArray a = new JSONArray(new String(b, StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Map m = new Map();
                m.id = o.optString("id");
                m.name = o.optString("name");
                m.img = o.optString("img");
                m.created = o.optLong("created");
                JSONArray ps = o.optJSONArray("points");
                if (ps != null) {
                    for (int k = 0; k < ps.length(); k++) {
                        JSONObject p = ps.getJSONObject(k);
                        Point pt = new Point();
                        pt.x = (float) p.optDouble("x");
                        pt.y = (float) p.optDouble("y");
                        pt.rssi = p.optInt("rssi");
                        pt.link = p.optInt("link");
                        pt.band = p.optString("band");
                        pt.node = p.optString("node");
                        pt.label = p.optString("label");
                        pt.time = p.optLong("time");
                        m.points.add(pt);
                    }
                }
                JSONArray ns = o.optJSONArray("nodes");
                if (ns != null) {
                    for (int k = 0; k < ns.length(); k++) {
                        JSONObject p = ns.getJSONObject(k);
                        Node nd = new Node();
                        nd.name = p.optString("name");
                        nd.x = (float) p.optDouble("x");
                        nd.y = (float) p.optDouble("y");
                        m.nodes.add(nd);
                    }
                }
                out.add(m);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static synchronized void save(Context c, List<Map> maps) {
        try {
            JSONArray a = new JSONArray();
            for (Map m : maps) {
                JSONObject o = new JSONObject();
                o.put("id", m.id);
                o.put("name", m.name);
                o.put("img", m.img);
                o.put("created", m.created);
                JSONArray ps = new JSONArray();
                for (Point p : m.points) {
                    JSONObject j = new JSONObject();
                    j.put("x", p.x);
                    j.put("y", p.y);
                    j.put("rssi", p.rssi);
                    j.put("link", p.link);
                    j.put("band", p.band);
                    j.put("node", p.node);
                    j.put("label", p.label);
                    j.put("time", p.time);
                    ps.put(j);
                }
                o.put("points", ps);
                JSONArray ns = new JSONArray();
                for (Node nd : m.nodes) {
                    JSONObject j = new JSONObject();
                    j.put("name", nd.name);
                    j.put("x", nd.x);
                    j.put("y", nd.y);
                    ns.put(j);
                }
                o.put("nodes", ns);
                a.put(o);
            }
            try (FileOutputStream out = new FileOutputStream(file(c))) {
                out.write(a.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) { }
    }

    static Map find(List<Map> maps, String id) {
        for (Map m : maps) if (m.id.equals(id)) return m;
        return null;
    }

    /** Copia a foto escolhida para o app, reduzida (lado maior até 1600 px). */
    static String importImage(Context c, Uri uri, String id) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, o);
        }
        int max = Math.max(o.outWidth, o.outHeight), sample = 1;
        while (max / sample > 1600) sample *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample;
        Bitmap b;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            b = BitmapFactory.decodeStream(in, null, o2);
        }
        if (b == null) throw new Exception("imagem inválida");
        String name = "planta_" + id + ".jpg";
        try (FileOutputStream out = new FileOutputStream(new File(c.getFilesDir(), name))) {
            b.compress(Bitmap.CompressFormat.JPEG, 88, out);
        }
        return name;
    }

    static Bitmap loadImage(Context c, String name) {
        if (name == null || name.isEmpty()) return null;
        File f = new File(c.getFilesDir(), name);
        return f.exists() ? BitmapFactory.decodeFile(f.getAbsolutePath()) : null;
    }

    static String quality(int rssi) {
        if (rssi >= -60) return "Ótimo";
        if (rssi >= -67) return "Bom";
        if (rssi >= -75) return "Regular";
        return "Fraco";
    }

    static int color(int rssi) {
        if (rssi >= -60) return Ui.GOOD;
        if (rssi >= -67) return android.graphics.Color.parseColor("#C9D86A");
        if (rssi >= -75) return Ui.TER;
        return Ui.ERR;
    }
}
