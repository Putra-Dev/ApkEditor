package com.apkeditor;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Pengubah AndroidManifest.xml biner (AXML) tanpa dependensi. */
public class AxmlPatcher {
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final int START = 0x0102;
    private static final int END = 0x0103;

    private final List<String> strings = new ArrayList<>();
    private final List<byte[]> chunks = new ArrayList<>();
    private boolean utf8;

    public AxmlPatcher(byte[] raw) {
        ByteBuffer b = le(raw);
        if (raw.length < 16 || u16(b, 0) != 0x0003) {
            throw new IllegalArgumentException("Bukan AndroidManifest biner");
        }
        int p = u16(b, 2);
        if (u16(b, p) != 0x0001) throw new IllegalArgumentException("String pool tidak ditemukan");
        int poolHeader = u16(b, p + 2);
        int poolSize = b.getInt(p + 4);
        int count = b.getInt(p + 8);
        int flags = b.getInt(p + 16);
        int strStart = b.getInt(p + 20);
        utf8 = (flags & 0x100) != 0;
        for (int i = 0; i < count; i++) {
            int off = b.getInt(p + poolHeader + i * 4);
            strings.add(readString(b, p + strStart + off));
        }
        p += poolSize;
        while (p + 8 <= raw.length) {
            int size = b.getInt(p + 4);
            if (size < 8 || p + size > raw.length) throw new IllegalArgumentException("Chunk manifest rusak");
            chunks.add(Arrays.copyOfRange(raw, p, p + size));
            p += size;
        }
    }

    // ---------- API ----------

    public String packageName() {
        byte[] m = manifestChunk();
        int o = findAttr(m, "package", false);
        String v = o < 0 ? null : attrString(m, o);
        if (v == null) throw new IllegalStateException("Atribut package tidak ditemukan");
        return v;
    }

    /** Ganti package; nama kelas relatif dijadikan lengkap supaya aplikasi tetap jalan. */
    public void setPackage(String neu) {
        String old = packageName();
        Set<String> classTags = new HashSet<>(Arrays.asList(
                "application", "activity", "activity-alias", "service", "receiver", "provider", "instrumentation"));
        String[] classAttrs = {"name", "targetActivity", "parentActivityName", "backupAgent",
                "appComponentFactory", "manageSpaceActivity"};
        for (byte[] c : chunks) {
            if (type(c) != START) continue;
            String tag = tagName(c);
            if (classTags.contains(tag)) {
                for (String a : classAttrs) {
                    int o = findAttr(c, a, true);
                    if (o < 0) continue;
                    String v = attrString(c, o);
                    if (v == null || v.isEmpty()) continue;
                    String q = v;
                    if (v.startsWith(".")) q = old + v;
                    else if (v.indexOf('.') < 0) q = old + "." + v;
                    if (!q.equals(v)) putString(c, o, q);
                }
                renamePrefix(c, "permission", old, neu);
                renamePrefix(c, "readPermission", old, neu);
                renamePrefix(c, "writePermission", old, neu);
            }
            if (tag.equals("permission") || tag.equals("uses-permission")
                    || tag.equals("uses-permission-sdk-23") || tag.equals("permission-tree")) {
                renamePrefix(c, "name", old, neu);
            }
            if (tag.equals("provider")) {
                int o = findAttr(c, "authorities", true);
                String v = o < 0 ? null : attrString(c, o);
                if (v != null) {
                    String[] parts = v.split(";");
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < parts.length; i++) {
                        if (i > 0) sb.append(';');
                        String s = parts[i];
                        sb.append(s.startsWith(old) ? neu + s.substring(old.length()) : s);
                    }
                    if (!sb.toString().equals(v)) putString(c, o, sb.toString());
                }
            }
            if (tag.equals("instrumentation")) {
                int o = findAttr(c, "targetPackage", true);
                if (o >= 0 && old.equals(attrString(c, o))) putString(c, o, neu);
            }
        }
        byte[] m = manifestChunk();
        putString(m, findAttr(m, "package", false), neu);
    }

    /** Ganti label aplikasi + activity launcher. Mengembalikan jumlah atribut yang diubah. */
    public int setLabel(String label) {
        Set<Integer> launchers = new HashSet<>();
        int cur = -1;
        for (int i = 0; i < chunks.size(); i++) {
            byte[] c = chunks.get(i);
            int t = type(c);
            if (t == START) {
                String tag = tagName(c);
                if (tag.equals("activity") || tag.equals("activity-alias")) {
                    cur = i;
                } else if (tag.equals("category") && cur >= 0) {
                    int o = findAttr(c, "name", true);
                    if (o >= 0 && "android.intent.category.LAUNCHER".equals(attrString(c, o))) launchers.add(cur);
                }
            } else if (t == END) {
                String tag = tagName(c);
                if (tag.equals("activity") || tag.equals("activity-alias")) cur = -1;
            }
        }
        int n = 0;
        for (int i = 0; i < chunks.size(); i++) {
            byte[] c = chunks.get(i);
            if (type(c) != START) continue;
            boolean target = tagName(c).equals("application") || launchers.contains(i);
            if (!target) continue;
            int o = findAttr(c, "label", true);
            if (o >= 0) {
                putString(c, o, label);
                n++;
            }
        }
        return n;
    }

    public byte[] build() {
        byte[] pool = buildPool();
        int total = 8 + pool.length;
        for (byte[] c : chunks) total += c.length;
        ByteBuffer out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) 3).putShort((short) 8).putInt(total).put(pool);
        for (byte[] c : chunks) out.put(c);
        return out.array();
    }

    // ---------- internal ----------

    private void renamePrefix(byte[] c, String attr, String old, String neu) {
        int o = findAttr(c, attr, true);
        if (o < 0) return;
        String v = attrString(c, o);
        if (v != null && v.startsWith(old + ".")) putString(c, o, neu + v.substring(old.length()));
    }

    private byte[] manifestChunk() {
        for (byte[] c : chunks) {
            if (type(c) == START && tagName(c).equals("manifest")) return c;
        }
        throw new IllegalStateException("Tag manifest tidak ditemukan");
    }

    private static ByteBuffer le(byte[] a) {
        return ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int u16(ByteBuffer b, int o) {
        return b.getShort(o) & 0xffff;
    }

    private static int type(byte[] c) {
        return (c[0] & 0xff) | ((c[1] & 0xff) << 8);
    }

    private String str(int i) {
        return i >= 0 && i < strings.size() ? strings.get(i) : "";
    }

    private String tagName(byte[] c) {
        return str(le(c).getInt(20));
    }

    private int addString(String s) {
        int i = strings.indexOf(s);
        if (i >= 0) return i;
        strings.add(s);
        return strings.size() - 1;
    }

    /** Offset atribut di dalam chunk START_TAG, atau -1. */
    private int findAttr(byte[] c, String name, boolean android) {
        ByteBuffer b = le(c);
        int start = 16 + u16(b, 24);
        int size = u16(b, 26);
        int n = u16(b, 28);
        for (int i = 0; i < n; i++) {
            int o = start + i * size;
            int ns = b.getInt(o);
            int nm = b.getInt(o + 4);
            if (!str(nm).equals(name)) continue;
            boolean isAndroid = ns >= 0 && ANDROID_NS.equals(str(ns));
            if (isAndroid == android) return o;
        }
        return -1;
    }

    private String attrString(byte[] c, int o) {
        ByteBuffer b = le(c);
        if ((b.get(o + 15) & 0xff) != 3) return null;
        int i = b.getInt(o + 16);
        return i >= 0 && i < strings.size() ? strings.get(i) : null;
    }

    private void putString(byte[] c, int o, String s) {
        int i = addString(s);
        ByteBuffer b = le(c);
        b.putInt(o + 8, i);
        b.putShort(o + 12, (short) 8);
        b.put(o + 14, (byte) 0);
        b.put(o + 15, (byte) 3);
        b.putInt(o + 16, i);
    }

    private String readString(ByteBuffer b, int o) {
        if (utf8) {
            int n = b.get(o++) & 0xff;
            if ((n & 0x80) != 0) o++;
            int len = b.get(o++) & 0xff;
            if ((len & 0x80) != 0) len = ((len & 0x7f) << 8) | (b.get(o++) & 0xff);
            byte[] d = new byte[len];
            for (int i = 0; i < len; i++) d[i] = b.get(o + i);
            return new String(d, StandardCharsets.UTF_8);
        }
        int n = u16(b, o);
        o += 2;
        if ((n & 0x8000) != 0) {
            n = ((n & 0x7fff) << 16) | u16(b, o);
            o += 2;
        }
        char[] ch = new char[n];
        for (int i = 0; i < n; i++) ch[i] = (char) u16(b, o + i * 2);
        return new String(ch);
    }

    private byte[] buildPool() {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        int[] offs = new int[strings.size()];
        for (int i = 0; i < offs.length; i++) {
            offs[i] = data.size();
            String s = strings.get(i);
            if (utf8) {
                byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
                len8(data, s.length());
                len8(data, bytes.length);
                data.write(bytes, 0, bytes.length);
                data.write(0);
            } else {
                int n = s.length();
                if (n > 0x7fff) {
                    w16(data, (n >> 16) | 0x8000);
                    w16(data, n & 0xffff);
                } else {
                    w16(data, n);
                }
                for (int k = 0; k < n; k++) w16(data, s.charAt(k));
                w16(data, 0);
            }
        }
        while (data.size() % 4 != 0) data.write(0);
        int stringsStart = 28 + offs.length * 4;
        int total = stringsStart + data.size();
        ByteBuffer out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) 1).putShort((short) 28).putInt(total).putInt(offs.length)
                .putInt(0).putInt(utf8 ? 0x100 : 0).putInt(stringsStart).putInt(0);
        for (int o : offs) out.putInt(o);
        out.put(data.toByteArray());
        return out.array();
    }

    private static void len8(ByteArrayOutputStream w, int n) {
        if (n > 0x7f) {
            w.write((n >> 8) | 0x80);
            w.write(n & 0xff);
        } else {
            w.write(n);
        }
    }

    private static void w16(ByteArrayOutputStream w, int v) {
        w.write(v & 0xff);
        w.write((v >> 8) & 0xff);
    }
}
