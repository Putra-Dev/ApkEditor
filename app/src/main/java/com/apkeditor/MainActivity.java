package com.apkeditor;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final int REQ_APK = 1, REQ_ICON = 2, REQ_SAVE = 3;
    private static final Pattern PKG = Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");

    private int cBg, cSurface, cInk, cMuted, cLine, cAccent, cOnAccent, cConsole, cConsoleText;

    private ImageView ivApk, ivIcon;
    private TextView tvApkTitle, tvApkSub, tvApkAction, tvIconSub, tvIconReset, tvLog;
    private EditText edPkg, edLabel;
    private Switch swAds;
    private LinearLayout conflictBox;
    private Button btnRun;
    private ProgressBar progress;
    private final SpannableStringBuilder logText = new SpannableStringBuilder();

    private File apk, icon, result;
    private String apkPackage;
    private Drawable apkIcon;
    private boolean busy;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        cBg = getColor(R.color.bg);
        cSurface = getColor(R.color.surface);
        cInk = getColor(R.color.ink);
        cMuted = getColor(R.color.muted);
        cLine = getColor(R.color.line);
        cAccent = getColor(R.color.accent);
        cOnAccent = getColor(R.color.on_accent);
        cConsole = getColor(R.color.console);
        cConsoleText = getColor(R.color.console_text);

        LinearLayout root = column();
        root.setPadding(dp(20), dp(18), dp(20), dp(28));

        // header
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.BOTTOM);
        head.addView(text("APK Editor", 26, cInk, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView ver = text("v1.2", 12, cMuted, false);
        ver.setTypeface(Typeface.MONOSPACE);
        head.addView(ver);
        root.addView(head);
        root.addView(text("Ubah ikon, nama, package, dan iklan APK langsung di HP.", 13, cMuted, false), lp(-1, -2, 4));

        // 01 APK
        root.addView(divider(), lp(-1, 1, 20));
        root.addView(section("01", "APK sumber"), lp(-1, -2, 16));
        LinearLayout apkRow = row();
        apkRow.setBackground(ripple(box(cSurface, cLine, 1, 12), 12));
        apkRow.setOnClickListener(v -> pick(REQ_APK, "*/*"));
        ivApk = roundedImage(48, 10);
        apkRow.addView(ivApk);
        LinearLayout apkText = column();
        tvApkTitle = text("Pilih file APK", 15, cInk, true);
        tvApkTitle.setSingleLine(true);
        tvApkTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvApkSub = text("Ketuk untuk memilih dari penyimpanan", 12, cMuted, false);
        tvApkSub.setSingleLine(true);
        tvApkSub.setEllipsize(TextUtils.TruncateAt.END);
        apkText.addView(tvApkTitle);
        apkText.addView(tvApkSub, lp(-1, -2, 2));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        tp.rightMargin = dp(8);
        apkRow.addView(apkText, tp);
        tvApkAction = text("Pilih", 13, cAccent, true);
        apkRow.addView(tvApkAction);
        root.addView(apkRow, lp(-1, -2, 10));

        // 02 Identitas
        root.addView(divider(), lp(-1, 1, 22));
        root.addView(section("02", "Identitas"), lp(-1, -2, 16));
        edLabel = input(false);
        root.addView(field("Nama aplikasi", edLabel), lp(-1, -2, 12));
        edPkg = input(true);
        root.addView(field("Package", edPkg), lp(-1, -2, 12));
        conflictBox = column();
        conflictBox.setVisibility(View.GONE);
        conflictBox.addView(text("Package ini sudah terpasang di HP dengan tanda tangan berbeda. Hasil edit tidak bisa dipasang sebelum aplikasi itu di-uninstall, atau ganti package di atas.", 12, cAccent, false));
        TextView uninstall = text("Uninstall yang terpasang", 13, cAccent, true);
        uninstall.setPadding(0, dp(10), dp(8), dp(4));
        uninstall.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_DELETE,
                Uri.parse("package:" + edPkg.getText().toString().trim()))));
        conflictBox.addView(uninstall);
        root.addView(conflictBox, lp(-1, -2, 8));
        edPkg.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b2, int d) { }
            @Override public void onTextChanged(CharSequence c, int a, int b2, int d) { }
            @Override public void afterTextChanged(Editable e) { updateConflict(); }
        });

        // 03 Ikon
        root.addView(divider(), lp(-1, 1, 22));
        root.addView(section("03", "Ikon"), lp(-1, -2, 16));
        LinearLayout iconRow = row();
        iconRow.setBackground(ripple(box(cSurface, cLine, 1, 12), 12));
        iconRow.setOnClickListener(v -> pick(REQ_ICON, "image/*"));
        ivIcon = roundedImage(56, 12);
        iconRow.addView(ivIcon);
        LinearLayout iconText = column();
        iconText.addView(text("Ikon baru", 15, cInk, true));
        tvIconSub = text("Tidak diganti. Ketuk untuk memilih gambar.", 12, cMuted, false);
        iconText.addView(tvIconSub, lp(-1, -2, 2));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ip.leftMargin = dp(12);
        ip.rightMargin = dp(8);
        iconRow.addView(iconText, ip);
        tvIconReset = text("Reset", 13, cMuted, true);
        tvIconReset.setPadding(dp(8), dp(8), dp(4), dp(8));
        tvIconReset.setVisibility(View.GONE);
        tvIconReset.setOnClickListener(v -> clearIcon());
        iconRow.addView(tvIconReset);
        root.addView(iconRow, lp(-1, -2, 10));

        // 04 Opsi
        root.addView(divider(), lp(-1, 1, 22));
        root.addView(section("04", "Iklan"), lp(-1, -2, 16));
        LinearLayout adsRow = row();
        adsRow.setBackground(ripple(box(cSurface, cLine, 1, 12), 12));
        adsRow.setOnClickListener(v -> swAds.toggle());
        LinearLayout adsText = column();
        adsText.addView(text("Hapus iklan", 15, cInk, true));
        adsText.addView(text("Netralkan fungsi load/show iklan di DEX (AdMob, Meta, AppLovin, Unity, dll). Hanya SDK yang dikenal.", 12, cMuted, false), lp(-1, -2, 2));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ap.rightMargin = dp(12);
        adsRow.addView(adsText, ap);
        swAds = new Switch(this);
        adsRow.addView(swAds);
        root.addView(adsRow, lp(-1, -2, 10));

        // aksi
        btnRun = new Button(this);
        btnRun.setText("Proses & simpan");
        btnRun.setAllCaps(false);
        btnRun.setTextSize(15);
        btnRun.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btnRun.setTextColor(cOnAccent);
        btnRun.setBackground(ripple(box(cAccent, cAccent, 1, 12), 12));
        btnRun.setStateListAnimator(null);
        btnRun.setOnClickListener(v -> run());
        root.addView(btnRun, lp(-1, 52, 26));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.INVISIBLE);
        root.addView(progress, lp(-1, 3, 8));

        // log
        root.addView(section("05", "Log"), lp(-1, -2, 20));
        tvLog = text("", 12, cConsoleText, false);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setTextIsSelectable(true);
        tvLog.setPadding(dp(14), dp(12), dp(14), dp(12));
        tvLog.setMinHeight(dp(96));
        tvLog.setBackground(box(cConsole, cConsole, 1, 12));
        root.addView(tvLog, lp(-1, -2, 10));
        log("Siap. Pilih APK untuk mulai.");

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.addView(root);
        setContentView(sv);
    }

    // ---------- alur ----------

    @Override
    protected void onResume() {
        super.onResume();
        if (edPkg != null) updateConflict();
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void updateConflict() {
        String p = edPkg.getText().toString().trim();
        conflictBox.setVisibility(!p.isEmpty() && isInstalled(p) ? View.VISIBLE : View.GONE);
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
        if (req == REQ_APK) loadApk(uri);
        else if (req == REQ_ICON) loadIcon(uri);
        else if (req == REQ_SAVE) saveTo(uri);
    }

    private void loadApk(Uri uri) {
        setBusy(true);
        log("Menyalin APK...");
        new Thread(() -> {
            try {
                File f = new File(getCacheDir(), "in.apk");
                copyUri(uri, f);
                String pkg = ApkEditor.readPackage(f);
                CharSequence lab = null;
                Drawable ic = null;
                try {
                    PackageManager pm = getPackageManager();
                    PackageInfo pi = pm.getPackageArchiveInfo(f.getPath(), 0);
                    if (pi != null && pi.applicationInfo != null) {
                        pi.applicationInfo.sourceDir = f.getPath();
                        pi.applicationInfo.publicSourceDir = f.getPath();
                        lab = pi.applicationInfo.loadLabel(pm);
                        ic = pi.applicationInfo.loadIcon(pm);
                    }
                } catch (Throwable ignored) {
                    // info tambahan saja, boleh gagal
                }
                final CharSequence label = lab;
                final Drawable drawable = ic;
                runOnUiThread(() -> {
                    apk = f;
                    apkPackage = pkg;
                    apkIcon = drawable;
                    icon = null;
                    ivApk.setImageDrawable(drawable);
                    ivIcon.setImageDrawable(drawable);
                    tvIconSub.setText("Tidak diganti. Ketuk untuk memilih gambar.");
                    tvIconReset.setVisibility(View.GONE);
                    tvApkTitle.setText(label != null ? label : (pkg != null ? pkg : "APK"));
                    tvApkSub.setText((pkg != null ? pkg : "manifest tidak terbaca") + "  \u00b7  " + size(f.length()));
                    tvApkAction.setText("Ganti");
                    edLabel.setText("");
                    edLabel.setHint(label != null ? label : "Tidak diubah");
                    edPkg.setText(pkg != null ? pkg : "");
                    log(pkg != null ? "APK siap diedit." : "! Manifest tidak terbaca, APK mungkin diproteksi.");
                    setBusy(false);
                });
            } catch (Throwable t) {
                fail("Gagal membaca APK", t);
            }
        }).start();
    }

    private void loadIcon(Uri uri) {
        setBusy(true);
        new Thread(() -> {
            try {
                File f = new File(getCacheDir(), "icon.img");
                copyUri(uri, f);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), o);
                if (o.outWidth <= 0) throw new IOException("Bukan gambar yang valid");
                final int w = o.outWidth, h = o.outHeight;
                int s = 1;
                while (w / s > 512) s *= 2;
                o.inJustDecodeBounds = false;
                o.inSampleSize = s;
                final Bitmap bm = BitmapFactory.decodeFile(f.getPath(), o);
                if (bm == null) throw new IOException("Gambar tidak bisa didekode");
                runOnUiThread(() -> {
                    icon = f;
                    ivIcon.setImageBitmap(bm);
                    tvIconSub.setText(w + " \u00d7 " + h + " px");
                    tvIconReset.setVisibility(View.VISIBLE);
                    if (w != h) log("! Gambar tidak persegi, bagian tengah yang dipakai.");
                    setBusy(false);
                });
            } catch (Throwable t) {
                fail("Gagal membaca gambar", t);
            }
        }).start();
    }

    private void clearIcon() {
        icon = null;
        ivIcon.setImageDrawable(apkIcon);
        tvIconSub.setText("Tidak diganti. Ketuk untuk memilih gambar.");
        tvIconReset.setVisibility(View.GONE);
    }

    private void run() {
        if (busy) return;
        if (apk == null) {
            log("! Pilih APK dulu.");
            return;
        }
        final String pkg = edPkg.getText().toString().trim();
        final String label = edLabel.getText().toString().trim();
        final boolean ads = swAds.isChecked();
        if (!pkg.isEmpty() && !PKG.matcher(pkg).matches()) {
            log("! Format package tidak valid (contoh: com.contoh.app).");
            return;
        }
        boolean pkgChanged = !pkg.isEmpty() && !pkg.equals(apkPackage);
        if (!pkgChanged && label.isEmpty() && icon == null && !ads) {
            log("! Belum ada yang diubah.");
            return;
        }
        setBusy(true);
        logText.clear();
        logText.clearSpans();
        tvLog.setText(logText);
        String target = pkg.isEmpty() ? apkPackage : pkg;
        if (target != null && isInstalled(target)) {
            log("! Package " + target + " sudah terpasang dengan tanda tangan lain. Uninstall dulu atau ganti package, kalau tidak hasilnya gagal dipasang.");
        }
        new Thread(() -> {
            try {
                File out = new File(getCacheDir(), "out.apk");
                String finalPkg = ApkEditor.edit(this, apk, out, pkg, label, icon, ads,
                        m -> runOnUiThread(() -> log(m)));
                result = out;
                runOnUiThread(() -> {
                    setBusy(false);
                    log("Pilih lokasi simpan...");
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/vnd.android.package-archive")
                            .putExtra(Intent.EXTRA_TITLE, finalPkg + ".apk");
                    startActivityForResult(i, REQ_SAVE);
                });
            } catch (Throwable t) {
                fail("GAGAL", t);
            }
        }).start();
    }

    private void saveTo(Uri uri) {
        if (result == null) return;
        setBusy(true);
        new Thread(() -> {
            try {
                try (InputStream in = new FileInputStream(result);
                     OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new IOException("Tidak bisa menulis ke lokasi itu");
                    copy(in, out);
                }
                runOnUiThread(() -> {
                    log("Tersimpan. Pasang lewat file manager.");
                    setBusy(false);
                });
            } catch (Throwable t) {
                fail("Gagal menyimpan", t);
            }
        }).start();
    }

    private void fail(String what, Throwable t) {
        runOnUiThread(() -> {
            log("! " + what + ": " + t);
            setBusy(false);
        });
    }

    // ---------- util ----------

    private void copyUri(Uri uri, File dst) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(dst)) {
            if (in == null) throw new IOException("Tidak bisa membuka file");
            copy(in, out);
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static String size(long bytes) {
        if (bytes >= 1 << 20) return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
        return (bytes / 1024) + " KB";
    }

    private void setBusy(boolean v) {
        busy = v;
        btnRun.setEnabled(!v);
        btnRun.setAlpha(v ? 0.45f : 1f);
        progress.setVisibility(v ? View.VISIBLE : View.INVISIBLE);
    }

    private void log(String s) {
        boolean warn = s.startsWith("!");
        int start = logText.length();
        logText.append(warn ? s : "> " + s).append('\n');
        if (warn) {
            logText.setSpan(new ForegroundColorSpan(cAccent), start, logText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        tvLog.setText(logText);
    }

    // ---------- komponen UI ----------

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    /** w/h: -1 = match_parent, -2 = wrap_content, selain itu dp. */
    private LinearLayout.LayoutParams lp(int w, int h, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w > 0 ? dp(w) : w, h > 0 ? dp(h) : h);
        p.topMargin = dp(topDp);
        return p;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(12), dp(12), dp(12), dp(12));
        l.setClickable(true);
        return l;
    }

    private TextView text(String s, int sp, int color, boolean medium) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (medium) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private TextView section(String num, String title) {
        SpannableString s = new SpannableString(num + "   " + title.toUpperCase(Locale.ROOT));
        s.setSpan(new ForegroundColorSpan(cAccent), 0, num.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView t = text("", 11, cMuted, true);
        t.setText(s);
        t.setLetterSpacing(0.12f);
        return t;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(cLine);
        return v;
    }

    private GradientDrawable box(int fill, int stroke, int strokeDp, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(strokeDp), stroke);
        return g;
    }

    private Drawable ripple(Drawable content, int radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(0x30808080), content, box(Color.BLACK, Color.BLACK, 1, radiusDp));
    }

    private ImageView roundedImage(int sizeDp, int radiusDp) {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        final float r = dp(radiusDp);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        v.setClipToOutline(true);
        v.setBackground(box(cBg, cLine, 1, radiusDp));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    private EditText input(boolean mono) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setTextSize(15);
        e.setTextColor(cInk);
        e.setHintTextColor(cMuted);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if (mono) e.setTypeface(Typeface.MONOSPACE);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, box(cSurface, cAccent, 2, 10));
        bg.addState(new int[]{}, box(cSurface, cLine, 1, 10));
        e.setBackground(bg);
        return e;
    }

    private LinearLayout field(String caption, EditText e) {
        LinearLayout c = column();
        c.addView(text(caption, 12, cMuted, true));
        c.addView(e, lp(-1, -2, 6));
        return c;
    }
}
