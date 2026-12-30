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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Going around blocks of Telegram. The MTProto engine itself notices that TCP gets no answer and asks for
 * a WebSocket stream; the streams are made here, over the first of {@link WsRoute}'s ways that opens.
 * The native half is jni/tgnet/ZengramBypass.cpp.
 */
@Keep
public final class ZBypass {

    private static final int DIRECT_CROWDED = 5;

    private static final ConcurrentHashMap<Long, WsStream> streams = new ConcurrentHashMap<>();
    private static final AtomicInteger directConnections = new AtomicInteger();
    private static final WsMemory memory = new WsMemory();
    private static final ExecutorService workers = Executors.newCachedThreadPool(task -> daemon(task, "zengram-bypass"));
    private static final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(task -> daemon(task, "zengram-bypass-timer"));

    private static boolean started;
    private static boolean savePlanned;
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
            native_setRouteMemory(Base64.decode(preferences.getString("engine", ""), Base64.DEFAULT));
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

    public static List<WsRoute> routes(int dc, boolean media) {
        return WsRoute.all(dc, media, ownDomains);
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
        memory.setNetwork(key);
        native_setNetwork(key.getBytes(StandardCharsets.US_ASCII));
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

    private static final WsStream.Host HOST = new WsStream.Host() {
        @Override
        public void opened(long id) {
            native_opened(id);
        }

        @Override
        public boolean received(long id, byte[] data, int length) {
            return native_received(id, data, length);
        }

        @Override
        public void sent(long id, int count) {
            native_sent(id, count);
        }

        @Override
        public void closed(long id, String error) {
            if (streams.remove(id) != null) {
                native_closed(id, error);
            }
            planSave();
        }

        @Override
        public void run(Runnable task) {
            workers.execute(task);
        }

        @Override
        public void later(Runnable task, long delay) {
            timer.schedule(task, delay, TimeUnit.MILLISECONDS);
        }

        @Override
        public List<WsRoute> routes(int dc, boolean media) {
            return memory.order(dc, ZBypass.routes(dc, media), directConnections.get() >= DIRECT_CROWDED, System.currentTimeMillis() / 1000);
        }

        @Override
        public WsMemory memory() {
            planSave();
            return memory;
        }

        @Override
        public void directUsed(int change) {
            directConnections.addAndGet(change);
        }
    };

    // Called from the engine's threads, they must not wait.

    @Keep
    public static void onOpen(long id, int dc, boolean media) {
        WsStream stream = new WsStream(HOST, id, dc, media);
        streams.put(id, stream);
        workers.execute(stream::start);
    }

    @Keep
    public static void onWrite(long id, byte[] data) {
        WsStream stream = streams.get(id);
        if (stream != null) {
            stream.write(data);
        }
    }

    @Keep
    public static void onClose(long id) {
        WsStream stream = streams.remove(id);
        if (stream != null) {
            workers.execute(stream::close);
        }
    }

    @Keep
    public static void onResume(long id) {
        WsStream stream = streams.get(id);
        if (stream != null) {
            stream.resume();
        }
    }

    @Keep
    public static void onRouteMemory(byte[] data) {
        preferences().edit().putString("engine", Base64.encodeToString(data, Base64.NO_WRAP)).apply();
    }

    @Keep
    private static native void native_setEnabled(boolean enabled);
    @Keep
    private static native void native_setNetwork(byte[] key);
    @Keep
    private static native void native_setRouteMemory(byte[] data);
    @Keep
    private static native void native_opened(long id);
    @Keep
    private static native boolean native_received(long id, byte[] data, int length);
    @Keep
    private static native void native_sent(long id, int count);
    @Keep
    private static native void native_closed(long id, String error);
}
