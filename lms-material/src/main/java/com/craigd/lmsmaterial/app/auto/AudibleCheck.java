/**
 * LMS Material App
 *
 * Copyright (c) 2020-2026 Craig Drummond <craig.p.drummond@gmail.com>
 * Android Auto contributors: arigit and chrober.
 * MIT license.
 */

package com.craigd.lmsmaterial.app.auto;



/**
 * Whether a resume that this app started is audible yet. LMS reports "play" as soon as it is asked to play, also
 * when the player never got the stream (e.g. it was still reconnecting after the phone changed networks) and stays
 * silent. So from the start of a car resume (including its wait for the player to reconnect) until LMS's position
 * moves the way playback does, Now Playing shows buffering rather than playing.
 *
 * The position counts as moving when a status shows it at least MOVED_MS further on the same track than an earlier
 * one, by no more than the time between them (plus SLACK_MS), and not at the end of the track (where LMS parks a
 * player whose stream never started). A pause after the play, or MAX_MS without movement, ends the check too, so a
 * wrong guess can't hide the state for long. Thread safe.
 */
public final class AudibleCheck {
    static final long MOVED_MS = 500;
    static final long SLACK_MS = 1500;
    static final long MAX_MS = 30000;
    // A pause status this soon after the play can answer a status read sent before it: not taken as a pause.
    static final long PAUSE_AFTER_PLAY_MS = 2000;

    private String player;
    private long startedAt;
    private boolean playSent;
    private long trackId;
    private long time = -1;
    private long seenAt;

    /** A resume of this player starts (or its play is sent, with played): show buffering until it moves. */
    public synchronized void start(String playerId, boolean played, long now) {
        if (!playerId.equals(player)) {
            trackId = 0;
            time = -1;
        }
        player = playerId;
        startedAt = now;
        playSent = played;
    }

    public synchronized void stop() {
        player = null;
    }

    /** Whether Now Playing should show buffering for this player. */
    public synchronized boolean active(String playerId, long now) {
        if (null==player || !player.equals(playerId)) {
            return false;
        }
        if (now - startedAt >= MAX_MS) {
            player = null;
            return false;
        }
        return true;
    }

    /** How long the check has been running, for the log. */
    synchronized long runningFor(long now) {
        return null==player ? 0 : now - startedAt;
    }

    /**
     * A status of a player. Returns null if nothing changed, else why the check ended: the position moved, or the
     * player was paused after the play.
     */
    public synchronized String status(String playerId, String mode, long statusTrackId, long statusTime, long duration,
                               long now) {
        if (null==player || !player.equals(playerId)) {
            return null;
        }
        if (playSent && "pause".equals(mode) && now - startedAt >= PAUSE_AFTER_PLAY_MS) {
            player = null;
            return "paused";
        }
        if (!"play".equals(mode)) {
            time = -1;
            return null;
        }
        boolean atEnd = duration > 0 && statusTime >= duration - StuckTrack.AT_END_MS;
        if (statusTrackId == trackId && time >= 0 && !atEnd) {
            long moved = statusTime - time;
            if (moved >= MOVED_MS && moved <= now - seenAt + SLACK_MS) {
                player = null;
                return "the position moved";
            }
            if (moved >= 0 && moved < MOVED_MS) {
                return null; // keep the earlier status to measure from
            }
        }
        trackId = statusTrackId;
        time = atEnd ? -1 : statusTime;
        seenAt = now;
        return null;
    }
}
