package com.drxok.meshzte;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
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
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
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
    private ProgressBar progress;
    private LinearLayout nav;
    private int currentTab = 0;
    private int busy = 0;

    // estado de tela
    private ClientsData lastClients;
    private String clientFilter = "all";
    private String selectedMac = null;
    private List<ZteClient.Ssid> lastSsids;
    private boolean showDisabled = false;
    private volatile int bandSteer = -1; // -1 desconhecido, 0 desligado, 1 ligado
    private boolean channelScreen = false;
    private String mapScreen = null; // "" = lista de mapas, id = mapa aberto
    private static final int REQ_PLAN = 50;
    private String planForMap = null;
    private boolean measuring = false;
    private ChannelData chData;
    private ChannelAdvisor.Result lastScan;
    private boolean scanDone;
    private android.content.BroadcastReceiver scanReceiver;
    private static final int REQ_LOCATION = 42;

    private static final String[] TAB_NAMES = {"Início", "Aparelhos", "Wi-Fi", "Ajustes"};
    private static final int[] TAB_ICONS = {R.drawable.ic_home, R.drawable.ic_devices, R.drawable.ic_wifi, R.drawable.ic_tune};

    static volatile boolean foreground = false;
    private int consumoDias = 7;

    @Override
    protected void onStart() {
        super.onStart();
        foreground = true;
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleIntent(i);
    }

    /** Notificação de aparelho novo: abre a lista com ele selecionado. */
    private void handleIntent(Intent i) {
        if (i == null || client == null || content == null) return;
        String mac = i.getStringExtra("open_mac");
        if (mac == null) return;
        i.removeExtra("open_mac");
        currentTab = 1;
        showTab(1);
        selectedMac = mac.toLowerCase(Locale.US);
    }

    /** Guarda o erro se o app fechar sozinho, para mostrar na próxima abertura. */
    private void installCrashCatcher() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        final java.io.File f = new java.io.File(getFilesDir(), "ultimo_erro.txt");
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try (java.io.PrintWriter pw = new java.io.PrintWriter(new java.io.FileWriter(f))) {
                pw.println("Mesh ZTE " + BuildConfig.VERSION_NAME + " · Android " + android.os.Build.VERSION.RELEASE
                        + " · " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
                e.printStackTrace(pw);
            } catch (Exception ignored) { }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    private void showLastCrash() {
        java.io.File f = new java.io.File(getFilesDir(), "ultimo_erro.txt");
        if (!f.exists()) return;
        String txt;
        try {
            byte[] b = new byte[(int) Math.min(f.length(), 8000)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int n = in.read(b);
                txt = new String(b, 0, Math.max(0, n), java.nio.charset.StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            txt = e.toString();
        }
        f.delete();
        stackDialog("O app fechou da última vez", txt);
    }

    private void stackDialog(String title, String txt) {
        TextView t = Ui.text(this, txt, 11, Ui.ONV, 400);
        t.setTextIsSelectable(true);
        t.setPadding(Ui.dp(this, 22), Ui.dp(this, 8), Ui.dp(this, 22), 0);
        ScrollView sv = new ScrollView(this);
        sv.addView(t);
        show(dialog(title)
                .setView(sv)
                .setPositiveButton("Copiar erro", (dd, w) -> {
                    copy("erro", txt);
                    toast("Erro copiado. Cole na conversa com o Claude.");
                })
                .setNegativeButton("Fechar", null));
    }

    private static String stack(Throwable e) {
        java.io.StringWriter sw = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(sw));
        return sw.toString();
    }

    @Override
    protected void onCreate(Bundle b) {
        installCrashCatcher();
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        prefs = getSharedPreferences("mesh", MODE_PRIVATE);
        if (prefs.getString("pass", null) != null) {
            client = new ZteClient(prefs.getString("host", "192.168.1.1"));
            client.setCredentials(prefs.getString("user", ""), prefs.getString("pass", ""));
            buildMain();
            if (getIntent() != null && getIntent().getStringExtra("open_mac") != null) handleIntent(getIntent());
            else showTab(0);
            showLastCrash();
        } else {
            buildLogin(null);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        foreground = false;
        // sai da sessão ao fechar/minimizar: o mesh aceita poucas sessões ao mesmo tempo
        final ZteClient cl = client;
        if (cl != null && cl.isLoggedIn() && !isChangingConfigurations()) {
            bg.execute(cl::logout);
        }
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        if (client != null && content != null) {
            if (diagScreen || speedScreen) { /* mantém a tela e o resultado */ }
            else if (channelScreen) openChannelScan();
            else if (mapScreen != null) {
                if (mapScreen.isEmpty()) openMaps(); else openMap(mapScreen);
            }
            else showTab(currentTab);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bg.shutdown();
    }

    // ================================================================= execução

    /** Roda em segundo plano; se a sessão expirou, faz login de novo e repete uma vez. */
    private <T> void run(Job<T> job, Done<T> done) {
        setBusy(true);
        final ZteClient cl = client;
        bg.execute(() -> {
            Object result;
            boolean ok;
            try {
                if (!cl.isLoggedIn()) cl.login();
                T v;
                try {
                    v = job.run();
                } catch (ZteClient.SessionExpired e) {
                    cl.login();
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
                            + "espere uns 5 minutos e atualize.";
                }
                ok = false;
            }
            final Object r = result;
            final boolean good = ok;
            ui.post(() -> {
                if (isFinishing()) return;
                setBusy(false);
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

    private void setBusy(boolean on) {
        busy += on ? 1 : -1;
        if (busy < 0) busy = 0;
        if (progress != null) progress.setVisibility(busy > 0 ? View.VISIBLE : View.INVISIBLE);
    }

    private AlertDialog show(AlertDialog.Builder b) {
        AlertDialog d = b.create();
        d.show();
        Window w = d.getWindow();
        if (w != null) w.setBackgroundDrawable(Ui.round(this, Ui.S2, 28));
        return d;
    }

    private AlertDialog.Builder dialog(String title) {
        return new AlertDialog.Builder(this).setTitle(title);
    }

    private void error(String m) {
        show(dialog("Ops").setMessage(m).setPositiveButton("OK", null));
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_LONG).show();
    }

    private void copy(String label, String v) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(label, v));
    }

    private LinearLayout dialogBox() {
        LinearLayout box = Ui.vbox(this);
        box.setPadding(Ui.dp(this, 22), Ui.dp(this, 8), Ui.dp(this, 22), 0);
        return box;
    }

    private CheckBox check(String text, boolean on) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextColor(Ui.ON);
        cb.setTextSize(15);
        cb.setButtonTintList(ColorStateList.valueOf(Ui.PRI));
        cb.setChecked(on);
        return cb;
    }

    // ================================================================= login

    private void buildLogin(String err) {
        nav = null;
        progress = null;
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        sv.setFillViewport(true);
        LinearLayout box = Ui.vbox(this);
        box.setPadding(Ui.dp(this, 24), Ui.dp(this, 56), Ui.dp(this, 24), Ui.dp(this, 28));
        sv.addView(box);

        box.addView(Ui.badge(this, Ui.PRI, R.drawable.ic_wifi, Ui.ON_PRI, 96));
        TextView t = Ui.text(this, "Mesh ZTE", 44, Ui.ON, 800);
        t.setPadding(0, Ui.dp(this, 24), 0, Ui.dp(this, 6));
        box.addView(t);
        TextView sub = Ui.text(this, "Seu Z1320 direto pela rede de casa, sem nuvem.", 16, Ui.ONV, 400);
        sub.setPadding(0, 0, 0, Ui.dp(this, 28));
        box.addView(sub);

        box.addView(Ui.fieldLabel(this, "Endereço"));
        EditText host = Ui.input(this, "192.168.1.1", prefs.getString("host", "192.168.1.1"), false);
        box.addView(host);
        box.addView(Ui.fieldLabel(this, "Usuário (etiqueta do mesh)"));
        EditText user = Ui.input(this, "CLARO_XXXXXX", prefs.getString("user", ""), false);
        box.addView(user);
        box.addView(Ui.fieldLabel(this, "Senha de admin"));
        EditText pass = Ui.input(this, "senha da etiqueta", "", true);
        box.addView(pass);
        CheckBox remember = check("Lembrar neste celular", true);
        box.addView(remember);

        TextView errView = Ui.text(this, err == null ? "" : err, 14, Ui.ERR, 500);
        errView.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), 0, Ui.dp(this, 6));
        box.addView(errView);

        TextView go = Ui.button(this, "Entrar", Ui.FILLED, 32, R.drawable.ic_arrow);
        go.setTextSize(18);
        box.addView(go, Ui.lp(this, Ui.MATCH, Ui.dp(this, 64), 12));
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(ColorStateList.valueOf(Ui.PRI));
        pb.setVisibility(View.GONE);
        box.addView(pb, Ui.lp(this, Ui.MATCH, Ui.dp(this, 40), 12));

        View fill = new View(this);
        box.addView(fill, new LinearLayout.LayoutParams(1, 0, 1f));
        TextView note = Ui.text(this, "A senha fica só neste aparelho. O app sai da sessão ao fechar, "
                + "para não ocupar vaga no mesh.", 12.5f, Ui.OUTLINE, 400);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, Ui.dp(this, 24), 0, 0);
        box.addView(note);

        go.setOnClickListener(v -> {
            String h = host.getText().toString().trim();
            String u = user.getText().toString().trim();
            String pw = pass.getText().toString();
            if (h.isEmpty() || u.isEmpty() || pw.isEmpty()) {
                errView.setText("Preencha os três campos.");
                return;
            }
            go.setEnabled(false);
            go.setAlpha(.6f);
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
                    go.setAlpha(1f);
                    pb.setVisibility(View.GONE);
                    if (fe != null) {
                        errView.setText(fe.contains("exceed_max_session")
                                ? "O mesh está com o limite de sessões abertas. Saia da página no PC (ou feche a aba) "
                                + "e espere uns 5 minutos para as sessões antigas expirarem."
                                : fe);
                        return;
                    }
                    SharedPreferences.Editor ed = prefs.edit().putString("host", h).putString("user", u);
                    if (remember.isChecked()) ed.putString("pass", pw);
                    else ed.remove("pass");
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
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        content = Ui.vbox(this);
        content.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 120));
        scroll.addView(content);
        root.addView(scroll, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(Ui.PRI));
        progress.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 4), Gravity.TOP);
        root.addView(progress, pp);

        nav = Ui.hbox(this);
        nav.setBackground(Ui.round(this, Ui.S3, 999));
        nav.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        nav.setElevation(Ui.dp(this, 6));
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 72), Gravity.BOTTOM);
        np.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 18));
        root.addView(nav, np);

        setContentView(root);
    }

    private void buildNav() {
        nav.removeAllViews();
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int idx = i;
            View item;
            if (i == currentTab) {
                TextView t = Ui.button(this, TAB_NAMES[i], Ui.FILLED, 999, TAB_ICONS[i]);
                t.setTextSize(14);
                t.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 20), 0);
                item = t;
                nav.addView(t, new LinearLayout.LayoutParams(Ui.WRAP, Ui.dp(this, 56)));
            } else {
                FrameLayout f = Ui.iconButton(this, TAB_ICONS[i], Color.TRANSPARENT, Ui.ONV, 56, 999, TAB_NAMES[i]);
                item = f;
                nav.addView(f);
            }
            item.setOnClickListener(v -> showTab(idx));
            if (i < TAB_NAMES.length - 1) nav.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        }
    }

    // ---- velocidade em tempo real (contadores do cabo da internet)
    private TextView liveView = null;
    private long[] liveLast = null;
    private long liveLastT = 0;
    private boolean liveBusy = false;
    private final Runnable liveTick = new Runnable() {
        @Override public void run() {
            if (liveView == null || !liveView.isAttachedToWindow() || !foreground) { liveView = null; return; }
            if (!liveBusy && client != null && client.isLoggedIn()) {
                liveBusy = true;
                final ZteClient cl = client;
                bg.execute(() -> {
                    long[] b = null;
                    try { b = cl.ethBytes(); } catch (Exception ignored) { }
                    final long[] fb = b;
                    final long now = System.currentTimeMillis();
                    ui.post(() -> {
                        liveBusy = false;
                        if (fb == null || liveView == null) return;
                        if (liveLast != null && now > liveLastT) {
                            double sec = (now - liveLastT) / 1000.0;
                            double dn = Math.max(0, fb[0] - liveLast[0]) * 8 / 1e6 / sec;
                            double upv = Math.max(0, fb[1] - liveLast[1]) * 8 / 1e6 / sec;
                            liveView.setText("Agora  ↓ " + fmtMbps(dn) + "   ↑ " + fmtMbps(upv) + " Mbps");
                        }
                        liveLast = fb;
                        liveLastT = now;
                    });
                });
            }
            ui.postDelayed(this, 2000);
        }
    };

    private void startLive() {
        ui.removeCallbacks(liveTick);
        liveLast = null;
        ui.postDelayed(liveTick, 300);
    }

    private void showTab(int i) {
        speedScreen = false;
        if (speedRun != null) { speedRun.cancel(); speedRun = null; }
        placingNode = null;
        diagScreen = false;
        channelScreen = false;
        mapScreen = null;
        if (i != currentTab) selectedMac = null;
        currentTab = i;
        buildNav();
        content.removeAllViews();
        scroll.scrollTo(0, 0);
        switch (i) {
            case 0: loadHome(); break;
            case 1: loadClients(); break;
            case 2: loadWifi(); break;
            default: loadSettings(); break;
        }
    }

    private View refreshButton() {
        View r = Ui.iconButton(this, R.drawable.ic_refresh, Ui.S2, Ui.ON, 52, 18, "Atualizar");
        r.setOnClickListener(v -> showTab(currentTab));
        return r;
    }

    private String host() {
        return client.getBase().replace("http://", "");
    }

    // ================================================================= INÍCIO

    static class HomeData {
        Map<String, String> wan, sntp;
        String nodes, clients;
    }

    private void loadHome() {
        content.addView(Ui.header(this, "Mesh ZTE · " + host(), greeting(), refreshButton()));
        run(() -> {
            HomeData d = new HomeData();
            d.wan = client.wanStatus();
            d.nodes = client.meshNodesJson();
            d.clients = client.clientsJson();
            d.sntp = client.sntp();
            return d;
        }, d -> {
            if (currentTab != 0) return;
            Monitor.process(getApplicationContext(), d.wan, d.clients, d.nodes, false);
            content.removeAllViews();
            content.addView(Ui.header(this, "Mesh ZTE · " + host(), greeting(), refreshButton()));

            // ---- herói: internet
            String ip = d.wan.get("IPAddress");
            boolean up = "ERROR_NONE".equals(d.wan.get("ConnError")) && ip != null && !ip.startsWith("0.");
            LinearLayout hero = Ui.card(this, up ? Ui.PRI_C : Ui.ERR_C, 36, 20);
            int heroFg = up ? Ui.ON_PRI_C : Ui.ON_ERR_C;
            LinearLayout top = Ui.hbox(this);
            top.addView(up ? Ui.badge(this, Ui.PRI, R.drawable.ic_check, Ui.ON_PRI, 64)
                    : Ui.badge(this, Ui.ERR, R.drawable.ic_warning, Ui.ON_ERR, 64));
            LinearLayout tt = Ui.vbox(this);
            tt.setPadding(Ui.dp(this, 14), 0, 0, 0);
            tt.addView(Ui.text(this, up ? "Internet ok" : "Sem internet", 26, heroFg, 750));
            TextView since = Ui.text(this, up ? "Conectado há " + Ui.uptime(nz(d.wan.get("UpTime")))
                    : "Erro: " + nz(d.wan.get("ConnError")), 14, Ui.alpha(heroFg, .85f), 400);
            since.setPadding(0, Ui.dp(this, 4), 0, 0);
            tt.addView(since);
            if (up) {
                liveView = Ui.text(this, "Agora  ↓ …   ↑ …", 17, heroFg, 750);
                liveView.setPadding(0, Ui.dp(this, 8), 0, 0);
                tt.addView(liveView);
                startLive();
            }
            top.addView(tt, new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
            hero.addView(top);

            LinearLayout chips = Ui.hbox(this);
            chips.setPadding(0, Ui.dp(this, 14), 0, 0);
            TextView down = Ui.chip(this, "↓ " + Ui.bytes(nz(d.wan.get("eth.BytesReceived"))), Ui.PRI, Ui.ON_PRI);
            TextView upl = Ui.chip(this, "↑ " + Ui.bytes(nz(d.wan.get("eth.BytesSent"))), Ui.PRI, Ui.ON_PRI);
            TextView link = Ui.outlineChip(this, "Cabo " + linkSpeed(d.wan.get("eth.LinkSpeed")), Ui.PRI, heroFg);
            chips.addView(down);
            chips.addView(upl, gapLeft(8));
            chips.addView(link, gapLeft(8));
            hero.addView(chips);

            String foot = "IP " + nz(ip);
            if (ip != null && (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172."))) {
                foot += " · atrás de outro roteador (" + nz(d.wan.get("DNS1")) + ")";
            }
            TextView ft = Ui.text(this, foot, 12.5f, Ui.alpha(heroFg, .85f), 400);
            ft.setPadding(0, Ui.dp(this, 14), 0, 0);
            hero.addView(ft);
            content.addView(hero);

            // ---- pontos do mesh
            List<JSONObject> nodes = new ArrayList<>();
            try {
                nodes = instances(new JSONObject(d.nodes).getJSONObject("apData"));
            } catch (Exception ignored) { }
            content.addView(Ui.sectionTitle(this, "Pontos do mesh", nodes.size() + (nodes.size() == 1 ? " ativo" : " ativos")));
            List<View> rows = new ArrayList<>();
            for (JSONObject n : nodes) {
                boolean ctrl = "controller".equals(n.optString("role"));
                String name = n.optString("DeviceName").replace("ZTE:", "");
                String sp = n.optString("LinkSpeed");
                String sub = n.optString("IpAddr") + (ctrl
                        ? " · principal"
                        : " · " + ("ETH".equals(n.optString("AccessType")) ? "cabo" : "sem fio")
                        + (sp.isEmpty() || "0".equals(sp) ? "" : " " + sp + " Mbps"));
                LinearLayout chans = Ui.hbox(this);
                String c24 = n.optString("Channel0"), c5 = n.optString("Channel1"), c6 = n.optString("Channel2");
                if (!c24.isEmpty() && !"0".equals(c24)) chans.addView(Ui.smallChip(this, "2.4G · " + c24, Ui.S3, Ui.ON));
                if (!c5.isEmpty() && !"0".equals(c5)) {
                    boolean dfs = isDfs("5GHz", c5);
                    chans.addView(Ui.smallChip(this, "5G · " + c5 + (dfs ? " DFS" : ""),
                            dfs ? Ui.TER_C : Ui.S3, dfs ? Ui.ON_TER_C : Ui.ON), gapLeft(6));
                }
                if (!c6.isEmpty() && !"0".equals(c6)) chans.addView(Ui.smallChip(this, "6G · " + c6, Ui.S3, Ui.ON), gapLeft(6));
                View trailing = Ui.icon(this, R.drawable.ic_edit, Ui.ONV, 20);
                LinearLayout row = Ui.listRow(this, initial(name), ctrl, ctrl ? Ui.PRI : Ui.SEC_C, ctrl ? Ui.ON_PRI : Ui.ON_SEC_C,
                        name, sub, trailing, chans.getChildCount() > 0 ? chans : null);
                final String nodeMac = n.optString("MacAddr");
                final String nodeIp = n.optString("IpAddr");
                row.setOnClickListener(v -> nodeMenu(name, nodeMac, nodeIp, ctrl));
                rows.add(row);
            }
            if (!rows.isEmpty()) content.addView(Ui.group(this, rows, Ui.S1));

            // ---- mini cartões
            int count = 0;
            try {
                count = new JSONObject(d.clients).getJSONObject("clientsData").optInt("MGET_INST_NUM", 0);
            } catch (Exception ignored) { }
            LinearLayout grid = Ui.hbox(this);
            grid.setPadding(0, Ui.dp(this, 14), 0, 0);
            String time = nz(d.sntp.get("CurrentLocalTime"));
            String hhmm = time.length() >= 16 ? time.substring(11, 16) : time;
            String code = d.sntp.get("SynStatusCode");
            grid.addView(mini("Hora do mesh", hhmm, code == null ? "" : "Sinc. código " + code, Ui.TER),
                    Ui.weighted(this, 0, 1, 0));
            grid.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 10), 1));
            View devs = mini("Aparelhos", String.valueOf(count), "conectados agora", Ui.ONV);
            devs.setOnClickListener(v -> showTab(1));
            grid.addView(devs, Ui.weighted(this, 0, 1, 0));
            content.addView(grid);

            // ---- onde estou conectado
            View me = whereAmI(d.clients, d.nodes);
            if (me != null) content.addView(me);
            TextView spBtn = Ui.button(this, "Medir velocidade", Ui.FILLED, 24, R.drawable.ic_radar);
            spBtn.setOnClickListener(v -> openSpeed());
            content.addView(spBtn, Ui.lp(this, Ui.MATCH, Ui.dp(this, 52), 10));
            TextView mapBtn = Ui.button(this, "Mapa de sinal da casa", Ui.TONAL, 24, R.drawable.ic_map);
            mapBtn.setOnClickListener(v -> openMaps());
            content.addView(mapBtn, Ui.lp(this, Ui.MATCH, Ui.dp(this, 52), 10));

            // ---- consumo
            content.addView(consumoCard());
        });
    }

    /** IPv4 do celular no Wi-Fi (sem permissão especial). */
    private static String myIp() {
        try {
            for (java.net.NetworkInterface ni : Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String n = ni.getName();
                if (!n.startsWith("wlan") && !n.startsWith("eth")) continue;
                for (java.net.InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof java.net.Inet4Address) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    @SuppressWarnings("deprecation")
    private View whereAmI(String clientsJson, String nodesJson) {
        String ip = myIp();
        if (ip == null) return null;
        JSONObject me = null;
        Map<String, String> nodeNames = new HashMap<>();
        try {
            for (JSONObject n : instances(new JSONObject(nodesJson).getJSONObject("apData"))) {
                nodeNames.put(n.optString("instID"), n.optString("DeviceName").replace("ZTE:", ""));
            }
            for (JSONObject c : instances(new JSONObject(clientsJson).getJSONObject("clientsData"))) {
                if (ip.equals(c.optString("IpAddr"))) me = c;
            }
        } catch (Exception ignored) { }
        LinearLayout card = Ui.card(this, Ui.S2, 28, 16);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        lp.topMargin = Ui.dp(this, 10);
        card.setLayoutParams(lp);
        card.addView(Ui.text(this, "Seu celular está em", 13, Ui.ONV, 400));
        if (me == null) {
            TextView t = Ui.text(this, "Outra rede (" + ip + ")", 20, Ui.ON, 750);
            t.setPadding(0, Ui.dp(this, 6), 0, 0);
            card.addView(t);
            return card;
        }
        String node = nodeNames.get(me.optString("parent"));
        whereLabel = (node != null ? node : "?") + " · " + band(me.optString("AccessType"))
                + (rssiOk(me) ? " · " + me.optString("Rssi") + " dBm" : "");
        TextView t = Ui.oneLine(Ui.text(this, node != null ? node : me.optString("parent"), 24, Ui.ON, 750));
        t.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 10));
        card.addView(t);
        LinearLayout chips = Ui.hbox(this);
        chips.addView(Ui.smallChip(this, band(me.optString("AccessType")), Ui.S3, Ui.ON));
        if (rssiOk(me)) {
            int rc = Ui.rssiColor(me.optString("Rssi"));
            chips.addView(Ui.smallChip(this, "sinal " + me.optString("Rssi") + " dBm", Ui.S3, rc), gapLeft(6));
        }
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            int ls = wm != null ? wm.getConnectionInfo().getLinkSpeed() : -1;
            if (ls > 0) chips.addView(Ui.smallChip(this, "link " + ls + " Mbps", Ui.S3, Ui.ON), gapLeft(6));
        } catch (Exception ignored) { }
        card.addView(chips);
        return card;
    }

    private View consumoCard() {
        LinearLayout card = Ui.card(this, Ui.S1, 32, 16);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        lp.topMargin = Ui.dp(this, 10);
        card.setLayoutParams(lp);
        LinearLayout head = Ui.hbox(this);
        head.addView(Ui.text(this, "Consumo da internet", 16, Ui.ON, 700), new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
        for (int dd : new int[]{7, 30}) {
            TextView chip = Ui.filterChip(this, dd + " dias", consumoDias == dd);
            chip.setOnClickListener(v -> {
                consumoDias = dd;
                int idx = content.indexOfChild(card);
                content.removeView(card);
                content.addView(consumoCard(), idx);
            });
            head.addView(chip);
        }
        card.addView(head);
        LinkedHashMap<String, long[]> days = Store.lastDays(this, consumoDias);
        long tot = 0, today = 0;
        List<String> labels = new ArrayList<>();
        List<long[]> vals = new ArrayList<>();
        int i = 0;
        for (Map.Entry<String, long[]> e : days.entrySet()) {
            labels.add(e.getKey().substring(8));
            vals.add(e.getValue());
            tot += e.getValue()[0] + e.getValue()[1];
            if (++i == days.size()) today = e.getValue()[0] + e.getValue()[1];
        }
        LinearLayout nums = Ui.hbox(this);
        nums.setPadding(0, Ui.dp(this, 12), 0, 0);
        LinearLayout a = Ui.vbox(this);
        a.addView(Ui.text(this, "Hoje", 12.5f, Ui.ONV, 400));
        TextView ta = Ui.text(this, Ui.bytes(String.valueOf(today)), 22, Ui.TER, 750);
        ta.setPadding(0, Ui.dp(this, 4), 0, 0);
        a.addView(ta);
        nums.addView(a, new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
        LinearLayout b = Ui.vbox(this);
        b.addView(Ui.text(this, "Últimos " + consumoDias + " dias", 12.5f, Ui.ONV, 400));
        TextView tb = Ui.text(this, Ui.bytes(String.valueOf(tot)), 22, Ui.PRI, 750);
        tb.setPadding(0, Ui.dp(this, 4), 0, 0);
        b.addView(tb);
        nums.addView(b, new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
        card.addView(nums);
        DailyChart chart = new DailyChart(this);
        chart.setData(labels, vals);
        card.addView(chart, Ui.lp(this, Ui.MATCH, Ui.dp(this, 120), 12));
        String note = Monitor.enabled(this)
                ? "Barra cheia = download, parte clara = upload. Medido pelo cabo de internet do Z1320."
                : "O consumo só é anotado quando o app abre. Ligue \"Monitorar em segundo plano\" em Ajustes para medir o dia todo.";
        TextView nt = Ui.text(this, note, 12, Ui.OUTLINE, 400);
        nt.setPadding(0, Ui.dp(this, 10), 0, 0);
        card.addView(nt);
        return card;
    }

    private View mini(String label, String big, String small, int smallColor) {
        LinearLayout c = Ui.card(this, Ui.S2, 28, 16);
        Ui.bg(c, Ui.round(this, Ui.S2, 28), Ui.alpha(Ui.ON, .12f));
        c.addView(Ui.text(this, label, 13, Ui.ONV, 400));
        TextView b = Ui.text(this, big, 30, Ui.ON, 750);
        b.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        c.addView(b);
        c.addView(Ui.oneLine(Ui.text(this, small, 12.5f, smallColor, 500)));
        return c;
    }

    private static String greeting() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h < 12 ? "Bom dia" : (h < 18 ? "Boa tarde" : "Boa noite");
    }

    private static String linkSpeed(String mbps) {
        if (mbps == null || mbps.isEmpty()) return "—";
        if ("1000".equals(mbps)) return "1 Gbps";
        if ("2500".equals(mbps)) return "2,5 Gbps";
        return mbps + " Mbps";
    }

    // ================================================================= APARELHOS

    static class ClientsData {
        String clients, nodes;
        ZteClient.AclState acl;
        List<Map<String, String>> qos = new ArrayList<>();
        boolean qosOn;
    }

    private void loadClients() {
        content.addView(Ui.header(this, "Carregando…", "Aparelhos", refreshButton()));
        run(() -> {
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
            try {
                d.qos = client.qosRules();
                d.qosOn = client.qosEnabled();
            } catch (ZteClient.SessionExpired e) {
                throw e;
            } catch (Exception ignored) { }
            return d;
        }, d -> {
            lastClients = d;
            Monitor.process(getApplicationContext(), null, d.clients, d.nodes, false);
            if (currentTab == 1) renderClients();
        });
    }

    private void renderClients() {
        ClientsData d = lastClients;
        content.removeAllViews();
        Map<String, String> nodeNames = new LinkedHashMap<>();
        try {
            for (JSONObject n : instances(new JSONObject(d.nodes).getJSONObject("apData"))) {
                nodeNames.put(n.optString("instID"), n.optString("DeviceName").replace("ZTE:", ""));
            }
        } catch (Exception ignored) { }
        List<JSONObject> all = new ArrayList<>();
        try {
            all = instances(new JSONObject(d.clients).getJSONObject("clientsData"));
        } catch (Exception ignored) { }
        Collections.sort(all, (a, b) -> a.optString("HostName").compareToIgnoreCase(b.optString("HostName")));

        content.addView(Ui.header(this, all.size() + " conectados", "Aparelhos", refreshButton()));

        // filtros
        int n5 = 0, n24 = 0, nEth = 0;
        for (JSONObject c : all) {
            String t = c.optString("AccessType");
            if ("2".equals(t)) n5++;
            else if ("1".equals(t)) n24++;
            else if ("0".equals(t)) nEth++;
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout fr = Ui.hbox(this);
        String[][] filters = {{"all", "Todos"}, {"5", "5 GHz · " + n5}, {"2.4", "2.4 GHz · " + n24}, {"eth", "Cabo · " + nEth}};
        for (String[] f : filters) {
            TextView chip = Ui.filterChip(this, f[1], f[0].equals(clientFilter));
            chip.setOnClickListener(v -> {
                clientFilter = f[0];
                renderClients();
            });
            fr.addView(chip);
        }
        hs.addView(fr);
        content.addView(hs);

        // aparelho selecionado
        if (selectedMac != null) {
            JSONObject sel = null;
            for (JSONObject c : all) if (selectedMac.equals(c.optString("MacAddr").toLowerCase(Locale.US))) sel = c;
            boolean blocked = d.acl.blockedMacs.contains(selectedMac);
            String name = sel != null ? sel.optString("HostName") : selectedMac;
            String sub = sel != null
                    ? sel.optString("IpAddr") + " · " + band(sel.optString("AccessType"))
                    + (rssiOk(sel) ? " · " + sel.optString("Rssi") + " dBm" : "")
                    + " · " + nz(nodeNames.get(sel.optString("parent")))
                    : "fora da rede";
            Map<String, String> prio = null;
            for (Map<String, String> r : d.qos) if (selectedMac.equalsIgnoreCase(r.get("MACSrc"))) prio = r;
            content.addView(selectedCard(name, sub, selectedMac, blocked));
            content.addView(prioCard(name, selectedMac, prio, d.qosOn));
        }

        // agrupados por ponto do mesh
        Map<String, List<JSONObject>> byParent = new LinkedHashMap<>();
        for (String id : nodeNames.keySet()) byParent.put(id, new ArrayList<>());
        for (JSONObject c : all) {
            if (!matchesFilter(c)) continue;
            String p = c.optString("parent");
            if (!byParent.containsKey(p)) byParent.put(p, new ArrayList<>());
            byParent.get(p).add(c);
        }
        boolean any = false;
        for (Map.Entry<String, List<JSONObject>> e : byParent.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            any = true;
            String pn = nodeNames.containsKey(e.getKey()) ? nodeNames.get(e.getKey()) : e.getKey();
            boolean ctrl = "MESH.CONTROLLER".equals(e.getKey());
            content.addView(Ui.groupLabel(this, pn + (ctrl ? " · principal" : "")));
            List<View> rows = new ArrayList<>();
            for (JSONObject c : e.getValue()) {
                String mac = c.optString("MacAddr").toLowerCase(Locale.US);
                boolean blocked = d.acl.blockedMacs.contains(mac);
                View trailing;
                if (blocked) trailing = Ui.chip(this, "bloq.", Ui.ERR_C, Ui.ON_ERR_C);
                else if (rssiOk(c)) trailing = Ui.text(this, c.optString("Rssi"), 13, Ui.rssiColor(c.optString("Rssi")), 700);
                else trailing = Ui.text(this, "cabo", 13, Ui.ONV, 600);
                String name = c.optString("HostName");
                LinearLayout row = Ui.listRow(this, initial(name), false,
                        mac.equals(selectedMac) ? Ui.TER : Ui.SEC_C, mac.equals(selectedMac) ? Ui.TER_C : Ui.ON_SEC_C,
                        name, c.optString("IpAddr") + " · " + band(c.optString("AccessType")), trailing);
                row.setOnClickListener(v -> {
                    selectedMac = mac.equals(selectedMac) ? null : mac;
                    renderClients();
                    if (selectedMac != null) scroll.smoothScrollTo(0, 0);
                });
                rows.add(row);
            }
            content.addView(Ui.group(this, rows, Ui.S1));
        }
        if (!any) {
            TextView t = Ui.text(this, "Nenhum aparelho nesse filtro.", 14, Ui.ONV, 400);
            t.setPadding(Ui.dp(this, 8), Ui.dp(this, 20), 0, 0);
            content.addView(t);
        }

        // bloqueados fora da rede
        List<String> seen = new ArrayList<>();
        for (JSONObject c : all) seen.add(c.optString("MacAddr").toLowerCase(Locale.US));
        List<View> off = new ArrayList<>();
        for (String m : d.acl.blockedMacs) {
            if (seen.contains(m)) continue;
            String nm = null;
            for (ZteClient.AclRule r : d.acl.rules) if (m.equalsIgnoreCase(r.mac)) nm = r.name;
            LinearLayout row = Ui.listRow(this, "!", false, Ui.ERR_C, Ui.ON_ERR_C, nm != null ? nm : m, m,
                    Ui.chip(this, "bloq.", Ui.ERR_C, Ui.ON_ERR_C));
            row.setOnClickListener(v -> {
                selectedMac = m;
                renderClients();
                scroll.smoothScrollTo(0, 0);
            });
            off.add(row);
        }
        if (!off.isEmpty()) {
            content.addView(Ui.groupLabel(this, "Bloqueados fora da rede"));
            content.addView(Ui.group(this, off, Ui.S1));
        }
        TextView hint = Ui.text(this, "Toque num aparelho para renomear ou bloquear.", 12.5f, Ui.OUTLINE, 400);
        hint.setPadding(Ui.dp(this, 8), Ui.dp(this, 16), 0, 0);
        content.addView(hint);
    }

    private View selectedCard(String name, String sub, String mac, boolean blocked) {
        LinearLayout card = Ui.card(this, Ui.S2, 32, 16);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        cp.topMargin = Ui.dp(this, 14);
        card.setLayoutParams(cp);
        LinearLayout top = Ui.hbox(this);
        TextView av = Ui.text(this, initial(name), 18, Color.parseColor("#5A1A04"), 800);
        av.setGravity(Gravity.CENTER);
        av.setBackground(Ui.round(this, Ui.TER, 16));
        top.addView(av, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        LinearLayout tx = Ui.vbox(this);
        tx.setPadding(Ui.dp(this, 12), 0, 0, 0);
        tx.addView(Ui.oneLine(Ui.text(this, name, 17, Ui.ON, 700)));
        TextView s = Ui.text(this, sub, 13, Ui.ONV, 400);
        s.setPadding(0, Ui.dp(this, 4), 0, 0);
        tx.addView(s);
        TextView m = Ui.text(this, mac, 12.5f, Ui.OUTLINE, 400);
        m.setPadding(0, Ui.dp(this, 3), 0, 0);
        m.setOnClickListener(v -> {
            copy("mac", mac);
            toast("MAC copiado");
        });
        tx.addView(m);
        top.addView(tx, new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
        card.addView(top);

        LinearLayout btns = Ui.hbox(this);
        btns.setPadding(0, Ui.dp(this, 14), 0, 0);
        TextView ren = Ui.button(this, "Renomear", Ui.NEUTRAL, 24, 0);
        TextView act = blocked ? Ui.button(this, "Desbloquear", Ui.FILLED, 14, 0)
                : Ui.button(this, "Bloquear", Ui.ERROR, 14, 0);
        btns.addView(ren, Ui.weighted(this, 48, 1, 0));
        btns.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        btns.addView(act, Ui.weighted(this, 48, 1, 0));
        card.addView(btns);
        ren.setOnClickListener(v -> renameDialog(name, mac));
        act.setOnClickListener(v -> {
            if (blocked) unblock(mac);
            else confirmBlock(name, mac);
        });
        return card;
    }

    private View prioCard(String name, String mac, Map<String, String> rule, boolean qosOn) {
        boolean on = rule != null && qosOn;
        FrameLayout tg = Ui.toggle(this, on);
        String sub = on ? "O que ele envia passa na frente (jogo, chamada)"
                : rule != null ? "Regra criada, mas o QoS do mesh está desligado"
                : "Passa na frente quando a internet estiver cheia";
        LinearLayout row = Ui.listRow(this, null, false, 0, 0, "Prioridade", sub, tg);
        row.setBackground(Ui.round(this, Ui.S1, 24));
        row.setOnClickListener(v -> {
            if (on) {
                run(() -> {
                    client.removeQosRule(rule);
                    return true;
                }, ok -> {
                    toast("Prioridade removida");
                    loadClientsKeep();
                });
            } else {
                show(dialog("Dar prioridade a " + name + "?")
                        .setMessage("Quando a internet estiver cheia, o que este aparelho envia passa na frente "
                                + "(bom para jogo online e chamada de vídeo).\n\n"
                                + "Não limita a velocidade de ninguém, e o download quase não muda: quem controla "
                                + "é a operadora. O app liga o QoS do mesh se estiver desligado.")
                        .setPositiveButton("Dar prioridade", (dd, w) -> run(() -> {
                            client.prioritize(mac, name);
                            return true;
                        }, ok -> {
                            toast("Prioridade ligada");
                            loadClientsKeep();
                        }))
                        .setNegativeButton("Cancelar", null));
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        lp.topMargin = Ui.dp(this, 8);
        row.setLayoutParams(lp);
        return row;
    }

    private boolean matchesFilter(JSONObject c) {
        String t = c.optString("AccessType");
        switch (clientFilter) {
            case "5": return "2".equals(t);
            case "2.4": return "1".equals(t);
            case "eth": return "0".equals(t);
            default: return true;
        }
    }

    private static boolean rssiOk(JSONObject c) {
        String r = c.optString("Rssi");
        return !r.isEmpty() && !"0".equals(r) && !"0".equals(c.optString("AccessType"));
    }

    private void renameNode(String name, String mac) {
        LinearLayout box = dialogBox();
        box.addView(Ui.fieldLabel(this, "Nome do ponto do mesh"));
        EditText e = Ui.input(this, "Ex.: Sala, Quarto, Cozinha", name, false);
        box.addView(e);
        TextView mt = Ui.text(this, mac, 12.5f, Ui.OUTLINE, 400);
        mt.setPadding(Ui.dp(this, 16), 0, 0, 0);
        box.addView(mt);
        show(dialog("Renomear ponto do mesh")
                .setView(box)
                .setPositiveButton("Salvar", (dd, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) return;
                    run(() -> {
                        client.renameClient(mac, n);
                        return true;
                    }, ok -> {
                        toast("Ponto renomeado");
                        showTab(0);
                    });
                })
                .setNegativeButton("Cancelar", null));
    }

    private void renameDialog(String name, String mac) {
        LinearLayout box = dialogBox();
        EditText e = Ui.input(this, "Nome", name.equalsIgnoreCase(mac) ? "" : name, false);
        box.addView(e);
        show(dialog("Renomear")
                .setView(box)
                .setPositiveButton("Salvar", (dd, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) return;
                    run(() -> {
                        client.renameClient(mac, n);
                        return true;
                    }, ok -> {
                        toast("Renomeado");
                        loadClients();
                    });
                })
                .setNegativeButton("Cancelar", null));
    }

    private void confirmBlock(String name, String mac) {
        show(dialog("Bloquear " + name + "?")
                .setMessage("O aparelho sai do Wi-Fi e não volta até você desbloquear.\n\n"
                        + "O app liga a \"Lista negra\" nas redes ativas (nunca a White List). "
                        + "Aparelhos no cabo não são afetados.")
                .setPositiveButton("Bloquear", (dd, w) -> run(() -> {
                    List<String> enabled = new ArrayList<>();
                    for (ZteClient.Ssid s : client.ssids()) if (s.enabled()) enabled.add(s.id());
                    String inst = client.block(mac, name, enabled);
                    if (inst != null) prefs.edit().putString("blk_" + mac, inst + "|" + safeName(name)).apply();
                    return true;
                }, ok -> {
                    toast("Bloqueado");
                    loadClientsKeep();
                }))
                .setNegativeButton("Cancelar", null));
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
        run(() -> {
            client.unblock(mac, fi, fn);
            return true;
        }, ok -> {
            prefs.edit().remove("blk_" + mac).apply();
            toast("Desbloqueado");
            loadClientsKeep();
        });
    }

    /** Recarrega a lista mantendo o aparelho selecionado. */
    private void loadClientsKeep() {
        String keep = selectedMac;
        content.removeAllViews();
        loadClients();
        selectedMac = keep;
    }

    private static String safeName(String n) {
        String s = n == null ? "" : n.replaceAll("[^A-Za-z0-9_-]", "");
        if (s.isEmpty()) s = "bloq";
        return s.length() > 10 ? s.substring(0, 10) : s;
    }

    // ================================================================= WI-FI

    private void loadWifi() {
        content.addView(Ui.header(this, "Carregando…", "Wi-Fi", null));
        run(() -> {
            List<ZteClient.Ssid> l = client.ssids();
            try {
                bandSteer = client.bandSteering() ? 1 : 0;
            } catch (ZteClient.SessionExpired e) {
                throw e;
            } catch (Exception e) {
                bandSteer = -1;
            }
            return l;
        }, list -> {
            lastSsids = list;
            if (currentTab == 2) renderWifi();
        });
    }

    private void renderWifi() {
        List<ZteClient.Ssid> list = lastSsids;
        content.removeAllViews();
        int on = 0;
        for (ZteClient.Ssid s : list) if (s.enabled()) on++;
        content.addView(Ui.header(this, on + (on == 1 ? " rede ligada" : " redes ligadas"), "Wi-Fi", null));
        if (list.isEmpty()) return;

        // rede principal = nome do SSID1 (junta 2.4 e 5 GHz com o mesmo nome)
        String mainName = list.get(0).name();
        List<ZteClient.Ssid> main = new ArrayList<>(), others = new ArrayList<>(), disabled = new ArrayList<>();
        for (ZteClient.Ssid s : list) {
            if (s.name() != null && s.name().equals(mainName) && (s.enabled() || s == list.get(0))) main.add(s);
            else if (s.enabled()) others.add(s);
            else disabled.add(s);
        }
        content.addView(heroWifi(main));

        // direcionamento de banda
        if (bandSteer >= 0) {
            boolean bsOn = bandSteer == 1;
            FrameLayout tg = Ui.toggle(this, bsOn);
            LinearLayout row = Ui.listRow(this, null, false, 0, 0, "Direcionamento de banda",
                    bsOn ? "Ligado: o mesh empurra os aparelhos para o 5 GHz quando o sinal é bom"
                       : "Desligado: cada aparelho escolhe a faixa sozinho", tg);
            row.setOnClickListener(v -> show(dialog(bsOn ? "Desligar o direcionamento?" : "Ligar o direcionamento?")
                    .setMessage(bsOn
                            ? "Os aparelhos passam a escolher sozinhos entre 2.4 e 5 GHz. O Wi-Fi pode piscar por alguns segundos."
                            : "O mesh passa a empurrar os aparelhos para o 5 GHz quando o sinal permite. "
                            + "A rede de 5 GHz fica com o mesmo nome e senha da de 2.4 GHz. O Wi-Fi pode piscar por alguns segundos.")
                    .setPositiveButton(bsOn ? "Desligar" : "Ligar", (dd, w) -> run(() -> {
                        client.setBandSteering(!bsOn);
                        return client.bandSteering();
                    }, now -> {
                        bandSteer = now ? 1 : 0;
                        toast(now ? "Direcionamento ligado" : "Direcionamento desligado");
                        renderWifi();
                    }))
                    .setNegativeButton("Cancelar", null)));
            List<View> one = new ArrayList<>();
            one.add(row);
            LinearLayout g = Ui.group(this, one, Ui.S1);
            content.addView(g, Ui.lp(this, Ui.MATCH, Ui.WRAP, 12));
        }

        if (!others.isEmpty()) {
            content.addView(Ui.groupLabel(this, "Outras redes"));
            List<View> rows = new ArrayList<>();
            for (ZteClient.Ssid s : others) rows.add(ssidRow(s));
            content.addView(Ui.group(this, rows, Ui.S1));
        }

        if (!disabled.isEmpty()) {
            LinearLayout head = Ui.hbox(this);
            TextView lbl = Ui.groupLabel(this, disabled.size() + " redes desligadas");
            head.addView(lbl, new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
            TextView tog = Ui.text(this, showDisabled ? "Ocultar" : "Mostrar", 14, Ui.PRI, 650);
            tog.setPadding(Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 8), Ui.dp(this, 8));
            tog.setOnClickListener(v -> {
                showDisabled = !showDisabled;
                renderWifi();
            });
            head.addView(tog);
            content.addView(head);
            if (showDisabled) {
                List<View> rows = new ArrayList<>();
                for (ZteClient.Ssid s : disabled) rows.add(ssidRow(s));
                content.addView(Ui.group(this, rows, Ui.S1));
            }

            // criar rede de visitante
            ZteClient.Ssid guest = disabled.get(0);
            for (ZteClient.Ssid s : disabled) if ("2.4GHz".equals(s.band)) { guest = s; break; }
            final ZteClient.Ssid g = guest;
            LinearLayout add = Ui.hbox(this);
            Ui.bg(add, Ui.outlined(this, Ui.OUTLINE, 28, true), Ui.alpha(Ui.ON, .12f));
            add.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
            FrameLayout plus = Ui.iconButton(this, R.drawable.ic_plus, Ui.TER_C, Ui.ON_TER_C, 44, 14, null);
            plus.setClickable(false);
            add.addView(plus);
            LinearLayout tx = Ui.vbox(this);
            tx.setPadding(Ui.dp(this, 14), 0, 0, 0);
            tx.addView(Ui.text(this, "Criar rede de visitante", 16, Ui.ON, 650));
            TextView st = Ui.text(this, "Liga a " + g.ap.get("Alias") + " (" + nz(g.band) + ") com nome e senha próprios", 13, Ui.ONV, 400);
            st.setPadding(0, Ui.dp(this, 4), 0, 0);
            tx.addView(st);
            add.addView(tx, new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
            add.setOnClickListener(v -> editSsid(g, "", "Visitantes", true));
            content.addView(add, Ui.lp(this, Ui.MATCH, Ui.WRAP, 14));
        }
    }

    private View heroWifi(List<ZteClient.Ssid> group) {
        ZteClient.Ssid first = group.get(0);
        LinearLayout hero = Ui.card(this, Ui.PRI_C, 40, 20);
        hero.setBackground(Ui.shape(this, Ui.PRI_C, 40, 40, 40, 16));
        TextView cap = Ui.text(this, "REDE PRINCIPAL", 13, Ui.alpha(Ui.ON_PRI_C, .85f), 650);
        cap.setLetterSpacing(0.05f);
        hero.addView(cap);
        TextView nm = Ui.oneLine(Ui.text(this, first.name(), 30, Ui.ON_PRI_C, 800));
        nm.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 14));
        hero.addView(nm);

        LinearLayout pw = Ui.hbox(this);
        pw.setBackground(Ui.round(this, Ui.ON_PRI, 20));
        pw.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        TextView pwText = Ui.oneLine(Ui.text(this, "••••••••••", 18, Ui.ON_PRI_C, 500));
        pw.addView(pwText, new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
        FrameLayout eye = Ui.iconButton(this, R.drawable.ic_eye, Ui.PRI_C, Ui.ON_PRI_C, 44, 22, "Mostrar senha");
        FrameLayout cp = Ui.iconButton(this, R.drawable.ic_copy, Ui.PRI_C, Ui.ON_PRI_C, 44, 14, "Copiar senha");
        pw.addView(eye);
        pw.addView(cp, gapLeft(8));
        hero.addView(pw);
        final String[] cached = {null};
        eye.setOnClickListener(v -> {
            if (cached[0] != null) {
                boolean shown = !pwText.getText().toString().startsWith("•");
                pwText.setText(shown ? "••••••••••" : cached[0]);
                return;
            }
            run(() -> client.wifiPassword(first), p -> {
                cached[0] = p;
                pwText.setText(p);
            });
        });
        cp.setOnClickListener(v -> {
            if (cached[0] != null) {
                copy("wifi", cached[0]);
                toast("Senha copiada");
                return;
            }
            run(() -> client.wifiPassword(first), p -> {
                cached[0] = p;
                copy("wifi", p);
                toast("Senha copiada");
            });
        });

        LinearLayout bands = Ui.hbox(this);
        bands.setPadding(0, Ui.dp(this, 14), 0, 0);
        for (int i = 0; i < group.size(); i++) {
            ZteClient.Ssid s = group.get(i);
            TextView c = s.enabled()
                    ? Ui.chip(this, nz(s.band).replace("GHz", " GHz") + " · ligada", Ui.PRI, Ui.ON_PRI)
                    : Ui.outlineChip(this, nz(s.band).replace("GHz", " GHz") + " · desligada", Ui.PRI, Ui.ON_PRI_C);
            c.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, Ui.WRAP, 1f);
            if (i > 0) p.leftMargin = Ui.dp(this, 8);
            bands.addView(c, p);
        }
        hero.addView(bands);

        LinearLayout btns = Ui.hbox(this);
        btns.setPadding(0, Ui.dp(this, 10), 0, 0);
        TextView edit = Ui.button(this, "Editar", Ui.ON_HERO, 26, 0);
        TextView share = Ui.button(this, "QR code", Ui.HERO_OUTLINE, 16, R.drawable.ic_qr);
        btns.addView(edit, Ui.weighted(this, 52, 1, 0));
        btns.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        btns.addView(share, Ui.weighted(this, 52, 1, 0));
        hero.addView(btns);
        edit.setOnClickListener(v -> run(() -> client.wifiPassword(first), p -> editGroup(group, p)));
        share.setOnClickListener(v -> run(() -> client.wifiPassword(first), p -> showQr(first.name(), p, first.hidden())));
        return hero;
    }

    private View ssidRow(ZteClient.Ssid s) {
        FrameLayout tg = Ui.toggle(this, s.enabled());
        String sub = s.ap.get("Alias") + " · " + nz(s.band).replace("GHz", " GHz")
                + (s.enabled() ? (s.hidden() ? " · oculta" : " · WPA2") : " · desligada");
        LinearLayout row = Ui.listRow(this, null, false, 0, 0, s.name(), sub, tg);
        row.setOnClickListener(v -> run(() -> client.wifiPassword(s), p -> editSsid(s, p, s.name(), s.enabled())));
        tg.setOnClickListener(v -> run(() -> client.wifiPassword(s), p -> {
            if (p != null && p.length() >= 8 && p.length() <= 63 && s.editable()) {
                run(() -> {
                    client.saveSsid(s, s.name(), p, !s.enabled(), s.hidden());
                    return true;
                }, ok -> {
                    toast(s.enabled() ? "Rede desligada" : "Rede ligada");
                    loadWifiAgain();
                });
            } else {
                editSsid(s, "", s.name(), true);
            }
        }));
        return row;
    }

    private void loadWifiAgain() {
        content.removeAllViews();
        loadWifi();
    }

    /** Edita nome/senha de todas as faixas da rede principal de uma vez. */
    private void editGroup(List<ZteClient.Ssid> group, String currentPw) {
        LinearLayout box = dialogBox();
        box.addView(Ui.fieldLabel(this, "Nome da rede"));
        EditText name = Ui.input(this, "Nome", group.get(0).name(), false);
        box.addView(name);
        box.addView(Ui.fieldLabel(this, "Senha (8 a 63 caracteres)"));
        EditText pw = Ui.input(this, "Senha", validPw(currentPw) ? currentPw : "", false);
        box.addView(pw);
        CheckBox hide = check("Ocultar nome da rede", group.get(0).hidden());
        box.addView(hide);
        TextView warn = Ui.text(this, "Vale para " + group.size() + (group.size() == 1 ? " faixa" : " faixas")
                + ". Se você estiver nessa rede, o celular vai cair e reconectar.", 12.5f, Ui.TER, 400);
        warn.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), 0, Ui.dp(this, 4));
        box.addView(warn);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        show(dialog("Editar " + group.get(0).name())
                .setView(sv)
                .setPositiveButton("Salvar", (dd, w) -> {
                    String n = name.getText().toString().trim();
                    String p = pw.getText().toString();
                    boolean h = hide.isChecked();
                    run(() -> {
                        for (ZteClient.Ssid s : group) client.saveSsid(s, n, p, s.enabled(), h);
                        return true;
                    }, ok -> {
                        toast("Wi-Fi salvo");
                        loadWifiAgain();
                    });
                })
                .setNegativeButton("Cancelar", null));
    }

    private void showQr(String ssid, String pass, boolean hidden) {
        LinearLayout box = dialogBox();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        android.widget.ImageView iv = new android.widget.ImageView(this);
        try {
            iv.setImageBitmap(Qr.bitmap(Qr.wifiPayload(ssid, pass, hidden), 720));
        } catch (Exception e) {
            error("Não consegui gerar o QR: " + e.getMessage());
            return;
        }
        iv.setBackground(Ui.round(this, Color.WHITE, 20));
        int pad = Ui.dp(this, 10);
        iv.setPadding(pad, pad, pad, pad);
        box.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 250), Ui.dp(this, 250)));
        TextView t = Ui.text(this, "Aponte a câmera do outro celular para entrar em \"" + ssid + "\"", 13.5f, Ui.ONV, 400);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(this, 12), 0, 0);
        box.addView(t);
        show(dialog(ssid)
                .setView(box)
                .setPositiveButton("Fechar", null)
                .setNeutralButton("Compartilhar texto", (dd, w) -> {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_TEXT, "Wi-Fi: " + ssid + "\nSenha: " + pass);
                    startActivity(Intent.createChooser(i, "Compartilhar Wi-Fi"));
                }));
    }

    private void editSsid(ZteClient.Ssid s, String currentPw, String suggestedName, boolean enable) {
        if (!s.editable()) {
            error("Essa rede usa um modo de segurança que o app ainda não edita. Use a página web.");
            return;
        }
        LinearLayout box = dialogBox();
        box.addView(Ui.fieldLabel(this, "Nome da rede"));
        EditText name = Ui.input(this, "Nome", suggestedName, false);
        box.addView(name);
        box.addView(Ui.fieldLabel(this, "Senha (8 a 63 caracteres)"));
        EditText pw = Ui.input(this, "Senha", validPw(currentPw) ? currentPw : "", false);
        box.addView(pw);
        CheckBox en = check("Rede ligada", enable);
        box.addView(en);
        CheckBox hide = check("Ocultar nome da rede", s.hidden());
        box.addView(hide);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        show(dialog(s.ap.get("Alias") + " · " + nz(s.band).replace("GHz", " GHz"))
                .setView(sv)
                .setPositiveButton("Salvar", (dd, w) -> {
                    String n = name.getText().toString().trim();
                    String p = pw.getText().toString();
                    boolean e = en.isChecked(), h = hide.isChecked();
                    run(() -> {
                        client.saveSsid(s, n, p, e, h);
                        return true;
                    }, ok -> {
                        toast("Wi-Fi salvo");
                        loadWifiAgain();
                    });
                })
                .setNeutralButton(s.enabled() && validPw(currentPw) ? "QR code" : null,
                        s.enabled() && validPw(currentPw) ? (dd, w) -> showQr(s.name(), currentPw, s.hidden()) : null)
                .setNegativeButton("Cancelar", null));
    }

    private static boolean validPw(String p) {
        return p != null && p.trim().length() >= 8 && p.length() <= 63;
    }

    // ================================================================= AJUSTES

    static class SettingsData {
        List<ZteClient.Radio> radios;
        Map<String, String> sntp;
        Map<String, String> dev;
        Map<String, String> dhcp;
    }

    private void loadSettings() {
        content.addView(Ui.header(this, "Carregando…", "Ajustes", null));
        run(() -> {
            SettingsData d = new SettingsData();
            d.radios = client.radios();
            d.sntp = client.sntp();
            try {
                d.dhcp = client.dhcpConfig();
            } catch (ZteClient.SessionExpired e) {
                throw e;
            } catch (Exception e) {
                d.dhcp = null;
            }
            try {
                d.dev = client.deviceInfo();
            } catch (ZteClient.SessionExpired e) {
                throw e;
            } catch (Exception e) {
                d.dev = new HashMap<>();
            }
            return d;
        }, d -> {
            if (currentTab != 3) return;
            content.removeAllViews();
            String cap = (nz(d.dev.get("ModelName")) + " · " + nz(d.dev.get("SoftwareVer"))).trim();
            content.addView(Ui.header(this, cap.equals("·") ? host() : cap, "Ajustes", null));

            // ---- rádios
            LinearLayout grid = Ui.hbox(this);
            grid.setGravity(Gravity.TOP);
            boolean dfsWarn = false;
            String dfsCh = null;
            for (int i = 0; i < d.radios.size(); i++) {
                ZteClient.Radio r = d.radios.get(i);
                boolean dfs = !r.auto() && isDfs(r.band(), r.cfg.get("Channel"));
                if (dfs) {
                    dfsWarn = true;
                    dfsCh = r.cfg.get("Channel");
                }
                if (i > 0) grid.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 10), 1));
                grid.addView(radioCard(r, dfs), Ui.weighted(this, 0, 1, 0));
            }
            content.addView(grid);
            if (dfsWarn) {
                LinearLayout w = Ui.hbox(this);
                w.setGravity(Gravity.TOP);
                w.setBackground(Ui.round(this, Ui.TER_C, 20));
                w.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
                w.addView(Ui.icon(this, R.drawable.ic_warning, Ui.ON_TER_C, 20));
                TextView wt = Ui.text(this, "Canal " + dfsCh + " é DFS: se o mesh detectar radar, o 5 GHz cai por "
                        + "alguns minutos, e alguns aparelhos não enxergam esse canal.", 13, Ui.ON_TER_C, 400);
                wt.setPadding(Ui.dp(this, 10), 0, 0, 0);
                w.addView(wt, new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
                content.addView(w, Ui.lp(this, Ui.MATCH, Ui.WRAP, 10));
            }
            TextView scanBtn = Ui.button(this, "Encontrar o melhor canal", Ui.TONAL, 24, R.drawable.ic_radar);
            scanBtn.setOnClickListener(v -> openChannelScan());
            content.addView(scanBtn, Ui.lp(this, Ui.MATCH, Ui.dp(this, 52), 10));
            TextView mapBtn2 = Ui.button(this, "Mapa de sinal da casa", Ui.TONAL, 24, R.drawable.ic_map);
            mapBtn2.setOnClickListener(v -> openMaps());
            content.addView(mapBtn2, Ui.lp(this, Ui.MATCH, Ui.dp(this, 52), 10));

            // ---- hora
            LinearLayout ntp = Ui.card(this, Ui.S1, 32, 18);
            LinearLayout nh = Ui.hbox(this);
            LinearLayout nt = Ui.vbox(this);
            nt.addView(Ui.text(this, "Hora (NTP)", 13, Ui.ONV, 400));
            String time = nz(d.sntp.get("CurrentLocalTime"));
            String nice = time.length() >= 16 ? time.substring(11, 16) + " · " + time.substring(8, 10) + "/" + time.substring(5, 7) : time;
            TextView tt = Ui.text(this, nice, 22, Ui.ON, 750);
            tt.setPadding(0, Ui.dp(this, 4), 0, 0);
            nt.addView(tt);
            nh.addView(nt, new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
            String code = d.sntp.get("SynStatusCode");
            if (code != null) nh.addView(Ui.chip(this, "código " + code, Ui.TER_C, Ui.ON_TER_C));
            ntp.addView(nh);
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i <= 5; i++) {
                String v = d.sntp.get("NtpServer" + i);
                if (v != null && !v.isEmpty()) sb.append(sb.length() > 0 ? "\n" : "").append(v);
            }
            TextView servers = Ui.text(this, sb.length() == 0 ? "Nenhum servidor" : sb.toString(), 13.5f, Ui.ONV, 400);
            servers.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 12));
            ntp.addView(servers);
            TextView edit = Ui.button(this, "Editar servidores", Ui.TONAL, 24, 0);
            edit.setOnClickListener(v -> sntpDialog(d.sntp));
            ntp.addView(edit, Ui.lp(this, Ui.MATCH, Ui.dp(this, 48), 0));
            content.addView(ntp, Ui.lp(this, Ui.MATCH, Ui.WRAP, 12));

            // ---- DNS
            if (d.dhcp != null && d.dhcp.get("IPAddr") != null) {
                LinearLayout dn = Ui.card(this, Ui.S1, 32, 18);
                dn.addView(Ui.text(this, "DNS da casa", 13, Ui.ONV, 400));
                boolean isp = !"0".equals(d.dhcp.get("DnsServerSource"));
                String d1 = nz(d.dhcp.get("DNSServer1")), d2 = nz(d.dhcp.get("DNSServer2"));
                TextView dt = Ui.text(this, isp ? "Da operadora" : dnsName(d1), 22, Ui.ON, 750);
                dt.setPadding(0, Ui.dp(this, 4), 0, 0);
                dn.addView(dt);
                String sub = isp ? "O mesh repassa o DNS que recebe da internet"
                        : d1 + ("0.0.0.0".equals(d2) || d2.isEmpty() ? "" : "\n" + d2);
                TextView ds = Ui.text(this, sub, 13.5f, Ui.ONV, 400);
                ds.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 12));
                dn.addView(ds);
                TextView de = Ui.button(this, "Trocar DNS", Ui.TONAL, 24, 0);
                de.setOnClickListener(v -> dnsDialog(isp, d1, d2));
                dn.addView(de, Ui.lp(this, Ui.MATCH, Ui.dp(this, 48), 0));
                content.addView(dn, Ui.lp(this, Ui.MATCH, Ui.WRAP, 12));
            }
            TextView diagBtn = Ui.button(this, "Diagnóstico (ping e traceroute)", Ui.TONAL, 24, R.drawable.ic_radar);
            diagBtn.setOnClickListener(v -> openDiag());
            content.addView(diagBtn, Ui.lp(this, Ui.MATCH, Ui.dp(this, 52), 12));

            // ---- segundo plano
            content.addView(Ui.sectionTitle(this, "Segundo plano", null));
            List<View> bgRows = new ArrayList<>();
            boolean monOn = Monitor.enabled(this);
            FrameLayout t1 = Ui.toggle(this, monOn);
            LinearLayout r1 = Ui.listRow(this, null, false, 0, 0, "Monitorar em segundo plano",
                    "Atualiza o widget e o consumo · só no Wi-Fi", t1);
            r1.setOnClickListener(v -> setMonitor(!monOn));
            bgRows.add(r1);
            if (monOn) {
                boolean al = Monitor.alertsOn(this);
                FrameLayout t2 = Ui.toggle(this, al);
                LinearLayout r2 = Ui.listRow(this, null, false, 0, 0, "Avisar aparelho novo",
                        "Notificação quando um desconhecido entra no Wi-Fi", t2);
                r2.setOnClickListener(v -> {
                    prefs.edit().putBoolean("mon_alerts", !al).apply();
                    if (!al) askNotificationPermission();
                    showTab(3);
                });
                bgRows.add(r2);
                LinearLayout r3 = Ui.hbox(this);
                r3.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
                r3.addView(Ui.text(this, "Checar a cada", 16, Ui.ON, 650), new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
                int cur = Monitor.intervalMin(this);
                for (int m : new int[]{15, 30, 60}) {
                    TextView chip = Ui.filterChip(this, m + " min", cur == m);
                    chip.setOnClickListener(v -> {
                        prefs.edit().putInt("mon_min", m).apply();
                        Monitor.schedule(this);
                        showTab(3);
                    });
                    r3.addView(chip);
                }
                bgRows.add(r3);
            }
            content.addView(Ui.group(this, bgRows, Ui.S1));
            TextView wh = Ui.text(this, "Widget: segure o dedo na tela inicial → Widgets → Mesh ZTE.", 12.5f, Ui.OUTLINE, 400);
            wh.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), 0, Ui.dp(this, 4));
            content.addView(wh);

            // ---- sistema
            LinearLayout sys = Ui.hbox(this);
            TextView reboot = Ui.button(this, "Reiniciar mesh", Ui.DANGER, 30, R.drawable.ic_power);
            TextView logout = Ui.button(this, "Sair", Ui.OUTLINED, 18, R.drawable.ic_logout);
            sys.addView(reboot, Ui.weighted(this, 60, 1.3f, 0));
            sys.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 10), 1));
            sys.addView(logout, Ui.weighted(this, 60, 1f, 0));
            content.addView(sys, Ui.lp(this, Ui.MATCH, Ui.WRAP, 12));
            reboot.setOnClickListener(v -> confirmReboot());
            logout.setOnClickListener(v -> {
                prefs.edit().remove("pass").putBoolean("mon_on", false).apply();
                Monitor.schedule(this);
                final ZteClient cl = client;
                if (cl != null) bg.execute(cl::logout);
                client = null;
                buildLogin(null);
            });
            TextView ver = Ui.text(this, "Mesh ZTE " + BuildConfig.VERSION_NAME, 12, Ui.OUTLINE, 400);
            ver.setGravity(Gravity.CENTER);
            ver.setPadding(0, Ui.dp(this, 16), 0, 0);
            content.addView(ver);
        });
    }

    private View radioCard(ZteClient.Radio r, boolean dfs) {
        LinearLayout c = Ui.card(this, Ui.S1, 32, 16);
        c.addView(Ui.text(this, "Rádio " + r.band().replace("GHz", " GHz"), 13, Ui.ONV, 400));
        TextView big = Ui.text(this, nz(r.cfg.get("Channel")), 44, dfs ? Ui.TER : Ui.PRI, 800);
        big.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        c.addView(big);
        c.addView(Ui.oneLine(Ui.text(this, (r.auto() ? "automático" : "canal fixo") + " · " + nz(r.cfg.get("BandWidth")),
                13, Ui.ONV, 400)));
        LinearLayout seg = Ui.hbox(this);
        seg.setPadding(0, Ui.dp(this, 12), 0, 0);
        TextView auto = segButton("Auto", r.auto(), true);
        TextView fixed = segButton("Fixo", !r.auto(), false);
        seg.addView(auto, Ui.weighted(this, 40, 1, 0));
        seg.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 2), 1));
        seg.addView(fixed, Ui.weighted(this, 40, 1, 0));
        c.addView(seg);
        auto.setOnClickListener(v -> {
            if (r.auto()) return;
            show(dialog("Canal automático no " + r.band().replace("GHz", " GHz") + "?")
                    .setMessage("O Wi-Fi dessa faixa pisca por alguns segundos enquanto o mesh escolhe o canal.")
                    .setPositiveButton("Mudar", (dd, w) -> run(() -> {
                        client.saveRadio(r, null, r.cfg.get("BandWidth"));
                        return true;
                    }, ok -> {
                        toast("Canal automático ligado");
                        showTab(3);
                    }))
                    .setNegativeButton("Cancelar", null));
        });
        fixed.setOnClickListener(v -> radioDialog(r, false));
        c.setOnClickListener(v -> radioDialog(r, r.auto()));
        return c;
    }

    private TextView segButton(String s, boolean selected, boolean left) {
        TextView t = Ui.text(this, s, 13, selected ? Ui.ON_PRI : Ui.ON, selected ? 750 : 600);
        t.setGravity(Gravity.CENTER);
        float a = left ? 20 : 6, b = left ? 6 : 20;
        Ui.bg(t, Ui.shape(this, selected ? Ui.PRI : Ui.S4, a, b, b, a), Ui.alpha(Ui.ON, .15f));
        t.setClickable(true);
        return t;
    }

    private void radioDialog(ZteClient.Radio r, boolean keepAuto) {
        LinearLayout box = dialogBox();
        box.addView(Ui.fieldLabel(this, "Largura de banda"));
        List<String> widths = new ArrayList<>(r.channelsByWidth.keySet());
        if (widths.isEmpty()) widths.add(r.cfg.get("BandWidth"));
        Spinner wsp = new Spinner(this);
        wsp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, widths));
        int wi = widths.indexOf(r.cfg.get("BandWidth"));
        if (wi >= 0) wsp.setSelection(wi);
        box.addView(wsp);
        box.addView(Ui.space(this, 14));
        box.addView(Ui.fieldLabel(this, "Canal"));
        Spinner csp = new Spinner(this);
        box.addView(csp);
        TextView note = Ui.text(this, "", 12.5f, Ui.TER, 400);
        note.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), 0, 0);
        box.addView(note);

        Runnable fill = () -> {
            String w = (String) wsp.getSelectedItem();
            String list = r.channelsByWidth.get(w);
            List<String> ch = new ArrayList<>();
            ch.add("Automático");
            if (list != null) ch.addAll(Arrays.asList(list.split(",")));
            csp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, ch));
            if (!r.auto() && !keepAuto) {
                int ci = ch.indexOf(r.cfg.get("Channel"));
                csp.setSelection(ci > 0 ? ci : (ch.size() > 1 ? 1 : 0));
            } else if (!keepAuto && ch.size() > 1) {
                csp.setSelection(1);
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
                        ? "Canal DFS: o mesh precisa sair dele se detectar radar (a rede cai por alguns minutos) "
                        + "e alguns aparelhos não enxergam esse canal."
                        : "");
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });

        show(dialog("Rádio " + r.band().replace("GHz", " GHz"))
                .setView(box)
                .setPositiveButton("Salvar", (dd, w) -> {
                    String width = (String) wsp.getSelectedItem();
                    String c = (String) csp.getSelectedItem();
                    String channel = "Automático".equals(c) ? null : c;
                    run(() -> {
                        client.saveRadio(r, channel, width);
                        return true;
                    }, ok -> {
                        toast("Rádio salvo. O Wi-Fi pode piscar por alguns segundos.");
                        showTab(3);
                    });
                })
                .setNegativeButton("Cancelar", null));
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

    // ================================================================= DNS

    private static final String[][] DNS_PRESETS = {
            {"AdGuard", "94.140.14.14", "94.140.15.15", "Bloqueia anúncios e rastreadores"},
            {"AdGuard Família", "94.140.14.15", "94.140.15.16", "Anúncios + sites adultos, busca segura"},
            {"Cloudflare", "1.1.1.1", "1.0.0.1", "Rápido, não bloqueia nada"},
            {"Cloudflare Família", "1.1.1.3", "1.0.0.3", "Bloqueia malware e sites adultos"},
            {"Google", "8.8.8.8", "8.8.4.4", "Padrão, não bloqueia nada"},
            {"Quad9", "9.9.9.9", "149.112.112.112", "Bloqueia sites de golpe e malware"},
    };

    private static String dnsName(String ip) {
        for (String[] p : DNS_PRESETS) if (p[1].equals(ip)) return p[0];
        return "Personalizado";
    }

    private void dnsDialog(boolean isp, String cur1, String cur2) {
        LinearLayout box = dialogBox();
        EditText f1 = Ui.input(this, "DNS primário", isp ? "" : cur1, false);
        EditText f2 = Ui.input(this, "DNS secundário (opcional)", isp || "0.0.0.0".equals(cur2) ? "" : cur2, false);
        boolean[] useIsp = {isp};
        List<TextView> chips = new ArrayList<>();
        TextView desc = Ui.text(this, "", 13, Ui.ONV, 400);
        LinearLayout fields = Ui.vbox(this);
        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            fields.setVisibility(useIsp[0] ? View.GONE : View.VISIBLE);
            String a = f1.getText().toString().trim();
            String txt = "O mesh repassa o DNS da operadora.";
            if (!useIsp[0]) {
                txt = "Endereços próprios.";
                for (String[] p : DNS_PRESETS) if (p[1].equals(a)) txt = p[3] + ".";
            }
            desc.setText(txt);
            for (int i = 0; i < chips.size(); i++) {
                boolean sel = i == 0 ? useIsp[0] : (!useIsp[0] && DNS_PRESETS[i - 1][1].equals(a));
                chips.get(i).setBackground(Ui.round(this, sel ? Ui.SEC_C : Ui.S3, 10));
                chips.get(i).setTextColor(sel ? Ui.ON_SEC_C : Ui.ONV);
            }
        };
        android.widget.GridLayout grid = new android.widget.GridLayout(this);
        grid.setColumnCount(2);
        String[] labels = new String[DNS_PRESETS.length + 1];
        labels[0] = "Da operadora";
        for (int i = 0; i < DNS_PRESETS.length; i++) labels[i + 1] = DNS_PRESETS[i][0];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView c = Ui.filterChip(this, labels[i], false);
            c.setGravity(Gravity.CENTER);
            c.setOnClickListener(v -> {
                if (idx == 0) useIsp[0] = true;
                else {
                    useIsp[0] = false;
                    f1.setText(DNS_PRESETS[idx - 1][1]);
                    f2.setText(DNS_PRESETS[idx - 1][2]);
                }
                refresh[0].run();
            });
            android.widget.GridLayout.LayoutParams gp = new android.widget.GridLayout.LayoutParams(
                    android.widget.GridLayout.spec(i / 2), android.widget.GridLayout.spec(i % 2, 1f));
            gp.width = 0;
            gp.height = Ui.dp(this, 40);
            gp.setMargins(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
            chips.add(c);
            grid.addView(c, gp);
        }
        box.addView(grid);
        desc.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), 0, Ui.dp(this, 4));
        box.addView(desc);
        fields.addView(Ui.fieldLabel(this, "DNS primário"));
        fields.addView(f1);
        fields.addView(Ui.fieldLabel(this, "DNS secundário"));
        fields.addView(f2);
        box.addView(fields);
        TextView note = Ui.text(this, "Cada aparelho passa a usar o DNS novo quando reconectar no Wi-Fi.", 12.5f, Ui.OUTLINE, 400);
        note.setPadding(Ui.dp(this, 4), Ui.dp(this, 12), 0, 0);
        box.addView(note);
        android.text.TextWatcher tw = new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence a, int b, int c, int d) { }
            public void onTextChanged(CharSequence a, int b, int c, int d) { }
            public void afterTextChanged(android.text.Editable e) { refresh[0].run(); }
        };
        f1.addTextChangedListener(tw);
        refresh[0].run();
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        show(dialog("DNS da casa")
                .setView(sv)
                .setPositiveButton("Aplicar", (dd, w) -> {
                    String a = f1.getText().toString().trim(), b = f2.getText().toString().trim();
                    if (!useIsp[0]) {
                        if (!ZteClient.validIp(a) || (!b.isEmpty() && !ZteClient.validIp(b))) {
                            toast("Endereço de DNS inválido (use o formato 1.2.3.4)");
                            return;
                        }
                    }
                    run(() -> {
                        if (useIsp[0]) client.saveDns(null, null);
                        else client.saveDns(a, b);
                        return true;
                    }, ok -> {
                        toast("DNS aplicado");
                        showTab(3);
                    });
                })
                .setNegativeButton("Cancelar", null));
    }

    // ================================================================= DIAGNÓSTICO

    // ================================================================= VELOCIDADE

    private boolean speedScreen = false;
    private String whereLabel = null;
    private com.drxok.meshzte.core.SpeedTest speedRun = null;

    private void openSpeed() {
        speedScreen = true;
        diagScreen = false;
        channelScreen = false;
        mapScreen = null;
        buildNav();
        content.removeAllViews();
        scroll.scrollTo(0, 0);
        content.addView(simpleBack("Internet no seu celular", "Velocidade", () -> {
            if (speedRun != null) speedRun.cancel();
            showTab(0);
        }));

        LinearLayout hero = Ui.card(this, Ui.PRI_C, 32, 22);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView phase = Ui.text(this, "Pronto para medir", 15, Ui.ON_PRI_C, 500);
        TextView big = Ui.text(this, "—", 64, Ui.ON_PRI_C, 850);
        TextView unit = Ui.text(this, "Mbps", 16, Ui.ON_PRI_C, 500);
        phase.setGravity(Gravity.CENTER);
        big.setGravity(Gravity.CENTER);
        unit.setGravity(Gravity.CENTER);
        hero.addView(phase);
        hero.addView(big);
        hero.addView(unit);
        TextView where = Ui.text(this, whereLabel != null ? "Conectado em " + whereLabel : "", 13, Ui.ON_PRI_C, 400);
        where.setGravity(Gravity.CENTER);
        where.setPadding(0, Ui.dp(this, 10), 0, 0);
        hero.addView(where);
        content.addView(hero);

        LinearLayout row = Ui.hbox(this);
        row.setPadding(0, Ui.dp(this, 10), 0, 0);
        TextView[] vals = new TextView[3];
        String[] labels = {"Ping", "Download", "Upload"};
        for (int i = 0; i < 3; i++) {
            LinearLayout c = Ui.card(this, Ui.S1, 24, 14);
            c.addView(Ui.text(this, labels[i], 12.5f, Ui.ONV, 450));
            vals[i] = Ui.text(this, "—", 20, Ui.ON, 750);
            c.addView(vals[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.WRAP, 1f);
            if (i > 0) lp.leftMargin = Ui.dp(this, 8);
            row.addView(c, lp);
        }
        content.addView(row);

        TextView go = Ui.button(this, "Começar", Ui.FILLED, 26, 0);
        content.addView(go, Ui.lp(this, Ui.MATCH, Ui.dp(this, 56), 14));
        TextView note = Ui.text(this, "Mede a internet que chega no SEU celular agora (Wi-Fi + plano da Claro), "
                + "usando os servidores da Cloudflare. Gasta uns 100 a 300 MB. Para comparar cômodos, meça em cada um.",
                12.5f, Ui.OUTLINE, 400);
        note.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), 0);
        content.addView(note);

        content.addView(Ui.groupLabel(this, "Últimas medições"));
        LinearLayout hist = Ui.card(this, Ui.S1, 28, 16);
        content.addView(hist);
        renderSpeedHist(hist);

        go.setOnClickListener(v -> {
            if (speedRun != null) {
                speedRun.cancel();
                return;
            }
            com.drxok.meshzte.core.SpeedTest st = new com.drxok.meshzte.core.SpeedTest();
            speedRun = st;
            go.setText("Parar");
            for (TextView t : vals) t.setText("—");
            big.setText("…");
            final String w = whereLabel;
            bg.execute(() -> {
                com.drxok.meshzte.core.SpeedTest.Result r = null;
                String err = null;
                try {
                    r = st.run(new com.drxok.meshzte.core.SpeedTest.Listener() {
                        String cur = "";
                        public void phase(String n) {
                            cur = n;
                            ui.post(() -> {
                                phase.setText(n.equals("Ping") ? "Medindo o ping…" : n + "…");
                                if (n.equals("Upload") && vals[1].getText().equals("—")) { }
                            });
                        }
                        public void live(double mbps) {
                            ui.post(() -> {
                                big.setText(fmtMbps(mbps));
                                if (cur.equals("Download")) vals[1].setText(fmtMbps(mbps));
                                else if (cur.equals("Upload")) vals[2].setText(fmtMbps(mbps));
                            });
                        }
                    });
                } catch (Exception e) {
                    err = e.getMessage();
                }
                final com.drxok.meshzte.core.SpeedTest.Result fr = r;
                final String fe = err;
                ui.post(() -> {
                    speedRun = null;
                    if (!speedScreen) return;
                    go.setText("Medir de novo");
                    if (fr == null) {
                        phase.setText("Cancelado".equals(fe) ? "Cancelado" : "Falhou: " + (fe == null ? "sem internet?" : fe));
                        big.setText("—");
                        return;
                    }
                    vals[0].setText(fr.pingMs < 0 ? "—" : Math.round(fr.pingMs) + " ms");
                    vals[1].setText(fmtMbps(fr.downMbps));
                    vals[2].setText(fmtMbps(fr.upMbps));
                    big.setText(fmtMbps(fr.downMbps));
                    phase.setText("Download · jitter " + (fr.jitterMs < 0 ? "—" : Math.round(fr.jitterMs) + " ms"));
                    saveSpeed(fr, w);
                    renderSpeedHist(hist);
                });
            });
        });
    }

    private static String fmtMbps(double v) {
        if (v < 0) return "—";
        return v >= 100 ? String.valueOf(Math.round(v)) : String.format(java.util.Locale.US, "%.1f", v);
    }

    private void saveSpeed(com.drxok.meshzte.core.SpeedTest.Result r, String where) {
        try {
            org.json.JSONArray a = new org.json.JSONArray(prefs.getString("speed_hist", "[]"));
            JSONObject o = new JSONObject();
            o.put("t", System.currentTimeMillis());
            o.put("p", Math.round(r.pingMs));
            o.put("d", Math.round(r.downMbps * 10) / 10.0);
            o.put("u", Math.round(r.upMbps * 10) / 10.0);
            o.put("w", where == null ? "" : where);
            a.put(o);
            while (a.length() > 30) a.remove(0);
            prefs.edit().putString("speed_hist", a.toString()).apply();
        } catch (Exception ignored) { }
    }

    private void renderSpeedHist(LinearLayout box) {
        box.removeAllViews();
        try {
            org.json.JSONArray a = new org.json.JSONArray(prefs.getString("speed_hist", "[]"));
            if (a.length() == 0) {
                box.addView(Ui.text(this, "Nenhuma medição ainda.", 14, Ui.ONV, 400));
                return;
            }
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.US);
            for (int i = a.length() - 1; i >= Math.max(0, a.length() - 10); i--) {
                JSONObject o = a.getJSONObject(i);
                LinearLayout r = Ui.vbox(this);
                r.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
                LinearLayout l1 = Ui.hbox(this);
                l1.addView(Ui.text(this, f.format(new java.util.Date(o.optLong("t"))), 13, Ui.ONV, 450),
                        new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
                l1.addView(Ui.text(this, "↓ " + fmtMbps(o.optDouble("d", -1)) + "  ↑ " + fmtMbps(o.optDouble("u", -1))
                        + "  · " + o.optLong("p") + " ms", 13.5f, Ui.ON, 650));
                r.addView(l1);
                String w = o.optString("w");
                if (!w.isEmpty()) r.addView(Ui.oneLine(Ui.text(this, w, 12, Ui.OUTLINE, 400)));
                box.addView(r);
            }
        } catch (Exception e) {
            box.addView(Ui.text(this, "Sem histórico", 14, Ui.ONV, 400));
        }
    }

    private boolean diagScreen = false;
    private String diagOut = null;

    private void openDiag() {
        diagScreen = true;
        channelScreen = false;
        mapScreen = null;
        buildNav();
        content.removeAllViews();
        scroll.scrollTo(0, 0);
        content.addView(simpleBack("Feito pelo próprio mesh", "Diagnóstico", () -> showTab(3)));

        LinearLayout c = Ui.card(this, Ui.S1, 32, 18);
        c.addView(Ui.fieldLabel(this, "Endereço ou site"));
        EditText host = Ui.input(this, "8.8.8.8", prefs.getString("diag_host", "8.8.8.8"), false);
        c.addView(host);
        LinearLayout quick = Ui.hbox(this);
        quick.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 12));
        for (String q : new String[]{"8.8.8.8", "1.1.1.1", "google.com", "192.168.0.1"}) {
            TextView ch = Ui.filterChip(this, q, false);
            ch.setOnClickListener(v -> host.setText(q));
            quick.addView(ch);
            quick.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 6), 1));
        }
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(quick);
        c.addView(hs);
        LinearLayout btns = Ui.hbox(this);
        TextView ping = Ui.button(this, "Ping", Ui.FILLED, 24, 0);
        TextView trace = Ui.button(this, "Traceroute", Ui.TONAL, 24, 0);
        btns.addView(ping, Ui.weighted(this, 52, 1f, 0));
        btns.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 10), 1));
        btns.addView(trace, Ui.weighted(this, 52, 1f, 0));
        c.addView(btns);
        content.addView(c);

        TextView hint = Ui.text(this, "Ping: mede o tempo de resposta e a perda de pacotes.\n"
                + "Traceroute: mostra cada salto até o destino (o 1º costuma ser o modem da Claro, 192.168.0.1). "
                + "Pode levar até 1 minuto.", 12.5f, Ui.OUTLINE, 400);
        hint.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8), 0);
        content.addView(hint);

        LinearLayout res = Ui.card(this, Ui.S1, 28, 16);
        TextView summary = Ui.text(this, "", 20, Ui.ON, 750);
        TextView out = Ui.text(this, "", 12, Ui.ONV, 400);
        out.setTypeface(android.graphics.Typeface.MONOSPACE);
        out.setTextIsSelectable(true);
        out.setPadding(0, Ui.dp(this, 8), 0, 0);
        android.widget.HorizontalScrollView oh = new android.widget.HorizontalScrollView(this);
        oh.addView(out);
        res.addView(summary);
        res.addView(oh);
        res.setVisibility(diagOut == null ? View.GONE : View.VISIBLE);
        content.addView(res, Ui.lp(this, Ui.MATCH, Ui.WRAP, 12));
        if (diagOut != null) showDiag(diagOut, summary, out);

        View.OnClickListener go = v -> {
            String h = host.getText().toString().trim();
            if (h.isEmpty() || !h.matches("[A-Za-z0-9.:-]+")) {
                toast("Endereço inválido");
                return;
            }
            prefs.edit().putString("diag_host", h).apply();
            boolean isPing = v == ping;
            res.setVisibility(View.VISIBLE);
            summary.setText(isPing ? "Pingando " + h + "…" : "Rastreando " + h + "…");
            out.setText("");
            ping.setEnabled(false);
            trace.setEnabled(false);
            ping.setAlpha(.5f);
            trace.setAlpha(.5f);
            run(() -> isPing ? client.ping(h, 4) : client.traceroute(h), r -> {
                diagOut = r;
                if (!diagScreen) return;
                showDiag(r, summary, out);
                ping.setEnabled(true);
                trace.setEnabled(true);
                ping.setAlpha(1f);
                trace.setAlpha(1f);
            });
        };
        ping.setOnClickListener(go);
        trace.setOnClickListener(go);
    }

    private void showDiag(String r, TextView summary, TextView out) {
        out.setText(r);
        java.util.regex.Matcher loss = java.util.regex.Pattern.compile("(\\d+)% packet loss").matcher(r);
        java.util.regex.Matcher avg = java.util.regex.Pattern.compile("min/avg/max = [\\d.]+/([\\d.]+)/").matcher(r);
        if (loss.find()) {
            int l = Integer.parseInt(loss.group(1));
            String a = avg.find() ? avg.group(1) + " ms de média" : "sem resposta";
            summary.setText(a + " · " + l + "% de perda");
            summary.setTextColor(l == 0 ? Ui.GOOD : l < 50 ? Ui.TER : Ui.ERR);
        } else if (r.startsWith("traceroute")) {
            int hops = 0;
            for (String line : r.split("\n")) if (line.trim().matches("^\\d+\\s.*")) hops++;
            summary.setText(hops + (hops == 1 ? " salto" : " saltos")
                    + (r.contains("Traceroute Complete") ? " até o destino" : ""));
            summary.setTextColor(Ui.ON);
        } else {
            summary.setText("Resultado");
            summary.setTextColor(Ui.ON);
        }
    }

    private void sntpDialog(Map<String, String> cur) {
        LinearLayout box = dialogBox();
        EditText[] f = new EditText[5];
        for (int i = 0; i < 5; i++) {
            box.addView(Ui.fieldLabel(this, "Servidor " + (i + 1)));
            f[i] = Ui.input(this, i == 0 ? "a.ntp.br" : "", cur.get("NtpServer" + (i + 1)), false);
            box.addView(f[i]);
        }
        box.addView(Ui.fieldLabel(this, "Intervalo (segundos)"));
        EditText interval = Ui.input(this, "3600", nz(cur.get("PollTimeInterval")).isEmpty() ? "3600" : cur.get("PollTimeInterval"), false);
        interval.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        box.addView(interval);
        TextView preset = Ui.button(this, "Usar NTP.br + Google", Ui.TONAL, 24, 0);
        preset.setOnClickListener(v -> {
            String[] p = {"200.160.0.8", "200.189.40.8", "time.google.com", "pool.ntp.org", ""};
            for (int i = 0; i < 5; i++) f[i].setText(p[i]);
        });
        box.addView(preset, Ui.lp(this, Ui.MATCH, Ui.dp(this, 48), 0));
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        show(dialog("Servidores de hora")
                .setView(sv)
                .setPositiveButton("Salvar", (dd, w) -> {
                    String[] s = new String[5];
                    for (int i = 0; i < 5; i++) s[i] = f[i].getText().toString().trim();
                    String iv = interval.getText().toString().trim();
                    run(() -> {
                        client.saveSntp(cur, s, iv.isEmpty() ? "3600" : iv);
                        return true;
                    }, ok -> {
                        toast("Servidores salvos");
                        showTab(3);
                    });
                })
                .setNegativeButton("Cancelar", null));
    }

    private void nodeMenu(String name, String mac, String ip, boolean ctrl) {
        String[] items = {"Renomear", ctrl ? "Reiniciar o principal" : "Reiniciar este Mesh"};
        show(dialog(name).setItems(items, (dd, w) -> {
            if (w == 0) renameNode(name, mac);
            else if (ctrl) confirmReboot();
            else confirmRebootNode(name, ip, mac);
        }).setNegativeButton("Fechar", null));
    }

    /** Reinicia um satélite entrando no painel dele (mesmo usuário e senha do principal). */
    private String rebootSatellite(String ip, String key) {
        try {
            ZteClient sc = new ZteClient(ip);
            sc.setCredentials(prefs.getString("cu_" + key, prefs.getString("user", "")),
                    prefs.getString("cp_" + key, prefs.getString("pass", "")));
            sc.login();
            sc.reboot();
            return null;
        } catch (java.io.IOException e) {
            return null; // a conexão cai no meio: é o reinício acontecendo
        } catch (Exception e) {
            return e.getMessage() == null ? "erro desconhecido" : e.getMessage();
        }
    }

    /** O satélite tem usuário/senha próprios (etiqueta embaixo dele). */
    private void askSatCreds(String name, String ip, String key) {
        LinearLayout box = dialogBox();
        TextView info = Ui.text(this, "Esse Mesh usa um usuário e senha diferentes do principal. Eles ficam na "
                + "etiqueta embaixo dele (Usuário / Senha de acesso).", 14, Ui.ONV, 400);
        info.setPadding(0, 0, 0, Ui.dp(this, 10));
        box.addView(info);
        box.addView(Ui.fieldLabel(this, "Usuário"));
        EditText u = Ui.input(this, "admin", prefs.getString("cu_" + key, ""), false);
        box.addView(u);
        box.addView(Ui.fieldLabel(this, "Senha"));
        EditText pw = Ui.input(this, "senha da etiqueta", "", true);
        box.addView(pw);
        show(dialog("Login do " + name)
                .setView(box)
                .setPositiveButton("Salvar e reiniciar", (dd, w) -> {
                    prefs.edit().putString("cu_" + key, u.getText().toString().trim())
                            .putString("cp_" + key, pw.getText().toString()).apply();
                    setBusy(true);
                    bg.execute(() -> {
                        String err = rebootSatellite(ip, key);
                        ui.post(() -> {
                            setBusy(false);
                            if (err != null && err.contains("invalid_user_pwd")) {
                                toast("Usuário ou senha errados");
                                askSatCreds(name, ip, key);
                            } else if (err != null) error(name + " (" + ip + "): " + err);
                            else toast(name + " reiniciando. Volta em uns 3 minutos.");
                        });
                    });
                })
                .setNegativeButton("Cancelar", null));
    }

    private void confirmRebootNode(String name, String ip, String key) {
        show(dialog("Reiniciar " + name + "?")
                .setMessage("Só este ponto reinicia (uns 2 a 3 minutos). Quem estiver ligado nele passa "
                        + "para outro Mesh ou fica sem Wi-Fi até ele voltar.")
                .setPositiveButton("Reiniciar", (dd, w) -> {
                    setBusy(true);
                    bg.execute(() -> {
                        String err = rebootSatellite(ip, key);
                        ui.post(() -> {
                            setBusy(false);
                            if (err != null && err.contains("invalid_user_pwd")) askSatCreds(name, ip, key);
                            else if (err != null) error(name + " (" + ip + "): " + err);
                            else toast(name + " reiniciando. Volta em uns 3 minutos.");
                        });
                    });
                })
                .setNegativeButton("Cancelar", null));
    }

    private void confirmReboot() {
        List<String[]> sats = new ArrayList<>();
        try {
            for (JSONObject n : instances(new JSONObject(client.meshNodesCached()).getJSONObject("apData"))) {
                if (!"controller".equals(n.optString("role")) && !n.optString("IpAddr").isEmpty())
                    sats.add(new String[]{n.optString("DeviceName").replace("ZTE:", ""), n.optString("IpAddr"), n.optString("MacAddr")});
            }
        } catch (Exception ignored) { }
        if (sats.isEmpty()) { confirmRebootMain(); return; }
        show(dialog("Reiniciar")
                .setItems(new String[]{"Só o principal", "Todos os Mesh (" + (sats.size() + 1) + ")"}, (dd, w) -> {
                    if (w == 0) confirmRebootMain();
                    else confirmRebootAll(sats);
                })
                .setNegativeButton("Cancelar", null));
    }

    private void confirmRebootAll(List<String[]> sats) {
        show(dialog("Reiniciar todos?")
                .setMessage("Reinicia os satélites e depois o principal. A internet e o Wi-Fi da casa toda "
                        + "caem por uns 3 a 5 minutos.")
                .setPositiveButton("Reiniciar todos", (dd, w) -> {
                    setBusy(true);
                    final ZteClient cl = client;
                    bg.execute(() -> {
                        StringBuilder errs = new StringBuilder();
                        for (String[] sat : sats) {
                            String e = rebootSatellite(sat[1], sat[2]);
                            if (e != null && e.contains("invalid_user_pwd")) e = "senha própria do satélite: reinicie ele sozinho uma vez para salvar";
                            if (e != null) errs.append("\n• ").append(sat[0]).append(": ").append(e);
                        }
                        try {
                            if (!cl.isLoggedIn()) cl.login();
                            try {
                                cl.reboot();
                            } catch (ZteClient.SessionExpired e) {
                                cl.login();
                                cl.reboot();
                            }
                        } catch (java.io.IOException ignored) {
                        } catch (Exception e) {
                            errs.append("\n• principal: ").append(e.getMessage());
                        }
                        ui.post(() -> {
                            setBusy(false);
                            if (errs.length() > 0) error("Alguns não reiniciaram:" + errs);
                            else toast("Todos reiniciando. Volte em uns 5 minutos.");
                        });
                    });
                })
                .setNegativeButton("Cancelar", null));
    }

    private void confirmRebootMain() {
        show(dialog("Reiniciar o mesh?")
                .setMessage("A internet e o Wi-Fi da casa toda caem por uns 3 a 5 minutos.")
                .setPositiveButton("Reiniciar", (dd, w) -> {
                    setBusy(true);
                    final ZteClient cl = client;
                    bg.execute(() -> {
                        String err = null;
                        try {
                            if (!cl.isLoggedIn()) cl.login();
                            try {
                                cl.reboot();
                            } catch (ZteClient.SessionExpired e) {
                                cl.login();
                                cl.reboot();
                            }
                        } catch (java.io.IOException e) {
                            err = null; // a conexão costuma cair no meio: normal ao reiniciar
                        } catch (Exception e) {
                            err = e.getMessage();
                        }
                        final String fe = err;
                        ui.post(() -> {
                            setBusy(false);
                            if (fe != null) error(fe);
                            else toast("Reiniciando. Volte em uns 5 minutos.");
                        });
                    });
                })
                .setNegativeButton("Cancelar", null));
    }

    private void setMonitor(boolean on) {
        try {
            setMonitorInner(on);
        } catch (Throwable e) {
            prefs.edit().putBoolean("mon_on", false).apply();
            stackDialog("Não consegui ligar o monitoramento", stack(e));
        }
    }

    private void setMonitorInner(boolean on) {
        if (on && prefs.getString("pass", null) == null) {
            error("Para checar em segundo plano, o app precisa da senha salva. Saia e entre de novo marcando \"Lembrar neste celular\".");
            return;
        }
        prefs.edit().putBoolean("mon_on", on).apply();
        Monitor.schedule(this);
        if (on) {
            Monitor.createChannel(this);
            if (Monitor.alertsOn(this)) askNotificationPermission();
            toast("Monitoramento ligado");
        }
        showTab(3);
    }

    private void askNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 43);
        }
    }

    // ================================================================= MAPA DE SINAL

    private View simpleBack(String caption, String title, Runnable back) {
        FrameLayout b = Ui.iconButton(this, R.drawable.ic_back, Ui.S2, Ui.ON, 52, 26, "Voltar");
        b.setOnClickListener(v -> back.run());
        LinearLayout h = Ui.header(this, caption, title, null);
        h.addView(b, 0);
        h.addView(new View(this), 1, new LinearLayout.LayoutParams(Ui.dp(this, 14), 1));
        return h;
    }

    private void openMaps() {
        placingNode = null;
        mapScreen = "";
        channelScreen = false;
        buildNav();
        content.removeAllViews();
        scroll.scrollTo(0, 0);
        content.addView(simpleBack("Wi-Fi da casa", "Mapa de sinal", () -> showTab(currentTab)));
        List<SignalMaps.Map> maps = SignalMaps.load(this);

        LinearLayout intro = Ui.card(this, Ui.PRI_C, 32, 18);
        intro.addView(Ui.text(this, "Ande pela casa e meça", 20, Ui.ON_PRI_C, 750));
        TextView it = Ui.text(this, "Use uma foto da planta (pode ser um desenho no papel) ou uma grade. "
                + "Em cada lugar, toque no desenho onde você está: o app mede o sinal por uns 5 segundos. "
                + "Faça 2 ou 3 medições por cômodo.", 13.5f, Ui.alpha(Ui.ON_PRI_C, .9f), 400);
        it.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 14));
        intro.addView(it);
        TextView nb = Ui.button(this, "Novo mapa", Ui.ON_HERO, 26, R.drawable.ic_plus);
        nb.setOnClickListener(v -> newMapDialog(null));
        intro.addView(nb, Ui.lp(this, Ui.MATCH, Ui.dp(this, 52), 0));
        content.addView(intro);

        if (!maps.isEmpty()) {
            content.addView(Ui.groupLabel(this, "Seus mapas"));
            List<View> rows = new ArrayList<>();
            for (int i = maps.size() - 1; i >= 0; i--) {
                SignalMaps.Map m = maps.get(i);
                int worst = 0;
                for (SignalMaps.Point p : m.points) worst = Math.min(worst, p.rssi);
                String sub = new java.text.SimpleDateFormat("dd/MM HH:mm", Locale.US).format(new java.util.Date(m.created))
                        + " · " + m.points.size() + (m.points.size() == 1 ? " ponto" : " pontos")
                        + (m.points.isEmpty() ? "" : " · pior " + worst + " dBm");
                View trailing = m.points.isEmpty() ? null
                        : Ui.smallChip(this, SignalMaps.quality(worst), Ui.S3, SignalMaps.color(worst));
                LinearLayout row = Ui.listRow(this, initial(m.name), true, Ui.SEC_C, Ui.ON_SEC_C, m.name, sub, trailing);
                row.setOnClickListener(v -> openMap(m.id));
                row.setOnLongClickListener(v -> {
                    show(dialog("Apagar \"" + m.name + "\"?")
                            .setPositiveButton("Apagar", (dd, w) -> {
                                List<SignalMaps.Map> all = SignalMaps.load(this);
                                SignalMaps.Map x = SignalMaps.find(all, m.id);
                                if (x != null) {
                                    all.remove(x);
                                    if (!x.img.isEmpty()) new java.io.File(getFilesDir(), x.img).delete();
                                    SignalMaps.save(this, all);
                                }
                                openMaps();
                            })
                            .setNegativeButton("Cancelar", null));
                    return true;
                });
                rows.add(row);
            }
            content.addView(Ui.group(this, rows, Ui.S1));
            TextView hint = Ui.text(this, "Segure o dedo num mapa para apagar.", 12.5f, Ui.OUTLINE, 400);
            hint.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), 0, 0);
            content.addView(hint);
        }
    }

    /** copyFrom != null: cria um mapa novo com a mesma planta (para comparar antes/depois). */
    private void newMapDialog(SignalMaps.Map copyFrom) {
        LinearLayout box = dialogBox();
        box.addView(Ui.fieldLabel(this, "Nome do mapa"));
        String sug = copyFrom != null ? copyFrom.name + " (depois)"
                : "Casa " + new java.text.SimpleDateFormat("dd/MM", Locale.US).format(new java.util.Date());
        EditText name = Ui.input(this, "Ex.: Casa", sug, false);
        box.addView(name);
        AlertDialog.Builder b = dialog(copyFrom != null ? "Novo mapa com a mesma planta" : "Novo mapa").setView(box);
        if (copyFrom != null) {
            b.setPositiveButton("Criar", (dd, w) -> {
                String id = createMap(name.getText().toString().trim(), "");
                List<SignalMaps.Map> all = SignalMaps.load(this);
                SignalMaps.Map nm = SignalMaps.find(all, id);
                if (nm != null && !copyFrom.img.isEmpty()) {
                    try {
                        java.io.File src = new java.io.File(getFilesDir(), copyFrom.img);
                        String dst = "planta_" + id + ".jpg";
                        java.nio.file.Files.copy(src.toPath(), new java.io.File(getFilesDir(), dst).toPath());
                        nm.img = dst;
                        SignalMaps.save(this, all);
                    } catch (Exception ignored) { }
                }
                openMap(id);
            });
        } else {
            b.setPositiveButton("Usar foto da planta", (dd, w) -> {
                String id = createMap(name.getText().toString().trim(), "");
                pickPlan(id);
            });
            b.setNeutralButton("Grade em branco", (dd, w) -> openMap(createMap(name.getText().toString().trim(), "")));
        }
        b.setNegativeButton("Cancelar", null);
        show(b);
    }

    private String createMap(String name, String img) {
        List<SignalMaps.Map> all = SignalMaps.load(this);
        SignalMaps.Map m = new SignalMaps.Map();
        m.id = Long.toString(System.currentTimeMillis(), 36);
        m.name = name.isEmpty() ? "Casa" : name;
        m.img = img;
        m.created = System.currentTimeMillis();
        all.add(m);
        SignalMaps.save(this, all);
        return m.id;
    }

    @SuppressWarnings("deprecation")
    private void pickPlan(String mapId) {
        planForMap = mapId;
        mapScreen = mapId;
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "Foto da planta"), REQ_PLAN);
        } catch (Exception e) {
            error("Não achei um app de galeria para escolher a foto.");
            openMap(mapId);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != REQ_PLAN || planForMap == null) return;
        String id = planForMap;
        planForMap = null;
        if (result == RESULT_OK && data != null && data.getData() != null) {
            try {
                String img = SignalMaps.importImage(this, data.getData(), id + "_" + System.currentTimeMillis());
                List<SignalMaps.Map> all = SignalMaps.load(this);
                SignalMaps.Map m = SignalMaps.find(all, id);
                if (m != null) {
                    if (!m.img.isEmpty()) new java.io.File(getFilesDir(), m.img).delete();
                    m.img = img;
                    SignalMaps.save(this, all);
                }
            } catch (Exception e) {
                toast("Não consegui abrir a imagem: " + e.getMessage());
            }
        }
        mapScreen = id;
        ui.post(() -> openMap(id));
    }

    private String placingNode = null;

    private void pickNodeToPlace(SignalMaps.Map m) {
        run(() -> {
            List<String> names = new ArrayList<>();
            for (JSONObject n : instances(new JSONObject(client.meshNodesJson()).getJSONObject("apData"))) {
                String nm = n.optString("DeviceName").replace("ZTE:", "").trim();
                if (!nm.isEmpty() && !names.contains(nm)) names.add(nm);
            }
            return names;
        }, names -> {
            if (names.isEmpty()) {
                toast("O mesh não devolveu os pontos");
                return;
            }
            String[] items = new String[names.size()];
            for (int i = 0; i < names.size(); i++) {
                boolean placed = false;
                for (SignalMaps.Node nd : m.nodes) if (nd.name.equals(names.get(i))) placed = true;
                items[i] = names.get(i) + (placed ? "  ✓ no mapa" : "");
            }
            show(dialog("Qual Mesh?")
                    .setItems(items, (dd, w) -> {
                        placingNode = names.get(w);
                        openMap(m.id);
                    })
                    .setNegativeButton("Cancelar", null));
        });
    }

    private void openMap(String id) {
        List<SignalMaps.Map> all = SignalMaps.load(this);
        SignalMaps.Map m = SignalMaps.find(all, id);
        if (m == null) {
            openMaps();
            return;
        }
        mapScreen = id;
        channelScreen = false;
        buildNav();
        int keepScroll = scroll.getScrollY();
        content.removeAllViews();
        content.addView(simpleBack("Mapa de sinal", m.name, this::openMaps));

        TextView how = Ui.text(this, m.points.isEmpty()
                ? "Vá até um cômodo, toque no desenho onde você está e espere a medição."
                : "Toque no desenho para medir outro lugar. Segure o dedo num ponto para apagar.", 13.5f, Ui.ONV, 400);
        how.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), Ui.dp(this, 10));
        content.addView(how);

        HeatMapView hv = new HeatMapView(this);
        hv.setData(SignalMaps.loadImage(this, m.img), m.points);
        hv.setNodes(m.nodes);
        if (placingNode != null) {
            hv.setPlacing(true);
            how.setText("Toque no desenho onde fica o " + placingNode + ".");
            how.setTextColor(Ui.PRI);
        }
        content.addView(hv, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        hv.setOnNodeTap(idx -> {
            SignalMaps.Node nd = m.nodes.get(idx);
            show(dialog(nd.name)
                    .setMessage("Ponto do mesh neste lugar da planta.")
                    .setPositiveButton("Mover", (dd, w) -> {
                        placingNode = nd.name;
                        openMap(m.id);
                    })
                    .setNeutralButton("Tirar do mapa", (dd, w) -> {
                        List<SignalMaps.Map> a2 = SignalMaps.load(this);
                        SignalMaps.Map m2 = SignalMaps.find(a2, m.id);
                        if (m2 != null) {
                            for (int i = m2.nodes.size() - 1; i >= 0; i--) {
                                if (m2.nodes.get(i).name.equals(nd.name)) m2.nodes.remove(i);
                            }
                            SignalMaps.save(this, a2);
                        }
                        openMap(m.id);
                    })
                    .setNegativeButton("Fechar", null));
        });
        hv.setOnTap((x, y) -> {
            if (placingNode != null) {
                List<SignalMaps.Map> a2 = SignalMaps.load(this);
                SignalMaps.Map m2 = SignalMaps.find(a2, m.id);
                if (m2 != null) {
                    for (int i = m2.nodes.size() - 1; i >= 0; i--) {
                        if (m2.nodes.get(i).name.equals(placingNode)) m2.nodes.remove(i);
                    }
                    SignalMaps.Node nd = new SignalMaps.Node();
                    nd.name = placingNode;
                    nd.x = x;
                    nd.y = y;
                    m2.nodes.add(nd);
                    SignalMaps.save(this, a2);
                }
                placingNode = null;
                openMap(m.id);
                return;
            }
            if (measuring) return;
            hv.setPending(x, y);
            measure(m.id, x, y, hv);
        });
        hv.setOnPointTap(idx -> {
            SignalMaps.Point pt = m.points.get(idx);
            show(dialog(pt.label.isEmpty() ? "Ponto medido" : pt.label)
                    .setMessage(pointText(pt))
                    .setPositiveButton("Renomear", (dd, w) -> renamePoints(m.id, idx, null, pt.label))
                    .setNeutralButton("Apagar", (dd, w) -> {
                        List<SignalMaps.Map> a2 = SignalMaps.load(this);
                        SignalMaps.Map m2 = SignalMaps.find(a2, m.id);
                        if (m2 != null && idx < m2.points.size()) {
                            m2.points.remove(idx);
                            SignalMaps.save(this, a2);
                        }
                        openMap(m.id);
                    })
                    .setNegativeButton("Medir de novo aqui", (dd, w) -> {
                        if (measuring) return;
                        hv.setPending(pt.x, pt.y);
                        replaceIdx = idx;
                        measure(m.id, pt.x, pt.y, hv);
                    }));
        });
        hv.setOnLongPoint(idx -> show(dialog("Apagar este ponto?")
                .setMessage(pointText(m.points.get(idx)))
                .setPositiveButton("Apagar", (dd, w) -> {
                    List<SignalMaps.Map> a2 = SignalMaps.load(this);
                    SignalMaps.Map m2 = SignalMaps.find(a2, m.id);
                    if (m2 != null && idx < m2.points.size()) {
                        m2.points.remove(idx);
                        SignalMaps.save(this, a2);
                    }
                    openMap(m.id);
                })
                .setNegativeButton("Cancelar", null)));

        LinearLayout legend = Ui.hbox(this);
        legend.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), 0, 0);
        int[][] lg = {{-55, 0}, {-65, 0}, {-72, 0}, {-82, 0}};
        String[] ln = {"ótimo", "bom", "regular", "fraco"};
        for (int i = 0; i < lg.length; i++) {
            TextView ch = Ui.smallChip(this, ln[i], HeatMapView.heatColor(lg[i][0]), Ui.BG);
            legend.addView(ch, i == 0 ? new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP) : gapLeft(6));
        }
        content.addView(legend);

        LinearLayout btns = Ui.hbox(this);
        btns.setPadding(0, Ui.dp(this, 12), 0, 0);
        TextView plan = Ui.button(this, m.img.isEmpty() ? "Usar foto da planta" : "Trocar planta", Ui.OUTLINED, 20, 0);
        plan.setOnClickListener(v -> pickPlan(m.id));
        TextView again = Ui.button(this, "Medir de novo (cópia)", Ui.TONAL, 20, 0);
        again.setOnClickListener(v -> newMapDialog(m));
        btns.addView(plan, Ui.weighted(this, 48, 1, 0));
        btns.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        btns.addView(again, Ui.weighted(this, 48, 1, 0));
        content.addView(btns);
        TextView meshBtn = Ui.button(this, placingNode != null ? "Cancelar posicionamento"
                : m.nodes.isEmpty() ? "Marcar onde ficam os Mesh" : "Marcar outro Mesh", Ui.TONAL, 20, R.drawable.ic_wifi);
        meshBtn.setOnClickListener(v -> {
            if (placingNode != null) {
                placingNode = null;
                openMap(m.id);
            } else pickNodeToPlace(m);
        });
        content.addView(meshBtn, Ui.lp(this, Ui.MATCH, Ui.dp(this, 48), 8));

        // ---- resumo por cômodo (do pior para o melhor)
        if (!m.points.isEmpty()) {
            Map<String, List<SignalMaps.Point>> byRoom = new LinkedHashMap<>();
            for (SignalMaps.Point p : m.points) {
                String k = p.label == null || p.label.isEmpty() ? "Sem nome" : p.label;
                if (!byRoom.containsKey(k)) byRoom.put(k, new ArrayList<>());
                byRoom.get(k).add(p);
            }
            List<Map.Entry<String, List<SignalMaps.Point>>> rooms = new ArrayList<>(byRoom.entrySet());
            Collections.sort(rooms, (a, b) -> Integer.compare(avg(a.getValue()), avg(b.getValue())));
            content.addView(Ui.groupLabel(this, "Cômodos, do pior para o melhor"));
            for (Map.Entry<String, List<SignalMaps.Point>> e : rooms) {
                View rc = roomCard(e.getKey(), e.getValue());
                String room = e.getKey();
                rc.setOnClickListener(v -> renamePoints(m.id, -1, room, room.equals("Sem nome") ? "" : room));
                content.addView(rc);
            }
            TextView rh = Ui.text(this, "Toque num cômodo ou num ponto do mapa para renomear.", 12.5f, Ui.OUTLINE, 400);
            rh.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), 0, 0);
            content.addView(rh);
        }
        scroll.post(() -> scroll.scrollTo(0, keepScroll));
    }

    private static int avg(List<SignalMaps.Point> ps) {
        int s = 0;
        for (SignalMaps.Point p : ps) s += p.rssi;
        return ps.isEmpty() ? -100 : Math.round(s / (float) ps.size());
    }

    private String pointText(SignalMaps.Point p) {
        return (p.label.isEmpty() ? "" : p.label + "\n") + p.rssi + " dBm · " + SignalMaps.quality(p.rssi)
                + (p.node.isEmpty() ? "" : "\nLigado em " + p.node) + (p.band.isEmpty() ? "" : " · " + p.band)
                + (p.link > 0 ? "\nLink " + p.link + " Mbps" : "");
    }

    private View roomCard(String room, List<SignalMaps.Point> ps) {
        int a = avg(ps);
        SignalMaps.Point worst = ps.get(0);
        for (SignalMaps.Point p : ps) if (p.rssi < worst.rssi) worst = p;
        Map<String, Integer> nodes = new LinkedHashMap<>();
        int n24 = 0, link = 0;
        for (SignalMaps.Point p : ps) {
            if (!p.node.isEmpty()) nodes.put(p.node, nodes.containsKey(p.node) ? nodes.get(p.node) + 1 : 1);
            if (p.band.startsWith("2.4")) n24++;
            link += p.link;
        }
        link = ps.isEmpty() ? 0 : link / ps.size();
        String node = "";
        int bestN = 0;
        for (Map.Entry<String, Integer> e : nodes.entrySet()) if (e.getValue() > bestN) { bestN = e.getValue(); node = e.getKey(); }

        LinearLayout card = Ui.card(this, Ui.S1, 28, 16);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        lp.bottomMargin = Ui.dp(this, 8);
        card.setLayoutParams(lp);
        LinearLayout head = Ui.hbox(this);
        head.addView(Ui.oneLine(Ui.text(this, room, 17, Ui.ON, 700)), new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
        head.addView(Ui.smallChip(this, a + " dBm · " + SignalMaps.quality(a), HeatMapView.heatColor(a), Ui.BG));
        card.addView(head);
        String sub = ps.size() + (ps.size() == 1 ? " medição" : " medições")
                + (node.isEmpty() ? "" : " · ligado em " + node)
                + (n24 * 2 > ps.size() ? " · 2.4 GHz" : (ps.isEmpty() ? "" : " · 5 GHz"))
                + (link > 0 ? " · link ~" + link + " Mbps" : "");
        TextView st = Ui.text(this, sub, 13, Ui.ONV, 400);
        st.setPadding(0, Ui.dp(this, 6), 0, 0);
        card.addView(st);
        String tip = tip(a, node, n24 * 2 > ps.size());
        if (tip != null) {
            TextView tt = Ui.text(this, tip, 13, a < -75 ? Ui.ON_TER_C : Ui.ONV, 500);
            tt.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
            tt.setBackground(Ui.round(this, a < -75 ? Ui.TER_C : Ui.S2, 16));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
            tp.topMargin = Ui.dp(this, 10);
            card.addView(tt, tp);
        }
        return card;
    }

    private static String tip(int rssi, String node, boolean mostly24) {
        boolean cozinha = node.toLowerCase(Locale.US).contains("cozinha");
        if (rssi >= -60) return null;
        if (rssi >= -67) return "Bom para tudo, inclusive vídeo e jogos.";
        StringBuilder sb = new StringBuilder();
        if (rssi >= -75) sb.append("Dá para navegar, mas vídeo em alta e jogos podem travar. ");
        else sb.append("Sinal fraco: aqui o Wi-Fi tende a cair e ficar lento. ");
        if (mostly24) sb.append("O celular está no 2.4 GHz, sinal de que o 5 GHz não chega bem. ");
        if (!node.isEmpty()) sb.append("Um ponto do mesh mais perto (ou o ").append(node).append(" mais para este lado) resolve. ");
        if (cozinha) sb.append("Lembre que a Cozinha está com o cabo a 100 Mbps.");
        return sb.toString().trim();
    }

    /** Lê o sinal do celular por ~5 s, descobre o ponto do mesh e salva. */
    @SuppressWarnings("deprecation")
    private void measure(String mapId, float x, float y, HeatMapView hv) {
        android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wm == null || !wm.isWifiEnabled()) {
            hv.setPending(-1, -1);
            error("Ligue o Wi-Fi do celular e conecte na rede de casa.");
            return;
        }
        measuring = true;
        setBusy(true);
        final int samples = 5;
        final int[] sum = {0}, cnt = {0}, linkSum = {0}, freq = {0};
        AlertDialog prog = show(dialog("Medindo…").setMessage("Fique parado aqui uns 5 segundos.").setCancelable(false));
        Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            try {
                android.net.wifi.WifiInfo wi = wm.getConnectionInfo();
                int r = wi.getRssi();
                if (r > -127 && r < 0) {
                    sum[0] += r;
                    cnt[0]++;
                    linkSum[0] += Math.max(0, wi.getLinkSpeed());
                    freq[0] = wi.getFrequency();
                }
            } catch (Exception ignored) { }
            if (cnt[0] < samples && System.currentTimeMillis() - startMs[0] < 8000) {
                ui.postDelayed(tick[0], 1000);
                return;
            }
            prog.dismiss();
            if (cnt[0] == 0) {
                measuring = false;
                setBusy(false);
                hv.setPending(-1, -1);
                error("Não consegui ler o sinal. O celular está conectado no Wi-Fi?");
                return;
            }
            final int rssi = Math.round(sum[0] / (float) cnt[0]);
            final int link = linkSum[0] / cnt[0];
            final String band = freq[0] >= 5900 ? "6 GHz" : (freq[0] >= 4900 ? "5 GHz" : "2.4 GHz");
            final ZteClient cl = client;
            final String[] meshBand = {null};
            bg.execute(() -> {
                String node = "";
                try {
                    if (cl != null) {
                        if (!cl.isLoggedIn()) cl.login();
                        String clients, nodes;
                        try {
                            clients = cl.clientsJson();
                            nodes = cl.meshNodesJson();
                        } catch (ZteClient.SessionExpired e) {
                            cl.login();
                            clients = cl.clientsJson();
                            nodes = cl.meshNodesJson();
                        }
                        String ip = myIp();
                        Map<String, String> names = new HashMap<>();
                        for (JSONObject n : instances(new JSONObject(nodes).getJSONObject("apData"))) {
                            names.put(n.optString("instID"), n.optString("DeviceName").replace("ZTE:", ""));
                        }
                        for (JSONObject c : instances(new JSONObject(clients).getJSONObject("clientsData"))) {
                            if (ip != null && ip.equals(c.optString("IpAddr"))) {
                                String nn = names.get(c.optString("parent"));
                                node = nn != null ? nn : c.optString("parent");
                                String at = c.optString("AccessType");
                                if ("1".equals(at)) meshBand[0] = "2.4 GHz";
                                else if ("2".equals(at)) meshBand[0] = "5 GHz";
                            }
                        }
                    }
                } catch (Exception ignored) { }
                final String fnode = node;
                ui.post(() -> {
                    measuring = false;
                    setBusy(false);
                    askLabelAndSave(mapId, x, y, rssi, link, meshBand[0] != null ? meshBand[0] : band, fnode);
                });
            });
        };
        startMs[0] = System.currentTimeMillis();
        ui.post(tick[0]);
    }

    private final long[] startMs = {0};
    private int replaceIdx = -1;

    /** idx >= 0: renomeia um ponto; room != null: renomeia todos os pontos daquele cômodo. */
    private void renamePoints(String mapId, int idx, String room, String current) {
        LinearLayout box = dialogBox();
        box.addView(Ui.fieldLabel(this, "Nome do lugar"));
        EditText e = Ui.input(this, "Ex.: Quarto, Sala, Varanda", current, false);
        box.addView(e);
        show(dialog(room != null ? "Renomear cômodo" : "Renomear ponto")
                .setView(box)
                .setPositiveButton("Salvar", (dd, w) -> {
                    String n = e.getText().toString().trim();
                    List<SignalMaps.Map> all = SignalMaps.load(this);
                    SignalMaps.Map m = SignalMaps.find(all, mapId);
                    if (m != null) {
                        if (idx >= 0 && idx < m.points.size()) {
                            m.points.get(idx).label = n;
                        } else if (room != null) {
                            for (SignalMaps.Point p : m.points) {
                                String k = p.label == null || p.label.isEmpty() ? "Sem nome" : p.label;
                                if (k.equals(room)) p.label = n;
                            }
                        }
                        SignalMaps.save(this, all);
                    }
                    openMap(mapId);
                })
                .setNegativeButton("Cancelar", null));
    }

    private void askLabelAndSave(String mapId, float x, float y, int rssi, int link, String band, String node) {
        LinearLayout box = dialogBox();
        TextView res = Ui.text(this, rssi + " dBm · " + SignalMaps.quality(rssi)
                + (node.isEmpty() ? "" : "\nLigado em " + node) + " · " + band
                + (link > 0 ? " · link " + link + " Mbps" : ""), 15, SignalMaps.color(rssi), 650);
        res.setPadding(Ui.dp(this, 6), 0, 0, Ui.dp(this, 12));
        box.addView(res);
        box.addView(Ui.fieldLabel(this, "Que lugar é este? (opcional)"));
        String last = prefs.getString("map_last_label", "");
        EditText lab = Ui.input(this, "Ex.: Quarto, Sala, Varanda", last, false);
        box.addView(lab);
        Runnable save = () -> {
            String l = lab.getText().toString().trim();
            prefs.edit().putString("map_last_label", l).apply();
            List<SignalMaps.Map> all = SignalMaps.load(this);
            SignalMaps.Map m = SignalMaps.find(all, mapId);
            if (m != null) {
                SignalMaps.Point p = new SignalMaps.Point();
                p.x = x;
                p.y = y;
                p.rssi = rssi;
                p.link = link;
                p.band = band;
                p.node = node;
                p.label = l;
                p.time = System.currentTimeMillis();
                if (replaceIdx >= 0 && replaceIdx < m.points.size()) {
                    if (l.isEmpty()) p.label = m.points.get(replaceIdx).label;
                    m.points.set(replaceIdx, p);
                } else {
                    m.points.add(p);
                }
                SignalMaps.save(this, all);
            }
            replaceIdx = -1;
            openMap(mapId);
        };
        show(dialog("Medição pronta")
                .setView(box)
                .setCancelable(false)
                .setPositiveButton("Salvar", (dd, w) -> save.run())
                .setNegativeButton("Descartar", (dd, w) -> {
                    replaceIdx = -1;
                    openMap(mapId);
                }));
    }

    // ================================================================= MELHOR CANAL

    static class ChannelData {
        List<ZteClient.Radio> radios;
        List<ZteClient.Ssid> ssids;
        String nodes;
    }

    private View backHeader(String caption, String title) {
        FrameLayout back = Ui.iconButton(this, R.drawable.ic_back, Ui.S2, Ui.ON, 52, 26, "Voltar");
        back.setOnClickListener(v -> showTab(3));
        LinearLayout h = Ui.header(this, caption, title, null);
        h.addView(back, 0);
        View sp = new View(this);
        h.addView(sp, 1, new LinearLayout.LayoutParams(Ui.dp(this, 14), 1));
        return h;
    }

    private void openChannelScan() {
        channelScreen = true;
        currentTab = 3;
        buildNav();
        content.removeAllViews();
        scroll.scrollTo(0, 0);
        content.addView(backHeader("Ajustes", "Melhor canal"));
        content.addView(infoText("Lendo a configuração do mesh…"));
        run(() -> {
            ChannelData d = new ChannelData();
            d.radios = client.radios();
            d.ssids = client.ssids();
            d.nodes = client.meshNodesJson();
            return d;
        }, d -> {
            chData = d;
            if (channelScreen) ensureLocationThenScan();
        });
    }

    private TextView infoText(String s) {
        TextView t = Ui.text(this, s, 14, Ui.ONV, 400);
        t.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8));
        return t;
    }

    private void channelMessage(String msg, String btnText, Runnable action) {
        content.removeAllViews();
        content.addView(backHeader("Ajustes", "Melhor canal"));
        LinearLayout card = Ui.card(this, Ui.S1, 32, 20);
        card.addView(Ui.badge(this, Ui.TER, R.drawable.ic_warning, Ui.TER_C, 56));
        TextView t = Ui.text(this, msg, 15, Ui.ON, 500);
        t.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        card.addView(t);
        if (btnText != null) {
            TextView b = Ui.button(this, btnText, Ui.FILLED, 26, 0);
            b.setOnClickListener(v -> action.run());
            card.addView(b, Ui.lp(this, Ui.MATCH, Ui.dp(this, 52), 0));
        }
        TextView again = Ui.button(this, "Tentar de novo", Ui.OUTLINED, 26, 0);
        again.setOnClickListener(v -> ensureLocationThenScan());
        card.addView(again, Ui.lp(this, Ui.MATCH, Ui.dp(this, 52), 10));
        content.addView(card);
    }

    private void ensureLocationThenScan() {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            channelMessage("Para ver as redes vizinhas, o Android exige a permissão de localização. "
                            + "O app não usa nem guarda a sua localização.",
                    "Dar permissão", () -> requestPermissions(new String[]{
                            android.Manifest.permission.ACCESS_FINE_LOCATION,
                            android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION));
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
            return;
        }
        android.location.LocationManager lm = (android.location.LocationManager) getSystemService(LOCATION_SERVICE);
        boolean locOn;
        if (android.os.Build.VERSION.SDK_INT >= 28) locOn = lm.isLocationEnabled();
        else locOn = lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)
                || lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER);
        if (!locOn) {
            channelMessage("Ligue a localização do celular. Sem ela o Android esconde as redes vizinhas do app.",
                    "Abrir configurações", () -> startActivity(new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
            return;
        }
        android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wm == null || !wm.isWifiEnabled()) {
            channelMessage("Ligue o Wi-Fi do celular para escanear as redes.", null, null);
            return;
        }
        doScan(wm);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_LOCATION || !channelScreen) return;
        boolean ok = false;
        for (int r : results) if (r == android.content.pm.PackageManager.PERMISSION_GRANTED) ok = true;
        if (ok) ensureLocationThenScan();
    }

    // vários escaneamentos somados: cada rede (BSSID) fica com a média do sinal
    private final Map<String, android.net.wifi.ScanResult> scanAcc = new LinkedHashMap<>();
    private final Map<String, int[]> scanLevels = new HashMap<>();
    private int scanRound = 0;
    private static final int SCAN_ROUNDS = 3;
    private TextView scanStatus;

    @SuppressWarnings("deprecation")
    private void doScan(android.net.wifi.WifiManager wm) {
        content.removeAllViews();
        content.addView(backHeader("Ajustes", "Melhor canal"));
        scanStatus = infoText("Escaneando as redes vizinhas… 1 de " + SCAN_ROUNDS);
        content.addView(scanStatus);
        content.addView(infoText("Fique parado perto do Z1320. São " + SCAN_ROUNDS
                + " leituras seguidas para a média ficar mais certa (uns 30 segundos)."));
        setBusy(true);
        scanDone = false;
        scanRound = 0;
        scanAcc.clear();
        scanLevels.clear();
        scanReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context c, Intent i) {
                collectRound(wm);
            }
        };
        android.content.IntentFilter f = new android.content.IntentFilter(
                android.net.wifi.WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(scanReceiver, f, RECEIVER_EXPORTED);
        else registerReceiver(scanReceiver, f);
        startRound(wm);
    }

    @SuppressWarnings("deprecation")
    private void startRound(android.net.wifi.WifiManager wm) {
        if (scanDone) return;
        boolean started = false;
        try {
            started = wm.startScan();
        } catch (Exception ignored) { }
        final int round = scanRound;
        if (!started) {
            // limite do Android: usa o que o celular já tem e encerra
            ui.post(() -> collectRound(wm, true));
        } else {
            ui.postDelayed(() -> { if (scanRound == round) collectRound(wm, true); }, 12000);
        }
    }

    private void collectRound(android.net.wifi.WifiManager wm) {
        collectRound(wm, false);
    }

    private void collectRound(android.net.wifi.WifiManager wm, boolean last) {
        if (scanDone) return;
        try {
            for (android.net.wifi.ScanResult r : wm.getScanResults()) {
                String k = r.BSSID == null ? r.SSID + r.frequency : r.BSSID;
                int[] lv = scanLevels.get(k);
                if (lv == null) {
                    scanLevels.put(k, new int[]{r.level, 1});
                    scanAcc.put(k, r);
                } else {
                    lv[0] += r.level;
                    lv[1]++;
                }
            }
        } catch (SecurityException e) {
            finishScan(wm);
            return;
        }
        scanRound++;
        if (last || scanRound >= SCAN_ROUNDS) {
            finishScan(wm);
            return;
        }
        if (scanStatus != null) scanStatus.setText("Escaneando as redes vizinhas… " + (scanRound + 1) + " de " + SCAN_ROUNDS);
        ui.postDelayed(() -> startRound(wm), 6000);
    }

    private void finishScan(android.net.wifi.WifiManager wm) {
        if (scanDone) return;
        scanDone = true;
        setBusy(false);
        try {
            if (scanReceiver != null) unregisterReceiver(scanReceiver);
        } catch (Exception ignored) { }
        scanReceiver = null;
        if (!channelScreen || chData == null) return;
        List<android.net.wifi.ScanResult> results = new ArrayList<>();
        for (Map.Entry<String, android.net.wifi.ScanResult> e : scanAcc.entrySet()) {
            android.net.wifi.ScanResult r = e.getValue();
            int[] lv = scanLevels.get(e.getKey());
            if (lv != null && lv[1] > 0) r.level = lv[0] / lv[1];
            results.add(r);
        }
        if (results.isEmpty()) {
            try {
                results = wm.getScanResults();
            } catch (SecurityException ex) {
                channelMessage("O Android bloqueou o escaneamento (permissão de localização).", null, null);
                return;
            }
            if (results == null) results = new ArrayList<>();
        }

        java.util.Set<String> own = new java.util.HashSet<>();
        for (ZteClient.Ssid s : chData.ssids) if (s.name() != null) own.add(s.name());
        java.util.Set<String> ctrl = new java.util.HashSet<>(), sats = new java.util.HashSet<>();
        try {
            for (JSONObject n : instances(new JSONObject(chData.nodes).getJSONObject("apData"))) {
                String m = n.optString("MacAddr").toLowerCase(Locale.US);
                if (m.length() < 11) continue;
                if ("controller".equals(n.optString("role"))) ctrl.add(m.substring(0, 11));
                else sats.add(m.substring(0, 11));
            }
        } catch (Exception ignored) { }
        sats.removeAll(ctrl);
        ZteClient.Radio r24 = radio("2.4GHz"), r5 = radio("5GHz");
        String width5 = r5 != null ? nz(r5.cfg.get("BandWidth")) : "80MHz";
        int cur24 = r24 != null ? parseInt(nz(r24.cfg.get("Channel"))) : -1;
        int cur5 = r5 != null ? parseInt(nz(r5.cfg.get("Channel"))) : -1;
        lastScan = ChannelAdvisor.analyze(results, own, ctrl, sats, cur24, cur5, width5,
                allowedChannels(r24), allowedChannels(r5));
        lastScan.scans = Math.max(1, scanRound);
        renderChannels();
    }

    private java.util.Set<Integer> allowedChannels(ZteClient.Radio r) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        if (r == null) return out;
        String l = r.channelsByWidth.get("20MHz");
        if (l == null && !r.channelsByWidth.isEmpty()) l = r.channelsByWidth.values().iterator().next();
        if (l == null) return out;
        for (String x : l.split(",")) {
            int v = parseInt(x);
            if (v > 0) out.add(v);
        }
        return out;
    }

    private ZteClient.Radio radio(String band) {
        if (chData == null) return null;
        for (ZteClient.Radio r : chData.radios) if (band.equals(r.band())) return r;
        return null;
    }

    private int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return -1;
        }
    }

    private void renderChannels() {
        ChannelAdvisor.Result res = lastScan;
        content.removeAllViews();
        content.addView(backHeader("Ajustes", "Melhor canal"));
        ZteClient.Radio r24 = radio("2.4GHz"), r5 = radio("5GHz");

        // ---- recomendação
        LinearLayout hero = Ui.card(this, Ui.PRI_C, 36, 20);
        TextView cap = Ui.text(this, "RECOMENDADO PARA O Z1320", 13, Ui.alpha(Ui.ON_PRI_C, .85f), 650);
        cap.setLetterSpacing(0.05f);
        hero.addView(cap);
        if (r24 != null) hero.addView(recoRow(r24, res.best24, ""));
        if (r5 != null) hero.addView(recoRow(r5, res.best5,
                res.block5.isEmpty() ? "sem DFS" : "bloco " + res.block5 + ", sem DFS"));
        content.addView(hero, Ui.lp(this, Ui.MATCH, Ui.WRAP, 0));

        TextView info = infoText(res.scans + (res.scans == 1 ? " leitura" : " leituras") + " · "
                + res.neighbors24 + " redes no 2.4 GHz · " + res.neighbors5 + " no 5 GHz"
                + (res.satellites > 0 ? " (inclui " + res.satellites + " sinais dos seus H196A)" : ""));
        content.addView(info);
        if (res.neighbors5 == 0) {
            content.addView(infoText("Nenhuma rede vizinha no 5 GHz: qualquer canal sem DFS serve. "
                    + "Por isso o app mantém o canal atual (ou o 36)."));
        } else if (res.tie5) {
            content.addView(infoText("No 5 GHz os blocos sem DFS estão praticamente empatados; o app mantém o que já está em uso."));
        }
        if (res.tie24) content.addView(infoText("No 2.4 GHz há empate entre canais; o app prefere manter o atual."));

        // ---- gráficos
        content.addView(chartCard("2.4 GHz", res.score24, res.best24, r24 == null ? -1 : parseInt(nz(r24.cfg.get("Channel"))), false));
        content.addView(scoreLine("Ocupação dos candidatos (menor = melhor): ", res.cand24));
        Map<Integer, Double> s5 = new LinkedHashMap<>();
        java.util.Set<String> allowed = new java.util.HashSet<>();
        if (r5 != null) {
            String l = r5.channelsByWidth.get("20MHz");
            if (l != null) allowed.addAll(Arrays.asList(l.split(",")));
        }
        for (Map.Entry<Integer, Double> e : res.score5.entrySet()) {
            if (allowed.isEmpty() || allowed.contains(String.valueOf(e.getKey()))) s5.put(e.getKey(), e.getValue());
        }
        View c5 = chartCard("5 GHz", s5, res.best5, r5 == null ? -1 : parseInt(nz(r5.cfg.get("Channel"))), true);
        content.addView(c5, Ui.lp(this, Ui.MATCH, Ui.WRAP, 10));
        content.addView(scoreLine("Blocos sem DFS (menor = melhor): ", res.cand5));

        LinearLayout legend = Ui.hbox(this);
        legend.setPadding(Ui.dp(this, 6), Ui.dp(this, 12), 0, 0);
        legend.addView(Ui.smallChip(this, "recomendado", Ui.PRI, Ui.ON_PRI));
        TextView cur = Ui.oneLine(Ui.text(this, "contorno = canal atual", 12, Ui.ONV, 500));
        legend.addView(cur, gapLeft(10));
        legend.addView(Ui.smallChip(this, "DFS", Ui.alpha(Ui.TER, .55f), Ui.ON), gapLeft(10));
        content.addView(legend);

        TextView again = Ui.button(this, "Escanear de novo", Ui.OUTLINED, 24, R.drawable.ic_refresh);
        again.setOnClickListener(v -> ensureLocationThenScan());
        content.addView(again, Ui.lp(this, Ui.MATCH, Ui.dp(this, 52), 14));
        TextView note = Ui.text(this, "A medição vale para onde o celular está: faça o teste perto do Z1320. "
                + "Barra mais alta = canal mais ocupado (conta quantas redes e a força do sinal de cada uma). "
                + "Os seus H196A entram na conta como vizinhos, porque também ocupam o canal. "
                + "O Android permite só 4 escaneamentos a cada 2 minutos; se passar disso, vale a última leitura.", 12.5f, Ui.OUTLINE, 400);
        note.setPadding(Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6), 0);
        content.addView(note);
    }

    private TextView scoreLine(String prefix, Map<String, Double> cand) {
        StringBuilder sb = new StringBuilder(prefix);
        boolean first = true;
        for (Map.Entry<String, Double> e : cand.entrySet()) {
            if (!first) sb.append(" · ");
            sb.append(e.getKey()).append(" → ").append(Math.round(e.getValue()));
            first = false;
        }
        TextView t = Ui.text(this, sb.toString(), 12.5f, Ui.ONV, 500);
        t.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), 0);
        return t;
    }

    private View recoRow(ZteClient.Radio r, int best, String extra) {
        LinearLayout row = Ui.hbox(this);
        row.setPadding(0, Ui.dp(this, 14), 0, 0);
        LinearLayout tx = Ui.vbox(this);
        tx.addView(Ui.text(this, r.band().replace("GHz", " GHz"), 13, Ui.alpha(Ui.ON_PRI_C, .85f), 500));
        TextView big = Ui.text(this, "Canal " + best, 28, Ui.ON_PRI_C, 800);
        big.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 2));
        tx.addView(big);
        String now = r.auto() ? "agora: automático (" + nz(r.cfg.get("Channel")) + ")" : "agora: canal " + nz(r.cfg.get("Channel"));
        tx.addView(Ui.text(this, now + (extra.isEmpty() ? "" : " · " + extra), 12.5f, Ui.alpha(Ui.ON_PRI_C, .85f), 400));
        row.addView(tx, new LinearLayout.LayoutParams(0, Ui.WRAP, 1f));
        boolean same = !r.auto() && String.valueOf(best).equals(r.cfg.get("Channel"));
        if (same) {
            row.addView(Ui.chip(this, "já está", Ui.PRI, Ui.ON_PRI));
        } else {
            TextView apply = Ui.button(this, "Aplicar", Ui.ON_HERO, 22, 0);
            apply.setOnClickListener(v -> show(dialog("Usar o canal " + best + " no " + r.band().replace("GHz", " GHz") + "?")
                    .setMessage("O Wi-Fi dessa faixa pisca por alguns segundos. A largura continua "
                            + nz(r.cfg.get("BandWidth")) + ".")
                    .setPositiveButton("Aplicar", (dd, w) -> run(() -> {
                        client.saveRadio(r, String.valueOf(best), r.cfg.get("BandWidth"));
                        return client.radios();
                    }, radios -> {
                        chData.radios = radios;
                        toast("Canal " + best + " aplicado");
                        renderChannels();
                    }))
                    .setNegativeButton("Cancelar", null)));
            row.addView(apply, new LinearLayout.LayoutParams(Ui.WRAP, Ui.dp(this, 44)));
        }
        return row;
    }

    private View chartCard(String title, Map<Integer, Double> data, int best, int current, boolean dfs) {
        LinearLayout c = Ui.card(this, Ui.S1, 32, 16);
        c.addView(Ui.text(this, title, 16, Ui.ON, 700));
        BarChart chart = new BarChart(this);
        chart.setData(data, best, current, dfs);
        c.addView(chart, Ui.lp(this, Ui.MATCH, Ui.dp(this, 140), 12));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        p.topMargin = Ui.dp(this, 6);
        c.setLayoutParams(p);
        return c;
    }

    // ================================================================= utilitários

    private LinearLayout.LayoutParams gapLeft(int dp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        p.leftMargin = Ui.dp(this, dp);
        return p;
    }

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
            case "0": return "cabo";
            case "1": return "2.4 GHz";
            case "2": return "5 GHz";
            case "4": return "6 GHz";
            default: return accessType;
        }
    }

    private static String initial(String s) {
        if (s == null || s.isEmpty()) return "?";
        char ch = s.charAt(0);
        return Character.isLetterOrDigit(ch) ? String.valueOf(Character.toUpperCase(ch)) : "?";
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
