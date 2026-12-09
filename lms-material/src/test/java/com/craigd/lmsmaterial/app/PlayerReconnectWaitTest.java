// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app;

import com.craigd.lmsmaterial.app.cometd.PlayerStatus;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PlayerReconnectWaitTest {
    private static final String HOME = "192.168.1.30:52246";
    private static final String VPN = "192.168.1.8:52704";

    private static PlayerStatus status(String id, String ipPort) {
        PlayerStatus s = new PlayerStatus();
        s.id = id;
        s.mode = "pause";
        s.powered = true;
        s.ipPort = ipPort;
        return s;
    }

    @Test
    public void waitsUntilThePlayerIsOnANewConnection() {
        // as seen in a car: WiFi changes at 0 s, 0.6 s and 7.5 s, resume at 10.4 s, LMS showed the new
        // connection at 14.6 s
        PlayerReconnectWait wait = new PlayerReconnectWait();
        wait.networkChanged(status("phone", HOME), 0);
        wait.networkChanged(null, 600);
        wait.networkChanged(status("phone", HOME), 7500);
        assertEquals(PlayerReconnectWait.WAIT_MS - 2900, wait.remaining("phone", HOME, 10400));
        assertEquals(PlayerReconnectWait.WAIT_MS - 5000, wait.remaining("phone", null, 12500));
        assertEquals(0, wait.remaining("phone", VPN, 14600));
        assertEquals(true, wait.reconnected());
        // done: the old connection showing again doesn't start another wait
        assertEquals(0, wait.remaining("phone", HOME, 15000));
    }

    @Test
    public void givesUpAfterTheWait() {
        PlayerReconnectWait wait = new PlayerReconnectWait();
        wait.networkChanged(status("phone", HOME), 1000);
        assertEquals(1, wait.remaining("phone", HOME, 1000 + PlayerReconnectWait.WAIT_MS - 1));
        assertEquals(0, wait.remaining("phone", HOME, 1000 + PlayerReconnectWait.WAIT_MS));
        assertEquals(false, wait.reconnected());
    }

    @Test
    public void otherPlayersAndUnknownConnectionsDontWait() {
        PlayerReconnectWait wait = new PlayerReconnectWait();
        assertEquals(0, wait.remaining("phone", HOME, 5000)); // no network change
        wait.networkChanged(status("phone", HOME), 6000);
        assertEquals(0, wait.remaining("htpc", "192.168.1.8:40000", 7000));
        wait.networkChanged(null, 30000); // no status known before this change
        assertEquals(0, wait.remaining("phone", HOME, 31000));
    }

    @Test
    public void aLaterChangeStartsAnewFromTheCurrentConnection() {
        PlayerReconnectWait wait = new PlayerReconnectWait();
        wait.networkChanged(status("phone", HOME), 0);
        assertEquals(0, wait.remaining("phone", VPN, 3000));
        wait.networkChanged(status("phone", VPN), 60000);
        assertEquals(PlayerReconnectWait.WAIT_MS - 1000, wait.remaining("phone", VPN, 61000));
    }
}
