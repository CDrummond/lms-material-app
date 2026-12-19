// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;

import com.craigd.lmsmaterial.app.Utils;

import android.os.Handler;

/** Checks a resume interrupted by a car disconnect until its playback has ended. */
public final class AndroidAutoResumeGuard {
    private static final int[] CHECKS_MS = {2000, 5000, 10000};

    public interface ModeCallback { void onMode(String mode); }
    public interface Host {
        boolean carConnected();
        void readMode(String player, ModeCallback callback);
        void pause(String player);
    }

    private static final class Race {
        final String player;
        Race(String player) { this.player = player; }
    }

    private final Handler handler;
    private final Host host;
    private volatile Race current;

    public AndroidAutoResumeGuard(Handler handler, Host host) {
        this.handler = handler;
        this.host = host;
    }

    public void start(String player) {
        Race race = new Race(player);
        current = race;
        for (int delay : CHECKS_MS) {
            handler.postDelayed(() -> check(race), delay);
        }
        handler.postDelayed(() -> end(race, null), CHECKS_MS[CHECKS_MS.length - 1] + 10000);
    }

    public void status(String player, String mode) {
        Race race = current;
        if (null!=race && race.player.equals(player) && null!=mode && !"play".equals(mode)) {
            handler.post(() -> end(race, "the player is " + mode));
        }
    }

    public void cancel(String reason) {
        end(current, reason);
    }

    private void check(Race race) {
        if (race!=current) {
            return;
        }
        if (host.carConnected()) {
            end(race, "the car is connected again");
            return;
        }
        host.readMode(race.player, mode -> {
            if (null==mode) {
                return;
            }
            handler.post(() -> {
                if (race!=current) {
                    return;
                }
                if (!"play".equals(mode)) {
                    end(race, "the player is " + mode);
                } else if (!host.carConnected()) {
                    host.pause(race.player);
                }
            });
        });
    }

    private void end(Race race, String reason) {
        if (null==race || race!=current) {
            return;
        }
        current = null;
        if (null!=reason) {
            Utils.debug("Not checking the resume's play any more: " + reason);
        }
    }
}
