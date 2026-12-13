package com.apkeditor;

import android.content.Context;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;

/** Kunci tanda tangan dibuat sekali, lalu dipakai terus supaya APK hasil edit bisa saling update. */
final class Keys {
    static final class Pair {
        final PrivateKey key;
        final X509Certificate cert;

        Pair(PrivateKey key, X509Certificate cert) {
            this.key = key;
            this.cert = cert;
        }
    }

    private Keys() {}

    static Pair load(Context ctx) throws Exception {
        File kf = new File(ctx.getFilesDir(), "key.pk8");
        File cf = new File(ctx.getFilesDir(), "cert.der");
        if (!kf.exists() || !cf.exists()) generate(kf, cf);
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(readAll(kf)));
        X509Certificate cert;
        try (InputStream in = new FileInputStream(cf)) {
            cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
        return new Pair(key, cert);
    }

    private static void generate(File kf, File cf) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        X500Name name = new X500Name("CN=APK Editor");
        long now = System.currentTimeMillis();
        long day = 86400000L;
        X509CertificateHolder holder = new JcaX509v3CertificateBuilder(
                name, BigInteger.valueOf(now), new Date(now - day), new Date(now + 9000L * day),
                name, kp.getPublic())
                .build(new JcaContentSignerBuilder("SHA256withRSA").build(kp.getPrivate()));
        X509Certificate cert = new JcaX509CertificateConverter().getCertificate(holder);
        try (FileOutputStream o = new FileOutputStream(kf)) {
            o.write(kp.getPrivate().getEncoded());
        }
        try (FileOutputStream o = new FileOutputStream(cf)) {
            o.write(cert.getEncoded());
        }
    }

    private static byte[] readAll(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            return bo.toByteArray();
        }
    }
}
