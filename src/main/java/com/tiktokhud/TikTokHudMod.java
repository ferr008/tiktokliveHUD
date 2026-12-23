package com.tiktokhud;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

public class TikTokHudMod implements ClientModInitializer {
    public static final String ID = "tiktokhud";
    public static Config cfg;
    private static KeyMapping tiktokKey, logKey;

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(ID, path);
    }

    public static void saveConfig() {
        if (cfg != null) cfg.save();
    }

    @Override
    public void onInitializeClient() {
        cfg = Config.load();

        KeyMapping.Category cat = KeyMapping.Category.register(id("main"));
        tiktokKey = KeyMappingHelper.registerKeyMapping(
                new KeyMapping("key.tiktokhud.tiktok", InputConstants.Type.KEYBOARD, InputConstants.KEY_K, cat));
        logKey = KeyMappingHelper.registerKeyMapping(
                new KeyMapping("key.tiktokhud.log", InputConstants.Type.KEYBOARD, InputConstants.KEY_J, cat));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (tiktokKey.consumeClick()) client.gui.setScreen(new TikTokScreen(client.gui.screen()));
            while (logKey.consumeClick()) client.gui.setScreen(new ChatLogScreen(client.gui.screen()));
        });

        // Overlay saat bermain
        HudElementRegistry.addLast(id("overlay"), HudRenderer::render);

        // Overlay di menu utama & layar lain sebelum masuk dunia
        ScreenEvents.BEFORE_INIT.register((client, screen, scaledWidth, scaledHeight) ->
                ScreenEvents.afterExtract(screen).register((s, graphics, mouseX, mouseY, tickProgress) -> {
                    if (cfg.tiktok.showOnMenu && Minecraft.getInstance().level == null) HudRenderer.renderAll(graphics);
                }));

        // Tombol "TikTokHUD" di pojok kanan atas menu utama (tombol K hanya bekerja saat bermain)
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (screen instanceof TitleScreen) {
                Screens.getWidgets(screen).add(Button.builder(Component.literal("TikTokHUD"),
                        b -> client.gui.setScreen(new TikTokScreen(screen)))
                        .bounds(screen.width - 84, 6, 78, 20).build());
            }
        });

        // Koneksi tidak otomatis: pastikan terputus saat game ditutup
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> TikTokBridge.disconnect());

        TikTokBridge.start();
    }

    private static final java.util.Map<String, Long> lastPlay = new java.util.HashMap<>();

    /** Mainkan suara untuk event TikTok (comment/gift/follow/share/repost/join/like). */
    public static void playEvent(String type) {
        Config.TikTok t = cfg.tiktok;
        if (!t.soundMaster) return;
        Config.SoundCfg s = t.sounds.get(type);
        if (s == null || !s.enabled) return;
        long now = System.currentTimeMillis();
        synchronized (lastPlay) {
            Long last = lastPlay.get(type);
            if (last != null && now - last < (long) (s.cooldownSec * 1000)) return;
            lastPlay.put(type, now);
        }
        playSound(s);
    }

    /** Mainkan satu pengaturan suara (dipakai juga oleh tombol Tes). Volume dikali volume master. */
    public static void playSound(Config.SoundCfg s) {
        Minecraft mc = Minecraft.getInstance();
        float vol = Math.max(0f, Math.min(1f, s.volume * cfg.tiktok.soundVolume));
        float pitch = Math.max(0.5f, Math.min(2f, s.pitch));
        mc.execute(() -> {
            try {
                SoundEvent ev = SoundEvent.createVariableRangeEvent(Identifier.parse(s.id));
                mc.getSoundManager().play(SimpleSoundInstance.forUI(ev, pitch, vol));
            } catch (Exception ignored) {}
        });
    }
}
