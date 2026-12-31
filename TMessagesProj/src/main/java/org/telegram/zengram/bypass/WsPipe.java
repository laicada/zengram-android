package org.telegram.zengram.bypass;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.List;

/**
 * One connection of the engine: it comes to a local port and goes on by the fastest way to the datacenter.
 * The ways race, the first one that opens carries the connection; the others that open later are kept for
 * the next one. A way that freezes is left here and the engine connects again, by another one.
 */
final class WsPipe {

    interface Host {
        void run(Runnable task);
        void later(Runnable task, long delay);
        /** The fastest first. */
        List<WsRoute> routes(int dc, boolean media);
        WsMemory memory();
        WsSpares spares();
        /** Opens a way, remembering a failure. */
        Socket connect(WsRoute route, int dc, boolean media) throws WsDial.Failure;
        /** False without any network: a silence says nothing about the way then. */
        boolean isOnline();
        /** The first answer has come. */
        void worked(int dc, boolean media);
        /** The speed of a way has been measured. */
        void measured(int dc, boolean media);
        void finished(WsPipe pipe);
    }

    private static final long NEXT_ROUTE_DELAY = 300;
    private static final int MAX_ROUTES = 7;
    private static final long NEVER_ANSWERED = 4000;
    private static final long FROZEN = 3000;
    private static final long STALLED = 8000;
    private static final long QUIET = 700;
    private static final long CHECK_EVERY = 500;
    private static final long BURST_GAP = 400;
    private static final int BURST_ENOUGH = 96 * 1024;
    private static final int BURST_PART = 512 * 1024;
    private static final int BUFFER = 64 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    final int dc;
    final boolean media;
    private final Host host;
    private final Socket client;
    private final Object writeLock = new Object();

    private List<WsRoute> routes;
    private int nextRoute, running;
    private WsRoute winner;
    private Socket socket;
    private boolean closed, checking, leaving, insideFrame;
    private long connecting, firstSentAt, lastSentAt, lastReceivedAt, unansweredSince;
    private long burstAt, burstBytes;

    WsPipe(Host host, Socket client, int dc, boolean media) {
        this.host = host;
        this.client = client;
        this.dc = dc;
        this.media = media;
    }

    static long clock() {
        return System.nanoTime() / 1_000_000;
    }

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }

    synchronized String route() {
        return winner == null || closed ? null : winner.id;
    }

    /** Something was sent and the answer is late. */
    synchronized boolean isLate() {
        return !closed && winner != null && lastReceivedAt == 0 && firstSentAt != 0 && clock() - firstSentAt > 1000;
    }

    void start() {
        List<WsRoute> all = host.routes(dc, media);
        WsSpares.Spare spare = host.spares().take(dc, media, all, host.memory(), now());
        if (spare != null) {
            opened(spare.route, spare.socket, spare.connecting);
            return;
        }
        synchronized (this) {
            routes = all.size() > MAX_ROUTES ? all.subList(0, MAX_ROUTES) : all;
        }
        if (all.isEmpty()) {
            close();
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
        // A way known to work gets a head start.
        int usual = host.memory().total(dc, route.id, now());
        long delay = index == 0 && usual > 0 ? Math.max(400, Math.min(1500, usual * 3L / 2)) : NEXT_ROUTE_DELAY;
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
        // It goes on even when another way has won: it may serve the next connection.
        long started = clock();
        Socket connected = null;
        try {
            connected = host.connect(route, dc, media);
        } catch (WsDial.Failure ignore) {
        }
        long time = clock() - started;
        boolean last;
        synchronized (this) {
            running--;
            last = connected == null && running == 0 && nextRoute >= routes.size() && winner == null;
        }
        if (connected != null) {
            opened(route, connected, time);
        } else if (last) {
            close();
        } else {
            tryNext();
        }
    }

    private void opened(WsRoute route, Socket connected, long time) {
        synchronized (this) {
            if (winner == null && !closed) {
                winner = route;
                socket = connected;
                connecting = time;
                connected = null;
            }
        }
        if (connected != null) {
            host.spares().keep(dc, route, connected, time);
            return;
        }
        try {
            client.setTcpNoDelay(true);
        } catch (IOException ignore) {
        }
        host.run(this::sendLoop);
        host.run(this::receiveLoop);
    }

    /** Goes to a better way as soon as nothing is being loaded. */
    void leave() {
        synchronized (this) {
            leaving = true;
        }
        check();
    }

    void close() {
        String frozen = null;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            if (winner != null && host.isOnline()) {
                long time = clock();
                if (lastReceivedAt == 0 && firstSentAt != 0 && time - firstSentAt >= NEVER_ANSWERED - 500) {
                    frozen = "silent";
                } else if (insideFrame && time - lastReceivedAt >= FROZEN - 500
                        || lastReceivedAt != 0 && unansweredSince != 0 && time - unansweredSince >= STALLED) {
                    frozen = "stalled";
                }
            }
        }
        WsDial.closeQuietly(client);
        WsDial.closeQuietly(socket);
        if (frozen != null) {
            if (frozen.equals("silent")) {
                host.memory().failed(dc, winner.id, now());
            } else {
                host.memory().stalled(dc, winner.id, now());
            }
            host.spares().drop(winner.id);
        }
        host.finished(this);
    }

    // Runs only while there is something to wait for.
    private void check() {
        boolean close = false;
        synchronized (this) {
            if (closed || checking) {
                return;
            }
            long time = clock();
            if (lastReceivedAt == 0) {
                close = firstSentAt != 0 && time - firstSentAt >= NEVER_ANSWERED;
            } else if (insideFrame) {
                close = time - lastReceivedAt >= FROZEN;
            } else if (leaving) {
                close = time - Math.max(lastReceivedAt, lastSentAt) >= QUIET;
            } else {
                return;
            }
            checking = !close;
        }
        if (close) {
            close();
        } else {
            host.later(() -> {
                synchronized (this) {
                    checking = false;
                }
                check();
            }, CHECK_EVERY);
        }
    }

    private void sendLoop() {
        try {
            InputStream input = client.getInputStream();
            OutputStream output = socket.getOutputStream();
            boolean raw = winner.raw;
            int room = raw ? 0 : 8;
            byte[] buffer = new byte[BUFFER];
            byte[] mask = new byte[4];
            while (true) {
                int count = input.read(buffer, room, 32 * 1024);
                if (count < 0) {
                    break;
                }
                boolean first;
                synchronized (this) {
                    long time = clock();
                    first = firstSentAt == 0;
                    if (first) {
                        firstSentAt = time;
                    }
                    lastSentAt = time;
                    if (unansweredSince == 0) {
                        unansweredSince = time;
                    }
                }
                if (first) {
                    check();
                }
                int start = 0;
                if (!raw) {
                    // The header ends right where the data starts.
                    start = count < 126 ? 2 : 0;
                    buffer[start] = (byte) 0x82;
                    if (count < 126) {
                        buffer[start + 1] = (byte) (0x80 | count);
                    } else {
                        buffer[1] = (byte) (0x80 | 126);
                        buffer[2] = (byte) (count >> 8);
                        buffer[3] = (byte) count;
                    }
                    RANDOM.nextBytes(mask);
                    System.arraycopy(mask, 0, buffer, 4, 4);
                    for (int i = 0; i < count; i++) {
                        buffer[8 + i] ^= mask[i & 3];
                    }
                }
                synchronized (writeLock) {
                    output.write(buffer, start, room + count - start);
                    output.flush();
                }
            }
        } catch (Exception ignore) {
        }
        close();
    }

    private void receiveLoop() {
        try {
            OutputStream output = client.getOutputStream();
            byte[] buffer = new byte[BUFFER];
            if (winner.raw) {
                InputStream input = socket.getInputStream();
                int count;
                while ((count = input.read(buffer)) >= 0) {
                    received(count, false);
                    output.write(buffer, 0, count);
                }
            } else {
                receiveFrames(new BufferedInputStream(socket.getInputStream(), BUFFER), output, buffer);
            }
        } catch (Exception ignore) {
        }
        close();
    }

    // Data is given away as it arrives: a big frame takes long and the engine must see that it is coming.
    private void receiveFrames(InputStream input, OutputStream output, byte[] buffer) throws IOException {
        while (true) {
            int opcode = input.read();
            if (opcode < 0) {
                return;
            }
            opcode &= 15;
            int second = readByte(input);
            long length = second & 127;
            int bytes = length == 126 ? 2 : length == 127 ? 8 : 0;
            if (bytes > 0) {
                length = 0;
                for (int i = 0; i < bytes; i++) {
                    length = length << 8 | readByte(input);
                }
            }
            if ((second & 128) != 0 || length < 0) {
                return; // Servers never mask.
            }
            if (opcode >= 8) {
                if (length > 125) {
                    return;
                }
                byte[] data = new byte[(int) length];
                for (int i = 0; i < data.length; i++) {
                    data[i] = (byte) readByte(input);
                }
                if (opcode == 8) {
                    return;
                } else if (opcode == 9) {
                    pong(data);
                }
                continue;
            }
            while (length > 0) {
                int count = input.read(buffer, 0, (int) Math.min(buffer.length, length));
                if (count < 0) {
                    return;
                }
                length -= count;
                received(count, length > 0);
                output.write(buffer, 0, count);
            }
        }
    }

    private static int readByte(InputStream input) throws IOException {
        int value = input.read();
        if (value < 0) {
            throw new EOFException();
        }
        return value;
    }

    private void pong(byte[] data) throws IOException {
        byte[] frame = new byte[6 + data.length]; // with a zero mask
        frame[0] = (byte) 0x8a;
        frame[1] = (byte) (0x80 | data.length);
        System.arraycopy(data, 0, frame, 6, data.length);
        synchronized (writeLock) {
            socket.getOutputStream().write(frame);
            socket.getOutputStream().flush();
        }
    }

    private void received(int count, boolean more) {
        int ping = 0, speed = 0;
        boolean check;
        synchronized (this) {
            long time = clock();
            if (lastReceivedAt == 0) {
                ping = (int) Math.max(1, time - firstSentAt);
            }
            // What came in one go shows the speed; the first piece has waited for the request, so it isn't counted.
            boolean sameBurst = burstAt != 0 && time - lastReceivedAt < BURST_GAP;
            if (sameBurst) {
                burstBytes += count;
            }
            if (burstBytes >= BURST_ENOUGH && (!sameBurst || burstBytes >= BURST_PART)) {
                long until = sameBurst ? time : lastReceivedAt;
                speed = (int) Math.min(1_000_000, burstBytes / Math.max(1, until - burstAt)); // KB/s
                sameBurst = false;
            }
            if (!sameBurst) {
                burstAt = time;
                burstBytes = 0;
            }
            lastReceivedAt = time;
            unansweredSince = 0;
            check = more && !insideFrame;
            insideFrame = more;
        }
        if (ping > 0) {
            host.memory().good(dc, winner.id, ping, (int) connecting + ping, now());
            host.worked(dc, media);
        }
        if (speed > 0) {
            host.memory().speed(dc, winner.id, speed);
            host.measured(dc, media);
        }
        if (check) {
            check();
        }
    }
}
