package com.tiktokhud;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

/** Panel pengaturan overlay TikTok (bertab). */
public class TikTokScreen extends PanelScreen {
    private static int page = 0;
    private static final String[] TABS = {"Umum", "Stats", "Alert", "Komen", "Popup", "Suara"};
    private static final String[] NAMES = {"Komentar", "Gift", "Follow", "Share", "Join", "Like"};

    public TikTokScreen(Screen parent) { super("TikTok Overlay", parent); }

    @Override
    protected void build() {
        Config.TikTok t = TikTokHudMod.cfg.tiktok;
        int l = left();
        for (int i = 0; i < TABS.length; i++) {
            int idx = i;
            btn(l + i * 50, 22, 48, i == page ? "[" + TABS[i] + "]" : TABS[i], () -> { page = idx; rebuildWidgets(); });
        }
        switch (page) {
            case 0 -> general(t, l);
            case 1 -> stats(t, l);
            case 2 -> alerts(t, l);
            case 3 -> comments(t, l);
            case 4 -> popup(t, l);
            default -> sounds(t, l);
        }
    }

    private void general(Config.TikTok t, int l) {
        label("Username", l, 58);
        box(l + 52, 54, 150, t.username, 40, v -> t.username = v.trim().replace("@", ""));
        boolean on = TikTokBridge.connected || TikTokBridge.connecting;
        btn(l + 206, 52, 94, on ? "Putus" : "Hubungkan", () -> {
            if (TikTokBridge.connected || TikTokBridge.connecting) TikTokBridge.disconnect();
            else { TikTokHudMod.saveConfig(); TikTokBridge.connect(); }
            rebuildWidgets();
        });
        label("Cukup username (tanpa @). Kamu harus sedang LIVE.", l, 82);

        btn(l, 102, 148, "Tes overlay", TikTokBridge::demo);
        toggle(l + 152, 102, 148, "Overlay", () -> t.enabled, v -> t.enabled = v);

        label("Border", l, 134);
        box(l + 40, 130, 90, t.border, 9, v -> t.border = v);
        label("Nama", l + 150, 134);
        box(l + 182, 130, 90, t.nameColor, 9, v -> t.nameColor = v);
    }

    /** Baris-baris umum sebuah card: Tampil/Rata/Layer, X/Y, Skala/Lebar, Transparansi. Mengembalikan y berikutnya. */
    private int cardRows(int l, Config.CardCfg c, boolean splitOption) {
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
        if (splitOption) toggle(l + 152, y, 148, "1 item 1 card", () -> c.splitCards, v -> c.splitCards = v);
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
        cardRows(l, t.stats, false);
    }

    private void alerts(Config.TikTok t, int l) {
        int y = cardRows(l, t.alerts, true);
        y = timeoutRows(y, l, t.alerts);
        label("Tampilkan di card Alert:", l, y + 2);
        y += 14;
        toggle(l, y, 74, "Join", () -> t.alertJoin, v -> t.alertJoin = v);
        toggle(l + 75, y, 74, "Follow", () -> t.alertFollow, v -> t.alertFollow = v);
        toggle(l + 150, y, 74, "Gift", () -> t.alertGift, v -> t.alertGift = v);
        toggle(l + 225, y, 74, "Share", () -> t.alertShare, v -> t.alertShare = v);
    }

    private void comments(Config.TikTok t, int l) {
        int y = cardRows(l, t.comments, true);
        timeoutRows(y, l, t.comments);
    }

    private void popup(Config.TikTok t, int l) {
        Config.Popup p = t.popup;
        toggle(l, 52, 148, "Popup", () -> p.enabled, v -> p.enabled = v);
        btn(l + 152, 52, 148, "Tes popup", TikTokBridge::demo);
        slider(l, 76, 148, "Skala", 0.3, 4, 0.05, p.scale, v -> p.scale = v.floatValue());
        slider(l + 152, 76, 148, "Jarak atas", 0, 200, 1, p.topGap, v -> p.topGap = (int) Math.round(v));
        slider(l, 100, 148, "Durasi (dtk)", 1, 15, 0.5, p.durationSec, v -> p.durationSec = v.floatValue());
        slider(l + 152, 100, 148, "Transparansi", 0, 100, 5, p.bgOpacity, v -> p.bgOpacity = (int) Math.round(v));

        label("Tampilkan popup & warna border (hex):", l, 130);
        popupRow(l, 142, "Join", () -> p.join, v -> p.join = v, p.joinColor, v -> p.joinColor = v);
        popupRow(l, 164, "Follow", () -> p.follow, v -> p.follow = v, p.followColor, v -> p.followColor = v);
        popupRow(l, 186, "Gift", () -> p.gift, v -> p.gift = v, p.giftColor, v -> p.giftColor = v);
        popupRow(l, 208, "Share", () -> p.share, v -> p.share = v, p.shareColor, v -> p.shareColor = v);
    }

    private void popupRow(int l, int y, String name, java.util.function.BooleanSupplier get,
                          java.util.function.Consumer<Boolean> set, String color, java.util.function.Consumer<String> setColor) {
        toggle(l, y, 110, name, get, set);
        box(l + 116, y + 1, 90, color, 9, setColor);
    }

    private static int soundSel = 0;

    private void sounds(Config.TikTok t, int l) {
        toggle(l, 52, 148, "Suara", () -> t.soundMaster, v -> t.soundMaster = v);
        slider(l + 152, 52, 148, "Volume master", 0, 1, 0.05, t.soundVolume, v -> t.soundVolume = v.floatValue());

        label("Pilih event:", l, 82);
        for (int i = 0; i < Config.EVENTS.length; i++) {
            int idx = i;
            btn(l + i * 50, 92, 48, i == soundSel ? "[" + NAMES[i].substring(0, Math.min(4, NAMES[i].length())) + "]"
                    : NAMES[i].substring(0, Math.min(4, NAMES[i].length())), () -> { soundSel = idx; rebuildWidgets(); });
        }

        String ev = Config.EVENTS[soundSel];
        Config.SoundCfg s = t.sounds.get(ev);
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
        if (page == 4) {
            Config.Popup p = TikTokHudMod.cfg.tiktok.popup;
            String[] cols = {p.joinColor, p.followColor, p.giftColor, p.shareColor};
            for (int i = 0; i < 4; i++) {
                int x = left() + 212, y = 143 + i * 22;
                int c = Config.color(cols[i], 0xFFFFFFFF);
                g.fill(x, y, x + 18, y + 16, c);
                g.outline(x, y, 18, 16, 0xFF000000);
            }
        }
        String msg; int col;
        if (TikTokBridge.connected) { msg = "TikTok: terhubung"; col = 0xFF55FF55; }
        else if (TikTokBridge.connecting) { msg = "TikTok: menghubungkan..."; col = 0xFFFFDD66; }
        else if (!TikTokBridge.error.isBlank()) { msg = TikTokBridge.error; col = 0xFFFF7777; }
        else { msg = "TikTok: belum terhubung"; col = 0xFFAAAAAA; }
        g.text(this.font, this.font.plainSubstrByWidth(msg, 300), left(), height - 40, col, false);
    }
}
