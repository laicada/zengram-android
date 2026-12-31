package org.telegram.zengram.bypass;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.util.Base64;

import androidx.annotation.Keep;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Going around blocks of Telegram. The MTProto engine connects to a port on the phone itself instead of a
 * datacenter, and from here each connection goes on by the fastest of {@link WsRoute}'s ways, the usual one
 * included (see {@link WsPipe}). The engine could look for a WebSocket by itself, but it waits for the silent
 * TCP before every connection. The native half is jni/tgnet/ZengramBypass.cpp.
 */
@Keep
public final class ZBypass {

    private static final int DIRECT_CROWDED = 5;
    private static final long LEARN_AFTER = 5000; // not while the app is starting
    private static final long LEARN_EVERY = 60 * 60 * 1000L;
    private static final long LEAVE_EVERY = 2 * 60 * 1000L;
    private static final int MAX_WARM = 3;

    // Datacenters are numbered as in the engine: with a minus for media.
    private static final ConcurrentHashMap<Integer, ServerSocket> ports = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, WsRoute> usual = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, Long> learnedAt = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, Long> leftAt = new ConcurrentHashMap<>();
    private static final Set<WsPipe> pipes = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final List<Integer> recentMedia = new CopyOnWriteArrayList<>();
    private static final WsSpares spares = new WsSpares();
    private static final WsMemory memory = new WsMemory();
    private static final ExecutorService workers = Executors.newCachedThreadPool(task -> daemon(task, "zengram-bypass"));
    private static final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(task -> daemon(task, "zengram-bypass-timer"));

    private static boolean started;
    private static boolean savePlanned;
    private static volatile boolean online = true;
    private static volatile List<String> ownDomains = Collections.emptyList();

    private ZBypass() {}

    private static Thread daemon(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("zengram_bypass", Context.MODE_PRIVATE);
    }

    /** Before the first ConnectionsManager starts the engine. */
    public static synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        try {
            SharedPreferences preferences = preferences();
            ownDomains = WsRoute.parseDomains(preferences.getString("domains", ""));
            memory.load(preferences.getString("ways", null));
            for (String part : preferences.getString("media", "").split(",")) {
                if (!part.isEmpty()) {
                    recentMedia.add(Integer.parseInt(part));
                }
            }
            native_setEnabled(preferences.getBoolean("enabled", true));
            updateNetwork();
            watchNetwork();
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    public static boolean isEnabled() {
        return preferences().getBoolean("enabled", true);
    }

    public static void setEnabled(boolean enabled) {
        preferences().edit().putBoolean("enabled", enabled).apply();
        native_setEnabled(enabled);
    }

    public static String getDomains() {
        return TextUtils.join(", ", ownDomains);
    }

    public static void setDomains(String value) {
        ownDomains = WsRoute.parseDomains(value);
        preferences().edit().putString("domains", getDomains()).apply();
    }

    /** The usual connection and every way around. */
    public static List<WsRoute> routes(int dc, boolean media) {
        List<WsRoute> result = WsRoute.all(dc, media, ownDomains);
        if (!result.isEmpty()) {
            WsRoute tcp = usual.get(media ? -dc : dc);
            result.add(0, tcp != null ? tcp : WsRoute.tcp(WsRoute.datacenterAddress(dc), 443));
        }
        return result;
    }

    /**
     * The port the engine should connect to instead of the address; 0 when there is none. Called by the engine's
     * host for every session, so a port is opened once and stays.
     */
    @Keep
    public static int localPort(int dc, boolean media, String address, int port) {
        int key = media ? -dc : dc;
        try {
            usual.put(key, WsRoute.tcp(address, port));
            synchronized (ports) {
                ServerSocket server = ports.get(key);
                if (server == null || server.isClosed()) {
                    server = new ServerSocket();
                    server.setReceiveBufferSize(256 * 1024); // else the progress of sending would run far ahead
                    server.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), 0), 50);
                    ports.put(key, server);
                    final ServerSocket listening = server;
                    workers.execute(() -> listen(listening, dc, media));
                }
                return server.getLocalPort();
            }
        } catch (Exception e) {
            FileLog.e(e);
            return 0;
        }
    }

    private static void listen(ServerSocket server, int dc, boolean media) {
        while (!server.isClosed()) {
            try {
                WsPipe pipe = new WsPipe(HOST, server.accept(), dc, media);
                pipes.add(pipe);
                workers.execute(pipe::start);
            } catch (Exception e) {
                FileLog.e(e);
                try {
                    Thread.sleep(200); // out of descriptors
                } catch (InterruptedException ignore) {
                }
            }
        }
    }

    private static void watchNetwork() {
        ConnectivityManager manager = (ConnectivityManager) ApplicationLoader.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        manager.registerNetworkCallback(new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                timer.schedule(ZBypass::updateNetwork, 300, TimeUnit.MILLISECONDS);
            }

            @Override
            public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
                timer.schedule(ZBypass::updateNetwork, 300, TimeUnit.MILLISECONDS);
            }

            @Override
            public void onLost(Network network) {
                timer.schedule(ZBypass::updateNetwork, 300, TimeUnit.MILLISECONDS);
            }
        });
    }

    // Tells networks (home, mobile, with a VPN) apart by their subnets and the operator. Only a hash is kept.
    private static void updateNetwork() {
        String key = "";
        try {
            Context context = ApplicationLoader.applicationContext;
            ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network network = manager.getActiveNetwork();
            online = network != null;
            NetworkCapabilities capabilities = network == null ? null : manager.getNetworkCapabilities(network);
            LinkProperties link = network == null ? null : manager.getLinkProperties(network);
            if (capabilities != null && link != null) {
                StringBuilder text = new StringBuilder("zengram ");
                if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    text.append("vpn ");
                }
                if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    // The address is another one after every reconnect there.
                    TelephonyManager telephony = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
                    text.append("mobile ").append(telephony.getNetworkOperator());
                } else {
                    List<String> subnets = new ArrayList<>();
                    for (LinkAddress address : link.getLinkAddresses()) {
                        if (address.getAddress() instanceof Inet4Address) {
                            byte[] bytes = address.getAddress().getAddress();
                            int value = (bytes[0] & 0xff) << 24 | (bytes[1] & 0xff) << 16 | (bytes[2] & 0xff) << 8 | bytes[3] & 0xff;
                            int length = address.getPrefixLength();
                            subnets.add((length == 0 ? 0 : value & -1 << 32 - length) + "/" + length);
                        }
                    }
                    Collections.sort(subnets);
                    text.append(subnets).append(link.getDnsServers());
                }
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
                key = Base64.encodeToString(hash, 0, 12, Base64.NO_WRAP | Base64.NO_PADDING);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        String was = memory.network();
        if (memory.setNetwork(key)) {
            learnedAt.clear();
            leftAt.clear();
            spares.drop(null);
            WsDial.forgetNames();
            if (!was.isEmpty() && !key.isEmpty()) {
                // They would stay silent for long; the engine connects again at once.
                for (WsPipe pipe : pipes) {
                    pipe.close();
                }
            }
        }
    }

    /**
     * The first way that works is not always the fastest, and the others would never be tried after it. So
     * once in a network the unknown ones are measured, one after another.
     */
    private static void learn(int dc, boolean media) {
        final int key = media ? -dc : dc;
        final long now = System.currentTimeMillis();
        final Long before = learnedAt.get(key);
        if (before != null && now - before < LEARN_EVERY || WsRoute.datacenterAddress(dc) == null) {
            return;
        }
        learnedAt.put(key, now);
        timer.schedule(() -> workers.execute(() -> {
            for (WsRoute route : routes(dc, media)) {
                if (learnedAt.get(key) == null) {
                    return; // another network
                }
                if (!route.id.equals("relay") && memory.isUnknown(dc, route.id, System.currentTimeMillis() / 1000)) {
                    try {
                        probe(route, dc, media);
                    } catch (Exception ignore) {
                    }
                }
            }
            reconsider(dc, media);
        }), LEARN_AFTER, TimeUnit.MILLISECONDS);
    }

    /** Connections that go by a way much slower than the best one move to it when nothing is being loaded. */
    private static void reconsider(int dc, boolean media) {
        final int key = media ? -dc : dc;
        final long now = System.currentTimeMillis();
        final Long before = leftAt.get(key);
        final List<WsRoute> ordered = memory.order(dc, media, routes(dc, media), isDirectCrowded(), now / 1000);
        if (before != null && now - before < LEAVE_EVERY || ordered.isEmpty()) {
            return;
        }
        final WsRoute best = ordered.get(0);
        final int bestCost = memory.cost(dc, best.id, media, now / 1000);
        final List<WsPipe> slow = new ArrayList<>();
        for (WsPipe pipe : pipes) {
            final String route = pipe.dc == dc && pipe.media == media ? pipe.route() : null;
            if (route != null && !route.equals(best.id) && bestCost > 0
                    && memory.cost(dc, route, media, now / 1000) > bestCost * 13 / 10 + 50) {
                slow.add(pipe);
            }
        }
        if (slow.isEmpty()) {
            return;
        }
        leftAt.put(key, now);
        workers.execute(() -> {
            openSpare(best, dc, media);
            for (WsPipe pipe : slow) {
                pipe.leave();
            }
        });
    }

    private static void openSpare(WsRoute route, int dc, boolean media) {
        final long started = WsPipe.clock();
        try {
            spares.keep(dc, route, HOST.connect(route, dc, media), WsPipe.clock() - started);
        } catch (WsDial.Failure ignore) {
        }
    }

    /** The app is opened: photos will be needed soon, connections for them are made ahead. */
    public static void warm() {
        if (!started || !isEnabled() || !online) {
            return;
        }
        workers.execute(() -> {
            for (int dc : recentMedia) {
                boolean used = spares.count(dc) > 0;
                for (WsPipe pipe : pipes) {
                    used |= pipe.dc == dc && pipe.media;
                }
                final List<WsRoute> ordered = HOST.routes(dc, true);
                if (!used && !ordered.isEmpty() && memory.total(dc, ordered.get(0).id, System.currentTimeMillis() / 1000) > 0) {
                    workers.execute(() -> openSpare(ordered.get(0), dc, true));
                }
            }
        });
    }

    private static boolean isDirectCrowded() {
        int count = spares.direct();
        for (WsPipe pipe : pipes) {
            final String route = pipe.route();
            if (route != null && route.startsWith("direct")) {
                count++;
            }
        }
        return count >= DIRECT_CROWDED;
    }

    /** Milliseconds to the answer of the datacenter. The result is remembered. */
    public static int probe(WsRoute route, int dc, boolean media) throws WsDial.Failure {
        final String network = memory.network();
        int[] times = null;
        try {
            times = WsProbe.route(route, dc, media);
            return times[1];
        } finally {
            if (network.equals(memory.network()) && (times != null || online)) {
                final long now = System.currentTimeMillis() / 1000;
                if (times != null) {
                    memory.good(dc, route.id, Math.max(1, times[1] - times[0]), times[1], now);
                } else {
                    memory.failed(dc, route.id, now);
                }
                planSave();
            }
        }
    }

    /** KB/s of the way as measured by what was loaded through it, 0 when nothing was yet. */
    public static int speed(WsRoute route, int dc) {
        return memory.speed(dc, route.id);
    }

    /** The way that will be tried first. */
    public static String firstRoute(int dc) {
        final List<WsRoute> ordered = HOST.routes(dc, false);
        return ordered.isEmpty() ? "" : ordered.get(0).id;
    }

    private static synchronized void planSave() {
        if (!savePlanned) {
            savePlanned = true;
            timer.schedule(() -> {
                synchronized (ZBypass.class) {
                    savePlanned = false;
                }
                String text = memory.takeChanges();
                if (text != null) {
                    preferences().edit().putString("ways", text).apply();
                }
            }, 3, TimeUnit.SECONDS);
        }
    }

    private static final WsPipe.Host HOST = new WsPipe.Host() {
        @Override
        public void run(Runnable task) {
            workers.execute(task);
        }

        @Override
        public void later(Runnable task, long delay) {
            timer.schedule(() -> workers.execute(task), delay, TimeUnit.MILLISECONDS);
        }

        @Override
        public List<WsRoute> routes(int dc, boolean media) {
            final long now = System.currentTimeMillis() / 1000;
            final List<WsRoute> result = memory.order(dc, media, ZBypass.routes(dc, media), isDirectCrowded(), now);
            if (result.isEmpty()) {
                return result;
            }
            final String first = result.get(0).id;
            final int best = memory.total(dc, first, now);
            boolean busy = false;
            final List<WsRoute> late = new ArrayList<>();
            for (WsPipe pipe : pipes) {
                final String route = pipe.dc == dc ? pipe.route() : null;
                if (route == null) {
                    continue;
                }
                busy |= pipe.media && route.equals(first);
                if (pipe.isLate()) {
                    // The engine opens one more connection when the first is late, it should go another way.
                    for (WsRoute item : result) {
                        if (item.id.equals(route) && !late.contains(item)) {
                            late.add(item);
                        }
                    }
                }
            }
            if (media && busy && best > 0) {
                // The second of the connections for files goes by a way whose speed isn't known yet.
                for (WsRoute route : result) {
                    final int total = memory.total(dc, route.id, now);
                    if (total > 0 && total <= best * 2 && memory.speed(dc, route.id) == 0) {
                        result.remove(route);
                        result.add(0, route);
                        break;
                    }
                }
            }
            result.removeAll(late);
            result.addAll(late);
            return result;
        }

        @Override
        public WsMemory memory() {
            planSave();
            return memory;
        }

        @Override
        public WsSpares spares() {
            return spares;
        }

        @Override
        public Socket connect(WsRoute route, int dc, boolean media) throws WsDial.Failure {
            if (route.raw && memory.total(dc, route.id, System.currentTimeMillis() / 1000) == 0) {
                // Where Telegram is blocked it often connects and then stays silent, so ask for an answer first.
                probe(route, dc, media);
            }
            final String network = memory.network();
            try {
                return new WsDial().connect(route);
            } catch (WsDial.Failure e) {
                if (online && network.equals(memory.network())) {
                    memory().failed(dc, route.id, System.currentTimeMillis() / 1000);
                }
                throw e;
            }
        }

        @Override
        public boolean isOnline() {
            return online;
        }

        @Override
        public void worked(int dc, boolean media) {
            learn(dc, media);
            if (media && (recentMedia.isEmpty() || recentMedia.get(0) != dc)) {
                synchronized (recentMedia) {
                    recentMedia.remove((Integer) dc);
                    recentMedia.add(0, dc);
                    while (recentMedia.size() > MAX_WARM) {
                        recentMedia.remove(MAX_WARM);
                    }
                    preferences().edit().putString("media", TextUtils.join(",", recentMedia)).apply();
                }
            }
        }

        @Override
        public void measured(int dc, boolean media) {
            reconsider(dc, media);
        }

        @Override
        public void finished(WsPipe pipe) {
            pipes.remove(pipe);
            planSave();
        }
    };

    @Keep
    private static native void native_setEnabled(boolean enabled);
}
