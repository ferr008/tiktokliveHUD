package com.tiktokhud;

import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Menampung state & event TikTok Live untuk overlay. Koneksi sebenarnya ada di TikTokLiveClient. */
public final class TikTokBridge {
    public record Entry(String type, String user, String text, int count, long at) {}

    public static volatile boolean connected = false;
    public static volatile boolean connecting = false;
    /** true bila pengambilan HTTP cadangan (im/fetch) sedang berhasil. */
    public static volatile boolean polling = false;
    public static volatile long viewers = -1;
    public static volatile long likes = -1;
    public static volatile String error = "";
    /** Penghitung diagnosa (sejak terhubung). */
    public static volatile long msgTotal = 0, chatReceived = 0, chatDropped = 0, dupDropped = 0, fetchOk = 0, fetchFail = 0;

    private static final List<Entry> comments = new ArrayList<>();
    private static final List<Entry> alerts = new ArrayList<>();
    private static final List<Entry> popups = new ArrayList<>();
    private static final List<Entry> history = new ArrayList<>();
    private static TikTokLiveClient client;

    // ================= lifecycle =================
    /** Koneksi hanya dimulai manual (tombol Hubungkan); tidak ada auto-connect. */
    public static void start() { }

    public static synchronized void connect() {
        String user = TikTokHudMod.cfg.tiktok.username.trim().replace("@", "");
        if (user.isEmpty()) { error = "Isi username TikTok dulu."; return; }
        disconnect();
        try { Files.deleteIfExists(debugPath()); } catch (Exception ignored) {}
        debugCounts.clear();
        synchronized (TikTokBridge.class) { debugLines = 0; debugCat.clear(); }
        socialSeen = 0;
        synchronized (lastSeen) { lastSeen.clear(); }
        synchronized (seenIds) { seenIds.clear(); }
        msgTotal = 0; chatReceived = 0; chatDropped = 0; dupDropped = 0; fetchOk = 0; fetchFail = 0;
        viewers = -1;
        likes = -1;
        error = "";
        connecting = true;
        client = new TikTokLiveClient(user);
        client.start();
    }

    public static synchronized void disconnect() {
        if (client != null) {
            client.stop();
            client = null;
        }
        connected = false;
        connecting = false;
        polling = false;
    }

    // ================= decode event dari TikTok =================
    private static final Map<String, Integer> debugCounts = new HashMap<>();
    private static final Set<String> seenIds = new LinkedHashSet<>();

    /** true bila pesan ini baru; false bila sudah pernah diproses (datang dari WebSocket dan im/fetch). */
    private static boolean markSeen(String key) {
        synchronized (seenIds) {
            if (!seenIds.add(key)) return false;
            if (seenIds.size() > 5000) {
                Iterator<String> it = seenIds.iterator();
                it.next();
                it.remove();
            }
            return true;
        }
    }

    static void onMessage(String method, byte[] payload) { onMessage(method, payload, 0, false); }

    /**
     * @param wrapperId msgId dari pembungkus pesan (dipakai bila pesan tidak punya msgId sendiri)
     * @param quiet     pesan dari bootstrap awal: hanya chat, tanpa suara
     */
    static void onMessage(String method, byte[] payload, long wrapperId, boolean quiet) {
        List<Pb.Field> f = Pb.parse(payload);
        msgTotal++;
        long id = Pb.num(Pb.sub(f, 1), 2, 0);          // common.msgId
        if (id == 0) id = wrapperId;
        if (id != 0 && !markSeen(method + ":" + id)) { dupDropped++; return; }

        int seen = debugCounts.merge(method, 1, Integer::sum);
        if (seen <= 2) debug(method + " " + Pb.summary(f, 3));
        if (quiet && !method.equals("WebcastChatMessage") && !method.equals("WebcastEmoteChatMessage")) return;

        switch (method) {
            case "WebcastChatMessage" -> {
                String text = chatText(f);
                List<Emote> em = emotesOf(f, 1, 2, 3);
                String body = em.isEmpty() ? text : mergeEmotes(text, em);
                chatReceived++;
                if (!body.isEmpty()) event("comment", userOf(f, 2), body, 1, !quiet);
                else { chatDropped++; debug("CHATKOSONG " + Pb.summary(f, 2)); }
            }
            case "WebcastEmoteChatMessage" -> {
                List<Emote> em = emotesOf(f, 1, 2);
                chatReceived++;
                event("comment", userOf(f, 2), em.isEmpty() ? "[stiker]" : mergeEmotes("", em), 1, !quiet);
            }
            case "WebcastGiftMessage" -> {
                List<Pb.Field> gd = Pb.sub(f, 15);
                String name = Pb.str(gd, 16);
                if (name.isEmpty()) name = "Gift #" + Pb.num(f, 2, 0);
                long type = Pb.num(gd, 11, 0);
                long repeatEnd = Pb.num(f, 9, 0);
                int count = (int) Math.max(1, Pb.num(f, 5, 1));
                if (type == 1 && repeatEnd == 0) return;   // streak masih berjalan: tunggu selesai
                event("gift", userOf(f, 7), name, count, true);
            }
            case "WebcastMemberMessage" -> {
                String user = userOf(f, 2);
                if (Pb.num(f, 10, 1) != 3 && fresh("join", user)) event("join", user, "", 1, true);
            }
            case "WebcastLikeMessage" -> {
                long total = Pb.num(f, 3, -1);
                if (total >= 0) likes = Math.max(likes, total);
                TikTokHudMod.playEvent("like");
            }
            case "WebcastSocialMessage" -> {
                String dt = Pb.str(Pb.sub(Pb.sub(f, 1), 8), 1).toLowerCase();
                String user = userOf(f, 2);
                long shareType = Pb.num(f, 3, 0), action = Pb.num(f, 4, 0);
                String kind = classifySocial(dt, shareType);
                if (socialSeen++ < 40) debug("SOCIAL displayType=" + dt + " shareType=" + shareType + " action=" + action
                        + " user=" + user + " -> " + kind);
                if ("follow".equals(kind)) { if (fresh("follow", user)) event("follow", user, "", 1, true); }
                else if ("share".equals(kind)) shareEvent(user);
                else if ("repost".equals(kind)) repostEvent(user);
            }
            case "WebcastRoomUserSeqMessage" -> {
                long v = Pb.num(f, 3, -1);
                if (v >= 0) viewers = v;
            }
            case "WebcastControlMessage" -> {
                if (Pb.num(f, 2, 0) == 3) {
                    error = "Live telah berakhir.";
                    TikTokLiveClient c = client;
                    if (c != null) c.liveEnded();
                }
            }
            default -> { }
        }
    }

    // ================= teks komentar =================
    /** Field yang mungkin memuat teks komentar (3 = konten biasa; lainnya untuk format pesan lain). */
    private static final int[] TEXT_FIELDS = {3, 4, 22, 29, 30, 31};

    /** Ambil teks komentar dari beberapa field; bentuk bersarang dicari di field 1..3 di dalamnya. */
    static String chatText(List<Pb.Field> f) {
        for (int fld : TEXT_FIELDS) {
            byte[] b = Pb.bytes(f, fld);
            if (b == null) continue;
            if (fld >= 22) {                                   // field "baru": coba bentuk bersarang dulu
                List<Pb.Field> nested = Pb.parse(b);
                for (int k = 1; k <= 3; k++) {
                    String s = readable(Pb.bytes(nested, k));
                    if (!s.isEmpty()) return s;
                }
            }
            String direct = readable(b);
            if (!direct.isEmpty()) return direct;
        }
        return "";
    }

    /** Teks yang sah (bukan biner yang salah dibaca): tanpa karakter kontrol, dan <=20% karakter pengganti. */
    static String readable(byte[] b) {
        if (b == null || b.length == 0 || b.length > 2000) return "";
        String s = new String(b, StandardCharsets.UTF_8);
        int bad = 0, n = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            n++;
            if (cp < 0x20 && cp != '\n' && cp != '\t') return "";      // karakter kontrol: pasti bukan komentar
            if (cp == 0xFFFD) bad++;
        }
        if (n == 0 || bad * 5 > n) return "";
        return s.isBlank() ? "" : s.strip();
    }

    private static String userOf(List<Pb.Field> msg, int userField) {
        List<Pb.Field> u = Pb.sub(msg, userField);
        String n = Pb.str(u, 3);                 // nickname
        if (n.isBlank()) n = Pb.str(u, 38);      // uniqueId
        if (n.isBlank()) {
            long id = Pb.num(u, 1, 0);           // ID angka
            n = id != 0 ? Long.toString(id) : "?";
        }
        return n;
    }

    // ================= emote / stiker (termasuk emote fan club) =================
    private record Emote(long index, String id, String url) {}

    /** Pilih URL terbaik dari Image.urlList (field 1, berulang): hindari .webp bila ada alternatif. */
    private static String bestUrl(List<Pb.Field> image) {
        String first = "";
        for (Pb.Field x : image) {
            if (x.num() != 1 || x.wt() != 2) continue;
            String u = new String(x.b(), StandardCharsets.UTF_8);
            if (!u.startsWith("http")) continue;
            if (first.isEmpty()) first = u;
            if (!u.toLowerCase().contains("webp")) return u;
        }
        return first;
    }

    /** Emote{emoteId=1, image=2}. Mengembalikan null bila bukan emote. */
    private static Emote parseEmote(List<Pb.Field> e, long index) {
        String id = Pb.str(e, 1);
        if (id.isEmpty() || !Pb.looksLikeText(id.getBytes(StandardCharsets.UTF_8))) return null;
        String url = bestUrl(Pb.sub(e, 2));
        return url.isEmpty() ? null : new Emote(index, id, url);
    }

    /**
     * Cari emote di semua field berpanjang-tertentu selain field yang dilewati. Tidak bergantung pada
     * nomor field daftar emote: bentuk EmoteWithIndex{index=1, emote=2} maupun Emote langsung dikenali.
     */
    private static List<Emote> emotesOf(List<Pb.Field> msg, int... skip) {
        List<Emote> out = new ArrayList<>();
        for (Pb.Field x : msg) {
            if (x.wt() != 2) continue;
            boolean skipIt = false;
            for (int k : skip) if (k == x.num()) skipIt = true;
            if (skipIt) continue;
            List<Pb.Field> a = Pb.parse(x.b());
            Emote em = parseEmote(a, 0);
            if (em == null) em = parseEmote(Pb.sub(a, 2), Pb.num(a, 1, 0));
            if (em != null) out.add(em);
        }
        out.sort(java.util.Comparator.comparingLong(Emote::index));
        if (!out.isEmpty()) debug("emote ditemukan: " + out);
        return out;
    }

    private static final java.util.regex.Pattern CODE = java.util.regex.Pattern.compile("\\[[^\\[\\]]{1,40}\\]");

    /** Ganti kode seperti "[laughcry]" dengan gambar emote; jika jumlahnya tidak cocok, tempel gambar di akhir. */
    private static String mergeEmotes(String text, List<Emote> em) {
        java.util.regex.Matcher m = CODE.matcher(text);
        List<int[]> spans = new ArrayList<>();
        while (m.find()) spans.add(new int[]{m.start(), m.end()});
        StringBuilder sb = new StringBuilder();
        if (!spans.isEmpty() && spans.size() == em.size()) {
            int pos = 0;
            for (int i = 0; i < spans.size(); i++) {
                sb.append(text, pos, spans.get(i)[0]).append(EmojiText.stickerMarker(em.get(i).url()));
                pos = spans.get(i)[1];
            }
            sb.append(text.substring(pos));
            return sb.toString();
        }
        sb.append(text);
        if (!text.isEmpty()) sb.append(' ');
        for (Emote e : em) sb.append(EmojiText.stickerMarker(e.url()));
        return sb.toString();
    }

    // ================= social: follow / share / repost =================
    private static String classifySocial(String dt, long shareType) {
        Config.TikTok t = TikTokHudMod.cfg.tiktok;
        for (String k : t.repostKeys.split(",")) {
            k = k.trim().toLowerCase();
            if (!k.isEmpty() && dt.contains(k)) return "repost";
        }
        if (dt.contains("follow")) return "follow";
        if (dt.contains("share")) return "share";
        if (shareType > 0) return "share";
        if (t.unknownSocialAsRepost && !dt.isEmpty()) return "repost";
        return null;                                   // tidak dikenal: abaikan
    }

    private static final java.util.concurrent.ScheduledExecutorService DELAY =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread th = new Thread(r, "tiktokhud-delay");
                th.setDaemon(true);
                return th;
            });
    private static final Map<String, java.util.concurrent.ScheduledFuture<?>> pendingShare = new HashMap<>();

    /** Share ditahan sebentar: bila repost dari orang yang sama menyusul, yang tampil hanya repost. */
    private static void shareEvent(String user) {
        if (recentlySeen("repost", user, 3000)) return;
        if (!fresh("share", user)) return;
        synchronized (pendingShare) {
            var old = pendingShare.remove(user);
            if (old != null) old.cancel(false);
            pendingShare.put(user, DELAY.schedule(() -> {
                synchronized (pendingShare) { pendingShare.remove(user); }
                event("share", user, "", 1, true);
            }, 600, java.util.concurrent.TimeUnit.MILLISECONDS));
        }
    }

    private static void repostEvent(String user) {
        synchronized (pendingShare) {
            var pending = pendingShare.remove(user);
            if (pending != null) pending.cancel(false);
        }
        if (fresh("repost", user)) event("repost", user, "", 1, true);
    }

    private static boolean recentlySeen(String type, String user, long ms) {
        synchronized (lastSeen) {
            Long last = lastSeen.get(type + "|" + user);
            return last != null && System.currentTimeMillis() - last < ms;
        }
    }

    private static int socialSeen = 0;
    private static final Map<String, Long> lastSeen = new HashMap<>();

    /** Buang event ganda (jenis + pengguna sama) dalam 4 detik; TikTok kadang mengirim pesan yang sama berulang. */
    private static boolean fresh(String type, String user) {
        long now = System.currentTimeMillis();
        String key = type + "|" + user;
        synchronized (lastSeen) {
            Long last = lastSeen.get(key);
            if (last != null && now - last < 4000) return false;
            lastSeen.put(key, now);
            if (lastSeen.size() > 500) lastSeen.clear();
        }
        return true;
    }

    // ================= entries =================
    /** Catat satu event: komentar -> card komentar; lainnya -> card alert (+ popup bila diaktifkan). */
    private static void event(String type, String user, String text, int count, boolean sound) {
        Entry e = new Entry(type, user, text, count, System.currentTimeMillis());
        push(history, e, 2000);
        if (type.equals("comment")) {
            push(comments, e);
        } else {
            push(alerts, e);
            if (popupWanted(type)) push(popups, e);
        }
        if (sound) TikTokHudMod.playEvent(type);
    }

    private static boolean popupWanted(String type) {
        Config.Popup p = TikTokHudMod.cfg.tiktok.popup;
        if (!p.enabled) return false;
        return switch (type) {
            case "join" -> p.join;
            case "follow" -> p.follow;
            case "gift" -> p.gift;
            case "share" -> p.share;
            case "repost" -> p.repost;
            default -> false;
        };
    }

    /** Isi data contoh supaya overlay bisa dites tanpa sedang live. */
    public static void demo() {
        if (!connected) { viewers = 1234; likes = 56789; }
        event("comment", "budi_gaming", "Halo kak, semangat live-nya! Ini komentar yang sengaja dibuat panjang untuk menguji pembungkus teks supaya tidak terpotong.", 1, false);
        event("comment", "siti.aa", "Minecraft-nya keren banget", 1, false);
        event("join", "rina_x", "", 1, false);
        event("follow", "dewi", "", 1, false);
        event("gift", "andi_99", "Rose", 5, false);
        event("share", "joko", "", 1, false);
        event("repost", "maya", "", 1, false);
        TikTokHudMod.playEvent("gift");
    }

    public static List<Entry> activePopups(long durationMs, int max) { return recent(popups, max, durationMs); }
    public static List<Entry> recentComments(int max, long maxAgeMs) { return recent(comments, max, maxAgeMs); }
    public static List<Entry> recentAlerts(int max, long maxAgeMs) { return recent(alerts, max, maxAgeMs); }

    private static List<Entry> recent(List<Entry> src, int max, long maxAgeMs) {
        long now = System.currentTimeMillis();
        List<Entry> out = new ArrayList<>();
        synchronized (src) {
            for (int i = src.size() - 1; i >= 0 && out.size() < max; i--) {
                Entry e = src.get(i);
                if (now - e.at() <= maxAgeMs) out.add(0, e);
            }
        }
        return out;
    }

    private static void push(List<Entry> list, Entry e) { push(list, e, 50); }

    private static void push(List<Entry> list, Entry e, int cap) {
        synchronized (list) {
            list.add(e);
            while (list.size() > cap) list.remove(0);
        }
    }

    // ================= riwayat & hapus =================
    /** Salinan riwayat (urut dari lama ke baru). */
    public static List<Entry> history(boolean withComments, boolean withAlerts) {
        List<Entry> out = new ArrayList<>();
        synchronized (history) {
            for (Entry e : history) {
                boolean isComment = e.type().equals("comment");
                if ((isComment && withComments) || (!isComment && withAlerts)) out.add(e);
            }
        }
        return out;
    }

    /** Hanya N entri terakhir (dipindai dari belakang): tidak menyalin seluruh riwayat tiap frame. */
    public static List<Entry> historyTail(boolean withAlerts, long minAt, int max) {
        List<Entry> out = new ArrayList<>();
        synchronized (history) {
            for (int i = history.size() - 1; i >= 0 && out.size() < max; i--) {
                Entry e = history.get(i);
                if (e.at() < minAt) break;
                if (e.type().equals("comment") || withAlerts) out.add(0, e);
            }
        }
        return out;
    }

    public static int historySize() { synchronized (history) { return history.size(); } }

    public static void clearComments() { synchronized (comments) { comments.clear(); } }
    public static void clearAlerts() { synchronized (alerts) { alerts.clear(); } synchronized (popups) { popups.clear(); } }
    public static void clearHistory() { synchronized (history) { history.clear(); } }

    /** Hapus semua data tampilan (komentar, alert, popup, riwayat). Statistik live tetap bila sedang terhubung. */
    public static void clearAll() {
        clearComments();
        clearAlerts();
        clearHistory();
        if (!connected) { viewers = -1; likes = -1; }
    }

    // ================= debug =================
    private static Path debugPath() {
        return FabricLoader.getInstance().getConfigDir().resolve("tiktokhud-debug.log");
    }

    private static int debugLines = 0;
    private static final int DEBUG_MAX_LINES = 300;   // batas agar berkas tidak membengkak saat live panjang
    private static final Map<String, Integer> debugCat = new HashMap<>();

    /** Catatan diagnosa ke config/tiktokhud-debug.log (struktur pesan; bisa memuat nama penonton). */
    static void debug(String line) {
        // batas per kategori (SOCIAL, emote, ERROR, nama pesan, ...) dan batas total
        String cat = line.length() > 24 ? line.substring(0, 24) : line;
        cat = cat.split("[ :=]")[0];
        synchronized (TikTokBridge.class) {
            if (debugLines >= DEBUG_MAX_LINES) return;
            if (debugCat.merge(cat, 1, Integer::sum) > 40) return;
            debugLines++;
        }
        try {
            Files.writeString(debugPath(), line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {}
    }
}
