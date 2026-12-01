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
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Klien TikTok Live langsung (tanpa signing server, tanpa API key, tanpa library).
 * Alur: username -> room id (JSON API) -> cookie ttwid anonim -> WSS langsung -> heartbeat + enter room -> frame protobuf.
 * Alur dan parameter mengikuti implementasi terbuka PirateTok (lisensi 0BSD).
 */
final class TikTokLiveClient {
    private enum Exit { CLOSED, ERROR, DEVICE_BLOCKED, NOT_LIVE }

    private static final class LiveException extends Exception {
        final Exit exit;
        LiveException(Exit exit, String msg) { super(msg); this.exit = exit; }
    }

    private static final String WEB = "https://www.tiktok.com/";
    private static final String WEBCAST = "https://webcast.tiktok.com/webcast/";
    private static final String WS_HOST = "webcast-ws.tiktok.com";
    private static final String[] USER_AGENTS = {
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36",
            "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    };
    private static final String LANG = "en", REGION = "US";
    private static final long HEARTBEAT_MS = 10_000, STALE_MS = 60_000;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final String username;
    private volatile boolean stopped = false;
    private volatile WebSocket ws;
    private volatile long lastData;
    private volatile CompletableFuture<Exit> done;
    private String ttwid, ua;
    private Thread thread;
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tiktokhud-send");
        t.setDaemon(true);
        return t;
    });
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "tiktokhud-timer");
        t.setDaemon(true);
        return t;
    });

    TikTokLiveClient(String username) {
        this.username = username.trim().replace("@", "");
    }

    void start() {
        timers.scheduleWithFixedDelay(this::tick, HEARTBEAT_MS, HEARTBEAT_MS, TimeUnit.MILLISECONDS);
        thread = new Thread(this::loop, "tiktokhud-live");
        thread.setDaemon(true);
        thread.start();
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
    }

    // ================= loop & reconnect =================
    private void loop() {
        int attempt = 0;
        while (!stopped) {
            long started = System.currentTimeMillis();
            Exit exit;
            try {
                exit = runOnce();
            } catch (LiveException e) {
                exit = e.exit;
                TikTokBridge.error = e.getMessage();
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
            if (lived >= 30_000) attempt = 0;
            long delay;
            if (exit == Exit.NOT_LIVE) delay = 15_000;
            else if (exit == Exit.DEVICE_BLOCKED) delay = 2_000;
            else delay = Math.min(30_000L, 1000L << Math.min(attempt, 5));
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
        String roomId = fetchRoomId();
        fetchInitialStats(roomId);

        done = new CompletableFuture<>();
        lastData = System.currentTimeMillis();
        String url = buildWsUrl(roomId);
        WebSocket w;
        try {
            w = HTTP.newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(15))
                    .header("User-Agent", ua)
                    .header("Cookie", "ttwid=" + ttwid)
                    .header("Origin", "https://www.tiktok.com")
                    .header("Referer", "https://www.tiktok.com/")
                    .header("Accept-Language", LANG + "-" + REGION + "," + LANG + ";q=0.9")
                    .header("Cache-Control", "no-cache")
                    .buildAsync(URI.create(url), new Listener(roomId))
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

    private void tick() {
        try {
            if (!TikTokBridge.connected || ws == null) return;
            if (System.currentTimeMillis() - lastData > STALE_MS) {
                TikTokBridge.error = "Tidak ada data 60 detik, menyambung ulang...";
                WebSocket w = ws;
                if (w != null) w.abort();
                CompletableFuture<Exit> d = done;
                if (d != null) d.complete(Exit.ERROR);
                return;
            }
            send(heartbeatFrame(currentRoom));
        } catch (Throwable ignored) {}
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
        for (int i = 1; i <= 8; i++) {
            HttpRequest rq = HttpRequest.newBuilder(URI.create(WEB))
                    .timeout(Duration.ofSeconds(10)).header("User-Agent", ua).GET().build();
            HttpResponse<String> r = HTTP.send(rq, HttpResponse.BodyHandlers.ofString());
            for (String sc : r.headers().allValues("set-cookie")) {
                if (sc.startsWith("ttwid=")) {
                    String token = sc.substring(6).split(";")[0];
                    if (!token.isEmpty()) return token;
                }
            }
            if (i < 8) Thread.sleep(750);
        }
        throw new LiveException(Exit.ERROR, "Gagal mendapat cookie dari TikTok (coba lagi nanti).");
    }

    private String fetchRoomId() throws Exception {
        String url = WEB + "api-live/user/room?aid=1988&app_name=tiktok_web&device_platform=web_pc&app_language="
                + LANG + "&browser_language=" + LANG + "-" + REGION + "&region=" + REGION
                + "&user_is_login=false&uniqueId=" + URLEncoder.encode(username, StandardCharsets.UTF_8)
                + "&sourceType=54&staleTime=600000";
        HttpResponse<String> r = get(url, null);
        if (r.statusCode() == 403 || r.statusCode() == 429)
            throw new LiveException(Exit.ERROR, "TikTok membatasi permintaan (HTTP " + r.statusCode() + "), mencoba lagi...");
        String body = r.body();
        if (body == null || body.isBlank()) throw new LiveException(Exit.ERROR, "Respons kosong dari TikTok (HTTP " + r.statusCode() + ")");
        JsonObject json;
        try {
            json = JsonParser.parseString(body).getAsJsonObject();
        } catch (Exception e) {
            throw new LiveException(Exit.ERROR, "Respons TikTok bukan JSON (HTTP " + r.statusCode() + ")");
        }
        JsonElement code = json.get("statusCode");
        if (code == null) throw new LiveException(Exit.ERROR, "Respons TikTok tidak dikenali.");
        long sc = code.getAsLong();
        if (sc == 19881007) throw new LiveException(Exit.NOT_LIVE, "Username @" + username + " tidak ditemukan.");
        if (sc != 0) throw new LiveException(Exit.ERROR, "TikTok mengembalikan kode " + sc);
        JsonObject data = json.getAsJsonObject("data");
        JsonObject user = data == null ? null : data.getAsJsonObject("user");
        String roomId = user != null && user.has("roomId") ? user.get("roomId").getAsString() : "";
        if (roomId.isEmpty() || roomId.equals("0")) throw new LiveException(Exit.NOT_LIVE, "@" + username + " sedang tidak live (menunggu...)");
        long status = -1;
        JsonObject lr = data.has("liveRoom") && data.get("liveRoom").isJsonObject() ? data.getAsJsonObject("liveRoom") : null;
        if (lr != null && lr.has("status")) status = lr.get("status").getAsLong();
        else if (user.has("status")) status = user.get("status").getAsLong();
        if (status != 2) throw new LiveException(Exit.NOT_LIVE, "@" + username + " sedang tidak live (menunggu...)");
        return roomId;
    }

    /** Best-effort: isi views/likes awal dari room info. */
    private void fetchInitialStats(String roomId) {
        try {
            String url = WEBCAST + "room/info/?aid=1988&app_name=tiktok_web&device_platform=web_pc&app_language=" + LANG
                    + "&browser_language=" + LANG + "-" + REGION + "&browser_name=Mozilla&browser_online=true"
                    + "&cookie_enabled=true&focus_state=true&from_page=user&screen_height=1080&screen_width=1920"
                    + "&webcast_language=" + LANG + "&room_id=" + roomId;
            HttpResponse<String> r = get(url, null);
            JsonObject data = JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonObject("data");
            if (data == null) return;
            if (data.has("user_count")) TikTokBridge.viewers = data.get("user_count").getAsLong();
            if (data.has("stats") && data.getAsJsonObject("stats").has("like_count"))
                TikTokBridge.likes = data.getAsJsonObject("stats").get("like_count").getAsLong();
        } catch (Exception ignored) {}
    }

    private String buildWsUrl(String roomId) {
        String tz = ZoneId.systemDefault().getId();
        String lastRtt = String.format(java.util.Locale.ROOT, "%.3f", 100.0 + new Random().nextDouble() * 100.0);
        String[][] p = {
                {"version_code", "180800"}, {"device_platform", "web"}, {"cookie_enabled", "true"},
                {"screen_width", "1920"}, {"screen_height", "1080"}, {"browser_language", LANG + "-" + REGION},
                {"browser_platform", "Linux x86_64"}, {"browser_name", "Mozilla"}, {"browser_version", "5.0 (X11)"},
                {"browser_online", "true"}, {"tz_name", tz}, {"app_name", "tiktok_web"}, {"sup_ws_ds_opt", "1"},
                {"update_version_code", "2.0.0"}, {"compress", "gzip"}, {"webcast_language", LANG}, {"ws_direct", "1"},
                {"aid", "1988"}, {"live_id", "12"}, {"app_language", LANG}, {"client_enter", "1"},
                {"room_id", roomId}, {"identity", "audience"}, {"history_comment_count", "6"},
                {"last_rtt", lastRtt}, {"heartbeat_duration", Long.toString(HEARTBEAT_MS)},
                {"resp_content_type", "protobuf"}, {"did_rule", "3"}
        };
        StringBuilder q = new StringBuilder();
        for (String[] kv : p) {
            if (q.length() > 0) q.append('&');
            q.append(enc(kv[0])).append('=').append(enc(kv[1]));
        }
        return "wss://" + WS_HOST + "/webcast/im/ws_proxy/ws_reuse_supplement/?" + q;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return String.valueOf(t.getMessage());
    }

    // ================= frames =================
    private volatile String currentRoom = "0";

    private static byte[] frame(long logId, String type, byte[] payload) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (logId != 0) Pb.putVarint(o, 2, logId);
        Pb.putString(o, 6, "pb");
        Pb.putString(o, 7, type);
        Pb.putBytes(o, 8, payload);
        return o.toByteArray();
    }

    static byte[] heartbeatFrame(String roomId) {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        Pb.putVarint(p, 1, Long.parseLong(roomId));
        return frame(0, "hb", p.toByteArray());
    }

    static byte[] enterRoomFrame(String roomId) {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        Pb.putVarint(p, 1, Long.parseLong(roomId));   // room_id
        Pb.putVarint(p, 4, 12);                        // live_id
        Pb.putString(p, 5, "audience");                // identity
        Pb.putString(p, 9, "0");                       // filter_welcome_msg
        return frame(0, "im_enter_room", p.toByteArray());
    }

    static byte[] ackFrame(long logId, byte[] internalExt) {
        return frame(logId, "ack", internalExt);
    }

    private void send(byte[] data) {
        sender.submit(() -> {
            WebSocket w = ws;
            if (w == null) return;
            try {
                w.sendBinary(ByteBuffer.wrap(data), true).orTimeout(5, TimeUnit.SECONDS).join();
            } catch (Throwable ignored) {}
        });
    }

    private void process(byte[] data) {
        List<Pb.Field> f = Pb.parse(data);
        String type = Pb.str(f, 7);
        if (!type.equals("msg")) return;
        long logId = Pb.num(f, 2, 0);
        byte[] payload = Pb.gunzipIfNeeded(Pb.bytes(f, 8));
        List<Pb.Field> resp = Pb.parse(payload);
        byte[] ext = Pb.bytes(resp, 5);
        if (Pb.num(resp, 9, 0) != 0 && ext != null && ext.length > 0) send(ackFrame(logId, ext));
        for (Pb.Field m : resp) {
            if (m.num() != 1 || m.wt() != 2) continue;
            List<Pb.Field> mf = Pb.parse(m.b());
            String method = Pb.str(mf, 1);
            byte[] body = Pb.bytes(mf, 2);
            if (!method.isEmpty() && body != null) {
                try {
                    TikTokBridge.onMessage(method, body);
                } catch (Throwable t) {
                    TikTokBridge.debug("ERROR " + method + ": " + t);
                }
            }
        }
    }

    // ================= WebSocket listener =================
    private final class Listener implements WebSocket.Listener {
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        private final String roomId;

        Listener(String roomId) {
            this.roomId = roomId;
            currentRoom = roomId;
        }

        @Override public void onOpen(WebSocket webSocket) {
            ws = webSocket;
            lastData = System.currentTimeMillis();
            TikTokBridge.connected = true;
            TikTokBridge.connecting = false;
            TikTokBridge.error = "";
            send(heartbeatFrame(roomId));
            send(enterRoomFrame(roomId));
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
