package com.tiktokhud;

import java.util.ArrayList;
import java.util.List;

/** Memecah teks komentar menjadi potongan teks / emoji Unicode / gambar stiker. Tanpa dependensi Minecraft. */
final class EmojiText {
    /** Tepat satu dari text/emoji/image yang tidak null. color 0 = pakai warna bawaan. */
    record Seg(String text, String emoji, String image, int color) {
        static Seg text(String t, int color) { return new Seg(t, null, null, color); }
        static Seg emoji(String key, int color) { return new Seg(null, key, null, color); }
        static Seg image(String url, int color) { return new Seg(null, null, url, color); }
    }

    private EmojiText() {}

    /** Pembatas stiker: "\u0001url\u0001" di dalam teks. */
    static String stickerMarker(String url) { return "\u0001" + url + "\u0001"; }

    static List<Seg> parse(String s, int color, boolean emojiOn) {
        List<Seg> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        int[] cps = s.codePoints().toArray();
        StringBuilder cur = new StringBuilder();
        int i = 0;
        while (i < cps.length) {
            int cp = cps[i];
            if (cp == 1) {
                int j = i + 1;
                StringBuilder u = new StringBuilder();
                while (j < cps.length && cps[j] != 1) { u.appendCodePoint(cps[j]); j++; }
                flush(out, cur, color);
                if (u.length() > 0) out.add(Seg.image(u.toString(), color));
                i = j + 1;
                continue;
            }
            int n = emojiOn ? emojiLen(cps, i) : 0;
            if (n > 0) {
                flush(out, cur, color);
                out.add(Seg.emoji(twemojiName(cps, i, n), color));
                i += n;
                continue;
            }
            cur.appendCodePoint(cp);
            i++;
            if (cp == ' ') flush(out, cur, color);
        }
        flush(out, cur, color);
        return out;
    }

    private static void flush(List<Seg> out, StringBuilder cur, int color) {
        if (cur.length() > 0) {
            out.add(Seg.text(cur.toString(), color));
            cur.setLength(0);
        }
    }

    // ---------- deteksi emoji ----------
    private static boolean isRegional(int c) { return c >= 0x1F1E6 && c <= 0x1F1FF; }

    /** Emoji yang tampil sebagai emoji walau tanpa U+FE0F. */
    private static boolean isDefaultEmoji(int c) {
        if (c >= 0x1F000) return true;                  // bidang suplementer (mayoritas emoji)
        return c == 0x231A || c == 0x231B || (c >= 0x23E9 && c <= 0x23EC) || c == 0x23F0 || c == 0x23F3
                || c == 0x25FD || c == 0x25FE || c == 0x2614 || c == 0x2615 || (c >= 0x2648 && c <= 0x2653)
                || c == 0x267F || c == 0x2693 || c == 0x26A1 || c == 0x26AA || c == 0x26AB || c == 0x26BD
                || c == 0x26BE || c == 0x26C4 || c == 0x26C5 || c == 0x26CE || c == 0x26D4 || c == 0x26EA
                || c == 0x26F2 || c == 0x26F3 || c == 0x26F5 || c == 0x26FA || c == 0x26FD || c == 0x2705
                || c == 0x270A || c == 0x270B || c == 0x2728 || c == 0x274C || c == 0x274E
                || (c >= 0x2753 && c <= 0x2755) || c == 0x2757 || (c >= 0x2795 && c <= 0x2797) || c == 0x27B0
                || c == 0x27BF || c == 0x2B1B || c == 0x2B1C || c == 0x2B50 || c == 0x2B55;
    }

    /** Simbol BMP umum yang menjadi emoji bila diikuti U+FE0F. */
    private static boolean isSymbolBase(int c) {
        return (c >= 0x2190 && c <= 0x21FF) || (c >= 0x2300 && c <= 0x23FF) || (c >= 0x2460 && c <= 0x24FF)
                || (c >= 0x25A0 && c <= 0x25FF) || (c >= 0x2600 && c <= 0x27BF) || (c >= 0x2900 && c <= 0x297F)
                || (c >= 0x2B00 && c <= 0x2BFF) || c == 0x00A9 || c == 0x00AE || c == 0x203C || c == 0x2049
                || c == 0x2122 || c == 0x2139 || c == 0x3030 || c == 0x303D || c == 0x3297 || c == 0x3299;
    }

    /** Berapa banyak codepoint (mulai dari i) yang membentuk satu emoji; 0 jika bukan emoji. */
    static int emojiLen(int[] cps, int i) {
        int len = cps.length, cp = cps[i];
        if (isRegional(cp)) return (i + 1 < len && isRegional(cps[i + 1])) ? 2 : 0;       // bendera
        if ((cp >= '0' && cp <= '9') || cp == '#' || cp == '*') {                         // keycap
            if (i + 2 < len && cps[i + 1] == 0xFE0F && cps[i + 2] == 0x20E3) return 3;
            if (i + 1 < len && cps[i + 1] == 0x20E3) return 2;
            return 0;
        }
        boolean hasVs = i + 1 < len && cps[i + 1] == 0xFE0F;
        if (!(isDefaultEmoji(cp) || (isSymbolBase(cp) && hasVs))) return 0;
        int j = i + 1;
        while (j < len) {
            int c = cps[j];
            if (c == 0xFE0F || c == 0x20E3 || (c >= 0x1F3FB && c <= 0x1F3FF) || (c >= 0xE0020 && c <= 0xE007F)) {
                j++;
            } else if (c == 0x200D && j + 1 < len && (cps[j + 1] >= 0x1F000 || (cps[j + 1] >= 0x2600 && cps[j + 1] <= 0x27BF)
                    || (cps[j + 1] >= 0x2B00 && cps[j + 1] <= 0x2BFF))) {
                j += 2;
            } else {
                break;
            }
        }
        return j - i;
    }

    /** Nama berkas Twemoji: codepoint heksadesimal dipisah '-', U+FE0F dibuang kecuali pada urutan ZWJ. */
    static String twemojiName(int[] cps, int i, int n) {
        boolean zwj = false;
        for (int k = i; k < i + n; k++) if (cps[k] == 0x200D) zwj = true;
        StringBuilder sb = new StringBuilder();
        for (int k = i; k < i + n; k++) {
            if (!zwj && cps[k] == 0xFE0F) continue;
            if (sb.length() > 0) sb.append('-');
            sb.append(Integer.toHexString(cps[k]));
        }
        return sb.toString();
    }
}
