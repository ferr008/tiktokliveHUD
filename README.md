# TikTokHUD (Fabric, Minecraft Java 26.3)

Overlay TikTok Live di dalam game. Tekan **K** (panel) / **J** (riwayat chat) -> isi **username** -> Hubungkan (saat kamu LIVE).
Tanpa API key, tanpa Node/CMD, tanpa library TikTok: koneksi langsung ke TikTok lewat
`java.net.http.WebSocket` + decoder protobuf tulisan sendiri (`Pb.java`).

- Koneksi **manual** (tombol Hubungkan), otomatis putus saat game ditutup
- Overlay juga tampil di **menu utama** (bisa dimatikan); di menu utama panel dibuka lewat tombol **TikTokHUD** (pojok kanan atas) atau Mod Menu (opsional)
- Card Stats, Alert, Komentar (nama di atas, teks membungkus), Riwayat; popup atas-tengah; event Join, Follow, Gift, Share, Repost terpisah
- Posisi X/Y, skala, lebar, layer, transparansi, **ketebalan border** per card (slider); rata teks kiri/kanan; 1 item 1 card
- Emoji Unicode ditampilkan sebagai gambar; stiker TikTok (best-effort)
- Hapus log (komentar/alert/riwayat/semua) dan Reset pengaturan
- Suara per event (volume, pitch, jeda) + volume master

## Catatan
- Alur koneksi mengikuti implementasi terbuka PirateTok (0BSD). Tidak resmi: TikTok bisa mengubahnya kapan saja.
- Gambar emoji: [Twemoji](https://github.com/jdecked/twemoji) (c) Twitter, Inc & kontributor, CC-BY 4.0.
  Diunduh sekali dari CDN jsDelivr lalu disimpan di `config/tiktokhud-emoji/`.
- Struktur pesan awal dicatat di `config/tiktokhud-debug.log` untuk diagnosa.

Build: push ke GitHub -> Actions -> artifact `tiktokhud-jar` -> folder mods.
