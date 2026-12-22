# Kaimux (`beta`) — Agent Continuation & Completion Handoff

> **Status dokumentasi:** snapshot historis per commit `60d1560`. Peta fitur dan
> infrastruktur build di bawah masih berguna, tetapi nomor commit, daftar bug, dan
> aturan "langsung push" sudah tidak berlaku. Alur kerja saat ini: kerjakan lokal,
> tunjukkan perubahan, tunggu konfirmasi owner sebelum commit/push ke `beta`.
>
> Dokumen ini berisi audit menyeluruh kondisi repo `Shikytemo/kaimux` branch `beta` per commit `60d1560`, seluruh bug yang ditemukan, daftar fitur & UI yang perlu diselesaikan, konfigurasi Stitch MCP + InstaBox Android VM, serta instruksi build/test/push langkah demi langkah untuk agent berikutnya.

---

## 1. Status Saat Ini & Ringkasan Fitur

- **Repository / Branch:** `https://github.com/Shikytemo/kaimux` — branch aktif `beta` (commit terakhir: `60d1560`).
- **Package / Application ID:** `com.kaimux` (didefinisikan di [app/build.gradle](../app/build.gradle#L62)). **Jangan salah target `com.termux` saat `adb shell am start`!**
- **Signing Keystore Debug:** Repo menyertakan keystore seragam [app/testkey_untrusted.jks](../app/build.gradle#L112-L119) sehingga build dari **InstaBox VM** maupun **GitHub Actions** memiliki signature yang sama (aman untuk OTA update timpa APK).
- **Local Termux Rule:** **JANGAN PERNAH jalankan `./gradlew` build secara lokal di Termux HP.** Selalu commit & push ke `origin/beta`, lalu build & test di **InstaBox Android VM (`ki`)** atau **GitHub Actions**.

### Modul yang Sudah Diimplementasikan
1. **AI Agentic (`Agent`) — Multi-Provider & Full Tool Loop**
   - File utama: [AiActivity.kt](../app/src/main/java/com/termux/app/home/AiActivity.kt), [AgnesAgent.java](../app/src/main/java/com/termux/app/home/AgnesAgent.java), [AgentTools.java](../app/src/main/java/com/termux/app/home/AgentTools.java), [AiProfile.java](../app/src/main/java/com/termux/app/home/AiProfile.java), [AiProviderStore.java](../app/src/main/java/com/termux/app/home/AiProviderStore.java), [AiStreamClient.java](../app/src/main/java/com/termux/app/home/AiStreamClient.java), [AgentMemory.java](../app/src/main/java/com/termux/app/home/AgentMemory.java).
   - Mendukung multi-provider custom, streaming, mode `Agent / Plan / Chat / Command`, approval gates, undo checkpoint (`undo_last_edit`), subagent paralel (`spawn_subagent`, `spawn_subagents`), terminal session control (`list_sessions`, `open_session`, `read_terminal`, `send_command`), file/git/web/background tools, serta context pills (`@terminal`, `/...`).
2. **Music Suite (Mochy-Music Parity)**
   - File utama: [MusicActivity.kt](../app/src/main/java/com/termux/app/home/MusicActivity.kt), [MusicPlayerActivity.kt](../app/src/main/java/com/termux/app/home/MusicPlayerActivity.kt), [MusicPlayerService.java](../app/src/main/java/com/termux/app/home/MusicPlayerService.java), [MusicAudioFx.java](../app/src/main/java/com/termux/app/home/MusicAudioFx.java), [MusicPlaylists.java](../app/src/main/java/com/termux/app/home/MusicPlaylists.java), [MusicStats.java](../app/src/main/java/com/termux/app/home/MusicStats.java), [MusicFavorites.java](../app/src/main/java/com/termux/app/home/MusicFavorites.java), [MusicHistory.java](../app/src/main/java/com/termux/app/home/MusicHistory.java), [MusicDownloads.java](../app/src/main/java/com/termux/app/home/MusicDownloads.java), [UnifiedMusicProvider.java](../app/src/main/java/com/termux/app/home/UnifiedMusicProvider.java), [LyricsLoader.java](../app/src/main/java/com/termux/app/home/LyricsLoader.java), [LyricsParser.java](../app/src/main/java/com/termux/app/home/LyricsParser.java).
   - Fitur: Queue management, sinkronisasi lirik + Lyric Card dialog, Loved/Playlists/History/Downloads/Rewrap stats, playback speed + sleep timer, AudioLab DSP (10-band EQ + Bass Boost + Spatial Stage + Loudness + Crossfade), multi-source streaming + offline cache.
3. **GitHub OAuth & Repo Suite**
   - File utama: [GitHubAuth.java](../app/src/main/java/com/termux/app/home/GitHubAuth.java), [GitHubClient.java](../app/src/main/java/com/termux/app/home/GitHubClient.java), [GitHubConnectActivity.java](../app/src/main/java/com/termux/app/home/GitHubConnectActivity.java), [GitHubActivity.java](../app/src/main/java/com/termux/app/home/GitHubActivity.java), [GitHubRepoActivity.kt](../app/src/main/java/com/termux/app/home/GitHubRepoActivity.kt).
   - OAuth App Client ID: `Ov23liXXGHkF4Et7Y4pN` (Device Flow). Mendukung repo browser, branch switcher, code/README viewer, Issues, Pull Requests, dan Actions runs.
4. **In-App Realtime OTA Updater & CI Auto-Release**
   - File utama: [UpdateChecker.java](../app/src/main/java/com/termux/app/home/UpdateChecker.java), [KaimuxHomeActivity.java](../app/src/main/java/com/termux/app/home/KaimuxHomeActivity.java), [kaimux_ota_release.yml](../.github/workflows/kaimux_ota_release.yml), [app/build.gradle](../app/build.gradle#L72-L84).
   - GitHub Actions workflow `Kaimux OTA Release` sudah terverifikasi **sukses** (`run 50172484320`), menghasilkan release `v0.118.0+60d1560` dengan 4 APK multi-ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `universal`).
   - APK mendownload update langsung dari dalam aplikasi dengan progress bar & install langsung lewat `FileProvider` (`${TERMUX_PACKAGE_NAME}.fileprovider`) + izin `REQUEST_INSTALL_PACKAGES` (tanpa membuka browser).
5. **Desain 2026 Google Stitch (`Dark Emerald Obsidian`) & Bundled Fonts**
   - Tokens terpusat di [KaimuxDesign2026.kt](../app/src/main/java/com/termux/app/home/KaimuxDesign2026.kt).
   - Fonts di `app/src/main/res/font/`: `jakarta_regular.ttf`, `jakarta_medium.ttf`, `jakarta_semibold.ttf`, `jakarta_bold.ttf`, `jetbrains_mono_regular.ttf`, `jetbrains_mono_semibold.ttf`, `kaimux_sans.xml`, `kaimux_mono.xml`.
   - Sudah diterapkan & diverifikasi screenshot emulator pada **Home Dashboard** (`KaimuxHomeActivity`) dan **Agent Studio** (`AiActivity`).

---

## 2. Daftar Tugas & Bug yang WAJIB Dilanjutkan

### PRIORITAS 1 — Perbaiki Bug Kritis OTA Realtime di `UpdateChecker.java` & `KaimuxHomeActivity.java`

#### Masalah 1A: Urutan Release API GitHub Mengembalikan Tag Lama di Index 0
Saat dicek ke `https://api.github.com/repos/Shikytemo/kaimux/releases?per_page=10`, GitHub API mengembalikan:
- Index `0`: `v0.118.0-kaimux.1` (`created_at: 2026-12-17T10:30:13Z`, `published_at: 2026-12-17T10:33:37Z`, `prerelease: false`)
- Index `1`: `v0.118.0+60d1560` (`created_at: 2026-12-17T10:30:13Z`, `published_at: 2026-12-17T22:28:23Z`, `prerelease: true`)

Di [UpdateChecker.java](../app/src/main/java/com/termux/app/home/UpdateChecker.java#L101-L108), loop saat ini langsung `break` pada item non-draft pertama (`arr[0]`), sehingga **selalu memilih release lama `v0.118.0-kaimux.1`** dan melewatkan release baru `v0.118.0+60d1560` di index `1`!

**Cara memperbaiki di `UpdateChecker.java`:**
1. Ubah `GitHubClient.getReleases(...)` menjadi `per_page=15` atau pilih release non-draft yang memiliki `published_at` paling besar (ISO-8601 UTC string aman dibandingkan dengan `String.compareTo`), sekaligus pastikan release tersebut memiliki minimal 1 asset `.apk`.
2. Pastikan deteksi `newer` bekerja saat:
   - Update besar/versi: `compareVersions(tag, installedVersion(context)) > 0`
   - Update kecil/commit: `!remoteSha.isEmpty() && !remoteSha.equalsIgnoreCase(BuildConfig.KAIMUX_GIT_SHA)`
   - **Penting:** Jika APK terpasang adalah build `"dev"` (misal belum ada SHA), atau jika user menekan cek manual dan `published_at` release lebih baru, tetap deteksi dengan benar (bandingkan `tag` penuh atau `remoteSha` agar tidak false-negative).
3. Di `KaimuxHomeActivity.java`, saat ini `checkUpdates(true)` hanya dipanggil di `onCreate()` (baris 173). Tambahkan pengecekan di `onResume()` dengan **cooldown 45–60 detik** (`mLastUpdateCheckMs`) supaya saat pengguna kembali dari Terminal/aplikasi lain, update langsung terdeteksi **secara realtime** tanpa menunggu kill/restart aplikasi.
4. Tambahkan opsi/badge update yang jelas di header atau kartu Update Home (misal chip/banner klik langsung "Update tersedia: ... -> Unduh & Pasang").
5. Di `.github/workflows/kaimux_ota_release.yml`: pastikan `assets` tidak gagal jika `git push` cepat berturut-turut, dan tambahkan `concurrency` atau `fail-fast: false`.

---

### PRIORITAS 2 — Selesaikan Redesign Stitch 2026 di Music Player & Screen Lainnya

Referensi desain Google Stitch 2026 (file HTML & PNG hasil generate Stitch MCP tersimpan di scratch dir atau bisa di-generate ulang via Stitch MCP):
- Palet resmi Stitch (`Kaimux2026` di [KaimuxDesign2026.kt](../app/src/main/java/com/termux/app/home/KaimuxDesign2026.kt)):
  - `SurfaceLowest`: `#0C0F0D`
  - `SurfaceLow`: `#191C1A`
  - `Bg`: `#111412`
  - `Surface`: `#1D201E`
  - `SurfaceHigh`: `#282B28`
  - `SurfaceHighest`: `#323533`
  - `Accent` (Primary Mint): `#B1F2CA`
  - `AccentContainer`: `#96D5AF`
  - `AccentDeep` (Secondary Container): `#0E5137`
  - `OnAccentDeep`: `#84C2A1`
  - `TextMain`: `#E1E3DF`
  - `TextDim`: `#C0C9C0`
  - `Hairline`: `#404942`
  - `Outline`: `#8A938B`
  - `Danger`: `#FFB4AB` / `DangerBg`: `#93000A`

#### File UI yang Masih Setengah Monokrom / Belum Sepenuhnya Stitch 2026:
1. **[MusicPlayerActivity.kt](../app/src/main/java/com/termux/app/home/MusicPlayerActivity.kt):**
   - Baris `605-614`: Seekbar `SliderDefaults.colors` masih memakai `thumbColor = Color.White`, `inactiveTrackColor = Color.White.copy(alpha = 0.4f)`, ubah ke `Kaimux2026.Accent` (`#B1F2CA`) + `Kaimux2026.Hairline` & `Kaimux2026.Mono` untuk durasi.
   - Baris `624-634`: Timestamp durasi pakai `Kaimux2026.Mono` dan `Kaimux2026.TextDim`.
   - Baris `690-763`: Pill `Speed`, `Sleep`, dan `AudioLab` masih memakai `Color.White` & `Color(0xFF2A2A2E)` & `Color(0xFF070708)`. Ubah ke pill Stitch (`active`: `Kaimux2026.AccentDeep` bg + `Kaimux2026.Accent` border & text; `inactive`: `Kaimux2026.SurfaceLowest` + `Kaimux2026.Hairline` + `Kaimux2026.TextDim`).
   - Baris `861-982` (`AudioLab DSP` BottomSheet): Background `ModalBottomSheet` masih `Color(0xFF111113)`, tombol `AKTIF/MATI`, chip preset EQ, dan chip Crossfade masih `Color.White` / `Color(0xFF1E1E22)` / `Color(0xFF27272A)`. Ganti ke `Kaimux2026.Surface` / `Kaimux2026.Accent` / `Kaimux2026.AccentDeep` / `Kaimux2026.Mono`.
   - Baris `992-1015` (`LyricCardDialog`): Ganti `Color(0xFF111113)` & `Color.White` ke `Kaimux2026`.
   - Baris `1170-1250` (`TransportRow`): Play/Pause button & active Shuffle/Repeat pills masih `Color.White` & `Color(0xFF2A2A2E)` — ubah ke Mint Glow (`Kaimux2026.Accent` pill button + icon `onPrimary` `#003923`, atau `AccentDeep` toggle pill) sesuai desain `stitch_music.png`!
2. **[MusicActivity.kt](../app/src/main/java/com/termux/app/home/MusicActivity.kt):**
   - Baru `MusicScreen()`, `glassBrush()`, `glassBorder`, dan `LibraryChip()` yang memakai `Kaimux2026`.
   - Periksa baris `1295-2390`: Search bar, mini player bar, track rows, playlist cards (`Color(0xFF141615)`, `Color(0xFF1A1A1D)`, `Color(0xFF161618)`, `Color(0xFF3A3A40)`), Rewrap Stats cards (`Total Putar`, `Waktu Dengar`), dan dialog playlist — selaraskan semuanya ke `Kaimux2026.SurfaceLowest`, `Kaimux2026.Surface`, `Kaimux2026.Accent`, `Kaimux2026.AccentDeep`, `Kaimux2026.Sans`, dan `Kaimux2026.Mono`.
   - Pertimbangkan menambahkan **Featured Now Playing Glass Hero Card** atau **Segmented Pill Bar** (Library | Playlists | EQ & FX | Stats) di bagian atas seperti pada preview Stitch `stitch_music.png`.
3. **[GitHubActivity.java](../app/src/main/java/com/termux/app/home/GitHubActivity.java), [GitHubConnectActivity.java](../app/src/main/java/com/termux/app/home/GitHubConnectActivity.java), [FileBrowserActivity.java](../app/src/main/java/com/termux/app/home/FileBrowserActivity.java), [TextEditorActivity.java](../app/src/main/java/com/termux/app/home/TextEditorActivity.java):**
   - [GitHubRepoActivity.kt](../app/src/main/java/com/termux/app/home/GitHubRepoActivity.kt) sudah memakai `Kaimux2026`. Cek layout XML (`activity_kaimux_github.xml`, `activity_kaimux_github_connect.xml`, `activity_kaimux_file_browser.xml`, `activity_kaimux_text_editor.xml`) dan pastikan semuanya memakai `@drawable/bg_kaimux_ambient`, card glass `#1D201E`, hairline `#404942`, dan font `kaimux_sans`/`kaimux_mono` agar konsisten 100% dengan Home/AI/Music.
4. **[activity_kaimux_home.xml](../app/src/main/res/layout/activity_kaimux_home.xml):**
   - Saat ini Home sudah bagus (`ss_home.png`), tapi cek tombol/chips di Home (`pkg update`, `git status`, `ls -la`, `df -h`) apakah memakai `@font/kaimux_mono` dan apakah kartu GitHub / Files / Music / Agent bisa dibuat lebih mirip bento layout Stitch (`stitch_home.png`) jika user menginginkan penyempurnaan visual lebih jauh.

---

### PRIORITAS 3 — Verifikasi Visual Emulator untuk Semua Screen & Alur OTA Nyata

Pada sesi sebelumnya, baru **2 screen** yang sudah difoto & diverifikasi langsung di emulator (`ss_home.png` dan `ss_ai_v2.png`):
- **Home** (`KaimuxHomeActivity`) ✅
- **Agent Studio** (`AiActivity`) ✅

**Yang BELUM diverifikasi lewat screenshot emulator nyata:**
1. **`MusicActivity` & `MusicPlayerActivity`**:
   - Perlu catatan: di `AndroidManifest.xml`, `MusicActivity`, `MusicPlayerActivity`, `GitHubActivity`, `GitHubConnectActivity`, `FileBrowserActivity`, dan `TextEditorActivity` berstatus `android:exported="false"`.
   - Karena `exported="false"`, **`adb shell am start` langsung ke activity tersebut akan terkena `SecurityException`**.
   - **Cara test di emulator:** Buka `KaimuxHomeActivity` (exported) -> gunakan `adb shell uiautomator dump /sdcard/ui.xml` atau extra intent / tap koordinat di dock bawah (`Music`, `Files`, `GitHub`, atau card `Tanya Agent`) -> tunggu 3s -> ambil screenshot -> cek pakai tool gambar (`read_file`) untuk memastikan **tidak ada teks terpotong, overlap, atau kontras rusak** (seperti bug placeholder composer di `AiActivity` yang sempat tertangkap lewat screenshot!).
2. **Simulasi Alur Chat Agentic (`AiActivity`):** Verifikasi tampilan bubble pesan, `DiffRow` bernomor baris, `StepRow`, dan `ApproveCard` secara visual.
3. **Verifikasi Alur OTA End-to-End:**
   - Install APK commit sebelumnya di emulator VM, lalu biarkan aplikasi mengecek GitHub Releases (`Shikytemo/kaimux`) -> pastikan dialog `"Pembaruan Kaimux"` muncul untuk release `v0.118.0+<latest_sha>`, tes download ke cache, dan verifikasi intent installer `PackageInstaller` terbuka tanpa crash `FileUriExposedException` / permission error!

---

## 3. Referensi Infrastruktur Build, VM, & Google Stitch MCP

### Google Stitch MCP (Desain 2026)
- **Endpoint:** `https://stitch.googleapis.com/mcp`
- **Header Wajib (juga untuk download URL HTML & PNG):** `X-Goog-Api-Key: <ambil dari ~/.kaimux-agent/mcp.json atau ~/.gemini/antigravity-cli/mcp_config.json>`
- **Project ID:** `projects/16086155726821424464` ("Kaimux 2026 Mobile Suite")
- **Model ID:** `GEMINI_3_8_FLASH`
- **Config Files (berisi credential Stitch MCP):**
  - `/data/data/com.termux/files/home/.kaimux-agent/mcp.json`
  - `/data/data/com.termux/files/home/.gemini/antigravity-cli/mcp_config.json`
- **Preview Hasil Generate Stitch Tersimpan:**
  - Agent Studio: `/data/data/com.termux/files/home/.gemini/antigravity-cli/brain/79ab1ffb-6275-416d-911c-0249b67a9463/scratch/stitch_agent.html` & `stitch_design.png`
  - Home Dashboard: `/data/data/com.termux/files/home/.gemini/antigravity-cli/brain/79ab1ffb-6275-416d-911c-0249b67a9463/scratch/stitch_home.html` & `stitch_home.png`
  - Music Player: `/data/data/com.termux/files/home/.gemini/antigravity-cli/brain/79ab1ffb-6275-416d-911c-0249b67a9463/scratch/stitch_music.html` & `stitch_music.png`

### InstaBox Android Build & Test VM (`ki`)
- **Machine ID:** `m_agrhnmdzpakx4mxtecfjdsiyxm`
- **API Key:** `<gunakan INSTABOX_API_KEY dari sesi / env user>`
- **Exec Endpoint:** `POST https://api.instabox.sh/v1/machines/m_agrhnmdzpakx4mxtecfjdsiyxm/exec`
  - Header: `Authorization: Bearer <INSTABOX_API_KEY>`
  - Body JSON field **HARUS `"cmd"`** (bukan `"command"`!).
  - Catatan: `/exec` memotong stdout di ~786 KB; untuk mengambil file APK ~50 MB ke lokal gunakan `ThreadPoolExecutor` + `dd` chunks 512 KB `base64 -w0`.
- **Emulator ADB Target:** `127.0.0.1:5555` (`ABI=x86_64`, resolusi `720x1280`).
  - Saat install APK di emulator VM, pakai `--no-streaming` dan APK **`termux-app_apt-android-7-debug_x86_64.apk`**:
    `adb -s 127.0.0.1:5555 install --no-streaming -r -d app/build/outputs/apk/debug/termux-app_apt-android-7-debug_x86_64.apk`
  - Untuk screenshot tanpa hasil 0 byte, selalu pakai:
    `adb -s 127.0.0.1:5555 shell screencap -p /sdcard/ss.png && adb -s 127.0.0.1:5555 pull /sdcard/ss.png /tmp/ss.png`
- **APK Output untuk HP User (ARM64):**
  - Path di VM: `/data/home/kaimux/app/build/outputs/apk/debug/termux-app_apt-android-7-debug_arm64-v8a.apk`
  - Path download lokal yang diharapkan user: `/data/data/com.termux/files/home/kaimux-beta-arm64-v8a.apk`

### GitHub Actions OTA Pipeline
- Workflow: [.github/workflows/kaimux_ota_release.yml](../.github/workflows/kaimux_ota_release.yml)
- Trigger: setiap `push` ke branch `beta` atau `master` + `workflow_dispatch`.
- Build command di CI: `./gradlew assembleDebug -PappVersionName="$OTA_VER"` (format `0.118.0+<7char_sha>` sesuai `validateVersionName` semver di `app/build.gradle`).
- Release publish: otomatis membuat/update GitHub Release `v0.118.0+<7char_sha>` (prerelease untuk branch `beta`) berisi 4 APK multi-ABI.

---

## 4. Checklist Eksekusi Cepat untuk Agent Berikutnya

1. **Perbaiki `UpdateChecker.java`:**
   - Iterasi semua release dari `getReleases`, skip `draft == true` & skip release tanpa asset `.apk`, lalu pilih yang **`published_at` paling baru** (`String.compareTo`), bukan langsung `break` pada index `0`!
   - Tambahkan dukungan `per_page=15`.
2. **Perbaiki `KaimuxHomeActivity.java`:**
   - Panggil `checkUpdates(true)` di `onResume()` dengan cooldown 60 detik (`SystemClock.elapsedRealtime()`) agar pengecekan OTA benar-benar realtime.
   - Uji coba alur check -> dialog -> download ke `cacheDir/updates/kaimux-update.apk` -> `FileProvider` install intent di emulator VM.
3. **Selesaikan Stitch 2026 UI di `MusicPlayerActivity.kt` & `MusicActivity.kt`:**
   - Ganti seluruh sisa `Color.White`, `Color(0xFF070708)`, `Color(0xFF111113)`, `Color(0xFF1A1A1D)`, `Color(0xFF1E1E22)`, `Color(0xFF27272A)`, `Color(0xFF141615)`, `Color(0xFF3A3A40)` dengan token `Kaimux2026` (`Bg`, `SurfaceLowest`, `Surface`, `SurfaceHigh`, `Accent`, `AccentDeep`, `TextMain`, `TextDim`, `Hairline`) & tipografi `Kaimux2026.Sans` / `Kaimux2026.Mono`.
   - Opsional: selaraskan juga layar XML (`GitHubActivity`, `GitHubConnectActivity`, `FileBrowserActivity`, `TextEditorActivity`) dengan warna & glass tokens Stitch 2026.
4. **Commit & Push langsung ke `origin/beta`:**
   - User menginginkan **setiap update kecil maupun besar langsung di-commit & di-push** agar CI OTA langsung memproduksi build terbaru.
5. **Verifikasi di InstaBox VM (`ki`):**
   - Pull `origin/beta`, `./gradlew assembleDebug`, install APK `x86_64` ke `127.0.0.1:5555`.
   - Ambil & cek screenshot visual Home, Agent Studio, Music Library, Now Playing, dan GitHub Suite.
   - Download `termux-app_apt-android-7-debug_arm64-v8a.apk` hasil build terbaru ke `/data/data/com.termux/files/home/kaimux-beta-arm64-v8a.apk` dan pastikan GitHub Actions run sukses.
