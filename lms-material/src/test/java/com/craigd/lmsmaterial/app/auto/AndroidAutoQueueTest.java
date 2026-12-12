// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;

import com.craigd.lmsmaterial.app.JsonRpc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import android.content.Context;
import android.support.v4.media.session.MediaSessionCompat;
import org.robolectric.RuntimeEnvironment;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
public class AndroidAutoQueueTest {
    @Test public void queueUsesServerIndexAndRemoteTitle() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        JsonRpc rpc = mock(JsonRpc.class);
        JSONObject response = new JSONObject("{\"result\":{\"playlist_tracks\":1000,\"playlist_loop\":[{\"playlist index\":7,\"title\":\"http://radio\",\"remote_title\":\"Station\",\"artist\":\"Artist\"},{\"title\":\"Song\"}]}}");
        when(rpc.sendMessageSync(anyString(), any(String[].class), anyInt())).thenReturn(response);
        AndroidAutoQueue.Result loaded = new AndroidAutoQueue.Result(null, 0, 5);
        AndroidAutoQueue.load(loaded, context, rpc, "player", 15);
        List<MediaSessionCompat.QueueItem> items = loaded.items;
        assertEquals(7, items.get(0).getQueueId());
        assertEquals("queue/7", items.get(0).getDescription().getMediaId());
        assertEquals("Station", items.get(0).getDescription().getTitle().toString());
        assertEquals("Artist", items.get(0).getDescription().getSubtitle().toString());
        assertEquals(6, items.get(1).getQueueId());
        assertEquals("Song", items.get(1).getDescription().getTitle().toString());
    }

    @Test public void preservesItemsDecodedBeforeMalformedEntry() throws Exception {
        JsonRpc rpc = mock(JsonRpc.class);
        JSONObject response = new JSONObject("{\"result\":{\"playlist_tracks\":2,\"playlist_loop\":[{\"title\":\"First\"},null]}}");
        when(rpc.sendMessageSync(anyString(), any(String[].class), anyInt())).thenReturn(response);
        AndroidAutoQueue.Result loaded = new AndroidAutoQueue.Result(null, 0, 0);
        try {
            AndroidAutoQueue.load(loaded, RuntimeEnvironment.getApplication(), rpc, "player", 0);
            fail("Expected a malformed queue entry");
        } catch (org.json.JSONException expected) {
            assertEquals(2, loaded.total);
            assertEquals(1, loaded.items.size());
            assertEquals("First", loaded.items.get(0).getDescription().getTitle().toString());
        }
    }
}
