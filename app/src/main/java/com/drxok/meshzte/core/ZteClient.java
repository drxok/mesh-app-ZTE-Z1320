package com.drxok.meshzte.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cliente da interface web do ZTE Z1320 (firmware V9.0.19P1_BCL, Claro).
 * Tudo aqui foi tirado das capturas (HAR) da página 192.168.1.1.
 * Não usa nada do Android, para poder ser testado no PC.
 */
public class ZteClient {

    public static class ZteException extends Exception {
        public ZteException(String msg) { super(msg); }
    }

    public static class SessionExpired extends ZteException {
        public SessionExpired() { super("Sessão expirou"); }
    }

    private static final Pattern TMP_TOKEN = Pattern.compile("_sessionTmpToken\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern PUBKEY = Pattern.compile(
            "-----BEGIN PUBLIC KEY-----(.*?)-----END PUBLIC KEY-----", Pattern.DOTALL);

    private final String base;
    private String user;
    private String pass;
    private String pubKey = Crypto.DEFAULT_PUBKEY;
    private boolean loggedIn = false;
    private int timeoutMs = 15000;
    /** Cookies da sessão (o mesh identifica o login por cookie). */
    private final Map<String, String> cookies = new LinkedHashMap<>();
    private String lastToken = null;

    public ZteClient(String host) {
        String h = host.trim();
        if (!h.startsWith("http")) h = "http://" + h;
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        this.base = h;
    }

    public String getBase() { return base; }
    public boolean isLoggedIn() { return loggedIn; }

    // ------------------------------------------------------------------ HTTP

    private HttpURLConnection open(String pathQuery) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + pathQuery).openConnection();
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs * 2);
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("X-Requested-With", "XMLHttpRequest");
        c.setRequestProperty("Referer", base + "/");
        c.setRequestProperty("Accept", "*/*");
        c.setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9");
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MeshZTE/1.0");
        synchronized (cookies) {
            if (!cookies.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (Map.Entry<String, String> e : cookies.entrySet()) {
                    if (sb.length() > 0) sb.append("; ");
                    sb.append(e.getKey()).append('=').append(e.getValue());
                }
                c.setRequestProperty("Cookie", sb.toString());
            }
        }
        return c;
    }

    private volatile int lastCode = 0;
    private volatile String lastLocation = null;

    private String read(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        lastCode = code;
        lastLocation = c.getHeaderField("Location");
        storeCookies(c);
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) return "";
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    private String rawGet(String pathQuery) throws IOException {
        String sep = pathQuery.contains("?") ? "&" : "?";
        HttpURLConnection c = open(pathQuery + sep + "_=" + System.currentTimeMillis());
        try {
            return read(c);
        } finally {
            c.disconnect();
        }
    }

    private String rawGetNoStamp(String pathQuery) throws IOException {
        HttpURLConnection c = open(pathQuery);
        try {
            return read(c);
        } finally {
            c.disconnect();
        }
    }

    private String rawPost(String pathQuery, String body, boolean withCheck) throws IOException {
        HttpURLConnection c = open(pathQuery);
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            c.setRequestProperty("Origin", base);
            if (withCheck) c.setRequestProperty("Check", Crypto.rsaEncrypt(pubKey, Crypto.sha256Hex(body)));
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(b.length);
            OutputStream os = c.getOutputStream();
            os.write(b);
            os.close();
            return read(c);
        } finally {
            c.disconnect();
        }
    }

    private void storeCookies(HttpURLConnection c) {
        Map<String, List<String>> h = c.getHeaderFields();
        if (h == null) return;
        for (Map.Entry<String, List<String>> e : h.entrySet()) {
            if (e.getKey() == null || !e.getKey().equalsIgnoreCase("Set-Cookie")) continue;
            for (String v : e.getValue()) {
                String first = v.split(";", 2)[0].trim();
                int eq = first.indexOf('=');
                if (eq <= 0) continue;
                String name = first.substring(0, eq).trim();
                String val = first.substring(eq + 1).trim();
                boolean expired = v.toLowerCase().contains("max-age=0") || val.isEmpty() || "deleted".equals(val);
                synchronized (cookies) {
                    if (expired) cookies.remove(name); else cookies.put(name, val);
                }
            }
        }
    }

    /** Igual ao encodeURIComponent() do JavaScript. */
    public static String enc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (byte bb : s.getBytes(StandardCharsets.UTF_8)) {
            int b = bb & 0xff;
            if ((b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z') || (b >= '0' && b <= '9')
                    || "-_.!~*'()".indexOf(b) >= 0) {
                sb.append((char) b);
            } else {
                sb.append('%').append(String.format("%02X", b));
            }
        }
        return sb.toString();
    }

    private static String find(Pattern p, String s) {
        if (s == null) return null;
        Matcher m = p.matcher(s);
        return m.find() ? m.group(1) : null;
    }

    /** "\x32\x33..." -> "23..." */
    private static String unescapeJs(String s) {
        if (s == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 3 < s.length() && s.charAt(i + 1) == 'x') {
                try {
                    sb.append((char) Integer.parseInt(s.substring(i + 2, i + 4), 16));
                    i += 3;
                    continue;
                } catch (NumberFormatException ignored) { }
            }
            sb.append(ch);
        }
        return sb.toString();
    }

    // ----------------------------------------------------------------- LOGIN

    public void setCredentials(String user, String pass) {
        this.user = user;
        this.pass = pass;
    }

    public synchronized void login() throws IOException, ZteException {
        if (user == null || pass == null) throw new ZteException("Informe usuário e senha");
        loggedIn = false;
        synchronized (cookies) { cookies.clear(); }
        // igual ao navegador: abre a página inicial antes do login
        String home = rawGet("/");
        String pk0 = find(PUBKEY, home);
        if (pk0 != null) pubKey = pk0.replace("\\n", "").replaceAll("\\s", "");
        String entry = rawGetNoStamp("/?_type=loginData&_tag=login_entry");
        String sess = find(Pattern.compile("\"sess_token\"\\s*:\\s*\"([^\"]*)\""), entry);
        String lock = find(Pattern.compile("\"lockingTime\"\\s*:\\s*(\\d+)"), entry);
        if (lock != null && !lock.equals("0")) {
            throw new ZteException("Login bloqueado por " + lock + " s (muitas tentativas). Espere e tente de novo.");
        }
        if (sess == null) throw new ZteException("Não achei o token de login. É mesmo o Z1320 nesse endereço?");
        String saltXml = rawGet("/?_type=loginData&_tag=login_token");
        String salt = find(Pattern.compile(">\\s*([^<\\s]+)\\s*</ajax_response_xml_root>"), saltXml);
        if (salt == null) throw new ZteException("Não achei o login_token");

        String body = "Password=" + Crypto.sha256Hex(pass + salt)
                + "&Username=" + enc(user)
                + "&_sessionTOKEN=" + sess
                + "&action=login";
        String resp = rawPost("/?_type=loginData&_tag=login_entry", body, false);
        String errType = find(Pattern.compile("\"loginErrType\"\\s*:\\s*\"([^\"]*)\""), resp);
        String errMsg = find(Pattern.compile("\"loginErrMsg\"\\s*:\\s*\"([^\"]*)\""), resp);
        if (errType != null && errType.contains("locked")) {
            throw new ZteException("O mesh bloqueou o login por excesso de tentativas. "
                    + "Espere uns 10 minutos sem tentar (ou reinicie o mesh) e tente uma vez só.");
        }
        if (errType != null && errType.contains("exceed_max_session")) {
            throw new ZteException("exceed_max_session");
        }
        if (errType != null && !errType.isEmpty()) {
            throw new ZteException("Login recusado (" + errType + ")"
                    + (errMsg != null && !errMsg.isEmpty() ? ": " + errMsg : "")
                    + ". Confira usuário e senha.");
        }
        if (!resp.contains("login_need_refresh") && !resp.contains("sess_token")) {
            String r = resp.replaceAll("\\s+", " ").trim();
            if (r.length() > 300) r = r.substring(0, 300) + "…";
            throw new ZteException("Resposta inesperada no login (HTTP " + lastCode
                    + (lastLocation != null ? " → " + lastLocation : "") + "):\n" + (r.isEmpty() ? "(vazia)" : r)
                    + "\n\nSe o PC estiver logado na página do mesh, saia por lá e tente de novo.");
        }
        // carrega a página principal (pega a chave pública atual, se mudou)
        String main = rawGet("/");
        String pk = find(PUBKEY, main);
        if (pk != null) pubKey = pk.replace("\\n", "").replaceAll("\\s", "");
        String tk = unescapeJs(find(TMP_TOKEN, main));
        if (tk == null) throw new ZteException("Login não foi aceito pelo mesh");
        lastToken = tk;
        loggedIn = true;
    }

    /** Sai da sessão (libera a vaga no mesh, que aceita poucas sessões ao mesmo tempo). */
    public synchronized void logout() {
        if (!loggedIn) return;
        try {
            String t = lastToken != null ? lastToken : "";
            rawPost("/?_type=loginData&_tag=logout_entry", "IF_LogOff=1&_sessionTOKEN=" + t, false);
        } catch (Exception ignored) {
        } finally {
            loggedIn = false;
            synchronized (cookies) { cookies.clear(); }
        }
    }

    // -------------------------------------------------------------- SESSÃO

    /** Abre uma "página" (menuView) como o navegador faz e devolve o _sessionTmpToken dela. */
    public String view(String tag) throws IOException, ZteException {
        String page = rawGet("/?_type=menuView&_tag=" + tag + "&Menu3Location=0");
        String t = unescapeJs(find(TMP_TOKEN, page));
        if (t == null || t.isEmpty()) {
            loggedIn = false;
            throw new SessionExpired();
        }
        lastToken = t;
        return t;
    }

    public String data(String tagAndArgs) throws IOException, ZteException {
        String r = rawGet("/?_type=menuData&_tag=" + tagAndArgs);
        checkSession(r);
        return r;
    }

    public String hidden(String tag) throws IOException, ZteException {
        String r = rawGet("/?_type=hiddenData&_tag=" + tag);
        checkSession(r);
        return r;
    }

    private void checkSession(String r) throws SessionExpired {
        if (r == null) return;
        String head = r.length() > 400 ? r.substring(0, 400) : r;
        if (head.contains("SessionTimeout") || head.contains("<!DOCTYPE") || head.contains("<html")) {
            loggedIn = false;
            throw new SessionExpired();
        }
    }

    /** POST igual ao dataPost(): adiciona _sessionTOKEN e o header Check. */
    public String post(String tagAndArgs, String body, String token) throws IOException, ZteException {
        String full = body + "&_sessionTOKEN=" + token;
        String r = rawPost("/?_type=menuData&_tag=" + tagAndArgs, full, true);
        checkSession(r);
        return r;
    }

    private static void requireOk(String xml, String what) throws ZteException {
        String err = Xml.tag(xml, "IF_ERRORSTR");
        String id = Xml.tag(xml, "IF_ERRORID");
        if ("SUCC".equals(err) || "0".equals(id)) return;
        if (xml != null && xml.matches("(?s).*\"IF_ERRORID\"\\s*:\\s*0[,}].*")) return;
        throw new ZteException(what + " falhou: " + (err != null ? err : (xml == null ? "sem resposta"
                : xml.substring(0, Math.min(200, xml.length())))));
    }

    // ---------------------------------------------------------- STATUS

    public Map<String, String> wanStatus() throws IOException, ZteException {
        view("ethWanStatus");
        Map<String, String> m = new LinkedHashMap<>();
        m.putAll(Xml.first(data("wan_internet_lua.lua&TypeUplink=2&pageType=1"), "ID_WAN_COMFIG"));
        Map<String, String> eth = Xml.first(data("eth_interface_status_lua.lua"), "OBJ_ETH_ID");
        for (Map.Entry<String, String> e : eth.entrySet()) m.put("eth." + e.getKey(), e.getValue());
        return m;
    }

    private boolean ethViewOk = false;

    /** {recebidos, enviados} em bytes, para o medidor em tempo real (leve: só os contadores). */
    public long[] ethBytes() throws IOException, ZteException {
        if (!ethViewOk) { view("ethWanStatus"); ethViewOk = true; }
        Map<String, String> eth;
        try {
            eth = Xml.first(data("eth_interface_status_lua.lua"), "OBJ_ETH_ID");
        } catch (SessionExpired e) {
            ethViewOk = false;
            throw e;
        }
        if (eth.get("BytesReceived") == null) {
            view("ethWanStatus");
            eth = Xml.first(data("eth_interface_status_lua.lua"), "OBJ_ETH_ID");
        }
        return new long[]{Long.parseLong(eth.get("BytesReceived").trim()), Long.parseLong(eth.get("BytesSent").trim())};
    }

    public Map<String, String> deviceInfo() throws IOException, ZteException {
        view("statusMgr");
        return Xml.first(data("devmgr_statusmgr_lua.lua"), "OBJ_DEVINFO_ID");
    }

    // ---------------------------------------------------------- TOPOLOGIA

    /** JSON {"apData":{...}} com os nós do mesh. */
    private String lastNodes = null;

    /** Última lista de pontos lida (sem ir na rede). */
    public String meshNodesCached() { return lastNodes == null ? "{}" : lastNodes; }

    public String meshNodesJson() throws IOException, ZteException {
        view("mmTopology");
        lastNodes = data("topo_lua.lua&Action=GetALLAP");
        return lastNodes;
    }

    /** JSON {"clientsData":{...}} com os aparelhos conectados. */
    public String clientsJson() throws IOException, ZteException {
        view("mmTopology");
        return data("topo_lua.lua&Action=GetALLClients");
    }

    public void renameClient(String mac, String alias) throws IOException, ZteException {
        String t = view("mmTopology");
        String r = post("topo_lua.lua&Action=SET_ALIAS",
                "InstIdentity=" + enc(mac) + "&Alias=" + enc(alias), t);
        requireOk(r, "Renomear");
    }

    // ---------------------------------------------------------- BLOQUEIO (filtro MAC)

    public static class AclRule {
        public String instId, name, iface, mac;
    }

    public static class AclState {
        public List<Map<String, String>> policies = new ArrayList<>(); // _InstID, Alias, ACLPolicy
        public List<AclRule> rules = new ArrayList<>();
        public java.util.Set<String> blockedMacs = new java.util.HashSet<>(); // da tabela de status
    }

    public AclState aclState() throws IOException, ZteException {
        view("wlanAdvanced");
        return readAcl();
    }

    private AclState readAcl() throws IOException, ZteException {
        AclState s = new AclState();
        s.policies = Xml.instances(data("wlan_macfilteraclpolicy_lua.lua"), "OBJ_WLANACL_ID");
        for (Map<String, String> m : Xml.instances(data("wlan_macfilterrule_m.lua"), "OBJ_ACLCFG_ID")) {
            AclRule r = new AclRule();
            r.instId = m.containsKey("_OBJ_InstID") ? m.get("_OBJ_InstID") : m.get("_InstID");
            r.name = m.get("Name");
            r.iface = m.get("Interface");
            r.mac = m.get("MACAddress");
            if (r.instId != null && r.mac != null) {
                s.rules.add(r);
                s.blockedMacs.add(r.mac.toLowerCase());
            }
        }
        try {
            for (Map<String, String> m : Xml.instances(data("wlan_acllist_status_lua.lua"), "OBJ_WLANACL_STATUS_ID")) {
                if (m.get("MACAddress") != null && "Ban".equals(m.get("WlanAclPolicy"))) {
                    s.blockedMacs.add(m.get("MACAddress").toLowerCase());
                }
            }
        } catch (ZteException e) {
            if (e instanceof SessionExpired) throw e;
        }
        return s;
    }

    private void applyPolicies(List<Map<String, String>> pol, List<String> values, String token)
            throws IOException, ZteException {
        StringBuilder b = new StringBuilder("IF_ACTION=Apply&_InstNum=").append(pol.size());
        for (int i = 0; i < pol.size(); i++) {
            b.append("&_InstID_").append(i).append('=').append(enc(pol.get(i).get("_InstID")));
            b.append("&ACLPolicy_").append(i).append('=').append(values.get(i));
        }
        b.append("&_InstID=&Btn_cancel_MACFilterACLPolicy=&Btn_apply_MACFilterACLPolicy=");
        requireOk(post("wlan_macfilteraclpolicy_lua.lua", b.toString(), token), "Modo do filtro");
    }

    /**
     * Bloqueia um MAC: liga "Lista negra" nas redes ativas (NUNCA White List)
     * e cria a regra. Se alguma rede estiver em White List, não mexe em nada.
     */
    public String block(String mac, String name, List<String> enabledApIds) throws IOException, ZteException {
        String t = view("wlanAdvanced");
        AclState s = readAcl();
        for (AclRule r : s.rules) {
            if (mac.equalsIgnoreCase(r.mac)) return r.instId; // já bloqueado
        }
        List<String> vals = new ArrayList<>();
        boolean change = false;
        for (Map<String, String> p : s.policies) {
            String cur = p.get("ACLPolicy");
            if ("Allow".equals(cur)) {
                throw new ZteException("A rede " + p.get("Alias") + " está em White List. "
                        + "Por segurança o app não mexe nesse modo; ajuste pela página web.");
            }
            String want = cur;
            if (enabledApIds.contains(p.get("_InstID")) && !"Ban".equals(cur)) {
                want = "Ban";
                change = true;
            }
            vals.add(want == null ? "Disabled" : want);
        }
        if (change) applyPolicies(s.policies, vals, t);

        String n = name == null ? "" : name.replaceAll("[^A-Za-z0-9_-]", "");
        if (n.isEmpty()) n = "bloq";
        if (n.length() > 10) n = n.substring(0, 10);
        String body = "IF_ACTION=Apply&OBJ_ACLCFG_ID._OBJ_InstID=-1"
                + "&OBJ_ACLCFG_ID.Name=" + enc(n)
                + "&OBJ_ACLCFG_ID.Interface="
                + "&OBJ_ACLCFG_ID.MACAddress=" + enc(mac.toLowerCase());
        String r = post("wlan_macfilterrule_m.lua", body, t);
        requireOk(r, "Bloquear");
        return Xml.tag(r, "INSTIDENTITY");
    }

    /** Desbloqueia: apaga a regra e, se não sobrar nenhuma, volta para "Sem filtro". */
    public void unblock(String mac, String knownInstId, String knownName) throws IOException, ZteException {
        String t = view("wlanAdvanced");
        AclState s = readAcl();
        boolean found = false;
        for (AclRule r : s.rules) {
            if (mac.equalsIgnoreCase(r.mac)) found = true;
        }
        if (!found) {
            if (knownInstId == null) {
                throw new ZteException("Não achei a regra desse aparelho. Remova pela página web (WLAN > Avançado).");
            }
            AclRule r = new AclRule();
            r.instId = knownInstId;
            r.name = knownName;
            r.iface = "";
            r.mac = mac.toLowerCase();
            s.rules.add(r);
        }
        for (AclRule r : s.rules) {
            if (!mac.equalsIgnoreCase(r.mac)) continue;
            String body = "IF_ACTION=Delete&OBJ_ACLCFG_ID._OBJ_InstID=" + enc(r.instId)
                    + "&OBJ_ACLCFG_ID.Name=" + enc(r.name == null ? "" : r.name)
                    + "&OBJ_ACLCFG_ID.Interface=" + enc(r.iface == null ? "" : r.iface)
                    + "&OBJ_ACLCFG_ID.MACAddress=" + enc(r.mac);
            requireOk(post("wlan_macfilterrule_m.lua", body, t), "Desbloquear");
        }
        AclState after = readAcl();
        if (after.rules.isEmpty() && after.blockedMacs.isEmpty()) {
            List<String> vals = new ArrayList<>();
            boolean change = false;
            for (Map<String, String> p : after.policies) {
                String cur = p.get("ACLPolicy");
                if ("Ban".equals(cur)) {
                    vals.add("Disabled");
                    change = true;
                } else {
                    vals.add(cur == null ? "Disabled" : cur);
                }
            }
            if (change) applyPolicies(after.policies, vals, t);
        }
    }

    // ---------------------------------------------------------- WI-FI

    public static class Ssid {
        public Map<String, String> ap;   // OBJ_WLANAP_ID
        public String pskInstId;         // DEV.WIFI.APx.PSK1
        public String band;              // 2.4GHz / 5GHz
        public String id() { return ap.get("_InstID"); }
        public String name() { return ap.get("ESSID"); }
        public boolean enabled() { return "1".equals(ap.get("Enable")); }
        public boolean guest() { return "1".equals(ap.get("guestSSID")); }
        public boolean hidden() { return "1".equals(ap.get("ESSIDHideEnable")); }
        /** Só WPA2-PSK-AES foi capturado; outros modos ficam só leitura. */
        public boolean editable() {
            return "11i".equals(ap.get("BeaconType"))
                    && "PSKAuthentication".equals(ap.get("11iAuthMode"))
                    && "AESEncryption".equals(ap.get("11iEncryptType"));
        }
    }

    public List<Ssid> ssids() throws IOException, ZteException {
        view("wlanBasic");
        String x = data("wlan_sssidconf_lua.lua");
        Map<String, String> bands = new LinkedHashMap<>();
        for (Map<String, String> rd : Xml.instances(x, "OBJ_WLANSETTING_ID")) {
            bands.put(rd.get("_InstID"), rd.get("Band"));
        }
        List<Ssid> out = new ArrayList<>();
        for (Map<String, String> ap : Xml.instances(x, "OBJ_WLANAP_ID")) {
            Ssid s = new Ssid();
            s.ap = ap;
            s.pskInstId = ap.get("_InstID") + ".PSK1";
            s.band = bands.get(ap.get("WLANViewName"));
            out.add(s);
        }
        return out;
    }

    /** Senha atual do Wi-Fi (GetPassword + decodePara com o token da página). */
    public String wifiPassword(Ssid s) throws IOException, ZteException {
        String t = view("wlanBasic");
        String r = post("wlan_sssidconf_lua.lua",
                "IF_ACTION=GetPassword&_InstID_PASS=" + s.pskInstId + "&PASSTYPE=PSK", t);
        Map<String, String> psk = Xml.first(r, "OBJ_WLANPSK_ID");
        String v = psk.get("KeyPassphrase");
        if (v == null) throw new ZteException("O mesh não devolveu a senha");
        String dec = Crypto.decodePara(v, t, Crypto.reverse(t));
        return dec != null ? dec : v;
    }

    /**
     * Salva nome/senha/ligado/oculto de uma rede. Corpo igual ao capturado
     * no "Aplicar" da página WLAN Básica.
     */
    public void saveSsid(Ssid s, String essid, String password, boolean enable, boolean hide)
            throws IOException, ZteException {
        if (!s.editable()) throw new ZteException("Essa rede usa um modo de segurança que o app ainda não edita");
        if (essid == null || essid.isEmpty() || essid.length() > 32) throw new ZteException("Nome da rede inválido (1 a 32 caracteres)");
        if (password == null || password.length() < 8 || password.length() > 63) {
            throw new ZteException("A senha precisa ter de 8 a 63 caracteres");
        }
        String t = view("wlanBasic");
        String key = Crypto.randomDigits(16);
        String iv = Crypto.randomDigits(16);
        Map<String, String> a = s.ap;
        String body = "IF_ACTION=Apply"
                + "&Enable=" + (enable ? "1" : "0")
                + "&_InstID=" + enc(s.id())
                + "&_PSKCONIG=Y"
                + "&BeaconType=" + enc(a.get("BeaconType"))
                + "&WPA3EncryptType=" + enc(a.get("WPA3EncryptType"))
                + "&WPA3AuthMode=" + enc(a.get("WPA3AuthMode"))
                + "&WPAAuthMode=" + enc(a.get("WPAAuthMode"))
                + "&11iAuthMode=" + enc(a.get("11iAuthMode"))
                + "&WPAEncryptType=" + enc(a.get("WPAEncryptType"))
                + "&11iEncryptType=" + enc(a.get("11iEncryptType"))
                + "&_InstID_PSK=" + enc(s.pskInstId)
                + "&ESSID=" + enc(essid)
                + "&ESSIDHideEnable=" + (hide ? "1" : "0")
                + "&EncryptionType=WPA2-PSK-AES"
                + "&KeyPassphrase=" + enc(Crypto.encodePara(password, key, iv))
                + "&FakePasKeyPassphrase="
                + "&Switch_KeyPassType=0"
                + "&Btn_cancel_WLANSSIDConf=&Btn_apply_WLANSSIDConf=&Btn_apply_WLANSSIDConf_confirm="
                + "&encode=" + enc(Crypto.rsaEncrypt(pubKey, key + "+" + iv));
        requireOk(post("wlan_sssidconf_lua.lua", body, t), "Salvar Wi-Fi");
    }

    // ---------------------------------------------------------- RÁDIO (canal/largura)

    public static class Radio {
        public Map<String, String> cfg;
        public Map<String, String> channelsByWidth = new LinkedHashMap<>(); // largura -> lista de canais
        public String id() { return cfg.get("_InstID"); }
        public String band() { return cfg.get("Band"); }
        public boolean auto() { return "1".equals(cfg.get("AutoChannelEnabled")); }
    }

    public List<Radio> radios() throws IOException, ZteException {
        view("wlanBasic");
        String x = data("wlan_basicadconf_lua.lua");
        List<Radio> out = new ArrayList<>();
        List<Map<String, String>> ch = Xml.instances(x, "OBJ_CHANNEL_ID");
        for (Map<String, String> m : Xml.instances(x, "OBJ_WLANSETTING_ID")) {
            if (!m.containsKey("Standard")) continue;
            Radio r = new Radio();
            r.cfg = m;
            for (Map<String, String> c : ch) {
                if (m.get("Band") != null && m.get("Band").equals(c.get("Band"))) {
                    r.channelsByWidth.put(c.get("BandWidth"), c.get("ChannelList"));
                }
            }
            out.add(r);
        }
        return out;
    }

    /** channel = null para automático. */
    public void saveRadio(Radio r, String channel, String bandWidth) throws IOException, ZteException {
        String t = view("wlanBasic");
        Map<String, String> c = r.cfg;
        boolean auto = channel == null;
        String list = r.channelsByWidth.get(bandWidth);
        if (list == null) list = c.get("ChannelList");
        if (list == null) list = r.channelsByWidth.isEmpty() ? "" : r.channelsByWidth.values().iterator().next();
        StringBuilder b = new StringBuilder("IF_ACTION=Apply");
        b.append("&_InstID=").append(enc(r.id()));
        b.append("&BasicDataRates=").append(enc(c.get("BasicDataRates")));
        b.append("&OpDataRates=").append(enc(c.get("OpDataRates")));
        b.append("&11nMode=").append(enc(c.get("11nMode")));
        b.append("&GreenField=").append(enc(c.get("GreenField")));
        b.append("&AutoChannelEnabled=").append(auto ? "1" : "0");
        b.append("&Band=").append(enc(c.get("Band")));
        b.append("&Channel=").append(auto ? "NULL" : enc(channel));
        if (!auto && "2.4GHz".equals(c.get("Band")) && !"20MHz".equals(bandWidth)) {
            b.append("&SideBand=").append(enc(c.get("SideBand") == null ? "AboveControlChannel" : c.get("SideBand")));
        }
        b.append("&Standard=").append(enc(c.get("Standard")));
        b.append("&ChannelList=").append(enc(list));
        b.append("&BandWidth=").append(enc(bandWidth));
        b.append("&CardMode=").append(enc(c.get("CardMode")));
        b.append("&PowerEnhance=").append(enc(c.get("PowerEnhance")));
        b.append("&TxPower=").append(enc(c.get("TxPower")));
        requireOk(post("wlan_basicadconf_lua.lua", b.toString(), t), "Salvar rádio");
    }

    // ---------------------------------------------------------- HORA (SNTP)

    public Map<String, String> sntp() throws IOException, ZteException {
        view("sntpMenu");
        Map<String, String> m = Xml.first(data("sntp_m.lua"), "OBJ_SNTP_ID");
        try {
            Map<String, String> h = Xml.first(hidden("sntp_data"), "OBJ_SNTP_ID");
            if (h.get("SynStatusCode") != null) m.put("SynStatusCode", h.get("SynStatusCode"));
        } catch (ZteException ignored) { }
        return m;
    }

    public void saveSntp(Map<String, String> cur, String[] servers, String interval) throws IOException, ZteException {
        String t = view("sntpMenu");
        String inst = cur.get("_OBJ_InstID");
        if (inst == null) inst = cur.get("_InstID");
        if (inst == null) inst = "IGD";
        StringBuilder b = new StringBuilder("IF_ACTION=Apply");
        b.append("&OBJ_SNTP_ID._OBJ_InstID=").append(enc(inst));
        b.append("&OBJ_SNTP_ID.CurrentLocalTime=").append(enc(cur.get("CurrentLocalTime")));
        b.append("&OBJ_SNTP_ID.ZoneIndex=").append(enc(cur.get("ZoneIndex")));
        b.append("&OBJ_SNTP_ID.DaylightSavingsUsed=").append(enc(cur.get("DaylightSavingsUsed") == null ? "0" : cur.get("DaylightSavingsUsed")));
        for (int i = 0; i < 5; i++) {
            String v = i < servers.length && servers[i] != null ? servers[i].trim() : "";
            b.append("&OBJ_SNTP_ID.NtpServer").append(i + 1).append('=').append(enc(v));
        }
        b.append("&OBJ_SNTP_ID.PollTimeInterval=").append(enc(interval));
        b.append("&OBJ_SNTP_ID.Dscp=").append(enc(cur.get("Dscp") == null ? "" : cur.get("Dscp")));
        requireOk(post("sntp_m.lua", b.toString(), t), "Salvar hora");
    }

    // ---------------------------------------------------------- DIRECIONAMENTO DE BANDA

    /** true = ligado. */
    public boolean bandSteering() throws IOException, ZteException {
        view("wlanbandsteer");
        Map<String, String> m = Xml.first(data("wlan_band_steering_lua.lua"), "OBJ_WLANBANDSTEER_ID");
        return "1".equals(m.get("BandSteering"));
    }

    public void setBandSteering(boolean on) throws IOException, ZteException {
        String t = view("wlanbandsteer");
        Map<String, String> m = Xml.first(data("wlan_band_steering_lua.lua"), "OBJ_WLANBANDSTEER_ID");
        String inst = m.get("_InstID") == null ? "IGD" : m.get("_InstID");
        String body = "IF_ACTION=Apply&_InstID=" + enc(inst) + "&InternalHost=&BandSteering=" + (on ? "1" : "0")
                + "&Btn_cancel_WlanBandSteer=&Btn_apply_WlanBandSteer=";
        requireOk(post("wlan_band_steering_lua.lua", body, t), "Direcionamento de banda");
    }

    // ---------------------------------------------------------- DNS (Servidor DHCP)

    /** Campos do quadro "Servidor DHCP" (DnsServerSource 1 = ISP DNS ligado). */
    public Map<String, String> dhcpConfig() throws IOException, ZteException {
        view("lanMgrIpv4");
        return Xml.first(data("dhcp4s_dhcpbasiccfg_lua.lua"), "OBJ_Br0AndDhcpsHosCfg_ID");
    }

    /** dns1 == null volta para o DNS da operadora. Os outros campos são mantidos como estão. */
    public void saveDns(String dns1, String dns2) throws IOException, ZteException {
        String t = view("lanMgrIpv4");
        Map<String, String> m = Xml.first(data("dhcp4s_dhcpbasiccfg_lua.lua"), "OBJ_Br0AndDhcpsHosCfg_ID");
        if (m.get("IPAddr") == null) throw new ZteException("O mesh não devolveu a configuração do DHCP");
        String host = m.get("IPAddr");
        StringBuilder b = new StringBuilder("IF_ACTION=Apply");
        b.append("&IF_URL_HOST=").append(enc(host));
        b.append("&_InstID=").append(enc(m.get("_InstID") == null ? "IGD" : m.get("_InstID")));
        b.append("&IPAddr=").append(enc(host));
        b.append("&SubMask=").append(enc(m.get("SubMask")));
        b.append("&SubnetMask=").append(enc(m.get("SubnetMask")));
        b.append("&MinAddress=").append(enc(m.get("MinAddress")));
        b.append("&MaxAddress=").append(enc(m.get("MaxAddress")));
        b.append("&IPRouters=");
        if (dns1 != null) {
            b.append("&DNSServer1=").append(enc(dns1));
            b.append("&DNSServer2=").append(enc(dns2 == null || dns2.isEmpty() ? "0.0.0.0" : dns2));
        }
        b.append("&LeaseTime=").append(enc(m.get("LeaseTime")));
        b.append("&ServerEnable=").append(enc(m.get("ServerEnable") == null ? "1" : m.get("ServerEnable")));
        b.append("&DnsServerSource=").append(dns1 == null ? "1" : "0");
        b.append("&Btn_cancel_DHCPBasicCfg=&Btn_apply_DHCPBasicCfg=");
        requireOk(post("dhcp4s_dhcpbasiccfg_lua.lua", b.toString(), t), "Salvar DNS");
    }

    public static boolean validIp(String s) {
        if (s == null) return false;
        String[] p = s.trim().split("\\.");
        if (p.length != 4) return false;
        for (String x : p) {
            if (x.isEmpty() || x.length() > 3) return false;
            for (char c : x.toCharArray()) if (c < '0' || c > '9') return false;
            if (Integer.parseInt(x) > 255) return false;
        }
        return true;
    }

    // ---------------------------------------------------------- DIAGNÓSTICO

    /** Ping feito pelo mesh. Espera até ~40 s e devolve o texto do resultado. */
    public String ping(String host, int count) throws IOException, ZteException {
        String t = view("networkDiag");
        String body = "IF_ACTION=PingDiagnosis&_InstID=&Host=" + enc(host) + "&Interface=&NumofRepeat=" + count
                + "&DataBlockSize=56&Timeout=2000&Btn_PingDiagnosis=";
        requireOk(post("networkdiag_ping_lua.lua", body, t), "Ping");
        return waitDiag("networkdiag_ping_lua.lua", "OBJ_DEVPING_ID", "PingAck", 40);
    }

    public String traceroute(String host) throws IOException, ZteException {
        String t = view("networkDiag");
        String body = "IF_ACTION=TraceRouteDiagnosis&_InstID=&Control=0&Host=" + enc(host)
                + "&Interface=&MaxHopCount=30&Timeout=5000&Protocol=UDP&Btn_TraceRouteDiagnosis=";
        requireOk(post("networkdiag_traceroute_lua.lua", body, t), "Traceroute");
        return waitDiag("networkdiag_traceroute_lua.lua", "OBJ_TRACERT_ID", "Result", 150);
    }

    private String waitDiag(String lua, String obj, String field, int maxSec) throws IOException, ZteException {
        long end = System.currentTimeMillis() + maxSec * 1000L;
        while (System.currentTimeMillis() < end) {
            try { Thread.sleep(2000); } catch (InterruptedException e) { throw new ZteException("Cancelado"); }
            Map<String, String> m = Xml.first(data(lua), obj);
            String st = m.get("DiagnosticsState");
            if (st != null && !st.equals("Requested") && !st.equals("None")) {
                String r = m.get(field);
                if (r == null || r.equals("NULL") || r.trim().isEmpty()) return "Sem resposta (" + st + ")";
                return r.trim();
            }
        }
        throw new ZteException("O mesh demorou demais para responder");
    }

    // ---------------------------------------------------------- QoS (prioridade por aparelho)

    public boolean qosEnabled() throws IOException, ZteException {
        view("qosBasic");
        return "1".equals(Xml.first(data("qos_basic_m.lua"), "OBJ_QOSQB_ID").get("Enable"));
    }

    public void setQos(boolean on) throws IOException, ZteException {
        String t = view("qosBasic");
        requireOk(post("qos_basic_m.lua", "IF_ACTION=Apply&OBJ_QOSQB_ID._OBJ_InstID=IGD&OBJ_QOSQB_ID.Enable="
                + (on ? "1" : "0"), t), "QoS");
    }

    /** Regras de classificação (chaves sem o prefixo OBJ_QOSQC_ID.). */
    public List<Map<String, String>> qosRules() throws IOException, ZteException {
        view("qosType");
        return Xml.instances(data("qos_type_m.lua"), "OBJ_QOSQC_ID");
    }

    private static final String[] QC_FIELDS = {"Enable", "_OBJ_InstID", "Alias", "Order", "AllInterface", "DevIn",
            "MACSrc", "MACDest", "VlanPrio", "VlanID", "L2Protocol", "IPSrc", "IPSrcMask", "IPDest", "IPDestMask",
            "DSCPCheck", "L3ProtocolList", "VlanPrioMark", "DscpMark", "TrafficClass"};

    private String qcBody(String action, Map<String, String> r) {
        StringBuilder b = new StringBuilder("IF_ACTION=").append(action);
        for (String f : QC_FIELDS) {
            String v = r.get(f);
            b.append("&OBJ_QOSQC_ID.").append(f).append('=').append(enc(v == null ? "" : v));
        }
        return b.toString();
    }

    /** Põe o que o aparelho envia na fila 1 (a mais alta) e liga o QoS se estiver desligado. */
    public void prioritize(String mac, String name) throws IOException, ZteException {
        String m = mac.toLowerCase(java.util.Locale.US);
        for (Map<String, String> r : qosRules()) {
            if (m.equalsIgnoreCase(r.get("MACSrc"))) { removeQosRule(r); break; }
        }
        String alias = ("Prio " + (name == null ? "" : name)).replaceAll("[^A-Za-z0-9 ]", " ").replaceAll(" +", " ").trim();
        if (alias.length() > 21) alias = alias.substring(0, 21).trim();
        if (alias.length() < 1) alias = "Prio";
        Map<String, String> r = new LinkedHashMap<>();
        r.put("Enable", "1"); r.put("_OBJ_InstID", "-1"); r.put("Alias", alias); r.put("Order", "");
        r.put("AllInterface", "0"); r.put("DevIn", "LAN"); r.put("MACSrc", m); r.put("MACDest", "");
        r.put("VlanPrio", "-1"); r.put("VlanPrioMark", "-1"); r.put("DscpMark", "-1"); r.put("TrafficClass", "1");
        // MAC de destino "qualquer": a página manda os campos vazios (":::::") ou zerados
        ZteException last = null;
        for (String dest : new String[]{":::::", "00:00:00:00:00:00"}) {
            r.put("MACDest", dest);
            try {
                String t = view("qosType");
                requireOk(post("qos_type_m.lua", qcBody("Apply", r), t), "Criar prioridade");
                last = null;
                break;
            } catch (SessionExpired e) {
                throw e;
            } catch (ZteException e) {
                last = e;
            }
        }
        if (last != null) throw last;
        if (!qosEnabled()) setQos(true);
    }

    public void removeQosRule(Map<String, String> r) throws IOException, ZteException {
        String t = view("qosType");
        requireOk(post("qos_type_m.lua", qcBody("Delete", r), t), "Remover prioridade");
    }

    // ---------------------------------------------------------- REINICIAR

    public void reboot() throws IOException, ZteException {
        String t = view("rebootAndReset");
        String r = post("devmgr_restartmgr_lua.lua", "IF_ACTION=Restart&Btn_restart=", t);
        requireOk(r, "Reiniciar");
    }
}
