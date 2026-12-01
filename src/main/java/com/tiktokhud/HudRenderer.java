package com.tiktokhud;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public final class HudRenderer {
    private static final int WHITE = 0xFFFFFFFF, DIM = 0xFF787878;
    private static final int PAD = 5, LH = 10, GAP = 3, MAX_LINES = 8;

    public static void render(GuiGraphicsExtractor g, DeltaTracker dt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.font == null || TikTokHudMod.cfg == null) return;
        Config.TikTok t = TikTokHudMod.cfg.tiktok;
        if (!t.enabled) return;
        Font f = mc.font;
        int bc = Config.color(t.border, 0xFFFF4D8D);
        int nc = Config.color(t.nameColor, 0xFFFFD84D);

        // urutan gambar berdasarkan "layer" (stabil: yang sama tetap urutan default)
        Integer[] order = {0, 1, 2};
        Arrays.sort(order, Comparator.comparingInt(i -> i == 0 ? t.stats.layer : i == 1 ? t.alerts.layer : t.comments.layer));
        for (int i : order) {
            switch (i) {
                case 0 -> { if (t.stats.enabled) stats(g, f, t, bc); }
                case 1 -> { if (t.alerts.enabled) alerts(g, f, t, bc, nc); }
                default -> { if (t.comments.enabled) comments(g, f, t, bc, nc); }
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

    private static void card(GuiGraphicsExtractor g, int x, int y, int w, int h, int border, int bg) {
        g.fill(x, y, x + w, y + h, bg);
        g.outline(x, y, w, h, border);
    }

    /** Teks (dipotong bila terlalu panjang) rata kiri/kanan di area [rx, rx+rw]. */
    private static void aligned(GuiGraphicsExtractor g, Font f, String s, int rx, int rw, int y, int color, boolean right) {
        String t = f.plainSubstrByWidth(s, rw);
        int x = right ? rx + rw - f.width(t) : rx;
        g.text(f, t, x, y, color, true);
    }

    /** "nama pesan" satu baris, warna nama terpisah. */
    private static void line(GuiGraphicsExtractor g, Font f, String name, String msg, int nameColor,
                             int rx, int rw, int y, boolean right) {
        String n = name + " ";
        int nw = f.width(n);
        String m = f.plainSubstrByWidth(msg, Math.max(0, rw - nw));
        int total = nw + f.width(m);
        int x = right ? rx + rw - total : rx;
        g.text(f, n, x, y, nameColor, true);
        g.text(f, m, x + nw, y, WHITE, true);
    }

    /** Word-wrap berdasarkan lebar piksel; kata yang terlalu panjang dipecah. */
    static List<String> wrap(Font f, String s, int maxW) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : s.split(" ")) {
            while (f.width(word) > maxW && word.length() > 1) {
                String part = f.plainSubstrByWidth(word, maxW);
                if (part.isEmpty()) part = word.substring(0, 1);
                if (cur.length() > 0) { out.add(cur.toString()); cur.setLength(0); }
                out.add(part);
                word = word.substring(part.length());
            }
            String test = cur.length() == 0 ? word : cur + " " + word;
            if (f.width(test) <= maxW) {
                cur.setLength(0);
                cur.append(test);
            } else {
                if (cur.length() > 0) out.add(cur.toString());
                cur.setLength(0);
                cur.append(word);
            }
        }
        if (cur.length() > 0 || out.isEmpty()) out.add(cur.toString());
        return out;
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
            default -> false;
        };
    }

    // ================= Stats =================
    private static void stats(GuiGraphicsExtractor g, Font f, Config.TikTok t, int bc) {
        Config.CardCfg c = t.stats;
        int w = Math.max(60, c.width), h = 2 * PAD + LH;
        Matrix3x2fStack m = begin(g, c.x, c.y, scaleOf(c.scale));
        try {
            card(g, 0, 0, w, h, bc, bgOf(c.bgOpacity));
            String s = TikTokBridge.connected
                    ? "Views " + fmt(TikTokBridge.viewers) + "   Likes " + fmt(TikTokBridge.likes)
                    : "TikTok belum terhubung (tekan K)";
            aligned(g, f, s, PAD, w - 2 * PAD, PAD, TikTokBridge.connected ? WHITE : DIM, isRight(c));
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

        int w = Math.max(60, c.width), rw = w - 2 * PAD;
        boolean right = isRight(c);
        int bg = bgOf(c.bgOpacity);
        Matrix3x2fStack m = begin(g, c.x, c.y, scaleOf(c.scale));
        try {
            if (c.splitCards) {
                int y = 0, h = 2 * PAD + LH;
                for (TikTokBridge.Entry e : al) {
                    card(g, 0, y, w, h, bc, bg);
                    line(g, f, e.user(), actionText(e), nc, PAD, rw, y + PAD, right);
                    y += h + GAP;
                }
            } else {
                int h = 2 * PAD + al.size() * (LH + 1) - 1;
                card(g, 0, 0, w, h, bc, bg);
                int y = PAD;
                for (TikTokBridge.Entry e : al) {
                    line(g, f, e.user(), actionText(e), nc, PAD, rw, y, right);
                    y += LH + 1;
                }
            }
        } finally {
            m.popMatrix();
        }
    }

    // ================= Comments (nama di atas, komentar di bawah, teks membungkus) =================
    private static void comments(GuiGraphicsExtractor g, Font f, Config.TikTok t, int bc, int nc) {
        Config.CardCfg c = t.comments;
        List<TikTokBridge.Entry> cm = TikTokBridge.recentComments(Math.max(1, c.maxItems), age(c));
        if (cm.isEmpty()) return;

        int w = Math.max(60, c.width), rw = w - 2 * PAD;
        boolean right = isRight(c);
        int bg = bgOf(c.bgOpacity);
        List<List<String>> wrapped = new ArrayList<>();
        for (TikTokBridge.Entry e : cm) {
            List<String> ls = wrap(f, e.text(), rw);
            if (ls.size() > MAX_LINES) ls = new ArrayList<>(ls.subList(0, MAX_LINES));
            wrapped.add(ls);
        }

        Matrix3x2fStack m = begin(g, c.x, c.y, scaleOf(c.scale));
        try {
            if (c.splitCards) {
                int y = 0;
                for (int i = 0; i < cm.size(); i++) {
                    int h = 2 * PAD + (1 + wrapped.get(i).size()) * LH;
                    card(g, 0, y, w, h, bc, bg);
                    int ty = y + PAD;
                    aligned(g, f, cm.get(i).user(), PAD, rw, ty, nc, right);
                    ty += LH;
                    for (String ln : wrapped.get(i)) {
                        aligned(g, f, ln, PAD, rw, ty, WHITE, right);
                        ty += LH;
                    }
                    y += h + GAP;
                }
            } else {
                int total = 0;
                for (List<String> ls : wrapped) total += (1 + ls.size()) * LH + GAP;
                int h = 2 * PAD + total - GAP;
                card(g, 0, 0, w, h, bc, bg);
                int y = PAD;
                for (int i = 0; i < cm.size(); i++) {
                    aligned(g, f, cm.get(i).user(), PAD, rw, y, nc, right);
                    y += LH;
                    for (String ln : wrapped.get(i)) {
                        aligned(g, f, ln, PAD, rw, y, WHITE, right);
                        y += LH;
                    }
                    y += GAP;
                }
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

        Matrix3x2fStack m = begin(g, screenW / 2, Math.max(0, p.topGap), scaleOf(p.scale));
        try {
            int y = 0;
            for (TikTokBridge.Entry e : ps) {
                long ageMs = now - e.at();
                float k = ageMs > dur - 400 ? Math.max(0f, (dur - ageMs) / 400f) : 1f;
                if (k < 0.04f) continue;
                String l1 = e.user();
                String l2 = actionText(e);
                int w = Math.max(Math.max(f.width(l1), f.width(l2)) + 2 * PAD + 6, 90);
                int h = 2 * PAD + 2 * LH + 1;
                int x = -w / 2;
                g.fill(x, y, x + w, y + h, fade(bg, k));
                g.outline(x, y, w, h, fade(popupColor(p, e.type(), bc), k));
                g.text(f, l1, -f.width(l1) / 2, y + PAD, fade(nc, k), true);
                g.text(f, l2, -f.width(l2) / 2, y + PAD + LH + 1, fade(WHITE, k), true);
                y += h + 3;
            }
        } finally {
            m.popMatrix();
        }
    }
}
