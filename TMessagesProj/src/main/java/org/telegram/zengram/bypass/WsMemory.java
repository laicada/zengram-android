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
    private static final int STALLED_FOR = 600;
    private static final int SLOW_PING = 600;
    private static final int MAX_ENTRIES = 600;

    private static final class Entry {
        long goodAt, failedAt, stalledAt;
        int fails, ping;
    }

    private final Map<String, Entry> entries = new HashMap<>();
    private String network = "";
    private boolean changed;

    public synchronized void setNetwork(String key) {
        network = key == null ? "" : key;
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

    public synchronized void good(int dc, String route, int ping, long now) {
        Entry entry = entry(dc, route);
        entry.goodAt = now;
        entry.fails = 0;
        entry.ping = entry.ping == 0 ? ping : (entry.ping + ping) / 2;
    }

    public synchronized void failed(int dc, String route, long now) {
        Entry entry = entry(dc, route);
        entry.failedAt = now;
        entry.fails++;
    }

    public synchronized void stalled(int dc, String route, long now) {
        entry(dc, route).stalledAt = now;
    }

    /** 0 works, 1 unknown, 2 slow, 3 freezes after connecting, 4 doesn't connect. */
    private int rank(Entry entry, long now) {
        if (entry == null) {
            return 1;
        }
        if (entry.fails > 0 && entry.failedAt >= entry.goodAt && now - entry.failedAt < Math.min(REST_MAX, REST_STEP * entry.fails)) {
            return 4;
        }
        if (entry.stalledAt > 0 && now - entry.stalledAt < STALLED_FOR) {
            return 3;
        }
        if (entry.goodAt > 0 && now - entry.goodAt < GOOD_FOR) {
            return entry.ping > SLOW_PING ? 2 : 0;
        }
        return 1;
    }

    /** The ping of the way when it is known to work here, otherwise 0. */
    public synchronized int ping(int dc, String route, long now) {
        Entry entry = entries.get(key(dc, route));
        return rank(entry, now) == 0 ? Math.max(1, entry.ping) : 0;
    }

    public synchronized List<WsRoute> order(int dc, List<WsRoute> routes, boolean directCrowded, long now) {
        List<WsRoute> result = new ArrayList<>(routes);
        Map<WsRoute, Integer> scores = new HashMap<>();
        for (int i = 0; i < routes.size(); i++) {
            WsRoute route = routes.get(i);
            Entry entry = entries.get(key(dc, route.id));
            int rank = rank(entry, now);
            if (directCrowded && route.isDirect()) {
                rank = Math.max(rank, 2);
            }
            // Close pings are the same, the default order decides then.
            int inside = rank == 0 || rank == 2 && entry != null ? entry.ping / 50 : 0;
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
                    .append(e.stalledAt).append('\t').append(e.fails).append('\t').append(e.ping).append('\n');
        }
        return result.toString();
    }

    public synchronized void load(String text) {
        if (text == null) {
            return;
        }
        for (String line : text.split("\n")) {
            String[] parts = line.split("\t");
            if (parts.length != 6) {
                continue;
            }
            try {
                Entry e = new Entry();
                e.goodAt = Long.parseLong(parts[1]);
                e.failedAt = Long.parseLong(parts[2]);
                e.stalledAt = Long.parseLong(parts[3]);
                e.fails = Integer.parseInt(parts[4]);
                e.ping = Integer.parseInt(parts[5]);
                entries.put(parts[0], e);
            } catch (NumberFormatException ignore) {
            }
        }
    }
}
