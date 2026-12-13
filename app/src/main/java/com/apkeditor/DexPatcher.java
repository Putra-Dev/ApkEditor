package com.apkeditor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;
import java.util.zip.Adler32;

/**
 * Menetralkan fungsi load/show iklan di file DEX langsung (in-place, ukuran file tetap).
 * Hanya menyentuh method void/boolean di kelas API publik SDK iklan; konstruktor tidak diubah.
 */
public final class DexPatcher {
    public static final class Stats {
        public int classes, methods;
    }

    private static final String[] AD_PREFIXES = {
            "Lcom/google/android/gms/ads/", "Lcom/google/ads/", "Lcom/facebook/ads/",
            "Lcom/applovin/", "Lcom/unity3d/ads/", "Lcom/unity3d/services/ads/", "Lcom/ironsource/",
            "Lcom/vungle/", "Lcom/chartboost/", "Lcom/mbridge/", "Lcom/mintegral/",
            "Lcom/bytedance/sdk/openadsdk/", "Lcom/inmobi/", "Lcom/startapp/", "Lcom/adcolony/",
            "Lcom/mopub/", "Lcom/fyber/", "Lcom/tapjoy/", "Lcom/yandex/mobile/ads/", "Lcom/appodeal/",
            "Lcom/my/target/", "Lcom/ogury/", "Lcom/smaato/", "Lcom/amazon/device/ads/",
            "Lcom/huawei/hms/ads/", "Lio/bidmachine/", "Lnet/pubnative/"
    };

    private static final Pattern AD_METHOD = Pattern.compile(
            "load|loadAds?|loadAd[A-Z]\\w*|loadInterstitial\\w*|loadRewarded\\w*|loadBanner\\w*"
                    + "|loadNative\\w*|loadSplash\\w*|loadFullScreen\\w*|loadRewardVideo\\w*"
                    + "|show|showAds?|showAd[A-Z]\\w*|showInterstitial\\w*|showRewarded\\w*|showBanner\\w*"
                    + "|showFullScreen\\w*|showRewardVideo\\w*|showSplash\\w*|playAd|cache");

    private final byte[] d;
    private final ByteBuffer b;
    private final int stringIdsOff, typeIdsOff, protoIdsOff, methodIdsOff, classDefsOff, classDefsSize;

    public DexPatcher(byte[] dex) {
        if (dex.length < 0x70 || dex[0] != 'd' || dex[1] != 'e' || dex[2] != 'x' || dex[3] != '\n') {
            throw new IllegalArgumentException("Bukan file DEX");
        }
        String ver = new String(dex, 4, 3, StandardCharsets.US_ASCII);
        if (ver.compareTo("035") < 0 || ver.compareTo("040") > 0) {
            throw new IllegalArgumentException("Versi DEX " + ver + " belum didukung");
        }
        d = dex;
        b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt(32) != d.length) throw new IllegalArgumentException("Ukuran DEX tidak cocok");
        stringIdsOff = b.getInt(60);
        typeIdsOff = b.getInt(68);
        protoIdsOff = b.getInt(76);
        methodIdsOff = b.getInt(92);
        classDefsSize = b.getInt(96);
        classDefsOff = b.getInt(100);
    }

    public byte[] bytes() {
        return d;
    }

    public Stats patchAds() throws Exception {
        Stats st = new Stats();
        for (int c = 0; c < classDefsSize; c++) {
            int cd = classDefsOff + c * 32;
            if (!isAdClass(typeDesc(b.getInt(cd)))) continue;
            int dataOff = b.getInt(cd + 24);
            if (dataOff == 0) continue;
            int[] p = {dataOff};
            int sf = uleb(p), inf = uleb(p), dm = uleb(p), vm = uleb(p);
            for (int i = 0; i < sf + inf; i++) {
                uleb(p);
                uleb(p);
            }
            boolean touched = false;
            for (int pass = 0; pass < 2; pass++) {
                int n = pass == 0 ? dm : vm;
                int idx = 0;
                for (int i = 0; i < n; i++) {
                    idx += uleb(p);
                    uleb(p);
                    int code = uleb(p);
                    if (code != 0 && stub(idx, code)) {
                        st.methods++;
                        touched = true;
                    }
                }
            }
            if (touched) st.classes++;
        }
        if (st.methods > 0) fixHeader();
        return st;
    }

    // ---------- filter ----------

    static boolean isAdClass(String desc) {
        boolean hit = false;
        for (String pre : AD_PREFIXES) {
            if (desc.startsWith(pre)) {
                hit = true;
                break;
            }
        }
        if (!hit) return false;
        if (desc.contains("/internal/") || desc.contains("/nonagon/")) return false;
        String simple = desc.substring(desc.lastIndexOf('/') + 1, desc.length() - 1);
        int dollar = simple.indexOf('$');
        String base = dollar >= 0 ? simple.substring(0, dollar) : simple;
        return !(base.startsWith("zz") || base.length() <= 2);
    }

    // ---------- patch satu method ----------

    private boolean stub(int methodIdx, int codeOff) {
        int mid = methodIdsOff + methodIdx * 8;
        String name = str(b.getInt(mid + 4));
        if (!AD_METHOD.matcher(name).matches()) return false;
        int proto = b.getShort(mid + 2) & 0xffff;
        String ret = typeDesc(b.getInt(protoIdsOff + proto * 12 + 4));
        boolean isVoid = ret.equals("V");
        if (!isVoid && !ret.equals("Z")) return false;
        if (codeOff < 0 || codeOff + 16 > d.length) return false;

        int regs = b.getShort(codeOff) & 0xffff;
        int ins = b.getShort(codeOff + 2) & 0xffff;
        int tries = b.getShort(codeOff + 6) & 0xffff;
        int insns = b.getInt(codeOff + 12);
        if (insns < 0) return false;

        long end = (long) codeOff + 16 + 2L * insns;
        if (tries != 0) {
            if ((insns & 1) != 0) end += 2;
            end += 8L * tries;
            if (end >= d.length) return false;
            int[] p = {(int) end};
            int n = uleb(p);
            for (int i = 0; i < n; i++) {
                int sz = sleb(p);
                int cnt = Math.abs(sz);
                for (int j = 0; j < cnt; j++) {
                    uleb(p);
                    uleb(p);
                }
                if (sz <= 0) uleb(p);
            }
            end = p[0];
        }
        if (end > d.length) return false;
        int oldLen = (int) (end - codeOff);
        // Ujung item baru harus jatuh di batas sejajar-4 yang sama dengan item lama.
        // Panjang ganjil dengan ujung (mod 4) == 1 tidak bisa dipenuhi tanpa memperbesar item: lewati.
        if ((oldLen & 1) != 0 && ((codeOff + oldLen) & 3) == 1) return false;
        int newInsns = (oldLen - 16) / 2;
        int stubLen = isVoid ? 1 : 2;
        if (newInsns < stubLen) return false;

        if (!isVoid && regs <= ins) {
            regs = ins + 1;
            if (regs > 0xffff) return false;
            b.putShort(codeOff, (short) regs);
        }
        b.putShort(codeOff + 6, (short) 0);
        b.putInt(codeOff + 8, 0);
        b.putInt(codeOff + 12, newInsns);
        for (int i = codeOff + 16; i < codeOff + oldLen; i++) d[i] = 0;
        if (isVoid) {
            b.putShort(codeOff + 16, (short) 0x000e);
        } else {
            b.putShort(codeOff + 16, (short) 0x0012);
            b.putShort(codeOff + 18, (short) 0x000f);
        }
        return true;
    }

    private void fixHeader() throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-1");
        sha.update(d, 32, d.length - 32);
        System.arraycopy(sha.digest(), 0, d, 12, 20);
        Adler32 a = new Adler32();
        a.update(d, 12, d.length - 12);
        b.putInt(8, (int) a.getValue());
    }

    // ---------- util DEX ----------

    private String typeDesc(int typeIdx) {
        return str(b.getInt(typeIdsOff + typeIdx * 4));
    }

    private String str(int idx) {
        int[] p = {b.getInt(stringIdsOff + idx * 4)};
        uleb(p);
        int s = p[0], e = s;
        while (d[e] != 0) e++;
        return new String(d, s, e - s, StandardCharsets.UTF_8);
    }

    private int uleb(int[] p) {
        int r = 0, s = 0, x;
        do {
            x = d[p[0]++] & 0xff;
            r |= (x & 0x7f) << s;
            s += 7;
        } while ((x & 0x80) != 0 && s < 35);
        return r;
    }

    private int sleb(int[] p) {
        int r = 0, s = 0, x;
        do {
            x = d[p[0]++] & 0xff;
            r |= (x & 0x7f) << s;
            s += 7;
        } while ((x & 0x80) != 0 && s < 35);
        if (s < 32 && (x & 0x40) != 0) r |= -1 << s;
        return r;
    }
}
