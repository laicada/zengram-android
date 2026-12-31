package org.telegram.zengram.bypass;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * What worked in which network. It only changes the order of the ways, none is ever excluded. Networks
 * are known by a hash. Times are in seconds.
 */
public final class WsMemory {

    private static final int GOOD_FOR = 7 * 86400;
    private static final int REST_STEP = 300;
    private static final int REST_MAX = 1800;
    private static final int STALLED_FOR = 600; // doubles with every next freeze
    private static final int STALLED_MAX = 86400;
    private static final int SAME_STALL = 30; // all connections of a way freeze together
    private static final int SLOW_PING = 600;
    private static final int PHOTO = 200 * 1000; // KB * ms
    private static final int USUAL_SPEED = 500;
    private static final int MAX_ENTRIES = 600;

    private static final class Entry {
        long goodAt, failedAt, stalledAt;
        int fails, ping;
        int total; // with connecting, what a person waits for
        int speed; // KB/s
        int stalls;
    }

    private final Map<String, Entry> entries = new HashMap<>();
    private String network = "";
    private boolean changed;

    /** True when it is another network. */
    public synchronized boolean setNetwork(String key) {
        final String was = network;
        network = key == null ? "" : key;
        return !network.equals(was);
    }

    public synchronized String network() {
        return network;
    }

    private String key(int dc, String route) {
        return network + '|' + dc + '|' + route;
    }

    private Entry entry(int dc, String route) {
        String key = key(dc, route);
        Entry entry = entries.get(key);
        if (entry == null) {
            entries.put(key, entry = new Entry());
        }
        changed = true;
        return entry;
    }

    public synchronized void good(int dc, String route, int ping, int total, long now) {
        Entry entry = entry(dc, route);
        entry.goodAt = now;
        entry.fails = 0;
        entry.ping = entry.ping == 0 ? ping : (entry.ping + ping) / 2;
        entry.total = entry.total == 0 ? total : (entry.total + total) / 2;
    }

    public synchronized void failed(int dc, String route, long now) {
        Entry entry = entry(dc, route);
        entry.failedAt = now;
        entry.fails++;
    }

    public synchronized void stalled(int dc, String route, long now) {
        Entry entry = entry(dc, route);
        long passed = now - entry.stalledAt;
        if (entry.stalls == 0 || passed > SAME_STALL) {
            entry.stalls = passed > STALLED_MAX ? 1 : Math.min(entry.stalls + 1, 10);
        }
        entry.stalledAt = now;
    }

    public synchronized void speed(int dc, String route, int speed) {
        Entry entry = entry(dc, route);
        entry.speed = entry.speed == 0 ? speed : (entry.speed + speed) / 2;
    }

    /** KB/s, 0 when it hasn't been measured. */
    public synchronized int speed(int dc, String route) {
        Entry entry = entries.get(key(dc, route));
        return entry == null ? 0 : entry.speed;
    }

    /** 0 works, 1 unknown, 2 slow, 3 freezes after connecting, 4 doesn't connect. */
    private int rank(Entry entry, long now) {
        if (entry == null) {
            return 1;
        }
        if (entry.fails > 0 && entry.failedAt >= entry.goodAt && now - entry.failedAt < Math.min(REST_MAX, REST_STEP * entry.fails)) {
            return 4;
        }
        if (entry.stalledAt > 0 && now - entry.stalledAt < Math.min(STALLED_MAX, (long) STALLED_FOR << Math.max(0, entry.stalls - 1))) {
            return 3;
        }
        if (entry.goodAt > 0 && now - entry.goodAt < GOOD_FOR) {
            return entry.ping > SLOW_PING ? 2 : 0;
        }
        return 1;
    }

    // Old records have no whole time.
    private static int total(Entry entry) {
        return Math.max(1, entry.total > 0 ? entry.total : entry.ping * 3);
    }

    /** From connecting to the first answer when the way is known to work here, otherwise 0. */
    public synchronized int total(int dc, String route, long now) {
        Entry entry = entries.get(key(dc, route));
        return rank(entry, now) == 0 ? total(entry) : 0;
    }

    /** Milliseconds a person waits: for an answer, or for a photo when it is for media. 0 when unknown. */
    public synchronized int cost(int dc, String route, boolean media, long now) {
        Entry entry = entries.get(key(dc, route));
        int rank = rank(entry, now);
        return rank == 0 || rank == 2 ? cost(entry, media) : 0;
    }

    private static int cost(Entry entry, boolean media) {
        // Connections for media are kept, so opening them counts less there.
        return !media ? total(entry) : entry.ping + total(entry) / 4 + PHOTO / (entry.speed > 0 ? entry.speed : USUAL_SPEED);
    }

    /** Not tried in this network for long, so nobody knows whether it is faster than the others. */
    public synchronized boolean isUnknown(int dc, String route, long now) {
        return rank(entries.get(key(dc, route)), now) == 1;
    }

    // One datacenter is enough to know: blocks are for all of them.
    private boolean isTcpBlocked(long now) {
        boolean result = false;
        for (Map.Entry<String, Entry> item : entries.entrySet()) {
            if (item.getKey().startsWith(network + '|') && item.getKey().endsWith('|' + WsRoute.TCP)) {
                Entry entry = item.getValue();
                if (entry.goodAt > entry.failedAt && now - entry.goodAt < 86400) {
                    return false;
                }
                result |= entry.fails > 0 && now - entry.failedAt < 86400;
            }
        }
        return result;
    }

    public synchronized List<WsRoute> order(int dc, boolean media, List<WsRoute> routes, boolean directCrowded, long now) {
        List<WsRoute> result = new ArrayList<>(routes);
        Map<WsRoute, Integer> scores = new HashMap<>();
        boolean blocked = isTcpBlocked(now);
        for (int i = 0; i < routes.size(); i++) {
            WsRoute route = routes.get(i);
            Entry entry = entries.get(key(dc, route.id));
            int rank = rank(entry, now);
            if (blocked && route.raw && rank == 1) {
                rank = 2;
            }
            if (directCrowded && route.isDirect()) {
                rank = Math.max(rank, 2);
            }
            // Close times are the same, the default order decides then.
            int inside = entry != null && (rank == 0 || rank == 2) ? Math.min(9999, cost(entry, media) / 50) : 0;
            scores.put(route, rank * 1_000_000 + inside * 100 + i);
        }
        Collections.sort(result, (a, b) -> Integer.compare(scores.get(a), scores.get(b)));
        return result;
    }

    /** Null when nothing changed since the last call. */
    public synchronized String takeChanges() {
        if (!changed) {
            return null;
        }
        changed = false;
        if (entries.size() > MAX_ENTRIES) {
            for (Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator(); it.hasNext(); ) {
                if (!it.next().getKey().startsWith(network + '|')) {
                    it.remove();
                }
            }
        }
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, Entry> item : entries.entrySet()) {
            Entry e = item.getValue();
            result.append(item.getKey()).append('\t').append(e.goodAt).append('\t').append(e.failedAt).append('\t')
                    .append(e.stalledAt).append('\t').append(e.fails).append('\t').append(e.ping).append('\t').append(e.total)
                    .append('\t').append(e.speed).append('\t').append(e.stalls).append('\n');
        }
        return result.toString();
    }

    public synchronized void load(String text) {
        if (text == null) {
            return;
        }
        for (String line : text.split("\n")) {
            String[] parts = line.split("\t");
            if (parts.length < 6) {
                continue;
            }
            try {
                Entry e = new Entry();
                e.goodAt = Long.parseLong(parts[1]);
                e.failedAt = Long.parseLong(parts[2]);
                e.stalledAt = Long.parseLong(parts[3]);
                e.fails = Integer.parseInt(parts[4]);
                e.ping = Integer.parseInt(parts[5]);
                e.total = parts.length > 6 ? Integer.parseInt(parts[6]) : 0;
                e.speed = parts.length > 7 ? Integer.parseInt(parts[7]) : 0;
                e.stalls = parts.length > 8 ? Integer.parseInt(parts[8]) : 0;
                entries.put(parts[0], e);
            } catch (NumberFormatException ignore) {
            }
        }
    }
}
