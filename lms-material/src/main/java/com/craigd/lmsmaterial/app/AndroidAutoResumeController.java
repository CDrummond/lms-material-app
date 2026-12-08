// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app;

import android.content.SharedPreferences;
import android.os.Handler;

import com.craigd.lmsmaterial.app.cometd.PlayerStatus;

import org.json.JSONObject;

/** Loads and checks the playback position saved when Android Auto disconnected. */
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
    private final AndroidAutoResumeCheck check = new AndroidAutoResumeCheck();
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
        AndroidAutoResumeCheck.Outcome outcome = check.finish(saved, resume, host.carConnected(),
                host.cancelCount(), host.activePlayer(), state);
        if (outcome.action == AndroidAutoResumeCheck.Action.DISCONNECTED) {
            Utils.debug("Car disconnected during the resume check, not resuming");
            return;
        }
        if (outcome.action == AndroidAutoResumeCheck.Action.CANCELLED) {
            clear("paused during the resume check");
            return;
        }
        if (outcome.action == AndroidAutoResumeCheck.Action.RETRY) {
            if (outcome.play) {
                host.playCurrent();
            }
            return;
        }
        if (outcome.action == AndroidAutoResumeCheck.Action.MOVED) {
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
}
