package com.limelight.wired;

import org.junit.Test;

import java.net.Inet6Address;
import java.net.InetAddress;

import static org.junit.Assert.*;

public class StreamRouteTest {
    @Test public void linkLocalScopeComesFromCurrentInterface() throws Exception {
        InetAddress link = InetAddress.getByName("fe80::abcd");
        String ip = link.getHostAddress();
        assertEquals(ip + "%4", StreamRoute.peer(link, 4));
        assertEquals(ip + "%31", StreamRoute.peer(link, 31));
        assertNull(StreamRoute.peer(link, 0));
        Inet6Address scoped = Inet6Address.getByAddress(null, link.getAddress(), 4);
        assertEquals(ip + "%4", StreamRoute.peer(scoped, 4));
        assertNull(StreamRoute.peer(scoped, 5));
    }

    @Test public void rejectOffLinkAndMalformedAdvertisements() throws Exception {
        assertNull(StreamRoute.peer(null, 4));
        for (String host : new String[]{"::", "::1", "fd00::1", "2001:db8::1", "ff02::fb", "192.168.1.2"}) {
            assertNull(StreamRoute.peer(InetAddress.getByName(host), 4));
        }
    }

    @Test public void fallbackNeverUsesPublicAddressesOrDns() {
        for (String host : new String[]{null, "", "localhost", "pc.local", "::1", "fe80::1%7",
                "192.168.1", "192.168.1.256", "192.168.1.001", "127.0.0.1", "8.8.8.8",
                "100.64.0.2", "239.1.2.3", "169.254.0.1", "172.32.0.1"}) {
            assertNull(host, StreamRoute.lan(host));
        }
        for (String host : new String[]{"172.16.0.1", "172.31.255.3", "10.1.0.2", "192.168.12.4"})
            assertNotNull(StreamRoute.lan(host));
    }

    @Test public void fallbackMustMatchLocalPrefixEvenAcrossPartialBytes() {
        InetAddress local = StreamRoute.lan("192.168.1.134");
        InetAddress pc = StreamRoute.lan("192.168.1.191");
        assertTrue(StreamRoute.sameLan(pc, local, 26));
        assertFalse(StreamRoute.sameLan(pc, local, 27));
        assertFalse(StreamRoute.sameLan(pc, local, 0));
        assertFalse(StreamRoute.sameLan(pc, pc, 24));
        assertFalse(StreamRoute.sameLan(null, local, 24));
        assertFalse(StreamRoute.sameLan(StreamRoute.lan("192.168.2.1"), local, 24));
    }

    @Test public void onlyExplicitUnmeteredWifiWhenUsbUnavailable() {
        for (int flags = 0; flags < 64; flags++) {
            assertEquals(flags == 5, StreamRoute.allowWifi((flags & 1) != 0, (flags & 2) != 0,
                    (flags & 4) != 0, (flags & 8) != 0, (flags & 16) != 0, (flags & 32) != 0));
        }
    }

    @Test public void noInventedSpeedForUnknownLink() {
        assertEquals("", StreamRoute.speed(0));
        assertEquals("", StreamRoute.speed(-1));
        assertEquals(" · ↓ 480 Mbps", StreamRoute.speed(480000));
        assertEquals(" · ↓ 5120 Mbps", StreamRoute.speed(5120000));
    }
}
