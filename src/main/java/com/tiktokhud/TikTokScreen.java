package com.tiktokhud;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

/** Panel pengaturan overlay TikTok (bertab). */
public class TikTokScreen extends PanelScreen {
    private static int page = 0;
    private static boolean resetArmed = false;
    private static final String[] TABS = {"Umum", "Stats", "Alert", "Komen", "Log", "Popup", "Suara"};
    private static final String[] NAMES = {"Komentar", "Gift", "Follow", "Share", "Repost", "Join", "Like"};
    private static final int POPUP_ROW_Y = 172;

    public TikTokScreen(Screen parent) { super("TikTok Overlay", parent); }

    @Override
    protected void build() {
        Config.TikTok t = TikTokHudMod.cfg.tiktok;
        int l = left();
        for (int i = 0; i < TABS.length; i++) {
            int idx = i;
            btn(l + i * 43, 22, 42, i == page ? "[" + TABS[i] + "]" : TABS[i],
                    () -> { page = idx; resetArmed = false; rebuildWidgets(); });
        }
        switch (page) {
            case 0 -> general(t, l);
            case 1 -> stats(t, l);
            case 2 -> alerts(t, l);
            case 3 -> comments(t, l);
            case 4 -> logPage(t, l);
            case 5 -> popup(t, l);
            default -> sounds(t, l);
        }
    }

    // ---------------- Umum ----------------
    private void general(Config.TikTok t, int l) {
        label("Username", l, 58);
        box(l + 52, 54, 150, t.username, 40, v -> t.username = v.trim().replace("@", ""));
        boolean on = TikTokBridge.connected || TikTokBridge.connecting;
        btn(l + 206, 52, 94, on ? "Putus" : "Hubungkan", () -> {
            if (TikTokBridge.connected || TikTokBridge.connecting) TikTokBridge.disconnect();
            else { TikTokHudMod.saveConfig(); TikTokBridge.connect(); }
            rebuildWidgets();
        });
        label("Koneksi manual (tidak otomatis) dan putus saat game ditutup.", l, 80);

        btn(l, 94, 148, "Tes overlay", TikTokBridge::demo);
        toggle(l + 152, 94, 148, "Overlay", () -> t.enabled, v -> t.enabled = v);
        toggle(l, 118, 148, "Di menu utama", () -> t.showOnMenu, v -> t.showOnMenu = v);
        toggle(l + 152, 118, 148, "Emoji/stiker", () -> t.showEmoji, v -> t.showEmoji = v);

        label("Border", l, 148);
        box(l + 40, 144, 90, t.border, 9, v -> t.border = v);
        label("Nama", l + 150, 148);
        box(l + 182, 144, 90, t.nameColor, 9, v -> t.nameColor = v);

        btn(l, 172, 148, "Hapus semua log", () -> { TikTokBridge.clearAll(); rebuildWidgets(); });
        btn(l + 152, 172, 148, resetArmed ? "Yakin? Klik lagi" : "Reset pengaturan", () -> {
            if (!resetArmed) { resetArmed = true; rebuildWidgets(); return; }
            String user = TikTokHudMod.cfg.tiktok.username;
            TikTokHudMod.cfg.tiktok = Config.freshTikTok();
            TikTokHudMod.cfg.tiktok.username = user;
            TikTokHudMod.saveConfig();
            resetArmed = false;
            rebuildWidgets();
        });
        btn(l, 196, 300, "Buka riwayat chat lengkap", () -> this.minecraft.gui.setScreen(new ChatLogScreen(this)));
        slider(l, 220, 148, "Ukuran stiker", 8, 64, 1, t.stickerSize, v -> t.stickerSize = (int) Math.round(v));
        slider(l + 152, 220, 148, "Ukuran emoji", 8, 24, 1, t.emojiSize, v -> t.emojiSize = (int) Math.round(v));
        toggle(l, 244, 300, "Social tak dikenal = Repost", () -> t.unknownSocialAsRepost, v -> t.unknownSocialAsRepost = v);
    }

    // ---------------- baris card ----------------
    /** Tampil/Rata/Layer, X/Y, Skala/Lebar, Transparansi/Border. Mengembalikan y berikutnya. */
    private int cardRows(int l, Config.CardCfg c) {
        int y = 52;
        toggle(l, y, 98, "Tampil", () -> c.enabled, v -> c.enabled = v);
        cycle(l + 101, y, 98, "Teks", () -> c.align, v -> c.align = v, "LEFT", "RIGHT");
        slider(l + 202, y, 98, "Layer", 0, 10, 1, c.layer, v -> c.layer = (int) Math.round(v));
        y += 24;
        slider(l, y, 148, "X", 0, Math.max(1, width), 1, c.x, v -> c.x = (int) Math.round(v));
        slider(l + 152, y, 148, "Y", 0, Math.max(1, height), 1, c.y, v -> c.y = (int) Math.round(v));
        y += 24;
        slider(l, y, 148, "Skala", 0.3, 4, 0.05, c.scale, v -> c.scale = v.floatValue());
        slider(l + 152, y, 148, "Lebar", 60, 400, 1, c.width, v -> c.width = (int) Math.round(v));
        y += 24;
        slider(l, y, 148, "Transparansi", 0, 100, 5, c.bgOpacity, v -> c.bgOpacity = (int) Math.round(v));
        slider(l + 152, y, 148, "Tebal border", 1, 6, 1, c.borderWidth, v -> c.borderWidth = (int) Math.round(v));
        return y + 24;
    }

    private int timeoutRows(int y, int l, Config.CardCfg c) {
        toggle(l, y, 148, "Timeout", () -> c.timeoutOn, v -> c.timeoutOn = v);
        slider(l + 152, y, 148, "Detik", 1, 120, 1, c.timeoutSec, v -> c.timeoutSec = (int) Math.round(v));
        y += 24;
        slider(l, y, 148, "Maks item", 1, 20, 1, c.maxItems, v -> c.maxItems = (int) Math.round(v));
        return y + 24;
    }

    private void stats(Config.TikTok t, int l) {
        cardRows(l, t.stats);
    }

    private void alerts(Config.TikTok t, int l) {
        int y = cardRows(l, t.alerts);
        toggle(l, y, 148, "1 item 1 card", () -> t.alerts.splitCards, v -> t.alerts.splitCards = v);
        btn(l + 152, y, 148, "Hapus alert", () -> TikTokBridge.clearAlerts());
        y += 24;
        y = timeoutRows(y, l, t.alerts);
        label("Tampilkan di card Alert:", l, y + 2);
        y += 14;
        toggle(l, y, 58, "Join", () -> t.alertJoin, v -> t.alertJoin = v);
        toggle(l + 60, y, 58, "Follow", () -> t.alertFollow, v -> t.alertFollow = v);
        toggle(l + 120, y, 58, "Gift", () -> t.alertGift, v -> t.alertGift = v);
        toggle(l + 180, y, 58, "Share", () -> t.alertShare, v -> t.alertShare = v);
        toggle(l + 240, y, 60, "Repost", () -> t.alertRepost, v -> t.alertRepost = v);
    }

    private void comments(Config.TikTok t, int l) {
        int y = cardRows(l, t.comments);
        toggle(l, y, 148, "1 komen 1 card", () -> t.comments.splitCards, v -> t.comments.splitCards = v);
        btn(l + 152, y, 148, "Hapus komentar", () -> TikTokBridge.clearComments());
        y += 24;
        timeoutRows(y, l, t.comments);
    }

    private void logPage(Config.TikTok t, int l) {
        int y = cardRows(l, t.log);
        toggle(l, y, 148, "Sertakan alert", () -> t.logIncludeAlerts, v -> t.logIncludeAlerts = v);
        btn(l + 152, y, 148, "Hapus riwayat", () -> TikTokBridge.clearHistory());
        y += 24;
        toggle(l, y, 148, "Timeout", () -> t.log.timeoutOn, v -> t.log.timeoutOn = v);
        slider(l + 152, y, 148, "Detik", 1, 600, 1, t.log.timeoutSec, v -> t.log.timeoutSec = (int) Math.round(v));
        y += 24;
        slider(l, y, 148, "Baris tampil", 1, 30, 1, t.log.maxItems, v -> t.log.maxItems = (int) Math.round(v));
        btn(l + 152, y, 148, "Riwayat lengkap", () -> this.minecraft.gui.setScreen(new ChatLogScreen(this)));
    }

    // ---------------- Popup ----------------
    private void popup(Config.TikTok t, int l) {
        Config.Popup p = t.popup;
        toggle(l, 52, 148, "Popup", () -> p.enabled, v -> p.enabled = v);
        btn(l + 152, 52, 148, "Tes popup", TikTokBridge::demo);
        slider(l, 76, 148, "Skala", 0.3, 4, 0.05, p.scale, v -> p.scale = v.floatValue());
        slider(l + 152, 76, 148, "Jarak atas", 0, 200, 1, p.topGap, v -> p.topGap = (int) Math.round(v));
        slider(l, 100, 148, "Durasi (dtk)", 1, 15, 0.5, p.durationSec, v -> p.durationSec = v.floatValue());
        slider(l + 152, 100, 148, "Transparansi", 0, 100, 5, p.bgOpacity, v -> p.bgOpacity = (int) Math.round(v));
        slider(l, 124, 148, "Tebal border", 1, 6, 1, p.borderWidth, v -> p.borderWidth = (int) Math.round(v));

        label("Tampilkan popup & warna border (hex):", l, POPUP_ROW_Y - 12);
        popupRow(l, POPUP_ROW_Y, "Join", () -> p.join, v -> p.join = v, p.joinColor, v -> p.joinColor = v);
        popupRow(l, POPUP_ROW_Y + 22, "Follow", () -> p.follow, v -> p.follow = v, p.followColor, v -> p.followColor = v);
        popupRow(l, POPUP_ROW_Y + 44, "Gift", () -> p.gift, v -> p.gift = v, p.giftColor, v -> p.giftColor = v);
        popupRow(l, POPUP_ROW_Y + 66, "Share", () -> p.share, v -> p.share = v, p.shareColor, v -> p.shareColor = v);
        popupRow(l, POPUP_ROW_Y + 88, "Repost", () -> p.repost, v -> p.repost = v, p.repostColor, v -> p.repostColor = v);
    }

    private void popupRow(int l, int y, String name, java.util.function.BooleanSupplier get,
                          java.util.function.Consumer<Boolean> set, String color, java.util.function.Consumer<String> setColor) {
        toggle(l, y, 110, name, get, set);
        box(l + 116, y + 1, 90, color, 9, setColor);
    }

    // ---------------- Suara ----------------
    private static int soundSel = 0;

    private void sounds(Config.TikTok t, int l) {
        toggle(l, 52, 148, "Suara", () -> t.soundMaster, v -> t.soundMaster = v);
        slider(l + 152, 52, 148, "Volume master", 0, 1, 0.05, t.soundVolume, v -> t.soundVolume = v.floatValue());

        label("Pilih event:", l, 82);
        for (int i = 0; i < Config.EVENTS.length; i++) {
            int idx = i;
            String nm = NAMES[i].substring(0, Math.min(4, NAMES[i].length()));
            btn(l + i * 43, 92, 42, i == soundSel ? "[" + nm + "]" : nm, () -> { soundSel = idx; rebuildWidgets(); });
        }

        Config.SoundCfg s = t.sounds.get(Config.EVENTS[soundSel]);
        label("Pengaturan suara: " + NAMES[soundSel], l, 120);
        toggle(l, 132, 98, "Aktif", () -> s.enabled, v -> s.enabled = v);
        btn(l + 101, 132, 98, "Tes suara", () -> TikTokHudMod.playSound(s));
        label("ID sound", l, 160);
        box(l + 52, 156, 248, s.id, 100, v -> s.id = v.trim());
        slider(l, 178, 148, "Volume", 0, 1, 0.05, s.volume, v -> s.volume = v.floatValue());
        slider(l + 152, 178, 148, "Pitch", 0.5, 2, 0.05, s.pitch, v -> s.pitch = v.floatValue());
        slider(l, 202, 148, "Jeda (dtk)", 0, 10, 0.1, s.cooldownSec, v -> s.cooldownSec = v.floatValue());
    }

    @Override
    protected void extra(GuiGraphicsExtractor g) {
        if (page == 5) {
            Config.Popup p = TikTokHudMod.cfg.tiktok.popup;
            String[] cols = {p.joinColor, p.followColor, p.giftColor, p.shareColor, p.repostColor};
            for (int i = 0; i < 5; i++) {
                int x = left() + 212, y = POPUP_ROW_Y + 1 + i * 22;
                int c = Config.color(cols[i], 0xFFFFFFFF);
                g.fill(x, y, x + 18, y + 16, c);
                g.outline(x, y, 18, 16, 0xFF000000);
            }
        }
        String msg; int col;
        if (TikTokBridge.connected) {
            msg = "Terhubung | pesan " + TikTokBridge.msgTotal + " | chat " + TikTokBridge.chatReceived
                    + (TikTokBridge.chatDropped > 0 ? " (kosong " + TikTokBridge.chatDropped + ")" : "")
                    + " | ganda " + TikTokBridge.dupDropped + " | fetch " + TikTokBridge.fetchOk + "/" + TikTokBridge.fetchFail;
            col = 0xFF55FF55;
        } else if (TikTokBridge.polling) {
            msg = "WebSocket putus, memakai fetch cadangan | chat " + TikTokBridge.chatReceived;
            col = 0xFFFFDD66;
        } else if (TikTokBridge.connecting) { msg = "TikTok: menghubungkan..."; col = 0xFFFFDD66; }
        else if (!TikTokBridge.error.isBlank()) { msg = TikTokBridge.error; col = 0xFFFF7777; }
        else { msg = "TikTok: belum terhubung"; col = 0xFFAAAAAA; }
        g.text(this.font, this.font.plainSubstrByWidth(msg, 320), left(), height - 40, col, false);
    }
}
