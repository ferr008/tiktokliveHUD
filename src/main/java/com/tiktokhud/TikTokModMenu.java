package com.tiktokhud;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** Menampilkan tombol konfigurasi di daftar mod (butuh Mod Menu; tidak wajib untuk menjalankan mod). */
public class TikTokModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return parent -> new TikTokScreen(parent);
    }
}
