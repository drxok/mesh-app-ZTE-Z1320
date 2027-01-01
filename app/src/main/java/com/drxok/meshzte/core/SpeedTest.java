package com.drxok.meshzte.core;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Teste de velocidade do celular usando os servidores da Cloudflare (speed.cloudflare.com). */
public final class SpeedTest {
    public interface Listener {
        void phase(String name);
        void live(double mbps);
    }

    public static final class Result {
        public double pingMs = -1, jitterMs = -1, downMbps = -1, upMbps = -1;
    }

    private static final String BASE = "https://speed.cloudflare.com";
    private final AtomicBoolean cancel = new AtomicBoolean(false);

    public void cancel() { cancel.set(true); }

    public Result run(Listener l) throws Exception {
        Result r = new Result();
        l.phase("Ping");
        ping(r);
        if (cancel.get()) throw new Exception("Cancelado");
        l.phase("Download");
        r.downMbps = transfer(true, 4, 10000, l);
        if (cancel.get()) throw new Exception("Cancelado");
        l.phase("Upload");
        r.upMbps = transfer(false, 3, 9000, l);
        return r;
    }

    private HttpURLConnection open(String path) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "MeshZTE");
        return c;
    }

    private void ping(Result r) throws Exception {
        List<Double> t = new ArrayList<>();
        for (int i = 0; i < 12 && !cancel.get(); i++) {
            long s = System.nanoTime();
            HttpURLConnection c = open("/__down?bytes=0");
            try (InputStream in = c.getInputStream()) {
                while (in.read() != -1) { }
            } finally {
                c.disconnect();
            }
            double ms = (System.nanoTime() - s) / 1e6;
            if (i >= 2) t.add(ms); // as 2 primeiras abrem a conexão (DNS, TLS)
        }
        if (t.isEmpty()) return;
        List<Double> sorted = new ArrayList<>(t);
        Collections.sort(sorted);
        r.pingMs = sorted.get(sorted.size() / 2);
        double j = 0;
        for (int i = 1; i < t.size(); i++) j += Math.abs(t.get(i) - t.get(i - 1));
        r.jitterMs = t.size() > 1 ? j / (t.size() - 1) : 0;
    }

    /** Vários fluxos ao mesmo tempo por alguns segundos; descarta o começo (aquecimento). */
    private double transfer(boolean down, int streams, long durMs, Listener l) throws Exception {
        AtomicLong bytes = new AtomicLong();
        AtomicBoolean stop = new AtomicBoolean(false);
        List<Thread> th = new ArrayList<>();
        final byte[] payload = new byte[2 * 1024 * 1024];
        new Random().nextBytes(payload);
        for (int i = 0; i < streams; i++) {
            Thread t = new Thread(() -> {
                byte[] buf = new byte[64 * 1024];
                while (!stop.get() && !cancel.get()) {
                    HttpURLConnection c = null;
                    try {
                        if (down) {
                            c = open("/__down?bytes=50000000");
                            try (InputStream in = c.getInputStream()) {
                                int n;
                                while (!stop.get() && !cancel.get() && (n = in.read(buf)) > 0) bytes.addAndGet(n);
                            }
                        } else {
                            c = open("/__up");
                            c.setDoOutput(true);
                            c.setRequestMethod("POST");
                            c.setFixedLengthStreamingMode(payload.length);
                            c.setRequestProperty("Content-Type", "application/octet-stream");
                            try (OutputStream out = c.getOutputStream()) {
                                int off = 0;
                                while (off < payload.length && !stop.get() && !cancel.get()) {
                                    int n = Math.min(64 * 1024, payload.length - off);
                                    out.write(payload, off, n);
                                    off += n;
                                    bytes.addAndGet(n);
                                }
                            }
                            if (!stop.get()) c.getResponseCode();
                        }
                    } catch (Exception e) {
                        try { Thread.sleep(200); } catch (InterruptedException ignored) { }
                    } finally {
                        if (c != null) c.disconnect();
                    }
                }
            });
            t.setDaemon(true);
            th.add(t);
            t.start();
        }
        long start = System.currentTimeMillis();
        long warm = 1500, warmBytes = 0, warmAt = 0;
        long lastB = 0, lastT = start;
        double best = 0;
        while (System.currentTimeMillis() - start < durMs && !cancel.get()) {
            Thread.sleep(250);
            long now = System.currentTimeMillis(), b = bytes.get();
            double inst = (b - lastB) * 8 / 1e6 / ((now - lastT) / 1000.0);
            lastB = b;
            lastT = now;
            if (warmAt == 0 && now - start >= warm) { warmAt = now; warmBytes = b; }
            double avg = warmAt > 0 && now > warmAt ? (b - warmBytes) * 8 / 1e6 / ((now - warmAt) / 1000.0) : inst;
            l.live(avg);
            best = avg;
        }
        stop.set(true);
        return best;
    }
}
