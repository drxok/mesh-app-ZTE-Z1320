package com.drxok.meshzte;

import android.net.wifi.ScanResult;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Calcula a ocupação de cada canal a partir das redes vizinhas que o celular enxerga
 * e sugere o melhor canal para 2.4 GHz e 5 GHz.
 */
final class ChannelAdvisor {

    static final int[] CH24 = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13};
    static final int[] CH5 = {36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128,
            132, 136, 140, 144, 149, 153, 157, 161, 165};
    /** Blocos de 80 MHz no 5 GHz sem DFS. */
    static final int[][] BLOCKS_NO_DFS_80 = {{36, 40, 44, 48}, {149, 153, 157, 161}};
    static final int[][] BLOCKS_NO_DFS_40 = {{36, 40}, {44, 48}, {149, 153}, {157, 161}};

    static class Result {
        Map<Integer, Double> score24 = new LinkedHashMap<>();
        Map<Integer, Double> score5 = new LinkedHashMap<>();
        Map<Integer, Integer> count24 = new LinkedHashMap<>();
        Map<Integer, Integer> count5 = new LinkedHashMap<>();
        int neighbors24, neighbors5, ignoredOwn;
        int best24, best5;
        String block5 = "";
    }

    private ChannelAdvisor() {}

    static int channelOf(int freq) {
        if (freq == 2484) return 14;
        if (freq >= 2412 && freq <= 2472) return (freq - 2407) / 5;
        if (freq >= 5000 && freq <= 5900) return (freq - 5000) / 5;
        return -1;
    }

    static boolean isDfs(int ch) {
        return ch >= 52 && ch <= 144;
    }

    /** Peso pela força do sinal: -40 dBm pesa ~60, -90 dBm pesa ~10. */
    private static double weight(int level) {
        return Math.max(1, Math.min(70, level + 100));
    }

    private static int widthMhz(ScanResult r) {
        switch (r.channelWidth) {
            case ScanResult.CHANNEL_WIDTH_40MHZ: return 40;
            case ScanResult.CHANNEL_WIDTH_80MHZ: return 80;
            case ScanResult.CHANNEL_WIDTH_160MHZ:
            case ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ: return 160;
            default: return 20;
        }
    }

    static Result analyze(List<ScanResult> scan, Set<String> ownSsids, Set<String> ownBssidPrefixes, String width5) {
        Result res = new Result();
        for (int c : CH24) {
            res.score24.put(c, 0.0);
            res.count24.put(c, 0);
        }
        for (int c : CH5) {
            res.score5.put(c, 0.0);
            res.count5.put(c, 0);
        }
        for (ScanResult r : scan) {
            String ssid = r.SSID == null ? "" : r.SSID;
            String bssid = r.BSSID == null ? "" : r.BSSID.toLowerCase();
            boolean own = ownSsids.contains(ssid);
            for (String p : ownBssidPrefixes) if (bssid.startsWith(p)) own = true;
            if (own) {
                res.ignoredOwn++;
                continue;
            }
            int ch = channelOf(r.frequency);
            if (ch < 0) continue;
            double w = weight(r.level);
            if (r.frequency < 3000) {
                res.neighbors24++;
                int wd = widthMhz(r);
                int center = ch;
                if (wd >= 40 && r.centerFreq0 > 0) {
                    int cc = channelOf(r.centerFreq0);
                    if (cc > 0) center = cc;
                }
                int half = wd >= 40 ? 6 : 4; // quantos canais de cada lado a rede "pisa"
                for (int c : CH24) {
                    int d = Math.abs(c - center);
                    if (d <= half) res.score24.put(c, res.score24.get(c) + w * (1.0 - d / (double) (half + 1)));
                }
                res.count24.put(ch, res.count24.containsKey(ch) ? res.count24.get(ch) + 1 : 1);
            } else {
                res.neighbors5++;
                int wd = widthMhz(r);
                List<Integer> occupied = new ArrayList<>();
                if (wd > 20 && r.centerFreq0 > 0) {
                    int lo = r.centerFreq0 - wd / 2 + 10, hi = r.centerFreq0 + wd / 2 - 10;
                    for (int f = lo; f <= hi; f += 20) occupied.add(channelOf(f));
                } else {
                    occupied.add(ch);
                }
                for (int c : occupied) {
                    if (res.score5.containsKey(c)) res.score5.put(c, res.score5.get(c) + w);
                }
                if (res.count5.containsKey(ch)) res.count5.put(ch, res.count5.get(ch) + 1);
            }
        }

        // 2.4 GHz: só 1, 6 ou 11 (não se sobrepõem)
        int best = 1;
        for (int c : new int[]{1, 6, 11}) if (res.score24.get(c) < res.score24.get(best)) best = c;
        res.best24 = best;

        // 5 GHz: melhor bloco sem DFS conforme a largura atual, depois o canal mais livre dentro dele
        int[][] blocks;
        if ("20MHz".equals(width5)) {
            blocks = new int[][]{{36}, {40}, {44}, {48}, {149}, {153}, {157}, {161}};
        } else if ("40MHz".equals(width5)) {
            blocks = BLOCKS_NO_DFS_40;
        } else {
            blocks = BLOCKS_NO_DFS_80;
        }
        int[] bestBlock = blocks[0];
        double bestSum = Double.MAX_VALUE;
        for (int[] b : blocks) {
            double s = 0;
            for (int c : b) s += res.score5.get(c);
            if (s < bestSum) {
                bestSum = s;
                bestBlock = b;
            }
        }
        int b5 = bestBlock[0];
        for (int c : bestBlock) if (res.score5.get(c) < res.score5.get(b5)) b5 = c;
        res.best5 = b5;
        res.block5 = bestBlock.length > 1 ? bestBlock[0] + "–" + bestBlock[bestBlock.length - 1] : "";
        return res;
    }

    static List<Integer> list(int[] a) {
        List<Integer> l = new ArrayList<>();
        for (int x : a) l.add(x);
        return l;
    }

    static boolean contains(int[] a, int v) {
        return Arrays.stream(a).anyMatch(x -> x == v);
    }
}
