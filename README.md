# APK Editor

Aplikasi Android untuk mengedit APK langsung di HP: ganti ikon, nama aplikasi, package, dan hapus iklan (patch DEX), lalu tanda tangan ulang otomatis.

## Build lewat GitHub
Push ke repo, buka tab **Actions** → workflow *Build APK* → unduh artifact **ApkEditor** (`app-debug.apk`).

## Update repo tanpa menumpuk
Di Termux (sekali): `pkg install git rsync unzip`

    cd ~/ApkEditor                       # folder hasil git clone
    sh update.sh ~/storage/downloads/ApkEditor.zip "update v1.1"

Skrip menimpa file yang sama dan menghapus file yang sudah tidak ada di zip, jadi tidak ada folder atau file dobel. File yang hanya ada di lokal (belum di-commit) juga ikut terhapus.

Lewat web GitHub: extract zip, buka repo → *Add file* → *Upload files*, seret **isi** folder (bukan foldernya) → commit. File yang dihapus di versi baru harus dihapus manual.

## Cara pakai
Pilih APK → isi nama/package baru (opsional) → pilih ikon (opsional) → aktifkan *Hapus iklan* bila perlu → Proses & simpan → pasang hasilnya dari file manager.
Hasil ditandatangani dengan kunci milik aplikasi ini, jadi aplikasi asli dengan tanda tangan berbeda harus di-uninstall dulu.

## Kalau hasil edit gagal dipasang
- Pesan *paket bertentangan / tidak terinstal*: aplikasi asli masih terpasang dengan tanda tangan lain. Uninstall dulu (ada tombolnya di bawah kolom package), atau ganti package.
- Pesan *parse error / paket tidak valid*: lihat log, lalu coba ulang tanpa *Hapus iklan* untuk memastikan fitur mana penyebabnya.

## Batasan
- Ikon: hanya PNG/WebP bernama `ic_launcher*`; ikon vector atau resource yang diacak namanya tidak terdeteksi.
- Package: hanya manifest yang diubah; aplikasi yang memeriksa nama package/tanda tangan sendiri atau memakai login Google bisa gagal jalan.
- Hapus iklan: tata letak DEX diperiksa sebelum dan sesudah patch; kalau tidak konsisten, file DEX itu dilewati dan log memberi tahu. Menetralkan method `load*`/`show*` pada API publik SDK iklan yang dikenal (AdMob, Meta, AppLovin, Unity, IronSource, dll). Banner kosong tetap memakan ruang; iklan reward tidak memberi hadiah; kode iklan buatan sendiri di aplikasi tidak tersentuh.
