package org.telegram.zengram.runes;

import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** scrypt (RFC 7914) with p = 1: Android has no ready one. */
final class Scrypt {

    private Scrypt() {}

    static byte[] derive(byte[] password, byte[] salt, int n, int r, int size) {
        try {
            final byte[] block = pbkdf2(password, salt, 128 * r);
            final int words = 32 * r;
            final int[] x = new int[words];
            for (int i = 0; i < words; i++) {
                x[i] = (block[i * 4] & 0xFF) | (block[i * 4 + 1] & 0xFF) << 8 | (block[i * 4 + 2] & 0xFF) << 16 | (block[i * 4 + 3] & 0xFF) << 24;
            }
            final int[][] v = new int[n][];
            final int[] y = new int[words];
            for (int i = 0; i < n; i++) {
                v[i] = x.clone();
                mix(x, y, r);
            }
            for (int i = 0; i < n; i++) {
                final int[] other = v[x[words - 16] & (n - 1)];
                for (int k = 0; k < words; k++) {
                    x[k] ^= other[k];
                }
                mix(x, y, r);
            }
            for (int i = 0; i < words; i++) {
                block[i * 4] = (byte) x[i];
                block[i * 4 + 1] = (byte) (x[i] >>> 8);
                block[i * 4 + 2] = (byte) (x[i] >>> 16);
                block[i * 4 + 3] = (byte) (x[i] >>> 24);
            }
            return pbkdf2(password, block, size);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** PBKDF2-HMAC-SHA256 with one iteration. */
    private static byte[] pbkdf2(byte[] password, byte[] salt, int size) throws Exception {
        final Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(password, "HmacSHA256"));
        final byte[] result = new byte[size];
        for (int i = 1, position = 0; position < size; i++) {
            mac.update(salt);
            mac.update(new byte[]{(byte) (i >>> 24), (byte) (i >>> 16), (byte) (i >>> 8), (byte) i});
            final byte[] part = mac.doFinal();
            final int count = Math.min(part.length, size - position);
            System.arraycopy(part, 0, result, position, count);
            position += count;
        }
        return result;
    }

    private static void mix(int[] b, int[] y, int r) {
        final int[] x = Arrays.copyOfRange(b, (2 * r - 1) * 16, 2 * r * 16);
        for (int i = 0; i < 2 * r; i++) {
            for (int k = 0; k < 16; k++) {
                x[k] ^= b[i * 16 + k];
            }
            salsa(x);
            System.arraycopy(x, 0, y, ((i & 1) == 0 ? i / 2 : r + i / 2) * 16, 16);
        }
        System.arraycopy(y, 0, b, 0, b.length);
    }

    private static void quarter(int[] x, int a, int b, int c, int d) {
        x[b] ^= Integer.rotateLeft(x[a] + x[d], 7);
        x[c] ^= Integer.rotateLeft(x[b] + x[a], 9);
        x[d] ^= Integer.rotateLeft(x[c] + x[b], 13);
        x[a] ^= Integer.rotateLeft(x[d] + x[c], 18);
    }

    private static void salsa(int[] b) {
        final int[] x = b.clone();
        for (int i = 0; i < 4; i++) {
            quarter(x, 0, 4, 8, 12);
            quarter(x, 5, 9, 13, 1);
            quarter(x, 10, 14, 2, 6);
            quarter(x, 15, 3, 7, 11);
            quarter(x, 0, 1, 2, 3);
            quarter(x, 5, 6, 7, 4);
            quarter(x, 10, 11, 8, 9);
            quarter(x, 15, 12, 13, 14);
        }
        for (int i = 0; i < 16; i++) {
            b[i] += x[i];
        }
    }
}
