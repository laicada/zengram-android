package org.telegram.zengram.bypass;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * A stream the engine asked for. It races the ways to the datacenter; the first WebSocket that opens
 * carries the stream. The engine makes its own upgrade request and knows nothing about the ways, so its
 * request is answered here and only the frames go further.
 */
final class WsStream {

    interface Host {
        void opened(long id);
        /** False: stop reading until {@link #resume}. */
        boolean received(long id, byte[] data, int length);
        void sent(long id, int count);
        void closed(long id, String error);
        void run(Runnable task);
        void later(Runnable task, long delay);
        List<WsRoute> routes(int dc, boolean media);
        WsMemory memory();
        void directUsed(int change);
    }

    private static final long NEXT_ROUTE_DELAY = 300;
    private static final int MAX_ROUTES = 6;
    private static final long STALL_AFTER = 8000;
    private static final byte[] END = new byte[0];

    private final Host host;
    private final long id;
    private final int dc;
    private final boolean media;
    private final LinkedBlockingQueue<byte[]> outgoing = new LinkedBlockingQueue<>();
    private final Object readLock = new Object();

    private List<WsRoute> routes;
    private int nextRoute, running;
    private WsRoute winner;
    private Socket socket;
    private boolean closed, canRead = true;
    private long firstSentAt, lastReceivedAt, unansweredSince;
    private String lastError = "silent";

    WsStream(Host host, long id, int dc, boolean media) {
        this.host = host;
        this.id = id;
        this.dc = dc;
        this.media = media;
    }

    private static long clock() {
        return System.nanoTime() / 1_000_000;
    }

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }

    void start() {
        List<WsRoute> all = host.routes(dc, media);
        synchronized (this) {
            routes = all.size() > MAX_ROUTES ? all.subList(0, MAX_ROUTES) : all;
        }
        if (all.isEmpty()) {
            fail("no routes");
        } else {
            tryNext();
        }
    }

    private void tryNext() {
        WsRoute route;
        int index;
        synchronized (this) {
            if (closed || winner != null || nextRoute >= routes.size()) {
                return;
            }
            index = nextRoute++;
            route = routes.get(index);
            running++;
        }
        host.run(() -> attempt(route));
        int ping = host.memory().ping(dc, route.id, now());
        long delay = index == 0 && ping > 0 ? Math.max(400, Math.min(1200, ping * 6L)) : NEXT_ROUTE_DELAY;
        host.later(() -> {
            synchronized (this) {
                if (nextRoute != index + 1) {
                    return; // The way failed before that and the next one has started already.
                }
            }
            tryNext();
        }, delay);
    }

    private void attempt(WsRoute route) {
        // It goes on even when another way has won or the engine has given up: its result is remembered.
        Socket connected = null;
        String error = null;
        try {
            connected = new WsDial().connect(route);
        } catch (WsDial.Failure e) {
            error = e.reason;
        }
        boolean won = false, last = false;
        synchronized (this) {
            running--;
            if (connected != null && winner == null && !closed) {
                won = true;
                winner = route;
                socket = connected;
            } else if (connected == null) {
                lastError = error;
                last = running == 0 && nextRoute >= routes.size() && winner == null && !closed;
            }
        }
        if (won) {
            if (route.isDirect()) {
                host.directUsed(1);
            }
            host.opened(id);
            host.run(this::writeLoop);
        } else if (connected != null) {
            WsDial.closeQuietly(connected);
        } else {
            host.memory().failed(dc, route.id, now());
            if (last) {
                fail(lastError);
            } else {
                tryNext();
            }
        }
    }

    void write(byte[] data) {
        outgoing.add(data);
    }

    void resume() {
        synchronized (readLock) {
            canRead = true;
            readLock.notifyAll();
        }
    }

    /** The engine is done with the stream. */
    void close() {
        finish(null, false);
    }

    private void fail(String error) {
        finish(error, true);
    }

    private void finish(String error, boolean report) {
        WsRoute route;
        boolean stalled;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            route = winner;
            stalled = unansweredSince != 0 && clock() - unansweredSince > STALL_AFTER;
        }
        WsDial.closeQuietly(socket);
        outgoing.add(END);
        resume();
        if (route != null) {
            if (route.isDirect()) {
                host.directUsed(-1);
            }
            if (stalled) {
                host.memory().stalled(dc, route.id, now());
            }
        }
        if (report) {
            host.closed(id, error == null ? "closed" : error);
        }
    }

    private synchronized boolean isClosed() {
        return closed;
    }

    private void writeLoop() {
        try {
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            boolean upgraded = false;
            while (true) {
                byte[] data = outgoing.take();
                if (data == END || isClosed()) {
                    return;
                }
                int offset = 0;
                if (!upgraded) {
                    int before = head.size();
                    head.write(data, 0, data.length);
                    String text = new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
                    if (!text.startsWith("GET ") && text.length() >= 4) {
                        // The engine tries HTTPS on the same endpoint too, only the WebSocket is carried here.
                        fail("websocket only");
                        return;
                    }
                    int end = text.indexOf("\r\n\r\n");
                    if (end < 0) {
                        host.sent(id, data.length);
                        continue;
                    }
                    upgraded = true;
                    offset = end + 4 - before;
                    byte[] answer = answer(text.substring(0, end)).getBytes(StandardCharsets.US_ASCII);
                    host.received(id, answer, answer.length);
                    host.run(this::readLoop);
                }
                if (data.length > offset) {
                    synchronized (this) {
                        long time = clock();
                        if (firstSentAt == 0) {
                            firstSentAt = time;
                        }
                        if (unansweredSince == 0) {
                            unansweredSince = time;
                        }
                    }
                    socket.getOutputStream().write(data, offset, data.length - offset);
                    socket.getOutputStream().flush();
                }
                host.sent(id, data.length);
            }
        } catch (Exception e) {
            fail("closed");
        }
    }

    private static String answer(String request) throws Exception {
        String key = "";
        for (String line : request.split("\r\n")) {
            if (line.toLowerCase(Locale.US).startsWith("sec-websocket-key:")) {
                key = line.substring(line.indexOf(':') + 1).trim();
            }
        }
        return "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "
                + WsDial.acceptFor(key) + "\r\nSec-WebSocket-Protocol: binary\r\n\r\n";
    }

    private void readLoop() {
        try {
            InputStream input = socket.getInputStream();
            byte[] buffer = new byte[32 * 1024];
            while (true) {
                int count = input.read(buffer);
                if (count < 0) {
                    fail(null);
                    return;
                }
                int ping = 0;
                synchronized (this) {
                    if (closed) {
                        return;
                    }
                    if (lastReceivedAt == 0 && firstSentAt != 0) {
                        ping = (int) Math.max(1, clock() - firstSentAt);
                    }
                    lastReceivedAt = clock();
                    unansweredSince = 0;
                }
                if (ping > 0) {
                    host.memory().good(dc, winner.id, ping, now());
                }
                synchronized (readLock) {
                    canRead = true;
                }
                if (!host.received(id, buffer, count)) {
                    synchronized (readLock) {
                        canRead = false;
                    }
                    // resume() may have come between the two, so look again now and then.
                    while (!isClosed()) {
                        synchronized (readLock) {
                            if (canRead) {
                                break;
                            }
                            readLock.wait(250);
                            canRead = true;
                        }
                    }
                }
            }
        } catch (Exception e) {
            fail("closed");
        }
    }
}
