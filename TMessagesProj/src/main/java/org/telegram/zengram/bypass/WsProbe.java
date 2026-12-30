package org.telegram.zengram.bypass;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Asks a datacenter for resPQ, the first answer of MTProto, so that only a real datacenter counts. */
public final class WsProbe {

    private static final int REQ_PQ_MULTI = 0xbe7e8ef1;
    private static final int RES_PQ = 0x05162463;
    private static final int TIMEOUT = 8000;
    private static final SecureRandom RANDOM = new SecureRandom();

    private WsProbe() {}

    /** Milliseconds to the answer, from the start. */
    public static int regular(int dc) throws WsDial.Failure {
        long started = System.nanoTime();
        Socket socket = new Socket();
        String step = "silent";
        try {
            socket.connect(new InetSocketAddress(WsRoute.datacenterAddress(dc), 443), TIMEOUT);
            socket.setTcpNoDelay(true);
            exchange(socket, dc, false);
            return (int) ((System.nanoTime() - started) / 1_000_000);
        } catch (WsDial.Failure e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new WsDial.Failure(step);
        } catch (Exception e) {
            throw new WsDial.Failure("refused");
        } finally {
            WsDial.closeQuietly(socket);
        }
    }

    public static int route(WsRoute route, int dc, boolean media) throws WsDial.Failure {
        long started = System.nanoTime();
        Socket socket = new WsDial().connect(route);
        try {
            exchange(socket, media ? -dc : dc, true);
            return (int) ((System.nanoTime() - started) / 1_000_000);
        } catch (WsDial.Failure e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new WsDial.Failure("dc-silent");
        } catch (Exception e) {
            throw new WsDial.Failure("closed");
        } finally {
            WsDial.closeQuietly(socket);
        }
    }

    private static void exchange(Socket socket, int dc, boolean frames) throws Exception {
        socket.setSoTimeout(TIMEOUT);
        byte[] init = init(dc);
        Cipher encrypt = cipher(Arrays.copyOfRange(init, 8, 40), Arrays.copyOfRange(init, 40, 56));
        byte[] reversed = new byte[48];
        for (int i = 0; i < 48; i++) {
            reversed[i] = init[55 - i];
        }
        Cipher decrypt = cipher(Arrays.copyOfRange(reversed, 0, 32), Arrays.copyOfRange(reversed, 32, 48));
        byte[] encryptedInit = encrypt.update(init);
        System.arraycopy(encryptedInit, 56, init, 56, 8);

        byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        ByteBuffer packet = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        packet.putInt(40).putLong(0).putLong((System.currentTimeMillis() / 1000) << 32).putInt(20).putInt(REQ_PQ_MULTI).put(nonce);
        byte[] body = encrypt.update(packet.array());
        byte[] out = new byte[init.length + body.length];
        System.arraycopy(init, 0, out, 0, init.length);
        System.arraycopy(body, 0, out, init.length, body.length);
        socket.getOutputStream().write(frames ? frame(out) : out);
        socket.getOutputStream().flush();

        DataInputStream input = new DataInputStream(socket.getInputStream());
        ByteBuffer answer = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN);
        // Length, key id, message id, size, constructor, nonce.
        while (answer.position() < 4 + 8 + 8 + 4 + 4 + 16) {
            byte[] part;
            if (frames) {
                part = readFrame(input);
            } else {
                byte[] buffer = new byte[1024];
                int count = input.read(buffer);
                if (count < 0) {
                    throw new WsDial.Failure("closed");
                }
                part = Arrays.copyOf(buffer, count);
            }
            byte[] plain = part.length == 0 ? null : decrypt.update(part);
            if (plain != null) {
                answer.put(plain, 0, Math.min(plain.length, answer.remaining()));
            }
        }
        byte[] got = Arrays.copyOfRange(answer.array(), 28, 44);
        if (answer.getInt(24) != RES_PQ || !Arrays.equals(got, nonce)) {
            throw new WsDial.Failure("bad-answer");
        }
    }

    private static byte[] init(int dc) {
        byte[] init = new byte[64];
        while (true) {
            RANDOM.nextBytes(init);
            ByteBuffer view = ByteBuffer.wrap(init).order(ByteOrder.LITTLE_ENDIAN);
            int first = view.getInt(0);
            if (init[0] == (byte) 0xef || first == 0x44414548 || first == 0x54534f50 || first == 0x20544547
                    || first == 0xeeeeeeee || first == 0xdddddddd || first == 0x02010316 || view.getInt(4) == 0) {
                continue;
            }
            view.putInt(56, 0xeeeeeeee).putShort(60, (short) dc);
            return init;
        }
    }

    private static Cipher cipher(byte[] key, byte[] iv) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher;
    }

    private static byte[] frame(byte[] data) {
        byte[] mask = new byte[4];
        RANDOM.nextBytes(mask);
        boolean small = data.length < 126;
        ByteBuffer result = ByteBuffer.allocate(data.length + 8);
        result.put((byte) 0x82);
        if (small) {
            result.put((byte) (0x80 | data.length));
        } else {
            result.put((byte) (0x80 | 126)).putShort((short) data.length);
        }
        result.put(mask);
        for (int i = 0; i < data.length; i++) {
            result.put((byte) (data[i] ^ mask[i & 3]));
        }
        return Arrays.copyOf(result.array(), result.position());
    }

    private static byte[] readFrame(DataInputStream input) throws IOException {
        int opcode = input.readUnsignedByte() & 15;
        int length = input.readUnsignedByte() & 127;
        if (length == 126) {
            length = input.readUnsignedShort();
        } else if (length == 127) {
            length = (int) Math.min(input.readLong(), 65536);
        }
        byte[] data = new byte[length];
        input.readFully(data);
        if (opcode == 8) {
            throw new WsDial.Failure("closed");
        }
        return opcode <= 2 ? data : new byte[0];
    }
}
