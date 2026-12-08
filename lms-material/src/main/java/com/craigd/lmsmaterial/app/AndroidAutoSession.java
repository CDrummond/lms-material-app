// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app;

/** Tracks browser binding and the car connection provider as one Android Auto session. */
final class AndroidAutoSession {
    private static final long CONNECT_DEBOUNCE_MS = 30000;

    enum Event { NONE, CONFIRMED, CONNECTED, DISCONNECTED }

    private boolean connected;
    private boolean stateKnown;
    private boolean stateConnected;
    private long lastConnectAt;

    boolean isConnected() { return connected; }
    boolean isStateKnown() { return stateKnown; }
    boolean isStateConnected() { return stateConnected; }
    long lastConnectAt() { return lastConnectAt; }

    Event providerState(boolean nowConnected) {
        boolean changed = nowConnected != stateConnected;
        stateConnected = nowConnected;
        stateKnown = true;
        if (nowConnected && changed && connected) {
            return Event.CONFIRMED;
        }
        if (nowConnected != connected && (nowConnected || changed)) {
            return nowConnected ? Event.CONNECTED : Event.DISCONNECTED;
        }
        return Event.NONE;
    }

    boolean markConnected() {
        if (connected) {
            return false;
        }
        connected = true;
        return true;
    }

    boolean startIfDue(long now) {
        if (0!=lastConnectAt && now - lastConnectAt < CONNECT_DEBOUNCE_MS) {
            return false;
        }
        lastConnectAt = now;
        return true;
    }

    void disconnected() {
        connected = false;
        lastConnectAt = 0;
    }
}
