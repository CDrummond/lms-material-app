// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app;

import android.content.SharedPreferences;
import android.os.Handler;

import com.craigd.lmsmaterial.app.cometd.PlayerStatus;

import org.json.JSONObject;

/** Saves and restores the playback position when Android Auto disconnects and reconnects. */
final class AndroidAutoResumeController {
    static final String STATE_PREF_KEY = "auto_resume_state";

    interface Host {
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
    }

    private final Handler handler;
    private final Host host;
    private final ResumeCheck check = new ResumeCheck();
    private CarResume resume;

    AndroidAutoResumeController(Handler handler, Host host) {
        this.handler = handler;
        this.host = host;
    }

    boolean hasResume() { return null!=resume; }

    // Not resumed during this drive: leave the persisted state for the next one.
    boolean keepPending() {
        if (null==resume) {
            return false;
        }
        Utils.debug("Keeping the state saved for " + resume.player);
        resume = null;
        return true;
    }

    void save(String player, PlayerStatus status, long sincePlaying, long sinceUserPause) {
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

    void load() {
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

    void status(PlayerStatus status) {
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

    void check(boolean play) {
        CarResume saved = resume;
        if (!check.begin(saved, play, host.cancelCount())) {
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
        clear("playing from " + Utils.timeStr(saved.time));
        host.resume(saved, state.playing);
    }

    void clear(String reason) {
        if (null!=resume) {
            Utils.debug("Car state resumed or dropped: " + reason);
            host.preferences().edit().remove(STATE_PREF_KEY).apply();
        }
        clearState();
    }

    void clearState() {
        resume = null;
        check.clearPlay();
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
        private boolean play;
        private int cancellations;

        boolean begin(CarResume resume, boolean requestedPlay, int cancelCount) {
            play |= requestedPlay;
            if (requestedPlay || !checking) {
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
        }
    }
}
