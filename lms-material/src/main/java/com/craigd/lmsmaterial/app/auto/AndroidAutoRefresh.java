// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;

import com.craigd.lmsmaterial.app.Utils;

import android.os.Handler;
import android.os.SystemClock;

import com.craigd.lmsmaterial.app.cometd.PlayerStatus;

/** Schedules status and library refreshes and detects tracks stuck or stalled while the car is connected. */
public final class AndroidAutoRefresh {
    private static final long STATUS_MAX_AGE_MS = 15000;
    private static final long STATUS_POLL_MS = 5000;
    private static final long REDISCOVER_CHECK_MS = 10 * 60 * 1000L;

    public interface Host {
        boolean carConnected();
        void refreshStatus();
        void refreshRediscover();
        String activePlayer();
        void requestStatus(String reason);
        void skipTrack();
        void seek(long ms);
    }

    private final Handler handler;
    private final Host host;
    private volatile long lastStatusAt;
    // After resume LMS can briefly report a position extrapolated over the pause, and a track-change push can
    // be missed. Re-read after resume, while the position is at the end, and after the track should have ended.
    private static final long[] RESUME_RECHECK_MS = {1500, 4000};
    private static final long STALE_TIME_RECHECK_MS = 1500;
    private static final int STALE_TIME_MAX_CHECKS = 5;
    private static final long TRACK_END_RECHECK_MS = 3000;
    private int staleTimeChecks;
    private String playingStatusPlayer;
    private final Runnable resumeCheck = () -> requestStatus("resumed");
    private final Runnable staleTimeCheck = () -> requestStatus("position at the end of the track");
    private final Runnable trackEndCheck = () -> requestStatus("track should have ended");
    private final StuckTrack stuckTrack = new StuckTrack();
    private final Runnable stuckCheck = () -> requestStatus("still at the end of the track");
    // A player LMS reports as playing whose position doesn't move (see StalledPlay) is sent a seek to its
    // position, so LMS streams the track again.
    private final StalledPlay stalledPlay = new StalledPlay();
    private final Runnable stalledCheck = () -> requestStatus("position not moving");
    private final Runnable statusPoll = new Runnable() {
        @Override public void run() {
            handler.removeCallbacks(this);
            if (!host.carConnected()) {
                return;
            }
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
            if (!host.carConnected()) {
                return;
            }
            handler.postDelayed(this, REDISCOVER_CHECK_MS);
            host.refreshRediscover();
        }
    };

    public AndroidAutoRefresh(Handler handler, Host host) {
        this.handler = handler;
        this.host = host;
    }

    private void requestStatus(String reason) {
        host.requestStatus(reason);
    }

    public void statusReceived() { lastStatusAt = SystemClock.elapsedRealtime(); }
    public void startStatus() { handler.post(statusPoll); }
    public void scheduleRediscover() {
        handler.removeCallbacks(rediscover);
        handler.postDelayed(rediscover, REDISCOVER_CHECK_MS);
    }
    // Main thread. See RESUME_RECHECK_MS.
    public void statusChanged(PlayerStatus status) {
        boolean playing = null!=status && !Utils.isEmpty(status.id) && status.id.equals(host.activePlayer()) &&
                status.isPlaying;
        if (playing && !status.id.equals(playingStatusPlayer)) {
            handler.removeCallbacks(resumeCheck);
            for (long delay : RESUME_RECHECK_MS) {
                handler.postDelayed(resumeCheck, delay);
            }
        }
        playingStatusPlayer = playing ? status.id : null;
        checkStuckTrack(playing ? status : null);
        checkStalledPlay(playing ? status : null);
        if (!playing || status.duration <= 0) {
            handler.removeCallbacks(staleTimeCheck);
            handler.removeCallbacks(trackEndCheck);
            staleTimeChecks = 0;
            return;
        }
        if (status.time >= status.duration - 500) {
            handler.removeCallbacks(trackEndCheck);
            if (staleTimeChecks < STALE_TIME_MAX_CHECKS) {
                staleTimeChecks++;
                handler.removeCallbacks(staleTimeCheck);
                handler.postDelayed(staleTimeCheck, STALE_TIME_RECHECK_MS);
            }
            return;
        }
        staleTimeChecks = 0;
        handler.removeCallbacks(staleTimeCheck);
        handler.removeCallbacks(trackEndCheck);
        handler.postDelayed(trackEndCheck, status.duration - status.time + TRACK_END_RECHECK_MS);
    }

    // Main thread, from scheduleStatusChecks: null when the active player isn't playing.
    private void checkStuckTrack(PlayerStatus status) {
        handler.removeCallbacks(stuckCheck);
        long now = SystemClock.elapsedRealtime();
        boolean stuck = null!=status && host.carConnected() && stuckTrack.check(status.id, status.trackId,
                status.playlistIndex, true, status.time, status.duration, status.pushed, now);
        if (null==status || !host.carConnected()) {
            stuckTrack.check(null, 0, -1, false, 0, 0, false, now);
            return;
        }
        if (stuck) {
            Utils.warn("Stuck at the end of the track (" + status.title + ", index " + status.playlistIndex +
                    ") for " + stuckTrack.stuckFor(now) / 1000 + " s, skipping to the next track");
            host.skipTrack();
            return;
        }
        long wait = stuckTrack.msUntilCheck(now);
        if (wait >= 0) {
            handler.postDelayed(stuckCheck, wait + 100);
        }
    }

    // Main thread, from statusChanged: null when the active player isn't playing. Pushes are skipped: only
    // reads count (see StalledPlay).
    private void checkStalledPlay(PlayerStatus status) {
        if (null!=status && status.pushed && host.carConnected()) {
            return;
        }
        handler.removeCallbacks(stalledCheck);
        long now = SystemClock.elapsedRealtime();
        if (null==status || !host.carConnected()) {
            stalledPlay.check(null, 0, -1, false, 0, 0, now);
            return;
        }
        if (stalledPlay.check(status.id, status.trackId, status.playlistIndex, true, status.time, status.duration,
                now)) {
            Utils.warn("Playing but not moving at " + Utils.timeStr(status.time) + " (" + status.title + ", index " +
                    status.playlistIndex + ") for " + stalledPlay.stalledFor(now) / 1000 +
                    " s, seeking there so LMS streams it again");
            host.seek(status.time);
            return;
        }
        long wait = stalledPlay.msUntilCheck(now);
        if (wait >= 0) {
            handler.postDelayed(stalledCheck, wait + 100);
        }
    }

}
