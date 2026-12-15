package com.limelight.nvstream.http;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.List;

import okhttp3.Dns;

/**
 * Link-local addresses from discovery can include a USB or LAN interface.
 * OkHttp URLs cannot carry the zone ID, and literal IPv6 hosts bypass DNS.
 * Give just this client a private name, resolved only to its scoped address.
 * USB link support proposed by dzt000 in #31.
 */
final class ScopedHost implements Dns {
    static final String HOST = "moonlight-link.invalid";
    private final Inet6Address address;

    private ScopedHost(Inet6Address address) {
        this.address = address;
    }

    static ScopedHost parse(String host) throws IOException {
        int percent = host.indexOf('%');
        if (percent < 0 || host.indexOf(':') < 0) return null;

        String literal = host.substring(0, percent);
        String zone = host.substring(percent + 1);
        if (!literal.contains(":") || !literal.matches("[a-fA-F0-9:]+")
                || !zone.matches("[a-zA-Z0-9_.-]+")) {
            throw new UnknownHostException(host);
        }
        InetAddress ip = InetAddress.getByName(literal);
        if (!(ip instanceof Inet6Address) || !ip.isLinkLocalAddress()) {
            throw new UnknownHostException(host);
        }

        int index;
        if (zone.matches("[0-9]+")) {
            try {
                index = Integer.parseInt(zone);
            } catch (NumberFormatException e) {
                throw new UnknownHostException(host);
            }
        } else {
            NetworkInterface network = NetworkInterface.getByName(zone);
            if (network == null) throw new UnknownHostException(host);
            index = network.getIndex();
        }
        if (index <= 0) throw new UnknownHostException(host);
        return new ScopedHost(Inet6Address.getByAddress(null, ip.getAddress(), index));
    }

    @Override
    public List<InetAddress> lookup(String host) throws UnknownHostException {
        if (!HOST.equals(host)) throw new UnknownHostException(host);
        return Collections.singletonList(address);
    }
}
