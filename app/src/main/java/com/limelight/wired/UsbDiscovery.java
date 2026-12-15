package com.limelight.wired;

import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;

import java.net.InetAddress;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;

/** One scan on one returned network. Never merge same-named LAN services. */
final class UsbDiscovery implements NsdManager.DiscoveryListener {
    private final NsdManager nsd;
    private final Network network;
    private final Executor main;
    private final WiredLink owner;
    private boolean closed;

    UsbDiscovery(NsdManager nsd, Network network, Executor main, WiredLink owner) {
        this.nsd = nsd;
        this.network = network;
        this.main = main;
        this.owner = owner;
    }

    void start() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            nsd.discoverServices("_nvstream._tcp", NsdManager.PROTOCOL_DNS_SD, network, main, this);
        } catch (RuntimeException error) {
            closed = true;
            owner.scanFailed(this);
        }
    }

    void close() {
        if (closed) return;
        closed = true;
        try {
            nsd.stopServiceDiscovery(this);
        } catch (RuntimeException ignored) {}
    }

    @Override public void onStartDiscoveryFailed(String type, int error) {
        closed = true;
        owner.scanFailed(this);
    }
    @Override public void onStopDiscoveryFailed(String type, int error) {}
    @Override public void onDiscoveryStopped(String type) {}
    @Override public void onDiscoveryStarted(String type) {}
    @Override public void onServiceLost(NsdServiceInfo service) {}

    @SuppressWarnings("deprecation")
    @Override public void onServiceFound(NsdServiceInfo service) {
        if (closed || Build.VERSION.SDK_INT < 33 || !network.equals(service.getNetwork())) return;
        try {
            nsd.resolveService(service, main, new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo info, int error) {}
                @Override public void onServiceResolved(NsdServiceInfo info) {
                    if (closed || Build.VERSION.SDK_INT < 33 || !network.equals(info.getNetwork())) return;
                    List<InetAddress> peers = Build.VERSION.SDK_INT >= 34
                            ? info.getHostAddresses() : Collections.singletonList(info.getHost());
                    for (InetAddress ip : peers) owner.candidate(UsbDiscovery.this, ip, info.getPort());
                }
            });
        } catch (RuntimeException error) {
            owner.scanFailed(this);
        }
    }
}
