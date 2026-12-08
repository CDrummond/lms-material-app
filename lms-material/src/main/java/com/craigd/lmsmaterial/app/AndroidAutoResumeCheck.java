// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app;

/** Tracks a saved-position check while the LMS status request is in flight. */
final class AndroidAutoResumeCheck {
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
