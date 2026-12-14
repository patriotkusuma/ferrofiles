<p align="center">
  <img src="assets/ferrofiles-logo.png" alt="FerroFiles Logo" width="320" />
</p>

<h1 align="center">FerroFiles</h1>

<p align="center">
  <strong>Zero-lag Android File Explorer, Gallery, Media Player, Archive Manager &amp; WhatsApp Attachment Bridge</strong><br/>
  Powered by a <strong>Rust Core Engine</strong> (<code>jwalk</code> + <code>rayon</code> + SQLite WAL/FTS5 + <code>blake3</code>) and <strong>Jetpack Compose Material 3</strong>.
</p>

---

## Ringkasan / Overview

**FerroFiles** mengatasi lambatnya file manager, galeri bawaan, dan system file picker Android pada perangkat dengan **50.000 hingga 500.000+ file** (foto resolusi tinggi, video, backup media, serta arsip multi-volume). Traversal, indexing FTS5, deduplikasi 2 tahap BLAKE3, kompresi/ekstraksi arsip Pure-Rust, dan enkripsi vault dieksekusi di library native `libferrofiles_core.so`, sementara antarmuka dibangun dengan **Kotlin + Jetpack Compose + Media3 + Coil 3**.

---

## Video Showcase UI

<div align="center">

<video src="https://github.com/patriotkusuma/ferrofiles/raw/main/assets/ferrofiles-showcase.mp4" controls="controls" muted="muted" playsinline="playsinline" width="360">
  <a href="assets/ferrofiles-showcase.mp4">Tonton Video Showcase UI FerroFiles (MP4, 1080×1920, 50s)</a>
</video>

<br/>

**[Tonton / Buka Video Showcase (`assets/ferrofiles-showcase.mp4`)](assets/ferrofiles-showcase.mp4)** · **[Unduh Video & APK di GitHub Release `v0.2.0`](https://github.com/patriotkusuma/ferrofiles/releases/tag/v0.2.0)**

</div>

- **Durasi & Resolusi:** 50 detik • `1080×1920` @ 30 fps (`H.264` + `AAC`, Remotion Showcase + voiceover Bahasa Indonesia).
- **Isi Showcase:** Glassmorphic Explorer dual-pane, Zero-Lag Gallery & Media3 Player pinch-to-zoom, Built-in PDF/Docs Viewer, Cleaner BLAKE3 Duplicate + Media Compress + File Convert, Storage Donut Chart, serta **FerroDrop Smart Auto Transfer**.

---

## Fitur Utama / Key Features

- **File Explorer (Single & Dual-Pane + Multi-Tab):**
  - Mode tampilan **List View** (Material Icons per tipe file) dan **Grid View** (thumbnail hardware-accelerated via Coil 3 + fallback ikon).
  - **Multi-Tab** & **Dual-Pane Split View** untuk copy/move antar panel secara cepat.
  - Pencarian instan **SQLite FTS5** lintas ratusan ribu file, sort multi-kriteria, filter kategori, tampilkan file tersembunyi, **Batch Rename**, **Trash & Restore** (`.ferrofiles_trash`), serta dialog **Properties + SHA-256 Hash**.
- **Zero-Lag Gallery Mode:**
  - Timeline kronologis dengan header tanggal, **Fast Date Scrubber**, dan **Pinch-to-Zoom** kerapatan grid (`3x` / `4x` / `5x`).
  - **Smart Albums** (*Camera*, *WhatsApp Images*, *WhatsApp Video*, *Screenshots*, *Downloads*) melalui query indeks SQLite v2 (`idx_files_gallery`) dengan fallback cepat `MediaStore`.
  - Pipeline **Coil 3 `SingletonImageLoader`** (`25%` memory cache, `512 MB` disk cache, `VideoFrameDecoder`, hardware downsampling tanpa *recomposition storm*) serta long-press **Multi-Select** (*Share*, *Send to WhatsApp*, *Trash / Delete Forever*).
- **Built-in Media3 Player, Pinch-to-Zoom & Document Previewer:**
  - `HorizontalPager` unified viewer dengan **Pinch-to-Zoom** (foto) serta kontrol video lengkap: gestur swipe **Brightness** (kiri) & **Volume** (kanan), **Lock Screen**, kecepatan putar (`0.5x–2.0x`), **Picture-in-Picture (PiP)**, subtitle eksternal (`.srt` / `.vtt`), serta tombol **Share**.
  - **Built-in Document Previewer:** Rendering PDF multi-halaman via `android.graphics.pdf.PdfRenderer` dan viewer/editor cepat untuk `.txt`, `.md`, `.json`, `.xml`, `.csv`, `.log`.
- **File Convert & Media Compress:**
  - Konversi format batch (gambar `JPG`/`PNG`/`WEBP`, gabung gambar ke **PDF**, maupun ekstrak halaman **PDF** ke gambar) serta kompresi foto/video berbasis `MediaCodec` + JPEG/WebP scaling hemat ruang.
- **Cleaner & 2-Stage BLAKE3 Duplicate Detector:**
  - Tab **Large Files (`> 50 MB`)**, **Duplicates** (2-stage *size `HAVING COUNT(*) > 1` + partial/full BLAKE3* dengan preset `>= 100 KB Fast` / `>= 1 KB Deep` dan tombol *Keep Newest / Keep Oldest*), dan **Junk & Empty Folders** (`.tmp`, `.log`, `.bak`).
  - Dilengkapi **multi-select checkbox**, **thumbnail preview**, **buka/preview file langsung**, **Share**, **Move to Trash**, **Delete Forever**, dan pruning indeks SQLite instan (`removePathsFromIndex`).
- **Animated Storage Dashboard:**
  - Dukungan **multi-volume** (*Internal Storage*, *MicroSD*, *USB OTG*) dengan *animated fluid wave gauge* dan *multi-segment donut chart* per kategori file.
- **FerroDrop Cross-Platform Transfer (LAN, Hotspot Luring, BLE & Internet Tunnel):**
  - **Smart Auto Transfer:** Pilih jalur tercepat secara otomatis antara **Wi-Fi / LAN**, **BLE Proximity + `LocalOnlyHotspot` AP** (`WifiNetworkSpecifier` dengan deteksi gateway dinamis `LinkProperties`), hingga **Internet SSH Reverse Tunnel** (Pinggy HTTPS / Custom SSH VPS).
  - **Pengguna Sekitar & Konfirmasi 2 Arah:** Deteksi otomatis perangkat di Wi-Fi LAN (`_ferrodrop._tcp.`) maupun Bluetooth sekitar; ketuk **Hubungkan** akan memunculkan dialog **Terima & Hubungkan / Tolak** di HP tujuan.
  - **Saling Kirim Dua Arah + Thumbnail & Preview:** Kedua perangkat bisa saling mengirim file tanpa membalik peran server (`POST /api/v1/session/sync`), lengkap dengan thumbnail (`/api/v1/thumbnail/<id>`) dan tap-to-preview sebelum menyimpan ke `Downloads/FerroFiles Drop`.
- **Private Vault & Biometric Lock:**
  - Enkripsi lokal **XChaCha20-Poly1305** di Rust dengan proteksi kunci master **Android Keystore (`AES/GCM/NoPadding`)** dan **BiometricPrompt** (serta opsi *Biometric App Lock*).
- **Remote & Cloud Storage (Modular):**
  - Klien **SFTP** (password & PEM SSH private key) dan **WebDAV / Nextcloud** (termasuk bridge konfigurasi untuk Google Drive, OneDrive, Dropbox, dan S3-compatible) dengan kredensial terenkripsi Android Keystore.
- **Full Pure-Rust Archive Manager & Split Volumes:**
  - **Browse, Preview, Selective Extract, Smart Extract & Test Integrity** tanpa ekstrak penuh untuk `.zip` (`.apk`/`.xapk`/`.jar`/`.cbz`), `.7z` (LZMA/LZMA2/PPMd + AES-256), `.rar` (RAR4/RAR5), `.tar`, `.tar.gz`/`.tgz`, `.tar.bz2`/`.tbz2`, `.tar.xz`/`.txz`, `.tar.zst`/`.tzst`, dan `.gz`/`.bz2`/`.xz`/`.zst`.
  - **Kompresi & Split Volume:** Buat `.zip` (Store/Fast/Normal/Max + AES-256), `.7z` (LZMA2 + AES-256), `.tar`, `.tar.gz` dengan opsi pemecahan volume otomatis (**25 MB**, **100 MB WhatsApp**, **2 GB**, atau kustom).
  - Proteksi **Anti Zip-Slip & Anti Zip-Bomb**, **Foreground Service** (`ArchiveWorkService`) dengan notifikasi progres + tombol **Cancel**, serta **System `ACTION_VIEW`** untuk membuka lampiran langsung dari WhatsApp / aplikasi lain.
- **WhatsApp Bridge / Fast Attachment Picker:**
  - `FerroDocumentsProvider` sebagai Root Provider di Android System Picker, `PickerActivity` (`ACTION_GET_CONTENT` / `ACTION_PICK` dengan Gallery Grid & FTS5 Search), dan aksi **Send to WhatsApp** (*As Media* atau *As Document* tanpa kompresi).

---

## Arsitektur / Architecture

```text
ferrofiles/
├── rust-core/          # Rust Core Engine (libferrofiles_core.so)
│   ├── src/
│   │   ├── scanner.rs  # Parallel directory traversal (jwalk + rayon)
│   │   ├── db.rs       # SQLite WAL + FTS5 + v2 gallery/dedup indices + Trash
│   │   ├── dedup.rs    # 2-stage BLAKE3 duplicate detector
│   │   ├── archive.rs  # Pure-Rust multi-format & split-volume archive engine
│   │   ├── vault.rs    # XChaCha20-Poly1305 file encryption
│   │   ├── hasher.rs   # SHA-256 & BLAKE3 hashing
│   │   └── jni_bridge.rs
│   └── Cargo.toml
├── android-app/        # Kotlin + Jetpack Compose Material 3 Android App
│   ├── app/src/main/jniLibs/arm64-v8a/libferrofiles_core.so
│   └── ...
├── promo-video/        # Proyek Remotion 1080x1920 UI Showcase + Afri VO
├── assets/             # App icon SVG/PNG, brand logo & ferrofiles-showcase.mp4
└── docs/PRD.md         # Product Requirements Document lengkap
```

---

## Build Flavors

| Flavor | Target Distribusi | Izin Penyimpanan | BuildConfig Flag |
| :--- | :--- | :--- | :--- |
| **`full`** | GitHub Releases / Sideload / F-Droid | `MANAGE_EXTERNAL_STORAGE` (Akses POSIX penuh via Rust Core) | `HAS_ALL_FILES_ACCESS = true` |
| **`play`** | Google Play Store | Granular Media (`READ_MEDIA_*`) / Scoped Storage | `HAS_ALL_FILES_ACCESS = false` |

---

## Cara Build / Build Instructions

### Prasyarat
- **JDK 17+** (diuji dengan JDK 21) & **Android SDK Platform 34** + Build Tools `34.0.0`
- Prebuilt native library `android-app/app/src/main/jniLibs/arm64-v8a/libferrofiles_core.so` sudah disertakan di repositori, sehingga build Android dapat langsung dijalankan tanpa toolchain Rust.
- *(Opsional jika ingin rebuild `rust-core`)*: Rust toolchain, target `aarch64-linux-android`, `cargo-ndk`, dan Android NDK `26.3.11579264`.

### 1. Uji & Compile Rust Core (Opsional)
```bash
cd rust-core
cargo test
cargo ndk -t arm64-v8a -o ../android-app/app/src/main/jniLibs build --release
```

### 2. Build Android Debug APK
```bash
cd android-app
# Linux / macOS
./gradlew assembleFullDebug --no-daemon
./gradlew assemblePlayDebug --no-daemon

# Windows PowerShell
.\gradlew.bat assembleFullDebug --no-daemon
.\gradlew.bat assemblePlayDebug --no-daemon
```

### 3. Build Signed Release APK
Secara default, jika `android-app/keystore.properties` belum ada, Gradle memakai debug keystore lokal sebagai fallback agar CI maupun clone publik tetap dapat mem-build release. Untuk menandatangani dengan keystore rilis sendiri, buat `android-app/keystore.properties`:

```properties
storeFile=/path/to/your-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=YOUR_KEY_ALIAS
keyPassword=YOUR_KEY_PASSWORD
```

Lalu jalankan:
```bash
cd android-app
./gradlew assembleFullRelease assemblePlayRelease --no-daemon
```

APK hasil build berada di:
- `android-app/app/build/outputs/apk/full/release/app-full-release.apk`
- `android-app/app/build/outputs/apk/play/release/app-play-release.apk`

---

## Unduh Rilis / Download Releases

APK siap pasang (`v0.2.0` Release APK + Video Showcase) tersedia di halaman **[GitHub Releases](https://github.com/patriotkusuma/ferrofiles/releases/latest)**:

- **`FerroFiles-v0.2.0-full-arm64-v8a-release.apk`** — Varian Full (`MANAGE_EXTERNAL_STORAGE`) untuk sideloading.
- **`FerroFiles-v0.2.0-play-arm64-v8a-release.apk`** — Varian Scoped Storage (Google Play compatible).
- **`FerroFiles-v0.2.0-showcase.mp4`** — Video demo UI & fitur (`1080×1920`, 50 detik).

---

## Dokumentasi

Lihat spesifikasi arsitektur, alur UX WhatsApp Bridge, dan detail engine pada [Product Requirements Document (`docs/PRD.md`)](docs/PRD.md).
