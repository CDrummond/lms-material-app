// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;



import android.os.Handler;
import android.os.SystemClock;

import java.util.List;
import java.util.Set;

/** Waits briefly for the local player before selecting a player for Android Auto. */
public final class AndroidAutoPlayerStartup {
    private static final long TIMEOUT_MS = 20000;
    private static final long RETRY_MS = 1000;

    public interface Host {
        void execute(Runnable job);
        List<PlayerAvailability.Player> fetchPlayers();
        String defaultPlayer();
        String activePlayer();
        String localPlayerId();
        Set<String> localAddresses();
        boolean playerStarted();
        boolean hasPlayerApp();
        void usePlayer(PlayerAvailability.Player player, boolean switchOn);
        void noPlayer();
    }

    private final Handler handler;
    private final Host host;
    private long deadline;
    private final Runnable check = this::check;

    public AndroidAutoPlayerStartup(Handler handler, Host host) {
        this.handler = handler;
        this.host = host;
    }

    public void start(long connectedAt) {
        deadline = connectedAt + TIMEOUT_MS;
        handler.removeCallbacks(check);
        handler.post(check);
    }

    public void stop() {
        handler.removeCallbacks(check);
    }

    private void check() {
        host.execute(() -> {
            List<PlayerAvailability.Player> players = host.fetchPlayers();
            handler.post(() -> checked(players));
        });
    }

    private void checked(List<PlayerAvailability.Player> players) {
        String defaultPlayer = host.defaultPlayer();
        defaultPlayer = null==defaultPlayer || defaultPlayer.trim().isEmpty() ? null : defaultPlayer.trim();
        PlayerAvailability.Player active = PlayerAvailability.findConnectedPlayer(players, host.activePlayer());
        PlayerAvailability.Player local = host.playerStarted()
                ? PlayerAvailability.findConnectedLocalPlayer(players, host.localAddresses(), host.localPlayerId(), host.hasPlayerApp())
                : null;
        AndroidAutoPlayerSelection.Result selected = AndroidAutoPlayerSelection.choose(players, active, local,
                defaultPlayer, host.playerStarted(), SystemClock.elapsedRealtime() < deadline);
        if (selected.wait) {
            handler.postDelayed(check, RETRY_MS);
        } else if (null!=selected.player) {
            host.usePlayer(selected.player, selected.switchOn);
        } else {
            host.noPlayer();
        }
    }
}
