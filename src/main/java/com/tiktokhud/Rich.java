package com.tiktokhud;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;

/** Tata letak & penggambaran teks yang bercampur emoji/stiker. */
final class Rich {
    private Rich() {}

    static List<EmojiText.Seg> parse(String s, int color) {
        boolean on = TikTokHudMod.cfg == null || TikTokHudMod.cfg.tiktok.showEmoji;
        return EmojiText.parse(s, color, on);
    }

    static int width(Font f, EmojiText.Seg s) {
        if (s.text() != null) return f.width(s.text());
        return ImageCache.failed(s) ? 0 : ImageCache.SIZE;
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

    /** Satu baris saja (dipotong bila kepanjangan). */
    static List<EmojiText.Seg> single(Font f, List<EmojiText.Seg> in, int maxW) {
        return wrap(f, in, maxW).get(0);
    }

    static void draw(GuiGraphicsExtractor g, Font f, List<EmojiText.Seg> line, int x, int y, int defColor) {
        for (EmojiText.Seg s : line) {
            if (s.text() != null) {
                g.text(f, s.text(), x, y, s.color() != 0 ? s.color() : defColor, true);
                x += f.width(s.text());
            } else if (!ImageCache.failed(s)) {
                ImageCache.draw(g, s, x, y - 1);
                x += ImageCache.SIZE;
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
