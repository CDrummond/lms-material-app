// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;

import com.craigd.lmsmaterial.app.SettingsActivity;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import com.craigd.lmsmaterial.app.cometd.PlayerStatus;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.LooperMode;
import java.time.Duration;
import java.util.ArrayDeque;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class AndroidAutoResumeControllerTest {
    private static class Host implements AndroidAutoResumeController.Host {
        final SharedPreferences prefs = RuntimeEnvironment.getApplication().getSharedPreferences("resume-test", Context.MODE_PRIVATE);
        final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        final PlayerStatus status = new PlayerStatus();
        boolean connected = true;
        boolean projectionConfirmed = true;
        boolean statusUnavailable;
        String mode = "stop";
        int cancelled, resumed, played, statusRequests;
        Host() { prefs.edit().clear().putBoolean(SettingsActivity.RESUME_ON_CONNECT_PREF_KEY, true)
                .putString("auto_resume_state", "phone|42|3|65000").commit();
            status.id = "phone"; status.powered = true; status.playlistIndex = 3; }
        public SharedPreferences preferences() { return prefs; }
        public boolean carConnected() { return connected; }
        public boolean carStateKnown() { return true; }
        public boolean carStateConnected() { return projectionConfirmed; }
        public PlayerStatus lastStatus() { return status; }
        public String activePlayer() { return "phone"; }
        public int cancelCount() { return cancelled; }
        public void execute(Runnable job) { jobs.add(job); }
        public JSONObject readStatus(String player) throws Exception {
            return statusUnavailable ? null : new JSONObject("{\"result\":{\"mode\":\"" + mode + "\",\"time\":65,\"playlist_cur_index\":3," + (null==statusIp ? "" : "\"player_ip\":\"" + statusIp + "\",") + "\"playlist_loop\":[{\"id\":42}]}}");
        }
        public void resume(CarResume state, boolean playing) { resumed++; }
        public void playCurrent() { played++; }
        public void requestStatus(String player) { statusRequests++; }
        String statusIp;
        java.util.Set<String> addresses = new java.util.HashSet<>();
        int audibleChecks;
        public String localPlayerId() { return "phone"; }
        public java.util.Set<String> localAddresses() { return addresses; }
        public void startAudibleCheck(String player, boolean played) { audibleChecks++; }
        public void stopAudibleCheck() { }
        void next() { jobs.remove().run(); shadowOf(Looper.getMainLooper()).idle(); }
    }

    @Test public void disconnectSavesPlayingStateOnExecutor() {
        Host host = new Host();
        host.mode = "play";
        host.prefs.edit().remove("auto_resume_state").commit();
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.save("phone", host.status, 0, -1);
        assertFalse(host.prefs.contains("auto_resume_state"));
        host.next();
        assertEquals("phone|42|3|65000", host.prefs.getString("auto_resume_state", null));
    }

    @Test public void disconnectClearsStateWhenStopped() {
        Host host = new Host();
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.save("phone", host.status, -1, -1);
        host.next();
        assertFalse(host.prefs.contains("auto_resume_state"));
    }

    @Test public void reconnectWaitsForPendingDisconnectSave() {
        Host host = new Host();
        host.mode = "play";
        host.prefs.edit().remove("auto_resume_state").commit();
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.save("phone", host.status, 0, -1);
        controller.load();
        host.next(); // Save runs before the queued load.
        host.next(); // Load schedules a status check.
        host.next();
        assertEquals(1, host.resumed);
        assertFalse(host.prefs.contains("auto_resume_state"));
    }

    @Test public void disconnectDoesNotSaveStateAfterUserPause() {
        Host host = new Host();
        host.mode = "pause";
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.save("phone", host.status, 100, 100);
        host.next();
        assertFalse(host.prefs.contains("auto_resume_state"));
    }

    @Test public void disconnectedDuringStatusReadKeepsSavedState() {
        Host host = new Host();
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.load(); host.next();
        host.connected = false; host.next();
        assertEquals(0, host.resumed);
        assertEquals("phone|42|3|65000", host.prefs.getString("auto_resume_state", null));
    }

    @Test public void pauseDuringStatusReadCancelsResume() {
        Host host = new Host();
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.load(); host.next();
        host.cancelled++; host.next();
        assertEquals(0, host.resumed);
        assertFalse(host.prefs.contains("auto_resume_state"));
    }

    @Test public void unchangedTrackResumesOnceAndClearsSavedState() {
        Host host = new Host();
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.load(); host.next(); host.next();
        assertEquals(1, host.resumed);
        assertFalse(host.prefs.contains("auto_resume_state"));
    }

    @Test public void waitsForConfirmedCarConnection() {
        Host host = new Host();
        host.projectionConfirmed = false;
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.load(); host.next();
        assertTrue(host.jobs.isEmpty());
        host.projectionConfirmed = true;
        controller.status(host.status);
        host.next();
        assertEquals(1, host.resumed);
    }

    @Test public void manualPlayDuringFailedStatusReadStillPlays() {
        Host host = new Host();
        host.statusUnavailable = true;
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.load(); host.next();
        controller.check(true);
        host.next();
        assertEquals(0, host.resumed);
        assertEquals(1, host.played);
        assertTrue(host.prefs.contains("auto_resume_state"));
    }

    @Test public void resumeWaitsForThePlayerToReconnectAfterANetworkChange() {
        Host host = new Host();
        host.status.ipPort = "192.168.1.30:52246";
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.networkChanged(host.status);
        controller.load(); host.next(); // status check: still on the old connection, waits
        assertTrue(host.jobs.isEmpty());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertEquals(1, host.statusRequests);
        host.status.ipPort = "192.0.0.8:40000";
        controller.status(host.status);
        host.next();
        assertEquals(1, host.resumed);
    }

    @Test public void pauseDuringTheReconnectWaitCancelsTheResume() {
        Host host = new Host();
        host.status.ipPort = "192.168.1.30:52246";
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.networkChanged(host.status);
        controller.load(); host.next(); // waits for the reconnect
        assertTrue(host.jobs.isEmpty());
        host.cancelled++;                 // Pause
        host.status.ipPort = "192.0.0.8:40000";
        controller.status(host.status);   // reconnected
        host.next();
        assertEquals(0, host.resumed);
        assertFalse(host.prefs.contains("auto_resume_state"));
    }

    @Test public void pauseDuringTheStaleConnectionWaitCancelsTheResume() {
        Host host = new Host();
        host.prefs.edit().putString(AndroidAutoResumeController.PHONE_IP_PREF_KEY, "192.168.1.30").commit();
        host.addresses.add("192.0.0.8");
        host.statusIp = "192.168.1.30:52246";
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.load(); host.next();
        host.next(); // status read: stale connection, waits
        assertTrue(host.jobs.isEmpty());
        host.cancelled++;                 // Pause
        host.status.ipPort = "192.0.0.8:40000";
        host.statusIp = host.status.ipPort;
        controller.status(host.status);   // reconnected
        host.next();
        assertEquals(0, host.resumed);
        assertFalse(host.prefs.contains("auto_resume_state"));
    }

    @Test public void playAfterAPauseDuringTheReconnectWaitStillResumes() {
        Host host = new Host();
        host.status.ipPort = "192.168.1.30:52246";
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.networkChanged(host.status);
        controller.load(); host.next();
        host.cancelled++;                 // Pause
        controller.check(true);           // then a play from the car
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(PlayerReconnectWait.WAIT_MS / 1000));
        host.next();
        assertEquals(1, host.resumed);
    }

    @Test public void playWaitingForTheReconnectResumesWhenTheWaitIsOver() {
        Host host = new Host();
        host.status.ipPort = "192.168.1.30:52246";
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.networkChanged(host.status);
        controller.load(); host.next();
        controller.check(true); // Android Auto's play at connect
        assertTrue(host.jobs.isEmpty());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(PlayerReconnectWait.WAIT_MS / 1000));
        host.next();
        assertEquals(1, host.resumed);
    }

    @Test public void anotherPlayersNetworkChangeDoesNotDelayTheResume() {
        Host host = new Host();
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.networkChanged(null);
        controller.load(); host.next();
        host.next();
        assertEquals(1, host.resumed);
    }

    @Test public void resumeWaitsOutAConnectionAtAnAddressThePhoneNoLongerHas() {
        Host host = new Host();
        host.prefs.edit().putString(AndroidAutoResumeController.PHONE_IP_PREF_KEY, "192.168.1.30").commit();          // LMS saw the player at home
        host.addresses.add("192.0.0.8");          // now on mobile data
        host.statusIp = "192.168.1.30:52246";     // LMS still shows the home connection
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.load(); host.next();
        host.next(); // status read: stale connection, waits
        assertEquals(0, host.resumed);
        assertEquals(1, host.audibleChecks);
        assertTrue(host.jobs.isEmpty());
        host.status.ipPort = "192.0.0.8:40000";   // reconnected
        host.statusIp = host.status.ipPort;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertEquals(1, host.statusRequests);
        controller.status(host.status);           // the status read shows the new connection
        host.next();
        assertEquals(1, host.resumed);
    }

    @Test public void aStaleConnectionTheWaitGaveUpOnIsNotWaitedForAgain() {
        Host host = new Host();
        host.prefs.edit().putString(AndroidAutoResumeController.PHONE_IP_PREF_KEY, "192.168.1.30").commit();
        host.addresses.add("192.0.0.8");
        host.statusIp = "192.168.1.30:52246";
        host.status.ipPort = host.statusIp;
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        controller.load(); host.next();
        host.next();
        assertEquals(0, host.resumed);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(PlayerReconnectWait.WAIT_MS / 1000));
        host.next(); // the wait is over: resumes anyway
        assertEquals(1, host.resumed);
    }

    @Test public void remembersThePhonesAddressOnlyForItsOwnPlayerAtItsOwnAddress() {
        Host host = new Host();
        host.addresses.add("192.168.1.30");
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        PlayerStatus other = new PlayerStatus();
        other.id = "other"; other.ipPort = "192.168.1.30:40000";
        controller.statusSeen(other);
        assertFalse(host.prefs.contains(AndroidAutoResumeController.PHONE_IP_PREF_KEY));
        host.status.ipPort = "192.168.1.8:40000"; // through the VPN: the server's address, never the phone's
        controller.statusSeen(host.status);
        assertFalse(host.prefs.contains(AndroidAutoResumeController.PHONE_IP_PREF_KEY));
        host.status.ipPort = "192.168.1.30:52246";
        controller.statusSeen(host.status);
        assertEquals("192.168.1.30", host.prefs.getString(AndroidAutoResumeController.PHONE_IP_PREF_KEY, null));
    }

    @Test public void anAddressThePhoneDidNotHaveYetIsCheckedAgain() {
        Host host = new Host();
        AndroidAutoResumeController controller = new AndroidAutoResumeController(new Handler(Looper.getMainLooper()), host);
        host.status.ipPort = "192.168.1.30:52246";
        controller.statusSeen(host.status);   // before the phone lists its new address
        assertFalse(host.prefs.contains(AndroidAutoResumeController.PHONE_IP_PREF_KEY));
        host.addresses.add("192.168.1.30");
        host.status.ipPort = "192.168.1.30:52247";
        controller.statusSeen(host.status);   // same address, now the phone's
        assertEquals("192.168.1.30", host.prefs.getString(AndroidAutoResumeController.PHONE_IP_PREF_KEY, null));
    }
}
