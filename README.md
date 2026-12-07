# PathGenerator (Minecraft 26.1.2 Fabric Client-Side)

Mod client-side ringan untuk membuat hologram panduan **Natural Path**, **Curve**, **Circle**, dan **Square** tanpa butuh plugin server.

## Kontrol Utama
- **G**: Hidup/Matikan Mod (ON/OFF)
- **H**: Buka GUI Konfigurasi & Preset
- **Z**: Undo Poin Terakhir
- **Sneak + Klik Kiri (Gold Nugget)**: Set Poin 1 (mulai bentuk baru)
- **Sneak + Klik Kanan (Gold Nugget)**: Tambah Poin 2, 3, 4...

## Cara Build Jadi `.jar`
### Opsi 1 (Tanpa Install Java — Pakai GitHub Actions)
1. Upload isi folder ini ke repository GitHub kamu.
2. Buka tab **Actions** -> tunggu workflow `build` selesai (~2 menit).
3. Download file `.jar` dari bagian **Artifacts**.

### Opsi 2 (Lokal di Windows)
1. Pastikan **Java 25 (JDK 25)** sudah terpasang.
2. Buka CMD di folder ini lalu jalankan:
   ```cmd
   gradlew.bat build
   ```
3. Ambil file `.jar` hasil build di `build/libs/pathgenerator-1.0.0.jar` dan masukkan ke `.minecraft/mods`.
