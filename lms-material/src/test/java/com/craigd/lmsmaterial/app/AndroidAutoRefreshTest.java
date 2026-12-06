// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;
import android.os.Handler;
import android.os.Looper;
import java.time.Duration;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class AndroidAutoRefreshTest {
    private static class Host implements AndroidAutoRefresh.Host {
        boolean connected = true;
        int statusChecks, rediscoverChecks;
        public boolean carConnected() { return connected; }
        public void refreshStatus() { statusChecks++; }
        public void refreshRediscover() { rediscoverChecks++; }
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
}
