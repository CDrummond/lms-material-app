// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;

import com.craigd.lmsmaterial.app.R;
import com.craigd.lmsmaterial.app.Utils;

import android.content.Context;
import android.os.Handler;
import android.support.v4.media.session.MediaSessionCompat;
import com.craigd.lmsmaterial.app.cometd.PlayerStatus;
import java.util.List;

/** Publishes a bounded window of the active LMS queue to Android Auto. */
public final class AndroidAutoQueueController {
    public interface Host {
        PlayerStatus status();
        String activePlayer();
        MediaSessionCompat session();
        void execute(Runnable job);
        void load(AndroidAutoQueue.Result result, String player, int current) throws Exception;
    }
    private final Context context;
    private final Handler handler;
    private final Host host;
    private String queuePlayer;
    private double queueTimestamp = -1;
    private int queueStart = -1;
    private int queueTotal;
    private String queueTitle;
    private boolean queueLoading;

    public AndroidAutoQueueController(Context context, Handler handler, Host host) {
        this.context = context;
        this.handler = handler;
        this.host = host;
    }

    public void clear() {
        if (null!=queuePlayer && null!=host.session()) {
            host.session().setQueue(null);
        }
        queuePlayer = null;
        queueTimestamp = -1;
        queueStart = -1;
        queueTotal = 0;
        queueTitle = null;
    }

    // "Queue · 12 of 87": Android Auto shows the queue title above the list as one line of text. Only set when
    // it changes, like the rest of the session.
    public void updateTitle() {
        if (null==host.session()) {
            return;
        }
        String title = null!=host.status() && host.status().id.equals(queuePlayer) && host.status().playlistIndex >= 0 &&
                queueTotal > 0
                ? context.getString(R.string.queue_position, host.status().playlistIndex + 1, queueTotal)
                : context.getString(R.string.queue);
        if (!title.equals(queueTitle)) {
            queueTitle = title;
            host.session().setQueueTitle(title);
        }
    }

    // Reload the queue when the player or playlist changes, or the current track leaves the shown window.
    public void update() {
        final String player = host.status().id;
        final int current = host.status().playlistIndex;
        final double timestamp = host.status().playlistTimestamp;
        if (current < 0) {
            clear();
            return;
        }
        if (queueLoading || (player.equals(queuePlayer) && timestamp == queueTimestamp &&
                PlayQueue.windowStart(current, queueTotal) == queueStart)) {
            return;
        }
        queueLoading = true;
        Utils.debug("Loading the play queue (" + player + ", index " + current + ")");
        final int start = PlayQueue.windowStart(current, player.equals(queuePlayer) && timestamp == queueTimestamp ? queueTotal : Integer.MAX_VALUE);
        host.execute(() -> {
            AndroidAutoQueue.Result loaded = new AndroidAutoQueue.Result(null, 0, start);
            try {
                host.load(loaded, player, current);
            } catch (Exception e) {
                Utils.debug("Failed to load play queue: " + e.getMessage());
            }
            final List<MediaSessionCompat.QueueItem> queue = loaded.items;
            final int queueSize = loaded.total;
            final int queueFrom = loaded.start;
            handler.post(() -> {
                queueLoading = false;
                if (null==host.session() || null==queue || !player.equals(host.activePlayer())) {
                    return;
                }
                host.session().setQueue(queue);
                queuePlayer = player;
                queueTimestamp = timestamp;
                queueStart = queueFrom;
                queueTotal = queueSize;
                updateTitle();
                // Status may have moved on while loading (e.g. next track) - re-check.
                if (null!=host.status() && host.status().id.equals(player)) {
                    update();
                }
            });
        });
    }

}
