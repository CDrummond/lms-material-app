// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;



import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;
import android.os.Handler;
import android.os.Looper;
import com.craigd.lmsmaterial.app.cometd.PlayerStatus;
import java.time.Duration;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class AndroidAutoAudibleTest {
    private static class Host implements AndroidAutoAudible.Host {
        int reads, refreshes;
        public String activePlayer() { return "phone"; }
        public void requestStatus(String player) { reads++; }
        public void refreshNowPlaying() { refreshes++; }
    }

    private static PlayerStatus playing(long time) {
        PlayerStatus status = new PlayerStatus();
        status.id = "phone"; status.mode = "play"; status.isPlaying = true;
        status.trackId = 42; status.time = time; status.duration = 200000;
        return status;
    }

    @Test public void readsEverySecondUntilThePositionMoves() {
        Host host = new Host();
        AndroidAutoAudible audible = new AndroidAutoAudible(new Handler(Looper.getMainLooper()), host);
        audible.start("phone", true);
        assertTrue(audible.active("phone"));
        assertEquals(1, host.refreshes);
        audible.status(playing(13000));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
        assertEquals(3, host.reads);
        audible.status(playing(15000)); // moved 2 s in 3 s: heard
        assertFalse(audible.active("phone"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertEquals(3, host.reads);
        assertEquals(2, host.refreshes); // Now Playing shows LMS's state again
    }

    @Test public void givesUpAfterItsLimit() {
        Host host = new Host();
        AndroidAutoAudible audible = new AndroidAutoAudible(new Handler(Looper.getMainLooper()), host);
        audible.start("phone", false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AudibleCheck.MAX_MS + 1000));
        assertFalse(audible.active("phone"));
        int reads = host.reads;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        assertEquals(reads, host.reads);
    }

    @Test public void stopEndsTheReads() {
        Host host = new Host();
        AndroidAutoAudible audible = new AndroidAutoAudible(new Handler(Looper.getMainLooper()), host);
        audible.start("phone", true);
        audible.stop(); // e.g. a pause sent from here
        assertFalse(audible.active("phone"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        assertEquals(0, host.reads);
    }
}
