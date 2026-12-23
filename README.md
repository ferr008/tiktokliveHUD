# TikTokHUD (Fabric, Minecraft Java 26.3)

Overlay TikTok Live di dalam game. Tekan **K** (panel) / **J** (riwayat chat) -> isi **username** -> Hubungkan (saat kamu LIVE).
Tanpa API key, tanpa Node/CMD, tanpa library TikTok: koneksi langsung ke TikTok lewat
`java.net.http` + decoder protobuf tulisan sendiri (`Pb.java`).

- Koneksi **manual** (tombol Hubungkan), otomatis putus saat game ditutup
- Penerimaan chat berlapis: WebSocket **dan** poling HTTP `im/fetch` sebagai cadangan; duplikat dibuang lewat `msgId`.
  Jika WebSocket putus, chat tetap masuk lewat jalur HTTP selama menyambung ulang.
- Overlay juga tampil di **menu utama** (bisa dimatikan); di menu utama panel dibuka lewat tombol **TikTokHUD**
  (pojok kanan atas) atau Mod Menu (opsional)
- Card Stats, Alert, Komentar (nama di atas, teks membungkus), Riwayat; popup atas-tengah; event Join, Follow, Gift, Share, Repost terpisah
- Posisi X/Y, skala, lebar, layer, transparansi, ketebalan border per card (slider); rata teks kiri/kanan; 1 item 1 card
- Emoji Unicode ditampilkan sebagai gambar; stiker/emote fan club TikTok (best-effort) dengan ukuran yang bisa diatur
- Hapus log (komentar/alert/riwayat/semua) dan Reset pengaturan
- Suara per event (volume, pitch, jeda) + volume master

## Diagnosa
Panel tab Umum menampilkan penghitung saat terhubung: pesan, chat, "kosong", "ganda", dan fetch ok/gagal.
`config/tiktokhud-debug.log` mencatat struktur pesan awal (dibatasi 300 baris, bisa memuat nama penonton).

## Catatan
- Alur koneksi mengikuti implementasi terbuka PirateTok (0BSD) dan pengamatan klien lain. Tidak resmi: TikTok bisa mengubahnya kapan saja.
- Gambar emoji: [Twemoji](https://github.com/jdecked/twemoji) (c) Twitter, Inc & kontributor, CC-BY 4.0.
  Diunduh sekali dari CDN jsDelivr lalu disimpan di `config/tiktokhud-emoji/`.

Build: push ke GitHub -> Actions -> artifact `tiktokhud-jar` -> folder mods.
