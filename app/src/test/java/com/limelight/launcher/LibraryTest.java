package com.limelight.launcher;

import com.limelight.launcher.Library.Tab;
import com.limelight.nvstream.StreamRecovery;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.PairingManager.PairState;
import com.limelight.utils.DesktopLaunch;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public class LibraryTest {
    private final NvApp a = new NvApp("Apple", 1, true), b = new NvApp("Bee", 2, false),
            c = new NvApp("Cat", 3, false);
    private final List<NvApp> apps = Arrays.asList(c, b, a, b, new NvApp("Unknown"),
            new NvApp("", 4, false), new NvApp("Zero", 0, false));
    private final Set<String> hidden = Collections.singleton("2");
    private final Set<String> stars = Collections.singleton("3");

    @Test public void uuidCannotEscapeCache() {
        for (String key : new String[]{null, "", ".", "../abc", "xyz/../../bad", "a b"}) {
            assertFalse(Library.valid(key));
        }
        assertTrue(Library.valid("host-102_ABC"));
    }

    @Test public void sortsAndDeduplicatesOnlyValidVisibleEntries() {
        assertEquals(Arrays.asList(a, c), Library.filter(apps, Tab.ALL, hidden, stars, Collections.emptyList()));
        assertEquals(Arrays.asList(a, b, c), Library.filter(apps, Tab.ALL, Collections.emptySet(),
                stars, Collections.emptyList()));
    }

    @Test public void recentUsesPlayOrderAndOmitsHiddenOrRemoved() {
        List<Integer> recent = Library.history("1,8,2,3,", 3);
        assertEquals(Arrays.asList(3, 1, 8, 2), recent);
        assertEquals(Arrays.asList(c, a), Library.filter(apps, Tab.RECENT, hidden, stars, recent));
    }

    @Test public void boundedHistoryAndInvalidIds() {
        StringBuilder data = new StringBuilder("broken,0,0,2,2,");
        for (int i = 1; i < 50; i++) data.append(i).append(',');
        List<Integer> recent = Library.history(data.toString(), 42);
        assertEquals(20, recent.size());
        assertEquals(Integer.valueOf(42), recent.get(0));
        assertEquals(Integer.valueOf(19), recent.get(19));
        assertFalse(recent.contains(0));
    }

    @Test public void favouritesRespectHiddenApps() {
        assertEquals(Collections.singletonList(c), Library.filter(apps, Tab.FAVOURITES, hidden, stars,
                Collections.emptyList()));
        assertTrue(Library.filter(apps, Tab.FAVOURITES, hidden, hidden, Collections.emptyList()).isEmpty());
    }

    @Test public void onlyAdvertisedShortcuts() {
        NvApp desktop = new NvApp(" DESKTOP ", 9, false), steam = new NvApp("steam Big Picture", 18, true);
        List<NvApp> hosts = Arrays.asList(new NvApp("Steam", 42, false), new NvApp("My Desktop", 11, false));
        assertNull(Library.steam(hosts));
        assertNull(DesktopLaunch.findDesktop(hosts));
        assertSame(steam, Library.steam(Arrays.asList(desktop, steam)));
        assertSame(desktop, DesktopLaunch.findDesktop(Arrays.asList(desktop, steam)));
    }

    @Test public void launchOnlyWhenFreshHostIsPairedAndIdle() {
        ComputerDetails host = new ComputerDetails();
        host.uuid = "UUID";
        assertFalse(StreamRecovery.idle("uuid", host));
        host.pairState = PairState.PAIRED;
        assertTrue(StreamRecovery.idle("uuid", host));
        assertFalse(StreamRecovery.idle("another", host));
        host.busy = true;
        assertFalse(StreamRecovery.idle("uuid", host));
        host.runningGameId = 1;
        assertFalse(StreamRecovery.idle("uuid", host));
        assertTrue(StreamRecovery.matches("uuid", 1, host));
        assertFalse(StreamRecovery.matches("uuid", 2, host));
        host.busy = false;
        assertFalse(StreamRecovery.idle("uuid", host));
    }
}
