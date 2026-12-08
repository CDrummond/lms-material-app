// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app;

/** Tracks browser binding and the car connection provider as one Android Auto session. */
final class AndroidAutoSession {
    private static final long CONNECT_DEBOUNCE_MS = 30000;
    private static final long CONNECT_PLAY_IGNORE_MS = 15000;
    private static final long MEDIA_KEY_DISPATCH_MS = 1000;

    enum Event { NONE, CONFIRMED, CONNECTED, DISCONNECTED }

    private boolean connected;
    private boolean stateKnown;
    private boolean stateConnected;
    private long lastConnectAt;
    private volatile long mediaKeyAt;
    private volatile int mediaKeyCode;

    boolean isConnected() { return connected; }
    boolean isStateKnown() { return stateKnown; }
    boolean isStateConnected() { return stateConnected; }
    boolean isWithinConnectPlayWindow(long now) {
        return 0!=lastConnectAt && now - lastConnectAt <= CONNECT_PLAY_IGNORE_MS;
    }

    void recordMediaKey(int code, long now) {
        mediaKeyCode = code;
        mediaKeyAt = now;
    }

    // Media callbacks follow the key event; mark a matching key as consumed.
    boolean consumeMediaKey(long now, int... codes) {
        if (now - mediaKeyAt > MEDIA_KEY_DISPATCH_MS) {
            return false;
        }
        for (int code : codes) {
            if (code == mediaKeyCode) {
                mediaKeyAt = 0;
                return true;
            }
        }
        return false;
    }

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
