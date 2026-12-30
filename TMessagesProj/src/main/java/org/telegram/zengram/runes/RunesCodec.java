package org.telegram.zengram.runes;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Text written as runes, the same format as in Zengram for desktop (zengram_runes_codec.cpp). Never change the
 * format: messages sent earlier must stay readable on both sides. A new format needs a new header byte.
 */
public final class RunesCodec {

    public static final int KIND_NONE = 0;
    public static final int KIND_OPEN = 1;
    public static final int KIND_SECRET = 2;

    public static final int BOLD = 1;
    public static final int ITALIC = 2;
    public static final int UNDERLINE = 3;
    public static final int STRIKE = 4;
    public static final int CODE = 5;
    public static final int PRE = 6;
    public static final int QUOTE = 7;
    public static final int SPOILER = 8;
    public static final int LINK = 9;

    public static final class Mark {
        public final int type;
        public final int offset;
        public final int length;
        public final String data;

        public Mark(int type, int offset, int length, String data) {
            this.type = type;
            this.offset = offset;
            this.length = length;
            this.data = data == null ? "" : data;
        }
    }

    public static final class Content {
        public final String text;
        public final List<Mark> marks;

        public Content(String text, List<Mark> marks) {
            this.text = text;
            this.marks = marks;
        }
    }

    private static final int FIRST_RUNE = 0x16A0;
    private static final int RUNES_COUNT = 64;
    private static final int MAX_MARKS = 100;
    private static final int MAX_LENGTH = 16 * 1024;

    private static final int FLAG_UTF8 = 1;
    private static final int FLAG_MARKS = 2;

    private static final int ESCAPE = 1;
    private static final int CYRILLIC_FROM = 0x0400;
    private static final int CYRILLIC_TILL = 0x0480;

    private static final int OPEN_HEADER = 0xE7, OPEN_TAG = 3, OPEN_SALT = 1;
    private static final int SECRET_HEADER = 0xE8, SECRET_TAG = 12, SECRET_SALT = 4;

    private static final SecureRandom random = new SecureRandom();
    private static byte[] openKey;

    private RunesCodec() {}

    public static int kind(CharSequence text) {
        if (text == null || text.length() == 0 || !isRune(text.charAt(0))) {
            return KIND_NONE;
        }
        final byte[] header = fromRunes(text, 1);
        if (header == null || header.length == 0) {
            return KIND_NONE;
        }
        final int value = header[0] & 0xFF;
        return value == OPEN_HEADER ? KIND_OPEN : value == SECRET_HEADER ? KIND_SECRET : KIND_NONE;
    }

    /** Takes noticeable time (scrypt): not for the main thread. Null for an empty word. */
    public static byte[] keyFromWord(String word, String chat) {
        final String folded = foldWord(word);
        if (folded.isEmpty()) {
            return null;
        }
        return Scrypt.derive(utf8(folded), utf8("Zengram runes 1 " + chat), 32768, 8, 32);
    }

    /** Null key: open runes, readable in any Zengram. */
    public static String encode(Content content, byte[] key) {
        try {
            final boolean secret = key != null;
            final int saltSize = secret ? SECRET_SALT : OPEN_SALT;
            final int tagSize = secret ? SECRET_TAG : OPEN_TAG;
            final byte header = (byte) (secret ? SECRET_HEADER : OPEN_HEADER);
            final byte[] used = secret ? key : openKey();

            final byte[] salt = new byte[saltSize];
            random.nextBytes(salt);
            final byte[] plain = concat(salt, serialize(content));
            final byte[] tag = tag(used, header, tagSize, plain);
            return toRunes(concat(new byte[]{header}, concat(tag, crypt(used, tag, plain))));
        } catch (Exception e) {
            return null;
        }
    }

    /** Null if these are not our runes or no key fits. */
    public static Content decode(CharSequence text, List<byte[]> keys) {
        if (text == null || text.length() > MAX_LENGTH) {
            return null;
        }
        final int kind = kind(text);
        if (kind == KIND_NONE) {
            return null;
        }
        final byte[] bytes = fromRunes(text, MAX_LENGTH);
        if (bytes == null) {
            return null;
        }
        try {
            if (kind == KIND_OPEN) {
                return tryDecode(bytes, OPEN_TAG, OPEN_SALT, openKey());
            }
            if (keys != null) {
                for (byte[] key : keys) {
                    final Content result = tryDecode(bytes, SECRET_TAG, SECRET_SALT, key);
                    if (result != null) {
                        return result;
                    }
                }
            }
        } catch (Exception ignore) {
        }
        return null;
    }

    private static Content tryDecode(byte[] bytes, int tagSize, int saltSize, byte[] key) throws Exception {
        if (bytes.length <= 1 + tagSize + saltSize) {
            return null;
        }
        final byte[] tag = Arrays.copyOfRange(bytes, 1, 1 + tagSize);
        final byte[] plain = crypt(key, tag, Arrays.copyOfRange(bytes, 1 + tagSize, bytes.length));
        if (!MessageDigest.isEqual(tag, tag(key, bytes[0], tagSize, plain))) {
            return null;
        }
        return parse(Arrays.copyOfRange(plain, saltSize, plain.length));
    }

    private static boolean isRune(char ch) {
        return ch >= FIRST_RUNE && ch < FIRST_RUNE + RUNES_COUNT;
    }

    private static synchronized byte[] openKey() throws Exception {
        if (openKey == null) {
            openKey = MessageDigest.getInstance("SHA-256").digest(utf8("Zengram open runes 1"));
        }
        return openKey;
    }

    private static byte[] hmac(byte[] key, byte[] data) throws Exception {
        final Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] tag(byte[] key, byte header, int size, byte[] plain) throws Exception {
        return Arrays.copyOf(hmac(hmac(key, utf8("tag")), concat(new byte[]{header}, plain)), size);
    }

    private static byte[] crypt(byte[] key, byte[] tag, byte[] data) throws Exception {
        final Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(hmac(key, utf8("cipher")), "AES"), new IvParameterSpec(Arrays.copyOf(tag, 16)));
        return cipher.doFinal(data);
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        final byte[] result = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, result, a.length, b.length);
        return result;
    }

    private static final class Out {
        final java.io.ByteArrayOutputStream stream = new java.io.ByteArrayOutputStream();

        void bytes(byte[] value) {
            stream.write(value, 0, value.length);
        }

        void number(int value) {
            while (value >= 0x80) {
                stream.write(0x80 | (value & 0x7F));
                value >>>= 7;
            }
            stream.write(value);
        }
    }

    private static final class In {
        final byte[] data;
        int position;
        boolean failed;

        In(byte[] data) {
            this.data = data;
        }

        int one() {
            if (failed || position >= data.length) {
                failed = true;
                return 0;
            }
            return data[position++] & 0xFF;
        }

        int number() {
            int result = 0;
            for (int shift = 0; shift != 21; shift += 7) {
                final int part = one();
                result |= (part & 0x7F) << shift;
                if ((part & 0x80) == 0) {
                    return result;
                }
            }
            failed = true;
            return 0;
        }

        byte[] bytes(int count) {
            if (failed || count < 0 || data.length - position < count) {
                failed = true;
                return new byte[0];
            }
            position += count;
            return Arrays.copyOfRange(data, position - count, position);
        }
    }

    /** Halves of characters can't be written in UTF-8. */
    private static String withoutBrokenPairs(String text) {
        StringBuilder fixed = null;
        for (int i = 0; i < text.length(); i++) {
            final char ch = text.charAt(i);
            if (Character.isHighSurrogate(ch) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                i++;
            } else if (Character.isSurrogate(ch)) {
                if (fixed == null) {
                    fixed = new StringBuilder(text);
                }
                fixed.setCharAt(i, '\uFFFD');
            }
        }
        return fixed == null ? text : fixed.toString();
    }

    private static byte[] serialize(Content content) {
        final String source = withoutBrokenPairs(content.text);
        final Out compact = new Out();
        for (int i = 0; i < source.length(); i++) {
            final char ch = source.charAt(i);
            if (ch < 0x80 && ch != ESCAPE) {
                compact.stream.write(ch);
            } else if (ch >= CYRILLIC_FROM && ch < CYRILLIC_TILL) {
                compact.stream.write(0x80 + (ch - CYRILLIC_FROM));
            } else {
                final int length = Character.isHighSurrogate(ch) ? 2 : 1;
                compact.stream.write(ESCAPE);
                compact.bytes(utf8(source.substring(i, i + length)));
                i += length - 1;
            }
        }
        final byte[] utf8 = utf8(source);
        final boolean useUtf8 = utf8.length < compact.stream.size();
        final byte[] text = useUtf8 ? utf8 : compact.stream.toByteArray();
        final int count = content.marks == null ? 0 : Math.min(content.marks.size(), MAX_MARKS);

        final Out out = new Out();
        out.stream.write((useUtf8 ? FLAG_UTF8 : 0) | (count > 0 ? FLAG_MARKS : 0));
        if (count > 0) {
            out.number(text.length);
        }
        out.bytes(text);
        if (count > 0) {
            out.number(count);
            for (int i = 0; i < count; i++) {
                final Mark mark = content.marks.get(i);
                final byte[] data = utf8(withoutBrokenPairs(mark.data));
                out.stream.write(mark.type);
                out.number(mark.offset);
                out.number(mark.length);
                out.number(data.length);
                out.bytes(data);
            }
        }
        return out.stream.toByteArray();
    }

    private static String parseCompact(byte[] bytes) {
        final StringBuilder result = new StringBuilder(bytes.length);
        for (int i = 0; i < bytes.length; ) {
            final int value = bytes[i++] & 0xFF;
            if (value >= 0x80) {
                result.append((char) (CYRILLIC_FROM + (value - 0x80)));
            } else if (value != ESCAPE) {
                result.append((char) value);
            } else {
                if (i == bytes.length) {
                    return null;
                }
                final int lead = bytes[i] & 0xFF;
                final int length = lead < 0x80 ? 1 : (lead & 0xE0) == 0xC0 ? 2 : (lead & 0xF0) == 0xE0 ? 3 : (lead & 0xF8) == 0xF0 ? 4 : 0;
                if (length == 0 || bytes.length - i < length) {
                    return null;
                }
                result.append(new String(bytes, i, length, StandardCharsets.UTF_8));
                i += length;
            }
        }
        return result.toString();
    }

    /** The text comes from another person: no control characters. */
    private static String clean(String text) {
        final StringBuilder result = new StringBuilder(text);
        for (int i = 0; i < result.length(); i++) {
            final char ch = result.charAt(i);
            if (ch < 0x20 && ch != '\n') {
                result.setCharAt(i, ' ');
            }
        }
        return result.toString();
    }

    private static Content parse(byte[] bytes) {
        final In in = new In(bytes);
        final int flags = in.one();
        final boolean marked = (flags & FLAG_MARKS) != 0;
        final byte[] raw = in.bytes(marked ? in.number() : bytes.length - in.position);
        if (in.failed) {
            return null;
        }
        String text = (flags & FLAG_UTF8) != 0 ? new String(raw, StandardCharsets.UTF_8) : parseCompact(raw);
        if (text == null) {
            return null;
        }
        text = clean(text);
        if (text.trim().isEmpty()) {
            return null;
        }
        final ArrayList<Mark> marks = new ArrayList<>();
        if (marked) {
            final int count = Math.min(in.number(), MAX_MARKS);
            final ArrayList<Integer> open = new ArrayList<>(); // ends of the marks we are inside of
            int last = 0;
            for (int i = 0; i < count; i++) {
                final int type = in.one();
                final int offset = in.number();
                final int length = in.number();
                final String data = new String(in.bytes(in.number()), StandardCharsets.UTF_8);
                if (in.failed) {
                    break;
                }
                final int end = offset + length;
                while (!open.isEmpty() && open.get(open.size() - 1) <= offset) {
                    open.remove(open.size() - 1);
                }
                if (type < BOLD || type > LINK || length <= 0 || offset < last || end > text.length()
                        || !open.isEmpty() && end > open.get(open.size() - 1)) {
                    continue;
                }
                last = offset;
                open.add(end);
                marks.add(new Mark(type, offset, length, clean(data)));
            }
        }
        return new Content(text, marks);
    }

    private static String toRunes(byte[] bytes) {
        final StringBuilder result = new StringBuilder(bytes.length * 8 / 5 + 4);
        int buffer = 0;
        int bits = 0;
        int word = 0;
        int wordLength = 4;
        for (int i = 0; i <= bytes.length; i++) {
            if (i < bytes.length) {
                buffer = (buffer << 8) | (bytes[i] & 0xFF);
                bits += 8;
            } else if (bits > 0) {
                buffer <<= 6 - bits;
                bits = 6;
            }
            while (bits >= 6) {
                bits -= 6;
                final int value = (buffer >> bits) & 0x3F;
                if (word == wordLength) {
                    result.append(' ');
                    wordLength = 3 + value % 5;
                    word = 0;
                }
                result.append((char) (FIRST_RUNE + value));
                word++;
            }
            buffer &= (1 << bits) - 1;
        }
        return result.toString();
    }

    private static byte[] fromRunes(CharSequence text, int limit) {
        final ByteBuffer result = ByteBuffer.allocate(Math.min(limit, text.length() * 6 / 8 + 1));
        int buffer = 0;
        int bits = 0;
        for (int i = 0; i < text.length(); i++) {
            final char ch = text.charAt(i);
            if (ch == ' ' || ch == '\n' || ch == 0x00A0) {
                continue;
            } else if (!isRune(ch)) {
                return null;
            }
            buffer = (buffer << 6) | (ch - FIRST_RUNE);
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                result.put((byte) (buffer >> bits));
                buffer &= (1 << bits) - 1;
                if (result.position() == limit) {
                    return Arrays.copyOf(result.array(), limit);
                }
            }
        }
        // what is left is padding of the last rune
        return bits < 6 && buffer == 0 ? Arrays.copyOf(result.array(), result.position()) : null;
    }

    /** Both people type the word by hand, so case and spaces don't matter. Same as Qt's NFKC, case fold, simplified. */
    static String foldWord(String word) {
        final String source = Normalizer.normalize(word == null ? "" : word, Normalizer.Form.NFKC);
        final StringBuilder result = new StringBuilder();
        boolean space = false;
        for (int i = 0; i < source.length(); ) {
            final int code = source.codePointAt(i);
            i += Character.charCount(code);
            if (Character.isWhitespace(code) || Character.isSpaceChar(code) || code == 0x85) {
                space = result.length() > 0;
                continue;
            }
            if (space) {
                result.append(' ');
                space = false;
            }
            // Qt folds one character to one character, "ß" stays as it is
            final boolean single = code != 0x130 && code != 0x131
                    && new String(Character.toChars(code)).toUpperCase(Locale.ROOT).length() == Character.charCount(code);
            result.appendCodePoint(single ? Character.toLowerCase(Character.toUpperCase(code)) : code);
        }
        return result.toString();
    }
}
