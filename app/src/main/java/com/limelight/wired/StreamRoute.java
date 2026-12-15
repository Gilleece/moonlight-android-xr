package com.limelight.wired;

import android.net.Network;

import com.limelight.nvstream.http.ComputerDetails.AddressTuple;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

/** A transient peer, never written into the PC's saved LAN or WAN slots. */
public final class StreamRoute extends AddressTuple {
    public final Network network;
    public final boolean usb;
    public final String device;
    public final long handle;
    public final int httpsPort;
    private final int downstream;

    StreamRoute(Network network, String device, int downstream, String host, int port, boolean usb) {
        this(network, device, downstream, host, port, usb, 0);
    }

    StreamRoute(Network network, String device, int downstream, String host, int port, boolean usb, int httpsPort) {
        super(host, port);
        if (android.os.Build.VERSION.SDK_INT < 23) throw new IllegalStateException();
        this.network = network;
        this.httpsPort = httpsPort;
        this.handle = network.getNetworkHandle();
        if (handle == 0) throw new IllegalArgumentException();
        this.device = device;
        this.usb = usb;
        this.downstream = downstream;
    }

    @Override public boolean equals(Object other) {
        return super.equals(other) && network.equals(((StreamRoute)other).network);
    }

    @Override public int hashCode() {
        return 31 * super.hashCode() + network.hashCode();
    }

    public String label() {
        return (usb ? "USB" : "Wi-Fi") + " · " + device;
    }

    public String description() {
        return label() + (usb ? " · IPv6" : " · IPv4") + speed(downstream);
    }

    static String speed(int kbps) {
        return kbps >= 1000 ? " · ↓ " + kbps / 1000 + " Mbps" : "";
    }

    // Only use a link-local advertisement from the network we asked for.
    // Scope numbers are ephemeral, even with the same cable and interface name.
    static String peer(InetAddress address, int index) {
        if (!(address instanceof Inet6Address) || !address.isLinkLocalAddress() || index <= 0) return null;
        int scope = ((Inet6Address)address).getScopeId();
        if (scope != 0 && scope != index) return null;
        String ip = address.getHostAddress();
        int suffix = ip.indexOf('%');
        return (suffix < 0 ? ip : ip.substring(0, suffix)) + "%" + index;
    }

    static InetAddress lan(String host) {
        if (host == null || !host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return null;
        try {
            InetAddress ip = InetAddress.getByName(host);
            return ip instanceof Inet4Address && ip.getHostAddress().equals(host)
                    && ip.isSiteLocalAddress() ? ip : null;
        } catch (UnknownHostException e) {
            return null;
        }
    }

    static boolean sameLan(InetAddress ip, InetAddress local, int prefix) {
        if (!(local instanceof Inet4Address) || ip == null || local.equals(ip)
                || prefix < 1 || prefix > 31) return false;
        byte[] a = ip.getAddress(), b = local.getAddress();
        for (int i = 0; i < prefix; i++) {
            if (((a[i / 8] ^ b[i / 8]) & (128 >> (i % 8))) != 0) return false;
        }
        return true;
    }

    static boolean allowWifi(boolean optedIn, boolean usbReady, boolean wifi, boolean vpn,
                             boolean cellular, boolean metered) {
        return optedIn && !usbReady && wifi && !vpn && !cellular && !metered;
    }
}
