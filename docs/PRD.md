# Product Requirements Document (PRD): FerroFiles

**Versi Dokumen:** 1.0  
**Tanggal:** 12 Desember 2026  
**Status:** Draft Final untuk Review  
**Platform Target:** Android (Minimum SDK: API 26 / Android 8.0, Target SDK: API 35 / Android 15)  
**Bahasa Utama UI:** Bahasa Indonesia & English  

---

## 1. Ringkasan Eksekutif & Pernyataan Masalah (Product Overview & Problem Statement)

### 1.1 Latar Belakang
Perangkat Android modern kini umum dibekali penyimpanan internal 256 GB hingga 1 TB serta ratusan aplikasi yang terus memproduksi file (terutama WhatsApp, Telegram, kamera resolusi tinggi, screenshot, dan unduhan). Pengguna aktif sering kali memiliki **50.000 hingga 500.000+ file dan media** di perangkatnya.

Pada skala tersebut, aplikasi File Manager bawaan, aplikasi Galeri standar, maupun *system file picker* Android mengalami degradasi performa yang parah:
1. **Stutter & Lag saat Scrolling:** Rendering daftar file atau grid foto tersendat karena decoding thumbnail dilakukan secara sinkron atau tidak di-cache dengan efisien.
2. **Pemindaian Media Lambat (MediaStore Bottleneck):** Banyak aplikasi bergantung penuh pada `MediaStore` melalui `ContentResolver` dan Binder IPC. Ketika ratusan ribu file baru masuk (misalnya dari backup WhatsApp atau folder DCIM), `MediaScanner` Android sering tertinggal, lambat merespons query, atau bahkan membuat UI *freeze* (ANR).
3. **Pencarian File yang Menyiksa:** Mencari satu dokumen PDF atau foto lama di antara ribuan folder memakan waktu puluhan detik hingga menit karena traversal direktori dilakukan per-layer di layer Java/Kotlin tanpa indeks lokal yang cepat.
4. **Picker Attachment WhatsApp Lambat:** Saat pengguna ingin mengirim dokumen atau media lama lewat WhatsApp, *system picker* bawaan sering kali lambat memuat daftar file, tidak mendukung pencarian instan lintas folder, dan miskin fitur sortir/filter.

### 1.2 Visi Produk
**FerroFiles** adalah aplikasi **File Explorer, Gallery, dan Built-in Media Player** untuk Android yang ditenagai oleh **Rust Core Engine**. FerroFiles dirancang untuk mengembalikan kecepatan instan (*snappy, zero-lag experience*) pada perangkat Android dengan puluhan hingga ratusan ribu file, sekaligus menyediakan **WhatsApp Bridge / Fast Attachment Picker** agar pengguna bisa mencari dan melampirkan file/media dalam hitungan milidetik.

### 1.3 Target Pengguna (User Personas)
1. **Power User & Kolektor Media:** Pengguna dengan >100.000 foto/video/file yang membutuhkan browsing cepat, pencarian instan, dan pembersihan file duplikat/besar.
2. **Pengguna Berat WhatsApp & Pebisnis Online:** Pengguna yang setiap hari menerima dan mengirim ratusan gambar, video, dan dokumen katalog/invoice via WhatsApp dan membutuhkan akses lampiran super cepat.
3. **Kreator Konten & Fotografer Mobile:** Pengguna yang sering mengelola file RAW/JPEG/MP4 berukuran besar, membutuhkan preview video/audio bawaan yang solid tanpa harus berpindah-pindah aplikasi.

### 1.4 Metrik Keberhasilan (Success Metrics)
- **Cold Start ke Konten Pertama:** < 400 ms.
- **Initial Full Scan (100.000 file, `MANAGE_EXTERNAL_STORAGE`):** < 5 detik.
- **Incremental Scan (perubahan harian):** < 300 ms.
- **Latensi Pencarian (FTS5/Index across 200k files):** < 50 ms.
- **Frame Rate Gallery & Explorer:** Stabil 60 fps (atau 120 fps pada layar 120Hz) dengan *dropped frames* < 1%.

---

## 2. Rust Core Engine & Ultra-Fast Media Scanning

Inti keunggulan FerroFiles terletak pada pemisahan tegas antara **UI Layer (Kotlin + Jetpack Compose)** dan **Core Engine (Rust)** yang dikompilasi ke native library (`libferrofiles_core.so`).

### 2.1 Mengapa Rust Engine Jauh Lebih Cepat dari Galeri/Picker Bawaan?

| Aspek | Stock Android Gallery / File Picker | FerroFiles Rust Core Engine |
| :--- | :--- | :--- |
| **Akses Filesystem** | Melalui `ContentResolver` / `DocumentFile` -> Binder IPC per item (overhead tinggi). | Syscall POSIX langsung (`getdents64` / `statx` via `std::fs` & `jwalk`) ketika `MANAGE_EXTERNAL_STORAGE` aktif; 0 overhead Binder per file. |
| **Eksekusi Traversal** | Single-threaded atau thread pool terbatas di JVM dengan alokasi objek `File`/`Cursor` besar (memicu GC pause). | **Work-stealing parallel traversal** (`rayon` + `jwalk`) di semua core CPU tanpa Garbage Collector. |
| **Indexing & Pencarian** | Query `MediaStore` SQLite sistem yang penuh contention dari aplikasi lain, tanpa FTS5 yang optimal untuk path/nama file. | Dedicated **SQLite WAL + FTS5** lokal milik FerroFiles + in-memory prefix cache untuk pencarian < 50 ms. |
| **Rescan / Sinkronisasi** | Sering memicu rescan lambat atau gagal mendeteksi file `.nomedia`/non-media secara cepat. | **Incremental Indexing** berbasis perbandingan `(inode, mtime, size)` + `inotify` watcher untuk delta update real-time. |
| **Thumbnail Pipeline** | Decode bitmap di JVM heap (rawan OOM/GC) dan cache terbatas. | Decode paralel di Rust (SIMD `fast_image_resize` + `zune-jpeg` / `image` / `libwebp`) dengan disk cache content-addressed & LRU. |

### 2.2 Arsitektur Scanning & Indexing
1. **Parallel Directory Traversal:**
   - Menggunakan crate `jwalk` (berbasis `rayon`) untuk melakukan traversal direktori secara paralel.
   - Secara default mengabaikan direktori sistem yang tidak relevan (`/proc`, `/sys`, `/dev`, serta opsi filter `Android/data` & `Android/obb` kecuali diminta).
   - **Keamanan Traversal (Edge Cases):** Menonaktifkan *symlink following* (`follow_links(false)`) dan melacak pasangan `(dev, ino)` untuk mencegah *infinite symlink loop*, serta menangani file **0-byte atau corrupt/unreadable** secara *graceful* (tetap diindeks dengan ukuran 0B tanpa men-trigger crash pada thumbnail decoder).
2. **Incremental Indexing & Migrasi Database:**
   - Setiap direktori menyimpan `dir_mtime`. Pada scan berikutnya, jika `dir_mtime` tidak berubah, seluruh sub-tree direktori tersebut dapat dilewati (*skip*) kecuali ada perubahan terdeteksi.
   - Setiap entry file menyimpan metadata ringkas: `id`, `parent_id`, `name`, `path`, `size`, `mtime`, `inode`, `mime_category`, `width`, `height`, `duration_ms`, `is_hidden`.
   - Perubahan real-time saat aplikasi terbuka dipantau melalui Linux `inotify` (`notify` crate) untuk direktori aktif (misalnya `DCIM/Camera`, `Downloads`, `WhatsApp Media`).
   - **Database Versioning:** Skema SQLite lokal dikelola menggunakan `PRAGMA user_version` dan skrip migrasi terstruktur (*forward-only transactional migrations*) agar pembaruan versi aplikasi tidak merusak indeks maupun riwayat Trash pengguna.
3. **Thumbnail Caching & Fast Decoding:**
   - **2-Tier Cache:**
     - *L1 Memory Cache:* LRU cache di Kotlin/Native untuk bitmap yang sedang tampil di viewport + buffer ±2 layar.
     - *L2 Disk Cache:* File thumbnail berformat **WebP** (lossy quality 75-80, ukuran target 256×256 atau 360×360 px) disimpan dengan key hash `(path_hash + mtime + size)` di `cacheDir/thumbs/` dengan batas ukuran yang dapat diatur pengguna (default 512 MB, auto-evict LRU).
   - **Pembatalan Tugas (Task Cancellation):** Saat pengguna melakukan *fling scroll* cepat, permintaan decode untuk item yang sudah keluar dari viewport langsung dibatalkan via *cancellation token* di Rust thread pool sehingga CPU tidak terbuang.
   - **Video Thumbnail:** Ekstraksi keyframe cepat menggunakan FFmpeg (`ffmpeg-next` ringan / *demux-only* seek ke keyframe pertama) atau fallback ke Android `MediaMetadataRetriever` melalui callback JNI bila codec hardware diperlukan.

### 2.3 Strategi Storage Permission, Build Flavor & Edge Cases Android 13–15
FerroFiles harus mematuhi aturan Android modern (Android 11–15) dengan strategi dua jalur serta pemisahan *build flavor*:
1. **Strategi Build Flavor (`full` vs `play`):**
   - **Flavor `full` (GitHub / Sideload / F-Droid):** Mengaktifkan deklarasi `MANAGE_EXTERNAL_STORAGE` penuh untuk membuka akses direktori langsung via POSIX syscalls di Rust Core.
   - **Flavor `play` (Google Play Store):** Apabila kebijakan Google Play membatasi izin `MANAGE_EXTERNAL_STORAGE` untuk aplikasi dengan fungsi galeri/picker, flavor `play` otomatis menggunakan jalur fallback `MediaStore` + Storage Access Framework (SAF) tanpa melanggar kebijakan toko aplikasi.
2. **Jalur Turbo (`MANAGE_EXTERNAL_STORAGE` / All Files Access):**
   - Diminta secara eksplisit dengan penjelasan transparan kepada pengguna saat onboarding.
   - Memungkinkan Rust Core mengakses `/storage/emulated/0` dan SD Card yang ter-mount secara langsung melalui POSIX syscalls dengan kecepatan penuh.
3. **Jalur Fallback (Scoped Storage / MediaStore + SAF):**
   - Jika pengguna menolak `MANAGE_EXTERNAL_STORAGE` atau menggunakan flavor `play`:
     - Media (foto/video/audio) dibaca melalui `MediaStore` batch query (`ContentResolver.query`) dan path/FD diserahkan ke Rust untuk indexing & thumbnailing cepat.
     - Folder spesifik (seperti `Downloads` atau folder pilihan user) diakses melalui Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`), di mana `ParcelFileDescriptor.detachFd()` meneruskan file descriptor ke Rust tanpa menyalin seluruh file ke JVM.
4. **Onboarding Permission Bertahap & Edge Cases Android 13–15:**
   - **Android 13+ (`POST_NOTIFICATIONS` & Granular Media):** Izin notifikasi hanya diminta *just-in-time* saat pengguna pertama kali menjalankan operasi batch latar belakang (Copy/Move besar) untuk Foreground Service. Izin media dipisah (`READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO`).
   - **Android 14+ (*Selected Photos Access*):** Jika pengguna memilih *"Select photos and videos"* (`READ_MEDIA_VISUAL_USER_SELECTED`), FerroFiles tetap berjalan normal hanya menampilkan media yang diizinkan, sambil menampilkan banner non-intrusif untuk membuka akses penuh kapan saja.

### 2.4 Jembatan JNI / UniFFI ke Kotlin & Jetpack Compose
- Menggunakan **`uniffi-rs`** untuk mendefinisikan kontrak API (`ferrofiles_core.udl` atau proc-macros) dan menghasilkan binding Kotlin yang *type-safe* secara otomatis.
- **Target ABI:** `arm64-v8a` (utama), `armeabi-v7a`, dan `x86_64` (emulator).
- **Zero-Copy / Paginated Data Transfer:**
  - Rust tidak pernah mengirim 100.000 objek sekaligus melintasi JNI.
  - UI Jetpack Compose menggunakan pagination (`limit`, `offset` atau keyset cursor) dengan batch 100–200 item per halaman untuk `LazyColumn` / `LazyVerticalGrid`.
  - Thumbnail dikirim melalui path file cache lokal (dibaca langsung oleh Coil/ImageDecoder atau `BitmapFactory` dari `cacheDir`) atau `SharedMemory` / `ByteBuffer` untuk meminimalkan alokasi JNI.

---

## 3. Fitur File Explorer

### 3.1 Struktur Navigasi Utama, Browsing & Multi-Tab Explorer
- **Bottom Navigation & Mini-Player Persisten:** Navigasi tingkat atas terdiri dari 4 tab utama: **`Explorer`**, **`Gallery`**, **`Cleaner`**, dan **`Storage`**. Saat audio/media diputar di latar belakang, *Mini-Player* persisten menempel tepat di atas Bottom Navigation.
- **Multi-Tab & Dual-Pane Explorer:** Pengguna dapat membuka beberapa tab folder sekaligus di Explorer (misalnya Tab 1: `Downloads`, Tab 2: `WhatsApp Documents`) dan berpindah cepat untuk operasi Copy/Move. Pada perangkat tablet/foldable (layar lebar), tersedia mode **Dual-Pane** (kiri-kanan berdampingan).
- **Breadcrumb Path Bar:** Navigasi cepat ke parent folder mana saja dengan satu ketukan, plus tombol salin path.
- **Storage Volume Switcher:** Internal Storage, MicroSD Card, USB OTG, dan *Quick Access* (Downloads, Documents, WhatsApp Media, Recent Files, Favorites).
- **View Modes (List View & Grid View):** Pengguna dapat beralih instan antara dua mode tampilan (lengkap dengan toggle "Tampilkan File Tersembunyi" untuk `.dotfiles` & `.nomedia`):
  - **List View:** Hanya menampilkan **ikon** (tanpa thumbnail) agar pemindaian visual cepat dan padat informasi (nama, ukuran, tanggal diubah, tipe). Ikon menggunakan **Material Icons** yang dipetakan sesuai ekstensi/jenis file (contoh: file `.md` menggunakan ikon dokumen/markdown Material Icon, `.pdf` menggunakan ikon `PictureAsPdf`, folder menggunakan ikon `Folder`, audio/video menggunakan ikon `AudioFile`/`VideoFile`).
  - **Grid View (2–4 kolom):** Menampilkan **thumbnail** apabila tersedia (gambar, video, dll. dari Rust WebP thumbnail cache), dan secara otomatis melakukan **fallback ke Material Icons sesuai ekstensi file** jika file tidak memiliki thumbnail (seperti `.md`, `.txt`, `.zip`, `.apk`, atau dokumen lainnya).
- **Sorting Instan:** Berdasarkan Nama (A-Z / Z-A), Ukuran (Terbesar/Terkecil), Tanggal Diubah (Terbaru/Terlama), dan Tipe File — dieksekusi langsung di SQLite/Rust index dalam < 20 ms.

### 3.2 Pencarian Instan & Filtering Multi-Facet
- **Instant Search:** Menggunakan SQLite **FTS5** (trigram/prefix tokenizer) sehingga mengetik `"invoice 2025"` atau `".pdf"` langsung memfilter dari ratusan ribu file secara *real-time* per ketikan (< 50 ms).
- **Filter Chips:** Filter cepat berdasarkan kategori: *Semua*, *Gambar*, *Video*, *Audio*, *Dokumen (PDF/DOCX/XLSX)*, *APK*, *Arsip (ZIP/RAR/7z)*.
- **Filter Lanjutan:** Rentang ukuran file (>10 MB, >100 MB, >1 GB), rentang tanggal, dan ekstensi spesifik.

### 3.3 Storage Cleanup & Deteksi Duplikat
- **Large Files Finder & Rekomendasi Pembersihan:** Memindai dan merekomendasikan file-file besar (*large files*, mis. >50 MB / >100 MB) di seluruh perangkat yang aman atau layak dipertimbangkan untuk dibersihkan (seperti video lama, installer `.apk` usang, arsip `.zip` besar, atau file unduhan lama), diurutkan dari yang paling memakan ruang beserta lokasi path-nya.
- **Duplicate File Detector (2-Stage BLAKE3):**
  1. *Tahap 1:* Kelompokkan file dengan `size` yang identik (mengeliminasi 95%+ file unik secara instan).
  2. *Tahap 2:* Hitung hash **BLAKE3** parsial (4 KB awal + 4 KB akhir); hanya jika cocok, hitung hash **BLAKE3** penuh secara paralel di Rust.
  - Mencakup pencarian **dokumen maupun media duplikat**, dan **wajib menampilkan**:
    - **Lokasi path lengkap** untuk setiap file duplikat agar pengguna tahu persis di folder mana salinan berada (mis. `/Download/invoice.pdf` vs `/WhatsApp/Media/WhatsApp Documents/invoice.pdf`).
    - **Ukuran masing-masing file** dan **estimasi total ruang penyimpanan yang dapat dihemat** (*reclaimable space*) jika duplikat dihapus.
    - Opsi seleksi cerdas: *"Pilih Semua Kecuali Satu (Pertahankan yang Terbaru/Tertua)"*.
- **Junk & Empty Folders Cleaner:** Deteksi folder kosong, file `.tmp`/`.log`, dan file APK installer lama yang sudah terpasang.

### 3.4 Operasi Batch (Batch Operations)
- **Multi-Select Cepat:** Long-press lalu *drag-to-select* atau ketuk checkbox untuk memilih puluhan/ratusan file.
- **Copy & Move:**
  - *Same filesystem Move:* Menggunakan atomic `rename()` syscall (instan, 0 I/O copy).
  - *Cross-volume / Copy:* Berjalan di background worker (Foreground Service dengan notifikasi progres) menggunakan buffered I/O / `copy_file_range` di Rust dengan opsi *Overwrite*, *Skip*, atau *Keep Both*.
- **Delete & Aturan Teknis In-App Trash:** Opsi "Pindah ke Sampah (Trash)" dengan auto-hapus 30 hari, atau "Hapus Permanen".
  - **Same-Volume Trash Rule:** Folder `.ferrofiles_trash` **wajib berada di volume/partisi yang sama** dengan file asal (misalnya `/storage/emulated/0/.ferrofiles_trash` untuk Internal Storage dan `<sd_root>/.ferrofiles_trash` untuk SD Card) agar pemindahan ke Trash bersifat instan melalui `rename()` syscall tanpa menyalin byte file.
  - **Restore Metadata:** Setiap item di `.ferrofiles_trash` mencatat **path asal** dan waktu hapus di tabel SQLite sehingga fitur *Restore* dapat mengembalikan file tepat ke folder semula.
- **Batch Rename:** Pola penamaan massal (prefix/suffix, penomoran berurutan, ganti teks/regex).
- **Compress & Extract:** Kompresi dan ekstraksi arsip multi-format langsung di Rust Core (detail lengkap pada **Bagian 3.7: Full Archive Manager**).

### 3.5 Storage Information Dashboard (Fase Pengembangan Akhir)
- **Visualisasi Kapasitas Animatif & Interaktif:** Halaman khusus untuk memantau berapa kapasitas penyimpanan yang **tersisa (free)** dan **terpakai (used)** secara real-time untuk setiap volume (Internal Storage, MicroSD, USB OTG).
- **Desain Visual Menarik (Jetpack Compose Canvas/Motion):** Menggunakan komponen visual yang animatif—seperti *animated ring/donut chart*, *fluid wave storage gauge*, dan transisi angka (*animated counter*)—yang memecah penggunaan ruang berdasarkan kategori (Gambar, Video, Audio, Dokumen, APK/Arsip, Sistem/Lainnya) sehingga kondisi storage mudah dipahami dalam sekali lihat.

### 3.6 Remote & Cloud Storage (Fase Akhir / Post-MVP)
- **SFTP Client:** Akses aman ke server Linux, NAS, atau VPS melalui protokol SSH/SFTP (mendukung autentikasi SSH key maupun password di Rust/modul terpisah), memungkinkan transfer file langsung antara perangkat Android dan server remote.
- **Cloud Storage Bridge:** Dukungan koneksi ke penyimpanan cloud populer (seperti Google Drive, OneDrive, Dropbox, serta protokol terbuka WebDAV / S3-compatible) yang terintegrasi langsung sebagai tab atau volume di Explorer.
- **Prinsip Desain Modular:** Seluruh fitur Remote & Cloud Storage bersifat **modular/opsional** agar FerroFiles Core tetap **100% offline-first** dan bebas bloatware pada fase MVP.

### 3.7 Full Archive Manager (Pure-Rust Multi-Format)
FerroFiles menyediakan pengelola arsip lengkap (*Full Archive Manager*) yang dieksekusi langsung di Rust Core dengan library **Pure-Rust (NDK-safe)** tanpa ketergantungan binary/library C eksternal:
- **Baca, Browse & Ekstrak Multi-Format:**
  - `.zip` (termasuk varian `.apk`, `.xapk`, `.jar`, `.cbz`)
  - `.7z` (kompresi LZMA / LZMA2 / PPMd + enkripsi **AES-256**)
  - `.rar` (RAR4, RAR5, arsip terenkripsi, serta arsip multi-part `.part1.rar` / `.r00`)
  - `.tar`, `.tar.gz`/`.tgz`, `.tar.bz2`/`.tbz2`, `.tar.xz`/`.txz`, `.tar.zst`/`.tzst`
  - Kompresi file tunggal: `.gz`, `.bz2`, `.xz`, `.zst`
- **Buat & Kompres Arsip:**
  - `.zip` (level: *Store*, *Fast*, *Normal*, *Max* + proteksi password **AES-256**)
  - `.7z` (LZMA2 + enkripsi **AES-256**)
  - `.tar` dan `.tar.gz`
  - **Split Archive:** Pemecahan volume otomatis dengan preset **25 MB**, **100 MB** (optimal untuk batas kirim lampiran/dokumen WhatsApp), dan **2 GB** (atau ukuran kustom).
- **Pure-Rust Crates (NDK-safe):** `zip` (`aes-crypto`, `deflate`, `lzma`), `sevenz-rust2` (`0.28.0`, fitur `aes256`, `compress`, `ppmd`, `deflate`), `rars` (`0.13.4`) / `rar-reader` (`0.1.0`), `tar` (`0.4.46`), `flate2` (`1.1.11`, `miniz_oxide`), `lzma-rs` (`0.3.0`), `ruzstd` (`0.9.1`), dan `bzip2-rs` (`0.1.2`).
- **UI/UX, Performa & Keamanan Arsip:**
  - **Archive Explorer:** Menjelajahi isi arsip tanpa mengekstrak seluruh file, **preview 1 file ke cache** (`cacheDir`), dan **ekstrak selektif** untuk file/folder terpilih.
  - **Smart Extract:** Aksi cepat *Extract Here*, *Extract to `<nama>/`*, dan *Extract to...* (pilih direktori tujuan).
  - **Password Prompt & Conflict Handling:** Dialog input password untuk arsip terenkripsi serta opsi penanganan konflik file (*Overwrite*, *Skip*, *Keep Both*).
  - **Test Archive Integrity:** Memeriksa integritas dan checksum entry arsip tanpa menulis hasil ekstraksi ke penyimpanan.
  - **Foreground Service Progress + Cancel:** Operasi kompresi/ekstraksi besar berjalan di Android `ForegroundService` dengan notifikasi progres real-time dan tombol **Cancel** kooperatif.
  - **Proteksi Anti Zip-Slip & Anti Zip-Bomb:** Kanonisasi dan validasi ketat path entry (menolak traversal `..`, path absolut, dan symlink keluar direktori target) serta pembatasan rasio kompresi/total ukuran ekstrak.
  - **Integrasi Sistem (`ACTION_VIEW`):** Mendeklarasikan `<intent-filter>` `ACTION_VIEW` di `AndroidManifest.xml` agar file arsip, dokumen, dan media dari chat WhatsApp (maupun aplikasi lain) dapat langsung dibuka oleh FerroFiles.

---

## 4. Fitur Gallery Mode

Gallery Mode dirancang untuk menggantikan aplikasi galeri bawaan yang lambat ketika folder `Camera` dan `WhatsApp` membengkak.

### 4.1 Tampilan Grid & Timeline
- **Timeline View:** Pengelompokan foto dan video secara kronologis dengan *sticky date headers* ("Hari Ini", "Kemarin", "November 2026", dst.).
- **Pinch-to-Zoom Grid Density:** Pengguna dapat mencubit layar untuk mengubah kepadatan grid secara mulus antara 3, 4, atau 5 kolom.
- **Fast Scrubber:** Scrollbar di sisi kanan dengan balon tanggal (*floating date pill*) yang menunjukkan bulan & tahun saat digeser cepat melintasi puluhan ribu foto.

### 4.2 Smart Album Grouping
Album otomatis dikelompokkan berdasarkan folder sumber populer di Android:
- **Camera** (`DCIM/Camera`)
- **WhatsApp Images** (`Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images` & path legacy `WhatsApp/Media/WhatsApp Images`)
- **WhatsApp Video** (`.../WhatsApp Video`)
- **Screenshots** (`Pictures/Screenshots` / `DCIM/Screenshots`)
- **Downloads** (`Download`)
- **Telegram** (`Pictures/Telegram` / `Movies/Telegram`)
- **All Media / Videos Only / Favorites**
- Dukungan penuh untuk `.nomedia`: folder dengan `.nomedia` disembunyikan dari Gallery Mode secara default, namun tetap bisa diakses melalui Explorer Mode atau opsi "Tampilkan Album Tersembunyi".

### 4.3 Performa Thumbnail & Preview
- **Prefetching Cerdas:** Rust engine melakukan prefetch decoding thumbnail 2 layar ke depan dan ke belakang sesuai arah scroll.
- **EXIF Auto-Orientation:** Rotasi dan flip gambar dibaca dari metadata EXIF di Rust sebelum thumbnail di-cache agar tampilan selalu tegak sempurna.
- **Badge Informasi:** Durasi video (`01:24`), format khusus (`RAW`, `GIF`, `WEBP`), dan indikator favorit di sudut thumbnail tanpa mengganggu estetika.

---

## 5. Built-in Standard Media Player

FerroFiles menyertakan pemutar media terintegrasi agar pengguna dapat langsung memutar video dan audio dari Explorer maupun Gallery tanpa *cold-start* aplikasi pihak ketiga.

### 5.1 Arsitektur Pemutar (Hybrid Media3 + Rust)
- **Video & Audio Playback Engine:** Menggunakan **AndroidX Media3 (`ExoPlayer`)** untuk memanfaatkan dekoder hardware `MediaCodec` (H.264, HEVC/H.265, VP9, AV1, AAC, Opus, MP3, FLAC) secara hemat baterai.
- **Rust-Assisted Probing & Metadata:** Rust (`symphonia`, `mp4parse`) digunakan untuk membaca metadata audio (ID3 tags, album art, bitrate, sample rate) dan informasi container video secara instan sebelum player dibuka, sehingga UI detail media tampil tanpa delay.

### 5.2 Kontrol Video Standar & Gestur
- **Kontrol Utama:** Play/Pause, Seek bar interaktif dengan *timestamp preview*, tombol Next/Previous, dan toggle Mute.
- **Gestur Intuitif:**
  - *Double-tap* sisi kiri/kanan layar untuk mundur/maju ±10 detik.
  - *Swipe vertikal* di sisi kiri untuk kecerahan (Brightness) dan sisi kanan untuk Volume.
  - *Pinch-to-zoom* video (Fit, Fill/Crop, 100%).
- **Fitur Tambahan:** Kecepatan putar (0.5x, 1.0x, 1.25x, 1.5x, 2.0x), pemilihan trek subtitle eksternal/internal (`.srt`, `.ass`, `.vtt`), pemilihan trek audio multi-bahasa, serta tombol **Lock Screen** agar sentuhan tidak sengaja tidak mengganggu tontonan.
- **Picture-in-Picture (PiP):** Mendukung mode jendela mengambang (Android 8.0+) saat pengguna menekan tombol Home atau beralih ke chat saat menonton video.

### 5.3 Pemutar Audio & Background Playback
- **Background Audio Service:** Menggunakan `MediaSessionService` (Media3) sehingga pemutaran musik/rekaman suara/voice note tetap berjalan saat layar mati atau aplikasi diminimalkan, lengkap dengan kontrol di *Notification Shade* dan *Lock Screen*.
- **Mini-Player Bar:** Bar pemutar ringkas di bagian bawah Explorer saat audio diputar di latar belakang.

### 5.4 Integrasi Swipe Gallery Viewer
- Saat membuka foto atau video dari Gallery Mode, pengguna berada di dalam **Unified Media Viewer** (`HorizontalPager`):
  - Swipe kiri/kanan berpindah mulus antar foto dan video dalam album/timeline yang sama.
  - Foto mendukung *pinch-to-zoom* dan *pan* resolusi penuh (subsampling untuk gambar beresolusi sangat tinggi seperti 50MP/108MP).
  - Video otomatis memutar (dengan opsi *auto-play mute* atau *tap-to-play* yang dapat dikonfigurasi).

### 5.5 Built-in Document & Text Previewer
Agar pengguna dapat memeriksa isi dokumen (misalnya memastikan invoice PDF, catatan `.md`, atau konfigurasi `.json` sudah benar) **sebelum mengirim ke WhatsApp** tanpa harus keluar ke aplikasi eksternal:
- **PDF Viewer Ringan:** Memanfaatkan `android.graphics.pdf.PdfRenderer` bawaan Android untuk rendering halaman *on-demand* dengan dukungan *pinch-to-zoom* dan lompat halaman, menjaga ukuran APK tetap ramping tanpa menyertakan engine PDF pihak ketiga yang berat.
- **Text / Markdown / JSON Viewer:** Pembaca teks cepat berbasis *chunked/streaming read* di Rust Core (aman untuk file log besar tanpa OOM) dengan *syntax highlighting* ringan untuk `.txt`, `.md`, `.json`, `.xml`, `.csv`, dan `.log`.

---

## 6. WhatsApp Bridge / Default Attachment Picker

Fitur ini adalah pembeda utama FerroFiles bagi pengguna Android sehari-hari: mempercepat proses mencari dan melampirkan file/media ke WhatsApp (dan aplikasi chat lain seperti Telegram/Email) tanpa terhambat oleh lambatnya *stock picker* Android.

### 6.1 Arsitektur Android Intent & `DocumentsProvider`
FerroFiles mengimplementasikan tiga mekanisme integrasi Android standar:

1. **Custom `DocumentsProvider` (`FerroDocumentsProvider`):**
   - Dideklarasikan di `AndroidManifest.xml` dengan permission `android.permission.MANAGE_DOCUMENTS` dan intent-filter `android.content.action.DOCUMENTS_PROVIDER`.
   - Mendaftarkan FerroFiles sebagai **Root Provider** di dalam Android System File Picker (`DocumentsUI` / Files app bawaan).
   - **Keunggulan:** Ketika aplikasi apa pun (termasuk WhatsApp) memanggil `ACTION_OPEN_DOCUMENT` atau `ACTION_GET_CONTENT`, pengguna melihat **"FerroFiles"** di panel kiri/atas System Picker. Seluruh query daftar file (`queryChildDocuments`, `queryRecentDocuments`, `querySearchDocuments`) langsung dilayani oleh **SQLite + FTS5 Rust Core**, bukan traversal lambat `ExternalStorageProvider` bawaan Android!
   - Menyediakan *Virtual Roots* di `FerroDocumentsProvider`:
     - **Recent & Fast Search** (100 file terbaru dari semua folder).
     - **WhatsApp Media & Docs** (akses cepat file yang pernah diterima/dikirim).
     - **Internal Storage (Rust Indexed)** (browsing instan).

2. **Direct Intent Handler (`ACTION_GET_CONTENT` & `ACTION_PICK`):**
   - `PickerActivity` di FerroFiles mendaftarkan `<intent-filter>` untuk:
     - `android.intent.action.GET_CONTENT` (MIME: `*/*`, `image/*`, `video/*`, `audio/*`, `application/*`, dengan `CATEGORY_OPENABLE` & dukungan `EXTRA_ALLOW_MULTIPLE`).
     - `android.intent.action.PICK` (MIME: `image/*`, `video/*`).
   - Aplikasi pihak ketiga yang memicu chooser standar Android akan menampilkan **FerroFiles** sebagai pilihan langsung. Pengguna bahkan dapat memilih **"Always / Selalu"** pada perangkat/launcher yang mendukung app chooser untuk menjadikannya picker utama.

3. **Secure URI Handoff (`FileProvider` / `ParcelFileDescriptor`):**
   - File yang dipilih tidak pernah disalin ke folder temp saat dipilih; FerroFiles mengembalikan `content://` URI dengan `FLAG_GRANT_READ_URI_PERMISSION` yang membuka file langsung melalui `ParcelFileDescriptor.open(file, MODE_READ_ONLY)`.

### 6.2 Limitasi Nyata di Android & WhatsApp (Technical Constraints)
Penting untuk mendokumentasikan batasan platform Android secara jujur agar arsitektur UX tetap realistis dan *Play Store compliant*:
- **Limitasi Galeri Internal WhatsApp:** Ketika pengguna mengetuk ikon klip kertas (📎) di WhatsApp lalu memilih **"Galeri" / "Gallery"**, WhatsApp membuka **sheet galeri internal buatannya sendiri** yang langsung melakukan query ke Android `MediaStore`. Aplikasi pihak ketiga **tidak dapat** membajak atau mengganti sheet internal WhatsApp tersebut tanpa akses root atau trik Accessibility Service (yang dilarang dan berisiko keamanan).
- **Titik Masuk Resmi (Document & System Picker):** Ketika pengguna mengetuk ikon klip kertas (📎) -> **"Dokumen" / "Document"** -> **"Pilih dari dokumen lain" / "Browse documents"** (atau di beberapa versi Android langsung membuka System Picker), barulah WhatsApp menembakkan Intent sistem (`ACTION_OPEN_DOCUMENT` / `ACTION_GET_CONTENT` dengan `*/*`). Di sinilah **FerroFiles (`FerroDocumentsProvider` / `PickerActivity`)** masuk dan mengambil alih pengalaman pencarian secara penuh.
- **Limitasi Android 11+ Default Picker:** Pada Android 11+, sistem sering mengutamakan `DocumentsUI` bawaan untuk `ACTION_OPEN_DOCUMENT`. Dengan menyediakan `FerroDocumentsProvider`, FerroFiles **tetap dijamin muncul** di dalam `DocumentsUI` resmi sistem tanpa terblokir oleh aturan *package visibility* atau *intent resolution* Android terbaru.

### 6.3 Alur UX Bridge yang Mulus (Exact UX Flows)

```mermaid
flowchart TD
    A["Pengguna di Chat WhatsApp"] --> B{"Cara Memilih File?"}
    B -->|"Tap Klip -> Dokumen -> Pilih Dokumen Lain"| C["Android System Picker / App Chooser"]
    C -->|"Pilih Root / App: FerroFiles"| D["FerroFiles Fast Picker / DocumentsProvider"]
    D --> E["Cari Instan FTS5 / Pilih Album Galeri / Multi-select"]
    E --> F["Return content:// URI ke WhatsApp"]
    F --> G["File Terkirim Instan di Chat"]

    H["Pengguna Membuka FerroFiles Langsung"] --> I["Cari / Pilih 1 atau Banyak Foto, Video, atau Dokumen"]
    I --> J["Tap 'Kirim ke WhatsApp'"]
    J --> K{"Pilih Mode Kirim"}
    K -->|"Kirim sebagai Media"| L["ACTION_SEND / SEND_MULTIPLE ke WhatsApp (Kompresi standar WA)"]
    K -->|"Kirim sebagai Dokumen"| M["ACTION_SEND / SEND_MULTIPLE tipe application/* (Kualitas Asli / Tanpa Kompresi)"]
```

- **Jalur A — Incoming Picker Bridge (Dari WhatsApp ke FerroFiles):**
  1. Di WhatsApp, pengguna tap **📎 -> Dokumen -> Pilih dari dokumen lain** (atau *Browse other docs*).
  2. Di *System Picker*, pilih **FerroFiles** di menu samping (atau jika muncul *App Chooser*, pilih FerroFiles).
  3. Pengguna langsung melihat *Recent Files*, *Gallery Albums*, dan kotak pencarian instan (misalnya ketik `"KTP"` atau `"brosur"`).
  4. Pilih satu atau beberapa file -> otomatis kembali ke WhatsApp dan siap kirim.
- **Jalur B — Reverse Direct Bridge (Dari FerroFiles ke WhatsApp):**
  1. Pengguna membuka FerroFiles (yang jauh lebih cepat dari galeri/picker WA).
  2. Pengguna mencari foto lama, video, atau PDF, lalu memilih 1 hingga 30+ item.
  3. Ketuk tombol aksi cepat **"Kirim ke WhatsApp"** (`com.whatsapp` / `com.whatsapp.w4b` untuk WA Business).
  4. FerroFiles menawarkan dua opsi cerdas: **Kirim sebagai Media** (foto/video biasa) atau **Kirim sebagai Dokumen** (kualitas asli 100% tanpa kompresi WhatsApp).

---

## 7. Arsitektur Sistem, Tech Stack & Persyaratan Non-Fungsional

### 7.1 Diagram Arsitektur Sistem

```mermaid
flowchart TD
    subgraph UI["Android UI Layer (Kotlin + Jetpack Compose)"]
        EXP["File Explorer Screen"]
        GAL["Gallery Timeline & Albums"]
        PLY["Media3 Video/Audio Player"]
        BRG["PickerActivity & FerroDocumentsProvider"]
    end

    subgraph BRIDGE["FFI Bridge"]
        UNI["UniFFI Generated Kotlin Bindings"]
    end

    subgraph RUST["FerroFiles Rust Core Engine (libferrofiles_core.so)"]
        SCN["Parallel Scanner (jwalk + rayon + inotify)"]
        IDX["Indexer & Search (SQLite WAL + FTS5)"]
        THM["Thumbnailer (image + fast_image_resize + webp)"]
        DED["Deduplicator (BLAKE3 2-Stage)"]
        FOP["File Ops (Atomic Move, Copy, Zip/7z)"]
    end

    subgraph OS["Android OS / Filesystem"]
        FS["POSIX Syscalls (MANAGE_EXTERNAL_STORAGE)"]
        SAF["MediaStore / SAF ParcelFileDescriptor"]
        MC["MediaCodec Hardware Decoder"]
    end

    EXP --> UNI
    GAL --> UNI
    BRG --> UNI
    PLY --> MC
    PLY --> UNI
    UNI --> SCN
    UNI --> IDX
    UNI --> THM
    UNI --> DED
    UNI --> FOP
    SCN --> FS
    SCN --> SAF
    FOP --> FS
```

### 7.2 Tech Stack
- **UI & Android Framework:** Kotlin 2.x, Jetpack Compose (Material 3), Coroutines & Flow, Paging 3 (atau custom Rust-backed pagination), Coil 3 (image loading dari disk cache), AndroidX Media3 (`ExoPlayer`, `MediaSessionService`).
- **FFI Bridge:** `uniffi-rs` + Android NDK (r26/r27) + `cargo-ndk`.
- **Rust Core Crates:**
  - Traversal & Watcher: `jwalk`, `rayon`, `notify`
  - Database & Search: `rusqlite` (bundled SQLite dengan `WAL` + `FTS5`)
  - Image & Thumbnail: `image`, `fast_image_resize`, `zune-jpeg`, `webp`, `kamadak-exif`
  - Hashing: `blake3`
  - Archive & Compression (Pure-Rust, NDK-safe): `zip` (`aes-crypto`, `deflate`, `lzma`), `sevenz-rust2` (`0.28.0`, `aes256`, `compress`, `ppmd`, `deflate`), `rars` (`0.13.4`) / `rar-reader` (`0.1.0`), `tar` (`0.4.46`), `flate2` (`1.1.11`, `miniz_oxide`), `lzma-rs` (`0.3.0`), `ruzstd` (`0.9.1`), `bzip2-rs` (`0.1.2`)
  - Media Probing: `symphonia`, `mp4parse`

### 7.3 Persyaratan Non-Fungsional (Non-Functional Requirements)
1. **Performa:**
   - Cold start hingga daftar file pertama tampil: **< 400 ms**.
   - Full initial scan untuk 100.000 file: **< 5 detik** (pada perangkat UFS 3.1/4.0 dengan `MANAGE_EXTERNAL_STORAGE`).
   - Incremental update saat membuka ulang aplikasi: **< 300 ms**.
   - Query pencarian FTS5 di 200.000+ record: **< 50 ms**.
2. **Memori (RAM):**
   - Idle / Browsing normal: **< 150 MB**.
   - Heavy Gallery Scroll (thumbnail decoding aktif): **< 250 MB** (dibatasi ketat oleh L1 cache cap dan zero-bloat Rust structs).
3. **Baterai & Background Behavior:**
   - Tidak ada polling CPU terus-menerus di background.
   - `inotify` watcher hanya aktif saat aplikasi berada di foreground atau saat proses batch aktif.
   - Indexing latar belakang (jika diperlukan) dijadwalkan melalui Android `WorkManager` dengan constraint baterai tidak kritis.
4. **Ukuran APK:**
   - Target ukuran APK per ABI (`arm64-v8a` via Android App Bundle / `.aab`): **< 18 MB**.

### 7.4 Keamanan & Privasi (Security & Privacy)
- **100% Offline-First di Core Lokal:** FerroFiles Core tidak mengirim telemetri, analitik pihak ketiga, atau metadata file pengguna ke server eksternal mana pun. Untuk fungsi lokal (Explorer, Gallery, Player, Cleaner, dan Picker), aplikasi bekerja sepenuhnya secara offline. Izin `INTERNET` hanya digunakan secara eksplisit apabila pengguna mengaktifkan modul/fitur **SFTP / SMB / Cloud Storage** pada Fase Akhir (dengan kredensial SSH key, password, dan OAuth token disimpan terenkripsi menggunakan **Android Keystore**).
- **Scoped URI Permissions:** Setiap file yang diserahkan melalui `FerroDocumentsProvider` atau `PickerActivity` hanya memberikan hak baca sementara (`FLAG_GRANT_READ_URI_PERMISSION`) ke aplikasi penerima.
- **Private Vault (Fase Lanjutan):** Folder terkunci berbasis enkripsi lokal **AES-256-GCM / XChaCha20-Poly1305** di Rust dengan kunci yang dilindungi oleh **Android Keystore + BiometricPrompt**.

---

## 8. Analisis Kekurangan File Explorer di Pasaran & Penerapannya di FerroFiles

Berdasarkan evaluasi keluhan nyata pengguna Android terhadap file manager populer di pasaran (*Files by Google*, *Solid Explorer*, *MiXplorer*, *Amaze File Manager*, dan aplikasi file manager generik di Play Store), berikut adalah matriks evaluasi fitur yang dapat dan sengaja tidak diterapkan di FerroFiles:

| Kekurangan / Keluhan di Pasaran | Contoh Aplikasi Terdampak | Bisa Diterapkan di FerroFiles? | Solusi Konkret di FerroFiles |
| :--- | :--- | :--- | :--- |
| **Terlalu dasar, tanpa Multi-Tab / Dual-Pane & kontrol struktur folder** | *Files by Google* | **Ya** | Menyediakan Multi-Tab Explorer (plus Dual-Pane di tablet), View Modes fleksibel (List Material Icons vs Grid Thumbnail), dan kontrol penuh hierarki folder. |
| **Pencarian lambat (*raw directory crawl*) saat file >50.000** | File manager generik, *Amaze* | **Ya** | Rust `jwalk` parallel traversal + SQLite **FTS5** lokal dengan pencarian instan < 50 ms lintas seluruh folder. |
| **Iklan pop-up agresif, bloatware (RAM booster/news feed) & tracker** | File manager generik Play Store | **Ya** | **100% Offline-First, bebas iklan, tanpa tracker/telemetri**, dan tanpa utilitas palsu (*RAM booster*). |
| **UI terlalu penuh/rumit (*overstuffed*) & kurva belajar curam** | *MiXplorer* | **Ya** | Desain Jetpack Compose Material 3 yang bersih, 4 tab navigasi jelas (`Explorer`, `Gallery`, `Cleaner`, `Storage`), dan fitur lanjutan tersusun kontekstual. |
| **Queue Copy/Move sering freeze/bug pada batch besar & arsip** | *Amaze*, *Solid Explorer* (kasus berat) | **Ya** | Operasi batch dieksekusi oleh Rust Core di Foreground Service dengan *atomic `rename()`* (same-volume), `copy_file_range`, dan penanganan konflik yang deterministik. |
| **Explorer, Galeri cepat, Media Player & Document Previewer terpisah-pisah** | Hampir semua file explorer | **Ya** | Menyatukan Rust Explorer, Gallery Mode (WebP cache), Media3 Player, serta PDF/Text Previewer dalam satu aplikasi ringan. |
| **Cleaner tidak transparan (tidak jelas file duplikat ada di folder mana)** | Berbagai aplikasi cleaner | **Ya** | Duplicate Detector 2-stage BLAKE3 wajib menampilkan **path lengkap**, **ukuran per file**, dan **total ruang yang bisa dihemat**. |
| **Kurang alat verifikasi keamanan file/APK (cek hash)** | *Files by Google*, *CX File Explorer* | **Ya** | Menyediakan **Hash Checker (SHA-256 & BLAKE3)** di menu File Properties untuk memverifikasi integritas file unduhan / APK sideload. |
| **Pembatasan akses `Android/data` & `Android/obb` di Android 11–15** | Semua file manager pihak ketiga | **Parsial** | Mengikuti aturan OS secara resmi (`full` flavor dengan `MANAGE_EXTERNAL_STORAGE`, `play` flavor via SAF/MediaStore) tanpa trik/root berbahaya. |
| **Integrasi Cloud Drive & Network Storage (sering rusak/terbatas API)** | *MiXplorer*, *Solid Explorer* | **Fase Akhir (Fase 3)** | Ditunda dari MVP agar fokus pada kecepatan lokal & zero-bloatware; pada **Fase 3** hadir sebagai modul opsional **SFTP Client & Cloud Storage Bridge** (Google Drive, OneDrive, Dropbox, WebDAV/S3) dengan kredensial terenkripsi Android Keystore. |
| **Root Explorer (`/system`, `/data`)** | *MiXplorer*, *Solid Explorer* | **Tidak di MVP** | Tidak menjadi prioritas karena segmen utama adalah pengguna Android standar non-root dengan masalah ratusan ribu file lokal & WhatsApp. |

---

## 9. Milestones & MVP Roadmap

| Fase | Target | Lingkup Fitur Utama |
| :--- | :--- | :--- |
| **Fase 1: MVP (Core Speed & Bridge)** | Minggu 1–6 | - Setup NDK + `uniffi-rs` pipeline + build flavor `full` & `play`.<br>- Rust Parallel Scanner (`MANAGE_EXTERNAL_STORAGE` + fallback `MediaStore`/SAF), `PRAGMA user_version`, & SQLite FTS5 Indexer.<br>- File Explorer (4-tab Bottom Nav, Multi-Tab, List Material Icons vs Grid Thumbnail, sort, search instan, copy/move/delete/rename, `.ferrofiles_trash` same-volume).<br>- Gallery Mode (Timeline, Smart Albums termasuk WhatsApp, Rust WebP thumbnail cache).<br>- Built-in Player dasar (Media3 video/audio + Gallery swipe viewer) & **Built-in PDF/Text Previewer**.<br>- **WhatsApp Bridge:** `FerroDocumentsProvider` + `ACTION_GET_CONTENT` + tombol "Kirim ke WhatsApp". |
| **Fase 2: Power Tools & Polish** | Minggu 7–10 | - Duplicate File Detector (2-stage BLAKE3 + full path & reclaimable space) & Large Files / Junk Cleaner.<br>- Batch Rename, Hash Checker (SHA-256/BLAKE3), & ZIP/7z Compress/Extract dasar (diperluas penuh di Batch 4–5).<br>- Media3 lanjutan: Picture-in-Picture (PiP), Background Audio `MediaSessionService`, subtitle `.srt`, gestur brightness/volume.<br>- Dual-Pane Explorer (tablet), Pinch-to-zoom grid density, & Fast Date Scrubber di Gallery. |
| **Fase 3: Ekosistem, Visualisasi & Keamanan** | Minggu 11–14 | - **Storage Information Dashboard:** Visualisasi animatif kapasitas storage terpakai vs tersisa (*animated donut/fluid gauge* per kategori file) di Jetpack Compose.<br>- **Remote & Cloud Storage (Modular):** **SFTP Client** (SSH key/password), **Cloud Storage Bridge** (Google Drive, OneDrive, Dropbox, WebDAV/S3), serta dukungan SMB/LAN sharing (modul opsional terpisah agar core lokal tetap offline-first).<br>- Biometric App Lock & Encrypted Private Vault (XChaCha20-Poly1305).<br>- Optimasi penuh USB OTG & MicroSD multi-volume.<br>- Performance profiling & benchmark publik 100k–500k files. |
| **Batch 4: Full Archive Engine & Archive Explorer** | Rencana Implementasi Tahap 4 | - **Pure-Rust Multi-Format Engine (`rust-core` + JNI):** Integrasi `zip` (`aes-crypto`, `deflate`, `lzma`), `sevenz-rust2` (`0.28.0`), `rars` (`0.13.4`) / `rar-reader` (`0.1.0`), `tar` (`0.4.46`), `flate2` (`1.1.11`, `miniz_oxide`), `lzma-rs` (`0.3.0`), `ruzstd` (`0.9.1`), & `bzip2-rs` (`0.1.2`).<br>- **Baca/Browse/Ekstrak:** `.zip` (`.apk`/`.xapk`/`.jar`/`.cbz`), `.7z` (LZMA/LZMA2/PPMd + AES-256), `.rar` (RAR4, RAR5, encrypted, multi-part `.part1.rar`/`.r00`), `.tar`/`.tar.gz`/`.tgz`/`.tar.bz2`/`.tbz2`/`.tar.xz`/`.txz`/`.tar.zst`/`.tzst`, & `.gz`/`.bz2`/`.xz`/`.zst`.<br>- **Buat/Kompres Dasar:** `.zip` (Store/Fast/Normal/Max + AES-256), `.7z` (LZMA2 + AES-256), `.tar`, `.tar.gz`.<br>- **Archive Explorer & Keamanan:** Browse isi tanpa ekstrak penuh, preview 1 file ke cache, ekstrak selektif, *Smart Extract* (*Extract Here*, *Extract to `<nama>/`*, *Extract to...*), *Password Prompt*, *Conflict Handling* (*Overwrite/Skip/Keep Both*), *Test Archive Integrity*, serta proteksi **Anti Zip-Slip & Anti Zip-Bomb**. |
| **Batch 5: Split Volume WhatsApp, Foreground Progress/Cancel Service & System `ACTION_VIEW`** | Rencana Implementasi Tahap 5 | - **Split Archive Multi-Volume:** Pemecahan arsip dengan preset **25 MB**, **100 MB** (batas kirim WhatsApp), dan **2 GB** (+ ukuran kustom) di Rust Core & UI Kompresi.<br>- **Foreground Service Progress & Cancel:** `ForegroundService` untuk operasi kompresi/ekstraksi panjang dengan notifikasi progres real-time dan pembatalan kooperatif (*Cancel*) ke Rust Core.<br>- **System `ACTION_VIEW` (`AndroidManifest.xml`):** Intent-filter `ACTION_VIEW` untuk file arsip, media, dan dokumen sehingga lampiran dari chat WhatsApp dapat langsung dibuka di FerroFiles. |
| **Batch 6: Universal Preview Zoom (Full-Res Image, PDF & Text/Markdown)** | Rencana Implementasi Tahap 6 | - **Image Zoom & Full-Res Viewer (`MediaPlayerScreen`):** Pemuatan foto resolusi penuh (`1080–2048px`), *pinch-to-zoom* (`1x–5x`), *double-tap* (`1x ↔ 2.5x`), *pan* terklamp dengan kunci geser `HorizontalPager` otomatis saat zoom, dan tombol pill reset.<br>- **Built-in PDF Zoom (`DocumentPreviewScreen`):** Render `PdfRenderer` *on-demand* (maks lebar `1600px`, `LruCache`, chunk 40 halaman), *pinch-to-zoom* (`1x–4x`), *double-tap* (`1x ↔ 2.2x`), *pan* + pass-through scroll vertikal, serta kontrol `- / 1.0x / +`.<br>- **Text & Markdown Font Zoom:** Gestur *pinch-to-zoom* ukuran huruf (`10sp–28sp`) serta tombol cepat `A- / A+` dan pill reset di mode baca teks. |
| **Batch 7: Compress Foto, Convert File & FerroDrop Cross-Platform Wi-Fi Share** | Rencana Implementasi Tahap 7 | - **Photo Compress & Optimize (`MediaCompressEngine`):** Kompresi foto tunggal & batch (`JPG`, `PNG`, `WebP`, `HEIC/HEIF`, `BMP`) dengan preset *WA & Sosmed* (`JPEG 75% • 1600px`), *Seimbang* (`WebP 84% • 2048px`), *Ultra Hemat* (`WebP 60% • 1280px`), dan *Kustom* (`25%–98%`), dekode aman OOM (`inSampleSize`), auto-orientasi EXIF, opsi hapus EXIF/lokasi, serta ringkasan hemat ruang (*Before vs After*).<br>- **Offline Multi-Format File Converter (`FileConvertEngine`):** Konversi gambar (`JPG`/`PNG`/`WebP`/`BMP` + penggabungan 1..N gambar ke `.pdf`), ekstraksi halaman `.pdf` → `PNG`/`JPG`, konversi teks/Markdown/log/kode (`TXT`/`MD`/`JSON`/`CSV`/`XML`/`YAML`) → `.pdf` & `.html`, *JSON Pretty/Minify*, *HTML → TXT*, serta *CSV ↔ TSV*.<br>- **FerroDrop Cross-Platform Wi-Fi Share (`FerroDropServer` & `FerroDropService`):** Server HTTP LAN streaming (`64 KB` buffer, dukungan HTTP `Range 206`, download batch `.zip`, Web UI responsif offline untuk iPhone Safari/iPad/PC/Mac/Linux), pengamanan opsional PIN 4-digit, sanitasi upload ketat, QR Code ZXing offline, dan *service discovery* mDNS (`_ferrodrop._tcp.`). |
| **Batch 8: Media3 Video/Audio Convert, Compress Estimator & FerroDrop Peer Radar** | Rencana Implementasi Tahap 8 | - **Live Photo Compress Estimator (`MediaCompressEngine` & `PhotoCompressDialog`):** Estimasi ukuran output instan tanpa dekode bitmap penuh (*inJustDecodeBounds* ter-cache + kurva resolusi/format/kualitas JPEG vs WebP) lengkap dengan badge live **`Est. ~... (Hemat ~...%)`** saat mengubah preset, format, kualitas, dan resolusi.<br>- **Media3 Video & Audio Convert (`MediaTranscodeEngine` + `FileConvertEngine`):** Transkode video (`MP4`, `MKV`, `MOV`, `WebM`, `3GP`, `M4V`, `AVI`) ke **MP4 720p**, **MP4 480p (Ringan WA)**, atau **Ekstrak Audio `.m4a` (AAC)**, serta konversi audio (`MP3`, `WAV`, `FLAC`, `OGG`, `AAC`, `Opus`, `AMR`, `WMA`) → **`.m4a` (AAC)** melalui AndroidX Media3 `Transformer` & `Presentation` dengan progres real-time dan pembatalan aman.<br>- **FerroDrop Peer Discovery & Direct Send (`FerroDropService` & `FerroDropClient`):** Sinkronisasi otomatis indeks Rust Core FTS5 saat file diterima, penemuan perangkat sekitar (*FerroDrop Radar* via mDNS `_ferrodrop._tcp.`), serta kirim langsung antrean file antar perangkat dengan dukungan prompt PIN. |
| **Batch 9: FerroDrop Mode Luring (Offline Hotspot AP + Wi-Fi QR), Internet Reverse Tunnel & Cloud/SFTP Drop** | Rencana Implementasi Tahap 9 | - **Mode Luring Offline Hotspot AP (`OfflineHotspotManager` & `FerroDropServer`):** Pembangkitan Wi-Fi lokal sementara via `WifiManager.LocalOnlyHotspot` lintas API 26–34+ (`CHANGE_WIFI_STATE`, `NEARBY_WIFI_DEVICES`, `ACCESS_FINE_LOCATION`), prioritas IP Hotspot/AP (`ap`/`swlan`/`softap`/`p2p`/`wlan1`/`wlan2`/`.1`), dual-QR otomatis (**1. Scan Wi-Fi Luring** format `WIFI:T:WPA;...` & **2. Scan Buka FerroDrop**), diagnostik kesalahan GPS/izin yang jelas, serta pintasan cepat ke Pengaturan Hotspot, Lokasi, dan Share Sistem.<br>- **Mode Internet Cross-Network Tunnel (`FerroDropTunnelManager`):** Reverse SSH tunnel via JSch (`a.pinggy.io:443` untuk HTTPS publik instan gratis/token Pro, serta `CUSTOM_SSH` ke profil SFTP/SSH VPS milik pengguna) dengan **penguncian wajib PIN 4-digit aktif** selama tunnel menyala dan QR/salin URL publik tanpa kebocoran `?pin=`.<br>- **Async Cloud/SFTP Drop (`FerroDropCloudDrop`):** Pengunggahan antrean file secara streaming (`64 KB`) saat penerima sedang offline ke folder `FerroFilesDrop_<yyyyMMdd_HHmmss>` di profil **SFTP** atau **WebDAV** (`MKCOL` + fallback prefix aman) yang tersimpan di `RemoteConfigStore`. |
| **Batch 10: FerroDrop Smart Auto Transfer (BLE Proximity + CameraX Smart QR + Scoped `WifiNetworkSpecifier` + Auto AP/Tunnel)** | Rencana Implementasi Tahap 10 | - **Unified Smart QR Codec (`SmartDropPayload`):** Enkoder/dekoder pure-JVM (`FERRODROP1:<compact-json>`, URL web `?pin=`, dan `WIFI:` QR) dengan pembangkit `sessionId` heksadesimal 8-byte (`SecureRandom`) yang muat dalam paket iklan BLE 31 byte.<br>- **Zero-Pairing BLE Proximity Beacon & On-Demand GATT (`BleProximityManager`):** Pengiklanan BLE berlatensi rendah (`includeDeviceName = false`, `ServiceData` 8-byte `sessionId`, validasi `MessageDigest.isEqual` *constant-time*) serta kontrol GATT `REQ_HOTSPOT` / `REQ_TUNNEL` / `STATUS` untuk membangunkan Hotspot Luring pengirim secara otomatis saat penerima mendekat, sambil menjaga `FerroDropService` pada `foregroundServiceType="dataSync"`.<br>- **Smart Transport Orchestrator (`SmartTransferOrchestrator` & `FerroDropClient`):** Perencanaan dan negosiasi otomatis lintas jalur **Wi-Fi/LAN (`HEAD /api/v1/manifest`, 400 ms)** → **Hotspot Luring (`WifiNetworkSpecifier` dengan `network.openConnection(url)` terisolasi agar internet seluler tidak terganggu)** → **BLE Proximity Handshake** → **Internet Tunnel**, lengkap dengan pengunduhan streaming (`64 KB`, sanitasi filename, pembersihan `.part_*`, dan pemindaian `MediaScanner` + indeks Rust Core FTS5).<br>- **CameraX + ZXing Smart QR Scanner (`SmartQrScannerSheet` & `FerroDropScreen`):** Pemindai QR offline open-source (`CameraX 1.4.0` `PreviewView` + `ImageAnalysis` `STRATEGY_KEEP_ONLY_LATEST` + ZXing `PlanarYUVLuminanceSource` tanpa Play Services MLKit), tombol senter, *manual fallback* `"Tempel Link / Kode QR FerroDrop"`, serta tab default **`Otomatis (Smart)`** lengkap dengan *pathway status chips*, *Smart/Browser QR switcher*, dan **`ConnectedPeerCard`** dua arah (*Unduh*, *Unduh Semua*, *Kirim Antrean*, dialog PIN, dan panduan Wi-Fi manual). |
