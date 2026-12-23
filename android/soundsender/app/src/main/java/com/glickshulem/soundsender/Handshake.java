package com.glickshulem.soundsender;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The tablet's side of pairing: proves that the watch knows the 4 numbers, then seals the hotspot and the key for it.
 * The rules are in NOTES.md, "Connection". No Android in here, so it can be tested on any computer.
 */
final class Handshake {
    static final int KEY = 91, PROOF = 32;
    private final KeyPair mine;
    final byte[] hello;

    Handshake() throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        mine = g.generateKeyPair();
        hello = mine.getPublic().getEncoded();
        if (hello.length != KEY) throw new GeneralSecurityException("key of " + hello.length + " bytes");
    }

    /** Checks the watch's key and proof. Gives back the sealed gift, or null when the numbers were wrong. */
    byte[] answer(byte[] message, String code, String gift) {
        if (message.length != KEY + PROOF) return null;
        try {
            byte[] theirs = Arrays.copyOf(message, KEY), proof = Arrays.copyOfRange(message, KEY, KEY + PROOF);
            ECPublicKey watch = (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(theirs));
            if (!onOurCurve(watch)) return null;
            KeyAgreement a = KeyAgreement.getInstance("ECDH");
            a.init(mine.getPrivate());
            a.doPhase(watch, true);
            byte[] z = a.generateSecret();
            if (!MessageDigest.isEqual(proof, mac(z, "proof", code, hello, theirs))) return null;
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(mac(z, "gift", code, hello, theirs), "AES"), new GCMParameterSpec(128, iv));
            byte[] sealed = c.doFinal(gift.getBytes(StandardCharsets.UTF_8)), out = Arrays.copyOf(iv, 12 + sealed.length);
            System.arraycopy(sealed, 0, out, 12, sealed.length);
            return out;
        } catch (GeneralSecurityException | RuntimeException e) {
            return null;
        }
    }

    private boolean onOurCurve(ECPublicKey k) {
        ECParameterSpec a = ((ECPublicKey) mine.getPublic()).getParams(), b = k.getParams();
        if (!a.getCurve().equals(b.getCurve()) || !a.getGenerator().equals(b.getGenerator()) || !a.getOrder().equals(b.getOrder())) return false;
        BigInteger p = ((ECFieldFp) a.getCurve().getField()).getP(), x = k.getW().getAffineX(), y = k.getW().getAffineY();
        if (x == null || y == null || x.signum() < 0 || y.signum() < 0 || x.compareTo(p) >= 0 || y.compareTo(p) >= 0) return false;
        return y.multiply(y).subtract(x.multiply(x).add(a.getCurve().getA()).multiply(x).add(a.getCurve().getB())).mod(p).signum() == 0;
    }

    static byte[] mac(byte[] z, String what, String code, byte[] tablet, byte[] watch) throws GeneralSecurityException {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(z, "HmacSHA256"));
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] part : new byte[][]{what.getBytes(StandardCharsets.US_ASCII), code.getBytes(StandardCharsets.US_ASCII), tablet, watch}) b.write(part, 0, part.length);
        return m.doFinal(b.toByteArray());
    }
}
