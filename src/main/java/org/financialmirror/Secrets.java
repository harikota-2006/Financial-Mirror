package org.financialmirror;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

@Component
class Secrets {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private final Settings settings;

    Secrets(Settings settings) { this.settings = settings; }

    static byte[] random(int bytes) {
        byte[] value = new byte[bytes];
        RANDOM.nextBytes(value);
        return value;
    }

    static String token(int bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random(bytes));
    }

    static byte[] hash(String value) { return hash(value.getBytes(StandardCharsets.UTF_8)); }

    static byte[] hash(byte[] value) {
        try { return MessageDigest.getInstance("SHA-256").digest(value); }
        catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    byte[] encrypt(UUID owner, byte[] value) {
        byte[] iv = random(12);
        byte[] ciphertext = crypt(Cipher.ENCRYPT_MODE, owner, iv, value);
        return ByteBuffer.allocate(iv.length + ciphertext.length).put(iv).put(ciphertext).array();
    }

    byte[] decrypt(UUID owner, byte[] value) {
        return crypt(Cipher.DECRYPT_MODE, owner, Arrays.copyOf(value, 12), Arrays.copyOfRange(value, 12, value.length));
    }

    private byte[] crypt(int mode, UUID owner, byte[] iv, byte[] data) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(settings.key(), "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(owner.toString().getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(data);
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    static String base32(byte[] secret) {
        StringBuilder encoded = new StringBuilder();
        int bits = 0;
        int buffer = 0;
        for (byte value : secret) {
            buffer = buffer << 8 | value & 255;
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                encoded.append(BASE32.charAt(buffer >>> bits & 31));
            }
        }
        if (bits > 0) encoded.append(BASE32.charAt(buffer << (5 - bits) & 31));
        return encoded.toString();
    }

    static String totp(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hmac = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = hmac[hmac.length - 1] & 15;
            int binary = ByteBuffer.wrap(hmac, offset, 4).getInt() & Integer.MAX_VALUE;
            return String.format(Locale.ROOT, "%06d", binary % 1_000_000);
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    static long acceptedStep(byte[] secret, long now, long last, String code) {
        if (!code.matches("[0-9]{6}")) return -1;
        byte[] supplied = code.getBytes(StandardCharsets.US_ASCII);
        for (long step = now - 1; step <= now + 1; step++) {
            if (step > last && MessageDigest.isEqual(supplied, totp(secret, step).getBytes(StandardCharsets.US_ASCII))) return step;
        }
        return -1;
    }
}
