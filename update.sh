#!/usr/bin/env sh
# Sinkronkan isi zip terbaru ke repo ini, lalu commit & push.
# Pakai (dari folder repo):  sh update.sh /path/ApkEditor.zip "pesan commit"
set -e
ZIP="$1"
MSG="${2:-update}"
[ -f "$ZIP" ] || { echo "Zip tidak ditemukan: $ZIP"; exit 1; }
[ -d .git ] || { echo "Jalankan dari folder repo (yang ada .git)"; exit 1; }
TMP="$(mktemp -d)"
unzip -q "$ZIP" -d "$TMP"
# kalau zip dibungkus satu folder, masuk ke dalamnya
[ -f "$TMP/settings.gradle" ] || TMP="$TMP/$(ls "$TMP" | head -n 1)"
[ -f "$TMP/settings.gradle" ] || { echo "Isi zip bukan proyek ApkEditor"; exit 1; }
# --delete: file yang sudah tidak ada di zip ikut terhapus dari repo
rsync -a --delete --exclude '.git' "$TMP"/ ./
git add -A
git commit -m "$MSG" || echo "Tidak ada perubahan."
git push
