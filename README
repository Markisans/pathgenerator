# PathGenerator

**PathGenerator** adalah mod panduan hologram *client-side* untuk **Minecraft Java 26.1.2 (Fabric)** yang memudahkan kamu membuat jalan alami (*natural path*), kurva, lingkaran, dan persegi secara presisi hanya dengan menentukan titik koordinat di dalam game.

Mod ini bekerja **100% di sisi client**, tidak memerlukan pemasangan di server, dan aman digunakan saat bermain di server *multiplayer* karena murni menampilkan panduan visual tanpa mengubah pergerakan atau memasang blok secara otomatis.

---

## Cara Pemasangan

1. Pastikan kamu menggunakan **Minecraft Java 26.1.2** dengan **Fabric Loader** (minimal versi `0.19.0`) dan **Fabric API 26.1.2**.  
2. Pindahkan file `pathgenerator-1.0.0.jar` ke dalam folder `.minecraft/mods`.  
3. Jalankan game seperti biasa.

---

## Kontrol Dasar & Indikator Layar

Siapkan **Gold Nugget** di tangan utama (*main hand*) untuk menandai titik. Semua tombol pintas (*keybind*) dapat diubah melalui menu **Options → Controls → Key Binds** pada kategori **PathGenerator**.

| Kontrol / Tombol | Fungsi |
| :---- | :---- |
| **`G`** | Menghidupkan / mematikan mod (**ON / OFF**). |
| **`H`** | Membuka menu **GUI PathGenerator** (game tetap berjalan). |
| **`Z`** | **Undo** — menghapus titik terakhir yang ditandai. |
| **Sneak \+ Klik Kiri** *(Gold Nugget)* | Menandai **Poin 1** (penanda warna emas) sekaligus memulai bentuk baru. |
| **Sneak \+ Klik Kanan** *(Gold Nugget)* | Menambah **Poin 2, 3, 4, dan seterusnya** (penanda warna hijau). |

### Indikator HUD di Atas Hotbar

Saat mod aktif, bar status ringkas akan muncul tepat di atas hotbar:

> `PathGen: ON | Natural Path | W:3 | Poin:2 | Sisa:41 blok`

Bar ini menampilkan status mod, bentuk aktif, lebar jalur (`W`), jumlah titik yang dipasang, dan jumlah blok yang masih tersisa untuk dibangun. Saat mod dimatikan (`G`), notifikasi `PathGen: OFF` muncul sementara lalu menghilang agar layar tetap bersih.

---

## 4 Mode Bentuk Hologram

Titik yang sudah kamu tentukan **tidak akan terhapus** saat kamu mengganti bentuk atau mengubah pengaturan di GUI. Hologram akan langsung menyesuaikan secara *real-time*.

### 1\. Natural Path (Jalan Alami)

Dirancang untuk membuat jalan setapak organik yang tidak terlihat kaku.

* **2 Poin:** Membuat jalur melengkung ke samping sesuai nilai **Lengkung** (angka positif berbelok ke satu sisi, angka negatif ke sisi sebaliknya).  
* **3+ Poin:** Tambahkan Poin 3, 4, dan seterusnya untuk membentuk jalur berliku halus mengikuti seluruh titik.  
* **Kustomisasi:** Atur **Lebar (1–9 blok)**, tingkat ketidakrataan tepi (**Natural 0%–100%**), dan tombol **Acak Pola (Seed)** untuk mencari variasi bentuk tepi jalan yang paling pas.

### 2\. Curve (Kurva / Jembatan)

Dirancang untuk jalur melengkung yang rapi dan konsisten.

* **2 Poin:** Membuat kurva halus mendatar ke kiri atau kanan sesuai nilai **Lengkung**.  
* **3+ Poin:** Membuat kurva 3D bebas melewati seluruh titik. Cocok untuk membuat jembatan melengkung atau gapura dengan mematikan opsi **Ikuti Tanah**.

### 3\. Circle (Lingkaran)

* **Poin 1** berfungsi sebagai titik pusat lingkaran, dan **Poin 2** sebagai titik tepi (menentukan jari-jari).  
* Klik kanan lagi di tempat lain akan langsung menggeser Poin 2 untuk memperbesar atau memperkecil lingkaran.  
* Mendukung mode **Kosong (*Hollow*)** dengan ketebalan tepi yang bisa diatur lewat **Lebar**, atau mode **Penuh (*Filled*)**.

### 4\. Square (Persegi / Persegi Panjang)

* **Poin 1** dan **Poin 2** menentukan dua sudut yang saling berseberangan.  
* Mendukung mode **Kosong (*Hollow*)** dengan ketebalan dinding yang bisa diatur lewat **Lebar**, atau mode **Penuh (*Filled*)**.

---

## Panduan Menu GUI (Tekan `H`)

* **Status Mod:** Menyalakan atau mematikan mod langsung dari menu.  
* **Bentuk:** Mengganti mode antara *Natural Path*, *Curve*, *Circle*, dan *Square*.  
* **Posisi Hologram:**  
  * **Nempel Blok (Default):** Hologram kaca transparan membungkus langsung blok permukaan tanah. Sangat cocok untuk menggali atau mengganti blok tanah menjadi jalan (*dirt path*, *cobblestone*, *gravel*, dll.).  
  * **Di Atas (+1Y):** Hologram muncul tepat 1 blok di atas permukaan tanah. Cocok untuk membangun tembok, pagar, atau struktur di atas tanah.  
* **Ikuti Tanah (ON / OFF):**  
  * **ON:** Hologram otomatis naik-turun mengikuti kontur bukit dan lembah, serta mengabaikan rumput liar, bunga, daun, dan batang pohon.  
  * **OFF:** Hologram tetap lurus/melayang sesuai ketinggian titik (ideal untuk jembatan atau bangunan di udara).  
* **Lebar (1–9):** Mengatur lebar jalur atau ketebalan garis tepi untuk *Circle* dan *Square*.  
* **Lengkung (-25 s/d \+25):** Mengatur tingkat dan arah kelengkungan pada mode *Natural Path* dan *Curve* (2 poin).  
* **Natural (0%–100%) & Acak Pola (Seed):** Mengatur variasi tepi organik khusus pada mode *Natural Path*.  
* **Isian (Kosong / Penuh):** Memilih bentuk rangka pinggir saja atau terisi penuh khusus untuk *Circle* dan *Square*.  
* **Auto-Hide Blok (ON / OFF):**  
  * Pada mode **Nempel Blok**, hologram otomatis hilang satu per satu begitu kamu mengubah atau mengganti blok tanah aslinya (misalnya mencangkul rumput atau menimpa dengan batu).  
  * Pada mode **Di Atas (+1Y)**, hologram otomatis hilang begitu kamu menaruh blok di posisi tersebut.  
  * Angka **Sisa blok** di atas hotbar akan ikut berkurang secara otomatis.  
* **Warna:** Mengganti warna hologram (**Cyan, Emerald, Gold, Magenta, White**) agar tetap kontras dan mudah dilihat di berbagai bioma maupun saat malam hari.  
* **Undo Poin & Hapus Semua:** Menghapus titik terakhir atau membersihkan seluruh titik dan hologram.  
* **Simpan Preset & Muat Preset:** Menyimpan seluruh titik koordinat dan pengaturan aktif ke file lokal (`.minecraft/config/pathgenerator/preset.json`). Kamu bisa keluar dari game dan melanjutkan proyek di lain waktu tanpa perlu menandai ulang.

---

## Perintah Chat Lokal

Seluruh perintah berikut diproses secara lokal di sisi *client* dan tidak akan terkirim ke chat publik server:

| Perintah | Fungsi |
| :---- | :---- |
| `/pathgen gui` | Membuka menu GUI PathGenerator. |
| `/pathgen toggle` | Menghidupkan atau mematikan mod. |
| `/pathgen pos` | Menandai titik tepat di posisi berdiri (berguna saat terbang). |
| \`/pathgen mode \<natural\_path | curve |
| `/pathgen undo` | Menghapus titik terakhir. |
| `/pathgen clear` | Menghapus seluruh titik dan hologram. |
| `/pathgen save` | Menyimpan titik dan pengaturan saat ini ke preset. |
| `/pathgen load` | Memuat kembali preset yang tersimpan. |

---

## Tips Penggunaan Cepat

1. **Membuat Jalan Setapak di Bukit:** Pilih **Natural Path**, pastikan **Posisi: Nempel Blok** dan **Ikuti Tanah: ON**, lalu nyalakan **Auto-Hide Blok**. Tandai titik awal dan akhir dengan *Gold Nugget*, lalu tinggal cangkul atau ganti blok yang tertutup hologram sampai angka sisa blok menjadi `0`.  
2. **Membuat Jembatan Melengkung:** Pilih **Curve**, ubah **Ikuti Tanah: OFF** dan **Posisi: Di Atas (+1Y)**. Tandai Poin 1 di tepi awal, Poin 2 di tengah jembatan (lebih tinggi), dan Poin 3 di tepi seberang.  
3. **Ganti Warna di Bioma Salju / Gurun:** Jika warna *Cyan* kurang kontras di salju atau pasir, tekan `H` dan ganti **Warna** ke *Magenta* atau *Gold*.
