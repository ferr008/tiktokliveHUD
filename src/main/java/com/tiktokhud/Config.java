package com.tiktokhud;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class Config {
    public static final String[] EVENTS = {"comment", "gift", "follow", "share", "repost", "join", "like"};

    /** Pengaturan satu card (posisi X/Y dalam piksel GUI, skala, border, timeout). */
    public static class CardCfg {
        public boolean enabled = true;
        public int x = 6, y = 6;
        public float scale = 1f;
        public int width = 180;
        public boolean timeoutOn = true;
        public int timeoutSec = 20;
        public int maxItems = 6;
        public String align = "LEFT";      // rata teks di dalam card: LEFT / RIGHT
        public boolean splitCards = false; // true = satu item satu card
        public int bgOpacity = 75;         // transparansi latar 0..100 (%)
        public int borderWidth = 1;        // ketebalan border (piksel GUI)
        public int layer = 0;              // urutan gambar (lebih besar = di atas)
    }

    public static class Popup {
        public boolean enabled = true;
        public float scale = 1f;
        public int topGap = 4;
        public float durationSec = 4f;
        public int bgOpacity = 75;
        public int borderWidth = 1;
        public boolean join = false, follow = true, gift = true, share = true, repost = true;
        public String joinColor = "#3DDC84";    // hijau
        public String followColor = "#FF3B30";  // merah
        public String giftColor = "#3B82F6";    // biru
        public String shareColor = "#FFD60A";   // kuning
        public String repostColor = "#B26BFF";  // ungu
    }

    public static class SoundCfg {
        public boolean enabled = true;
        public String id = "minecraft:ui.button.click";
        public float volume = 1f;
        public float pitch = 1f;
        public float cooldownSec = 0f;
        public SoundCfg() {}
        public SoundCfg(boolean enabled, String id, float pitch, float cooldownSec) {
            this.enabled = enabled; this.id = id; this.pitch = pitch; this.cooldownSec = cooldownSec;
        }
    }

    public static class TikTok {
        public boolean enabled = true;
        public String username = "";
        public String border = "#FF4D8D";
        public String nameColor = "#FFD84D";
        public boolean showOnMenu = true;      // tampilkan overlay di menu utama / layar sebelum masuk dunia
        public boolean showEmoji = true;       // gambar emoji & stiker di komentar
        public int stickerSize = 18;           // ukuran stiker/emote fan club (piksel GUI)
        public int emojiSize = 9;              // ukuran emoji Unicode (piksel GUI)

        public CardCfg stats = new CardCfg();
        public CardCfg alerts = new CardCfg();
        public CardCfg comments = new CardCfg();
        public CardCfg log = new CardCfg();    // card "Riwayat" (daftar chat berurutan)
        public boolean logIncludeAlerts = true;

        public boolean alertJoin = true, alertFollow = true, alertGift = true, alertShare = true, alertRepost = true;

        // Deteksi Repost: displayType yang mengandung salah satu kata ini (pisahkan dengan koma) dianggap repost.
        public String repostKeys = "repost,reshare";
        // Pesan "social" dengan displayType tidak dikenal dianggap Repost (tebakan; matikan bila salah).
        public boolean unknownSocialAsRepost = true;

        public Popup popup = new Popup();
        public boolean soundMaster = true;
        public float soundVolume = 1f;
        public Map<String, SoundCfg> sounds = new LinkedHashMap<>();

        {
            stats.x = 6; stats.y = 6;
            alerts.x = 6; alerts.y = 32; alerts.timeoutSec = 10; alerts.maxItems = 4;
            comments.x = 6; comments.y = 100; comments.timeoutSec = 25; comments.maxItems = 6;
            log.enabled = false; log.x = 6; log.y = 200; log.width = 220;
            log.timeoutOn = false; log.maxItems = 10;
        }
    }

    public TikTok tiktok = new TikTok();

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("tiktokhud.json");
    }

    /** Isi suara bawaan yang belum ada. */
    static void fillSoundDefaults(TikTok t) {
        if (t.sounds == null) t.sounds = new LinkedHashMap<>();
        t.sounds.putIfAbsent("comment", new SoundCfg(true, "minecraft:ui.button.click", 1.3f, 0.3f));
        t.sounds.putIfAbsent("gift", new SoundCfg(true, "minecraft:entity.player.levelup", 1f, 0f));
        t.sounds.putIfAbsent("follow", new SoundCfg(true, "minecraft:entity.experience_orb.pickup", 1f, 0f));
        t.sounds.putIfAbsent("share", new SoundCfg(true, "minecraft:block.note_block.bell", 1f, 0f));
        t.sounds.putIfAbsent("repost", new SoundCfg(true, "minecraft:block.note_block.flute", 1.2f, 0f));
        t.sounds.putIfAbsent("join", new SoundCfg(false, "minecraft:block.note_block.chime", 1f, 0.5f));
        t.sounds.putIfAbsent("like", new SoundCfg(false, "minecraft:block.note_block.hat", 1.5f, 1f));
    }

    /** Pengaturan TikTok bawaan (untuk tombol Reset). */
    static TikTok freshTikTok() {
        TikTok t = new TikTok();
        fillSoundDefaults(t);
        return t;
    }

    public static Config load() {
        Config c = null;
        try {
            Path p = path();
            if (Files.exists(p)) c = GSON.fromJson(Files.readString(p), Config.class);
        } catch (Exception ignored) {}
        if (c == null) c = new Config();
        if (c.tiktok == null) c.tiktok = new TikTok();
        TikTok t = c.tiktok;
        if (t.stats == null) t.stats = new CardCfg();
        if (t.alerts == null) t.alerts = new CardCfg();
        if (t.comments == null) t.comments = new CardCfg();
        if (t.log == null) t.log = new TikTok().log;
        if (t.popup == null) t.popup = new Popup();
        fillSoundDefaults(t);
        c.save();
        return c;
    }

    public void save() {
        try {
            Files.writeString(path(), GSON.toJson(this));
        } catch (Exception ignored) {}
    }

    /** "#RRGGBB" atau "#AARRGGBB" -> ARGB int. */
    public static int color(String s, int def) {
        try {
            if (s == null) return def;
            s = s.trim();
            if (s.startsWith("#")) s = s.substring(1);
            long v = Long.parseLong(s, 16);
            if (s.length() <= 6) v |= 0xFF000000L;
            return (int) v;
        } catch (Exception e) {
            return def;
        }
    }
}
