package com.fantan.game;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.net.InetAddress;
import java.net.Inet4Address;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

final class NearbyRooms implements AutoCloseable {
    interface Listener {
        void update(Map<String, JSONObject> rooms);
    }
    private static final String TYPE = "_fantan._tcp.";
    private final NsdManager manager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, NsdServiceInfo> pending = new LinkedHashMap<>();
    private final Map<String, String> endpoints = new LinkedHashMap<>();
    private ExecutorService probes;
    private NsdManager.RegistrationListener registration;
    private NsdManager.DiscoveryListener discovery;
    private Listener update;
    private boolean closed, resolving, checking;

    NearbyRooms(Context context) {
        manager = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
    }

    void advertise() {
        if (manager == null) return;
        NsdServiceInfo service = new NsdServiceInfo();
        service.setServiceType(TYPE);
        service.setServiceName("FanTan-" + UUID.randomUUID().toString().substring(0, 8));
        service.setPort(Room.PORT);
        registration = new NsdManager.RegistrationListener() {
            @Override public void onServiceRegistered(NsdServiceInfo info) {
                main.post(() -> { if (closed) unregister(this); });
            }
            @Override public void onRegistrationFailed(NsdServiceInfo info, int error) {}
            @Override public void onServiceUnregistered(NsdServiceInfo info) {}
            @Override public void onUnregistrationFailed(NsdServiceInfo info, int error) {}
        };
        try { manager.registerService(service, NsdManager.PROTOCOL_DNS_SD, registration); }
        catch (RuntimeException ignored) { registration = null; }
    }

    void browse(Listener onUpdate, Runnable onUnavailable) {
        if (manager == null) {
            onUnavailable.run();
            return;
        }
        update = onUpdate;
        probes = Executors.newSingleThreadExecutor();
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String type) {}
            @Override public void onDiscoveryStopped(String type) {}
            @Override public void onStartDiscoveryFailed(String type, int error) {
                main.post(() -> {
                    if (closed) return;
                    close();
                    onUnavailable.run();
                });
            }
            @Override public void onStopDiscoveryFailed(String type, int error) {}
            @Override public void onServiceFound(NsdServiceInfo info) {
                main.post(() -> {
                    String name = info.getServiceName();
                    if (closed || endpoints.containsKey(name)) return;
                    pending.put(name, info);
                    resolveNext();
                });
            }
            @Override public void onServiceLost(NsdServiceInfo info) {
                main.post(() -> {
                    String name = info.getServiceName();
                    pending.remove(name);
                    endpoints.remove(name);
                    checkRooms();
                });
            }
        };
        try { manager.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, discovery); }
        catch (RuntimeException ignored) {
            close();
            onUnavailable.run();
        }
        main.post(refresh);
    }

    private void resolveNext() {
        if (closed || resolving || pending.isEmpty()) return;
        String name = pending.keySet().iterator().next();
        NsdServiceInfo service = pending.get(name);
        resolving = true;
        try {
            manager.resolveService(service, new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo info, int error) {
                    main.post(() -> resolved(name, null));
                }
                @Override public void onServiceResolved(NsdServiceInfo info) {
                    main.post(() -> resolved(name, info));
                }
            });
        } catch (RuntimeException ignored) {
            main.post(() -> resolved(name, null));
        }
    }

    private void resolved(String name, NsdServiceInfo info) {
        resolving = false;
        if (!closed && pending.remove(name) != null && info != null && info.getPort() == Room.PORT) {
            Iterable<InetAddress> addresses = Build.VERSION.SDK_INT >= 34
                    ? info.getHostAddresses() : Collections.singletonList(info.getHost());
            for (InetAddress address : addresses) {
                if (address instanceof Inet4Address) {
                    endpoints.put(name, address.getHostAddress());
                    checkRooms();
                    break;
                }
            }
        }
        resolveNext();
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (closed) return;
            checkRooms();
            main.postDelayed(this, 2500);
        }
    };

    private void checkRooms() {
        if (closed || checking) return;
        if (endpoints.isEmpty()) {
            update.update(Collections.emptyMap());
            return;
        }
        checking = true;
        Map<String, String> snapshot = new LinkedHashMap<>(endpoints);
        probes.submit(() -> {
            Map<String, JSONObject> rooms = new LinkedHashMap<>();
            for (String address : snapshot.values()) {
                if (Thread.currentThread().isInterrupted()) return;
                if (rooms.containsKey(address)) continue;
                try {
                    JSONObject info = Room.describe(address);
                    if (!info.has("error") && info.optInt("protocol") == Room.PROTOCOL) rooms.put(address, info);
                } catch (Exception ignored) {
                    // The advertised host can close or change networks before it answers.
                }
            }
            main.post(() -> {
                checking = false;
                if (closed) return;
                rooms.keySet().retainAll(endpoints.values());
                update.update(rooms);
                if (!endpoints.equals(snapshot)) checkRooms();
            });
        });
    }

    private void unregister(NsdManager.RegistrationListener listener) {
        try { manager.unregisterService(listener); }
        catch (RuntimeException ignored) {}
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        main.removeCallbacks(refresh);
        if (probes != null) probes.shutdownNow();
        if (registration != null) unregister(registration);
        if (discovery != null) {
            try { manager.stopServiceDiscovery(discovery); }
            catch (RuntimeException ignored) {}
        }
    }
}
