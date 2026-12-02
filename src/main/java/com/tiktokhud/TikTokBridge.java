package com.tiktokhud;

import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Menampung state & event TikTok Live untuk overlay. Koneksi sebenarnya ada di TikTokLiveClient. */
public final class TikTokBridge {
    public record Entry(String type, String user, String text, int count, long at) {}

    public static volatile boolean connected = false;
    public static volatile boolean connecting = false;
    public static volatile long viewers = -1;
    public static volatile long likes = -1;
    public static volatile String error = "";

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
    }

    // ================= decode event dari TikTok =================
    private static final Map<String, Integer> debugCounts = new HashMap<>();

    static void onMessage(String method, byte[] payload) {
        List<Pb.Field> f = Pb.parse(payload);
        int seen = debugCounts.merge(method, 1, Integer::sum);
        if (seen <= 2) debug(method + " " + Pb.summary(f, 3));

        switch (method) {
            case "WebcastChatMessage" -> {
                String text = Pb.str(f, 3);
                if (!text.isEmpty()) event("comment", userOf(f, 2), text, 1, true);
            }
            case "WebcastEmoteChatMessage" -> {
                StringBuilder sb = new StringBuilder();
                for (Pb.Field e : f) {
                    if (e.num() != 3 || e.wt() != 2) continue;
                    List<Pb.Field> img = Pb.sub(Pb.parse(e.b()), 2);
                    String url = Pb.str(img, 1);
                    if (!url.isEmpty()) sb.append(EmojiText.stickerMarker(url));
                }
                event("comment", userOf(f, 2), sb.length() > 0 ? sb.toString() : "[stiker]", 1, true);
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
                if (Pb.num(f, 10, 1) != 3) event("join", userOf(f, 2), "", 1, true);
            }
            case "WebcastLikeMessage" -> {
                long total = Pb.num(f, 3, -1);
                if (total >= 0) likes = Math.max(likes, total);
                TikTokHudMod.playEvent("like");
            }
            case "WebcastSocialMessage" -> {
                String dt = Pb.str(Pb.sub(Pb.sub(f, 1), 8), 1).toLowerCase();
                String user = userOf(f, 2);
                if (dt.contains("follow")) event("follow", user, "", 1, true);
                else if (dt.contains("share")) event("share", user, "", 1, true);
                else if (Pb.num(f, 3, 0) > 0) event("share", user, "", 1, true);
                else event("follow", user, "", 1, true);
            }
            case "WebcastRoomUserSeqMessage" -> {
                long v = Pb.num(f, 3, -1);
                if (v >= 0) viewers = v;
            }
            case "WebcastControlMessage" -> {
                if (Pb.num(f, 2, 0) == 3) error = "Live telah berakhir.";
            }
            default -> { }
        }
    }

    private static String userOf(List<Pb.Field> msg, int userField) {
        List<Pb.Field> u = Pb.sub(msg, userField);
        String n = Pb.str(u, 3);                 // nickname
        if (n.isEmpty()) n = Pb.str(u, 38);      // uniqueId
        return n.isEmpty() ? "?" : n;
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

    /** Catatan diagnosa ke config/tiktokhud-debug.log (struktur pesan, bukan untuk dibagikan jika ada nama penonton). */
    static void debug(String line) {
        try {
            Files.writeString(debugPath(), line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {}
    }
}
