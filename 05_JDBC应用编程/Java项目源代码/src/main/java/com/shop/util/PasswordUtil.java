package com.shop.util;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;

public final class PasswordUtil {
    private static final int ITERATIONS = 600_000;
    private static final String FORMAT = "pbkdf2-sha256$" + ITERATIONS + "$";
    private static final String LEGACY_PREFIX = "sha256:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private PasswordUtil() {
    }

    public static String hash(char[] password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] key = derive(password, salt);
        try {
            return FORMAT + HEX.formatHex(salt) + "$" + HEX.formatHex(key);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    public static boolean isLegacy(String stored) {
        return stored != null && stored.startsWith(LEGACY_PREFIX);
    }

    public static boolean matches(char[] password, String stored) {
        if (password == null || stored == null) {
            return false;
        }
        try {
            if (isLegacy(stored) && stored.length() == LEGACY_PREFIX.length() + 64) {
                byte[] expected = HEX.parseHex(stored.substring(LEGACY_PREFIX.length()));
                return compareAndClear(expected, legacyDigest(password));
            }
            int saltEnd = FORMAT.length() + 32;
            if (!stored.startsWith(FORMAT) || stored.length() != saltEnd + 65
                    || stored.charAt(saltEnd) != '$') {
                return false;
            }
            byte[] salt = HEX.parseHex(stored, FORMAT.length(), saltEnd);
            byte[] expected = HEX.parseHex(stored, saltEnd + 1, stored.length());
            return compareAndClear(expected, derive(password, salt));
        } catch (IllegalArgumentException malformedHash) {
            return false;
        }
    }

    private static boolean compareAndClear(byte[] expected, byte[] actual) {
        try {
            return MessageDigest.isEqual(expected, actual);
        } finally {
            Arrays.fill(expected, (byte) 0);
            Arrays.fill(actual, (byte) 0);
        }
    }

    private static byte[] derive(char[] password, byte[] salt) {
        PBEKeySpec key = new PBEKeySpec(password, salt, ITERATIONS, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("密码处理不可用。", e);
        } finally {
            key.clearPassword();
        }
    }

    private static byte[] legacyDigest(char[] password) {
        ByteBuffer bytes = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password));
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(bytes);
            return digest.digest();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("密码处理不可用。", e);
        } finally {
            bytes.clear();
            while (bytes.hasRemaining()) {
                bytes.put((byte) 0);
            }
        }
    }
}
