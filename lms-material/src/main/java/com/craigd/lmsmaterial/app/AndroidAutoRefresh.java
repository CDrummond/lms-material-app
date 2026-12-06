// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app;

import android.os.Handler;
import android.os.SystemClock;

/** Schedules the status and library refreshes needed while the car is connected. */
final class AndroidAutoRefresh {
    private static final long STATUS_MAX_AGE_MS = 15000;
    private static final long STATUS_POLL_MS = 5000;
    private static final long REDISCOVER_CHECK_MS = 10 * 60 * 1000L;

    interface Host {
        boolean carConnected();
        void refreshStatus();
        void refreshRediscover();
    }

    private final Handler handler;
    private final Host host;
    private volatile long lastStatusAt;
    private final Runnable statusPoll = new Runnable() {
        @Override public void run() {
            handler.removeCallbacks(this);
            if (!host.carConnected()) return;
            if (SystemClock.elapsedRealtime() - lastStatusAt >= STATUS_MAX_AGE_MS) {
                lastStatusAt = SystemClock.elapsedRealtime();
                host.refreshStatus();
            }
            handler.postDelayed(this, STATUS_POLL_MS);
        }
    };
    private final Runnable rediscover = new Runnable() {
        @Override public void run() {
            handler.removeCallbacks(this);
            if (!host.carConnected()) return;
            handler.postDelayed(this, REDISCOVER_CHECK_MS);
            host.refreshRediscover();
        }
    };

    AndroidAutoRefresh(Handler handler, Host host) {
        this.handler = handler;
        this.host = host;
    }

    void statusReceived() { lastStatusAt = SystemClock.elapsedRealtime(); }
    void startStatus() { handler.post(statusPoll); }
    void scheduleRediscover() {
        handler.removeCallbacks(rediscover);
        handler.postDelayed(rediscover, REDISCOVER_CHECK_MS);
    }
}
