package com.tiktokhud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Klien TikTok Live langsung (tanpa signing server, tanpa API key, tanpa library).
 *
 * Alur: username -> room id -> cookie ttwid anonim -> bootstrap HTTP im/fetch (cursor) -> WSS langsung
 * (heartbeat + enter room) sambil memoling im/fetch sebagai jalur cadangan. Pesan dari dua jalur digabung
 * dan duplikatnya dibuang lewat msgId di TikTokBridge. Jalur HTTP tetap berjalan saat WebSocket putus,
 * jadi chat tidak hilang selama menyambung ulang.
 *
 * Parameter dan urutan langkah mengikuti implementasi terbuka PirateTok (0BSD) serta pengamatan
 * dari klien lain; kodenya ditulis sendiri.
 */
final class TikTokLiveClient {
    private enum Exit { CLOSED, ERROR, DEVICE_BLOCKED, NOT_LIVE }

    private static final class LiveException extends Exception {
        final Exit exit;
        LiveException(Exit exit, String msg) { super(msg); this.exit = exit; }
    }

    /** Hasil satu panggilan im/fetch. */
    record Fetch(List<Pb.Field> messages, String cursor, long intervalMs, String pushServer, String internalExt) {}

    private static final String WEB = "https://www.tiktok.com/";
    private static final String WEBCAST = "https://webcast.tiktok.com/webcast/";
    private static final String WS_DEFAULT = "wss://webcast-ws.tiktok.com/webcast/im/ws_proxy/ws_reuse_supplement/";
    private static final String[] USER_AGENTS = {
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36",
            "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    };
    private static final String LANG = "en", REGION = "US";
    private static final long HEARTBEAT_MS = 10_000, STALE_MS = 60_000, DEFAULT_FETCH_MS = 2_000, MIN_FETCH_MS = 1_500;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final String username;
    private volatile boolean stopped = false;
    private volatile WebSocket ws;
    private volatile long lastData;
    private volatile CompletableFuture<Exit> done;
    private volatile String ttwid, ua;
    private volatile String roomId;                       // disimpan antar sambung ulang
    private volatile String cursor = "", internalExt = "", pushServer = "";
    private Thread thread, pollThread;
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tiktokhud-send");
        t.setDaemon(true);
        return t;
    });
    private final ScheduledExecutorService timers = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "tiktokhud-timer");
        t.setDaemon(true);
        return t;
    });

    TikTokLiveClient(String username) {
        this.username = username.trim().replace("@", "");
    }

    void start() {
        timers.scheduleWithFixedDelay(this::heartbeat, HEARTBEAT_MS, HEARTBEAT_MS, TimeUnit.MILLISECONDS);
        timers.scheduleWithFixedDelay(this::watchdog, 5_000, 5_000, TimeUnit.MILLISECONDS);
        thread = new Thread(this::loop, "tiktokhud-live");
        thread.setDaemon(true);
        thread.start();
        pollThread = new Thread(this::pollLoop, "tiktokhud-poll");
        pollThread.setDaemon(true);
        pollThread.start();
    }

    void stop() {
        stopped = true;
        WebSocket w = ws;
        if (w != null) {
            try { w.abort(); } catch (Throwable ignored) {}
        }
        CompletableFuture<Exit> d = done;
        if (d != null) d.complete(Exit.CLOSED);
        timers.shutdownNow();
        sender.shutdownNow();
        if (thread != null) thread.interrupt();
        if (pollThread != null) pollThread.interrupt();
        TikTokBridge.polling = false;
    }

    /** Dipanggil saat TikTok menandai live berakhir: room id dicari ulang pada sambungan berikutnya. */
    void liveEnded() {
        roomId = null;
        cursor = "";
        internalExt = "";
        pushServer = "";
        CompletableFuture<Exit> d = done;
        if (d != null) d.complete(Exit.CLOSED);
    }

    // ================= loop & reconnect =================
    private void loop() {
        int attempt = 0, failures = 0;
        while (!stopped) {
            long started = System.currentTimeMillis();
            Exit exit;
            try {
                exit = runOnce();
            } catch (LiveException e) {
                exit = e.exit;
                TikTokBridge.error = e.getMessage();
                if (exit == Exit.NOT_LIVE) roomId = null;
            } catch (InterruptedException e) {
                break;
            } catch (Exception e) {
                exit = Exit.ERROR;
                TikTokBridge.error = "Gagal: " + rootMessage(e);
            }
            TikTokBridge.connected = false;
            TikTokBridge.connecting = false;
            if (stopped) break;

            long lived = System.currentTimeMillis() - started;
            if (exit == Exit.DEVICE_BLOCKED || (exit == Exit.ERROR && lived < 30_000)) {
                ttwid = null;
                ua = null;
            }
            if (exit == Exit.ERROR && lived < 30_000) failures++; else if (lived >= 30_000) failures = 0;
            if (failures >= 3) { roomId = null; cursor = ""; failures = 0; }   // cari room & cursor ulang
            if (lived >= 30_000) attempt = 0;

            long delay;
            if (exit == Exit.NOT_LIVE) delay = 15_000;
            else if (exit == Exit.DEVICE_BLOCKED) delay = 2_000;
            else if (lived >= 30_000) delay = 3_000;                           // putus biasa: cepat sambung lagi
            else delay = Math.min(30_000L, 3_000L << Math.min(attempt, 3));
            attempt++;
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private Exit runOnce() throws Exception {
        TikTokBridge.connecting = true;
        TikTokBridge.error = "";
        if (ttwid == null) {
            ua = USER_AGENTS[new Random().nextInt(USER_AGENTS.length)];
            ttwid = fetchTtwid();
        }
        if (roomId == null) {
            roomId = fetchRoomId();
            cursor = "";
            internalExt = "";
            pushServer = "";
        }
        String room = roomId;

        if (cursor.isEmpty()) {                       // bootstrap: ambil chat terakhir lewat HTTP, tanpa suara
            Fetch b = fetchIm(room, "", 20);
            if (b != null) {
                absorb(b);
                dispatch(b, true);
            }
        }
        fetchInitialStats(room);

        done = new CompletableFuture<>();
        lastData = System.currentTimeMillis();
        String url = buildWsUrl(room, cursor, internalExt, pushServer);
        WebSocket w;
        try {
            w = HTTP.newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(20))
                    .header("User-Agent", ua)
                    .header("Cookie", "ttwid=" + ttwid)
                    .header("Origin", "https://www.tiktok.com")
                    .header("Referer", "https://www.tiktok.com/")
                    .header("Accept-Language", LANG + "-" + REGION + "," + LANG + ";q=0.9")
                    .header("Cache-Control", "no-cache")
                    .buildAsync(URI.create(url), new Listener(room))
                    .join();
        } catch (Exception e) {
            Throwable c = e;
            while (c.getCause() != null && !(c instanceof WebSocketHandshakeException)) c = c.getCause();
            if (c instanceof WebSocketHandshakeException he) {
                String msg = he.getResponse().headers().firstValue("Handshake-Msg").orElse("");
                if (msg.equals("DEVICE_BLOCKED")) throw new LiveException(Exit.DEVICE_BLOCKED, "TikTok menolak perangkat, mencoba lagi...");
                throw new LiveException(Exit.ERROR, "Handshake ditolak (HTTP " + he.getResponse().statusCode() + ") " + msg);
            }
            throw e;
        }
        ws = w;
        try {
            Exit exit = done.get();
            if (exit == Exit.CLOSED && !stopped && TikTokBridge.error.isBlank()) TikTokBridge.error = "Koneksi terputus, menyambung ulang...";
            return exit;
        } finally {
            ws = null;
        }
    }

    private void heartbeat() {
        try {
            String room = roomId;
            if (TikTokBridge.connected && ws != null && room != null) send(heartbeatFrame(room));
        } catch (Throwable ignored) {}
    }

    private void watchdog() {
        try {
            if (!TikTokBridge.connected || ws == null) return;
            if (System.currentTimeMillis() - lastData > STALE_MS) {
                TikTokBridge.error = "Tidak ada data 60 detik, menyambung ulang...";
                WebSocket w = ws;
                if (w != null) w.abort();
                CompletableFuture<Exit> d = done;
                if (d != null) d.complete(Exit.ERROR);
            }
        } catch (Throwable ignored) {}
    }

    // ================= jalur cadangan: poling im/fetch =================
    private void pollLoop() {
        long interval = DEFAULT_FETCH_MS;
        while (!stopped) {
            try {
                Thread.sleep(interval);
            } catch (InterruptedException e) {
                return;
            }
            String room = roomId;
            if (room == null || ttwid == null) { interval = MIN_FETCH_MS; continue; }
            Fetch r = fetchIm(room, cursor, 6);
            if (r == null) {
                TikTokBridge.fetchFail++;
                TikTokBridge.polling = false;
                interval = 3_000;
                continue;
            }
            TikTokBridge.fetchOk++;
            TikTokBridge.polling = true;
            absorb(r);
            dispatch(r, false);
            interval = r.intervalMs();
        }
    }

    private void absorb(Fetch f) {
        if (f.cursor() != null && !f.cursor().isBlank()) cursor = f.cursor();
        if (f.internalExt() != null && !f.internalExt().isBlank()) internalExt = f.internalExt();
        if (f.pushServer() != null && !f.pushServer().isBlank()) pushServer = f.pushServer();
    }

    private void dispatch(Fetch f, boolean quiet) {
        for (Pb.Field m : f.messages()) handleMessageField(m, quiet);
    }

    private Fetch fetchIm(String room, String cur, int historyCount) {
        try {
            HttpRequest rq = HttpRequest.newBuilder(URI.create(buildImUrl(room, cur, historyCount)))
                    .timeout(Duration.ofSeconds(10))
                    .header("User-Agent", ua)
                    .header("Referer", "https://www.tiktok.com/")
                    .header("Origin", "https://www.tiktok.com")
                    .header("Cookie", "ttwid=" + ttwid)
                    .header("Accept", "*/*")
                    .header("Accept-Language", LANG + "-" + REGION + "," + LANG + ";q=0.9")
                    .GET().build();
            HttpResponse<byte[]> r = HTTP.send(rq, HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() != 200) return null;
            return parseFetch(r.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- parsing & URL (statis agar bisa dites tanpa jaringan) ----------
    static boolean looksLikeHtml(byte[] body) {
        int n = Math.min(body.length, 64);
        String head = new String(body, 0, n, StandardCharsets.US_ASCII).trim().toLowerCase();
        return head.startsWith("<!doctype") || head.startsWith("<html") || head.startsWith("{");
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v;
        return "";
    }

    /** Membaca respons im/fetch; null bila kosong, HTML, atau bukan protobuf yang valid. */
    static Fetch parseFetch(byte[] body) {
        if (body == null || body.length == 0 || looksLikeHtml(body)) return null;
        List<Pb.Field> resp = Pb.parse(Pb.gunzipIfNeeded(body));
        if (resp.isEmpty()) return null;
        List<Pb.Field> msgs = new ArrayList<>();
        for (Pb.Field x : resp) if (x.num() == 1 && x.wt() == 2) msgs.add(x);
        long interval = Pb.num(resp, 3, 0);
        String push = firstNonBlank(Pb.str(resp, 14), Pb.str(resp, 13)).trim();
        if (!(push.startsWith("wss://") || push.startsWith("ws://"))) push = "";
        return new Fetch(msgs, Pb.str(resp, 2), interval > 0 ? Math.max(MIN_FETCH_MS, interval) : DEFAULT_FETCH_MS,
                push, Pb.str(resp, 5));
    }

    private static String query(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        }
        return sb.toString();
    }

    static String buildImUrl(String room, String cur, int historyCount) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("aid", "1988");
        p.put("app_language", LANG);
        p.put("app_name", "tiktok_web");
        p.put("browser_language", LANG + "-" + REGION);
        p.put("browser_name", "Mozilla");
        p.put("browser_online", "true");
        p.put("browser_platform", "Linux x86_64");
        p.put("browser_version", "5.0 (X11)");
        p.put("cookie_enabled", "true");
        p.put("cursor", cur == null ? "" : cur);
        p.put("device_platform", "web");
        p.put("focus_state", "true");
        p.put("from_page", "user");
        p.put("history_comment_count", Integer.toString(historyCount));
        p.put("is_fullscreen", "false");
        p.put("is_page_visible", "true");
        p.put("did_rule", "3");
        p.put("fetch_rule", "1");
        p.put("last_rtt", "0");
        p.put("live_id", "12");
        p.put("resp_content_type", "protobuf");
        p.put("room_id", room);
        p.put("screen_height", "1080");
        p.put("screen_width", "1920");
        p.put("tz_name", ZoneId.systemDefault().getId());
        p.put("version_code", "180800");
        p.put("webcast_language", LANG);
        p.put("identity", "audience");
        return WEBCAST + "im/fetch/?" + query(p);
    }

    static String buildWsUrl(String room, String cur, String ext, String push) {
        String lastRtt = String.format(java.util.Locale.ROOT, "%.3f", 100.0 + new Random().nextDouble() * 100.0);
        Map<String, String> p = new LinkedHashMap<>();
        p.put("version_code", "180800");
        p.put("device_platform", "web");
        p.put("cookie_enabled", "true");
        p.put("screen_width", "1920");
        p.put("screen_height", "1080");
        p.put("browser_language", LANG + "-" + REGION);
        p.put("browser_platform", "Linux x86_64");
        p.put("browser_name", "Mozilla");
        p.put("browser_version", "5.0 (X11)");
        p.put("browser_online", "true");
        p.put("tz_name", ZoneId.systemDefault().getId());
        p.put("app_name", "tiktok_web");
        p.put("sup_ws_ds_opt", "1");
        p.put("update_version_code", "2.0.0");
        p.put("compress", "gzip");
        p.put("webcast_language", LANG);
        p.put("ws_direct", "1");
        p.put("aid", "1988");
        p.put("live_id", "12");
        p.put("app_language", LANG);
        p.put("client_enter", "1");
        p.put("room_id", room);
        p.put("identity", "audience");
        p.put("history_comment_count", "6");
        p.put("last_rtt", lastRtt);
        p.put("heartbeat_duration", Long.toString(HEARTBEAT_MS));
        p.put("resp_content_type", "protobuf");
        p.put("did_rule", "3");
        if (cur != null && !cur.isBlank()) p.put("cursor", cur);
        if (ext != null && !ext.isBlank()) p.put("internal_ext", ext);
        String host = push != null && (push.startsWith("wss://") || push.startsWith("ws://")) ? push.trim() : WS_DEFAULT;
        String q = query(p);
        if (host.contains("?")) return host + (host.endsWith("&") || host.endsWith("?") ? "" : "&") + q;
        return host + "?" + q;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return String.valueOf(t.getMessage());
    }

    // ================= HTTP =================
    private HttpResponse<String> get(String url, String cookie) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("User-Agent", ua)
                .header("Referer", "https://www.tiktok.com/");
        if (cookie != null) b.header("Cookie", cookie);
        return HTTP.send(b.GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private String fetchTtwid() throws Exception {
        int lastStatus = -1;
        String lastNames = "";
        for (int i = 1; i <= 5; i++) {
            HttpRequest rq = HttpRequest.newBuilder(URI.create(WEB))
                    .timeout(Duration.ofSeconds(10))
                    .header("User-Agent", ua)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", LANG + "-" + REGION + "," + LANG + ";q=0.9")
                    .version(i % 2 == 0 ? HttpClient.Version.HTTP_1_1 : HttpClient.Version.HTTP_2)
                    .GET().build();
            HttpResponse<Void> r = HTTP.send(rq, HttpResponse.BodyHandlers.discarding());
            lastStatus = r.statusCode();
            StringBuilder names = new StringBuilder();
            for (String sc : r.headers().allValues("set-cookie")) {
                names.append(sc.split("=")[0]).append(' ');
                if (sc.startsWith("ttwid=")) {
                    String token = sc.substring(6).split(";")[0];
                    if (!token.isEmpty()) return token;
                }
            }
            lastNames = names.toString().trim();
            if (i < 5) Thread.sleep(1000);
        }
        TikTokBridge.debug("TTWID gagal: HTTP " + lastStatus + " set-cookie=[" + lastNames + "] UA=" + ua);
        throw new LiveException(Exit.ERROR, "Gagal mendapat cookie dari TikTok (HTTP " + lastStatus
                + "). Cek VPN/jaringan atau coba lagi nanti.");
    }

    private String fetchRoomId() throws Exception {
        String url = WEB + "api-live/user/room?aid=1988&app_name=tiktok_web&device_platform=web_pc&app_language="
                + LANG + "&browser_language=" + LANG + "-" + REGION + "&region=" + REGION
                + "&user_is_login=false&uniqueId=" + enc(username) + "&sourceType=54&staleTime=600000";
        HttpResponse<String> r = get(url, null);
        if (r.statusCode() == 403 || r.statusCode() == 429)
            throw new LiveException(Exit.ERROR, "TikTok membatasi permintaan (HTTP " + r.statusCode() + "), mencoba lagi...");
        JsonObject json = null;
        try {
            json = JsonParser.parseString(r.body()).getAsJsonObject();
        } catch (Exception ignored) { }
        if (json == null || !json.has("statusCode")) {
            String fromHtml = roomIdFromHtml();           // cadangan bila API tidak menjawab
            if (fromHtml != null) return fromHtml;
            throw new LiveException(Exit.ERROR, "Respons TikTok tidak dikenali (HTTP " + r.statusCode() + ").");
        }
        long sc = json.get("statusCode").getAsLong();
        if (sc == 19881007) throw new LiveException(Exit.NOT_LIVE, "Username @" + username + " tidak ditemukan.");
        if (sc != 0) throw new LiveException(Exit.ERROR, "TikTok mengembalikan kode " + sc);
        JsonObject data = json.getAsJsonObject("data");
        JsonObject user = data == null ? null : data.getAsJsonObject("user");
        String room = user != null && user.has("roomId") ? user.get("roomId").getAsString() : "";
        if (room.isEmpty() || room.equals("0")) throw new LiveException(Exit.NOT_LIVE, "@" + username + " sedang tidak live (menunggu...)");
        long status = -1;
        JsonObject lr = data.has("liveRoom") && data.get("liveRoom").isJsonObject() ? data.getAsJsonObject("liveRoom") : null;
        if (lr != null && lr.has("status")) status = lr.get("status").getAsLong();
        else if (user.has("status")) status = user.get("status").getAsLong();
        if (status != 2) throw new LiveException(Exit.NOT_LIVE, "@" + username + " sedang tidak live (menunggu...)");
        return room;
    }

    private static final Pattern ROOM_ID = Pattern.compile("\"roomId\"\\s*:\\s*\"(\\d{6,})\"");

    private String roomIdFromHtml() {
        try {
            HttpResponse<String> r = get(WEB + "@" + enc(username) + "/live", null);
            Matcher m = ROOM_ID.matcher(r.body() == null ? "" : r.body());
            return m.find() ? m.group(1) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Best-effort: isi views/likes awal dari room info. */
    private void fetchInitialStats(String room) {
        try {
            String url = WEBCAST + "room/info/?aid=1988&app_name=tiktok_web&device_platform=web_pc&app_language=" + LANG
                    + "&browser_language=" + LANG + "-" + REGION + "&browser_name=Mozilla&browser_online=true"
                    + "&cookie_enabled=true&focus_state=true&from_page=user&screen_height=1080&screen_width=1920"
                    + "&webcast_language=" + LANG + "&room_id=" + room;
            HttpResponse<String> r = get(url, null);
            JsonObject data = JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonObject("data");
            if (data == null) return;
            if (data.has("user_count")) TikTokBridge.viewers = data.get("user_count").getAsLong();
            if (data.has("stats") && data.getAsJsonObject("stats").has("like_count"))
                TikTokBridge.likes = data.getAsJsonObject("stats").get("like_count").getAsLong();
        } catch (Exception ignored) {}
    }

    // ================= frames =================
    private static byte[] frame(long logId, String type, byte[] payload) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (logId != 0) Pb.putVarint(o, 2, logId);
        Pb.putString(o, 6, "pb");
        Pb.putString(o, 7, type);
        Pb.putBytes(o, 8, payload);
        return o.toByteArray();
    }

    static byte[] heartbeatFrame(String room) {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        Pb.putVarint(p, 1, Long.parseLong(room));
        return frame(0, "hb", p.toByteArray());
    }

    static byte[] enterRoomFrame(String room) {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        Pb.putVarint(p, 1, Long.parseLong(room));   // room_id
        Pb.putVarint(p, 4, 12);                      // live_id
        Pb.putString(p, 5, "audience");              // identity
        Pb.putString(p, 9, "0");                     // filter_welcome_msg
        return frame(0, "im_enter_room", p.toByteArray());
    }

    static byte[] ackFrame(long logId, byte[] ext) {
        return frame(logId, "ack", ext);
    }

    private void send(byte[] data) {
        try {
            sender.submit(() -> {
                WebSocket w = ws;
                if (w == null) return;
                try {
                    w.sendBinary(ByteBuffer.wrap(data), true).orTimeout(5, TimeUnit.SECONDS).join();
                } catch (Throwable ignored) {}
            });
        } catch (Exception ignored) { }
    }

    private void handleMessageField(Pb.Field m, boolean quiet) {
        if (m.num() != 1 || m.wt() != 2) return;
        List<Pb.Field> mf = Pb.parse(m.b());
        String method = Pb.str(mf, 1);
        byte[] body = Pb.bytes(mf, 2);
        if (method.isEmpty() || body == null) return;
        try {
            TikTokBridge.onMessage(method, body, Pb.num(mf, 3, 0), quiet);
        } catch (Throwable t) {
            TikTokBridge.debug("ERROR " + method + ": " + t);
        }
    }

    private void process(byte[] data) {
        List<Pb.Field> f = Pb.parse(data);
        if (!Pb.str(f, 7).equals("msg")) return;
        long logId = Pb.num(f, 2, 0);
        byte[] payload = Pb.gunzipIfNeeded(Pb.bytes(f, 8));
        List<Pb.Field> resp = Pb.parse(payload);
        byte[] ext = Pb.bytes(resp, 5);
        if (Pb.num(resp, 9, 0) != 0 && ext != null && ext.length > 0) send(ackFrame(logId, ext));
        String cur = Pb.str(resp, 2);
        if (!cur.isBlank()) cursor = cur;
        if (ext != null && ext.length > 0) internalExt = new String(ext, StandardCharsets.UTF_8);
        for (Pb.Field m : resp) handleMessageField(m, false);
    }

    // ================= WebSocket listener =================
    private final class Listener implements WebSocket.Listener {
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        private final String room;

        Listener(String room) { this.room = room; }

        @Override public void onOpen(WebSocket webSocket) {
            ws = webSocket;
            lastData = System.currentTimeMillis();
            TikTokBridge.connected = true;
            TikTokBridge.connecting = false;
            TikTokBridge.error = "";
            send(heartbeatFrame(room));
            send(enterRoomFrame(room));
            webSocket.request(1);
        }

        @Override public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
            byte[] chunk = new byte[data.remaining()];
            data.get(chunk);
            buf.write(chunk, 0, chunk.length);
            if (buf.size() > 8 * 1024 * 1024) {
                buf.reset();
            } else if (last) {
                byte[] all = buf.toByteArray();
                buf.reset();
                lastData = System.currentTimeMillis();
                try {
                    process(all);
                } catch (Throwable t) {
                    TikTokBridge.debug("ERROR process: " + t);
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            webSocket.request(1);
            return null;
        }

        @Override public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            CompletableFuture<Exit> d = done;
            if (d != null) d.complete(Exit.CLOSED);
            return null;
        }

        @Override public void onError(WebSocket webSocket, Throwable error) {
            TikTokBridge.debug("WS error: " + error);
            CompletableFuture<Exit> d = done;
            if (d != null) d.complete(Exit.ERROR);
        }
    }
}
