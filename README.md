# Blur Recents (Android)

Aplikasi Expo yang mengatur blur pada layar Recents. Ada dua fitur:
1. **Blur app ini sendiri**: isi app ini diblur saat masuk Recents. Intensitasnya bisa diatur.
2. **Blur aplikasi lain**: di layar Recents, hanya kartu app yang dipilih yang diblur. Kartu app lain tetap jelas. Ini memakai Accessibility Service.

Versi ini ditulis ulang dari nol untuk Android saja. Kodenya tidak disalin dari repo asli.

## Struktur

- `App.tsx`: layar utama (toggle, slider intensitas, izin Accessibility, daftar "Pilih app" beserta jumlah yang dipilih)
- `src/blurRecents.ts`: wrapper TypeScript untuk modul native
- `modules/blur-recents/android/.../BlurRecentsModule.kt`: modul native untuk blur app ini, daftar app, dan pengaturan
  - saat app ke background: pasang efek blur sesuai versi Android
  - saat app ke depan: lepas efek blur
  - status aktif/nonaktif, intensitas, dan daftar app pilihan disimpan di SharedPreferences
- `modules/blur-recents/android/.../RecentsBlurService.kt`: Accessibility Service untuk blur kartu app di Recents
  - saat jendela launcher berubah, service memeriksa pohon aksesibilitas: mencari node berbentuk kartu (besar, tegak) lalu mencocokkan label app di dalam/sekitar kartu itu dengan daftar "Pilih app"
  - kalau ada kartu milik app yang dipilih: ambil screenshot, potong bagian kartu itu, blur sesuai slider, lalu pasang lapisan blur tepat di atas kartu tersebut (sentuhan tetap tembus ke Recents)
  - kalau kartu bergeser (event `typeWindowContentChanged`), overlay dihitung ulang; kalau layar Recents ditinggalkan, overlay dilepas
  - screenshot dicoba ulang sekali bila gagal; kalau tetap gagal (atau di Android 11) kartu terpilih digelapkan sebagai cadangan

## Efek per versi Android

| Versi | Blur app ini | Blur kartu app lain di Recents |
|---|---|---|
| Android 11 (API 30) | Overlay gelap, kepekatan mengikuti slider | Kartu terpilih digelapkan, kepekatan mengikuti slider |
| Android 12 ke atas (API 31 ke atas) | Blur sungguhan (`RenderEffect`), radius mengikuti slider | Blur sungguhan dari potongan screenshot kartu terpilih |

Minimum Android sekarang 11 (API 30), karena Accessibility Service untuk screenshot butuh Android 11.

`FLAG_SECURE` dan `setRecentsScreenshotEnabled` tidak dipakai, karena membuat thumbnail Recents kosong dan blur tidak terlihat.

## Pengaturan saat ini

- Versi minimum: Android 11 (API 30), lewat `expo-build-properties`
- Intensitas: 0 sampai 100, default 60. Radius blur = intensitas x 0,5 dp, jadi maksimum 50 dp. Intensitas 0 berarti tanpa blur
- Status aktif/nonaktif ikut disimpan di SharedPreferences, jadi tetap seperti semula setelah app ditutup
- Package: `com.example.blurrecents` (ganti sebelum dipublikasikan)
- Pustaka tambahan: `@react-native-community/slider` 5.2.3

## Blur aplikasi lain: cara kerja dan batasan

- **Cakupan**: hanya kartu app yang dipilih di daftar "Pilih app". Kartu lain tidak ditutupi apa pun. Kalau belum ada app yang dipilih, Recents tidak di-blur sama sekali.
- **Cara menemukan kartu**: posisi kartu dibaca dari pohon aksesibilitas launcher (node yang ukurannya seperti kartu, lalu label app di dalam/tepat di atas kartu dicocokkan dengan nama app terpasang). Jadi service perlu izin membaca isi jendela (`canRetrieveWindowContent`).
- **Tergantung launcher**: kalau launcher HP tidak menampilkan kartu Recents beserta label app ke layanan aksesibilitas, kartu tidak bisa dikenali dan tidak ada yang di-blur. Hasil ini bisa dicek di logcat dengan tag `BlurRecents`.
- **Saat kartu digeser**: overlay dihitung ulang mengikuti posisi kartu terbaru.
- **Izin**: Accessibility harus diaktifkan manual di Pengaturan. App juga meminta izin screenshot lewat Accessibility.
- **Play Store**: Accessibility untuk keperluan seperti ini tidak diizinkan di Play Store. Cocok untuk APK pribadi.

## Status pengecekan

- Sudah dicek: TypeScript lolos (`npm run typecheck`), konfigurasi Expo valid, modul lokal terdeteksi autolink.
- Terkompilasi di GitHub Actions: build release (termasuk kode Kotlin) dijalankan di GitHub, bukan di sesi ini.
- Perbaikan bug terakhir:
  - "Pilih app" sekarang benar-benar dipakai: hanya kartu app yang dipilih yang diblur (sebelumnya seluruh layar Recents diblur asal ada app terpilih)
  - Deteksi layar Recents tidak lagi bergantung pada nama kelas jendela; dikenali dari adanya kartu app di jendela launcher
  - Overlay tidak lagi dihapus oleh event jendela lain yang tidak relevan (status bar, keyboard, atau event launcher sendiri)
  - Screenshot yang masih berjalan dibatalkan saat Recents ditutup; screenshot gagal dicoba ulang sekali lalu jatuh ke lapisan gelap di kartu terpilih
  - Posisi kartu diperbarui saat isi layar Recents berubah (kartu digeser)
  - Status aktif disimpan permanen, cek izin Accessibility lebih akurat, overlay tidak membuat app crash bila jendela overlay gagal dipasang
- Belum dicek: perilaku di HP sungguhan (vivo V2029), terutama apakah launcher vivo menampilkan kartu Recents beserta label app ke layanan aksesibilitas.
- Belum dicek: kompatibilitas peer dependency `@react-native-community/slider` dengan React Native 0.83.

## Build lewat GitHub Actions

Setiap push ke branch `main` atau pull request ke `main` menjalankan workflow `.github/workflows/build-apk.yml`, yang membuat APK release.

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
3. Geser slider intensitas ke sekitar 60 (0 berarti tanpa blur).
4. Nyalakan switch untuk Chrome dan WhatsApp di daftar "Pilih app" (jumlah di samping "Pilih app" menjadi "2 dipilih").
5. Buka beberapa app (Galeri, Chrome, WhatsApp, Pengaturan), lalu buka Recents.
6. Hanya kartu Chrome dan WhatsApp yang kabur; kartu Galeri dan Pengaturan tetap tajam.
7. Geser daftar kartu: kartu yang dipilih tetap kabur di posisi barunya.
8. Pilih salah satu kartu di Recents. Blur harus hilang dan app terbuka.

## Risiko yang perlu dites

- Posisi dan label kartu dibaca dari pohon aksesibilitas launcher vivo (`com.bbk.launcher2`). Kalau struktur pohonnya berbeda dari dugaan, kartu tidak terdeteksi dan tidak ada yang di-blur. Log tag `BlurRecents` (lewat `adb logcat -s BlurRecents`) menunjukkan jumlah kartu yang terbaca.
- Screenshot dan overlay bisa terlambat atau menangkap layar yang salah. Jeda 180 ms bisa perlu disesuaikan.
- Kartu yang posisinya berubah tepat saat screenshot diambil bisa meleset beberapa piksel sampai overlay dihitung ulang.
- Tidak ada layanan uji otomatis untuk fitur ini.
