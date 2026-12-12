/**
 * LMS Material App
 *
 * Copyright (c) 2020-2026 Craig Drummond <craig.p.drummond@gmail.com>
 * Android Auto contributors: arigit and chrober.
 * MIT license.
 */

package com.craigd.lmsmaterial.app.auto;



import com.craigd.lmsmaterial.app.cometd.PlayerStatus;

import java.util.Objects;

/**
 * Spots LMS stopping a paused player because the player reconnected (LMS's state table: ContinuePlay while paused
 * -> _Stop, sent right after the player's HELO), e.g. after the phone changed networks. Playing it then starts the
 * track at 0:00, so the caller keeps the paused position.
 *
 * A Stop from a controller looks the same in the status, so the player's connection tells them apart: a reconnect
 * is a new connection, with a new address:port in LMS's status (player_ip). The stop counts if its status shows a
 * different connection than the one the player was paused on, or one first seen while paused less than
 * NEW_CONNECTION_MS before (a status can arrive between the HELO and the stop). A player that reconnected and
 * stayed paused takes the new connection as its own after that, so a later Stop from a controller isn't taken for a
 * reconnect.
 *
 * The paused state is kept through a network loss of the phone (the status after it may already be the stop), and
 * while LMS shows the paused player as not connected. Main thread or status lock only.
 */
public final class ReconnectStop {
    static final long MIN_TIME_MS = 3000; // a pause at the very start isn't worth keeping
    static final long NEW_CONNECTION_MS = 5000;

    private String player;
    private long trackId;
    private int playlistIndex;
    private long time;
    private String ipPort;
    private long ipPortSince;
    private boolean reconnected;

    /**
     * A status of the active player. Returns the paused position (ms) to keep when this status is LMS stopping the
     * paused player because it reconnected, else -1.
     */
    public long check(PlayerStatus status, long now) {
        if (null==status || null==status.id) {
            return -1;
        }
        if (!status.id.equals(player)) {
            player = null;
        }
        // Not checking powered: LMS can show the player paused and no longer connected before it reconnects.
        if ("pause".equals(status.mode) && status.trackId > 0 && status.playlistIndex >= 0) {
            if (null==player || trackId != status.trackId || playlistIndex != status.playlistIndex) {
                player = status.id;
                trackId = status.trackId;
                playlistIndex = status.playlistIndex;
                ipPort = status.ipPort;
                ipPortSince = now;
                reconnected = false;
            } else if (null!=status.ipPort && !status.ipPort.equals(ipPort)) {
                reconnected = null!=ipPort;
                ipPort = status.ipPort;
                ipPortSince = now;
            }
            time = status.time;
            return -1;
        }
        if (null==player) {
            return -1;
        }
        player = null;
        if (!"stop".equals(status.mode) || !status.powered || null==status.ipPort || null==ipPort ||
                status.trackId != trackId || status.playlistIndex != playlistIndex || time < MIN_TIME_MS) {
            return -1;
        }
        boolean newConnection = !Objects.equals(status.ipPort, ipPort) ||
                (reconnected && now - ipPortSince < NEW_CONNECTION_MS);
        return newConnection ? time : -1;
    }
}
