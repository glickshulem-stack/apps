package com.glickshulem.soundlock;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** The secret talk while connecting: the 4 numbers prove who we are, and nobody listening can read the answer. No Android in here. */
final class Secret {
    private final byte[] z, m, mine;

    /** code like "04-18-09-21"; theirs = the tablet's public key. */
    Secret(String code, byte[] theirs) throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair k = g.generateKeyPair();
        KeyAgreement a = KeyAgreement.getInstance("ECDH");
        a.init(k.getPrivate());
        a.doPhase(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(theirs)), true);
        z = a.generateSecret();
        mine = k.getPublic().getEncoded();
        m = join(code.getBytes(StandardCharsets.US_ASCII), theirs, mine);
    }

    /** What the tablet must see: our public key, then the proof that we know the numbers. */
    byte[] proof() throws GeneralSecurityException { return join(mine, mac("proof")); }

    /** Opens the answer; fails if it was changed on the way. */
    byte[] open(byte[] gift) throws GeneralSecurityException {
        if (gift == null || gift.length < 28) throw new GeneralSecurityException("short");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(mac("gift"), "AES"), new GCMParameterSpec(128, gift, 0, 12));
        return c.doFinal(gift, 12, gift.length - 12);
    }

    private byte[] mac(String what) throws GeneralSecurityException {
        Mac h = Mac.getInstance("HmacSHA256");
        h.init(new SecretKeySpec(z, "HmacSHA256"));
        h.update(what.getBytes(StandardCharsets.US_ASCII));
        return h.doFinal(m);
    }

    private static byte[] join(byte[]... p) {
        int n = 0;
        for (byte[] b : p) n += b.length;
        byte[] r = new byte[n];
        n = 0;
        for (byte[] b : p) { System.arraycopy(b, 0, r, n, b.length); n += b.length; }
        return r;
    }
}
