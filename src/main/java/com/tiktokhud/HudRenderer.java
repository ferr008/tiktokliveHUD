package com.tiktokhud;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Matrix3x2fStack;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public final class HudRenderer {
    private static final int WHITE = 0xFFFFFFFF, DIM = 0xFF787878;
    private static final int PAD = 5, LH = 10, GAP = 3, MAX_LINES = 8;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    /** Dipanggil oleh HUD (saat bermain). */
    public static void render(GuiGraphicsExtractor g, DeltaTracker dt) {
        renderAll(g);
    }

    /** Dipakai juga oleh layar menu (sebelum masuk dunia). */
    public static void renderAll(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.font == null || TikTokHudMod.cfg == null) return;
        Config.TikTok t = TikTokHudMod.cfg.tiktok;
        if (!t.enabled) return;
        Font f = mc.font;
        int bc = Config.color(t.border, 0xFFFF4D8D);
        int nc = Config.color(t.nameColor, 0xFFFFD84D);

        // urutan gambar berdasarkan "layer" (stabil: yang sama tetap urutan default)
        Integer[] order = {0, 1, 2, 3};
        Arrays.sort(order, Comparator.comparingInt(i -> i == 0 ? t.stats.layer : i == 1 ? t.alerts.layer
                : i == 2 ? t.comments.layer : t.log.layer));
        for (int i : order) {
            switch (i) {
                case 0 -> { if (t.stats.enabled) stats(g, f, t, bc); }
                case 1 -> { if (t.alerts.enabled) alerts(g, f, t, bc, nc); }
                case 2 -> { if (t.comments.enabled) comments(g, f, t, bc, nc); }
                default -> { if (t.log.enabled) log(g, f, t, bc, nc); }
            }
        }
        if (t.popup.enabled) popups(g, f, t, bc, nc, mc.getWindow().getGuiScaledWidth());
    }

    // ================= helpers =================
    private static Matrix3x2fStack begin(GuiGraphicsExtractor g, int x, int y, float scale) {
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate((float) x, (float) y);
        m.scale(scale, scale);
        return m;
    }

    private static float scaleOf(float s) { return Math.max(0.3f, Math.min(4f, s)); }

    private static int bgOf(int opacityPercent) {
        int a = Math.round(255 * Math.max(0, Math.min(100, opacityPercent)) / 100f);
        return (a << 24) | 0x101014;
    }

    private static long age(Config.CardCfg c) {
        return c.timeoutOn ? Math.max(1, c.timeoutSec) * 1000L : Long.MAX_VALUE / 4;
    }

    private static boolean isRight(Config.CardCfg c) { return "RIGHT".equals(c.align); }

    /** Jarak isi ke tepi card; bertambah mengikuti ketebalan border. */
    private static int pad(int borderWidth) { return PAD + Math.max(1, borderWidth) - 1; }

    private static void border(GuiGraphicsExtractor g, int x, int y, int w, int h, int t, int color) {
        t = Math.max(1, Math.min(t, Math.min(w, h) / 2));
        g.fill(x, y, x + w, y + t, color);
        g.fill(x, y + h - t, x + w, y + h, color);
        g.fill(x, y + t, x + t, y + h - t, color);
        g.fill(x + w - t, y + t, x + w, y + h - t, color);
    }

    private static void card(GuiGraphicsExtractor g, int x, int y, int w, int h, int bc, int bg, int t) {
        g.fill(x, y, x + w, y + h, bg);
        border(g, x, y, w, h, t, bc);
    }

    private static void aligned(GuiGraphicsExtractor g, Font f, String s, int rx, int rw, int y, int color, boolean right) {
        String t = f.plainSubstrByWidth(s, rw);
        int x = right ? rx + rw - f.width(t) : rx;
        g.text(f, t, x, y, color, true);
    }

    private static String fmt(long n) {
        if (n < 0) return "-";
        if (n < 1000) return Long.toString(n);
        if (n < 1_000_000) return (n / 100) / 10.0 + "K";
        return (n / 100_000) / 10.0 + "M";
    }

    static String actionText(TikTokBridge.Entry e) {
        return switch (e.type()) {
            case "gift" -> "kirim " + e.text() + " x" + e.count();
            case "follow" -> "mulai mengikuti";
            case "share" -> "membagikan live";
            case "repost" -> "mereposting live";
            case "join" -> "bergabung";
            default -> e.text();
        };
    }

    private static boolean typeOn(Config.TikTok t, String type) {
        return switch (type) {
            case "join" -> t.alertJoin;
            case "follow" -> t.alertFollow;
            case "gift" -> t.alertGift;
            case "share" -> t.alertShare;
            case "repost" -> t.alertRepost;
            default -> false;
        };
    }

    /** Satu baris "nama aksi" yang dipotong bila kepanjangan. */
    private static List<EmojiText.Seg> alertLine(Font f, TikTokBridge.Entry e, int nc, int rw) {
        String action = actionText(e);
        return Rich.singleCached(f, "A:" + e.user() + "\u0000" + action, nc, rw,
                () -> Rich.concat(Rich.parse(e.user() + " ", nc), Rich.parse(action, 0)));
    }

    // ================= Stats =================
    private static void stats(GuiGraphicsExtractor g, Font f, Config.TikTok t, int bc) {
        Config.CardCfg c = t.stats;
        int pad = pad(c.borderWidth);
        int w = Math.max(60, c.width), h = 2 * pad + LH;
        Matrix3x2fStack m = begin(g, c.x, c.y, scaleOf(c.scale));
        try {
            card(g, 0, 0, w, h, bc, bgOf(c.bgOpacity), c.borderWidth);
            String s = TikTokBridge.connected
                    ? "Views " + fmt(TikTokBridge.viewers) + "   Likes " + fmt(TikTokBridge.likes)
                    : TikTokBridge.polling ? "TikTok: mode cadangan" : "TikTok belum terhubung";
            aligned(g, f, s, pad, w - 2 * pad, pad, TikTokBridge.connected ? WHITE : DIM, isRight(c));
        } finally {
            m.popMatrix();
        }
    }

    // ================= Alerts =================
    private static void alerts(GuiGraphicsExtractor g, Font f, Config.TikTok t, int bc, int nc) {
        Config.CardCfg c = t.alerts;
        List<TikTokBridge.Entry> all = TikTokBridge.recentAlerts(50, age(c));
        List<TikTokBridge.Entry> al = new ArrayList<>();
        for (TikTokBridge.Entry e : all) if (typeOn(t, e.type())) al.add(e);
        int max = Math.max(1, c.maxItems);
        if (al.size() > max) al = al.subList(al.size() - max, al.size());
        if (al.isEmpty()) return;

        int pad = pad(c.borderWidth);
        int w = Math.max(60, c.width), rw = w - 2 * pad;
        boolean right = isRight(c);
        int bg = bgOf(c.bgOpacity);
        List<List<EmojiText.Seg>> lines = new ArrayList<>();
        for (TikTokBridge.Entry e : al) lines.add(alertLine(f, e, nc, rw));

        Matrix3x2fStack m = begin(g, c.x, c.y, scaleOf(c.scale));
        try {
            if (c.splitCards) {
                int y = 0;
                for (List<EmojiText.Seg> ln : lines) {
                    int lh = Rich.lineH(ln), h = 2 * pad + lh;
                    card(g, 0, y, w, h, bc, bg, c.borderWidth);
                    Rich.drawAligned(g, f, ln, pad, rw, y + pad, WHITE, right);
                    y += h + GAP;
                }
            } else {
                int total = 0;
                for (List<EmojiText.Seg> ln : lines) total += Rich.lineH(ln) + 1;
                int h = 2 * pad + total - 1;
                card(g, 0, 0, w, h, bc, bg, c.borderWidth);
                int y = pad;
                for (List<EmojiText.Seg> ln : lines) {
                    Rich.drawAligned(g, f, ln, pad, rw, y, WHITE, right);
                    y += Rich.lineH(ln) + 1;
                }
            }
        } finally {
            m.popMatrix();
        }
    }

    // ================= Comments (nama di atas, komentar di bawah, teks membungkus) =================
    private static int blockH(List<EmojiText.Seg> name, List<List<EmojiText.Seg>> body) {
        int h = Rich.lineH(name);
        for (List<EmojiText.Seg> ln : body) h += Rich.lineH(ln);
        return h;
    }

    private static int drawBlock(GuiGraphicsExtractor g, Font f, List<EmojiText.Seg> name, List<List<EmojiText.Seg>> body,
                                 int nc, int rx, int rw, int y, boolean right) {
        Rich.drawAligned(g, f, name, rx, rw, y, nc, right);
        y += Rich.lineH(name);
        for (List<EmojiText.Seg> ln : body) {
            Rich.drawAligned(g, f, ln, rx, rw, y, WHITE, right);
            y += Rich.lineH(ln);
        }
        return y;
    }

    private static void comments(GuiGraphicsExtractor g, Font f, Config.TikTok t, int bc, int nc) {
        Config.CardCfg c = t.comments;
        List<TikTokBridge.Entry> cm = TikTokBridge.recentComments(Math.max(1, c.maxItems), age(c));
        if (cm.isEmpty()) return;

        int pad = pad(c.borderWidth);
        int w = Math.max(60, c.width), rw = w - 2 * pad;
        boolean right = isRight(c);
        int bg = bgOf(c.bgOpacity);
        List<List<EmojiText.Seg>> names = new ArrayList<>();
        List<List<List<EmojiText.Seg>>> bodies = new ArrayList<>();
        for (TikTokBridge.Entry e : cm) {
            names.add(Rich.singleCached(f, "N:" + e.user(), nc, rw, () -> Rich.parse(e.user(), nc)));
            List<List<EmojiText.Seg>> ls = Rich.wrapCached(f, "B:" + e.text(), 0, rw, () -> Rich.parse(e.text(), 0));
            if (ls.size() > MAX_LINES) ls = new ArrayList<>(ls.subList(0, MAX_LINES));
            bodies.add(ls);
        }

        Matrix3x2fStack m = begin(g, c.x, c.y, scaleOf(c.scale));
        try {
            if (c.splitCards) {
                int y = 0;
                for (int i = 0; i < cm.size(); i++) {
                    int h = 2 * pad + blockH(names.get(i), bodies.get(i));
                    card(g, 0, y, w, h, bc, bg, c.borderWidth);
                    drawBlock(g, f, names.get(i), bodies.get(i), nc, pad, rw, y + pad, right);
                    y += h + GAP;
                }
            } else {
                int total = 0;
                for (int i = 0; i < cm.size(); i++) total += blockH(names.get(i), bodies.get(i)) + GAP;
                int h = 2 * pad + total - GAP;
                card(g, 0, 0, w, h, bc, bg, c.borderWidth);
                int y = pad;
                for (int i = 0; i < cm.size(); i++) {
                    y = drawBlock(g, f, names.get(i), bodies.get(i), nc, pad, rw, y, right) + GAP;
                }
            }
        } finally {
            m.popMatrix();
        }
    }

    // ================= Riwayat (daftar chat berurutan) =================
    /** Baris-baris satu entri riwayat: "HH:mm nama: pesan" / "HH:mm nama aksi". */
    static List<List<EmojiText.Seg>> historyLines(Font f, TikTokBridge.Entry e, int nc, int width) {
        String time = TIME.format(Instant.ofEpochMilli(e.at()));
        String key = "L:" + time + "|" + e.type() + "|" + e.user() + "|" + e.text() + "|" + e.count();
        return Rich.wrapCached(f, key, nc, width, () -> {
            List<EmojiText.Seg> segs = new ArrayList<>(Rich.parse(time + " ", DIM));
            if (e.type().equals("comment")) {
                segs.addAll(Rich.parse(e.user() + ": ", nc));
                segs.addAll(Rich.parse(e.text(), 0));
            } else {
                segs.addAll(Rich.parse(e.user() + " ", nc));
                segs.addAll(Rich.parse(actionText(e), 0));
            }
            return segs;
        });
    }

    private static void log(GuiGraphicsExtractor g, Font f, Config.TikTok t, int bc, int nc) {
        Config.CardCfg c = t.log;
        long minAt = System.currentTimeMillis() - age(c);
        List<TikTokBridge.Entry> items = TikTokBridge.historyTail(t.logIncludeAlerts, minAt, Math.max(1, c.maxItems));
        if (items.isEmpty()) return;

        int pad = pad(c.borderWidth);
        int w = Math.max(60, c.width), rw = w - 2 * pad;
        boolean right = isRight(c);
        List<List<List<EmojiText.Seg>>> blocks = new ArrayList<>();
        int total = 0;
        for (TikTokBridge.Entry e : items) {
            List<List<EmojiText.Seg>> ls = historyLines(f, e, nc, rw);
            if (ls.size() > 4) ls = new ArrayList<>(ls.subList(0, 4));
            blocks.add(ls);
            for (List<EmojiText.Seg> ln : ls) total += Rich.lineH(ln);
            total += 1;
        }
        int h = 2 * pad + total - 1;
        Matrix3x2fStack m = begin(g, c.x, c.y, scaleOf(c.scale));
        try {
            card(g, 0, 0, w, h, bc, bgOf(c.bgOpacity), c.borderWidth);
            int y = pad;
            for (List<List<EmojiText.Seg>> ls : blocks) {
                for (List<EmojiText.Seg> ln : ls) {
                    Rich.drawAligned(g, f, ln, pad, rw, y, WHITE, right);
                    y += Rich.lineH(ln);
                }
                y += 1;
            }
        } finally {
            m.popMatrix();
        }
    }

    // ================= Popup (notifikasi atas-tengah) =================
    private static int fade(int argb, float k) {
        int a = (int) ((argb >>> 24) * k);
        return (Math.max(a, 0) << 24) | (argb & 0xFFFFFF);
    }

    private static int popupColor(Config.Popup p, String type, int fallback) {
        return switch (type) {
            case "join" -> Config.color(p.joinColor, fallback);
            case "follow" -> Config.color(p.followColor, fallback);
            case "gift" -> Config.color(p.giftColor, fallback);
            case "share" -> Config.color(p.shareColor, fallback);
            case "repost" -> Config.color(p.repostColor, fallback);
            default -> fallback;
        };
    }

    private static void popups(GuiGraphicsExtractor g, Font f, Config.TikTok t, int bc, int nc, int screenW) {
        Config.Popup p = t.popup;
        long dur = (long) (Math.max(0.5f, p.durationSec) * 1000);
        List<TikTokBridge.Entry> ps = TikTokBridge.activePopups(dur, 3);
        if (ps.isEmpty()) return;
        long now = System.currentTimeMillis();
        int bg = bgOf(p.bgOpacity);
        int pad = pad(p.borderWidth);

        Matrix3x2fStack m = begin(g, screenW / 2, Math.max(0, p.topGap), scaleOf(p.scale));
        try {
            int y = 0;
            for (TikTokBridge.Entry e : ps) {
                long ageMs = now - e.at();
                float k = ageMs > dur - 400 ? Math.max(0f, (dur - ageMs) / 400f) : 1f;
                if (k < 0.04f) continue;
                List<EmojiText.Seg> l1 = Rich.parse(e.user(), 0);
                List<EmojiText.Seg> l2 = Rich.parse(actionText(e), 0);
                int h1 = Rich.lineH(l1), h2 = Rich.lineH(l2);
                int w = Math.max(Math.max(Rich.lineWidth(f, l1), Rich.lineWidth(f, l2)) + 2 * pad + 6, 90);
                int h = 2 * pad + h1 + h2 + 1;
                int x = -w / 2;
                g.fill(x, y, x + w, y + h, fade(bg, k));
                border(g, x, y, w, h, p.borderWidth, fade(popupColor(p, e.type(), bc), k));
                Rich.draw(g, f, l1, -Rich.lineWidth(f, l1) / 2, y + pad, fade(nc, k));
                Rich.draw(g, f, l2, -Rich.lineWidth(f, l2) / 2, y + pad + h1 + 1, fade(WHITE, k));
                y += h + 3;
            }
        } finally {
            m.popMatrix();
        }
    }
}
