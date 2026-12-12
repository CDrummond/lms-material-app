// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;



import com.craigd.lmsmaterial.app.cometd.PlayerStatus;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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

    private static Set<String> addresses(String... a) {
        return new HashSet<>(Arrays.asList(a));
    }

    @Test
    public void aConnectionAtAnAddressThePhoneNoLongerHasIsStale() {
        // off home WiFi, on mobile data (CLAT 192.0.0.8) + VPN
        Set<String> mobile = addresses("192.0.0.8", "10.8.0.6");
        assertTrue(PlayerReconnectWait.isStale(HOME, "192.168.1.30", mobile));
        // still on home WiFi
        assertFalse(PlayerReconnectWait.isStale(HOME, "192.168.1.30", addresses("192.168.1.30")));
        // through the VPN LMS sees the server's own address: never the phone's
        assertFalse(PlayerReconnectWait.isStale(VPN, "192.168.1.30", mobile));
        // a container network or router in front of LMS: the phone was never seen at its own address
        assertFalse(PlayerReconnectWait.isStale("172.17.0.1:40000", null, mobile));
        assertFalse(PlayerReconnectWait.isStale(null, "192.168.1.30", mobile));
        assertEquals("192.168.1.30", PlayerReconnectWait.host(HOME));
    }

    @Test
    public void waitsOutAStaleConnectionWithoutANetworkChange() {
        // resume check at 51.5 s shows the dead connection, LMS shows the new one at 55.1 s
        PlayerReconnectWait wait = new PlayerReconnectWait();
        assertEquals(0, wait.remaining("phone", HOME, 51500)); // no network change seen
        assertTrue(wait.staleConnection("phone", HOME, 51500));
        assertEquals(PlayerReconnectWait.WAIT_MS, wait.remaining("phone", HOME, 51500));
        assertTrue(wait.waitingFor("phone", 53500));
        assertEquals(PlayerReconnectWait.WAIT_MS - 2000, wait.remaining("phone", null, 53500));
        // another check of the same connection during the wait doesn't restart it
        assertTrue(wait.staleConnection("phone", HOME, 54000));
        assertEquals(PlayerReconnectWait.WAIT_MS - 2500, wait.remaining("phone", HOME, 54000));
        assertEquals(0, wait.remaining("phone", VPN, 55100));
        assertTrue(wait.reconnected());
    }

    @Test
    public void doesntWaitTwiceForAConnectionItGaveUpOn() {
        PlayerReconnectWait wait = new PlayerReconnectWait();
        assertTrue(wait.staleConnection("phone", HOME, 1000));
        assertEquals(0, wait.remaining("phone", HOME, 1000 + PlayerReconnectWait.WAIT_MS));
        assertFalse(wait.reconnected());
        assertFalse(wait.staleConnection("phone", HOME, 1100 + PlayerReconnectWait.WAIT_MS));
        assertEquals(0, wait.remaining("phone", HOME, 1100 + PlayerReconnectWait.WAIT_MS));
        // a later dead connection is waited for again
        assertTrue(wait.staleConnection("phone", "192.168.1.30:60000", 100000));
    }
}
