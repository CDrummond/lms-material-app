// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;

import com.craigd.lmsmaterial.app.Utils;

import android.os.SystemClock;
import com.craigd.lmsmaterial.app.cometd.PlayerStatus;
import org.json.JSONArray;
import org.json.JSONObject;

/** Reads the playback state to save when Android Auto disconnects. */
public final class AndroidAutoCarState {
    interface StatusReader { JSONObject read() throws Exception; }

    static final class Snapshot {
        boolean ok;
        boolean playing;
        int index = -1;
        long trackId;
        long time;
        String ipPort; // the player's connection to LMS (player_ip), null if not shown
    }

    static Snapshot snapshot(StatusReader reader) {
        Snapshot state = new Snapshot();
        try {
            JSONObject response = reader.read();
            JSONObject result = null==response ? null : response.optJSONObject("result");
            if (null!=result) {
                state.ok = true;
                state.playing = "play".equals(result.optString("mode"));
                state.index = result.optInt("playlist_cur_index", -1);
                state.time = "stop".equals(result.optString("mode")) ? 0 : (long) (result.optDouble("time", 0) * 1000.0);
                JSONArray loop = result.optJSONArray("playlist_loop");
                JSONObject track = null==loop ? null : loop.optJSONObject(0);
                state.trackId = null==track ? 0 : track.optLong("id", 0);
                String ip = result.optString("player_ip", "");
                state.ipPort = Utils.isEmpty(ip) ? null : ip;
            }
        } catch (Exception e) {
            Utils.debug("Failed to read the status: " + e.getMessage());
        }
        return state;
    }

    public static CarResume read(String playerId, PlayerStatus status, long sincePlaying, long sinceUserPause, StatusReader reader) {
        try {
            JSONObject response = reader.read();
            JSONObject result = null==response ? null : response.optJSONObject("result");
            JSONArray loop = null==result ? null : result.optJSONArray("playlist_loop");
            JSONObject track = null==loop ? null : loop.optJSONObject(0);
            if (null!=result) {
                String mode = result.optString("mode");
                if (!CarResume.wasPlaying(mode, sinceUserPause >= 0)) {
                    Utils.debug("Not playing (" + mode + ", paused by the user " + (sinceUserPause / 1000) + " s ago)");
                    return null;
                }
                if ("pause".equals(mode) && null!=status && playerId.equals(status.id) && status.isPlaying) {
                    // The pause was never pushed to us: when did it stop, from how far it played on?
                    long estimate = CarResume.sincePlayedOn(SystemClock.elapsedRealtime() - status.timestamp,
                            status.playlistIndex, status.time, status.duration,
                            result.optInt("playlist_cur_index", -1), (long) (result.optDouble("time", 0) * 1000.0));
                    Utils.debug("Pause not seen, last played " + (estimate / 1000) + " s ago (" +
                            (sincePlaying < 0 ? "-" : (sincePlaying / 1000) + " s") + " since the last status)");
                    sincePlaying = estimate;
                }
                if (!CarResume.wasPlaying(mode, sincePlaying)) {
                    Utils.debug("Not playing (" + mode + ", last played " + (sincePlaying < 0 ? "-" : (sincePlaying / 1000) + " s") + " ago)");
                    return null;
                }
                if (null!=track && track.optLong("id", 0) > 0) {
                    return new CarResume(playerId, track.optLong("id", 0), result.optInt("playlist_cur_index", 0),
                            (long) (result.optDouble("time", 0) * 1000.0));
                }
            }
        } catch (Exception e) {
            Utils.debug("Failed to read the status: " + e.getMessage());
        }
        if (null==status || !playerId.equals(status.id) || status.trackId <= 0 || status.playlistIndex < 0 ||
                !CarResume.wasPlaying(status.isPlaying ? "play" : status.mode, sinceUserPause >= 0) ||
                !CarResume.wasPlaying(status.isPlaying ? "play" : status.mode, sincePlaying)) {
            return null;
        }
        return new CarResume(playerId, status.trackId, status.playlistIndex, status.isPlaying
                ? status.time + SystemClock.elapsedRealtime() - status.timestamp : status.time);
    }

}
