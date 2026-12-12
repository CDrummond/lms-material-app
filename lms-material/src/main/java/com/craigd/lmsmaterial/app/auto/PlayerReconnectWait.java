/**
 * LMS Material App
 *
 * Copyright (c) 2020-2026 Craig Drummond <craig.p.drummond@gmail.com>
 * Android Auto contributors: arigit and chrober.
 * MIT license.
 */

package com.craigd.lmsmaterial.app.auto;



import com.craigd.lmsmaterial.app.cometd.PlayerStatus;

import java.util.Set;

/**
 * After the phone changes networks (e.g. home WiFi -> the wireless Android Auto adapter's, as the car starts), the
 * phone's player connects to LMS again, but LMS keeps showing it connected over the dead connection until then, and
 * a play sent meanwhile is lost: LMS shows the track playing, the player never got it, silence. So a car resume
 * waits until LMS's status shows the player on a new connection (player_ip, address:port), for up to WAIT_MS after
 * the last network change. Thread safe.
 *
 * The network change may also have come before this app was running (Android Auto starts it as the car connects),
 * so the connection from before it isn't known. Then a connection LMS shows at an address this phone had (on the
 * home WiFi) but no longer has is taken as dead the same way (isStale, staleConnection).
 */
public final class PlayerReconnectWait {
    static final long WAIT_MS = 20000;

    private String player;
    private String ipPort; // the connection the player had before the network change
    private long changedAt; // the last network change of a burst, 0 = none
    private boolean reconnected; // how the last wait ended: reconnected, or it was over
    private String gaveUpOn; // a connection taken as dead that the player didn't leave in time

    /** The phone's network changed; last is the phone's player's last status, if known. */
    public synchronized void networkChanged(PlayerStatus last, long now) {
        boolean burst = 0!=changedAt && now - changedAt < WAIT_MS;
        changedAt = now;
        reconnected = false;
        if (burst && null!=player) {
            return; // keep the connection from before the first change
        }
        if (null!=last && null!=last.id && null!=last.ipPort) {
            player = last.id;
            ipPort = last.ipPort;
        } else {
            player = null;
            ipPort = null;
        }
    }

    /**
     * How long (ms) to wait still before playing on this player, whose status shows this connection (null: not
     * connected or unknown): 0 once it shows a new connection, or the wait is over, or the network didn't change,
     * or it is another player.
     */
    synchronized long remaining(String playerId, String playerIpPort, long now) {
        if (0==changedAt || null==player) {
            return 0;
        }
        if (now - changedAt >= WAIT_MS) {
            gaveUpOn = ipPort;
            clear();
            return 0;
        }
        if (!player.equals(playerId)) {
            return 0;
        }
        if (null!=playerIpPort && !playerIpPort.equals(ipPort)) {
            clear();
            reconnected = true;
            return 0;
        }
        return WAIT_MS - (now - changedAt);
    }

    /** Whether the last wait ended with the player on a new connection (else it gave up). */
    public synchronized boolean reconnected() {
        return reconnected;
    }

    /**
     * Whether LMS's connection to the phone's player (address:port) is at an address of this phone that it no longer
     * has: phoneHost is the last address at which LMS showed the player while the phone had it, addresses the
     * phone's addresses now. Not for addresses that were never the phone's own, e.g. the LMS server's when the phone
     * comes through a VPN to it, or a router's or a container network's in front of LMS.
     */
    static boolean isStale(String ipPort, String phoneHost, Set<String> addresses) {
        if (null==ipPort || null==phoneHost || null==addresses) {
            return false;
        }
        String host = host(ipPort);
        return host.equals(phoneHost) && !addresses.contains(host);
    }

    public static String host(String ipPort) {
        int colon = ipPort.lastIndexOf(':');
        return colon > 0 ? ipPort.substring(0, colon) : ipPort;
    }

    /**
     * The phone's player is on a dead connection (isStale), whatever this app saw of a network change: wait for a
     * new one, as after a network change. Returns false (no wait) if a wait already gave up on this connection.
     */
    synchronized boolean staleConnection(String playerId, String playerIpPort, long now) {
        if (null==playerId || null==playerIpPort || playerIpPort.equals(gaveUpOn)) {
            return false;
        }
        if (!(0!=changedAt && playerId.equals(player) && now - changedAt < WAIT_MS)) {
            changedAt = now;
            player = playerId;
            ipPort = playerIpPort;
            reconnected = false;
        }
        return true;
    }

    synchronized boolean waitingFor(String playerId, long now) {
        return 0!=changedAt && null!=player && player.equals(playerId) && now - changedAt < WAIT_MS;
    }

    private void clear() {
        changedAt = 0;
        player = null;
        ipPort = null;
    }
}
