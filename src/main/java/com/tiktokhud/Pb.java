package com.tiktokhud;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPInputStream;

/** Codec protobuf minimal (tanpa library, tanpa .proto): cukup untuk frame & event TikTok Live. */
final class Pb {
    record Field(int num, int wt, long v, byte[] b) {}

    private Pb() {}

    // ---------------- decode ----------------
    static List<Field> parse(byte[] buf) {
        List<Field> out = new ArrayList<>();
        if (buf == null) return out;
        int p = 0, n = buf.length;
        try {
            while (p < n) {
                long[] r = varint(buf, p);
                long key = r[0];
                p = (int) r[1];
                int wt = (int) (key & 7), num = (int) (key >>> 3);
                switch (wt) {
                    case 0 -> {
                        r = varint(buf, p);
                        p = (int) r[1];
                        out.add(new Field(num, 0, r[0], null));
                    }
                    case 1 -> {
                        long v = 0;
                        for (int i = 0; i < 8; i++) v |= (long) (buf[p + i] & 0xff) << (8 * i);
                        p += 8;
                        out.add(new Field(num, 1, v, null));
                    }
                    case 2 -> {
                        r = varint(buf, p);
                        int len = (int) r[0];
                        p = (int) r[1];
                        if (len < 0 || p + len > n) return out;
                        out.add(new Field(num, 2, 0, Arrays.copyOfRange(buf, p, p + len)));
                        p += len;
                    }
                    case 5 -> {
                        long v = 0;
                        for (int i = 0; i < 4; i++) v |= (long) (buf[p + i] & 0xff) << (8 * i);
                        p += 4;
                        out.add(new Field(num, 5, v, null));
                    }
                    default -> { return out; }
                }
            }
        } catch (RuntimeException ignored) {
            // data terpotong: pakai yang sudah terbaca
        }
        return out;
    }

    private static long[] varint(byte[] b, int p) {
        long v = 0;
        int shift = 0;
        while (true) {
            int c = b[p++] & 0xff;
            v |= (long) (c & 0x7f) << shift;
            if ((c & 0x80) == 0) break;
            shift += 7;
            if (shift > 63) throw new IllegalStateException("varint too long");
        }
        return new long[]{v, p};
    }

    static byte[] bytes(List<Field> f, int num) {
        for (Field x : f) if (x.num() == num && x.wt() == 2) return x.b();
        return null;
    }

    static String str(List<Field> f, int num) {
        byte[] b = bytes(f, num);
        return b == null ? "" : new String(b, StandardCharsets.UTF_8);
    }

    static long num(List<Field> f, int num, long def) {
        for (Field x : f) if (x.num() == num && (x.wt() == 0 || x.wt() == 1 || x.wt() == 5)) return x.v();
        return def;
    }

    static List<Field> sub(List<Field> f, int num) {
        return parse(bytes(f, num));
    }

    static byte[] gunzipIfNeeded(byte[] d) {
        if (d == null || d.length < 2 || (d[0] & 0xff) != 0x1f || (d[1] & 0xff) != 0x8b) return d;
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(d))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] tmp = new byte[8192];
            int n, total = 0;
            while ((n = in.read(tmp)) > 0) {
                total += n;
                if (total > 16 * 1024 * 1024) throw new IllegalStateException("gzip terlalu besar");
                out.write(tmp, 0, n);
            }
            return out.toByteArray();
        } catch (Exception e) {
            return d;
        }
    }

    // ---------------- encode ----------------
    static void writeVarint(ByteArrayOutputStream o, long v) {
        while ((v & ~0x7fL) != 0) {
            o.write((int) ((v & 0x7f) | 0x80));
            v >>>= 7;
        }
        o.write((int) v);
    }

    static void putVarint(ByteArrayOutputStream o, int num, long v) {
        writeVarint(o, ((long) num << 3));
        writeVarint(o, v);
    }

    static void putBytes(ByteArrayOutputStream o, int num, byte[] b) {
        writeVarint(o, ((long) num << 3) | 2);
        writeVarint(o, b.length);
        o.write(b, 0, b.length);
    }

    static void putString(ByteArrayOutputStream o, int num, String s) {
        putBytes(o, num, s.getBytes(StandardCharsets.UTF_8));
    }

    // ---------------- teks & debug ----------------
    static boolean looksLikeText(byte[] b) {
        if (b.length == 0 || b.length > 400) return false;
        String s = new String(b, StandardCharsets.UTF_8);
        if (s.indexOf('\uFFFD') >= 0) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 && c != '\n' && c != '\t') return false;
        }
        return true;
    }

    /** Ringkasan struktur pesan (untuk berkas debug). */
    static String summary(List<Field> f, int depth) {
        StringBuilder sb = new StringBuilder("{");
        for (Field x : f) {
            sb.append(x.num()).append(':');
            if (x.wt() == 2) {
                if (looksLikeText(x.b())) {
                    String t = new String(x.b(), StandardCharsets.UTF_8);
                    sb.append('"').append(t.length() > 60 ? t.substring(0, 60) + "..." : t).append('"');
                } else if (depth > 0 && !parse(x.b()).isEmpty()) {
                    sb.append(summary(parse(x.b()), depth - 1));
                } else {
                    sb.append("bytes[").append(x.b().length).append(']');
                }
            } else {
                sb.append(x.v());
            }
            sb.append(' ');
        }
        return sb.append('}').toString();
    }
}
