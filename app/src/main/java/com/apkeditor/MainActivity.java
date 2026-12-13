package com.apkeditor;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final int REQ_APK = 1, REQ_ICON = 2, REQ_SAVE = 3;
    private static final Pattern PKG = Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");

    private TextView tvApk, tvIcon, tvLog;
    private EditText edPkg, edLabel;
    private Button btnRun;
    private File apk, icon, result;
    private boolean busy;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("APK Editor");
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        add(root, title);

        add(root, button("1. Pilih APK", v -> pick(REQ_APK, "*/*")));
        tvApk = text("Belum ada APK dipilih");
        add(root, tvApk);

        edPkg = edit("Package baru (kosong = tetap)");
        add(root, edPkg);
        edLabel = edit("Nama aplikasi baru (kosong = tetap)");
        add(root, edLabel);

        add(root, button("2. Pilih ikon baru (opsional)", v -> pick(REQ_ICON, "image/*")));
        tvIcon = text("Ikon tidak diganti");
        add(root, tvIcon);

        btnRun = button("3. Proses & simpan", v -> run());
        add(root, btnRun);

        tvLog = text("");
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setTextSize(12);
        tvLog.setTextIsSelectable(true);
        add(root, tvLog);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    private void pick(int req, String mime) {
        if (busy) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime);
        startActivityForResult(i, req);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_APK) {
            copyIn(uri, "in.apk", f -> {
                apk = f;
                String p = ApkEditor.readPackage(f);
                tvApk.setText("APK: " + (f.length() / 1024) + " KB\nPackage: " + (p == null ? "(tidak terbaca)" : p));
                edPkg.setText(p == null ? "" : p);
                edLabel.setText("");
                log(p == null ? "Manifest tidak bisa dibaca, APK mungkin diproteksi." : "APK siap diedit.");
            });
        } else if (req == REQ_ICON) {
            copyIn(uri, "icon.img", f -> {
                icon = f;
                tvIcon.setText("Ikon dipilih (" + (f.length() / 1024) + " KB)");
            });
        } else if (req == REQ_SAVE) {
            saveTo(uri);
        }
    }

    private void copyIn(Uri uri, String name, Consumer<File> done) {
        setBusy(true);
        log("Menyalin file...");
        new Thread(() -> {
            try {
                File f = new File(getCacheDir(), name);
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new java.io.FileOutputStream(f)) {
                    copy(in, out);
                }
                runOnUiThread(() -> {
                    done.accept(f);
                    setBusy(false);
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    log("Gagal menyalin: " + t);
                    setBusy(false);
                });
            }
        }).start();
    }

    private void run() {
        if (busy) return;
        if (apk == null) {
            log("Pilih APK dulu.");
            return;
        }
        final String pkg = edPkg.getText().toString().trim();
        final String label = edLabel.getText().toString().trim();
        if (!pkg.isEmpty() && !PKG.matcher(pkg).matches()) {
            log("Format package tidak valid (contoh: com.contoh.app).");
            return;
        }
        setBusy(true);
        tvLog.setText("");
        new Thread(() -> {
            try {
                File out = new File(getCacheDir(), "out.apk");
                String finalPkg = ApkEditor.edit(this, apk, out, pkg, label, icon,
                        m -> runOnUiThread(() -> log(m)));
                result = out;
                runOnUiThread(() -> {
                    setBusy(false);
                    log("Pilih lokasi penyimpanan...");
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/vnd.android.package-archive")
                            .putExtra(Intent.EXTRA_TITLE, finalPkg + ".apk");
                    startActivityForResult(i, REQ_SAVE);
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    log("GAGAL: " + t);
                    setBusy(false);
                });
            }
        }).start();
    }

    private void saveTo(Uri uri) {
        if (result == null) return;
        setBusy(true);
        new Thread(() -> {
            try {
                try (InputStream in = new java.io.FileInputStream(result);
                     OutputStream out = getContentResolver().openOutputStream(uri)) {
                    copy(in, out);
                }
                runOnUiThread(() -> {
                    log("Tersimpan. Buka lewat file manager untuk memasang.");
                    setBusy(false);
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    log("Gagal menyimpan: " + t);
                    setBusy(false);
                });
            }
        }).start();
    }

    private static void copy(InputStream in, OutputStream out) throws java.io.IOException {
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private void setBusy(boolean v) {
        busy = v;
        btnRun.setEnabled(!v);
    }

    private void log(String s) {
        tvLog.append(s + "\n");
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private TextView text(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        return t;
    }

    private EditText edit(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        return e;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private void add(LinearLayout root, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        root.addView(v, lp);
    }
}
