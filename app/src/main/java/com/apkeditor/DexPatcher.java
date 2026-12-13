package com.apkeditor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.regex.Pattern;
import java.util.zip.Adler32;

/**
 * Menetralkan fungsi load/show iklan di file DEX langsung (in-place, ukuran file tetap).
 * Hanya menyentuh method void/boolean di kelas API publik SDK iklan; konstruktor tidak diubah.
 * Tata letak DEX diperiksa sebelum dan sesudah patch; jika tidak konsisten, patch dibatalkan.
 */
public final class DexPatcher {
    public static final class Stats {
        public int classes, methods;
    }

    private interface MethodVisitor {
        void visit(int classDef, int methodIdx, int codeOff);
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
        verifyLayout();

        // code_item yang dipakai bersama beberapa method tidak disentuh
        final HashMap<Integer, Integer> refs = new HashMap<>();
        eachMethod(false, (c, m, code) -> {
            if (code != 0) {
                Integer n = refs.get(code);
                refs.put(code, n == null ? 1 : n + 1);
            }
        });

        final Stats st = new Stats();
        final HashSet<Integer> touched = new HashSet<>();
        eachMethod(true, (c, m, code) -> {
            if (code != 0 && refs.get(code) == 1 && stub(m, code)) {
                st.methods++;
                touched.add(c);
            }
        });
        st.classes = touched.size();

        if (st.methods > 0) {
            verifyLayout();
            fixHeader();
        }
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

        long end = codeEnd(codeOff);
        if (end < 0) return false;
        int oldLen = (int) (end - codeOff);
        // Ujung item baru harus jatuh di batas sejajar-4 yang sama dengan item lama.
        // Panjang ganjil dengan ujung (mod 4) == 1 tidak bisa dipenuhi tanpa memperbesar item: lewati.
        if ((oldLen & 1) != 0 && ((codeOff + oldLen) & 3) == 1) return false;
        int newInsns = (oldLen - 16) / 2;
        int stubLen = isVoid ? 1 : 2;
        if (newInsns < stubLen) return false;

        int regs = b.getShort(codeOff) & 0xffff;
        int ins = b.getShort(codeOff + 2) & 0xffff;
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

    /** Ujung (offset) code_item yang dimulai di off, atau -1 kalau tidak masuk akal. */
    private long codeEnd(int off) {
        if (off < 0 || (long) off + 16 > d.length) return -1;
        int tries = b.getShort(off + 6) & 0xffff;
        int insns = b.getInt(off + 12);
        if (insns < 0) return -1;
        long end = (long) off + 16 + 2L * insns;
        if (tries != 0) {
            if ((insns & 1) != 0) end += 2;
            end += 8L * tries;
            if (end >= d.length) return -1;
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
        return end <= d.length ? end : -1;
    }

    // ---------- pemeriksaan tata letak (meniru urutan pemeriksaan verifier DEX) ----------

    private void verifyLayout() {
        int mapOff = b.getInt(52);
        if (mapOff <= 0 || (long) mapOff + 4 > d.length) throw new IllegalStateException("map_list tidak valid");
        int n = b.getInt(mapOff);
        int codeStart = -1, codeCount = 0, next = d.length;
        for (int i = 0; i < n; i++) {
            int o = mapOff + 4 + i * 12;
            if ((b.getShort(o) & 0xffff) == 0x2001) {
                codeCount = b.getInt(o + 4);
                codeStart = b.getInt(o + 8);
                next = i + 1 < n ? b.getInt(o + 12 + 8) : d.length;
            }
        }
        if (codeStart < 0) return;

        final HashSet<Integer> starts = new HashSet<>();
        int p = codeStart;
        for (int i = 0; i < codeCount; i++) {
            int q = (p + 3) & ~3;
            for (int k = p; k < q; k++) {
                if (d[k] != 0) throw new IllegalStateException("padding code_item tidak nol @" + k);
            }
            long end = codeEnd(q);
            if (end < 0) throw new IllegalStateException("code_item rusak @" + q);
            starts.add(q);
            p = (int) end;
        }
        for (int k = p; k < next; k++) {
            if (d[k] != 0) throw new IllegalStateException("sisa data setelah code_item tidak nol @" + k);
        }
        final int[] bad = {-1};
        eachMethod(false, (c, m, code) -> {
            if (code != 0 && !starts.contains(code)) bad[0] = code;
        });
        if (bad[0] >= 0) throw new IllegalStateException("code_off tidak cocok dengan item code @" + bad[0]);
    }

    private void eachMethod(boolean adOnly, MethodVisitor v) {
        for (int c = 0; c < classDefsSize; c++) {
            int cd = classDefsOff + c * 32;
            if (adOnly && !isAdClass(typeDesc(b.getInt(cd)))) continue;
            int dataOff = b.getInt(cd + 24);
            if (dataOff == 0) continue;
            int[] p = {dataOff};
            int sf = uleb(p), inf = uleb(p), dm = uleb(p), vm = uleb(p);
            for (int i = 0; i < sf + inf; i++) {
                uleb(p);
                uleb(p);
            }
            for (int pass = 0; pass < 2; pass++) {
                int n = pass == 0 ? dm : vm;
                int idx = 0;
                for (int i = 0; i < n; i++) {
                    idx += uleb(p);
                    uleb(p);
                    int code = uleb(p);
                    v.visit(c, idx, code);
                }
            }
        }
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
