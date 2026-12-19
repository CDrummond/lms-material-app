/**
 * LMS Material App
 *
 * Copyright (c) 2020-2026 Craig Drummond <craig.p.drummond@gmail.com>
 * Android Auto contributors: arigit and chrober.
 * MIT license.
 */

package com.craigd.lmsmaterial.app.auto;



import java.util.Objects;

/**
 * Spots a player that LMS reports as playing while its position doesn't move: LMS sent the stream command, but the
 * player never got it, so LMS keeps waiting for the track to start. E.g. the phone had just left WiFi: the command
 * went down the old connection, the player reconnected a moment later over mobile data, and LMS didn't send it again.
 * Seeking to the position makes LMS stream the track again.
 *
 * Only status reads count, like StuckTrack. A stall is a library track at the same queue index whose position stays
 * within STILL_MS for STALLED_MS. Each stall is handled once: a seek that doesn't help isn't repeated, and the
 * position moving or another track ends it. The end of a track is left to StuckTrack. Main thread only.
 */
public final class StalledPlay {
    static final long STALLED_MS = 15000;
    static final long STILL_MS = 500;

    private String key;
    private long time;
    private long since;
    private boolean handled;

    /**
     * A status read of the active player. Returns true once when the player should be sent a seek to its position.
     */
    public boolean check(String playerId, long trackId, int playlistIndex, boolean playing, long time, long duration,
                  long now) {
        if (!playing || trackId <= 0 || duration <= 0 || time >= duration - StuckTrack.AT_END_MS) {
            key = null;
            handled = false;
            return false;
        }
        String k = playerId + "|" + trackId + "|" + playlistIndex;
        if (!Objects.equals(k, key) || Math.abs(time - this.time) > STILL_MS) {
            key = k;
            this.time = time;
            since = now;
            handled = false;
            return false;
        }
        if (handled || now - since < STALLED_MS) {
            return false;
        }
        handled = true;
        return true;
    }

    /** How long until a read can confirm it, or -1 if nothing is waiting. */
    long msUntilCheck(long now) {
        if (null == key || handled) {
            return -1;
        }
        return Math.max(0, since + STALLED_MS - now);
    }

    long stalledFor(long now) {
        return null == key ? 0 : now - since;
    }
}
