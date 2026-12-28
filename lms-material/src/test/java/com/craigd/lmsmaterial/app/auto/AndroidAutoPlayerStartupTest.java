// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;



import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.os.Handler;
import android.os.Looper;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class AndroidAutoPlayerStartupTest {
    private static class Host implements AndroidAutoPlayerStartup.Host {
        final PlayerAvailability.Player remote = new PlayerAvailability.Player("remote", "Kitchen", true, "192.0.2.2");
        final PlayerAvailability.Player local = new PlayerAvailability.Player("local", "Phone", true, "192.0.2.1");
        List<PlayerAvailability.Player> players = Collections.singletonList(remote);
        PlayerAvailability.Player selected;
        int checks, unavailable;
        boolean switchedOn;
        String defaultName = "Phone";
        public void execute(Runnable job) { job.run(); }
        public List<PlayerAvailability.Player> fetchPlayers() { checks++; return players; }
        public String defaultPlayer() { return defaultName; }
        public String activePlayer() { return "remote"; }
        public String localPlayerId() { return "local"; }
        public Set<String> localAddresses() { return Collections.singleton("192.0.2.1"); }
        public boolean playerStarted() { return true; }
        public boolean hasPlayerApp() { return true; }
        public void usePlayer(PlayerAvailability.Player player, boolean switchOn) { selected=player; switchedOn=switchOn; }
        public void noPlayer() { unavailable++; }
    }

    @Test public void waitsForPhonePlayerThenSelectsIt() {
        Host host = new Host();
        AndroidAutoPlayerStartup startup = new AndroidAutoPlayerStartup(new Handler(Looper.getMainLooper()), host);
        startup.start(android.os.SystemClock.elapsedRealtime());
        shadowOf(Looper.getMainLooper()).idle();
        assertNull(host.selected);
        host.players = Arrays.asList(host.remote, host.local);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertSame(host.local, host.selected);
        assertTrue(host.switchedOn);
    }

    @Test public void afterDeadlineKeepsAvailableRemotePlayer() {
        Host host = new Host();
        AndroidAutoPlayerStartup startup = new AndroidAutoPlayerStartup(new Handler(Looper.getMainLooper()), host);
        startup.start(android.os.SystemClock.elapsedRealtime());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(21));
        assertSame(host.remote, host.selected);
        assertFalse(host.switchedOn);
    }

    @Test public void stopCancelsPendingStartupChecks() {
        Host host = new Host();
        AndroidAutoPlayerStartup startup = new AndroidAutoPlayerStartup(new Handler(Looper.getMainLooper()), host);
        startup.start(android.os.SystemClock.elapsedRealtime());
        shadowOf(Looper.getMainLooper()).idle();
        int count = host.checks;
        startup.stop();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
        assertEquals(count, host.checks);
        assertNull(host.selected);
    }

    @Test public void connectedDefaultRemoteDoesNotWaitForLocalPlayer() {
        Host host = new Host();
        host.defaultName = "Kitchen";
        AndroidAutoPlayerStartup startup = new AndroidAutoPlayerStartup(new Handler(Looper.getMainLooper()), host);
        startup.start(android.os.SystemClock.elapsedRealtime());
        shadowOf(Looper.getMainLooper()).idle();
        assertSame(host.remote, host.selected);
        assertFalse(host.switchedOn);
        assertEquals(1, host.checks);
    }

    @Test public void noConnectedPlayerFallsBackToAvailabilityCheckAfterDeadline() {
        Host host = new Host();
        host.players = Collections.emptyList();
        AndroidAutoPlayerStartup startup = new AndroidAutoPlayerStartup(new Handler(Looper.getMainLooper()), host);
        startup.start(android.os.SystemClock.elapsedRealtime());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(21));
        assertNull(host.selected);
        assertEquals(1, host.unavailable);
    }
}
