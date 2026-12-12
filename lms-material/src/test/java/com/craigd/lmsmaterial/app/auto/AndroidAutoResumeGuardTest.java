// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;



import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;
import android.os.Handler;
import android.os.Looper;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.LooperMode;
import java.time.Duration;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class AndroidAutoResumeGuardTest {
    private static class Host implements AndroidAutoResumeGuard.Host {
        int checks, pauses;
        String mode = "play";
        boolean connected;
        boolean deferResponse;
        AndroidAutoResumeGuard.ModeCallback pending;
        public boolean carConnected() { return connected; }
        public void readMode(String player, AndroidAutoResumeGuard.ModeCallback callback) {
            checks++;
            if (deferResponse) pending = callback;
            else callback.onMode(mode);
        }
        public void pause(String player) { pauses++; }
    }

    @Test public void observingStopCancelsPendingChecksForLaterPlay() {
        Host host = new Host();
        AndroidAutoResumeGuard guard = new AndroidAutoResumeGuard(new Handler(Looper.getMainLooper()), host);
        guard.start("player");
        guard.status("player", "stop");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(12));
        assertEquals(0, host.checks);
        assertEquals(0, host.pauses);
    }

    @Test public void pausedStatusEndsFurtherChecks() {
        Host host = new Host();
        AndroidAutoResumeGuard guard = new AndroidAutoResumeGuard(new Handler(Looper.getMainLooper()), host);
        guard.start("player");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertEquals(1, host.pauses);
        guard.status("player", "pause");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11));
        assertEquals(1, host.checks);
    }

    @Test public void userPlayCancelsAnInFlightStatusResponse() {
        Host host = new Host();
        host.deferResponse = true;
        AndroidAutoResumeGuard guard = new AndroidAutoResumeGuard(new Handler(Looper.getMainLooper()), host);
        guard.start("player");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        guard.cancel("playback started from here");
        host.pending.onMode("play");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, host.pauses);
    }

    @Test public void reconnectingToCarStopsChecks() {
        Host host = new Host();
        AndroidAutoResumeGuard guard = new AndroidAutoResumeGuard(new Handler(Looper.getMainLooper()), host);
        guard.start("player");
        host.connected = true;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(12));
        assertEquals(0, host.checks);
        assertEquals(0, host.pauses);
    }
}
