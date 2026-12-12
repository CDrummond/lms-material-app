// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;



import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static org.robolectric.Shadows.shadowOf;
import android.os.Handler;
import android.os.Looper;
import android.support.v4.media.MediaBrowserCompat;
import java.util.ArrayDeque;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class AndroidAutoBrowseCommandsTest {
    private static class Host implements AndroidAutoBrowseCommands.Host {
        final LmsBrowseHelper browse = mock(LmsBrowseHelper.class);
        final PlayRequests requests = new PlayRequests();
        final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        int selections, defaults, played;
        public LmsBrowseHelper browse() { return browse; }
        public void execute(Runnable task) { jobs.add(task); }
        public void selectionChanged(boolean player) { selections++; }
        public void clearResume(String reason) { }
        public PlayRequests.Request newPlayRequest() { return requests.next("phone"); }
        public boolean playWanted(PlayRequests.Request request) { return requests.isWanted(request, "phone"); }
        public void switchOnForPlay(PlayRequests.Request request, Runnable task) { task.run(); }
        public void playbackRequested() { played++; }
        public void refreshStatus() { }
        public void playDefault() { defaults++; }
        void next() { jobs.remove().run(); }
    }

    @Test public void selectingPlayerDoesNotStartPlayback() {
        Host host = new Host(); when(host.browse.selectMediaId("player/phone")).thenReturn(true);
        AndroidAutoBrowseCommands commands = new AndroidAutoBrowseCommands(new Handler(Looper.getMainLooper()), host);
        commands.playMediaId("player/phone"); host.next(); shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, host.selections); assertEquals(0, host.defaults);
        verify(host.browse, never()).playMediaId(anyString());
    }

    @Test public void pauseBeforeQueuedAddPreventsIt() {
        Host host = new Host();
        AndroidAutoBrowseCommands commands = new AndroidAutoBrowseCommands(new Handler(Looper.getMainLooper()), host);
        commands.playMediaId("queueadd/album/1"); host.next();
        host.requests.cancel(); host.next();
        verify(host.browse, never()).addToQueue(anyString());
    }

    @Test public void emptySearchUsesNormalPlayControl() {
        Host host = new Host();
        AndroidAutoBrowseCommands commands = new AndroidAutoBrowseCommands(new Handler(Looper.getMainLooper()), host);
        commands.playSearch("");
        assertEquals(1, host.defaults);
        assertTrue(host.jobs.isEmpty());
    }

    @Test public void searchPlaysFirstPlayableResult() {
        Host host = new Host();
        MediaBrowserCompat.MediaItem folder = mock(MediaBrowserCompat.MediaItem.class);
        MediaBrowserCompat.MediaItem track = mock(MediaBrowserCompat.MediaItem.class);
        when(track.isPlayable()).thenReturn(true);
        when(track.getMediaId()).thenReturn("track/42");
        when(host.browse.search("song")).thenReturn(Arrays.asList(folder, track));
        when(host.browse.playMediaId("track/42")).thenReturn(true);
        AndroidAutoBrowseCommands commands = new AndroidAutoBrowseCommands(new Handler(Looper.getMainLooper()), host);
        commands.playSearch("song"); host.next();
        verify(host.browse).playMediaId("track/42");
        assertEquals(1, host.played);
    }

    @Test public void cancelledQueueCopyDoesNotStartPlayback() {
        Host host = new Host();
        when(host.browse.copyQueue(eq("copyqueue/remote"), any())).thenAnswer(invocation -> {
            QueueCopy.Wanted wanted = invocation.getArgument(1);
            return wanted.get() ? QueueCopy.Result.PLAYING : QueueCopy.Result.NOT_COPIED;
        });
        AndroidAutoBrowseCommands commands = new AndroidAutoBrowseCommands(new Handler(Looper.getMainLooper()), host);
        commands.playMediaId("copyqueue/remote"); host.next();
        host.requests.cancel(); host.next(); shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, host.played);
    }
}
