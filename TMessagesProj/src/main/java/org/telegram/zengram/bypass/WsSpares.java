package org.telegram.zengram.bypass;

import java.net.Socket;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Connections opened ahead, so that the next one of the engine doesn't wait for three or four round trips. */
final class WsSpares {

    // Datacenters and Cloudflare keep an idle connection for longer, mobile networks may not.
    private static final long LIVES = 45_000;
    private static final int MAX = 2; // for one datacenter

    static final class Spare {
        final int dc;
        final WsRoute route;
        final Socket socket;
        final long connecting;
        final long openedAt = WsPipe.clock();

        Spare(int dc, WsRoute route, Socket socket, long connecting) {
            this.dc = dc;
            this.route = route;
            this.socket = socket;
            this.connecting = connecting;
        }
    }

    private final List<Spare> spares = new ArrayList<>();

    synchronized void keep(int dc, WsRoute route, Socket socket, long connecting) {
        clean();
        if (count(dc) >= MAX) {
            WsDial.closeQuietly(socket);
        } else {
            spares.add(new Spare(dc, route, socket, connecting));
        }
    }

    synchronized int count(int dc) {
        clean();
        int result = 0;
        for (Spare spare : spares) {
            if (spare.dc == dc) {
                result++;
            }
        }
        return result;
    }

    synchronized int direct() {
        int result = 0;
        for (Spare spare : spares) {
            if (spare.route.isDirect()) {
                result++;
            }
        }
        return result;
    }

    /** One of the best way; of another one only while it isn't much slower. */
    synchronized Spare take(int dc, boolean media, List<WsRoute> ordered, WsMemory memory, long now) {
        clean();
        if (ordered.isEmpty()) {
            return null;
        }
        int best = memory.cost(dc, ordered.get(0).id, media, now);
        for (WsRoute route : ordered) {
            for (Iterator<Spare> it = spares.iterator(); it.hasNext(); ) {
                Spare spare = it.next();
                if (spare.dc != dc || !spare.route.isSame(route)) {
                    continue;
                }
                if (route != ordered.get(0)) {
                    int cost = memory.cost(dc, route.id, media, now);
                    if (best > 0 && cost > best * 3 / 2) {
                        continue;
                    }
                }
                it.remove();
                return spare;
            }
        }
        return null;
    }

    synchronized void drop(String route) {
        for (Iterator<Spare> it = spares.iterator(); it.hasNext(); ) {
            Spare spare = it.next();
            if (route == null || spare.route.id.equals(route)) {
                WsDial.closeQuietly(spare.socket);
                it.remove();
            }
        }
    }

    synchronized void clean() {
        long time = WsPipe.clock();
        for (Iterator<Spare> it = spares.iterator(); it.hasNext(); ) {
            Spare spare = it.next();
            if (time - spare.openedAt > LIVES || spare.socket.isClosed()) {
                WsDial.closeQuietly(spare.socket);
                it.remove();
            }
        }
    }
}
