package com.limelight.wired;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import com.limelight.Game;
import com.limelight.R;
import com.limelight.binding.PlatformBinding;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.ComputerDetails.AddressTuple;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static android.net.NetworkCapabilities.*;

/**
 * One foreground USB request, shared across the library, calibration and
 * Game handoff. State changes on main. Pollers read only published snapshots.
 * Network callbacks never launch a game or own the streaming bridge.
 */
public final class WiredLink implements Application.ActivityLifecycleCallbacks {
    private static final String EXTRA_USB = "usbRoute";
    private static volatile WiredLink active;
    // Automatic discovery keeps normal LAN polling available until the paired
    // host has been verified. Explicit USB and established sessions stay wired.
    private volatile boolean probing;
    private final boolean automatic;
    private final Application app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ConnectivityManager cm;
    private final ComputerDetails paired;
    private final Set<Activity> visible = new HashSet<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Set<String> checking = new HashSet<>();
    private ConnectivityManager.NetworkCallback request;
    private volatile Network network;
    private volatile StreamRoute verified;
    private volatile UsbDiscovery scan;
    private int index, downstream, misses;
    private String device;
    private int status = R.string.usb_waiting;
    private boolean fallback;
    private final Set<Runnable> observers = new HashSet<>();
    private final Runnable expire = () -> {
        if (visible.isEmpty() && active == this) close();
    };

    public static WiredLink get(String uuid) {
        WiredLink link = requestFor(uuid);
        return link == null || link.probing ? null : link;
    }

    public static WiredLink requestFor(String uuid) {
        WiredLink link = active;
        return link != null && link.paired.uuid.equals(uuid) ? link : null;
    }

    public static boolean supported() {
        return Build.VERSION.SDK_INT >= 33;
    }

    public static boolean dedicated(Intent intent) {
        return intent.getBooleanExtra(EXTRA_USB, false);
    }

    public static void mark(Intent intent, ComputerDetails pc) {
        if (get(pc.uuid) != null || pc.activeAddress instanceof StreamRoute) intent.putExtra(EXTRA_USB, true);
    }

    public static boolean current(ComputerDetails pc) {
        WiredLink link = get(pc.uuid);
        if (link == null) return !(pc.activeAddress instanceof StreamRoute);
        return pc.activeAddress != null && pc.activeAddress == link.usb();
    }

    public static boolean owns(Network network) {
        WiredLink link = active;
        return link != null && network != null && network.equals(link.network);
    }

    private static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("wired_link", Context.MODE_PRIVATE);
    }

    static boolean automatic(Context context, String uuid) {
        return uuid != null && uuid.equals(settings(context).getString("auto_pc", null));
    }

    public static void forget(Context context, String uuid) {
        if (automatic(context, uuid)) settings(context).edit().remove("auto_pc").apply();
        WiredLink link = requestFor(uuid);
        if (link != null && link.observers.isEmpty()) link.close();
    }

    static void setAutomatic(Activity source, ComputerDetails pc, boolean enabled) {
        if (enabled) {
            settings(source).edit().putString("auto_pc", pc.uuid).apply();
            if (requestFor(pc.uuid) == null) connect(source, pc, true);
        } else {
            forget(source, pc.uuid);
        }
    }

    public static void restore(Activity source, ComputerDetails pc) {
        if (active == null && supported() && pc.serverCert != null && automatic(source, pc.uuid)) {
            connect(source, pc, true);
        }
    }

    private WiredLink(Activity source, ComputerDetails pc, boolean automatic) {
        this.automatic = automatic;
        this.probing = automatic;
        app = source.getApplication();
        cm = (ConnectivityManager)app.getSystemService(Activity.CONNECTIVITY_SERVICE);
        paired = new ComputerDetails(pc);
        app.registerActivityLifecycleCallbacks(this);
        visible.add(source);
    }

    static void connect(Activity source, ComputerDetails pc, boolean automatic) {
        if (Build.VERSION.SDK_INT < 33 || pc.serverCert == null || pc.uuid == null ||
                source.isFinishing() || source.isDestroyed()) return;
        if (active != null) {
            if (!active.observers.isEmpty()) return;
            active.close();
        }
        WiredLink link = new WiredLink(source, pc, automatic);
        active = link;
        link.requestUsb();
    }

    private void requestUsb() {
        if (Build.VERSION.SDK_INT < 33) return;
        request = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network next) {
                if (request != this) return;
                if (!next.equals(network)) reset(next);
                status = R.string.usb_search;
                main.postDelayed(() -> {
                    if (request == this && next.equals(network) && index == 0) status = R.string.usb_failed;
                }, 10000);
            }

            @Override public void onLinkPropertiesChanged(Network n, LinkProperties properties) {
                if (request != this || !n.equals(network)) return;
                String name = properties.getInterfaceName();
                if (name == null && index != 0) {
                    reset(n);
                    status = R.string.usb_lost;
                }
                if (name == null) return;
                try {
                    NetworkInterface nic = NetworkInterface.getByName(name);
                    if (nic == null || nic.getIndex() <= 0 || nic.getIndex() == index) return;
                    if (index != 0) reset(n);
                    device = name;
                    index = nic.getIndex();
                    discover();
                } catch (SocketException | SecurityException e) {
                    status = R.string.usb_failed;
                }
            }

            @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) {
                if (request == this && n.equals(network)) downstream = caps.getLinkDownstreamBandwidthKbps();
            }

            @Override public void onLost(Network n) {
                if (request != this || !n.equals(network)) return;
                status = R.string.usb_lost;
                // Some runtimes retire the request along with the USB interface.
                // Detach the old callback before asking for a replacement on replug.
                releaseRequest();
                reset(null);
                if (active == WiredLink.this && (!visible.isEmpty() || !observers.isEmpty())) requestUsb();
            }

            @Override public void onUnavailable() {
                if (request != this) return;
                request = null; // already unregistered by ConnectivityManager
                status = R.string.usb_failed;
                reset(null);
            }
        };
        try {
            NetworkRequest spec = new NetworkRequest.Builder().addTransportType(TRANSPORT_USB)
                    .removeCapability(NET_CAPABILITY_INTERNET)
                    .removeCapability(NET_CAPABILITY_TRUSTED).build();
            if (automatic) cm.requestNetwork(spec, request, main);
            else cm.requestNetwork(spec, request, main, 35000);
        } catch (RuntimeException unavailable) {
            request = null;
            status = R.string.usb_failed;
        }
    }

    private void reset(Network next) {
        verified = null;
        network = next;
        device = null;
        index = downstream = misses = 0;
        stopScan();
        for (Runnable listener : new HashSet<>(observers)) listener.run();
    }

    private void stopScan() {
        if (scan != null) scan.close();
        scan = null;
        checking.clear();
    }

    private void discover() {
        if (Build.VERSION.SDK_INT < 33) return;
        stopScan();
        status = R.string.usb_search;
        UsbDiscovery ticket = new UsbDiscovery(app.getSystemService(NsdManager.class), network,
                main::post, this);
        scan = ticket;
        ticket.start();
        main.postDelayed(() -> {
            if (ticket == scan) scanFailed(ticket);
        }, 12000);
    }

    void scanFailed(UsbDiscovery ticket) {
        if (ticket == null || ticket != scan) return;
        stopScan();
        status = R.string.usb_missing;
        main.postDelayed(() -> {
            if (active == this && network != null && index > 0 && scan == null && verified == null) discover();
        }, 4000);
    }

    void candidate(UsbDiscovery ticket, InetAddress ip, int port) {
        if (ticket == null || ticket != scan || port < 1 || port > 65535 || checking.size() >= 8) return;
        String host = StreamRoute.peer(ip, index);
        if (host == null || !checking.add(host + ":" + port)) return;
        StreamRoute route = new StreamRoute(network, device, downstream, host, port, true);
        worker.execute(() -> {
            if (active != this || ticket != scan || !route.network.equals(network) || verified != null) return;
            ComputerDetails result = poll(route);
            main.post(() -> {
                if (ticket != scan) return;
                if (result == null) {
                    status = R.string.usb_missing;
                    return;
                }
                verified = new StreamRoute(network, device, downstream, host, port, true, result.httpsPort);
                probing = false;
                status = R.string.pcview_menu_header_online;
                stopScan();
            });
        });
    }

    // Called off main. Never accept the host's self-reported LAN/WAN address
    // as the wired endpoint or replace the stored MAC with a USB adapter MAC.
    public ComputerDetails poll(StreamRoute route) {
        try {
            NvHTTP http = new NvHTTP(route, route.httpsPort, null, paired.serverCert, PlatformBinding.getCryptoProvider(app));
            ComputerDetails pc = http.getComputerDetails(http.getResumeServerInfo());
            if (active != this || !route.network.equals(network) || !paired.uuid.equals(pc.uuid)
                    || pc.pairState != PairingManager.PairState.PAIRED) return null;
            pc.localAddress = pc.remoteAddress = null;
            pc.externalPort = 0;
            pc.macAddress = null;
            pc.activeAddress = route;
            pc.serverCert = paired.serverCert;
            return pc;
        } catch (Exception ignored) {
            return null;
        }
    }

    // A host may change its address without Android losing the network.
    // Let discovery find it again, but never disturb a playing transport.
    public void polled(StreamRoute route, boolean online) {
        main.post(() -> {
            if (route != verified || !observers.isEmpty()) return;
            if (online) misses = 0;
            else if (++misses >= 2) {
                verified = null;
                misses = 0;
                discover();
            }
        });
    }

    public StreamRoute usb() {
        return verified;
    }

    public String status() {
        return app.getString(status);
    }

    public String description() {
        return device == null ? "USB" : "USB · " + device + " · IPv6" + StreamRoute.speed(downstream);
    }

    public boolean canRetry() {
        return status == R.string.usb_failed || status == R.string.usb_lost || status == R.string.usb_missing;
    }

    public boolean fallback() { return fallback; }
    public void toggleFallback() { if (observers.isEmpty()) fallback = !fallback; }

    // Only an already established session can ask for this route. Never
    // resolve a hostname or use the stored external address on fallback.
    public StreamRoute retry() {
        StreamRoute route = usb();
        if (route != null || !fallback || active != this || Build.VERSION.SDK_INT < 33) return route;
        try {
            Network wifi = cm.getActiveNetwork();
            if (wifi == null) return null;
            NetworkCapabilities caps = cm.getNetworkCapabilities(wifi);
            if (caps == null || !StreamRoute.allowWifi(fallback, usb() != null, caps.hasTransport(TRANSPORT_WIFI),
                    caps.hasTransport(TRANSPORT_VPN) || !caps.hasCapability(NET_CAPABILITY_NOT_VPN),
                    caps.hasTransport(TRANSPORT_CELLULAR), !caps.hasCapability(NET_CAPABILITY_NOT_METERED))) return null;
            LinkProperties props = cm.getLinkProperties(wifi);
            if (props == null || props.getInterfaceName() == null) return null;
            for (AddressTuple target : new AddressTuple[]{paired.localAddress, paired.manualAddress, paired.activeAddress}) {
                if (target == null) continue;
                InetAddress ip = StreamRoute.lan(target.address);
                for (LinkAddress local : props.getLinkAddresses()) {
                    if (StreamRoute.sameLan(ip, local.getAddress(), local.getPrefixLength())) {
                        return new StreamRoute(wifi, props.getInterfaceName(), 0, target.address, target.port,
                                false, paired.activeAddress != null && target.port == paired.activeAddress.port
                                ? paired.httpsPort : 0);
                    }
                }
            }
        } catch (RuntimeException lost) {
            return null;
        }
        return null;
    }

    public void watch(Runnable listener) { observers.add(listener); }
    public void unwatch(Runnable listener) { observers.remove(listener); }

    private void releaseRequest() {
        ConnectivityManager.NetworkCallback previous = request;
        request = null;
        if (previous != null) {
            try {
                cm.unregisterNetworkCallback(previous);
            } catch (RuntimeException ignored) {}
        }
    }

    public void close() {
        if (active != this) return;
        active = null;
        app.unregisterActivityLifecycleCallbacks(this);
        visible.clear();
        main.removeCallbacksAndMessages(null);
        releaseRequest();
        worker.shutdownNow();
        reset(null);
        observers.clear();
    }

    // Allow brief transitions between Android and OpenXR tasks, including
    // launcher teardown. Game retains the request through the doff hold.
    @Override public void onActivityStarted(Activity activity) {
        visible.add(activity);
        main.removeCallbacks(expire);
        if (request == null && status == R.string.usb_lost) requestUsb();
    }
    @Override public void onActivityStopped(Activity activity) {
        if (!(activity instanceof Game)) leave(activity);
    }
    @Override public void onActivityDestroyed(Activity activity) { leave(activity); }
    private void leave(Activity activity) {
        if (visible.remove(activity) && visible.isEmpty()) {
            main.postDelayed(expire, status == R.string.usb_waiting ? 36000 : 5000);
        }
    }
    @Override public void onActivityCreated(Activity a, Bundle b) {}
    @Override public void onActivityPaused(Activity a) {}
    @Override public void onActivityResumed(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
}
