package com.limelight.nvstream.http;

import java.net.Inet6Address;
import java.net.UnknownHostException;
import org.junit.Test;

import static org.junit.Assert.*;

public class ScopedHostTest {
    @Test
    public void normalHostsKeepTheSystemResolver() throws Exception {
        assertNull(ScopedHost.parse("my-pc.local"));
        assertNull(ScopedHost.parse("192.168.1.1"));
        assertNull(ScopedHost.parse("2001:db8::1"));
    }

    @Test
    public void identicalLinkLocalHostsOnDifferentInterfacesStaySeparate() throws Exception {
        for (int id : new int[]{3, 7}) {
            ScopedHost host = ScopedHost.parse("fe80::1234%" + id);
            Inet6Address result = (Inet6Address) host.lookup(ScopedHost.HOST).get(0);
            assertEquals(id, result.getScopeId());
            assertEquals(0x34, result.getAddress()[15]);
        }
    }

    @Test(expected = UnknownHostException.class)
    public void neverRouteAnotherHostnameToTheLink() throws Exception {
        ScopedHost.parse("fe80::1%3").lookup("example.org");
    }

    @Test
    public void rejectMissingOrInvalidScopes() throws Exception {
        for (String input : new String[]{"fe80::1%", "fe80::1%0", "fe80::1%1%2",
                "fe80::1%123456789012345", "2001:db8::1%2", "fe80::1%/usb0"}) {
            try {
                ScopedHost.parse(input);
                fail(input);
            } catch (UnknownHostException expected) {
                // Never drop the scope and try a different interface.
            }
        }
    }
}
