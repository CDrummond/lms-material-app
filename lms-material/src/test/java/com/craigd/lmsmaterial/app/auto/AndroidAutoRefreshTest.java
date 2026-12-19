// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;



import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;
import android.os.Handler;
import android.os.Looper;
import com.craigd.lmsmaterial.app.cometd.PlayerStatus;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class AndroidAutoRefreshTest {
    private static class Host implements AndroidAutoRefresh.Host {
        boolean connected = true;
        int statusChecks, rediscoverChecks, skipped;
        final List<String> reasons = new ArrayList<>();
        final List<Long> seeks = new ArrayList<>();
        public boolean carConnected() { return connected; }
        public void refreshStatus() { statusChecks++; }
        public void refreshRediscover() { rediscoverChecks++; }
        public String activePlayer() { return "phone"; }
        public void requestStatus(String reason) { reasons.add(reason); }
        public void skipTrack() { skipped++; }
        public void seek(long ms) { seeks.add(ms); }
    }

    @Test public void statusIsRefreshedOnlyAfterItBecomesStale() {
        Host host = new Host();
        AndroidAutoRefresh refresh = new AndroidAutoRefresh(new Handler(Looper.getMainLooper()), host);
        refresh.statusReceived();
        refresh.startStatus();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(14));
        assertEquals(0, host.statusChecks);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertEquals(1, host.statusChecks);
        host.connected = false;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20));
        assertEquals(1, host.statusChecks);
    }

    @Test public void rediscoverIsCheckedPeriodicallyOnlyWhileConnected() {
        Host host = new Host();
        AndroidAutoRefresh refresh = new AndroidAutoRefresh(new Handler(Looper.getMainLooper()), host);
        refresh.scheduleRediscover();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(10));
        assertEquals(1, host.rediscoverChecks);
        host.connected = false;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(10));
        assertEquals(1, host.rediscoverChecks);
    }

    @Test public void playerResumeSchedulesTwoStatusReadsWithoutDuplicatingThem() {
        Host host = new Host();
        AndroidAutoRefresh refresh = new AndroidAutoRefresh(new Handler(Looper.getMainLooper()), host);
        PlayerStatus status = new PlayerStatus();
        status.id = "phone"; status.isPlaying = true; status.duration = 60000; status.time = 1000;
        refresh.statusChanged(status);
        refresh.statusChanged(status);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4));
        assertEquals(2, host.reasons.size());
        assertEquals("resumed", host.reasons.get(0));
        assertEquals("resumed", host.reasons.get(1));
    }

    @Test public void pauseCancelsTheScheduledTrackEndRead() {
        Host host = new Host();
        AndroidAutoRefresh refresh = new AndroidAutoRefresh(new Handler(Looper.getMainLooper()), host);
        PlayerStatus status = new PlayerStatus();
        status.id = "phone"; status.isPlaying = true; status.duration = 60000; status.time = 1000;
        refresh.statusChanged(status);
        status.isPlaying = false;
        refresh.statusChanged(status);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(70));
        assertEquals(false, host.reasons.contains("track should have ended"));
    }

    @Test public void stuckLibraryTrackIsSkippedOnceWhileCarIsConnected() {
        Host host = new Host();
        AndroidAutoRefresh refresh = new AndroidAutoRefresh(new Handler(Looper.getMainLooper()), host);
        PlayerStatus status = new PlayerStatus();
        status.id = "phone"; status.isPlaying = true; status.duration = 60000; status.time = 60000;
        status.trackId = 42; status.playlistIndex = 3;
        refresh.statusChanged(status);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(60));
        refresh.statusChanged(status);
        refresh.statusChanged(status);
        assertEquals(1, host.skipped);
    }

    @Test public void stalledLibraryTrackIsSoughtOnceFromReadsOnly() {
        Host host = new Host();
        AndroidAutoRefresh refresh = new AndroidAutoRefresh(new Handler(Looper.getMainLooper()), host);
        PlayerStatus status = new PlayerStatus();
        status.id = "phone"; status.isPlaying = true; status.duration = 180000; status.time = 134000;
        status.trackId = 42; status.playlistIndex = 3;
        refresh.statusChanged(status);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(15));
        status.pushed = true; // pushes don't count
        refresh.statusChanged(status);
        assertEquals(0, host.seeks.size());
        status.pushed = false;
        refresh.statusChanged(status);
        refresh.statusChanged(status);
        assertEquals(1, host.seeks.size());
        assertEquals(134000L, (long) host.seeks.get(0));
    }
}
