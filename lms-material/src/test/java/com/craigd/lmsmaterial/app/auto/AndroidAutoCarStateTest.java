// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;



import static org.junit.Assert.*;
import com.craigd.lmsmaterial.app.cometd.PlayerStatus;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class AndroidAutoCarStateTest {
    @Test public void capturesPlayingTrackAndPosition() throws Exception {
        JSONObject response = new JSONObject("{\"result\":{\"mode\":\"play\",\"playlist_cur_index\":3,\"time\":65.5,\"playlist_loop\":[{\"id\":42}]}}");
        CarResume state = AndroidAutoCarState.read("player", null, 0, -1, () -> response);
        assertNotNull(state);
        assertEquals("player", state.player);
        assertEquals(42, state.trackId);
        assertEquals(3, state.index);
        assertEquals(65500, state.time);
    }

    @Test public void userPauseIsNotSavedForAutomaticResume() throws Exception {
        JSONObject response = new JSONObject("{\"result\":{\"mode\":\"pause\",\"playlist_cur_index\":3,\"time\":65,\"playlist_loop\":[{\"id\":42}]}}");
        assertNull(AndroidAutoCarState.read("player", null, 1000, 1000, () -> response));
    }

    @Test public void unavailableServerAndNoStatusDoesNotInventPosition() {
        assertNull(AndroidAutoCarState.read("player", null, -1, -1, () -> { throw new Exception("offline"); }));
    }

    @Test public void unavailableServerUsesRecentPausedStatus() {
        PlayerStatus status = new PlayerStatus();
        status.id = "player";
        status.mode = "pause";
        status.trackId = 42;
        status.playlistIndex = 3;
        status.time = 65000;
        CarResume state = AndroidAutoCarState.read("player", status, 1000, -1, () -> { throw new Exception("offline"); });
        assertNotNull(state);
        assertEquals(42, state.trackId);
        assertEquals(65000, state.time);
    }

    @Test public void resumeCheckTreatsStoppedPlayerAsBeingAtStart() throws Exception {
        JSONObject response = new JSONObject("{\"result\":{\"mode\":\"stop\",\"playlist_cur_index\":3,\"time\":65,\"playlist_loop\":[{\"id\":42}]}}");
        AndroidAutoCarState.Snapshot snapshot = AndroidAutoCarState.snapshot(() -> response);
        assertTrue(snapshot.ok);
        assertFalse(snapshot.playing);
        assertEquals(3, snapshot.index);
        assertEquals(42, snapshot.trackId);
        assertEquals(0, snapshot.time);
    }

    @Test public void failedResumeCheckIsNotTreatedAsValidState() {
        AndroidAutoCarState.Snapshot snapshot = AndroidAutoCarState.snapshot(() -> { throw new Exception("offline"); });
        assertFalse(snapshot.ok);
    }
}
