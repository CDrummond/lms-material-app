// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;



import java.util.List;

/** Chooses which connected player to use when Android Auto starts. */
public final class AndroidAutoPlayerSelection {
    public static final class Result {
        final PlayerAvailability.Player player;
        final boolean switchOn;
        final boolean wait;

        private Result(PlayerAvailability.Player player, boolean switchOn, boolean wait) {
            this.player = player;
            this.switchOn = switchOn;
            this.wait = wait;
        }
    }

    static Result choose(List<PlayerAvailability.Player> players, PlayerAvailability.Player active,
                         PlayerAvailability.Player local, String defaultPlayer, boolean playerStarted,
                         boolean beforeDeadline) {
        boolean activeIsDefault = null!=active && null!=defaultPlayer &&
                PlayerAvailability.isAllowed(defaultPlayer, active.id, active.name);
        if (null!=local) {
            boolean localIsDefault = null!=defaultPlayer &&
                    PlayerAvailability.isAllowed(defaultPlayer, local.id, local.name);
            PlayerAvailability.Player use = localIsDefault || null==active || local.id.equals(active.id) ? local : active;
            return new Result(use, use==local, false);
        }
        if (playerStarted && !activeIsDefault && beforeDeadline) {
            return new Result(null, false, true);
        }
        if (null==active && null!=defaultPlayer && null!=players) {
            active = PlayerAvailability.findConnectedAllowedPlayer(players, defaultPlayer);
        }
        return new Result(active, false, false);
    }
}
