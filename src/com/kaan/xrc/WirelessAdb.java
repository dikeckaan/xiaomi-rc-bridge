package com.kaan.xrc;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.provider.Settings;

import java.io.IOException;
import java.net.NetworkInterface;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

final class WirelessAdb {
    private static final String SETTING = "adb_wifi_enabled";
    private static final String SERVICE = "_adb-tls-connect._tcp";

    static int resolve(Context context) throws Exception {
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        Network active = connectivity.getActiveNetwork();
        NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(active);
        if (capabilities == null || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            throw new IOException("Waiting for Wi-Fi");
        }
        if (Settings.Global.getInt(context.getContentResolver(), SETTING, 0) == 0) {
            if (context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                    != PackageManager.PERMISSION_GRANTED) {
                throw new IOException("Enable Wireless debugging or grant Xiaomi RC Bridge secure settings access");
            }
            if (!Settings.Global.putInt(context.getContentResolver(), SETTING, 1)) {
                throw new IOException("Android declined to enable Wireless debugging");
            }
        }

        NsdManager manager = context.getSystemService(NsdManager.class);
        CompletableFuture<Integer> port = new CompletableFuture<>();
        AtomicBoolean resolving = new AtomicBoolean();
        NsdManager.DiscoveryListener discovery = new NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String type) {}
            @Override public void onDiscoveryStopped(String type) {}
            @Override public void onStopDiscoveryFailed(String type, int code) {}
            @Override public void onServiceLost(NsdServiceInfo service) {}
            @Override public void onStartDiscoveryFailed(String type, int code) {
                port.completeExceptionally(new IOException("ADB discovery failed: " + code));
            }
            @Override public void onServiceFound(NsdServiceInfo service) {
                if (port.isDone() || !resolving.compareAndSet(false, true)) return;
                manager.resolveService(service, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo info, int code) {
                        resolving.set(false);
                    }
                    @Override public void onServiceResolved(NsdServiceInfo info) {
                        try {
                            if (info.getHost() != null && info.getPort() > 0
                                    && NetworkInterface.getByInetAddress(info.getHost()) != null) {
                                port.complete(info.getPort());
                            }
                        } catch (IOException e) {
                            port.completeExceptionally(e);
                        } finally {
                            resolving.set(false);
                        }
                    }
                });
            }
        };
        manager.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, discovery);
        try {
            return port.get(8, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            throw new IOException("Local Wireless debugging endpoint was not discovered", e);
        } finally {
            port.cancel(false);
            try {
                manager.stopServiceDiscovery(discovery);
            } catch (IllegalArgumentException ignored) {
                // Discovery failed before the listener was registered.
            }
        }
    }

    static javax.net.ssl.SSLSocket encrypt(java.net.Socket socket, java.security.KeyPair keys)
            throws Exception {
        if (!socket.getInetAddress().isLoopbackAddress()) {
            throw new IOException("Wireless ADB must connect through loopback");
        }
        return LocalAdbTls.wrap(socket, keys);
    }
}
