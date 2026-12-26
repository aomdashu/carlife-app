package com.mukele.carlife.box;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.WeakHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Wired AOA local socket bridge helpers (injected via scripts/patch_aoa_handshake.py):
 *   1. Open local ServerSocket with SO_REUSEADDR to avoid TIME_WAIT BindException on reconnect.
 *   2. Barrier so LinkService.U=true is only published after all 6 local ports are bound.
 */
public final class AoaFast {
    private static final WeakHashMap<Object, CountDownLatch> LATCHES = new WeakHashMap<>();

    private AoaFast() {}

    public static ServerSocket createReusableServer(int port, int backlog, InetAddress addr) throws IOException {
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(addr, port), backlog);
        return ss;
    }

    public static void prepare(Object bridge, int expectedPorts) {
        if (bridge == null || expectedPorts <= 0) return;
        synchronized (LATCHES) {
            LATCHES.put(bridge, new CountDownLatch(expectedPorts));
        }
    }

    public static void markBound(Object bridge) {
        if (bridge == null) return;
        CountDownLatch latch;
        synchronized (LATCHES) {
            latch = LATCHES.get(bridge);
        }
        if (latch != null) {
            latch.countDown();
        }
    }

    public static void awaitBound(Object bridge, long timeoutMs) {
        if (bridge == null || timeoutMs <= 0) return;
        CountDownLatch latch;
        synchronized (LATCHES) {
            latch = LATCHES.get(bridge);
        }
        if (latch == null) return;
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
