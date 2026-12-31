package org.telegram.zengram.bypass;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * One way to a datacenter through a WebSocket. The ways and their names are the same as in Zengram for
 * desktop, see docs/bypass.md there. No Android classes here, so that it runs in a plain JVM too.
 */
public final class WsRoute {

    /** Proxied through Cloudflare: kws1..kws5, kws203 of a domain, or a Cloudflare Worker. */
    private static final String[] BUILT_IN_DOMAINS = {"zentrix.lol", "old-resonance-4f6a.laicadax.workers.dev"};
    private static final String DIRECT_ADDRESS = "149.154.167.220";
    private static final int MAX_DOMAINS = 4;

    public final String id;
    public final String address;
    public final int port;
    public final String host;
    public final String path;
    public final boolean tls;
    /** The usual connection, without a WebSocket. */
    public final boolean raw;

    private WsRoute(String id, String address, int port, String host, String path, boolean tls) {
        this.id = id;
        this.address = address;
        this.port = port;
        this.host = host;
        this.path = path;
        this.tls = tls;
        this.raw = path == null;
    }

    public static final String TCP = "tcp";

    public static WsRoute tcp(String address, int port) {
        return new WsRoute(TCP, address, port, null, null, false);
    }

    public boolean isDirect() {
        return id.startsWith("direct");
    }

    /** Leads to the same place: most ways are common for messages and media. */
    boolean isSame(WsRoute other) {
        return port == other.port && address.equals(other.address) && Objects.equals(host, other.host) && Objects.equals(path, other.path);
    }

    public boolean isWorker() {
        return id.startsWith("worker:");
    }

    public static String datacenterAddress(int dc) {
        switch (dc) {
            case 1: return "149.154.175.50";
            case 2: return "149.154.167.51";
            case 3: return "149.154.175.100";
            case 4: return "149.154.167.91";
            case 5: return "149.154.171.5";
            case 203: return "91.105.192.100";
        }
        return null;
    }

    private static String relayAddress(int dc) {
        switch (dc) {
            case 1:
            case 3: return "149.154.174.100";
            case 5: return "149.154.170.100";
        }
        return "149.154.167.99";
    }

    /** A person's own domains, separated by spaces or commas. */
    public static List<String> parseDomains(String value) {
        List<String> result = new ArrayList<>();
        if (value == null) {
            return result;
        }
        for (String part : value.split("[\\s,;]+")) {
            String host = part.toLowerCase(Locale.US);
            int scheme = host.indexOf("://");
            if (scheme >= 0) {
                host = host.substring(scheme + 3);
            }
            host = host.replaceAll("[/:?#].*$", "").replaceAll("\\.+$", "");
            if (host.startsWith("kws") && host.indexOf('.') > 0) {
                host = host.substring(host.indexOf('.') + 1);
            }
            if (host.matches("[a-z0-9.-]+") && host.contains(".") && !result.contains(host) && result.size() < MAX_DOMAINS) {
                result.add(host);
            }
        }
        return result;
    }

    /** Every way to the datacenter in the default order; empty when it has none. */
    public static List<WsRoute> all(int dc, boolean media, List<String> ownDomains) {
        List<WsRoute> result = new ArrayList<>();
        String datacenter = datacenterAddress(dc);
        if (datacenter == null) {
            return result;
        }
        int webDc = dc == 203 ? 2 : dc;
        String webHost = "kws" + webDc + ".web.telegram.org";
        String webMediaHost = "kws" + webDc + "-1.web.telegram.org";
        boolean direct = webDc == 2 || webDc == 4;
        if (direct) {
            result.add(new WsRoute(media ? "direct-media" : "direct", DIRECT_ADDRESS, 443, media ? webMediaHost : webHost, "/apiws", true));
        }
        List<String> domains = new ArrayList<>(ownDomains);
        for (String domain : BUILT_IN_DOMAINS) {
            if (!domains.contains(domain)) {
                domains.add(domain);
            }
        }
        for (String domain : domains) {
            if (domain.endsWith(".workers.dev")) {
                String path = "/apiws?dc=" + dc + "&media=" + (media ? 1 : 0) + "&dst=" + datacenter;
                result.add(new WsRoute("worker:" + domain, domain, 443, domain, path, true));
            } else {
                String host = "kws" + dc + "." + domain;
                result.add(new WsRoute("cf:" + domain, host, 443, host, "/apiws", true));
            }
        }
        if (direct && media) {
            result.add(new WsRoute("direct", DIRECT_ADDRESS, 443, webHost, "/apiws", true));
        }
        // Some networks cut TLS by the name of the server. MTProto is encrypted by itself.
        for (String domain : domains) {
            if (!domain.endsWith(".workers.dev")) {
                String host = "kws" + dc + "." + domain;
                result.add(new WsRoute("plain:" + domain, host, 80, host, "/apiws", false));
            }
        }
        result.add(new WsRoute("relay", relayAddress(webDc), 443, webHost, "/apiws", true));
        return result;
    }
}
