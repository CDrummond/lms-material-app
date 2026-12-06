// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app;

import android.content.Context;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.session.MediaSessionCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Loads the window of the LMS queue published to Android Auto. */
final class AndroidAutoQueue {
    static final class Result {
        List<MediaSessionCompat.QueueItem> items;
        int total;
        int start;

        Result(List<MediaSessionCompat.QueueItem> items, int total, int start) {
            this.items = items;
            this.total = total;
            this.start = start;
        }
    }

    static void load(Result loaded, Context context, JsonRpc rpc, String player, int current) throws Exception {
        JSONObject response = rpc.sendMessageSync(player, new String[]{"status", Integer.toString(loaded.start),
                Integer.toString(PlayQueue.MAX_ITEMS), "tags:acdlKN"}, 10000);
        JSONObject result = null==response ? null : response.optJSONObject("result");
        if (null!=result) {
            loaded.total = result.optInt("playlist_tracks", 0);
            if (loaded.start > 0 && loaded.start != PlayQueue.windowStart(current, loaded.total)) {
                loaded.start = PlayQueue.windowStart(current, loaded.total);
                response = rpc.sendMessageSync(player, new String[]{"status", Integer.toString(loaded.start),
                        Integer.toString(PlayQueue.MAX_ITEMS), "tags:acdlKN"}, 10000);
                result = null==response ? null : response.optJSONObject("result");
            }
        }
        JSONArray loop = null==result ? null : result.optJSONArray("playlist_loop");
        if (null!=loop) {
            loaded.items = new ArrayList<>();
            appendItems(loaded.items, context, loop, loaded.start);
        }
    }

    static List<MediaSessionCompat.QueueItem> items(Context context, JSONArray loop, int start) throws Exception {
        List<MediaSessionCompat.QueueItem> items = new ArrayList<>();
        appendItems(items, context, loop, start);
        return items;
    }

    private static void appendItems(List<MediaSessionCompat.QueueItem> items, Context context, JSONArray loop, int start) throws Exception {
        for (int i = 0; i < loop.length(); i++) {
            JSONObject track = loop.getJSONObject(i);
            long index = track.optLong("playlist index", start + i);
            String title = track.optString("title", "");
            String remoteTitle = track.optString("remote_title", "");
            if (!remoteTitle.isEmpty() && (title.isEmpty() || title.startsWith("http"))) {
                title = remoteTitle;
            }
            MediaDescriptionCompat.Builder desc = new MediaDescriptionCompat.Builder()
                    .setMediaId("queue/" + index)
                    .setTitle(title)
                    .setSubtitle(track.optString("artist", ""));
            String coverId = track.optString("coverid", "");
            if (!coverId.isEmpty()) {
                desc.setIconUri(ArtworkProvider.wrap(context, "music/" + coverId + "/cover_300x300_f"));
            }
            items.add(new MediaSessionCompat.QueueItem(desc.build(), index));
        }
    }
}
