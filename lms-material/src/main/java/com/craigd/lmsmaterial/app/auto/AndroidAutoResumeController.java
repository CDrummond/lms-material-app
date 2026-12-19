// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;

import com.craigd.lmsmaterial.app.SettingsActivity;
import com.craigd.lmsmaterial.app.Utils;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.SystemClock;

import com.craigd.lmsmaterial.app.cometd.PlayerStatus;

import org.json.JSONObject;

import java.util.Set;

/** Saves and restores the playback position when Android Auto disconnects and reconnects. */
public final class AndroidAutoResumeController {
    public static final String STATE_PREF_KEY = "auto_resume_state";
    // The last address at which LMS showed the phone's player while the phone had it (see PlayerReconnectWait.isStale)
    static final String PHONE_IP_PREF_KEY = "local_player_phone_ip";

    public interface Host {
        SharedPreferences preferences();
        boolean carConnected();
        boolean carStateKnown();
        boolean carStateConnected();
        PlayerStatus lastStatus();
        String activePlayer();
        int cancelCount();
        void execute(Runnable job);
        JSONObject readStatus(String player) throws Exception;
        void resume(CarResume state, boolean playing);
        void playCurrent();
        void requestStatus(String player);
        String localPlayerId();
        Set<String> localAddresses();
        // Show buffering until the player is heard (see AudibleCheck); played: the resume's play was sent
        void startAudibleCheck(String player, boolean played);
        void stopAudibleCheck();
    }

    private final Handler handler;
    private final Host host;
    private final ResumeCheck check = new ResumeCheck();
    private CarResume resume;
    private static final long RECONNECT_POLL_MS = 2000;
    private final PlayerReconnectWait reconnectWait = new PlayerReconnectWait();
    private final Runnable reconnectCheck = this::checkReconnect;
    private boolean waitLogged;
    private String phoneHostChecked; // guarded by phoneHostLock
    private final Object phoneHostLock = new Object();

    public AndroidAutoResumeController(Handler handler, Host host) {
        this.handler = handler;
        this.host = host;
    }

    public boolean hasResume() { return null!=resume; }

    // Not resumed during this drive: leave the persisted state for the next one.
    public boolean keepPending() {
        if (null==resume) {
            return false;
        }
        Utils.debug("Keeping the state saved for " + resume.player);
        resume = null;
        return true;
    }

    public void save(String player, PlayerStatus status, long sincePlaying, long sinceUserPause) {
        host.execute(() -> saveOnWorker(player, status, sincePlaying, sinceUserPause));
    }

    private void saveOnWorker(String player, PlayerStatus status, long sincePlaying, long sinceUserPause) {
        CarResume state = AndroidAutoCarState.read(player, status, sincePlaying, sinceUserPause,
                () -> host.readStatus(player));
        Utils.debug("Saving car state: " + state);
        if (null==state) {
            host.preferences().edit().remove(STATE_PREF_KEY).apply();
        } else {
            host.preferences().edit().putString(STATE_PREF_KEY, state.serialize()).apply();
        }
    }

    public void load() {
        clearState();
        if (!host.preferences().getBoolean(SettingsActivity.RESUME_ON_CONNECT_PREF_KEY, false)) {
            return;
        }
        // Saving at the last disconnect may still be running on the same executor.
        host.execute(() -> {
            CarResume saved = CarResume.parse(host.preferences().getString(STATE_PREF_KEY, null));
            if (null==saved) {
                return;
            }
            handler.post(() -> loaded(saved));
        });
    }

    private void loaded(CarResume saved) {
        if (!host.carConnected()) {
            return;
        }
        Utils.debug("To resume: " + saved);
        resume = saved;
        status(host.lastStatus());
    }

    public void status(PlayerStatus status) {
        CarResume saved = resume;
        if (null==saved || null==status || !saved.player.equals(status.id) || !status.powered ||
                status.playlistIndex < 0) {
            return;
        }
        // A browse binding can arrive before projection connects, or without it connecting at all.
        if (host.carStateKnown() && !host.carStateConnected()) {
            return;
        }
        check(false);
    }

    public void check(boolean play) {
        CarResume saved = resume;
        if (!check.begin(saved, play, host.cancelCount())) {
            return;
        }
        if (waitForReconnect(saved)) {
            check.postpone();
            return;
        }
        host.execute(() -> {
            AndroidAutoCarState.Snapshot state = AndroidAutoCarState.snapshot(() -> host.readStatus(saved.player));
            handler.post(() -> checked(saved, state));
        });
    }

    private void checked(CarResume saved, AndroidAutoCarState.Snapshot state) {
        ResumeCheck.Outcome outcome = check.finish(saved, resume, host.carConnected(),
                host.cancelCount(), host.activePlayer(), state);
        if (outcome.action == ResumeCheck.Action.DISCONNECTED) {
            Utils.debug("Car disconnected during the resume check, not resuming");
            return;
        }
        if (outcome.action == ResumeCheck.Action.CANCELLED) {
            clear("paused during the resume check");
            return;
        }
        if (outcome.action == ResumeCheck.Action.RETRY) {
            if (outcome.play) {
                host.playCurrent();
            }
            return;
        }
        if (outcome.action == ResumeCheck.Action.MOVED) {
            clear(outcome.reason);
            if (outcome.play) {
                host.playCurrent();
            }
            return;
        }
        if (waitForStaleConnection(saved, state.ipPort)) {
            return;
        }
        clear("playing from " + Utils.timeStr(saved.time));
        host.resume(saved, state.playing);
    }

    public void clear(String reason) {
        if (null!=resume) {
            Utils.debug("Car state resumed or dropped: " + reason);
            host.preferences().edit().remove(STATE_PREF_KEY).apply();
        }
        clearState();
    }

    public void clearState() {
        resume = null;
        check.clearPlay();
        waitLogged = false;
        handler.removeCallbacks(reconnectCheck);
        host.stopAudibleCheck();
    }

    // Remember the address at which LMS shows the phone's player while the phone has it (see
    // PlayerReconnectWait.isStale). Any thread.
    public void statusSeen(PlayerStatus status) {
        if (null==status || null==status.ipPort || null==status.id) {
            return;
        }
        String phoneHost = PlayerReconnectWait.host(status.ipPort);
        synchronized (phoneHostLock) {
            if (phoneHost.equals(phoneHostChecked) || !status.id.equals(host.localPlayerId())) {
                return;
            }
        }
        // Not (or not yet) one of this phone's addresses: checked again with the next status, as the phone's
        // addresses can change after LMS already shows the new connection.
        if (!host.localAddresses().contains(phoneHost)) {
            return;
        }
        synchronized (phoneHostLock) {
            phoneHostChecked = phoneHost;
        }
        SharedPreferences prefs = host.preferences();
        if (!phoneHost.equals(prefs.getString(PHONE_IP_PREF_KEY, null))) {
            Utils.debug("LMS shows " + status.id + " at this phone's address " + phoneHost);
            prefs.edit().putString(PHONE_IP_PREF_KEY, phoneHost).apply();
        }
    }

    // The phone's network changed; last is the phone's own player's last status (null if unknown or another
    // player's): only that player loses its connection to LMS with the phone's network.
    public void networkChanged(PlayerStatus last) {
        reconnectWait.networkChanged(last, SystemClock.elapsedRealtime());
    }

    // Starting the car can move the phone from home WiFi to the car's adapter seconds before Android Auto connects:
    // the resume's play then goes to the player's dead connection, which LMS still shows, and is lost: "playing" in
    // silence. So the resume (whether started by a status or by a play, e.g. Android Auto's at connect) waits until
    // LMS shows the player connected again; checkReconnect tries again. Main thread.
    private boolean waitForReconnect(CarResume saved) {
        PlayerStatus status = host.lastStatus();
        long now = SystemClock.elapsedRealtime();
        boolean waited = waitLogged;
        long wait = reconnectWait.remaining(saved.player, null!=status && saved.player.equals(status.id)
                ? status.ipPort : null, now);
        if (wait > 0) {
            if (!waited) {
                Utils.debug("Waiting up to " + (wait / 1000) + " s for " + saved.player +
                        " to reconnect before resuming");
                waitLogged = true;
                host.startAudibleCheck(saved.player, false);
            }
            handler.removeCallbacks(reconnectCheck);
            handler.postDelayed(reconnectCheck, Math.min(wait, RECONNECT_POLL_MS));
            return true;
        }
        handler.removeCallbacks(reconnectCheck);
        if (waited) {
            waitLogged = false;
            Utils.debug(reconnectWait.reconnected()
                    ? "Resuming: " + saved.player + " is connected again, at " + status.ipPort
                    : "Resuming: " + saved.player + " didn't reconnect in time");
        }
        return false;
    }

    // When Android Auto starts this app as the car connects, after the phone has already left its WiFi, no network
    // change is seen and waitForReconnect doesn't wait, while LMS may still show the phone's player on the old
    // address: a play would go to that dead connection. So a connection at an address this phone had but no longer
    // has is waited out the same way. Main thread.
    private boolean waitForStaleConnection(CarResume saved, String ipPort) {
        if (!saved.player.equals(host.localPlayerId()) ||
                !PlayerReconnectWait.isStale(ipPort, host.preferences().getString(PHONE_IP_PREF_KEY, null),
                        host.localAddresses()) ||
                !reconnectWait.staleConnection(saved.player, ipPort, SystemClock.elapsedRealtime())) {
            return false;
        }
        Utils.debug("LMS shows " + saved.player + " at " + ipPort + ", an address this phone no longer has");
        check.keepPlay(); // resumed once it reconnects or the wait is over (checkReconnect)
        check.postpone();
        if (!waitForReconnect(saved)) {
            check(false);
        }
        return true;
    }

    // While a resume waits for the player to reconnect: read its status (the new connection may not be pushed),
    // and resume anyway once the wait is over.
    private void checkReconnect() {
        CarResume saved = resume;
        if (null==saved) {
            waitLogged = false;
            return;
        }
        if (reconnectWait.waitingFor(saved.player, SystemClock.elapsedRealtime())) {
            host.requestStatus(saved.player);
            handler.postDelayed(reconnectCheck, RECONNECT_POLL_MS);
        } else if (check.playPending()) {
            check(false); // a play is waiting: resume now, whatever the status
        } else {
            status(host.lastStatus());
        }
    }
    /** Tracks a saved-position check while the LMS status request is in flight. */
    static final class ResumeCheck {
        enum Action { DISCONNECTED, CANCELLED, RETRY, MOVED, RESUME }

        static final class Outcome {
            final Action action;
            final boolean play;
            final String reason;

            Outcome(Action action, boolean play, String reason) {
                this.action = action;
                this.play = play;
                this.reason = reason;
            }
        }

        private boolean checking;
        private boolean postponed; // put off until the player reconnects: a Pause meanwhile still cancels it
        private boolean play;
        private int cancellations;

        boolean begin(CarResume resume, boolean requestedPlay, int cancelCount) {
            play |= requestedPlay;
            if (requestedPlay || (!checking && !postponed)) {
                cancellations = cancelCount;
            }
            if (null==resume || checking) {
                return false;
            }
            checking = true;
            return true;
        }

        Outcome finish(CarResume requested, CarResume current, boolean carConnected, int cancelCount,
                       String activePlayer, AndroidAutoCarState.Snapshot state) {
            checking = false;
            postponed = false;
            boolean requestedPlay = play;
            play = false;
            if (!carConnected) {
                return new Outcome(Action.DISCONNECTED, requestedPlay, null);
            }
            if (cancellations != cancelCount) {
                return new Outcome(Action.CANCELLED, requestedPlay, null);
            }
            if (requested != current || !state.ok || !requested.player.equals(activePlayer)) {
                return new Outcome(Action.RETRY, requestedPlay, null);
            }
            String moved = CarResume.movedOn(requested, state.index, state.trackId, state.time);
            return null!=moved ? new Outcome(Action.MOVED, requestedPlay, moved)
                               : new Outcome(Action.RESUME, requestedPlay, null);
        }

        void clearPlay() {
            play = false;
            postponed = false;
        }

        // A check that begin() allowed is put off (the player is reconnecting): a requested play is kept, and so is
        // the cancellation count it started with, so that a Pause during the wait still cancels it.
        void postpone() {
            checking = false;
            postponed = true;
        }

        boolean playPending() {
            return play;
        }

        void keepPlay() {
            play = true;
        }
    }
}
