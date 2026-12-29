# Blur Recents (Android)

Aplikasi Expo yang menutupi layarnya saat masuk layar Recents. Saat app di depan, screenshot tetap bisa diambil. Intensitas blur bisa diatur dari dalam app.

Versi ini ditulis ulang dari nol untuk Android saja. Kodenya tidak disalin dari repo asli.

## Struktur

- `App.tsx`: layar utama (toggle, status, slider intensitas, contoh data)
- `src/blurRecents.ts`: wrapper TypeScript untuk `enable`, `disable`, `isEnabled`, `setIntensity`, `getIntensity`
- `modules/blur-recents/android/.../BlurRecentsModule.kt`: modul native Kotlin
  - saat app ke background: nyalakan `FLAG_SECURE`, pasang efek sesuai versi Android, dan atur thumbnail Recents (Android 13+)
  - saat app ke depan: lepas efek dan kembalikan pengaturan semula
  - intensitas disimpan di SharedPreferences, jadi tetap ada setelah app ditutup

## Efek per versi Android

| Versi | Efek | Catatan |
|---|---|---|
| Android 10 dan 11 (API 29 sampai 30) | Overlay gelap, kepekatan mengikuti slider | Tidak ada blur sungguhan |
| Android 12 (API 31 sampai 32) | Blur sungguhan (`RenderEffect`), radius mengikuti slider | Tidak ada pengaturan thumbnail Recents |
| Android 13 ke atas (API 33 ke atas) | Blur sungguhan, plus pengaturan thumbnail Recents | Cakupan penuh |

Semua versi memakai `FLAG_SECURE`.

## Pengaturan saat ini

- Versi minimum: Android 10 (API 29), lewat `expo-build-properties`
- Intensitas: 0 sampai 100, default 60. Radius blur = intensitas x 0,5 dp, jadi maksimum 50 dp
- Overlay di Android 10 dan 11: opacity maksimum 90%
- Package: `com.example.blurrecents` (ganti sebelum dipublikasikan)
- Pustaka tambahan: `@react-native-community/slider` 5.2.3

## Status pengecekan

- Sudah dicek: TypeScript lolos (`npm run typecheck`), konfigurasi Expo valid, modul lokal terdeteksi autolink.
- Belum dicek: kode Kotlin belum dikompilasi. Sesi tempat kode ini dibuat tidak punya Android SDK.
- Belum dicek: perilaku di HP sungguhan, termasuk slider dan efek di setiap versi.
- Belum dicek: kompatibilitas peer dependency `@react-native-community/slider` dengan React Native 0.83.

## Cara build APK

Build perlu Android SDK, baik lewat PC dengan Android Studio maupun layanan cloud EAS Build (perlu akun Expo).

```bash
npm install
npx expo run:android                  # dengan Android Studio dan HP yang terhubung via USB debugging
```

Atau dengan EAS Build:

```bash
npx eas-cli build:configure
npx eas-cli build -p android --profile preview
```

## Cara uji

1. Pasang APK di HP Android (uji minimal satu HP Android 10 atau 11, dan satu Android 12 ke atas).
2. Nyalakan toggle "Aktifkan blur".
3. Geser slider, lalu tutup dan buka lagi app. Nilainya harus tetap.
4. Tekan Home, lalu buka Recents, dan periksa thumbnail app.

## Risiko yang perlu dites

- `FLAG_SECURE` bisa membuat thumbnail tampil hitam atau kosong, sehingga blur tidak terlihat di Recents. Ini perilaku sistem Android dan bisa berbeda antar HP.
- Overlay dan blur dipasang saat `OnActivityEntersBackground`. Jika thumbnail masih menampilkan isi app, perlu mengganti waktu pemasangan.
- Bug kedip dari repo asli tetap berlaku di bawah Android 13 dengan gesture navigation.
- Tidak ada layanan uji otomatis untuk fitur ini.

## Build lewat GitHub Actions

Cara ini tidak butuh komputer dengan Android SDK. Setiap push ke branch `main` menjalankan workflow `.github/workflows/build-apk.yml`.

1. Push repo ke GitHub (repo private disarankan).
2. Buka tab **Actions**, pilih run terbaru, lalu unduh artifact `blur-recents-debug-apk`.
3. Buka file APK di HP dan izinkan pasang dari sumber lain.

Catatan:
- Build pertama kemungkinan gagal karena belum pernah dijalankan. Log error ada di tab Actions.
- APK debug cukup untuk uji pribadi. Untuk dibagikan ke orang lain, perlu build release dengan kunci tanda tangan.
