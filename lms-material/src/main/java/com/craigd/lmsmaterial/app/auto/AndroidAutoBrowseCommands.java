// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;

import com.craigd.lmsmaterial.app.Utils;

import android.os.Handler;
import android.support.v4.media.MediaBrowserCompat;

import java.util.List;

/** Handles browse and search actions received through the media session. */
public final class AndroidAutoBrowseCommands {
    public interface Host {
        LmsBrowseHelper browse();
        void execute(Runnable task);
        void selectionChanged(boolean player);
        void clearResume(String reason);
        PlayRequests.Request newPlayRequest();
        boolean playWanted(PlayRequests.Request request);
        void switchOnForPlay(PlayRequests.Request request, Runnable task);
        void playbackRequested();
        void refreshStatus();
        void playDefault();
    }

    private final Handler handler;
    private final Host host;

    public AndroidAutoBrowseCommands(Handler handler, Host host) {
        this.handler = handler;
        this.host = host;
    }

    public void playMediaId(String mediaId) {
        Utils.debug("playFromMediaId: " + mediaId);
        if (mediaId.startsWith("player/") || mediaId.startsWith("library/")) {
            boolean player = mediaId.startsWith("player/");
            host.execute(() -> {
                if (host.browse().selectMediaId(mediaId)) {
                    handler.post(() -> host.selectionChanged(player));
                }
            });
            return;
        }
        if (LmsBrowseHelper.isQueueAdd(mediaId)) {
            // Adding to an empty queue starts playback, so wait for the intended player first.
            PlayRequests.Request request = host.newPlayRequest();
            host.execute(() -> host.switchOnForPlay(request, () -> host.execute(() -> {
                if (host.playWanted(request)) {
                    handler.post(host.browse().addToQueue(mediaId) ? host::playbackRequested : host::refreshStatus);
                }
            })));
            return;
        }
        host.clearResume("played from browse");
        PlayRequests.Request request = host.newPlayRequest();
        if (LmsBrowseHelper.isCopyQueue(mediaId)) {
            // Recheck the request during the copy so Pause can prevent the destination starting.
            host.execute(() -> host.switchOnForPlay(request, () -> host.execute(() -> {
                if (QueueCopy.Result.NOT_COPIED!=host.browse().copyQueue(mediaId, () -> host.playWanted(request))) {
                    handler.post(host::playbackRequested);
                }
            })));
            return;
        }
        host.execute(() -> host.switchOnForPlay(request, () -> {
            if (host.browse().playMediaId(mediaId)) {
                host.playbackRequested();
            }
        }));
    }

    public void playSearch(String query) {
        Utils.debug("playFromSearch: " + query);
        if (Utils.isEmpty(query)) {
            host.playDefault();
            return;
        }
        host.clearResume("played from search");
        PlayRequests.Request request = host.newPlayRequest();
        host.execute(() -> {
            // A Pause during the search can still cancel the subsequent play.
            List<MediaBrowserCompat.MediaItem> results = host.browse().search(query);
            host.switchOnForPlay(request, () -> {
                for (MediaBrowserCompat.MediaItem item : results) {
                    if (item.isPlayable() && host.browse().playMediaId(item.getMediaId())) {
                        host.playbackRequested();
                        return;
                    }
                }
                Utils.debug("No playable search result for: " + query);
            });
        });
    }
}
