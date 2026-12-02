package com.tiktokhud;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

import java.util.ArrayList;
import java.util.List;

/** Daftar lengkap chat/event sejak koneksi (dapat digulir dengan tombol). */
public class ChatLogScreen extends PanelScreen {
    private static int filter = 0;                    // 0 semua, 1 komentar, 2 alert
    private static final String[] FILTERS = {"Semua", "Komentar", "Alert"};
    private int scroll = 0;                           // jumlah baris dari bawah (0 = terbaru)
    private List<List<EmojiText.Seg>> lines = new ArrayList<>();
    private int builtKey = Integer.MIN_VALUE;

    public ChatLogScreen(Screen parent) { super("Riwayat Chat", parent); }

    private int top() { return 50; }
    private int bottom() { return height - 48; }

    @Override
    protected void build() {
        int l = left();
        btn(l, 22, 74, "Filter: " + FILTERS[filter], () -> { filter = (filter + 1) % FILTERS.length; scroll = 0; builtKey = Integer.MIN_VALUE; rebuildWidgets(); });
        btn(l + 76, 22, 74, "Atas", () -> scroll += 5);
        btn(l + 152, 22, 74, "Bawah", () -> scroll = Math.max(0, scroll - 5));
        btn(l + 228, 22, 72, "Terbaru", () -> scroll = 0);
        btn(l, height - 48 + 2, 148, "Hapus riwayat", () -> { TikTokBridge.clearHistory(); scroll = 0; builtKey = Integer.MIN_VALUE; });
    }

    private void rebuildLines() {
        Config.TikTok t = TikTokHudMod.cfg.tiktok;
        int nc = Config.color(t.nameColor, 0xFFFFD84D);
        List<TikTokBridge.Entry> items = TikTokBridge.history(filter != 2, filter != 1);
        List<List<EmojiText.Seg>> out = new ArrayList<>();
        int w = 300 - 12;
        for (TikTokBridge.Entry e : items) out.addAll(HudRenderer.historyLines(this.font, e, nc, w));
        lines = out;
    }

    @Override
    protected void extra(GuiGraphicsExtractor g) {
        int key = TikTokBridge.historySize() * 31 + filter * 7 + (TikTokHudMod.cfg.tiktok.showEmoji ? 1 : 0)
                + TikTokHudMod.cfg.tiktok.stickerSize * 131 + TikTokHudMod.cfg.tiktok.emojiSize * 17;
        if (key != builtKey) { builtKey = key; rebuildLines(); }

        int l = left();
        int top = top(), bottom = bottom();
        int areaH = bottom - top - 6;
        g.fill(l - 2, top, l + 302, bottom, 0xB0101014);
        g.outline(l - 2, top, 304, bottom - top, Config.color(TikTokHudMod.cfg.tiktok.border, 0xFFFF4D8D));

        int total = lines.size();
        scroll = Math.max(0, Math.min(scroll, Math.max(0, total - 1)));
        int end = total - scroll;                      // baris terakhir yang terlihat (eksklusif)
        int start = end, used = 0;                     // mundur dari bawah sampai area penuh
        while (start > 0) {
            int lh = Rich.lineH(lines.get(start - 1));
            if (used + lh > areaH) break;
            used += lh;
            start--;
        }
        int y = top + 4;
        for (int i = start; i < end; i++) {
            Rich.draw(g, this.font, lines.get(i), l + 4, y, 0xFFFFFFFF);
            y += Rich.lineH(lines.get(i));
        }
        String info = total == 0 ? "Belum ada pesan." : "Baris " + (start + 1) + "-" + end + " dari " + total
                + "  |  pesan: " + TikTokBridge.historySize();
        g.text(this.font, info, l + 152, bottom + 8, 0xFFAAAAAA, false);
    }
}
