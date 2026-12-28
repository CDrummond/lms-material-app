// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app;

import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import android.content.SharedPreferences;
import android.support.v4.media.session.MediaSessionCompat;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class ControlServiceMediaCallbackTest {
    private ControlService service;
    private MediaSessionCompat.Callback callback;
    private JsonRpc rpc;
    private String previousPlayer;

    @Before public void setUp() throws Exception {
        previousPlayer = MainActivity.activePlayer;
        MainActivity.activePlayer = "phone";
        service = Robolectric.buildService(ControlService.class).get();
        rpc = mock(JsonRpc.class);
        setField("rpc", rpc);
        setField("prefs", mock(SharedPreferences.class));
        Method getCallback = ControlService.class.getDeclaredMethod("getMediaSessionCallback");
        getCallback.setAccessible(true);
        callback = (MediaSessionCompat.Callback) getCallback.invoke(service);
    }

    private void setField(String name, Object value) throws Exception {
        Field field = ControlService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(service, value);
    }

    @After public void tearDown() {
        MainActivity.activePlayer = previousPlayer;
    }

    @Test public void playAndPauseSendCommandsToSelectedPlayer() {
        callback.onPlay(); callback.onPause();
        verify(rpc).sendMessage(eq("phone"), aryEq(new String[]{"play"}));
        verify(rpc).sendMessage(eq("phone"), aryEq(new String[]{"pause", "1"}));
    }

    @Test public void queueSelectionUsesLmsPlaylistIndex() {
        callback.onSkipToQueueItem(7);
        verify(rpc).sendMessage(eq("phone"), aryEq(new String[]{"playlist", "index", "7"}));
    }

    @Test public void emptySearchUsesSharedPlayerPlayPath() {
        callback.onPlayFromSearch("", null);
        verify(rpc).sendMessage(eq("phone"), aryEq(new String[]{"play"}));
    }
}
