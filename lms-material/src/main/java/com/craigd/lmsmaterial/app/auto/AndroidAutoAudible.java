// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;

import com.craigd.lmsmaterial.app.Utils;

import android.os.Handler;
import android.os.SystemClock;

import com.craigd.lmsmaterial.app.cometd.PlayerStatus;

/**
 * Shows a car resume as buffering until the player is heard (see AudibleCheck): reads the player's status every
 * READ_MS meanwhile, for AudibleCheck.MAX_MS at most, and has Now Playing refreshed when the check starts and ends.
 * Main thread, except status() and active(), which can be called from any thread.
 */
public final class AndroidAutoAudible {
    static final long READ_MS = 1000;

    public interface Host {
        String activePlayer();
        void requestStatus(String player);
        void refreshNowPlaying();
    }

    private final Handler handler;
    private final Host host;
    private final AudibleCheck check = new AudibleCheck();
    private final Runnable read = this::readUntilAudible;

    public AndroidAutoAudible(Handler handler, Host host) {
        this.handler = handler;
        this.host = host;
    }

    /** A car resume of this player starts (played: its play is sent). */
    public void start(String player, boolean played) {
        check.start(player, played, SystemClock.elapsedRealtime());
        handler.removeCallbacks(read);
        handler.postDelayed(read, READ_MS);
        host.refreshNowPlaying();
    }

    /** A pause, Power off, a new play or the car disconnecting: show LMS's state again. */
    public void stop() {
        check.stop();
        handler.removeCallbacks(read);
    }

    /** Whether Now Playing should show this player as buffering. */
    public boolean active(String player) {
        return check.active(player, SystemClock.elapsedRealtime());
    }

    /** A status of a player. */
    public void status(PlayerStatus status) {
        if (null==status) {
            return;
        }
        String ended = check.status(status.id, status.mode, status.trackId, status.time, status.duration,
                SystemClock.elapsedRealtime());
        if (null!=ended) {
            Utils.debug("Showing " + status.id + " as " + status.mode + ": " + ended + " (" +
                    Utils.timeStr(status.time) + ")");
        }
    }

    private void readUntilAudible() {
        String player = host.activePlayer();
        long now = SystemClock.elapsedRealtime();
        long running = check.runningFor(now);
        if (!Utils.isEmpty(player) && check.active(player, now)) {
            host.requestStatus(player);
            handler.postDelayed(read, READ_MS);
            return;
        }
        if (running >= AudibleCheck.MAX_MS) {
            Utils.debug("Showing LMS's state: no movement heard of in " + (running / 1000) + " s");
        }
        host.refreshNowPlaying();
    }
}
