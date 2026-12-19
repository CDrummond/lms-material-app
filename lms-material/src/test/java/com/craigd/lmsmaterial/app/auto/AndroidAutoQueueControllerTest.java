// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;

import com.craigd.lmsmaterial.app.R;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.support.v4.media.session.MediaSessionCompat;
import com.craigd.lmsmaterial.app.cometd.PlayerStatus;
import java.util.ArrayList;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.LooperMode;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class AndroidAutoQueueControllerTest {
    private static class Host implements AndroidAutoQueueController.Host {
        final MediaSessionCompat session = mock(MediaSessionCompat.class);
        PlayerStatus status = new PlayerStatus();
        String player = "phone";
        Runnable pending;
        public PlayerStatus status() { return status; }
        public String activePlayer() { return player; }
        public MediaSessionCompat session() { return session; }
        public void execute(Runnable job) { pending = job; }
        public void load(AndroidAutoQueue.Result result, String id, int current) {
            result.items = new ArrayList<>(); result.total = 0;
        }
    }

    @Test public void queueFromPreviousPlayerIsNotPublished() {
        Host host = new Host();
        host.status.id = "phone"; host.status.playlistIndex = 0;
        Context context = RuntimeEnvironment.getApplication();
        AndroidAutoQueueController queue = new AndroidAutoQueueController(context, new Handler(Looper.getMainLooper()), host);
        queue.update();
        assertNotNull(host.pending);
        host.player = "remote";
        host.pending.run();
        shadowOf(Looper.getMainLooper()).idle();
        verify(host.session, never()).setQueue(any());
    }

    @Test public void publishesOnlyOnceWhenQueueHasNotChanged() {
        Host host = new Host();
        host.status.id = "phone"; host.status.playlistIndex = 0;
        Context context = mock(Context.class);
        when(context.getString(R.string.queue)).thenReturn("Queue");
        AndroidAutoQueueController queue = new AndroidAutoQueueController(context, new Handler(Looper.getMainLooper()), host);
        queue.update(); host.pending.run(); shadowOf(Looper.getMainLooper()).idle();
        queue.update();
        verify(host.session, times(1)).setQueue(any());
    }
}
