package com.tiktokhud;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Tata letak & penggambaran teks yang bercampur emoji/stiker. */
final class Rich {
    private Rich() {}

    static List<EmojiText.Seg> parse(String s, int color) {
        boolean on = TikTokHudMod.cfg == null || TikTokHudMod.cfg.tiktok.showEmoji;
        return EmojiText.parse(s, color, on);
    }

    static final int LH = 10;   // tinggi baris teks standar

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Ukuran gambar emoji/stiker di layar (piksel GUI), sesuai pengaturan. */
    static int imgSize(EmojiText.Seg s) {
        Config.TikTok t = TikTokHudMod.cfg == null ? null : TikTokHudMod.cfg.tiktok;
        if (s.emoji() != null) return t == null ? 9 : clamp(t.emojiSize, 6, 48);
        return t == null ? 18 : clamp(t.stickerSize, 6, 96);
    }

    static int width(Font f, EmojiText.Seg s) {
        if (s.text() != null) return f.width(s.text());
        return ImageCache.failed(s) ? 0 : imgSize(s);
    }

    /** Tinggi baris: minimal LH, atau lebih tinggi bila ada gambar yang lebih besar. */
    static int lineH(List<EmojiText.Seg> line) {
        int h = LH;
        for (EmojiText.Seg s : line) {
            if (s.text() == null && !ImageCache.failed(s)) h = Math.max(h, imgSize(s) + 1);
        }
        return h;
    }

    static int lineWidth(Font f, List<EmojiText.Seg> line) {
        int w = 0;
        for (EmojiText.Seg s : line) w += width(f, s);
        return w;
    }

    private static List<EmojiText.Seg> trimEnd(List<EmojiText.Seg> line) {
        if (line.isEmpty()) return line;
        EmojiText.Seg last = line.get(line.size() - 1);
        if (last.text() == null) return line;
        String t = last.text().stripTrailing();
        List<EmojiText.Seg> out = new ArrayList<>(line.subList(0, line.size() - 1));
        if (!t.isEmpty()) out.add(EmojiText.Seg.text(t, last.color()));
        return out;
    }

    /** Word-wrap berdasarkan lebar piksel; potongan teks yang terlalu panjang dipecah per karakter. */
    static List<List<EmojiText.Seg>> wrap(Font f, List<EmojiText.Seg> in, int maxW) {
        List<List<EmojiText.Seg>> lines = new ArrayList<>();
        List<EmojiText.Seg> cur = new ArrayList<>();
        int w = 0;
        maxW = Math.max(maxW, 12);
        for (EmojiText.Seg s : in) {
            int sw = width(f, s);
            if (s.text() != null && sw > maxW) {
                String t = s.text();
                while (!t.isEmpty()) {
                    int room = maxW - w;
                    if (room < 6) { lines.add(trimEnd(cur)); cur = new ArrayList<>(); w = 0; room = maxW; }
                    String part = f.plainSubstrByWidth(t, room);
                    if (part.isEmpty()) part = t.substring(0, t.offsetByCodePoints(0, 1));
                    cur.add(EmojiText.Seg.text(part, s.color()));
                    w += f.width(part);
                    t = t.substring(part.length());
                    if (!t.isEmpty()) { lines.add(trimEnd(cur)); cur = new ArrayList<>(); w = 0; }
                }
                continue;
            }
            if (w + sw > maxW && !cur.isEmpty()) {
                lines.add(trimEnd(cur));
                cur = new ArrayList<>();
                w = 0;
            }
            cur.add(s);
            w += sw;
        }
        if (!cur.isEmpty() || lines.isEmpty()) lines.add(trimEnd(cur));
        return lines;
    }


    // ---------- cache tata letak (hindari parse + wrap ulang tiap frame) ----------
    private record Key(String text, int color, int width, int mode, int ver, boolean single) {}

    private static final Map<Key, List<List<EmojiText.Seg>>> CACHE =
            new LinkedHashMap<>(256, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<Key, List<List<EmojiText.Seg>>> e) {
                    return size() > 600;
                }
            };

    private static int mode() {
        Config.TikTok t = TikTokHudMod.cfg == null ? null : TikTokHudMod.cfg.tiktok;
        if (t == null) return 0;
        return (t.showEmoji ? 1 : 0) | (clamp(t.stickerSize, 6, 96) << 1) | (clamp(t.emojiSize, 6, 48) << 8);
    }

    /** Hasil bungkus teks; dihitung sekali lalu disimpan selama parameter (lebar, ukuran, emoji) sama. */
    static List<List<EmojiText.Seg>> wrapCached(Font f, String key, int color, int width, Supplier<List<EmojiText.Seg>> segs) {
        Key k = new Key(key, color, width, mode(), ImageCache.version(), false);
        synchronized (CACHE) {
            List<List<EmojiText.Seg>> hit = CACHE.get(k);
            if (hit != null) return hit;
        }
        List<List<EmojiText.Seg>> out = wrap(f, segs.get(), width);
        synchronized (CACHE) { CACHE.put(k, out); }
        return out;
    }

    static List<EmojiText.Seg> singleCached(Font f, String key, int color, int width, Supplier<List<EmojiText.Seg>> segs) {
        return wrapCached(f, "1:" + key, color, width, segs).get(0);
    }

    /** Satu baris saja (dipotong bila kepanjangan). */
    static List<EmojiText.Seg> single(Font f, List<EmojiText.Seg> in, int maxW) {
        return wrap(f, in, maxW).get(0);
    }

    /** Menggambar satu baris; teks dan gambar dirata-tengahkan secara vertikal dalam tinggi barisnya. */
    static void draw(GuiGraphicsExtractor g, Font f, List<EmojiText.Seg> line, int x, int y, int defColor) {
        int h = lineH(line);
        for (EmojiText.Seg s : line) {
            if (s.text() != null) {
                g.text(f, s.text(), x, y + (h - LH) / 2, s.color() != 0 ? s.color() : defColor, true);
                x += f.width(s.text());
            } else if (!ImageCache.failed(s)) {
                int sz = imgSize(s);
                ImageCache.draw(g, s, x, y + (h - sz) / 2, sz);
                x += sz;
            }
        }
    }

    /** Menggambar rata kiri/kanan di dalam area [rx, rx+rw]. */
    static void drawAligned(GuiGraphicsExtractor g, Font f, List<EmojiText.Seg> line, int rx, int rw, int y, int defColor, boolean right) {
        int x = right ? rx + rw - lineWidth(f, line) : rx;
        draw(g, f, line, x, y, defColor);
    }

    static List<EmojiText.Seg> concat(List<EmojiText.Seg> a, List<EmojiText.Seg> b) {
        List<EmojiText.Seg> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }
}
