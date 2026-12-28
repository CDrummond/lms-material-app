// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;



import com.craigd.lmsmaterial.app.cometd.PlayerStatus;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ReconnectStopTest {
    private static final String OLD = "192.168.1.8:41000";
    private static final String NEW = "192.168.1.8:52000";

    private static PlayerStatus status(String mode, long time, String ipPort) {
        PlayerStatus s = new PlayerStatus();
        s.id = "phone";
        s.mode = mode;
        s.trackId = 6;
        s.playlistIndex = 18;
        s.time = "stop".equals(mode) ? 0 : time;
        s.isPlaying = "play".equals(mode);
        s.powered = null!=ipPort;
        s.ipPort = ipPort;
        return s;
    }

    @Test
    public void aStopWithANewConnectionKeepsThePausedPosition() {
        // phone 2026-11-26: paused at 2:01, WiFi off, Squeezelite reconnected over mobile data, LMS stopped it
        ReconnectStop stop = new ReconnectStop();
        assertEquals(-1, stop.check(status("play", 120000, OLD), 0));
        assertEquals(-1, stop.check(status("pause", 121000, OLD), 1000));
        assertEquals(121000, stop.check(status("stop", 0, NEW), 30000));
        // once only
        assertEquals(-1, stop.check(status("stop", 0, NEW), 31000));
    }

    @Test
    public void aStopFromAControllerIsLeftAlone() {
        // chrober's #28 test: paused at 1:22, Stop from another controller, Play started at 0:00 before
        ReconnectStop stop = new ReconnectStop();
        stop.check(status("pause", 82000, OLD), 0);
        assertEquals(-1, stop.check(status("stop", 0, OLD), 20000));
    }

    @Test
    public void aStatusBetweenTheReconnectAndTheStopStillCounts() {
        ReconnectStop stop = new ReconnectStop();
        stop.check(status("pause", 82000, OLD), 0);
        // LMS can show the player paused and not connected, then paused on the new connection, before its stop
        stop.check(status("pause", 82000, null), 10000);
        stop.check(status("pause", 82000, NEW), 20000);
        assertEquals(82000, stop.check(status("stop", 0, NEW), 20200));
    }

    @Test
    public void aPlayerThatReconnectedAndStayedPausedTakesTheNewConnection() {
        // chrober's WiFi test: the player stayed paused after reconnecting; a later Stop is a controller's
        ReconnectStop stop = new ReconnectStop();
        stop.check(status("pause", 82000, OLD), 0);
        stop.check(status("pause", 82000, NEW), 20000);
        stop.check(status("pause", 82000, NEW), 20000 + ReconnectStop.NEW_CONNECTION_MS);
        assertEquals(-1, stop.check(status("stop", 0, NEW), 20000 + ReconnectStop.NEW_CONNECTION_MS));
    }

    @Test
    public void otherTracksPlayingAndShortPausesAreLeftAlone() {
        ReconnectStop stop = new ReconnectStop();
        // paused at the very start
        stop.check(status("pause", 1000, OLD), 0);
        assertEquals(-1, stop.check(status("stop", 0, NEW), 1000));
        // played again before the stop
        stop.check(status("pause", 82000, OLD), 0);
        stop.check(status("play", 82000, OLD), 1000);
        assertEquals(-1, stop.check(status("stop", 0, NEW), 2000));
        // another track
        stop.check(status("pause", 82000, OLD), 0);
        PlayerStatus other = status("stop", 0, NEW);
        other.playlistIndex = 19;
        other.trackId = 7;
        assertEquals(-1, stop.check(other, 1000));
        // stopped while LMS doesn't list it as connected
        stop.check(status("pause", 82000, OLD), 0);
        assertEquals(-1, stop.check(status("stop", 0, null), 1000));
    }
}
