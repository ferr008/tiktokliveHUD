package com.tiktokhud;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Memuat gambar emoji (Twemoji, CC-BY 4.0) dan stiker TikTok secara asinkron lalu menggambarnya sebagai tekstur kecil.
 * Emoji diunduh sekali dari CDN lalu disimpan di config/tiktokhud-emoji/.
 */
final class ImageCache {
    private static final int TEX_EMOJI = 36;    // resolusi tekstur emoji
    private static final int TEX_STICKER = 96;  // resolusi tekstur stiker (agar tetap tajam saat dibesarkan)
    private static final String TWEMOJI = "https://cdn.jsdelivr.net/gh/jdecked/twemoji@latest/assets/72x72/";

    /** Batas jumlah tekstur di memori; yang paling lama tak dipakai dibuang & dibebaskan dari GPU. */
    private static final int MAX_TEXTURES = 300;
    private static final Map<String, Identifier> READY = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true));
    private static final Map<String, String> KEYS = new ConcurrentHashMap<>();
    private static volatile int version = 0;
    private static final Set<String> LOADING = ConcurrentHashMap.newKeySet();
    private static final Set<String> FAILED = ConcurrentHashMap.newKeySet();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "tiktokhud-img");
        t.setDaemon(true);
        return t;
    });
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private ImageCache() {}

    /** Naik setiap ada gambar yang gagal dimuat; dipakai agar cache tata letak dihitung ulang. */
    static int version() { return version; }

    private static void markFailed(String key) {
        if (FAILED.size() > 2000) FAILED.clear();
        markFailed(key);
        version++;
    }

    /** Kunci cache. Dimemoisasi (tanpa SHA-1 tiap frame); query URL dibuang agar URL bertanda tangan yang sama tidak dimuat berulang. */
    private static String keyOf(EmojiText.Seg s) {
        if (KEYS.size() > 2000) KEYS.clear();
        if (s.emoji() != null) return KEYS.computeIfAbsent(s.emoji(), k -> "e/" + k);
        return KEYS.computeIfAbsent(s.image(), u -> {
            int q = u.indexOf('?');
            return "u/" + sha1(q < 0 ? u : u.substring(0, q));
        });
    }

    static boolean failed(EmojiText.Seg s) { return FAILED.contains(keyOf(s)); }

    /** Gambar jika sudah siap; kalau belum, mulai memuat. */
    static void draw(GuiGraphicsExtractor g, EmojiText.Seg s, int x, int y, int size) {
        String key = keyOf(s);
        Identifier id = READY.get(key);
        if (id != null) {
            int tex = s.emoji() != null ? TEX_EMOJI : TEX_STICKER;
            // x, y, u, v, width, height, regionWidth, regionHeight, textureWidth, textureHeight
            g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0, 0, size, size, tex, tex, tex, tex);
            return;
        }
        if (FAILED.contains(key) || !LOADING.add(key)) return;
        POOL.submit(() -> load(key, s));
    }

    private static void load(String key, EmojiText.Seg s) {
        try {
            BufferedImage src = null;
            if (s.emoji() != null) {
                byte[] raw = emojiBytes(s.emoji());
                src = raw == null ? null : ImageIO.read(new ByteArrayInputStream(raw));
            } else {
                // Java tidak bisa membaca WebP: coba URL asli, lalu varian PNG/JPEG
                String u = s.image();
                String[] variants = {u, u.replace(".webp", ".png"), u.replace("webp", "png"), u.replace(".webp", ".jpeg")};
                for (String v : variants) {
                    try {
                        byte[] raw = download(v);
                        src = raw == null ? null : ImageIO.read(new ByteArrayInputStream(raw));
                    } catch (Exception ignored) {
                        src = null;
                    }
                    if (src != null) break;
                }
            }
            if (src == null) {
                markFailed(key);
                TikTokBridge.debug("gambar gagal didecode: " + key);
                return;
            }
            final int TEX = s.emoji() != null ? TEX_EMOJI : TEX_STICKER;
            // skala ke kotak TEX x TEX (menjaga rasio), rata tengah
            double k = Math.min((double) TEX / src.getWidth(), (double) TEX / src.getHeight());
            int w = Math.max(1, (int) Math.round(src.getWidth() * k)), h = Math.max(1, (int) Math.round(src.getHeight() * k));
            Image scaled = src.getScaledInstance(w, h, Image.SCALE_AREA_AVERAGING);
            BufferedImage dst = new BufferedImage(TEX, TEX, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2 = dst.createGraphics();
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.drawImage(scaled, (TEX - w) / 2, (TEX - h) / 2, null);
            g2.dispose();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            ImageIO.write(dst, "png", bos);
            byte[] png = bos.toByteArray();

            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                try {
                    NativeImage img = NativeImage.read(new ByteArrayInputStream(png));
                    Identifier id = TikTokHudMod.id("img/" + key);
                    mc.getTextureManager().register(id, new DynamicTexture(() -> "tiktokhud " + key, img));
                    READY.put(key, id);
                    synchronized (READY) {
                        Iterator<Map.Entry<String, Identifier>> it = READY.entrySet().iterator();
                        while (READY.size() > MAX_TEXTURES && it.hasNext()) {
                            Map.Entry<String, Identifier> eldest = it.next();
                            it.remove();
                            mc.getTextureManager().release(eldest.getValue());
                            LOADING.remove(eldest.getKey());   // boleh dimuat lagi bila muncul lagi
                        }
                    }
                } catch (Throwable t) {
                    markFailed(key);
                    TikTokBridge.debug("registrasi tekstur gagal " + key + ": " + t);
                }
            });
        } catch (Throwable t) {
            markFailed(key);
            TikTokBridge.debug("gambar gagal " + key + ": " + t);
        }
    }

    private static byte[] emojiBytes(String name) throws Exception {
        Path dir = FabricLoader.getInstance().getConfigDir().resolve("tiktokhud-emoji");
        Path file = dir.resolve(name + ".png");
        if (Files.exists(file)) return Files.readAllBytes(file);
        byte[] b = download(TWEMOJI + name + ".png");
        if (b != null) {
            Files.createDirectories(dir);
            Files.write(file, b);
        }
        return b;
    }

    /** Minta PNG/JPEG/GIF (tanpa WebP, karena Java tidak bisa mendecode WebP). */
    private static byte[] download(String url) throws Exception {
        HttpRequest rq = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("User-Agent", "Mozilla/5.0 TikTokHUD")
                .header("Accept", "image/png,image/jpeg,image/gif;q=0.9,*/*;q=0.1")
                .GET().build();
        HttpResponse<byte[]> r = HTTP.send(rq, HttpResponse.BodyHandlers.ofByteArray());
        return r.statusCode() == 200 ? r.body() : null;
    }

    private static String sha1(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }
}
