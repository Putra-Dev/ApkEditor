# APK Editor

Aplikasi Android untuk mengedit APK langsung di HP: ganti ikon, nama aplikasi, dan package, lalu tanda tangan ulang otomatis.

## Build lewat GitHub
1. Buat repo baru, upload semua isi folder ini (termasuk `.github`).
2. Buka tab **Actions** → tunggu workflow *Build APK* selesai.
3. Unduh artifact **ApkEditor** → pasang `app-debug.apk`.

## Cara pakai
Pilih APK → isi package/nama baru (opsional) → pilih ikon (opsional) → Proses & simpan → pasang hasilnya dari file manager.
Hasil ditandatangani dengan kunci milik aplikasi ini, jadi harus uninstall dulu aplikasi asli yang berbeda tanda tangan.

## Batasan versi 1
- Ikon: hanya yang berupa PNG/WebP bernama `ic_launcher*` (ikon vector atau resource yang diobfuscate tidak terdeteksi).
- Package: mengubah manifest saja; aplikasi yang memeriksa nama package/tanda tangan sendiri atau memakai Google Play Services/login Google bisa gagal jalan.
- Hapus iklan belum ada (butuh edit DEX/smali, per aplikasi).
