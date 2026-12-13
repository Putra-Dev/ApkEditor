package com.apkeditor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;

import com.android.apksig.ApkSigner;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public final class ApkEditor {
    private static final Pattern DEX = Pattern.compile("classes\\d*\\.dex");

    private ApkEditor() {}

    public static String readPackage(File apk) {
        try {
            return new AxmlPatcher(new ZipRewriter(apk).read("AndroidManifest.xml")).packageName();
        } catch (Exception e) {
            return null;
        }
    }

    /** Mengembalikan package akhir. pkg/label kosong = tidak diubah; icon null = tidak diubah. */
    public static String edit(Context ctx, File input, File output, String pkg, String label,
                              File icon, boolean removeAds, Consumer<String> log) throws Exception {
        final ZipRewriter rw = new ZipRewriter(input);
        AxmlPatcher ax = new AxmlPatcher(rw.read("AndroidManifest.xml"));
        String oldPkg = ax.packageName();
        String finalPkg = oldPkg;
        boolean changed = false;
        log.accept("Package awal: " + oldPkg);

        if (!pkg.isEmpty() && !pkg.equals(oldPkg)) {
            ax.setPackage(pkg);
            finalPkg = pkg;
            changed = true;
            log.accept("Package diganti: " + pkg);
        }
        if (!label.isEmpty()) {
            if (ax.setLabel(label) == 0) {
                log.accept("! Atribut label tidak ditemukan di manifest");
            } else {
                changed = true;
                log.accept("Nama aplikasi diganti: " + label);
            }
        }
        final byte[] newManifest = changed ? ax.build() : null;

        final Bitmap bmp = icon == null ? null : BitmapFactory.decodeFile(icon.getPath());
        if (icon != null && bmp == null) throw new IOException("Gambar ikon tidak bisa dibaca");
        final int[] iconCount = {0};
        final int[] adStats = {0, 0};

        File unsigned = new File(ctx.getCacheDir(), "unsigned.apk");
        log.accept("Menulis ulang APK...");
        rw.rewrite(unsigned, e -> isSignature(e.name), e -> {
            if (newManifest != null && e.name.equals("AndroidManifest.xml")) return newManifest;
            if (removeAds && DEX.matcher(e.name).matches()) {
                byte[] r = patchDex(rw.read(e.name), e.name, log, adStats);
                if (r != null) return r;
            }
            if (bmp != null) {
                int kind = iconKind(e.name);
                if (kind >= 0) {
                    byte[] r = renderIcon(rw.read(e.name), bmp, kind);
                    if (r != null) {
                        iconCount[0]++;
                        return r;
                    }
                }
            }
            return null;
        });
        if (bmp != null) {
            log.accept(iconCount[0] > 0
                    ? "Ikon diganti di " + iconCount[0] + " file"
                    : "! File ikon (ic_launcher*) tidak ditemukan, ikon tidak berubah");
        }
        if (removeAds) {
            log.accept(adStats[0] > 0
                    ? "Iklan: " + adStats[0] + " method di " + adStats[1] + " kelas dinetralkan"
                    : "! Tidak ada SDK iklan yang dikenal ditemukan di DEX");
        }

        log.accept("Menandatangani...");
        sign(ctx, unsigned, output);
        unsigned.delete();
        log.accept("Selesai.");
        return finalPkg;
    }

    private static byte[] patchDex(byte[] dex, String name, Consumer<String> log, int[] total) {
        try {
            DexPatcher p = new DexPatcher(dex);
            DexPatcher.Stats s = p.patchAds();
            if (s.methods == 0) return null;
            total[0] += s.methods;
            total[1] += s.classes;
            log.accept(name + ": " + s.methods + " method dinetralkan");
            return p.bytes();
        } catch (Exception ex) {
            log.accept("! " + name + " dilewati: " + ex.getMessage());
            return null;
        }
    }

    private static boolean isSignature(String n) {
        if (!n.startsWith("META-INF/") || n.indexOf('/', 9) >= 0) return false;
        String u = n.toUpperCase(Locale.ROOT);
        return u.equals("META-INF/MANIFEST.MF") || u.endsWith(".SF") || u.endsWith(".RSA")
                || u.endsWith(".DSA") || u.endsWith(".EC");
    }

    /** 0 = persegi, 1 = bulat, 2 = foreground adaptive, -1 = bukan ikon. */
    static int iconKind(String path) {
        if (!(path.startsWith("res/mipmap") || path.startsWith("res/drawable"))) return -1;
        String f = path.substring(path.lastIndexOf('/') + 1);
        int d = f.lastIndexOf('.');
        if (d < 0) return -1;
        String ext = f.substring(d + 1).toLowerCase(Locale.ROOT);
        if (!ext.equals("png") && !ext.equals("webp")) return -1;
        switch (f.substring(0, d)) {
            case "ic_launcher": return 0;
            case "ic_launcher_round": return 1;
            case "ic_launcher_foreground": return 2;
            default: return -1;
        }
    }

    private static byte[] renderIcon(byte[] existing, Bitmap src, int kind) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(existing, 0, existing.length, o);
        int size = Math.max(o.outWidth, o.outHeight);
        if (size <= 0) return null;

        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        int w = src.getWidth(), h = src.getHeight(), s = Math.min(w, h);
        Rect from = new Rect((w - s) / 2, (h - s) / 2, (w - s) / 2 + s, (h - s) / 2 + s);
        RectF to;
        if (kind == 2) {
            float inner = size * 0.66f, l = (size - inner) / 2f;
            to = new RectF(l, l, l + inner, l + inner);
        } else {
            to = new RectF(0, 0, size, size);
        }
        if (kind == 1) {
            Path path = new Path();
            path.addCircle(size / 2f, size / 2f, size / 2f, Path.Direction.CW);
            c.clipPath(path);
        }
        c.drawBitmap(src, from, to, p);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        out.compress(Bitmap.CompressFormat.PNG, 100, bo);
        out.recycle();
        return bo.toByteArray();
    }

    private static void sign(Context ctx, File in, File out) throws Exception {
        Keys.Pair kp = Keys.load(ctx);
        ApkSigner.SignerConfig cfg = new ApkSigner.SignerConfig.Builder(
                "CERT", kp.key, Collections.singletonList(kp.cert)).build();
        if (out.exists()) out.delete();
        new ApkSigner.Builder(Collections.singletonList(cfg))
                .setInputApk(in)
                .setOutputApk(out)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(false)
                .build()
                .sign();
    }
}
