# Blur Recents (Android)

Aplikasi Expo yang mengatur blur pada layar Recents. Ada dua fitur:
1. **Blur app ini sendiri**: isi app ini diblur saat masuk Recents. Intensitasnya bisa diatur.
2. **Blur aplikasi lain**: layar Recents diblur setiap kali dibuka, selama ada app yang dipilih. Ini memakai Accessibility Service.

Versi ini ditulis ulang dari nol untuk Android saja. Kodenya tidak disalin dari repo asli.

## Struktur

- `App.tsx`: layar utama (toggle, slider intensitas, izin Accessibility, daftar app)
- `src/blurRecents.ts`: wrapper TypeScript untuk modul native
- `modules/blur-recents/android/.../BlurRecentsModule.kt`: modul native untuk blur app ini, daftar app, dan pengaturan
  - saat app ke background: pasang efek blur sesuai versi Android
  - saat app ke depan: lepas efek blur
  - status aktif/nonaktif, intensitas, dan daftar app pilihan disimpan di SharedPreferences
- `modules/blur-recents/android/.../RecentsBlurService.kt`: Accessibility Service untuk blur layar Recents
  - saat Recents terbuka dan ada app pilihan: ambil screenshot, blur, lalu tutup layar Recents dengan hasilnya
  - saat pindah ke app lain atau Recents ditutup: overlay dilepas

## Efek per versi Android

| Versi | Blur app ini | Blur layar Recents |
|---|---|---|
| Android 11 (API 30) | Overlay gelap, kepekatan mengikuti slider | Overlay gelap, kepekatan mengikuti slider (tanpa screenshot blur) |
| Android 12 ke atas (API 31 ke atas) | Blur sungguhan (`RenderEffect`), radius mengikuti slider | Blur sungguhan dari screenshot |

Minimum Android sekarang 11 (API 30), karena Accessibility Service untuk screenshot butuh Android 11.

`FLAG_SECURE` dan `setRecentsScreenshotEnabled` tidak dipakai, karena membuat thumbnail Recents kosong dan blur tidak terlihat.

## Pengaturan saat ini

- Versi minimum: Android 11 (API 30), lewat `expo-build-properties`
- Intensitas: 0 sampai 100, default 60. Radius blur = intensitas x 0,5 dp, jadi maksimum 50 dp. Intensitas 0 berarti tanpa blur
- Status aktif/nonaktif ikut disimpan di SharedPreferences, jadi tetap seperti semula setelah app ditutup
- Package: `com.example.blurrecents` (ganti sebelum dipublikasikan)
- Pustaka tambahan: `@react-native-community/slider` 5.2.3

## Blur aplikasi lain: batasan

- **Cakupan**: yang diblur adalah seluruh layar Recents, bukan thumbnail app tertentu. Posisi thumbnail berbeda di tiap HP, dan tidak ada cara andal untuk menutup satu app saja.
- **Aturan pemicu**: Recents diblur setiap kali dibuka, selama ada app yang dipilih. App pilihan tidak dicek apakah benar-benar ada di Recents.
- **Deteksi Recents**: dicocokkan dari nama jendela (`Recents`, `Overview`, `quickstep`). Nama ini berbeda di tiap merek HP, jadi bisa tidak terdeteksi di HP tertentu.
- **Izin**: Accessibility harus diaktifkan manual di Pengaturan. App juga meminta izin screenshot lewat Accessibility.
- **Play Store**: Accessibility untuk keperluan seperti ini tidak diizinkan di Play Store. Cocok untuk APK pribadi.

## Status pengecekan

- Sudah dicek: TypeScript lolos (`npm run typecheck`), konfigurasi Expo valid, modul lokal terdeteksi autolink.
- Terkompilasi di GitHub Actions: build release (termasuk kode Kotlin) dijalankan di GitHub, bukan di sesi ini.
- Perbaikan bug terakhir: status aktif disimpan permanen, cek izin Accessibility lebih akurat, screenshot yang masih berjalan dibatalkan saat Recents ditutup, overlay cadangan mengikuti slider dan tidak membuat app crash bila jendela overlay gagal dipasang.
- Belum dicek: perilaku di HP sungguhan, termasuk deteksi Recents, screenshot, dan slider.
- Belum dicek: kompatibilitas peer dependency `@react-native-community/slider` dengan React Native 0.83.

## Build lewat GitHub Actions

Setiap push ke branch `main` menjalankan workflow `.github/workflows/build-apk.yml`, yang membuat APK release.

1. Buka tab **Actions** di GitHub repo ini.
2. Pilih run terbaru, lalu unduh artifact `blur-recents-release-apk` di bagian bawah halaman.
3. Ekstrak file zip-nya dan pasang `app-release.apk` di HP. Izinkan pasang dari sumber itu saat diminta.

Catatan:
- APK release ditandatangani dengan kunci debug. Cukup untuk uji pribadi, tapi tidak untuk Play Store.
- Build bisa gagal jika ada kesalahan kompilasi. Log errornya ada di tab Actions.

## Cara uji

**Blur app ini**
1. Nyalakan toggle "Aktifkan blur".
2. Geser slider ke sekitar 60 supaya blur kelihatan jelas.
3. Tekan Home, lalu buka Recents, dan lihat thumbnail "Blur Recents".

**Blur aplikasi lain**
1. Tekan tombol "Buka pengaturan Accessibility", lalu aktifkan "Blur Recents".
2. Kembali ke app. Status Accessibility harus berubah menjadi Aktif.
3. Centang satu atau lebih app di daftar.
4. Buka beberapa app, lalu buka Recents. Layar Recents seharusnya diblur.
5. Pilih salah satu kartu app di Recents. Blur harus hilang dan app terbuka.

## Risiko yang perlu dites

- Deteksi Recents bisa gagal di HP tertentu. Kalau itu terjadi, nama jendela Recents di HP tersebut perlu dicek.
- Screenshot dan overlay bisa terlambat atau menangkap layar yang salah. Jeda 200 ms bisa perlu disesuaikan.
- Overlay bisa hilang sendiri jika ada event jendela lain saat Recents terbuka.
- Tidak ada layanan uji otomatis untuk fitur ini.
