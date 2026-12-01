# TikTokHUD (Fabric, Minecraft Java 26.3)

Overlay TikTok Live di dalam game. Tekan **K** -> isi **username** -> Hubungkan (saat kamu LIVE).
Tanpa API key, tanpa Node/CMD, tanpa library TikTok: koneksi langsung ke TikTok lewat
`java.net.http.WebSocket` + decoder protobuf tulisan sendiri (`Pb.java`).

- Card Stats (views, likes), Alert (join/follow/gift/share), Komentar (nama di atas, teks membungkus)
- Posisi X/Y, skala, lebar, layer, transparansi per card (slider); rata teks kiri/kanan; 1 item 1 card
- Popup notifikasi atas-tengah, warna border per jenis event
- Suara per event (volume, pitch, jeda) + volume master

Alur koneksi mengikuti implementasi terbuka PirateTok (0BSD). Ini tidak resmi: TikTok bisa mengubahnya kapan saja.
Struktur pesan awal dicatat di `config/tiktokhud-debug.log` untuk diagnosa.

Build: push ke GitHub -> Actions -> artifact `tiktokhud-jar` -> folder mods.
