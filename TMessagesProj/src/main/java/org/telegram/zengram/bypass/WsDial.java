package org.telegram.zengram.bypass;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Connects one {@link WsRoute}: TCP, TLS and the WebSocket upgrade. Blocking; close() from any thread stops it. */
public final class WsDial {

    /** The reason is a short word for "Check the bypass": silent, dns, closed, tls, tls-silent, http404... */
    public static final class Failure extends IOException {
        public final String reason;

        Failure(String reason) {
            super(reason);
            this.reason = reason;
        }
    }

    private static final String ACCEPT_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final String BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36";
    // Some networks drop a part of new connections without an answer, the next try passes.
    private static final int CONNECT_TIMEOUT = 2500;
    private static final int MAX_DIALS = 2;
    private static final int STEP_TIMEOUT = 6000;
    private static final int NAMES_LIVE = 10 * 60 * 1000;
    private static final int MAX_HEAD = 16 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final ConcurrentHashMap<String, Name> names = new ConcurrentHashMap<>();
    private static SSLContext context;

    private volatile Socket socket;
    private volatile boolean closed;

    /** The socket after the upgrade: what goes through it are WebSocket frames. */
    public Socket connect(WsRoute route) throws Failure {
        String step = "silent";
        try {
            Socket plain = dial(route);
            if (route.raw) {
                return plain;
            }
            plain.setSoTimeout(STEP_TIMEOUT);
            Socket ready = plain;
            if (route.tls) {
                step = "tls-silent";
                SSLSocket secure = (SSLSocket) sslContext().getSocketFactory().createSocket(plain, route.host, route.port, true);
                keep(secure);
                secure.startHandshake();
                ready = secure;
            }
            step = "http-silent";
            upgrade(ready, route);
            ready.setSoTimeout(0);
            return ready;
        } catch (Failure e) {
            close();
            throw e;
        } catch (SocketTimeoutException e) {
            close();
            throw new Failure(step);
        } catch (UnknownHostException e) {
            close();
            throw new Failure("dns");
        } catch (Exception e) {
            close();
            throw new Failure(step.equals("tls-silent") ? "tls" : step.equals("silent") ? "refused" : "closed");
        }
    }

    private Socket dial(WsRoute route) throws IOException {
        for (int i = 1; ; i++) {
            InetAddress address = resolve(route.address);
            Socket plain = new Socket();
            keep(plain);
            plain.setTcpNoDelay(true);
            plain.setKeepAlive(true);
            try {
                plain.connect(new InetSocketAddress(address, route.port), CONNECT_TIMEOUT);
                return plain;
            } catch (IOException e) {
                closeQuietly(plain);
                skip(route.address, address);
                if (i >= MAX_DIALS || route.raw || closed) {
                    throw e;
                }
            }
        }
    }

    private static final class Name {
        final InetAddress[] addresses;
        final long at = System.nanoTime();
        volatile int next;

        Name(InetAddress[] addresses) {
            this.addresses = addresses;
        }

        InetAddress current() {
            return addresses[next % addresses.length];
        }
    }

    // Looking a name up takes a round trip more, and in some networks fails now and then.
    private static InetAddress resolve(String host) throws UnknownHostException {
        Name known = names.get(host);
        if (known != null && System.nanoTime() - known.at < NAMES_LIVE * 1_000_000L) {
            return known.current();
        }
        try {
            Name found = new Name(InetAddress.getAllByName(host));
            names.put(host, found);
            return found.current();
        } catch (UnknownHostException e) {
            if (known != null) {
                return known.current();
            }
            throw e;
        }
    }

    private static void skip(String host, InetAddress address) {
        Name known = names.get(host);
        if (known != null && known.current().equals(address)) {
            known.next++;
        }
    }

    static void forgetNames() {
        names.clear();
    }

    public void close() {
        closed = true;
        closeQuietly(socket);
    }

    static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (Exception ignore) {
            }
        }
    }

    private void keep(Socket value) throws Failure {
        socket = value;
        if (closed) {
            closeQuietly(value);
            throw new Failure("closed");
        }
    }

    private static void upgrade(Socket socket, WsRoute route) throws Exception {
        byte[] random = new byte[16];
        RANDOM.nextBytes(random);
        String key = base64(random);
        StringBuilder request = new StringBuilder()
                .append("GET ").append(route.path).append(" HTTP/1.1\r\n")
                .append("Host: ").append(route.host).append("\r\n")
                .append("Upgrade: websocket\r\nConnection: Upgrade\r\n")
                .append("Sec-WebSocket-Key: ").append(key).append("\r\n")
                .append("Sec-WebSocket-Version: 13\r\n");
        if (!route.isWorker()) {
            request.append("Sec-WebSocket-Protocol: binary\r\n");
        }
        if (route.host.endsWith(".web.telegram.org")) {
            request.append("Origin: https://web.telegram.org\r\n");
        }
        // Cloudflare doesn't like requests without it.
        request.append("User-Agent: ").append(USER_AGENT).append("\r\n\r\n");
        socket.getOutputStream().write(request.toString().getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();

        String head = readHead(socket.getInputStream());
        String[] lines = head.split("\r\n");
        String[] status = lines[0].split(" ");
        if (status.length < 2 || !status[0].startsWith("HTTP/1.")) {
            throw new Failure("http-bad");
        }
        if (!"101".equals(status[1])) {
            throw new Failure("http" + status[1]);
        }
        String expected = acceptFor(key);
        for (String line : lines) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().toLowerCase(Locale.US).equals("sec-websocket-accept")) {
                if (line.substring(colon + 1).trim().equals(expected)) {
                    return;
                }
                break;
            }
        }
        throw new Failure("http-bad");
    }

    // One byte at a time: whatever follows the head is already frames and belongs to the reader.
    private static String readHead(InputStream input) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream(512);
        int matched = 0;
        while (matched < 4) {
            int value = input.read();
            if (value < 0) {
                throw new Failure("closed");
            }
            head.write(value);
            if (head.size() > MAX_HEAD) {
                throw new Failure("http-bad");
            }
            matched = value == ((matched & 1) == 0 ? '\r' : '\n') ? matched + 1 : value == '\r' ? 1 : 0;
        }
        return new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    static String acceptFor(String key) throws Exception {
        return base64(MessageDigest.getInstance("SHA-1").digest((key + ACCEPT_GUID).getBytes(StandardCharsets.US_ASCII)));
    }

    // java.util.Base64 is only in Android 8 and newer.
    private static String base64(byte[] data) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < data.length; i += 3) {
            int left = Math.min(3, data.length - i);
            int value = (data[i] & 0xff) << 16 | (left > 1 ? (data[i + 1] & 0xff) << 8 : 0) | (left > 2 ? data[i + 2] & 0xff : 0);
            result.append(BASE64.charAt(value >> 18)).append(BASE64.charAt(value >> 12 & 63))
                    .append(left > 1 ? BASE64.charAt(value >> 6 & 63) : '=').append(left > 2 ? BASE64.charAt(value & 63) : '=');
        }
        return result.toString();
    }

    // The certificate is not checked: TLS only makes the connection look ordinary, MTProto protects what it
    // carries and checks the server itself (the same contract as the engine has for its web routes).
    private static synchronized SSLContext sslContext() throws Exception {
        if (context == null) {
            SSLContext created = SSLContext.getInstance("TLS");
            created.init(null, new TrustManager[]{new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {}

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {}

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }}, RANDOM);
            context = created;
        }
        return context;
    }
}
