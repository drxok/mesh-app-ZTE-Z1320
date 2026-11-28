package com.drxok.meshzte.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lê o XML "ajax_response_xml_root" do ZTE (pares ParaName/ParaValue). */
public final class Xml {

    private static final Pattern INSTANCE = Pattern.compile("<Instance>(.*?)</Instance>", Pattern.DOTALL);
    private static final Pattern PAIR = Pattern.compile(
            "<ParaName>(.*?)</ParaName>\\s*<ParaValue>(.*?)</ParaValue>", Pattern.DOTALL);

    private Xml() {}

    /** Instâncias de um objeto (ex.: OBJ_WLANAP_ID). O prefixo "OBJ_X." dos nomes é removido. */
    public static List<Map<String, String>> instances(String xml, String obj) {
        List<Map<String, String>> out = new ArrayList<>();
        if (xml == null) return out;
        Matcher block = Pattern.compile("<" + Pattern.quote(obj) + ">(.*?)</" + Pattern.quote(obj) + ">",
                Pattern.DOTALL).matcher(xml);
        String prefix = obj + ".";
        while (block.find()) {
            Matcher inst = INSTANCE.matcher(block.group(1));
            while (inst.find()) {
                Map<String, String> m = new LinkedHashMap<>();
                Matcher p = PAIR.matcher(inst.group(1));
                while (p.find()) {
                    String name = p.group(1);
                    if (name.startsWith(prefix)) name = name.substring(prefix.length());
                    m.put(name, unescape(p.group(2)));
                }
                out.add(m);
            }
        }
        return out;
    }

    public static Map<String, String> first(String xml, String obj) {
        List<Map<String, String>> l = instances(xml, obj);
        return l.isEmpty() ? new LinkedHashMap<>() : l.get(0);
    }

    /** Valor de uma tag simples (ex.: IF_ERRORSTR). */
    public static String tag(String xml, String tag) {
        if (xml == null) return null;
        Matcher m = Pattern.compile("<" + Pattern.quote(tag) + ">(.*?)</" + Pattern.quote(tag) + ">",
                Pattern.DOTALL).matcher(xml);
        return m.find() ? unescape(m.group(1)) : null;
    }

    public static String unescape(String s) {
        if (s == null || s.indexOf('&') < 0) return s;
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '&') {
                int semi = s.indexOf(';', i);
                if (semi > i && semi - i < 10) {
                    String ent = s.substring(i + 1, semi);
                    String rep = null;
                    switch (ent) {
                        case "amp": rep = "&"; break;
                        case "lt": rep = "<"; break;
                        case "gt": rep = ">"; break;
                        case "quot": rep = "\""; break;
                        case "apos": rep = "'"; break;
                        default:
                            try {
                                if (ent.startsWith("#x")) rep = String.valueOf((char) Integer.parseInt(ent.substring(2), 16));
                                else if (ent.startsWith("#")) rep = String.valueOf((char) Integer.parseInt(ent.substring(1)));
                            } catch (NumberFormatException ignored) { }
                    }
                    if (rep != null) {
                        sb.append(rep);
                        i = semi + 1;
                        continue;
                    }
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }
}
