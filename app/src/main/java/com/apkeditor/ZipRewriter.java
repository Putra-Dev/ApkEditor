package com.apkeditor;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Menulis ulang ZIP/APK: entri yang tidak diubah disalin mentah (tanpa kompres ulang),
 * entri STORED disejajarkan (4 byte, .so 4096 byte) seperti zipalign.
 */
public class ZipRewriter {
    public static final class Ent {
        public final String name;
        final byte[] nameBytes;
        final int flags, method, time, date;
        final long crc, csize, usize, lho;

        Ent(byte[] nameBytes, int flags, int method, int time, int date,
            long crc, long csize, long usize, long lho) {
            this.nameBytes = nameBytes;
            this.name = new String(nameBytes, StandardCharsets.UTF_8);
            this.flags = flags;
            this.method = method;
            this.time = time;
            this.date = date;
            this.crc = crc;
            this.csize = csize;
            this.usize = usize;
            this.lho = lho;
        }
    }

    public interface Skip {
        boolean test(Ent e);
    }

    public interface Replace {
        /** Isi baru (tidak terkompresi) atau null untuk menyalin apa adanya. */
        byte[] apply(Ent e) throws IOException;
    }

    private static final class Counter extends OutputStream {
        private final OutputStream o;
        long count;

        Counter(OutputStream o) {
            this.o = o;
        }

        @Override public void write(int b) throws IOException {
            o.write(b);
            count++;
        }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            o.write(b, off, len);
            count += len;
        }

        @Override public void flush() throws IOException {
            o.flush();
        }

        @Override public void close() throws IOException {
            o.close();
        }
    }

    private final File src;
    public final List<Ent> entries;

    public ZipRewriter(File src) throws IOException {
        this.src = src;
        this.entries = readDirectory();
    }

    public byte[] read(String name) throws IOException {
        try (ZipFile z = new ZipFile(src)) {
            ZipEntry e = z.getEntry(name);
            if (e == null) throw new FileNotFoundException(name);
            try (InputStream in = z.getInputStream(e)) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return bo.toByteArray();
            }
        }
    }

    private List<Ent> readDirectory() throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(src, "r")) {
            long len = f.length();
            int tailLen = (int) Math.min(len, 65557L);
            byte[] tail = new byte[tailLen];
            f.seek(len - tailLen);
            f.readFully(tail);
            int e = tailLen - 22;
            while (e >= 0) {
                if (tail[e] == 0x50 && tail[e + 1] == 0x4b && tail[e + 2] == 5 && tail[e + 3] == 6) break;
                e--;
            }
            if (e < 0) throw new IOException("Bukan file APK/ZIP yang valid");
            ByteBuffer t = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN);
            int count = t.getShort(e + 10) & 0xffff;
            long cdSize = t.getInt(e + 12) & 0xffffffffL;
            long cdOff = t.getInt(e + 16) & 0xffffffffL;
            byte[] cd = new byte[(int) cdSize];
            f.seek(cdOff);
            f.readFully(cd);
            ByteBuffer c = ByteBuffer.wrap(cd).order(ByteOrder.LITTLE_ENDIAN);
            List<Ent> list = new ArrayList<>(count);
            int p = 0;
            for (int i = 0; i < count; i++) {
                if (c.getInt(p) != 0x02014b50) throw new IOException("Direktori ZIP rusak");
                int flags = c.getShort(p + 8) & 0xffff;
                int method = c.getShort(p + 10) & 0xffff;
                int time = c.getShort(p + 12) & 0xffff;
                int date = c.getShort(p + 14) & 0xffff;
                long crc = c.getInt(p + 16) & 0xffffffffL;
                long csize = c.getInt(p + 20) & 0xffffffffL;
                long usize = c.getInt(p + 24) & 0xffffffffL;
                int nl = c.getShort(p + 28) & 0xffff;
                int el = c.getShort(p + 30) & 0xffff;
                int cl = c.getShort(p + 32) & 0xffff;
                long lho = c.getInt(p + 42) & 0xffffffffL;
                byte[] name = new byte[nl];
                System.arraycopy(cd, p + 46, name, 0, nl);
                list.add(new Ent(name, flags, method, time, date, crc, csize, usize, lho));
                p += 46 + nl + el + cl;
            }
            return list;
        }
    }

    private static final class Rec {
        Ent e;
        int flags, method;
        long crc, csize, usize, lho;
    }

    public void rewrite(File dst, Skip skip, Replace rep) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(src, "r");
             Counter out = new Counter(new BufferedOutputStream(new FileOutputStream(dst), 1 << 16))) {
            List<Rec> recs = new ArrayList<>();
            byte[] buf = new byte[1 << 16];
            for (Ent e : entries) {
                if (skip != null && skip.test(e)) continue;
                byte[] nd = rep == null ? null : rep.apply(e);
                int method = e.method;
                long crc = e.crc, csize = e.csize, usize = e.usize;
                byte[] payload = null;
                if (nd != null) {
                    CRC32 cr = new CRC32();
                    cr.update(nd, 0, nd.length);
                    crc = cr.getValue();
                    usize = nd.length;
                    if (e.method == 0) {
                        payload = nd;
                        method = 0;
                        csize = usize;
                    } else {
                        payload = deflate(nd);
                        method = 8;
                        csize = payload.length;
                    }
                }
                int flags = e.flags & 0x0800;
                long align = (method == 0 && csize > 0) ? (e.name.endsWith(".so") ? 4096 : 4) : 0;
                long base = out.count + 30 + e.nameBytes.length;
                int extra = 0;
                if (align > 0) {
                    int p0 = (int) ((align - base % align) % align);
                    extra = p0 == 0 ? 0 : (p0 >= 4 ? p0 : p0 + (int) align);
                }
                byte[] ex = new byte[extra];
                if (extra >= 4) {
                    ex[0] = 0x35;
                    ex[1] = (byte) 0xD9;
                    ex[2] = (byte) ((extra - 4) & 0xff);
                    ex[3] = (byte) (((extra - 4) >> 8) & 0xff);
                }
                long lho = out.count;
                ByteBuffer h = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN);
                h.putInt(0x04034b50).putShort((short) 20).putShort((short) flags).putShort((short) method)
                        .putShort((short) e.time).putShort((short) e.date)
                        .putInt((int) crc).putInt((int) csize).putInt((int) usize)
                        .putShort((short) e.nameBytes.length).putShort((short) extra);
                out.write(h.array());
                out.write(e.nameBytes);
                out.write(ex);
                if (payload != null) {
                    out.write(payload);
                } else {
                    f.seek(e.lho);
                    byte[] lh = new byte[30];
                    f.readFully(lh);
                    ByteBuffer hb = ByteBuffer.wrap(lh).order(ByteOrder.LITTLE_ENDIAN);
                    if (hb.getInt(0) != 0x04034b50) throw new IOException("Header lokal rusak: " + e.name);
                    long dataOff = e.lho + 30 + (hb.getShort(26) & 0xffff) + (hb.getShort(28) & 0xffff);
                    f.seek(dataOff);
                    long left = e.csize;
                    while (left > 0) {
                        int n = f.read(buf, 0, (int) Math.min(buf.length, left));
                        if (n < 0) throw new EOFException(e.name);
                        out.write(buf, 0, n);
                        left -= n;
                    }
                }
                Rec r = new Rec();
                r.e = e;
                r.flags = flags;
                r.method = method;
                r.crc = crc;
                r.csize = csize;
                r.usize = usize;
                r.lho = lho;
                recs.add(r);
            }
            long cdStart = out.count;
            for (Rec r : recs) {
                ByteBuffer h = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN);
                h.putInt(0x02014b50).putShort((short) 20).putShort((short) 20)
                        .putShort((short) r.flags).putShort((short) r.method)
                        .putShort((short) r.e.time).putShort((short) r.e.date)
                        .putInt((int) r.crc).putInt((int) r.csize).putInt((int) r.usize)
                        .putShort((short) r.e.nameBytes.length).putShort((short) 0).putShort((short) 0)
                        .putShort((short) 0).putShort((short) 0).putInt(0).putInt((int) r.lho);
                out.write(h.array());
                out.write(r.e.nameBytes);
            }
            long cdSize = out.count - cdStart;
            ByteBuffer z = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
            z.putInt(0x06054b50).putShort((short) 0).putShort((short) 0)
                    .putShort((short) recs.size()).putShort((short) recs.size())
                    .putInt((int) cdSize).putInt((int) cdStart).putShort((short) 0);
            out.write(z.array());
            out.flush();
        }
    }

    private static byte[] deflate(byte[] b) {
        Deflater d = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        d.setInput(b);
        d.finish();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        while (!d.finished()) {
            int n = d.deflate(buf);
            bo.write(buf, 0, n);
        }
        d.end();
        return bo.toByteArray();
    }
}
