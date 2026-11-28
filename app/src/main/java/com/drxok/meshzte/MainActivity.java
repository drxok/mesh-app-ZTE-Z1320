package com.drxok.meshzte;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.drxok.meshzte.core.ZteClient;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    interface Job<T> { T run() throws Exception; }
    interface Done<T> { void ok(T v); }

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private ZteClient client;

    private LinearLayout content;
    private ScrollView scroll;
    private TextView status;
    private ProgressBar progress;
    private final List<Button> tabs = new ArrayList<>();
    private int currentTab = 0;
    private int busy = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        prefs = getSharedPreferences("mesh", MODE_PRIVATE);
        if (prefs.getString("pass", null) != null) {
            client = new ZteClient(prefs.getString("host", "192.168.1.1"));
            client.setCredentials(prefs.getString("user", ""), prefs.getString("pass", ""));
            buildMain();
            showTab(0);
        } else {
            buildLogin(null);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        // sai da sessão ao fechar/minimizar: o mesh aceita poucas sessões ao mesmo tempo
        final ZteClient cl = client;
        if (cl != null && cl.isLoggedIn() && !isChangingConfigurations()) {
            bg.execute(cl::logout);
        }
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        if (client != null && content != null) showTab(currentTab);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bg.shutdown();
    }

    // ================================================================= execução

    /** Roda em segundo plano; se a sessão expirou, faz login de novo e repete uma vez. */
    private <T> void run(String msg, Job<T> job, Done<T> done) {
        setBusy(true, msg);
        bg.execute(() -> {
            Object result;
            boolean ok;
            try {
                if (!client.isLoggedIn()) client.login();
                T v;
                try {
                    v = job.run();
                } catch (ZteClient.SessionExpired e) {
                    client.login();
                    v = job.run();
                }
                result = v;
                ok = true;
            } catch (java.io.IOException e) {
                result = "Sem conexão com o mesh (" + e.getClass().getSimpleName() + "). "
                        + "Confira se está no Wi-Fi de casa.";
                ok = false;
            } catch (Exception e) {
                result = e.getMessage() == null ? e.toString() : e.getMessage();
                if (String.valueOf(result).contains("exceed_max_session")) {
                    result = "O mesh está com o limite de sessões abertas. Saia da página no PC (ou feche a aba), "
                            + "espere uns 5 minutos e toque em ↻.";
                }
                ok = false;
            }
            final Object r = result;
            final boolean good = ok;
            ui.post(() -> {
                if (isFinishing()) return;
                setBusy(false, null);
                if (good) {
                    @SuppressWarnings("unchecked") T t = (T) r;
                    try {
                        done.ok(t);
                    } catch (Exception e) {
                        error("Erro mostrando dados: " + e);
                    }
                } else {
                    error(String.valueOf(r));
                }
            });
        });
    }

    private void setBusy(boolean on, String msg) {
        busy += on ? 1 : -1;
        if (busy < 0) busy = 0;
        if (progress != null) progress.setVisibility(busy > 0 ? View.VISIBLE : View.GONE);
        if (status != null) {
            if (busy > 0 && msg != null) status.setText(msg);
            else if (busy == 0) status.setText(client != null ? client.getBase().replace("http://", "") : "");
        }
    }

    private void error(String m) {
        new AlertDialog.Builder(this)
                .setTitle("Ops")
                .setMessage(m)
                .setPositiveButton("OK", null)
                .show();
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_LONG).show();
    }

    private Context c() { return this; }

    // ================================================================= login

    private void buildLogin(String err) {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout box = Ui.vbox(this);
        int p = Ui.dp(this, 24);
        box.setPadding(p, Ui.dp(this, 56), p, p);
        sv.addView(box);

        TextView t = Ui.text(this, "Mesh ZTE", 28, Ui.TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(t);
        box.addView(Ui.text(this, "Z1320 · gerenciador local, sem nuvem", 14, Ui.MUTED));
        box.addView(Ui.space(this, 28));

        box.addView(Ui.text(this, "Endereço do mesh", 13, Ui.MUTED));
        EditText host = Ui.input(this, "192.168.1.1", prefs.getString("host", "192.168.1.1"), false);
        box.addView(host);
        box.addView(Ui.text(this, "Usuário (etiqueta: CLARO_XXXXXX)", 13, Ui.MUTED));
        EditText user = Ui.input(this, "CLARO_XXXXXX", prefs.getString("user", ""), false);
        box.addView(user);
        box.addView(Ui.text(this, "Senha de admin", 13, Ui.MUTED));
        EditText pass = Ui.input(this, "senha da etiqueta", "", true);
        box.addView(pass);
        CheckBox remember = new CheckBox(this);
        remember.setText("Lembrar neste celular");
        remember.setTextColor(Ui.TEXT);
        remember.setChecked(true);
        box.addView(remember);

        TextView errView = Ui.text(this, err == null ? "" : err, 14, Ui.BAD);
        errView.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        box.addView(errView);

        Button go = Ui.button(this, "Entrar", true);
        box.addView(go, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 48)));
        ProgressBar pb = new ProgressBar(this);
        pb.setVisibility(View.GONE);
        box.addView(pb);

        box.addView(Ui.space(this, 20));
        box.addView(Ui.text(this,
                "A senha fica salva só neste aparelho. O app conversa direto com o mesh pela rede de casa, "
                        + "igual à página 192.168.1.1. Ao entrar pelo app, a sessão aberta no navegador do PC pode cair.",
                12, Ui.MUTED));

        go.setOnClickListener(v -> {
            String h = host.getText().toString().trim();
            String u = user.getText().toString().trim();
            String pw = pass.getText().toString();
            if (h.isEmpty() || u.isEmpty() || pw.isEmpty()) {
                errView.setText("Preencha os três campos.");
                return;
            }
            go.setEnabled(false);
            pb.setVisibility(View.VISIBLE);
            errView.setText("");
            ZteClient cl = new ZteClient(h);
            cl.setCredentials(u, pw);
            bg.execute(() -> {
                String e = null;
                try {
                    cl.login();
                } catch (java.io.IOException ex) {
                    e = "Não consegui falar com " + h + ". Você está no Wi-Fi do mesh?";
                } catch (Exception ex) {
                    e = ex.getMessage();
                }
                final String fe = e;
                ui.post(() -> {
                    go.setEnabled(true);
                    pb.setVisibility(View.GONE);
                    if (fe != null) {
                        errView.setText(fe.contains("exceed_max_session")
                                ? "O mesh está com o limite de sessões abertas. Saia da página no PC (ou feche a aba) "
                                  + "e espere uns 5 minutos para as sessões antigas expirarem."
                                : fe);
                        return;
                    }
                    SharedPreferences.Editor ed = prefs.edit().putString("host", h).putString("user", u);
                    if (remember.isChecked()) ed.putString("pass", pw); else ed.remove("pass");
                    ed.apply();
                    client = cl;
                    buildMain();
                    showTab(0);
                });
            });
        });
        setContentView(sv);
    }

    // ================================================================= estrutura principal

    private void buildMain() {
        LinearLayout root = Ui.vbox(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout top = Ui.hbox(this);
        int p = Ui.dp(this, 16);
        top.setPadding(p, Ui.dp(this, 14), p, Ui.dp(this, 8));
        LinearLayout tt = Ui.vbox(this);
        TextView title = Ui.text(this, "Mesh ZTE", 22, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        tt.addView(title);
        status = Ui.text(this, client.getBase().replace("http://", ""), 12, Ui.MUTED);
        tt.addView(status);
        top.addView(tt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        progress = new ProgressBar(this);
        progress.setVisibility(View.GONE);
        top.addView(progress, new LinearLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28)));
        Button refresh = Ui.button(this, "↻", false);
        refresh.setOnClickListener(v -> showTab(currentTab));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 42));
        rp.setMargins(Ui.dp(this, 8), 0, 0, 0);
        top.addView(refresh, rp);
        root.addView(top);

        scroll = new ScrollView(this);
        content = Ui.vbox(this);
        content.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 16));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout nav = Ui.hbox(this);
        nav.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 8));
        nav.setBackgroundColor(Ui.CARD);
        String[] names = {"Início", "Aparelhos", "Wi-Fi", "Ajustes"};
        tabs.clear();
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Button b = Ui.button(this, names[i], false);
            b.setOnClickListener(v -> showTab(idx));
            tabs.add(b);
            nav.addView(b, Ui.weight(this));
        }
        root.addView(nav);
        setContentView(root);
    }

    private void showTab(int i) {
        currentTab = i;
        for (int k = 0; k < tabs.size(); k++) {
            Button b = tabs.get(k);
            boolean sel = k == i;
            b.setBackground(Ui.round(this, sel ? Ui.ACCENT : Ui.CARD2, 10));
            b.setTextColor(sel ? android.graphics.Color.parseColor("#0B1F1D") : Ui.TEXT);
        }
        content.removeAllViews();
        scroll.scrollTo(0, 0);
        switch (i) {
            case 0: loadHome(); break;
            case 1: loadClients(); break;
            case 2: loadWifi(); break;
            default: loadSettings(); break;
        }
    }

    // ================================================================= INÍCIO

    static class HomeData {
        Map<String, String> wan, dev, sntp;
        String nodes;
    }

    private void loadHome() {
        run("Lendo status…", () -> {
            HomeData d = new HomeData();
            d.wan = client.wanStatus();
            d.nodes = client.meshNodesJson();
            d.sntp = client.sntp();
            try {
                d.dev = client.deviceInfo();
            } catch (ZteClient.SessionExpired e) {
                throw e;
            } catch (Exception e) {
                d.dev = new HashMap<>();
            }
            return d;
        }, d -> {
            if (currentTab != 0) return;
            content.removeAllViews();

            // Internet
            content.addView(Ui.section(this, "Internet"));
            LinearLayout inet = Ui.card(this);
            String err = d.wan.get("ConnError");
            boolean up = "ERROR_NONE".equals(err) && d.wan.get("IPAddress") != null
                    && !d.wan.get("IPAddress").startsWith("0.");
            inet.addView(Ui.row(this, "Situação", up ? "Conectado" : ("Problema: " + err), up ? Ui.OK : Ui.BAD));
            inet.addView(Ui.row(this, "IP do mesh (WAN)", d.wan.get("IPAddress")));
            inet.addView(Ui.row(this, "DNS", join(d.wan.get("DNS1"), d.wan.get("DNS2"))));
            inet.addView(Ui.row(this, "Tipo", d.wan.get("WANCName") + " · " + d.wan.get("mode")));
            inet.addView(Ui.row(this, "Conectado há", Ui.uptime(nz(d.wan.get("UpTime")))));
            inet.addView(Ui.row(this, "Cabo WAN", nz(d.wan.get("eth.Status")) + " · " + nz(d.wan.get("eth.LinkSpeed")) + " Mbps"));
            inet.addView(Ui.row(this, "Recebido / enviado",
                    Ui.bytes(nz(d.wan.get("eth.BytesReceived"))) + " / " + Ui.bytes(nz(d.wan.get("eth.BytesSent")))));
            String ip = d.wan.get("IPAddress");
            if (ip != null && (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172."))) {
                TextView hint = Ui.text(this, "O mesh recebe um IP de rede local: ele está atrás de outro roteador "
                        + "(provavelmente o modem da operadora em " + nz(d.wan.get("DNS1")) + ").", 12, Ui.WARN);
                hint.setPadding(0, Ui.dp(this, 6), 0, 0);
                inet.addView(hint);
            }
            content.addView(inet);

            // Mesh
            content.addView(Ui.section(this, "Pontos do mesh"));
            try {
                JSONObject ap = new JSONObject(d.nodes).getJSONObject("apData");
                for (JSONObject n : instances(ap)) {
                    LinearLayout cd = Ui.card(this);
                    boolean ctrl = "controller".equals(n.optString("role"));
                    cd.addView(Ui.title(this, n.optString("DeviceName") + (ctrl ? "  ·  principal" : "")));
                    cd.addView(Ui.row(this, "Modelo", n.optString("ModelName")));
                    cd.addView(Ui.row(this, "IP", n.optString("IpAddr")));
                    String link = n.optString("AccessType");
                    if (!ctrl) {
                        String sp = n.optString("LinkSpeed");
                        cd.addView(Ui.row(this, "Ligação", ("ETH".equals(link) ? "Cabo" : link)
                                + (sp.isEmpty() || "0".equals(sp) ? "" : " · " + sp + " Mbps")));
                    }
                    cd.addView(Ui.row(this, "Canais", "2.4 GHz: " + n.optString("Channel0") + " · 5 GHz: " + n.optString("Channel1")));
                    cd.addView(Ui.row(this, "Firmware", n.optString("SoftwareVer")));
                    cd.addView(Ui.row(this, "MAC", n.optString("MacAddr")));
                    content.addView(cd);
                }
            } catch (Exception e) {
                content.addView(Ui.text(this, "Não consegui ler a topologia: " + e.getMessage(), 13, Ui.BAD));
            }

            // Hora
            content.addView(Ui.section(this, "Hora do mesh"));
            LinearLayout h = Ui.card(this);
            h.addView(Ui.row(this, "Data e hora", nz(d.sntp.get("CurrentLocalTime")).replace('T', ' ')));
            String sync = d.sntp.get("SynStatusCode");
            h.addView(Ui.row(this, "Sincronização (código)", sync == null ? "—" : sync));
            h.addView(Ui.row(this, "Servidor 1", d.sntp.get("NtpServer1")));
            content.addView(h);

            // Aparelho
            if (d.dev != null && !d.dev.isEmpty()) {
                content.addView(Ui.section(this, "Mesh principal"));
                LinearLayout dv = Ui.card(this);
                dv.addView(Ui.row(this, "Modelo", nz(d.dev.get("ManuFacturer")) + " " + nz(d.dev.get("ModelName"))));
                dv.addView(Ui.row(this, "Firmware", d.dev.get("SoftwareVer")));
                dv.addView(Ui.row(this, "Hardware", d.dev.get("HardwareVer")));
                dv.addView(Ui.row(this, "Série", d.dev.get("SerialNumber")));
                content.addView(dv);
            }
        });
    }

    // ================================================================= APARELHOS

    static class ClientsData {
        String clients, nodes;
        ZteClient.AclState acl;
    }

    private void loadClients() {
        run("Lendo aparelhos…", () -> {
            ClientsData d = new ClientsData();
            d.nodes = client.meshNodesJson();
            d.clients = client.clientsJson();
            try {
                d.acl = client.aclState();
            } catch (ZteClient.SessionExpired e) {
                throw e;
            } catch (Exception e) {
                d.acl = new ZteClient.AclState();
            }
            return d;
        }, d -> {
            if (currentTab != 1) return;
            content.removeAllViews();
            Map<String, String> nodeNames = new HashMap<>();
            try {
                for (JSONObject n : instances(new JSONObject(d.nodes).getJSONObject("apData"))) {
                    nodeNames.put(n.optString("instID"), n.optString("DeviceName"));
                }
            } catch (Exception ignored) { }

            List<JSONObject> list = new ArrayList<>();
            try {
                list = instances(new JSONObject(d.clients).getJSONObject("clientsData"));
            } catch (Exception e) {
                content.addView(Ui.text(this, "Não consegui ler a lista: " + e.getMessage(), 13, Ui.BAD));
            }
            Collections.sort(list, (a, b) -> a.optString("HostName").compareToIgnoreCase(b.optString("HostName")));

            content.addView(Ui.section(this, list.size() + " aparelhos conectados"));
            List<String> seen = new ArrayList<>();
            for (JSONObject cl : list) {
                String mac = cl.optString("MacAddr").toLowerCase(Locale.US);
                seen.add(mac);
                boolean blocked = d.acl.blockedMacs.contains(mac);
                LinearLayout cd = Ui.card(this);
                LinearLayout head = Ui.hbox(this);
                TextView name = Ui.title(this, cl.optString("HostName"));
                head.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                if (blocked) head.addView(Ui.text(this, "BLOQUEADO", 12, Ui.BAD));
                cd.addView(head);
                String band = band(cl.optString("AccessType"));
                String rssi = cl.optString("Rssi");
                cd.addView(Ui.row(this, "Conexão", band + ("Cabo".equals(band) || rssi.isEmpty() ? "" : " · " + rssi + " dBm"),
                        "Cabo".equals(band) ? Ui.TEXT : Ui.rssiColor(rssi)));
                cd.addView(Ui.row(this, "IP", cl.optString("IpAddr")));
                cd.addView(Ui.row(this, "MAC", mac));
                String parent = nodeNames.get(cl.optString("parent"));
                cd.addView(Ui.row(this, "Ligado em", parent != null ? parent : cl.optString("parent")));
                cd.addView(Ui.row(this, "Conectado há", Ui.uptime(cl.optString("AssocTime"))));
                cd.setOnClickListener(v -> clientMenu(cl.optString("HostName"), mac, blocked));
                content.addView(cd);
            }

            // bloqueados que não estão conectados
            List<String> others = new ArrayList<>();
            for (String m : d.acl.blockedMacs) if (!seen.contains(m)) others.add(m);
            if (!others.isEmpty()) {
                content.addView(Ui.section(this, "Bloqueados (fora da rede)"));
                for (String m : others) {
                    LinearLayout cd = Ui.card(this);
                    String nm = null;
                    for (ZteClient.AclRule r : d.acl.rules) if (m.equalsIgnoreCase(r.mac)) nm = r.name;
                    cd.addView(Ui.title(this, nm != null ? nm : m));
                    cd.addView(Ui.row(this, "MAC", m));
                    cd.setOnClickListener(v -> clientMenu(m, m, true));
                    content.addView(cd);
                }
            }
            content.addView(Ui.text(this, "Toque num aparelho para renomear ou bloquear.", 12, Ui.MUTED));
        });
    }

    private void clientMenu(String name, String mac, boolean blocked) {
        String[] opts = {"Renomear", blocked ? "Desbloquear" : "Bloquear no Wi-Fi", "Copiar MAC"};
        new AlertDialog.Builder(this)
                .setTitle(name)
                .setItems(opts, (dlg, which) -> {
                    if (which == 0) renameDialog(name, mac);
                    else if (which == 1) {
                        if (blocked) unblock(mac); else confirmBlock(name, mac);
                    } else {
                        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText("mac", mac));
                        toast("MAC copiado");
                    }
                })
                .show();
    }

    private void renameDialog(String name, String mac) {
        LinearLayout box = Ui.vbox(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        EditText e = Ui.input(this, "Nome", name.equals(mac) ? "" : name, false);
        box.addView(e);
        new AlertDialog.Builder(this)
                .setTitle("Renomear")
                .setView(box)
                .setPositiveButton("Salvar", (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) return;
                    run("Renomeando…", () -> {
                        client.renameClient(mac, n);
                        return true;
                    }, ok -> {
                        toast("Renomeado");
                        showTab(1);
                    });
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void confirmBlock(String name, String mac) {
        new AlertDialog.Builder(this)
                .setTitle("Bloquear " + name + "?")
                .setMessage("O aparelho será desconectado do Wi-Fi e não vai conseguir voltar até você desbloquear.\n\n"
                        + "O app liga a \"Lista negra\" nas redes ativas (nunca a White List). "
                        + "Aparelhos ligados por cabo não são afetados.")
                .setPositiveButton("Bloquear", (d, w) -> run("Bloqueando…", () -> {
                    List<String> enabled = new ArrayList<>();
                    for (ZteClient.Ssid s : client.ssids()) if (s.enabled()) enabled.add(s.id());
                    String inst = client.block(mac, name, enabled);
                    if (inst != null) prefs.edit().putString("blk_" + mac, inst + "|" + safeName(name)).apply();
                    return true;
                }, ok -> {
                    toast("Bloqueado");
                    showTab(1);
                }))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void unblock(String mac) {
        String saved = prefs.getString("blk_" + mac, null);
        String inst = null, nm = null;
        if (saved != null) {
            int i = saved.indexOf('|');
            inst = i > 0 ? saved.substring(0, i) : saved;
            nm = i > 0 ? saved.substring(i + 1) : "";
        }
        final String fi = inst, fn = nm;
        run("Desbloqueando…", () -> {
            client.unblock(mac, fi, fn);
            return true;
        }, ok -> {
            prefs.edit().remove("blk_" + mac).apply();
            toast("Desbloqueado");
            showTab(1);
        });
    }

    private static String safeName(String n) {
        String s = n == null ? "" : n.replaceAll("[^A-Za-z0-9_-]", "");
        if (s.isEmpty()) s = "bloq";
        return s.length() > 10 ? s.substring(0, 10) : s;
    }

    // ================================================================= WI-FI

    private void loadWifi() {
        run("Lendo redes…", () -> client.ssids(), list -> {
            if (currentTab != 2) return;
            content.removeAllViews();
            List<ZteClient.Ssid> on = new ArrayList<>(), off = new ArrayList<>();
            for (ZteClient.Ssid s : list) (s.enabled() ? on : off).add(s);
            content.addView(Ui.section(this, "Redes ligadas"));
            for (ZteClient.Ssid s : on) content.addView(ssidCard(s));
            content.addView(Ui.section(this, "Redes desligadas (podem virar rede de visitante)"));
            for (ZteClient.Ssid s : off) content.addView(ssidCard(s));
        });
    }

    private View ssidCard(ZteClient.Ssid s) {
        LinearLayout cd = Ui.card(this);
        LinearLayout head = Ui.hbox(this);
        head.addView(Ui.title(this, s.name()), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(Ui.text(this, s.enabled() ? "LIGADA" : "DESLIGADA", 12, s.enabled() ? Ui.OK : Ui.MUTED));
        cd.addView(head);
        cd.addView(Ui.row(this, "Faixa", nz(s.band)));
        cd.addView(Ui.row(this, "Identificação", s.ap.get("Alias") + (s.guest() ? " · visitante" : "")));
        cd.addView(Ui.row(this, "Segurança", s.editable() ? "WPA2 (AES)" : nz(s.ap.get("BeaconType"))));
        if (s.hidden()) cd.addView(Ui.row(this, "Oculta", "Sim", Ui.WARN));

        LinearLayout btns = Ui.hbox(this);
        Button see = Ui.button(this, "Ver senha", false);
        Button edit = Ui.button(this, "Editar", true);
        btns.addView(see, Ui.weight(this));
        btns.addView(edit, Ui.weight(this));
        cd.addView(btns);
        see.setOnClickListener(v -> run("Buscando senha…", () -> client.wifiPassword(s), pw -> {
            new AlertDialog.Builder(this)
                    .setTitle(s.name())
                    .setMessage(pw)
                    .setPositiveButton("Copiar", (d, w) -> {
                        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText("wifi", pw));
                        toast("Senha copiada");
                    })
                    .setNegativeButton("Fechar", null)
                    .show();
        }));
        edit.setOnClickListener(v -> {
            if (!s.editable()) {
                error("Essa rede usa um modo de segurança que o app ainda não edita. Use a página web.");
                return;
            }
            run("Buscando senha…", () -> client.wifiPassword(s), pw -> editSsid(s, pw));
        });
        return cd;
    }

    private void editSsid(ZteClient.Ssid s, String currentPw) {
        LinearLayout box = Ui.vbox(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        box.addView(Ui.text(this, "Nome da rede", 13, Ui.MUTED));
        EditText name = Ui.input(this, "Nome", s.name(), false);
        box.addView(name);
        box.addView(Ui.text(this, "Senha (8 a 63 caracteres)", 13, Ui.MUTED));
        EditText pw = Ui.input(this, "Senha", currentPw != null && currentPw.trim().length() >= 8 ? currentPw : "", false);
        box.addView(pw);
        CheckBox enable = new CheckBox(this);
        enable.setText("Rede ligada");
        enable.setTextColor(Ui.TEXT);
        enable.setChecked(s.enabled());
        box.addView(enable);
        CheckBox hide = new CheckBox(this);
        hide.setText("Ocultar nome da rede");
        hide.setTextColor(Ui.TEXT);
        hide.setChecked(s.hidden());
        box.addView(hide);
        box.addView(Ui.text(this, "Se você estiver conectado nessa rede, o celular vai cair e precisar reconectar.", 12, Ui.WARN));
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("Editar " + s.ap.get("Alias") + " (" + nz(s.band) + ")")
                .setView(sv)
                .setPositiveButton("Salvar", (d, w) -> {
                    String n = name.getText().toString().trim();
                    String p = pw.getText().toString();
                    run("Salvando Wi-Fi…", () -> {
                        client.saveSsid(s, n, p, enable.isChecked(), hide.isChecked());
                        return true;
                    }, ok -> {
                        toast("Wi-Fi salvo");
                        showTab(2);
                    });
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ================================================================= AJUSTES

    static class SettingsData {
        List<ZteClient.Radio> radios;
        Map<String, String> sntp;
    }

    private void loadSettings() {
        run("Lendo ajustes…", () -> {
            SettingsData d = new SettingsData();
            d.radios = client.radios();
            d.sntp = client.sntp();
            return d;
        }, d -> {
            if (currentTab != 3) return;
            content.removeAllViews();

            content.addView(Ui.section(this, "Rádios"));
            for (ZteClient.Radio r : d.radios) {
                LinearLayout cd = Ui.card(this);
                cd.addView(Ui.title(this, r.band()));
                cd.addView(Ui.row(this, "Canal", r.auto() ? "Automático (agora no " + r.cfg.get("Channel") + ")" : r.cfg.get("Channel")));
                cd.addView(Ui.row(this, "Largura", r.cfg.get("BandWidth")));
                cd.addView(Ui.row(this, "Padrão", r.cfg.get("Standard")));
                cd.addView(Ui.row(this, "Potência", r.cfg.get("TxPower")));
                Button e = Ui.button(this, "Mudar canal / largura", true);
                e.setOnClickListener(v -> radioDialog(r));
                cd.addView(e, Ui.full(this));
                content.addView(cd);
            }

            content.addView(Ui.section(this, "Hora (NTP)"));
            LinearLayout h = Ui.card(this);
            h.addView(Ui.row(this, "Data e hora", nz(d.sntp.get("CurrentLocalTime")).replace('T', ' ')));
            h.addView(Ui.row(this, "Sincronização (código)", nz(d.sntp.get("SynStatusCode"))));
            for (int i = 1; i <= 5; i++) {
                String v = d.sntp.get("NtpServer" + i);
                if (v != null && !v.isEmpty()) h.addView(Ui.row(this, "Servidor " + i, v));
            }
            h.addView(Ui.row(this, "Intervalo", nz(d.sntp.get("PollTimeInterval")) + " s"));
            Button e = Ui.button(this, "Editar servidores", true);
            e.setOnClickListener(v -> sntpDialog(d.sntp));
            h.addView(e, Ui.full(this));
            content.addView(h);

            content.addView(Ui.section(this, "Sistema"));
            LinearLayout sys = Ui.card(this);
            Button reboot = Ui.button(this, "Reiniciar o mesh", false);
            reboot.setTextColor(Ui.BAD);
            reboot.setOnClickListener(v -> confirmReboot());
            sys.addView(reboot, Ui.full(this));
            Button logout = Ui.button(this, "Sair (apagar senha salva)", false);
            logout.setOnClickListener(v -> {
                prefs.edit().remove("pass").apply();
                final ZteClient cl = client;
                if (cl != null) bg.execute(cl::logout);
                client = null;
                buildLogin(null);
            });
            sys.addView(logout, Ui.full(this));
            sys.addView(Ui.space(this, 8));
            sys.addView(Ui.text(this, "Mesh ZTE " + BuildConfig.VERSION_NAME, 12, Ui.MUTED));
            content.addView(sys);
        });
    }

    private void radioDialog(ZteClient.Radio r) {
        LinearLayout box = Ui.vbox(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        box.addView(Ui.text(this, "Largura de banda", 13, Ui.MUTED));
        List<String> widths = new ArrayList<>(r.channelsByWidth.keySet());
        if (widths.isEmpty()) widths.add(r.cfg.get("BandWidth"));
        Spinner wsp = new Spinner(this);
        wsp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, widths));
        int wi = widths.indexOf(r.cfg.get("BandWidth"));
        if (wi >= 0) wsp.setSelection(wi);
        box.addView(wsp);
        box.addView(Ui.space(this, 12));
        box.addView(Ui.text(this, "Canal", 13, Ui.MUTED));
        Spinner csp = new Spinner(this);
        box.addView(csp);
        TextView note = Ui.text(this, "", 12, Ui.WARN);
        note.setPadding(0, Ui.dp(this, 10), 0, 0);
        box.addView(note);

        Runnable fill = () -> {
            String w = (String) wsp.getSelectedItem();
            String list = r.channelsByWidth.get(w);
            List<String> ch = new ArrayList<>();
            ch.add("Automático");
            if (list != null) ch.addAll(Arrays.asList(list.split(",")));
            csp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, ch));
            if (!r.auto()) {
                int ci = ch.indexOf(r.cfg.get("Channel"));
                if (ci > 0) csp.setSelection(ci);
            }
        };
        fill.run();
        wsp.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) { fill.run(); }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });
        csp.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                String c = (String) csp.getSelectedItem();
                note.setText(isDfs(r.band(), c)
                        ? "Canal DFS: o mesh precisa sair dele se detectar radar (a rede cai por alguns minutos) e alguns aparelhos não enxergam esse canal."
                        : "");
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });

        new AlertDialog.Builder(this)
                .setTitle("Rádio " + r.band())
                .setView(box)
                .setPositiveButton("Salvar", (d, w) -> {
                    String width = (String) wsp.getSelectedItem();
                    String c = (String) csp.getSelectedItem();
                    String channel = "Automático".equals(c) ? null : c;
                    run("Salvando rádio…", () -> {
                        client.saveRadio(r, channel, width);
                        return true;
                    }, ok -> {
                        toast("Rádio salvo. O Wi-Fi pode piscar por alguns segundos.");
                        showTab(3);
                    });
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private static boolean isDfs(String band, String ch) {
        if (!"5GHz".equals(band) || ch == null) return false;
        try {
            int c = Integer.parseInt(ch);
            return c >= 52 && c <= 144;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private void sntpDialog(Map<String, String> cur) {
        LinearLayout box = Ui.vbox(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        EditText[] f = new EditText[5];
        for (int i = 0; i < 5; i++) {
            box.addView(Ui.text(this, "Servidor NTP " + (i + 1), 13, Ui.MUTED));
            f[i] = Ui.input(this, i == 0 ? "a.ntp.br" : "", cur.get("NtpServer" + (i + 1)), false);
            box.addView(f[i]);
        }
        box.addView(Ui.text(this, "Intervalo (segundos)", 13, Ui.MUTED));
        EditText interval = Ui.input(this, "3600", nz(cur.get("PollTimeInterval")).isEmpty() ? "3600" : cur.get("PollTimeInterval"), false);
        interval.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        box.addView(interval);
        Button preset = Ui.button(this, "Preencher com NTP.br + Google", false);
        preset.setOnClickListener(v -> {
            String[] p = {"200.160.0.8", "200.189.40.8", "time.google.com", "pool.ntp.org", ""};
            for (int i = 0; i < 5; i++) f[i].setText(p[i]);
        });
        box.addView(preset, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 42)));
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("Servidores de hora")
                .setView(sv)
                .setPositiveButton("Salvar", (d, w) -> {
                    String[] s = new String[5];
                    for (int i = 0; i < 5; i++) s[i] = f[i].getText().toString().trim();
                    String iv = interval.getText().toString().trim();
                    run("Salvando hora…", () -> {
                        client.saveSntp(cur, s, iv.isEmpty() ? "3600" : iv);
                        return true;
                    }, ok -> {
                        toast("Servidores salvos");
                        showTab(3);
                    });
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void confirmReboot() {
        new AlertDialog.Builder(this)
                .setTitle("Reiniciar o mesh?")
                .setMessage("A internet e o Wi-Fi da casa toda caem por uns 3 a 5 minutos.")
                .setPositiveButton("Reiniciar", (d, w) -> {
                    setBusy(true, "Pedindo para reiniciar…");
                    bg.execute(() -> {
                        String err = null;
                        try {
                            if (!client.isLoggedIn()) client.login();
                            try {
                                client.reboot();
                            } catch (ZteClient.SessionExpired e) {
                                client.login();
                                client.reboot();
                            }
                        } catch (java.io.IOException e) {
                            err = null; // a conexão costuma cair no meio: normal ao reiniciar
                        } catch (Exception e) {
                            err = e.getMessage();
                        }
                        final String fe = err;
                        ui.post(() -> {
                            setBusy(false, null);
                            if (fe != null) error(fe);
                            else toast("Reiniciando. Volte em uns 5 minutos.");
                        });
                    });
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ================================================================= utilitários

    /** {"1":{...},"2":{...},"MGET_INST_NUM":2} -> lista na ordem. */
    private static List<JSONObject> instances(JSONObject o) {
        List<JSONObject> out = new ArrayList<>();
        int n = o.optInt("MGET_INST_NUM", -1);
        if (n >= 0) {
            for (int i = 1; i <= n; i++) {
                JSONObject j = o.optJSONObject(String.valueOf(i));
                if (j != null) out.add(j);
            }
            return out;
        }
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            JSONObject j = o.optJSONObject(it.next());
            if (j != null) out.add(j);
        }
        return out;
    }

    private static String band(String accessType) {
        switch (accessType == null ? "" : accessType) {
            case "0": return "Cabo";
            case "1": return "2.4 GHz";
            case "2": return "5 GHz";
            case "4": return "6 GHz";
            default: return accessType;
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static String join(String a, String b) {
        StringBuilder sb = new StringBuilder();
        for (String s : new String[]{a, b}) {
            if (s == null || s.isEmpty() || s.startsWith("0.0.0.0")) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(s);
        }
        return sb.toString();
    }
}
