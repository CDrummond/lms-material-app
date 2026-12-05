/**
 * LMS-Material-App
 *
 * Copyright (c) 2020-2026 Craig Drummond <craig.p.drummond@gmail.com>
 * MIT license.
 */

package com.craigd.lmsmaterial.app;

import static com.craigd.lmsmaterial.app.MainActivity.LMS_PASSWORD_KEY;
import static com.craigd.lmsmaterial.app.MainActivity.LMS_USERNAME_KEY;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.ForegroundServiceStartNotAllowedException;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.SystemClock;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import android.telephony.PhoneStateListener;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;
import android.view.KeyEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.media.MediaBrowserServiceCompat;
import androidx.media.VolumeProviderCompat;
import androidx.media.app.NotificationCompat.MediaStyle;
import androidx.media.session.MediaButtonReceiver;
import androidx.preference.PreferenceManager;

import com.craigd.lmsmaterial.app.cometd.CometClient;
import com.craigd.lmsmaterial.app.cometd.PlayerStatus;

import org.eclipse.jetty.util.B64Code;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public class ControlService extends MediaBrowserServiceCompat {
    public static final String NO_NOTIFICATION = "none";
    public static final String BASIC_NOTIFICATION = "basic";
    public static final String FULL_NOTIFICATION = "full";
    private static final String NEXT_TRACK = ControlService.class.getCanonicalName() + ".NEXT_TRACK";
    private static final String PREV_TRACK = ControlService.class.getCanonicalName() + ".PREV_TRACK";
    private static final String PLAY_TRACK = ControlService.class.getCanonicalName() + ".PLAY_TRACK";
    private static final String PAUSE_TRACK = ControlService.class.getCanonicalName() + ".PAUSE_TRACK";
    private static final String QUIT_APP = ControlService.class.getCanonicalName() + ".QUIT";
    public static final int ACTIVE_PLAYER = 1;
    public static final int PLAYER_REFRESH = 2;
    public static final int CHECK_COMET_CONNECTION = 3;
    private static final String ACTION_POWER = "power";
    private static final String ACTION_QUIT = "quit";
    private static final String ACTION_RATE = "rate";
    private static final String ACTION_SHUFFLE = "shuffle";
    private static final int RATING_REFRESH_MS = 1000;
    private static final int COMMAND_STATUS_REFRESH_MS = 500;
    private static final int PLAY_STATUS_REFRESH_MS = 2000;
    private static final int RESUME_TOLERANCE_MS = 3000;
    // After a pause sent from here, a status saying "play" may have been read before LMS paused: no resume seek on it
    // (a seek plays in LMS, undoing the pause). The seek waits for the next play.
    private static final int PAUSE_STATUS_STALE_MS = 3000;
    private static final int POWER_OFF_STOP_MS = 15000; // a stop this soon after a Power off from here is its result
    // A car disconnect this soon after the car resume sent its play or seek: LMS may still be buffering it, and it
    // ignores a pause then. Checked at CAR_RESUME_RACE_CHECKS_MS after the disconnect, until the player is seen paused
    // or stopped, or playback is started from here.
    private static final int CAR_RESUME_RACE_MS = 5000;
    private static final int[] CAR_RESUME_RACE_CHECKS_MS = {2000, 5000, 10000};
    private static final int MSG_ID = 1;
    private static final int COVER_TIMEOUT_MS = 10000;
    private static final int PLAYER_AVAILABILITY_RETRY_MS = 1000;
    private static final int PLAYER_AVAILABILITY_TIMEOUT_MS = 15000;
    private static final int RESTRICTED_PLAYER_RETRY_MS = 5000;
    private static final String ANDROID_AUTO_PKG = "com.google.android.projection.gearhead";
    // Android Auto may ask for the root several times while starting - only react once (reset on disconnect).
    private static final long AUTO_CONNECT_DEBOUNCE_MS = 30000;
    // With "Ignore the car's play on connect", a play from Android Auto this soon after the car connects is dropped
    // (seen 2-13 s after the connect, with Android Auto's "Start music automatically" off).
    private static final long CONNECT_PLAY_IGNORE_MS = 15000;
    // "Resume after reconnecting": the state saved when the car disconnected (a CarResume), until it is resumed.
    private static final String CAR_RESUME_STATE_PREF_KEY = "auto_resume_state";
    // How long to wait for the local player app to show up in LMS after starting it.
    private static final int AUTO_PLAYER_TIMEOUT_MS = 20000;
    // On car connect, restart the player app if the default player is not connected after this long...
    private static final int PLAYER_RESTART_MS = 10000;
    // ...but only this many times.
    private static final int MAX_PLAYER_RESTARTS = 5;
    // Time for the player app to close its connection before it is started again.
    private static final int PLAYER_RESTART_DELAY_MS = 1500;
    // After switching this phone's player on, restart the player app if it isn't on after this long.
    private static final int POWER_ON_CHECK_MS = 3000;
    // Android Auto's connection state (what androidx.car.app.connection.CarConnection reads). Android Auto
    // may reuse its connection to the browse service from the previous drive, so onGetRoot() is not
    // always called when the car connects.
    private static final Uri CAR_CONNECTION_URI = Uri.parse("content://androidx.car.app.connection");
    private static final String CAR_CONNECTION_UPDATED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED";
    private static final String CAR_CONNECTION_STATE = "CarConnectionState";
    private static final int CAR_CONNECTION_PROJECTION = 2;
    // Android Auto reports only single taps on custom actions, so two taps this close together
    // on the rating button count as a double tap, which resets the rating to unrated.
    private static final long RATE_DOUBLE_TAP_MS = 400;
    private static final String[] PREV_COMMAND = {"button", "jump_rew"};
    private static final String[] PLAY_COMMAND = {"play"};
    private static final String[] PAUSE_COMMAND = {"pause", "1"};
    private static final String[] NEXT_COMMAND = {"playlist", "index", "+1"};
    private static String[] decVolumeCommand = {"mixer", "volume", "-5"};
    private static String[] incVolumeCommand = {"mixer", "volume", "+5"};
    private static final String[] POWER_ON_COMMAND = {"power", "1"};
    private static final String[] POWER_OFF_COMMAND = {"power", "0"};
    public static final String NOTIFICATION_CHANNEL_ID = "lms_control_service";
    private static final int MAX_COVER_SIZE = 512;

    private static boolean isRunning = false;

    private static int volStep = 5;

    public static void setVolumeStep(int step) {
        if (step!=volStep) {
            volStep = step;
            Utils.debug("Set volume step: " + step);
            decVolumeCommand = new String[] {"mixer", "volume", "-" + volStep};
            incVolumeCommand = new String[] {"mixer", "volume", "+" + volStep};
        }
    }
    public static boolean isActive() {
        return isRunning;
    }

    private JsonRpc rpc;
    private NotificationCompat.Builder notificationBuilder;
    private NotificationManagerCompat notificationManager;
    private MediaSessionCompat mediaSession;
    MediaSessionCompat.Callback mediaSessionCallback;
    private VolumeProviderCompat volumeProvider;
    private Boolean lastUseHardwareVolume;
    private String notificationType = NO_NOTIFICATION;
    private CometClient cometClient = null;
    private SharedPreferences prefs = null;
    private PlayerStatus lastStatus;
    private Handler handler;
    private ConnectionChangeListener connectionChangeListener;
    private final Messenger messenger = new Messenger(new IncomingHandler(this));
    private boolean foregroundRefused;
    private LmsBrowseHelper browseHelper;
    private ExecutorService browseExecutor;
    // Car connection state reads: not on the browse executor, where a slow request (e.g. the car resume's status
    // read) would hold up seeing the car disconnect.
    private ExecutorService carStateExecutor;
    private String currentCoverUrl;
    private Bitmap currentCoverBitmap;
    private Bitmap fallbackBitmap;
    private long playerAvailabilityDeadline;
    private boolean playerWasUnavailable;
    private final Runnable playerAvailabilityCheck = this::checkPlayerAvailability;
    private long lastAutoConnect = 0;
    private long autoPlayerDeadline;
    private boolean autoPlayerStarted;
    private final Runnable autoPlayerCheck = this::checkAutoPlayer;
    // The player app was started for the player being waited for: switch it on once it connects, and
    // restart the player app if it doesn't (set on car connect with "Only control default", and by Power)
    private boolean playerStartPending;
    // The play to do (on the browse executor) once the started player app's player connects
    private Runnable playAfterStart;
    private int playerRestarts;
    private long nextPlayerRestart;
    // Plays that may wait (see PlayRequests): numbered and given their player on the main thread as they arrive,
    // and checked again on the main thread just before they are sent.
    private final PlayRequests playRequests = new PlayRequests();
    // The player ID this service last saved as selected: the prefs listener's activePlayerChanged() is for
    // selections made elsewhere, and would cancel the start or play this selection is part of. Main thread only.
    private String selectedHere;
    // The last media key (ACTION_DOWN) and when it arrived. On Android 8.1+ the framework calls onPlay/onPause only
    // after onMediaButtonEvent has returned, so a callback tells a key from a tap on the screen by its time.
    private volatile long mediaKeyAt;
    private volatile int mediaKeyCode;
    private static final long MEDIA_KEY_DISPATCH_MS = 1000;
    // A pause sent through this app's media session (Android Auto's screen, a media key, the notification), and
    // whether it came as a media key; cleared once the player plays again. Tells a pause by the user from the car's
    // own pause at switch-off (a media key just before the disconnect, or the player app losing audio focus).
    private long pausedHereAt;
    private boolean pausedHereByKey;
    private String pausedHerePlayer;
    // A media key pause this long before the disconnect was the user's (the car's comes ~0.1 s before it).
    private static final long KEY_PAUSE_BEFORE_DISCONNECT_MS = 5000;
    // Status re-reads that don't rely on CometD pushes. Right after a resume LMS reports a position extrapolated
    // over the pause (from the player's last status before it), up to the end of the track, and doesn't always
    // push the correction; and a track change push can be missed. So: re-read after a resume, while the position
    // is at the end of the track, and a few seconds after the track should have ended.
    private static final long[] RESUME_RECHECK_MS = {1500, 4000};
    private static final long STALE_TIME_RECHECK_MS = 1500;
    private static final int STALE_TIME_MAX_CHECKS = 5;
    private static final long TRACK_END_RECHECK_MS = 3000;
    private int staleTimeChecks;
    private String playingStatusPlayer; // the player whose last status said playing (main thread)
    private final Runnable resumeCheck = () -> requestActiveStatus("resumed");
    private final Runnable staleTimeCheck = () -> requestActiveStatus("position at the end of the track");
    private final Runnable trackEndCheck = () -> requestActiveStatus("track should have ended");
    // While the car is connected the status is read whenever none has arrived for this long, so Now Playing can't
    // stay wrong for longer whatever happens to the CometD subscription (CometClient also reconnects when a read
    // shows a change no push brought).
    private static final long CAR_STATUS_MAX_AGE_MS = 15000;
    private static final long CAR_STATUS_POLL_MS = 5000;
    private volatile long lastStatusAt;
    private final Runnable carStatusPoll = new Runnable() {
        @Override
        public void run() {
            handler.removeCallbacks(this);
            if (!carConnected) {
                return;
            }
            if (SystemClock.elapsedRealtime() - lastStatusAt >= CAR_STATUS_MAX_AGE_MS) {
                lastStatusAt = SystemClock.elapsedRealtime(); // one read per period, even if it gets no answer
                if (null!=cometClient && !Utils.isEmpty(MainActivity.activePlayer)) {
                    cometClient.getPlayerStatus(MainActivity.activePlayer);
                }
            }
            handler.postDelayed(this, CAR_STATUS_POLL_MS);
        }
    };
    // With the car connected: a player stuck at the end of a track (see StuckTrack) is moved on to the next track,
    // what the driver had to do by hand.
    private final StuckTrack stuckTrack = new StuckTrack();
    private final Runnable stuckCheck = () -> requestActiveStatus("still at the end of the track");
    // Position saved when Power switched the active player off, if LMS is set to pause it then. A Squeezelite
    // player disconnects when switched off, so LMS stops it and forgets the position: seek back once it plays again.
    private String resumePlayer;
    private long resumeTrackId;
    private long resumeTime;
    // "Resume after reconnecting": loaded on car connect, played once the player is on if it hasn't moved on since
    // (cleared then either way). Main thread only.
    private CarResume carResume;
    // The car resume whose seek to the saved position (resumePlayer, ...) hasn't happened yet. Guarded by this.
    private CarResume carResumeSeeking;
    private volatile long carResumeSentAt; // elapsedRealtime of the car resume's play or seek
    private volatile CarResume carResumeSentFor; // the car resume that sent a play (not set for a player already playing)
    private volatile CarResumeRace carResumeRace; // the checks after such a disconnect, null when none are running
    private final ReconnectStop reconnectStop = new ReconnectStop(); // guarded by this
    private volatile long pauseSentAt; // elapsedRealtime of the last pause sent to LMS from here
    private volatile long powerOffSentAt; // ... and of the last Power off
    private boolean carResumeChecking;
    private boolean carResumePlay; // a play arrived during the check
    private int carResumeCancels; // playRequests.cancelCount() when the check started, or the last play during it
    // The player last seen playing, and when (elapsedRealtime, also set when it stops playing): whether it was
    // playing shortly before the car disconnected.
    private String playingPlayer;
    private long playingSeenAt;
    private boolean carConnected;
    private boolean carStateConnected; // last state read from Android Auto's car connection provider
    private boolean carStateKnown; // that provider has been read
    private BroadcastReceiver carConnectionReceiver;
    // While the car is connected: has the Rediscover Releases plugin changed its list (rebuilt, or albums played in
    // full removed)? Then Android Auto reloads it. The plugin cleans up a few minutes after a listed album is played.
    private static final long REDISCOVER_CHECK_MS = 10 * 60 * 1000L;
    private final Runnable rediscoverCheck = this::checkRediscover;
    private final Runnable commandStatusRefresh = () -> {
        if (null!=cometClient && !Utils.isEmpty(MainActivity.activePlayer)) {
            cometClient.getPlayerStatus(MainActivity.activePlayer);
        }
    };
    private Boolean ratingsSupported = null; // null until checked whether Ratings Light is installed
    private long lastRateTap = 0;
    private boolean checkingRatingsSupport = false;
    // Play queue currently published to the media session (a window of the LMS playlist)
    private String queuePlayer = null;
    private double queueTimestamp = -1;
    private int queueStart = -1;
    private int queueTotal = 0;
    private String queueTitle; // last title set on the media session
    private boolean queueLoading = false;
    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener = (sharedPreferences, key) -> {
        if (AutoTabOrder.PREF_KEY.equals(key)) {
            notifyChildrenChanged(LmsBrowseHelper.ROOT_ID);
        } else if (SettingsActivity.RESUME_ON_CONNECT_PREF_KEY.equals(key)) {
            if (!sharedPreferences.getBoolean(key, false)) {
                handler.post(() -> {
                    clearCarResumeState();
                    sharedPreferences.edit().remove(CAR_RESUME_STATE_PREF_KEY).apply();
                });
            }
        } else if (LmsBrowseHelper.SHOW_REDISCOVER_PREF_KEY.equals(key)) {
            notifyChildrenChanged(LmsBrowseHelper.RELEASES_GROUP_ID);
        } else if (LmsBrowseHelper.SHOW_UNPLAYED_PREF_KEY.equals(key)) {
            notifyChildrenChanged(LmsBrowseHelper.RELEASES_GROUP_ID);
            getBrowseHelper().prefetchPlayCounts();
        } else if (LmsBrowseHelper.ACTIVE_LIBRARY_PREF_KEY.equals(key)) {
            // Also set from the phone UI (MainActivity syncs the two both ways).
            getBrowseExecutor().execute(() -> {
                getBrowseHelper().clearLibraryCaches();
                handler.post(() -> selectionChanged(false));
            });
        } else if (MainActivity.CURRENT_PLAYER_ID_KEY.equals(key)) {
            String player = sharedPreferences.getString(key, null);
            if (null!=player && player.equals(selectedHere)) {
                selectedHere = null;
            } else {
                activePlayerChanged();
            }
        } else if (SettingsActivity.SINGLE_PLAYER_PREF_KEY.equals(key) || SettingsActivity.DEFAULT_PLAYER_PREF_KEY.equals(key)) {
            applyPlayerRestriction();
            startPlayerAvailabilityCheck();
            updateNotification();
            notifyChildrenChanged(LmsBrowseHelper.PLAYERS_ID);
        }
    };

    private static class IncomingHandler extends Handler {
        private final WeakReference<ControlService> serviceRef;
        public IncomingHandler(ControlService service) {
            super(Looper.getMainLooper());
            serviceRef = new WeakReference<>(service);
        }
        @Override
        public void handleMessage(@NonNull Message msg) {
            Utils.debug("Handle message " + msg.what);
            ControlService srv = serviceRef.get();
            if (null==srv) {
                super.handleMessage(msg);
                return;
            }
            if (msg.what == ACTIVE_PLAYER && null!=srv.notificationBuilder && null!=srv.notificationManager) {
                String[] vals = (String[]) msg.obj;
                Utils.debug("Set notification player name " + vals[1] + ", id:" + vals[0]);
                if (!PlayerAvailability.isAllowed(srv.restrictedPlayer(), vals[0], vals[1])) {
                    Utils.debug("Ignoring non-default player " + vals[0]);
                    return;
                }
                srv.cancelPlayerAvailabilityCheck();
                srv.notificationBuilder.setContentTitle(vals[1]);
                if (null!=srv.cometClient) {
                    srv.cometClient.setPlayer(vals[0]);
                    if (!srv.cometClient.isConnected()) {
                        srv.cometClient.connect();
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && ActivityCompat.checkSelfPermission(srv.getApplicationContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    return;
                }
                srv.updateNotification();
            } else if (msg.what == PLAYER_REFRESH && null!=srv.notificationBuilder && null!=srv.notificationManager) {
                srv.resetBrowseHelper();
                if (null!=srv.cometClient && !srv.cometClient.isConnected()) {
                    Utils.debug("Connect comet client");
                    srv.cometClient.connect();
                }
                srv.createNotification();
            } else if (msg.what == CHECK_COMET_CONNECTION && null!=srv.cometClient) {
                srv.resetBrowseHelper();
                srv.cometClient.reconnectIfChanged();
            } else {
                super.handleMessage(msg);
            }
        }
    }

    public static class ConnectionChangeListener extends BroadcastReceiver {
        private final ControlService service;

        ConnectionChangeListener(ControlService service) {
            this.service = service;
        }

        @Override
        public void onReceive(Context context, Intent intent) {
            if (null==service) {
                return;
            }
            if (ConnectivityManager.CONNECTIVITY_ACTION.equals(intent.getAction())) {
                service.handler.post(service::networkConnectivityChanged);
            }
        }
    }

    public ControlService() {
        handler = new Handler(Looper.getMainLooper());
    }

    @Nullable
    @Override
    public BrowserRoot onGetRoot(@NonNull String clientPackageName, int clientUid, @Nullable Bundle rootHints) {
        Bundle extras = new Bundle();
        extras.putBoolean("android.media.browse.SEARCH_SUPPORTED", true);
        if (ANDROID_AUTO_PKG.equals(clientPackageName)) {
            androidAutoConnected();
        }
        return new BrowserRoot(LmsBrowseHelper.ROOT_ID, extras);
    }

    @Override
    public void onLoadChildren(@NonNull String parentId, @NonNull Result<List<MediaBrowserCompat.MediaItem>> result) {
        result.detach();
        getBrowseExecutor().execute(() -> {
            try {
                List<MediaBrowserCompat.MediaItem> items = getBrowseHelper().loadChildren(parentId);
                result.sendResult(items);
            } catch (Exception e) {
                Utils.error("Failed to load children for: " + parentId, e);
                result.sendResult(Collections.emptyList());
            }
        });
    }

    private void selectionChanged(boolean player) {
        if (player) {
            if (null!=cometClient) {
                cometClient.setPlayer(MainActivity.activePlayer);
                if (!cometClient.isConnected()) {
                    cometClient.connect();
                }
            }
            updateNotification();
            notifyChildrenChanged(LmsBrowseHelper.PLAYERS_ID);
        } else {
            notifyChildrenChanged(LmsBrowseHelper.LIBRARIES_ID);
            notifyChildrenChanged(LmsBrowseHelper.ROOT_ID); // tab shows the library's name
        }
    }

    @Override
    public void onSearch(@NonNull String query, Bundle extras, @NonNull Result<List<MediaBrowserCompat.MediaItem>> result) {
        result.detach();
        getBrowseExecutor().execute(() -> {
            try {
                List<MediaBrowserCompat.MediaItem> items = getBrowseHelper().search(query);
                result.sendResult(items);
            } catch (Exception e) {
                Utils.error("Failed to search: " + query, e);
                result.sendResult(Collections.emptyList());
            }
        });
    }

    private synchronized LmsBrowseHelper getBrowseHelper() {
        if (null==browseHelper) {
            browseHelper = new LmsBrowseHelper(getApplicationContext());
        }
        return browseHelper;
    }

    private synchronized ExecutorService getBrowseExecutor() {
        if (null==browseExecutor) {
            browseExecutor = Executors.newSingleThreadExecutor();
        }
        return browseExecutor;
    }

    private synchronized ExecutorService getCarStateExecutor() {
        if (null==carStateExecutor) {
            carStateExecutor = Executors.newSingleThreadExecutor();
        }
        return carStateExecutor;
    }

    private synchronized void resetBrowseHelper() {
        if (null!=browseHelper) {
            browseHelper.reset();
        }
        ratingsSupported = null;
    }

    // The app that sent the current media session command, e.g. Android Auto or Bluetooth (a car's play button).
    private String controllerName() {
        androidx.media.MediaSessionManager.RemoteUserInfo info = controllerInfo();
        return null==info ? "?" : (info.getPackageName() + " (uid " + info.getUid() + ")");
    }

    private androidx.media.MediaSessionManager.RemoteUserInfo controllerInfo() {
        MediaSessionCompat session = mediaSession;
        if (null==session) {
            return null;
        }
        try {
            return session.getCurrentControllerInfo();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The car (or Android Auto) sends play a few seconds after connecting, even with Android Auto's "Start music
     * automatically" off. With the setting on, every play from Android Auto that soon after the connect is
     * ignored if it came as a media key: the car can send two (seen 7 s and 11 s after a connect), always as
     * KEYCODE_MEDIA_PLAY, while a tap on Play on Android Auto's screen calls onPlay directly and still plays.
     */
    private boolean isConnectAutoPlay() {
        if (!prefs.getBoolean(SettingsActivity.IGNORE_CONNECT_PLAY_PREF_KEY, false) ||
                0==lastAutoConnect || SystemClock.elapsedRealtime() - lastAutoConnect > CONNECT_PLAY_IGNORE_MS) {
            return false;
        }
        androidx.media.MediaSessionManager.RemoteUserInfo info = controllerInfo();
        return null!=info && ANDROID_AUTO_PKG.equals(info.getPackageName());
    }

    // Whether the callback being run was dispatched from one of these media keys (consumes the key).
    private boolean fromMediaKey(int... codes) {
        if (SystemClock.elapsedRealtime() - mediaKeyAt > MEDIA_KEY_DISPATCH_MS) {
            return false;
        }
        for (int code : codes) {
            if (code == mediaKeyCode) {
                mediaKeyAt = 0;
                return true;
            }
        }
        return false;
    }

    private void requestActiveStatus(String reason) {
        if (null!=cometClient && !Utils.isEmpty(MainActivity.activePlayer)) {
            Utils.debug("Re-reading the status: " + reason);
            cometClient.getPlayerStatus(MainActivity.activePlayer);
        }
    }

    // Main thread. See RESUME_RECHECK_MS.
    private void scheduleStatusChecks(PlayerStatus status) {
        boolean playing = null!=status && !Utils.isEmpty(status.id) && status.id.equals(MainActivity.activePlayer) &&
                status.isPlaying;
        if (playing && !status.id.equals(playingStatusPlayer)) {
            handler.removeCallbacks(resumeCheck);
            for (long delay : RESUME_RECHECK_MS) {
                handler.postDelayed(resumeCheck, delay);
            }
        }
        playingStatusPlayer = playing ? status.id : null;
        checkStuckTrack(playing ? status : null);
        if (!playing || status.duration <= 0) {
            handler.removeCallbacks(staleTimeCheck);
            handler.removeCallbacks(trackEndCheck);
            staleTimeChecks = 0;
            return;
        }
        if (status.time >= status.duration - 500) {
            handler.removeCallbacks(trackEndCheck);
            if (staleTimeChecks < STALE_TIME_MAX_CHECKS) {
                staleTimeChecks++;
                handler.removeCallbacks(staleTimeCheck);
                handler.postDelayed(staleTimeCheck, STALE_TIME_RECHECK_MS);
            }
            return;
        }
        staleTimeChecks = 0;
        handler.removeCallbacks(staleTimeCheck);
        handler.removeCallbacks(trackEndCheck);
        handler.postDelayed(trackEndCheck, status.duration - status.time + TRACK_END_RECHECK_MS);
    }

    // Main thread, from scheduleStatusChecks: null when the active player isn't playing.
    private void checkStuckTrack(PlayerStatus status) {
        handler.removeCallbacks(stuckCheck);
        long now = SystemClock.elapsedRealtime();
        boolean stuck = null!=status && carConnected && stuckTrack.check(status.id, status.trackId,
                status.playlistIndex, true, status.time, status.duration, status.pushed, now);
        if (null==status || !carConnected) {
            stuckTrack.check(null, 0, -1, false, 0, 0, false, now);
            return;
        }
        if (stuck) {
            Utils.warn("Stuck at the end of the track (" + status.title + ", index " + status.playlistIndex +
                    ") for " + stuckTrack.stuckFor(now) / 1000 + " s, skipping to the next track");
            sendCommand(NEXT_COMMAND);
            return;
        }
        long wait = stuckTrack.msUntilCheck(now);
        if (wait >= 0) {
            handler.postDelayed(stuckCheck, wait + 100);
        }
    }

    private synchronized MediaSessionCompat.Callback getMediaSessionCallback() {
        if (null==mediaSessionCallback) {
            mediaSessionCallback = new MediaSessionCompat.Callback() {
                // Media keys (e.g. a car's buttons) arrive here before onPlay/onPause; a tap on Android Auto's
                // screen calls those directly. Logged to tell the car's own play (after it is switched off and on
                // with Android Auto still connected) from the driver's.
                @Override
                public boolean onMediaButtonEvent(Intent mediaButtonEvent) {
                    KeyEvent event = mediaButtonEvent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                    if (null!=event) {
                        Utils.debug(KeyEvent.keyCodeToString(event.getKeyCode()) + " " +
                                (KeyEvent.ACTION_DOWN==event.getAction() ? "down" : "up") + ", repeat:" +
                                event.getRepeatCount() + ", device:" + event.getDeviceId() + ", source:0x" +
                                Integer.toHexString(event.getSource()) + ", from " + controllerName());
                    }
                    if (null!=event && KeyEvent.ACTION_DOWN==event.getAction()) {
                        mediaKeyCode = event.getKeyCode();
                        mediaKeyAt = SystemClock.elapsedRealtime();
                    }
                    return super.onMediaButtonEvent(mediaButtonEvent);
                }

                @Override
                public void onPlay() {
                    boolean key = fromMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                            KeyEvent.KEYCODE_HEADSETHOOK);
                    Utils.debug("from " + controllerName() + (key ? " (media key)" : ""));
                    if (key && isConnectAutoPlay()) {
                        Utils.debug("Ignoring play on car connect");
                        return;
                    }
                    playOnPlayer(() -> {
                        if (null!=carResume) {
                            checkCarResume(true);
                        } else {
                            playCurrent();
                        }
                    });
                }

                @Override
                public void onPause() {
                    boolean key = fromMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                            KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_STOP);
                    Utils.debug("from " + controllerName() + (key ? " (media key)" : ""));
                    // Keep the first pause until the player plays again: the car's own pause at switch-off must
                    // not replace the user's earlier one.
                    if (0==pausedHereAt || !Utils.isEmpty(MainActivity.activePlayer) &&
                            !MainActivity.activePlayer.equals(pausedHerePlayer)) {
                        pausedHereAt = SystemClock.elapsedRealtime();
                        pausedHereByKey = key;
                        pausedHerePlayer = MainActivity.activePlayer;
                    }
                    cancelPendingPlay("paused");
                    sendCommand(PAUSE_COMMAND);
                }

                @Override
                public void onSkipToNext() {
                    sendCommand(NEXT_COMMAND);
                }

                @Override
                public void onSkipToPrevious() {
                    sendCommand(PREV_COMMAND);
                }

                @Override
                public void onSeekTo(long pos) {
                    sendCommand(new String[]{"time", Double.toString(pos / 1000.0)});
                }

                @Override
                public void onSkipToQueueItem(long id) {
                    // Queue item IDs are LMS playlist indexes
                    clearCarResume("queue item played");
                    playOnPlayer(() -> sendCommand(new String[]{"playlist", "index", Long.toString(id)}));
                }

                @Override
                public void onPlayFromMediaId(String mediaId, Bundle extras) {
                    Utils.debug("playFromMediaId: " + mediaId);
                    if (mediaId.startsWith("player/") || mediaId.startsWith("library/")) {
                        // A tapped player or library entry: select it, nothing is played.
                        boolean player = mediaId.startsWith("player/");
                        getBrowseExecutor().execute(() -> {
                            if (getBrowseHelper().selectMediaId(mediaId)) {
                                handler.post(() -> selectionChanged(player));
                            }
                        });
                        return;
                    }
                    if (LmsBrowseHelper.isQueueAdd(mediaId)) {
                        // Adding counts as playing (with "Only control default" the player is switched on, or
                        // its app started, first), as adding to an empty queue starts playback.
                        PlayRequests.Request request = newPlayRequest();
                        // Checked on the main thread, then added on the browse executor (it reads the queue first).
                        getBrowseExecutor().execute(() -> switchOnForPlay(request, () -> getBrowseExecutor().execute(() -> {
                            if (playRequests.isWanted(request, MainActivity.activePlayer)) {
                                handler.post(getBrowseHelper().addToQueue(mediaId)
                                        ? ControlService.this::playbackRequested : commandStatusRefresh);
                            }
                        })));
                        return;
                    }
                    clearCarResume("played from browse");
                    PlayRequests.Request request = newPlayRequest();
                    if (LmsBrowseHelper.isCopyQueue(mediaId)) {
                        // Checked on the main thread, then copied on the browse executor (many requests, each
                        // waited for), checked again there: a Pause before the queue is replaced leaves it as it
                        // was, one while it is being replaced keeps the copy but doesn't play it.
                        getBrowseExecutor().execute(() -> switchOnForPlay(request, () -> getBrowseExecutor().execute(() -> {
                            if (QueueCopy.Result.NOT_COPIED!=getBrowseHelper().copyQueue(mediaId,
                                    () -> playRequests.isWanted(request, MainActivity.activePlayer))) {
                                handler.post(ControlService.this::playbackRequested);
                            }
                        })));
                        return;
                    }
                    getBrowseExecutor().execute(() -> switchOnForPlay(request, () -> {
                        if (getBrowseHelper().playMediaId(mediaId)) {
                            playbackRequested();
                        }
                    }));
                }

                @Override
                public void onPlayFromSearch(String query, Bundle extras) {
                    Utils.debug("playFromSearch: " + query);
                    if (Utils.isEmpty(query)) {
                        playOnPlayer(() -> sendCommand(PLAY_COMMAND));
                        return;
                    }
                    clearCarResume("played from search");
                    PlayRequests.Request request = newPlayRequest();
                    getBrowseExecutor().execute(() -> {
                        // Searched first: a Pause during a slow search still stops the play.
                        List<MediaBrowserCompat.MediaItem> results = getBrowseHelper().search(query);
                        switchOnForPlay(request, () -> {
                            for (MediaBrowserCompat.MediaItem item : results) {
                                if (item.isPlayable() && getBrowseHelper().playMediaId(item.getMediaId())) {
                                    playbackRequested();
                                    return;
                                }
                            }
                            Utils.debug("No playable search result for: " + query);
                        });
                    });
                }

                @Override
                public void onCustomAction(String action, Bundle extras) {
                    if (ACTION_QUIT.equals(action)) {
                        quit();
                    } else if (ACTION_POWER.equals(action)) {
                        powerPressed();
                    } else if (ACTION_SHUFFLE.equals(action)) {
                        // Toggle LMS's shuffle mode (it then lists the queue in the shuffled order; off restores it).
                        if (null!=lastStatus) {
                            sendCommand(new String[]{"playlist", "shuffle", 0==lastStatus.shuffle ? "1" : "0"});
                        }
                    } else if (ACTION_RATE.equals(action)) {
                        if (canRate()) {
                            long now = SystemClock.elapsedRealtime();
                            boolean doubleTap = now - lastRateTap < RATE_DOUBLE_TAP_MS;
                            // A third quick tap starts a new cycle rather than another double tap.
                            lastRateTap = doubleTap ? 0 : now;
                            setRating(doubleTap ? 0 : Ratings.nextStars(lastStatus.rating));
                        }
                    }
                }
            };
        }
        return mediaSessionCallback;
    }

    // Playback was started from the browse tree or search, not via sendCommand(): also re-read the status
    // rather than relying on the CometD push, which can go silent and leave Now Playing on the old track.
    // LMS may still be loading the tracks after the first read, so read again a bit later.
    private void playbackRequested() {
        setBuffering();
        if (null!=cometClient && !cometClient.isConnected() && Utils.isNetworkConnected(this)) {
            cometClient.connect();
        }
        handler.removeCallbacks(commandStatusRefresh);
        handler.postDelayed(commandStatusRefresh, COMMAND_STATUS_REFRESH_MS);
        handler.postDelayed(commandStatusRefresh, PLAY_STATUS_REFRESH_MS);
    }

    private void setBuffering() {
        if (null!=mediaSession) {
            publishedKey = null; // the next status is published whatever it says
            mediaSession.setPlaybackState(playbackStateBuilder(
                    PlaybackStateCompat.STATE_BUFFERING, 0, 0f).build());
        }
    }

    private PlaybackStateCompat.Builder playbackStateBuilder(int state, long position, float speed) {
        PlaybackStateCompat.Builder builder = new PlaybackStateCompat.Builder()
                .setState(state, position, speed)
                .setActions(PlaybackStateCompat.ACTION_PLAY | PlaybackStateCompat.ACTION_PAUSE
                        | PlaybackStateCompat.ACTION_SKIP_TO_NEXT | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackStateCompat.ACTION_SEEK_TO | PlaybackStateCompat.ACTION_PLAY_PAUSE
                        | PlaybackStateCompat.ACTION_SKIP_TO_QUEUE_ITEM
                        | PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID | PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH);
        if (null!=lastStatus && lastStatus.playlistIndex >= 0 && null!=lastStatus.id && lastStatus.id.equals(MainActivity.activePlayer)) {
            builder.setActiveQueueItemId(lastStatus.playlistIndex);
        }
        // Single rating button that cycles Unrated -> 5..1 stars. (Android Auto's overflow menu
        // shows only 5 icon-only entries and can't be dismissed, so it is no use as a picker.)
        if (canRate()) {
            int rating = lastStatus.rating;
            builder.addCustomAction(ACTION_RATE, getString(R.string.rating) + " " + Ratings.stars(rating),
                    ratingIcon(Ratings.roundedStars(rating)));
        }
        // Android Auto draws custom action icons in one colour, so the state is shown by the icon's shape.
        boolean powered = null!=lastStatus && lastStatus.powered && null!=lastStatus.id && lastStatus.id.equals(MainActivity.activePlayer);
        builder.addCustomAction(ACTION_POWER, getString(R.string.power), powered ? R.drawable.ic_power_on : R.drawable.ic_power_off);
        if (null!=lastStatus && lastStatus.playlistIndex >= 0 && null!=lastStatus.id && lastStatus.id.equals(MainActivity.activePlayer)) {
            builder.addCustomAction(ACTION_SHUFFLE, getString(R.string.shuffle),
                    0==lastStatus.shuffle ? R.drawable.ic_shuffle_off : R.drawable.ic_shuffle);
        }
        // In the car Android Auto restarts the app straight away, so Quit would only restart the player app.
        if (!carConnected) {
            builder.addCustomAction(ACTION_QUIT, getString(R.string.quit), R.drawable.ic_action_quit);
        }
        return builder;
    }

    // The rating button's icon shows the current rating, as Android Auto doesn't display action labels.
    private static int ratingIcon(int stars) {
        switch (stars) {
            case 1: return R.drawable.ic_rating_1;
            case 2: return R.drawable.ic_rating_2;
            case 3: return R.drawable.ic_rating_3;
            case 4: return R.drawable.ic_rating_4;
            case 5: return R.drawable.ic_rating_5;
            default: return R.drawable.ic_star_border;
        }
    }

    private boolean canRate() {
        return Boolean.TRUE.equals(ratingsSupported) && null!=lastStatus && lastStatus.trackId > 0 &&
                null!=lastStatus.id && lastStatus.id.equals(MainActivity.activePlayer);
    }

    private void checkRatingsSupport() {
        if (null!=ratingsSupported || checkingRatingsSupport) {
            return;
        }
        checkingRatingsSupport = true;
        getBrowseExecutor().execute(() -> {
            // Any failure counts as "not installed" until the next reconnect resets the check, so a
            // slow or unreachable server doesn't get re-queried (blocking browsing) on every status update.
            boolean supported = false;
            try {
                if (null==rpc) {
                    rpc = new JsonRpc(getApplicationContext());
                }
                JSONObject response = rpc.sendMessageSync("", new String[]{"can", "ratingslight", "setrating", "?"}, 5000);
                JSONObject result = null==response ? null : response.optJSONObject("result");
                supported = null!=result && 1 == result.optInt("_can", 0);
            } catch (Exception e) {
                Utils.debug("Failed to check for Ratings Light: " + e.getMessage());
            }
            boolean value = supported;
            handler.post(() -> {
                checkingRatingsSupport = false;
                ratingsSupported = value;
                if (value) {
                    updateMediaSession();
                }
            });
        });
    }

    private void clearQueue() {
        if (null!=queuePlayer && null!=mediaSession) {
            mediaSession.setQueue(null);
        }
        queuePlayer = null;
        queueTimestamp = -1;
        queueStart = -1;
        queueTotal = 0;
        queueTitle = null;
    }

    // "Queue · 12 of 87": Android Auto shows the queue title above the list as one line of text. Only set when
    // it changes, like the rest of the session.
    private void updateQueueTitle() {
        if (null==mediaSession) {
            return;
        }
        String title = null!=lastStatus && lastStatus.id.equals(queuePlayer) && lastStatus.playlistIndex >= 0 &&
                queueTotal > 0
                ? getString(R.string.queue_position, lastStatus.playlistIndex + 1, queueTotal)
                : getString(R.string.queue);
        if (!title.equals(queueTitle)) {
            queueTitle = title;
            mediaSession.setQueueTitle(title);
        }
    }

    // Reload the queue when the player or playlist changes, or the current track leaves the shown window.
    private void updateQueue() {
        final String player = lastStatus.id;
        final int current = lastStatus.playlistIndex;
        final double timestamp = lastStatus.playlistTimestamp;
        if (current < 0) {
            clearQueue();
            return;
        }
        if (queueLoading || (player.equals(queuePlayer) && timestamp == queueTimestamp &&
                PlayQueue.windowStart(current, queueTotal) == queueStart)) {
            return;
        }
        queueLoading = true;
        Utils.debug("Loading the play queue (" + player + ", index " + current + ")");
        final int start = PlayQueue.windowStart(current, player.equals(queuePlayer) && timestamp == queueTimestamp ? queueTotal : Integer.MAX_VALUE);
        getBrowseExecutor().execute(() -> {
            List<MediaSessionCompat.QueueItem> items = null;
            int total = 0;
            int loadedStart = start;
            try {
                if (null==rpc) {
                    rpc = new JsonRpc(getApplicationContext());
                }
                JSONObject response = rpc.sendMessageSync(player, new String[]{"status", Integer.toString(start),
                        Integer.toString(PlayQueue.MAX_ITEMS), "tags:acdlKN"}, 10000);
                JSONObject result = null==response ? null : response.optJSONObject("result");
                if (null!=result) {
                    total = result.optInt("playlist_tracks", 0);
                    if (start > 0 && start != PlayQueue.windowStart(current, total)) {
                        // First load of a large queue - fetch again now the size is known.
                        loadedStart = PlayQueue.windowStart(current, total);
                        response = rpc.sendMessageSync(player, new String[]{"status", Integer.toString(loadedStart),
                                Integer.toString(PlayQueue.MAX_ITEMS), "tags:acdlKN"}, 10000);
                        result = null==response ? null : response.optJSONObject("result");
                    }
                }
                JSONArray loop = null==result ? null : result.optJSONArray("playlist_loop");
                if (null!=loop) {
                    items = new ArrayList<>();
                    for (int i = 0; i < loop.length(); i++) {
                        JSONObject track = loop.getJSONObject(i);
                        long index = track.optLong("playlist index", loadedStart + i);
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
                            desc.setIconUri(ArtworkProvider.wrap(getApplicationContext(),
                                    "music/" + coverId + "/cover_300x300_f"));
                        }
                        items.add(new MediaSessionCompat.QueueItem(desc.build(), index));
                    }
                }
            } catch (Exception e) {
                Utils.debug("Failed to load play queue: " + e.getMessage());
            }
            final List<MediaSessionCompat.QueueItem> queue = items;
            final int queueSize = total;
            final int queueFrom = loadedStart;
            handler.post(() -> {
                queueLoading = false;
                if (null==mediaSession || null==queue || !player.equals(MainActivity.activePlayer)) {
                    return;
                }
                mediaSession.setQueue(queue);
                queuePlayer = player;
                queueTimestamp = timestamp;
                queueStart = queueFrom;
                queueTotal = queueSize;
                updateQueueTitle();
                // Status may have moved on while loading (e.g. next track) - re-check.
                if (null!=lastStatus && lastStatus.id.equals(player)) {
                    updateQueue();
                }
            });
        });
    }

    private void setRating(int stars) {
        if (!canRate() || stars < 0 || stars > Ratings.MAX_STARS) {
            return;
        }
        final String player = MainActivity.activePlayer;
        sendCommand(new String[]{"ratingslight", "setrating", "track_id:" + lastStatus.trackId, "rating:" + stars});
        // Show the new rating immediately, then re-read the status to pick up what the server stored.
        lastStatus.rating = stars * 20;
        updateMediaSession();
        handler.postDelayed(() -> {
            if (null!=cometClient && player.equals(MainActivity.activePlayer)) {
                cometClient.getPlayerStatus(player);
            }
        }, RATING_REFRESH_MS);
    }

    private void networkConnectivityChanged() {
        Utils.debug("");
        resetBrowseHelper();
        if (Utils.isNetworkConnected(this)) {
            cometClient.setPlayer(MainActivity.activePlayer);
            cometClient.connect();
        } else {
            lastStatus = null;
            cometClient.disconnect();
        }
        updateNotification();
    }

    public synchronized void updatePlayerStatus(PlayerStatus status) {
        lastStatusAt = SystemClock.elapsedRealtime();
        if (null!=cometClient && cometClient.isConnected() && null!=status && (null==lastStatus || (status.id.equals(lastStatus.id) && !lastStatus.isPlaying && status.isPlaying))) {
            cometClient.getPlayerStatus(status.id);
        }
        if (null!=status && (status.isPlaying || (null!=lastStatus && lastStatus.isPlaying && status.id.equals(lastStatus.id)))) {
            playingPlayer = status.id;
            playingSeenAt = SystemClock.elapsedRealtime();
        }
        checkStoppedWhilePaused(status);
        CarResumeRace race = carResumeRace;
        if (null!=race && null!=status && race.playerId.equals(status.id) && null!=status.mode &&
                !"play".equals(status.mode)) {
            handler.post(() -> endCarResumeRace(race, "the player is " + status.mode));
        }
        lastStatus = status;
        checkResumePosition(status);
        handler.post(() -> {
            if (null!=status && status.isPlaying && 0!=pausedHereAt && status.id.equals(pausedHerePlayer) &&
                    SystemClock.elapsedRealtime() - pausedHereAt > 3000) {
                pausedHereAt = 0; // playing again
            }
            scheduleStatusChecks(status);
        });
        handler.post(() -> carResumeStatus(status));
        handler.post(this::updateNotification);
        handler.post(this::updateMediaSession);
    }

    // What was last published to the media session (see updateMediaSession).
    private String publishedKey;
    private long publishedPosition;
    private long publishedAt;
    private float publishedSpeed;
    private static final long POSITION_DRIFT_MS = 2000;

    private void updateMediaSession() {
        if (null==mediaSession) {
            return;
        }
        configurePlaybackVolume();
        if (null==lastStatus || Utils.isEmpty(lastStatus.id) ||
                !lastStatus.id.equals(MainActivity.activePlayer)) {
            publishedKey = null;
            mediaSession.setPlaybackState(playbackStateBuilder(
                    PlaybackStateCompat.STATE_NONE, 0, 0f).build());
            String playerName = Utils.isEmpty(MainActivity.activePlayerName) ?
                    getString(R.string.no_player) : MainActivity.activePlayerName;
            mediaSession.setMetadata(new MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE,
                            getString(R.string.notification_meta_text))
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, playerName)
                    .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, getFallback())
                    .putBitmap(MediaMetadataCompat.METADATA_KEY_ART, getFallback())
                    .build());
            clearQueue();
            return;
        }
        int state = "play".equals(lastStatus.mode) ? PlaybackStateCompat.STATE_PLAYING :
                ("pause".equals(lastStatus.mode) ? PlaybackStateCompat.STATE_PAUSED : PlaybackStateCompat.STATE_STOPPED);
        PlaybackStateCompat playbackState = playbackStateBuilder(state, displayTime(lastStatus),
                PlaybackStateCompat.STATE_PLAYING==state ? 1.0f : 0f).build();

        String coverUrl = lastStatus.cover;
        boolean coverChanged = (null==coverUrl && null!=currentCoverUrl) ||
                (null!=coverUrl && !coverUrl.equals(currentCoverUrl));
        if (coverChanged) {
            currentCoverUrl = coverUrl;
            currentCoverBitmap = null;
            if (!Utils.isEmpty(coverUrl)) {
                getBrowseExecutor().execute(() -> fetchCoverArt(coverUrl));
            }
        }

        MediaMetadataCompat.Builder meta = new MediaMetadataCompat.Builder();
        if (!Utils.isEmpty(lastStatus.title)) {
            meta.putString(MediaMetadataCompat.METADATA_KEY_TITLE, lastStatus.title)
                    .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, lastStatus.title);
        }
        checkRatingsSupport();
        updateQueue();
        updateQueueTitle();
        // No star text here: Android Auto shows the same subtitle in Now Playing and the split-screen
        // card, so the rating is shown only by the rating button's icon.
        String artist = lastStatus.artist;
        if (!lastStatus.powered) {
            // Android Auto has no place for other text in Now Playing, so the warning goes in the subtitle.
            artist = getString(R.string.player_off) + (Utils.isEmpty(artist) ? "" : " · " + artist);
        }
        if (!Utils.isEmpty(artist)) {
            meta.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
                    .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, artist);
        }
        if (!Utils.isEmpty(lastStatus.album)) {
            meta.putString(MediaMetadataCompat.METADATA_KEY_ALBUM, lastStatus.album);
        }
        if (lastStatus.duration > 0) {
            meta.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, lastStatus.duration);
        }
        Bitmap artwork = null==currentCoverBitmap ? getFallback() : currentCoverBitmap;
        meta.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artwork)
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ART, artwork);

        // Android Auto redraws Now Playing and its queue list (back at the top) on every update, and the status
        // is read every few seconds now: only publish what changed, or a position that has drifted.
        String key = sessionKey(playbackState) + "|" + lastStatus.title + "|" + artist + "|" + lastStatus.album + "|" +
                lastStatus.duration + "|" + System.identityHashCode(artwork);
        long now = SystemClock.elapsedRealtime();
        long expected = publishedPosition + (long) ((now - publishedAt) * publishedSpeed);
        if (key.equals(publishedKey) && Math.abs(playbackState.getPosition() - expected) < POSITION_DRIFT_MS) {
            return;
        }
        publishedKey = key;
        publishedPosition = playbackState.getPosition();
        publishedSpeed = playbackState.getPlaybackSpeed();
        publishedAt = now;
        mediaSession.setPlaybackState(playbackState);
        mediaSession.setMetadata(meta.build());
    }

    private static String sessionKey(PlaybackStateCompat state) {
        StringBuilder key = new StringBuilder();
        key.append(state.getState()).append('|').append(state.getActiveQueueItemId()).append('|').append(state.getActions());
        if (null!=state.getCustomActions()) {
            for (PlaybackStateCompat.CustomAction action : state.getCustomActions()) {
                key.append('|').append(action.getAction()).append(':').append(action.getName()).append(':').append(action.getIcon());
            }
        }
        return key.toString();
    }

    private synchronized Bitmap getFallback() {
        if (null==fallbackBitmap) {
            fallbackBitmap = BitmapFactory.decodeResource(getResources(), R.drawable.notification_image);
        }
        return fallbackBitmap;
    }

    private void fetchCoverArt(String url) {
        try {
            URL coverUrl = new URL(url);
            URLConnection connection = coverUrl.openConnection();
            connection.setConnectTimeout(COVER_TIMEOUT_MS);
            connection.setReadTimeout(COVER_TIMEOUT_MS);
            SharedPreferences preferences = null==prefs ?
                    PreferenceManager.getDefaultSharedPreferences(getApplicationContext()) : prefs;
            ServerDiscovery.Server server = new ServerDiscovery.Server(
                    preferences.getString(SettingsActivity.SERVER_PREF_KEY, null));
            int coverPort = coverUrl.getPort()<0 ? coverUrl.getDefaultPort() : coverUrl.getPort();
            if (null!=server.ip && server.ip.equalsIgnoreCase(coverUrl.getHost()) && server.port==coverPort) {
                String user = preferences.getString(LMS_USERNAME_KEY, "");
                String pass = preferences.getString(LMS_PASSWORD_KEY, "");
                if (!user.isEmpty() && !pass.isEmpty()) {
                    connection.setRequestProperty("Authorization", "Basic " + B64Code.encode(user + ":" + pass));
                }
            }
            Bitmap bitmap;
            try (InputStream in = connection.getInputStream()) {
                bitmap = decodeCover(in);
            }
            if (null!=bitmap) {
                handler.post(() -> {
                    if (url.equals(currentCoverUrl)) {
                        currentCoverBitmap = bitmap;
                        updateMediaSession();
                    }
                });
            }
        } catch (Exception e) {
            Utils.debug("Failed to fetch cover art: " + e.getMessage());
        }
    }

    private static Bitmap decodeCover(InputStream stream) throws IOException {
        byte[] data;
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            data = out.toByteArray();
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        if (opts.outWidth <= 0 || opts.outHeight <= 0) {
            return null;
        }
        int sampleSize = 1;
        while (Math.max(opts.outWidth, opts.outHeight) / (sampleSize * 2) >= MAX_COVER_SIZE) {
            sampleSize *= 2;
        }
        opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize;
        Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        if (null==bitmap) {
            return null;
        }
        int largest = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (largest > MAX_COVER_SIZE) {
            float scale = (float) MAX_COVER_SIZE / largest;
            Bitmap scaled = Bitmap.createScaledBitmap(bitmap,
                    Math.round(bitmap.getWidth() * scale), Math.round(bitmap.getHeight() * scale), true);
            if (scaled != bitmap) {
                bitmap.recycle();
            }
            bitmap = scaled;
        }
        return bitmap;
    }

    @Override
    public IBinder onBind(Intent intent) {
        if (null!=intent && SERVICE_INTERFACE.equals(intent.getAction())) {
            return super.onBind(intent);
        }
        Utils.debug("");
        if (foregroundRefused) {
            createNotification();
        }
        return messenger.getBinder();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Utils.debug("");
        cometClient = new CometClient(this);
        mediaSession = new MediaSessionCompat(getApplicationContext(), "Lyrion");
        mediaSession.setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS |
                MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mediaSession.setCallback(getMediaSessionCallback());
        mediaSession.setActive(true);
        mediaSession.setPlaybackState(playbackStateBuilder(
                PlaybackStateCompat.STATE_NONE, 0, 0f).build());
        setSessionToken(mediaSession.getSessionToken());
        PreferenceManager.getDefaultSharedPreferences(getApplicationContext()).registerOnSharedPreferenceChangeListener(prefsListener);
        startForegroundService();
        carConnectionReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                checkCarConnection();
            }
        };
        ContextCompat.registerReceiver(this, carConnectionReceiver, new IntentFilter(CAR_CONNECTION_UPDATED),
                ContextCompat.RECEIVER_EXPORTED);
        checkCarConnection();
    }

    @Override
    public void onDestroy() {
        Utils.debug("");
        PreferenceManager.getDefaultSharedPreferences(getApplicationContext()).unregisterOnSharedPreferenceChangeListener(prefsListener);
        if (null!=connectionChangeListener) {
            unregisterReceiver(connectionChangeListener);
            connectionChangeListener = null;
        }
        if (null!=carConnectionReceiver) {
            unregisterReceiver(carConnectionReceiver);
            carConnectionReceiver = null;
        }
        if (null!=cometClient) {
            cometClient.disconnect();
        }
        if (null!=browseExecutor) {
            browseExecutor.shutdownNow();
            browseExecutor = null;
        }
        if (null!=carStateExecutor) {
            carStateExecutor.shutdownNow();
            carStateExecutor = null;
        }
        cancelPlayerAvailabilityCheck();
        handler.removeCallbacks(autoPlayerCheck);
        handler.removeCallbacks(commandStatusRefresh);
        browseHelper = null;
        if (null!=mediaSession) {
            mediaSession.setActive(false);
            mediaSession.release();
            mediaSession = null;
        }
        unregisterCallStateListener();
        stopForeground(true);
        isRunning = false;
        super.onDestroy();
    }

    private void sendCommand(String[] command) {
        if (Utils.isEmpty(MainActivity.activePlayer)) {
            return;
        }
        if (null==rpc) {
            rpc = new JsonRpc(getApplicationContext());
        }
        if (PAUSE_COMMAND == command) {
            pauseSentAt = SystemClock.elapsedRealtime();
        } else if (PLAY_COMMAND == command || NEXT_COMMAND == command || PREV_COMMAND == command ||
                POWER_ON_COMMAND == command || "time".equals(command[0]) ||
                ("playlist".equals(command[0]) && "index".equals(command[1]))) {
            endCarResumeRace(carResumeRace, "playback started from here");
        }
        if (POWER_OFF_COMMAND == command) {
            powerOffSentAt = SystemClock.elapsedRealtime();
        }
        rpc.sendMessage(MainActivity.activePlayer, command);
        if (null!=cometClient && !cometClient.isConnected() && Utils.isNetworkConnected(this)) {
            cometClient.connect();
        }
        // Don't rely only on the CometD push for the result: its streaming connection can go silent for
        // up to a minute before being detected, leaving Android Auto showing a stale state.
        handler.removeCallbacks(commandStatusRefresh);
        handler.postDelayed(commandStatusRefresh, COMMAND_STATUS_REFRESH_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (null!=intent) {
            String action = intent.getAction();
            if (PREV_TRACK.equals(action)) {
                sendCommand(PREV_COMMAND);
            } else if (PLAY_TRACK.equals(action)) {
                sendCommand(PLAY_COMMAND);
            } else if (PAUSE_TRACK.equals(action)) {
                cancelPendingPlay("paused");
                sendCommand(PAUSE_COMMAND);
            } else if (NEXT_TRACK.equals(action)) {
                sendCommand(NEXT_COMMAND);
            } else if (QUIT_APP.equals(action)) {
                quit();
            }
        }
        if (null!=mediaSession) {
            MediaButtonReceiver.handleIntent(mediaSession, intent);
        }
        super.onStartCommand(intent, flags, startId);
        if (foregroundRefused) {
            createNotification();
        }
        if (foregroundRefused) {
            Utils.warn("Not allowed in the foreground, stopping");
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    private void startForegroundService() {
        Utils.debug("");
        notificationManager = NotificationManagerCompat.from(this);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            createNotificationChannel();
        } else {
            notificationBuilder = new NotificationCompat.Builder(this);
        }
        initialiseCometClient();
        configurePlaybackVolume();
        createNotification();
        registerCallStateListener();
        isRunning = true;
    }

    private void initialiseCometClient() {
        if (null==prefs) {
            prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        }
        if (Utils.isEmpty(MainActivity.activePlayer)) {
            MainActivity.activePlayer = prefs.getString(MainActivity.CURRENT_PLAYER_ID_KEY, null);
        }
        applyPlayerRestriction();
        new LocalPlayer(prefs, getApplicationContext()).autoStart(false);
        String setting = prefs.getString(SettingsActivity.NOTIFCATIONS_PREF_KEY, NO_NOTIFICATION);
        notificationType = setting;
        cometClient.setPlayer(MainActivity.activePlayer);
        cometClient.connect();
        startPlayerAvailabilityCheck();
        if (null==connectionChangeListener) {
            connectionChangeListener = new ConnectionChangeListener(this);
            IntentFilter filter = new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION);
            registerReceiver(connectionChangeListener, filter);
        }
    }

    // The active player was changed elsewhere (phone UI or Android Auto's player list) - follow it.
    private void activePlayerChanged() {
        String player = MainActivity.activePlayer;
        if (null==cometClient || Utils.isEmpty(player)) {
            return;
        }
        Utils.debug("Active player changed to " + player);
        cancelPendingPlay("another player selected");
        cancelPlayerAvailabilityCheck();
        cometClient.setPlayer(player);
        if (!cometClient.isConnected() && Utils.isNetworkConnected(this)) {
            cometClient.connect();
        }
        updateMediaSession();
        updateNotification();
        notifyChildrenChanged(LmsBrowseHelper.PLAYERS_ID);
    }

    private void applyPlayerRestriction() {
        String restricted = restrictedPlayer();
        if (null!=restricted && !Utils.isEmpty(MainActivity.activePlayer) &&
                !PlayerAvailability.isDefaultPlayer(prefs, restricted, MainActivity.activePlayer, MainActivity.activePlayerName)) {
            // Don't control a previously used player; the availability check selects the default one.
            MainActivity.activePlayer = null;
            MainActivity.activePlayerName = null;
            if (null!=cometClient) {
                cometClient.setPlayer(null);
            }
        }
    }

    private String restrictedPlayer() {
        if (null==prefs) {
            prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        }
        return PlayerAvailability.restrictedPlayer(prefs);
    }

    private void startPlayerAvailabilityCheck() {
        startPlayerAvailabilityCheck(0);
    }

    private void startPlayerAvailabilityCheck(long delayMs) {
        if (Utils.isEmpty(MainActivity.activePlayer) && null==restrictedPlayer()) {
            return;
        }
        playerAvailabilityDeadline = SystemClock.elapsedRealtime() + delayMs + PLAYER_AVAILABILITY_TIMEOUT_MS;
        playerWasUnavailable = false;
        handler.removeCallbacks(playerAvailabilityCheck);
        handler.postDelayed(playerAvailabilityCheck, delayMs);
    }

    private void cancelPlayerAvailabilityCheck() {
        handler.removeCallbacks(playerAvailabilityCheck);
        playerAvailabilityDeadline = 0;
        playerWasUnavailable = false;
        playerStartPending = false;
        playAfterStart = null;
    }

    // Main thread only (see selectedHere).
    private void saveSelectedPlayer(String playerId) {
        if (playerId.equals(prefs.getString(MainActivity.CURRENT_PLAYER_ID_KEY, null))) {
            return; // unchanged: the listener isn't called
        }
        selectedHere = playerId;
        prefs.edit().putString(MainActivity.CURRENT_PLAYER_ID_KEY, playerId).apply();
    }

    // A play waiting for the player is no longer wanted. Main thread only.
    private void cancelPendingPlay(String reason) {
        playRequests.cancel();
        if (null!=playAfterStart) {
            Utils.debug("Dropping the play waiting for the player: " + reason);
            playAfterStart = null;
        }
    }

    // A new play for the active player, taken when it arrives. Main thread only.
    private PlayRequests.Request newPlayRequest() {
        endCarResumeRace(carResumeRace, "a play arrived");
        return playRequests.next(MainActivity.activePlayer);
    }

    // Runs play on the main thread, only if no Pause, newer play or other player selection came since it was
    // requested. Pause and player selections run on the main thread too, so none can come between this check and
    // the command play sends. Can be run on any thread.
    private Runnable guardPlay(PlayRequests.Request request, Runnable play) {
        return () -> handler.post(() -> {
            if (!playRequests.isWanted(request, MainActivity.activePlayer)) {
                Utils.debug("Dropping play requested for " + request.playerId + ": paused, replaced or another player selected");
                return;
            }
            play.run();
        });
    }

    private void checkPlayerAvailability() {
        final String playerId = MainActivity.activePlayer;
        final String restricted = restrictedPlayer();
        if (Utils.isEmpty(playerId) && null==restricted) {
            return;
        }
        getBrowseExecutor().execute(() -> {
            List<PlayerAvailability.Player> players = fetchPlayers();
            PlayerAvailability.Player player = null==restricted
                    ? PlayerAvailability.findConnectedPlayer(players, playerId)
                    : PlayerAvailability.findConnectedAllowedPlayer(players, restricted);
            handler.post(() -> playerAvailabilityChecked(playerId, restricted, players, player));
        });
    }

    private void playerAvailabilityChecked(String playerId, String restricted, List<PlayerAvailability.Player> players,
                                           PlayerAvailability.Player player) {
        if (!Objects.equals(playerId, MainActivity.activePlayer) || !Objects.equals(restricted, restrictedPlayer())) {
            return;
        }
        if (player != null) {
            PlayerAvailability.rememberDefaultPlayer(prefs, restricted, player.id);
            boolean changed = !player.id.equals(MainActivity.activePlayer);
            if (changed) {
                Utils.debug("Selecting default player " + player.name + ", id:" + player.id);
                MainActivity.activePlayer = player.id;
                saveSelectedPlayer(player.id);
            }
            MainActivity.activePlayerName = player.name;
            boolean started = playerStartPending;
            playerStartPending = false;
            // After starting the player app always reconnect: LMS may still list the player from before.
            if (playerWasUnavailable || changed || started) {
                cometClient.setPlayer(player.id);
                cometClient.reconnect();
            }
            if (started) {
                // Only this phone's player, whose app was started here; a player elsewhere is left as it is.
                if (isLocalPlayer(players, player.id)) {
                    powerOn(player);
                }
                if (null!=playAfterStart) {
                    Runnable play = playAfterStart;
                    playAfterStart = null;
                    // After the power command, which is sent asynchronously
                    handler.postDelayed(() -> getBrowseExecutor().execute(play), COMMAND_STATUS_REFRESH_MS);
                }
            }
            updateMediaSession();
            if (changed) {
                updateNotification();
            }
            if (changed || playerWasUnavailable || started) {
                notifyChildrenChanged(LmsBrowseHelper.PLAYERS_ID); // shows it as connected
            }
            return;
        }
        playerWasUnavailable = true;
        long now = SystemClock.elapsedRealtime();
        if (playerStartPending && autoPlayerStarted && now >= nextPlayerRestart) {
            if (!awaitedPlayerMayBeLocal(players, playerId, restricted)) {
                // e.g. a player at home, or another player app's player: restarting this phone's app won't bring it.
                Utils.debug("Waiting for a player that isn't this phone's, not restarting the player app");
                playerStartPending = false;
            } else if (playerRestarts < MAX_PLAYER_RESTARTS) {
                playerRestarts++;
                nextPlayerRestart = now + PLAYER_RESTART_MS;
                restartPlayerApp();
            } else {
                Utils.debug("Player still not connected, giving up restarting the player app");
                playerStartPending = false;
            }
        }
        if (SystemClock.elapsedRealtime() < playerAvailabilityDeadline) {
            handler.postDelayed(playerAvailabilityCheck, PLAYER_AVAILABILITY_RETRY_MS);
        } else if (null!=restricted) {
            // The default player may start (e.g. Squeezelite on car connect) at any time - keep looking.
            handler.postDelayed(playerAvailabilityCheck, RESTRICTED_PLAYER_RETRY_MS);
        }
    }

    // The player app was started but its player has not appeared in LMS - stop it and start it again.
    private void restartPlayerApp() {
        Utils.debug("Player not connected, restarting the player app (" + playerRestarts + "/" + MAX_PLAYER_RESTARTS + ")");
        LocalPlayer localPlayer = new LocalPlayer(prefs, getApplicationContext());
        localPlayer.stop();
        handler.postDelayed(localPlayer::start, PLAYER_RESTART_DELAY_MS);
    }

    // Switching this phone's player off in LMS makes the Squeezelite app stop its player, after which LMS can't
    // switch it on again. So switching this phone's player on also (re)starts the player app: if the player isn't
    // connected, the player app is started and the player switched on once it connects; otherwise it is switched
    // on, and if it still isn't on shortly after, the player app is restarted.
    private void powerPressed() {
        String playerId = MainActivity.activePlayer;
        if (Utils.isEmpty(playerId)) {
            return;
        }
        PlayerStatus status = lastStatus;
        boolean shownOn = null!=status && playerId.equals(status.id) && status.powered;
        getBrowseExecutor().execute(() -> {
            List<PlayerAvailability.Player> players = fetchPlayers();
            PlayerAvailability.Player player = PlayerAvailability.findPlayer(players, playerId);
            // The status can be stale, so only switch off if LMS also says the player is on.
            boolean switchingOff = shownOn && (null==players || (null!=player && player.connected && player.powered));
            long time = switchingOff && status.trackId > 0 ? fetchResumeTime(playerId) : -1;
            handler.post(() -> {
                if (!playerId.equals(MainActivity.activePlayer)) {
                    return;
                }
                if (switchingOff) {
                    if (time > 0) {
                        saveResumePosition(playerId, status.trackId, time);
                    }
                    sendCommand(POWER_OFF_COMMAND);
                } else {
                    switchOn(players, playerId);
                }
            });
        });
    }

    private void switchOn(List<PlayerAvailability.Player> players, String playerId) {
        if (startPlayerApp(players, playerId, null)) {
            return; // switched on once it connects
        }
        boolean local = isLocalPlayer(players, playerId);
        if (local) {
            // Does nothing if the player app is running, but starts its player if that was stopped.
            new LocalPlayer(prefs, getApplicationContext()).start();
        }
        Utils.debug("Switching on " + playerId);
        sendCommand(POWER_ON_COMMAND);
        if (local) {
            handler.postDelayed(() -> checkSwitchedOn(playerId, null), POWER_ON_CHECK_MS);
        }
    }

    // This phone's player was switched on: if LMS doesn't list it as on and connected, restart the player app and
    // switch the player on (and do play, if set) once it connects.
    private void checkSwitchedOn(String playerId, Runnable play) {
        getBrowseExecutor().execute(() -> {
            List<PlayerAvailability.Player> players = fetchPlayers();
            PlayerAvailability.Player player = PlayerAvailability.findPlayer(players, playerId);
            handler.post(() -> {
                if (!playerId.equals(MainActivity.activePlayer) || null==players ||
                        (null!=player && player.connected && player.powered)) {
                    return;
                }
                Utils.debug("Player still not on after switching it on, restarting the player app");
                autoPlayerStarted = true;
                restartPlayerApp();
                // Not before the restart, which would find the old connection.
                startPlayerAvailabilityCheck(PLAYER_RESTART_DELAY_MS + PLAYER_AVAILABILITY_RETRY_MS);
                playerStartPending = true;
                playAfterStart = play;
                playerRestarts = 0;
                nextPlayerRestart = SystemClock.elapsedRealtime() + PLAYER_RESTART_MS;
                setBuffering();
            });
        });
    }

    // The current position (ms) if LMS is set to pause the player when it is switched off, else -1.
    // Called on the browse executor.
    private long fetchResumeTime(String playerId) {
        try {
            if (null==rpc) {
                rpc = new JsonRpc(getApplicationContext());
            }
            JSONObject response = rpc.sendMessageSync(playerId, new String[]{"playerpref", "powerOnResume", "?"}, 3000);
            JSONObject result = null==response ? null : response.optJSONObject("result");
            if (null==result || !result.optString("_p2").startsWith("PauseOff")) {
                return -1;
            }
            response = rpc.sendMessageSync(playerId, new String[]{"time", "?"}, 3000);
            result = null==response ? null : response.optJSONObject("result");
            return null==result ? -1 : (long) (result.optDouble("_time", 0) * 1000.0);
        } catch (Exception e) {
            Utils.debug("Failed to read the position: " + e.getMessage());
        }
        return -1;
    }

    private synchronized void saveResumePosition(String playerId, long trackId, long time) {
        Utils.debug("Saving position " + Utils.timeStr(time) + " of " + playerId);
        carResumeSeeking = null;
        resumePlayer = playerId;
        resumeTrackId = trackId;
        resumeTime = time;
    }

    // LMS can't seek a stopped player, so until it plays again show the saved position rather than 0:00.
    private synchronized long displayTime(PlayerStatus status) {
        return null!=resumePlayer && resumePlayer.equals(status.id) && !status.isPlaying && status.time < resumeTime &&
                (status.trackId <= 0 || status.trackId == resumeTrackId) ? resumeTime : status.time;
    }

    // LMS stops a paused player that reconnects (its state table: ContinuePlay while paused -> _Stop), e.g. after
    // the phone changed networks, and playing it then starts the track at 0:00. Keep the paused position: it is
    // shown while stopped and seeked to once the track plays (as after Power off). Only when the stop came with a
    // new connection of the player (ReconnectStop): a Stop from a controller is left alone. Not after a Power off
    // from here, which has its own handling (players set to stop at power off are left alone). Called with the
    // status lock held.
    private void checkStoppedWhilePaused(PlayerStatus status) {
        long paused = reconnectStop.check(status, SystemClock.elapsedRealtime());
        if (paused < 0 || (0!=powerOffSentAt && SystemClock.elapsedRealtime() - powerOffSentAt < POWER_OFF_STOP_MS) ||
                status.id.equals(resumePlayer)) {
            return;
        }
        Utils.debug("Stopped by LMS while paused at " + Utils.timeStr(paused) + " (the player reconnected), " +
                "keeping that for the next play");
        saveResumePosition(status.id, status.trackId, paused);
    }

    // Called with the status lock held.
    private void checkResumePosition(PlayerStatus status) {
        if (null==resumePlayer || null==status || !resumePlayer.equals(status.id)) {
            return;
        }
        if (status.trackId > 0 && status.trackId != resumeTrackId) {
            resumePlayer = null; // another track was played
            carResumeSeeking = null;
        } else if (status.isPlaying && status.trackId == resumeTrackId) {
            if (status.duration > 0 && status.time >= status.duration - StuckTrack.AT_END_MS &&
                    resumeTime < status.duration - StuckTrack.AT_END_MS) {
                // Right after a (re)start LMS can report the end of the track until the player's first status:
                // that would skip the seek. Wait for the next one.
                return;
            }
            if (0!=pauseSentAt && SystemClock.elapsedRealtime() - pauseSentAt < PAUSE_STATUS_STALE_MS) {
                Utils.debug("Paused just now, not seeking to " + Utils.timeStr(resumeTime) + " yet");
                return;
            }
            if (status.time < resumeTime - RESUME_TOLERANCE_MS) {
                Utils.debug("Resuming " + status.id + " at " + Utils.timeStr(resumeTime));
                if (null!=carResumeSeeking && carResumeSeeking==carResumeSentFor) {
                    carResumeSent(carResumeSeeking); // the seek after the resume's own play
                }
                rpc.sendMessage(status.id, new String[]{"time", String.valueOf(resumeTime / 1000.0)});
                handler.removeCallbacks(commandStatusRefresh);
                handler.postDelayed(commandStatusRefresh, COMMAND_STATUS_REFRESH_MS);
            }
            resumePlayer = null;
            carResumeSeeking = null;
        }
    }

    // The car disconnected before its resume got to the saved position: the seek would start playback again after
    // the player's pause at the disconnect (a seek plays in LMS), on the phone's speaker. Drop it, and keep the saved
    // state for the next drive (the track is still at its start). Returns whether there was one.
    private synchronized boolean dropCarResumeSeek() {
        CarResume resume = carResumeSeeking;
        if (null==resume) {
            return false;
        }
        carResumeSeeking = null;
        if (resume.player.equals(resumePlayer)) {
            resumePlayer = null;
        }
        Utils.debug("Car disconnected before the resume got to " + Utils.timeStr(resume.time) +
                ": not seeking, keeping it for the next drive");
        prefs.edit().putString(CAR_RESUME_STATE_PREF_KEY, resume.serialize()).apply();
        return true;
    }

    private void carResumeSent(CarResume resume) {
        carResumeSentAt = SystemClock.elapsedRealtime();
        carResumeSentFor = resume;
    }

    private boolean carResumeSentJustNow() {
        return null!=carResumeSentFor && SystemClock.elapsedRealtime() - carResumeSentAt <= CAR_RESUME_RACE_MS;
    }

    // The car disconnected right after the resume's seek was sent: keep its saved state for the next drive, as when
    // the seek hadn't been sent yet (dropCarResumeSeek), rather than saving the position it is only getting to.
    private boolean keepCarResumeState() {
        CarResume resume = carResumeSentFor;
        if (null==resume) {
            return false;
        }
        Utils.debug("Car disconnected right after the resume's seek to " + Utils.timeStr(resume.time) +
                ": keeping it for the next drive");
        prefs.edit().putString(CAR_RESUME_STATE_PREF_KEY, resume.serialize()).apply();
        return true;
    }

    // The car disconnected just after the car resume started playback (its play, then its seek). The player pauses
    // at the disconnect (Squeezelite's "pause on disconnect", or Android Auto taking the audio focus), but LMS ignores
    // a pause while it is still buffering after a play or a seek (its state table: Pause in BUFFERING -> _NoOp), and
    // the track then plays on the phone's speaker (seen 2026-11-26). (A seek reaching LMS after the pause is fine: it
    // keeps a paused player paused.) The resume only plays a player that isn't playing, so pausing it puts it back
    // as it was before the resume, whatever the disconnect does; the saved state is kept for the next drive. Check a
    // few times, as a pause sent while it still buffers is ignored too, but only while the resume's play is still
    // going on: once the player is seen paused or stopped (the disconnect's pause, ours, or someone's Stop), a later
    // play is someone else's, and a play (or seek, skip, Power on) from here is the user's. Main thread.
    private void checkCarResumeRace() {
        if (!carResumeSentJustNow()) {
            return;
        }
        CarResumeRace race = new CarResumeRace(carResumeSentFor.player);
        long since = SystemClock.elapsedRealtime() - carResumeSentAt;
        carResumeSentFor = null;
        carResumeRace = race;
        Utils.debug("Car disconnected " + since + " ms after the resume's command, checking it didn't play again");
        for (int delay : CAR_RESUME_RACE_CHECKS_MS) {
            handler.postDelayed(() -> {
                if (race!=carResumeRace) {
                    return;
                }
                if (carConnected) {
                    endCarResumeRace(race, "the car is connected again"); // playing is fine
                    return;
                }
                if (null==rpc) {
                    rpc = new JsonRpc(getApplicationContext());
                }
                rpc.sendMessage(race.playerId, new String[]{"mode", "?"}, response -> {
                    JSONObject result = null==response ? null : response.optJSONObject("result");
                    String mode = null==result ? null : result.optString("_mode", null);
                    if (null==mode) {
                        return;
                    }
                    handler.post(() -> {
                        if (race!=carResumeRace) {
                            return;
                        }
                        if (!"play".equals(mode)) {
                            endCarResumeRace(race, "the player is " + mode);
                        } else if (!carConnected) {
                            Utils.debug("Playing after the car disconnected right after the resume, pausing " + race.playerId);
                            pauseSentAt = SystemClock.elapsedRealtime();
                            rpc.sendMessage(race.playerId, PAUSE_COMMAND);
                        }
                    });
                });
            }, delay);
        }
        // Over once the last check had time for its answer.
        handler.postDelayed(() -> endCarResumeRace(race, null),
                CAR_RESUME_RACE_CHECKS_MS[CAR_RESUME_RACE_CHECKS_MS.length - 1] + 10000);
    }

    private static final class CarResumeRace {
        final String playerId;

        CarResumeRace(String playerId) {
            this.playerId = playerId;
        }
    }

    // Stops the checks of checkCarResumeRace (reason null: they're over). Main thread.
    private void endCarResumeRace(CarResumeRace race, String reason) {
        if (null==race || race!=carResumeRace) {
            return;
        }
        carResumeRace = null;
        if (null!=reason) {
            Utils.debug("Not checking the resume's play any more: " + reason);
        }
    }

    // If the active player is this phone's and isn't connected, start the player app; the player is switched on
    // (and play, if set, is done on the browse executor) once it connects. Returns false if the player app wasn't
    // started.
    private boolean startPlayerApp(List<PlayerAvailability.Player> players, String playerId, Runnable play) {
        if (null==players || !playerId.equals(MainActivity.activePlayer)) {
            return false;
        }
        PlayerAvailability.Player player = PlayerAvailability.findPlayer(players, playerId);
        if ((null!=player && player.connected) || !isLocalPlayer(players, playerId) ||
                !new LocalPlayer(prefs, getApplicationContext()).start()) {
            return false;
        }
        Utils.debug("Player not connected, started the player app");
        autoPlayerStarted = true;
        startPlayerAvailabilityCheck();
        playerStartPending = true;
        playAfterStart = play;
        playerRestarts = 0;
        nextPlayerRestart = SystemClock.elapsedRealtime() + PLAYER_RESTART_MS;
        setBuffering();
        return true;
    }

    // Whether the player runs on this phone: by its IP (unless several players share it), or by the ID last seen
    // at this phone's IP if a player app is set.
    private boolean isLocalPlayer(List<PlayerAvailability.Player> players, String playerId) {
        return PlayerAvailability.isLocalPlayer(players, playerId, MainActivity.getLocalIpAddresses(),
                prefs.getString(PlayerAvailability.LOCAL_PLAYER_ID_KEY, null), hasPlayerApp());
    }

    // Whether the player waited for (the default player with "Only control default") may be this phone's: it is,
    // or LMS doesn't list it at all (e.g. the player app's first start). The list couldn't be read: assume it may.
    private boolean awaitedPlayerMayBeLocal(List<PlayerAvailability.Player> players, String playerId, String restricted) {
        if (null==players) {
            return true;
        }
        PlayerAvailability.Player awaited = null==restricted
                ? PlayerAvailability.findPlayer(players, playerId)
                : PlayerAvailability.findAllowedPlayer(players, restricted);
        return null==awaited || isLocalPlayer(players, awaited.id);
    }

    private boolean hasPlayerApp() {
        String playerApp = prefs.getString(SettingsActivity.PLAYER_APP_PREF_KEY, null);
        return !Utils.isEmpty(playerApp) && !LocalPlayer.NO_PLAYER.equals(playerApp);
    }

    private void playCurrent() {
        sendCommand(PLAY_COMMAND);
        // Resuming, LMS's first status can still have the old time (seen: the track's end), and
        // nothing is pushed while a track plays on.
        handler.postDelayed(commandStatusRefresh, PLAY_STATUS_REFRESH_MS);
    }

    // "Resume after reconnecting": the car disconnected, remember the active player's track and position.
    private void saveCarState() {
        if (null!=carResume) {
            // Not resumed during this drive: keep the saved state for the next one.
            Utils.debug("Keeping the state saved for " + carResume.player);
            carResume = null;
            return;
        }
        String playerId = MainActivity.activePlayer;
        if (!prefs.getBoolean(SettingsActivity.RESUME_ON_CONNECT_PREF_KEY, false) || Utils.isEmpty(playerId)) {
            return;
        }
        PlayerStatus status = lastStatus;
        long now = SystemClock.elapsedRealtime();
        long sincePlaying = playerId.equals(playingPlayer) ? now - playingSeenAt : -1;
        long sinceUserPause = 0!=pausedHereAt && playerId.equals(pausedHerePlayer) &&
                (!pausedHereByKey || now - pausedHereAt >= KEY_PAUSE_BEFORE_DISCONNECT_MS) ? now - pausedHereAt : -1;
        getBrowseExecutor().execute(() -> {
            CarResume state = fetchCarState(playerId, status, sincePlaying, sinceUserPause);
            Utils.debug("Saving car state: " + state);
            if (null==state) {
                prefs.edit().remove(CAR_RESUME_STATE_PREF_KEY).apply();
            } else {
                prefs.edit().putString(CAR_RESUME_STATE_PREF_KEY, state.serialize()).apply();
            }
        });
    }

    // The player's current track and position, from LMS, or from the last status if LMS can't be reached; null if
    // it wasn't playing (CarResume.wasPlaying; sincePlaying: ms since it was last seen playing, -1 if not).
    // Called on the browse executor.
    // sinceUserPause: ms since the user paused it through this app (see pausedHereAt), -1 if not.
    private CarResume fetchCarState(String playerId, PlayerStatus status, long sincePlaying, long sinceUserPause) {
        try {
            if (null==rpc) {
                rpc = new JsonRpc(getApplicationContext());
            }
            JSONObject response = rpc.sendMessageSync(playerId, new String[]{"status", "-", "1", "tags:"}, 3000);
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

    // The car connected: load the state saved at the last disconnect, to be played once the player is on.
    private void loadCarResume() {
        clearCarResumeState();
        if (!prefs.getBoolean(SettingsActivity.RESUME_ON_CONNECT_PREF_KEY, false)) {
            return;
        }
        // On the browse executor: saving at the last disconnect may still be running there.
        getBrowseExecutor().execute(() -> {
            CarResume resume = CarResume.parse(prefs.getString(CAR_RESUME_STATE_PREF_KEY, null));
            if (null==resume) {
                return;
            }
            handler.post(() -> {
                if (!carConnected) {
                    return;
                }
                Utils.debug("To resume: " + resume);
                carResume = resume;
                carResumeStatus(lastStatus);
            });
        });
    }

    // A status of the active player: resume once the player is on and connected.
    private void carResumeStatus(PlayerStatus status) {
        CarResume resume = carResume;
        if (null==resume || null==status || !resume.player.equals(status.id) || !status.powered ||
                status.playlistIndex < 0) {
            return;
        }
        if (carStateKnown && !carStateConnected) {
            // Only Android Auto's browse bind so far: it binds before the car session is up, and also when the
            // session never comes up (e.g. a car driving off while wireless Android Auto starts), and then no
            // disconnect follows. Wait for the car state to say connected before starting playback.
            return;
        }
        checkCarResume(false);
    }

    // Play from the saved position if the player is where the car left it: the same track current at the same
    // queue index, and not played on past the saved position (a restarted player is at 0:00). If it moved on
    // since, nothing is resumed (and play, a play from a controller during the check, just plays).
    private void checkCarResume(boolean play) {
        carResumePlay |= play;
        CarResume resume = carResume;
        if (play || !carResumeChecking) {
            // A Pause before this counts no more: the latest request is to play (or nothing yet).
            carResumeCancels = playRequests.cancelCount();
        }
        if (null==resume || carResumeChecking) {
            return;
        }
        carResumeChecking = true;
        getBrowseExecutor().execute(() -> {
            boolean ok = false;
            boolean playing = false;
            int current = -1;
            long currentTrack = 0;
            long time = 0;
            try {
                if (null==rpc) {
                    rpc = new JsonRpc(getApplicationContext());
                }
                JSONObject response = rpc.sendMessageSync(resume.player, new String[]{"status", "-", "1", "tags:"}, 3000);
                JSONObject result = null==response ? null : response.optJSONObject("result");
                if (null!=result) {
                    ok = true;
                    playing = "play".equals(result.optString("mode"));
                    current = result.optInt("playlist_cur_index", -1);
                    time = "stop".equals(result.optString("mode")) ? 0 : (long) (result.optDouble("time", 0) * 1000.0);
                    JSONArray loop = result.optJSONArray("playlist_loop");
                    JSONObject track = null==loop ? null : loop.optJSONObject(0);
                    currentTrack = null==track ? 0 : track.optLong("id", 0);
                }
            } catch (Exception e) {
                Utils.debug("Failed to read the status: " + e.getMessage());
            }
            boolean read = ok;
            boolean isPlaying = playing;
            int currentIndex = current;
            long trackId = currentTrack;
            long position = time;
            handler.post(() -> carResumeChecked(resume, read, isPlaying, currentIndex, trackId, position));
        });
    }

    private void carResumeChecked(CarResume resume, boolean ok, boolean playing, int current, long trackId, long time) {
        carResumeChecking = false;
        boolean play = carResumePlay;
        carResumePlay = false;
        if (!carConnected) {
            // The car left during the check: nothing is played (the saved state was kept for the next drive).
            Utils.debug("Car disconnected during the resume check, not resuming");
            return;
        }
        if (carResumeCancels != playRequests.cancelCount()) {
            // Paused (or another player selected) while the status was read: the user doesn't want it to play.
            clearCarResume("paused during the resume check");
            return;
        }
        if (resume != carResume || !ok || !resume.player.equals(MainActivity.activePlayer)) {
            // Cleared meanwhile, or the status couldn't be read (tried again on the next status).
            if (play) {
                playCurrent();
            }
            return;
        }
        String moved = CarResume.movedOn(resume, current, trackId, time);
        if (null!=moved) {
            clearCarResume(moved);
            if (play) {
                playCurrent();
            }
            return;
        }
        clearCarResume("playing from " + Utils.timeStr(resume.time));
        // Seeked to once it plays.
        saveResumePosition(resume.player, resume.trackId, resume.time);
        synchronized (this) {
            carResumeSeeking = resume;
        }
        if (playing) {
            handler.removeCallbacks(commandStatusRefresh);
            handler.post(commandStatusRefresh);
        } else {
            carResumeSent(resume);
            playCurrent();
        }
    }

    private void clearCarResume(String reason) {
        if (null!=carResume) {
            Utils.debug("Car state resumed or dropped: " + reason);
            prefs.edit().remove(CAR_RESUME_STATE_PREF_KEY).apply();
        }
        clearCarResumeState();
    }

    private void clearCarResumeState() {
        carResume = null;
        carResumePlay = false;
    }

    // Main thread only; play is run on the main thread.
    private void playOnPlayer(Runnable play) {
        PlayRequests.Request request = newPlayRequest();
        if (null==restrictedPlayer()) {
            play.run();
            return;
        }
        getBrowseExecutor().execute(() -> switchOnForPlay(request, play));
    }

    // With "Only control default" there's no point playing on the default player while it is switched off: switch
    // it on first, or, if its player app stopped when it was switched off, start that and play once it connects.
    // Playing before it connects would make LMS run through the whole queue, as every track fails at once.
    // Called on the browse executor, with the request taken when the play arrived; play is run on the main thread,
    // now or once the player connects, if it is still wanted then (see guardPlay).
    private void switchOnForPlay(PlayRequests.Request request, Runnable requestedPlay) {
        String playerId = request.playerId;
        Runnable play = guardPlay(request, requestedPlay);
        // Not skipped when the last status says the player is on: that can be stale.
        if (null==restrictedPlayer() || Utils.isEmpty(playerId)) {
            play.run();
            return;
        }
        List<PlayerAvailability.Player> players = fetchPlayers();
        // A Pause or another play may have come while the player list was read: then don't start or switch on
        // the player for this one (play would be dropped anyway).
        if (!playRequests.isWanted(request, MainActivity.activePlayer)) {
            Utils.debug("Not switching on " + playerId + " for a play no longer wanted");
            return;
        }
        PlayerAvailability.Player player = PlayerAvailability.findPlayer(players, playerId);
        if (null==player || !player.connected) {
            handler.post(() -> {
                if (!playRequests.isWanted(request, MainActivity.activePlayer)) {
                    Utils.debug("Not starting the player app for a play no longer wanted");
                    return;
                }
                if (!startPlayerApp(players, playerId, play)) {
                    getBrowseExecutor().execute(play);
                }
            });
            return;
        }
        if (!player.powered) {
            Utils.debug("Switching on " + player.name + " to play");
            try {
                rpc.sendMessageSync(playerId, POWER_ON_COMMAND, 3000);
            } catch (Exception e) {
                Utils.debug("Failed to switch on: " + e.getMessage());
            }
            if (isLocalPlayer(players, playerId)) {
                // If it still isn't on, the player app is restarted and the current track played once it connects.
                Runnable playAgain = guardPlay(request, () -> sendCommand(PLAY_COMMAND));
                handler.postDelayed(() -> checkSwitchedOn(playerId, playAgain), POWER_ON_CHECK_MS);
            }
        }
        play.run();
    }

    // LMS's player list, or null if it couldn't be read. Called on the browse executor.
    private List<PlayerAvailability.Player> fetchPlayers() {
        try {
            if (null==rpc) {
                rpc = new JsonRpc(getApplicationContext());
            }
            JSONObject response = rpc.sendMessageSync("", new String[]{"players", "0", "100"}, 3000);
            JSONObject result = null==response ? null : response.optJSONObject("result");
            if (null!=result) {
                List<PlayerAvailability.Player> players = PlayerAvailability.parse(result.optJSONArray("players_loop"));
                PlayerAvailability.rememberLocalPlayer(prefs, players, MainActivity.getLocalIpAddresses());
                return players;
            }
        } catch (Exception e) {
            Utils.debug("Failed to check players: " + e.getMessage());
        }
        return null;
    }

    // Once the player app is started, the player may be connected but switched off in LMS.
    private void powerOn(PlayerAvailability.Player player) {
        if (player.powered) {
            return;
        }
        Utils.debug("Switching on " + player.name);
        if (null==rpc) {
            rpc = new JsonRpc(getApplicationContext());
        }
        rpc.sendMessage(player.id, POWER_ON_COMMAND);
        handler.removeCallbacks(commandStatusRefresh);
        handler.postDelayed(commandStatusRefresh, COMMAND_STATUS_REFRESH_MS);
    }

    private void checkCarConnection() {
        getCarStateExecutor().execute(() -> {
            int type = -1;
            try (Cursor cursor = getContentResolver().query(CAR_CONNECTION_URI, new String[]{CAR_CONNECTION_STATE}, null, null, null)) {
                if (null!=cursor && cursor.moveToFirst()) {
                    type = cursor.getInt(cursor.getColumnIndexOrThrow(CAR_CONNECTION_STATE));
                }
            } catch (Exception e) {
                Utils.debug("Failed to read car connection state: " + e.getMessage());
            }
            if (type < 0) {
                return;
            }
            boolean connected = CAR_CONNECTION_PROJECTION == type;
            handler.post(() -> {
                // Only a change of the state is a disconnect: when the service starts, the first read can still
                // say disconnected after onGetRoot has already seen the car.
                boolean changed = connected != carStateConnected;
                carStateConnected = connected;
                carStateKnown = true;
                if (connected && changed && carConnected) {
                    carResumeStatus(lastStatus); // the resume waited for this (see carResumeStatus)
                }
                if (connected != carConnected && (connected || changed)) {
                    Utils.debug("Car " + (connected ? "connected" : "disconnected"));
                    if (connected) {
                        androidAutoConnected();
                    } else {
                        carConnected = false;
                        lastAutoConnect = 0; // the debounce is only for repeats within one connection
                        // A play still waiting for the player app would now start on the phone's speaker.
                        cancelPendingPlay("car disconnected");
                        boolean dropped = dropCarResumeSeek();
                        if (!dropped && carResumeSentJustNow()) {
                            dropped = keepCarResumeState();
                        }
                        if (!dropped) {
                            saveCarState();
                        }
                        checkCarResumeRace();
                        updateMediaSession();
                    }
                }
            });
        });
    }

    private void checkRediscover() {
        handler.removeCallbacks(rediscoverCheck);
        if (!carConnected) {
            return;
        }
        handler.postDelayed(rediscoverCheck, REDISCOVER_CHECK_MS);
        getBrowseExecutor().execute(() -> {
            if (getBrowseHelper().rediscoverChanged()) {
                handler.post(() -> {
                    notifyChildrenChanged(LmsBrowseHelper.ALBUMS_REDISCOVER_ID);
                    notifyChildrenChanged(LmsBrowseHelper.RELEASES_GROUP_ID); // an emptied list hides the entry
                });
            }
        });
    }

    /**
     * Android Auto connected: check the selected library, start the player app (if set to auto start), and
     * control it if it is the default player or nothing else is connected. With "Only control default", the
     * player app is restarted if its player does not connect, and the player is switched on.
     */
    private void androidAutoConnected() {
        if (!carConnected) {
            carConnected = true;
            updateMediaSession(); // hides Quit
            handler.post(carStatusPoll);
        }
        long now = SystemClock.elapsedRealtime();
        if (0!=lastAutoConnect && now - lastAutoConnect < AUTO_CONNECT_DEBOUNCE_MS) {
            return;
        }
        lastAutoConnect = now;
        Utils.debug("Android Auto connected");
        loadCarResume();
        getBrowseHelper().prefetchDailyLists();
        handler.removeCallbacks(rediscoverCheck);
        handler.postDelayed(rediscoverCheck, REDISCOVER_CHECK_MS);
        // Queued before Android Auto's first loadChildren, so the root and its lists use a valid selection.
        getBrowseExecutor().execute(() -> {
            if (getBrowseHelper().ensureLibrarySelected()) {
                handler.post(() -> {
                    notifyChildrenChanged(LmsBrowseHelper.ROOT_ID);
                    notifyChildrenChanged(LmsBrowseHelper.LIBRARIES_ID);
                });
            }
        });

        // The player app is only started when "Auto start player" is enabled, as on app start.
        autoPlayerStarted = prefs.getBoolean(SettingsActivity.AUTO_START_PLAYER_APP_PREF_KEY, false) &&
                new LocalPlayer(prefs, getApplicationContext()).start(true);
        if (null!=restrictedPlayer()) {
            // Only the default player may be used - the availability check waits for that one. It is switched on
            // (and its app restarted if it doesn't connect) only if the player app was started here.
            startPlayerAvailabilityCheck();
            playerStartPending = autoPlayerStarted;
            playerRestarts = 0;
            nextPlayerRestart = now + PLAYER_RESTART_MS;
            return;
        }
        cancelPlayerAvailabilityCheck();
        autoPlayerDeadline = now + AUTO_PLAYER_TIMEOUT_MS;
        handler.removeCallbacks(autoPlayerCheck);
        handler.post(autoPlayerCheck);
    }

    private void checkAutoPlayer() {
        getBrowseExecutor().execute(() -> {
            List<PlayerAvailability.Player> players = fetchPlayers();
            handler.post(() -> autoPlayerChecked(players));
        });
    }

    private void autoPlayerChecked(List<PlayerAvailability.Player> players) {
        String defaultPlayer = prefs.getString(SettingsActivity.DEFAULT_PLAYER_PREF_KEY, null);
        defaultPlayer = null==defaultPlayer || defaultPlayer.trim().isEmpty() ? null : defaultPlayer.trim();
        PlayerAvailability.Player active = PlayerAvailability.findConnectedPlayer(players, MainActivity.activePlayer);
        PlayerAvailability.Player local = autoPlayerStarted
                ? PlayerAvailability.findConnectedLocalPlayer(players, MainActivity.getLocalIpAddresses(),
                        prefs.getString(PlayerAvailability.LOCAL_PLAYER_ID_KEY, null), hasPlayerApp())
                : null;
        boolean activeIsDefault = null!=active && null!=defaultPlayer && PlayerAvailability.isAllowed(defaultPlayer, active.id, active.name);

        if (null!=local) {
            boolean localIsDefault = null!=defaultPlayer && PlayerAvailability.isAllowed(defaultPlayer, local.id, local.name);
            PlayerAvailability.Player use = localIsDefault || null==active || local.id.equals(active.id) ? local : active;
            useAutoPlayer(use, use==local);
            return;
        }
        if (autoPlayerStarted && !activeIsDefault && SystemClock.elapsedRealtime() < autoPlayerDeadline) {
            // Give the player app a few seconds to start and register with LMS.
            handler.postDelayed(autoPlayerCheck, PLAYER_AVAILABILITY_RETRY_MS);
            return;
        }
        if (null==active && null!=defaultPlayer && null!=players) {
            active = PlayerAvailability.findConnectedAllowedPlayer(players, defaultPlayer);
        }
        if (null!=active) {
            useAutoPlayer(active, false);
        } else {
            Utils.debug("No connected player for Android Auto");
            startPlayerAvailabilityCheck();
        }
    }

    // switchOn: the player is this phone's, whose app was started for this connect. Any other player (e.g. one at
    // home, switched off on purpose) is only selected, not switched on.
    private void useAutoPlayer(PlayerAvailability.Player player, boolean switchOn) {
        boolean changed = !player.id.equals(MainActivity.activePlayer);
        Utils.debug("Android Auto player " + player.name + ", id:" + player.id + (changed ? " (selected)" : ""));
        MainActivity.activePlayer = player.id;
        MainActivity.activePlayerName = player.name;
        if (changed) {
            saveSelectedPlayer(player.id);
        }
        cancelPlayerAvailabilityCheck();
        // Always reconnect: the status subscription may have been made before the player existed in LMS,
        // leaving it shown as disconnected.
        cometClient.setPlayer(player.id);
        cometClient.reconnect();
        if (switchOn) {
            powerOn(player);
        }
        updateMediaSession();
        updateNotification();
        notifyChildrenChanged(LmsBrowseHelper.PLAYERS_ID);
    }

    private void configurePlaybackVolume() {
        boolean useHardwareVolume = prefs.getBoolean(SettingsActivity.HARDWARE_VOLUME_PREF_KEY, true);
        if (lastUseHardwareVolume==null || lastUseHardwareVolume!=useHardwareVolume) {
            lastUseHardwareVolume = useHardwareVolume;
            if (useHardwareVolume) {
                volumeProvider = null;
                mediaSession.setPlaybackToLocal(AudioManager.STREAM_MUSIC);
            } else {
                volumeProvider = new VolumeProviderCompat(VolumeProviderCompat.VOLUME_CONTROL_ABSOLUTE,
                        100, null!=lastStatus && lastStatus.volume>=0 ? lastStatus.volume : 50) {
                    @Override
                    public void onAdjustVolume(int direction) {
                        Utils.debug(""+direction);
                        if (direction > 0) {
                            sendCommand(incVolumeCommand);
                        } else if (direction < 0) {
                            sendCommand(decVolumeCommand);
                        }
                    }

                    @Override
                    public void onSetVolumeTo(int volume) {
                        Utils.debug(""+volume);
                        sendCommand(new String[]{"mixer", "volume", Integer.toString(volume)});
                        setCurrentVolume(volume);
                    }
                };
                mediaSession.setPlaybackToRemote(volumeProvider);
            }
        } else if (null!=volumeProvider && null!=lastStatus && lastStatus.volume>=0) {
            volumeProvider.setCurrentVolume(lastStatus.volume);
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private void createNotificationChannel() {
        Utils.debug("");
        notificationManager = NotificationManagerCompat.from(this);
        NotificationChannel chan = new NotificationChannel(NOTIFICATION_CHANNEL_ID, getApplicationContext().getResources().getString(R.string.main_notification), NotificationManager.IMPORTANCE_LOW);
        chan.setLightColor(Color.BLUE);
        chan.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        chan.setShowBadge(false);
        chan.enableLights(false);
        chan.enableVibration(false);
        chan.setSound(null, null);
        notificationManager.createNotificationChannel(chan);
        notificationBuilder = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID);
    }

    @NonNull
    private PendingIntent getPendingIntent(@NonNull String action) {
        Intent intent = new Intent(this, ControlService.class);
        intent.setAction(action);
        return PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private MediaStyle getMediaStyle() {
        MediaStyle mediaStyle = new MediaStyle().setMediaSession(mediaSession.getSessionToken());
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            if (FULL_NOTIFICATION.equals(notificationType)) {
                mediaStyle.setShowActionsInCompactView(0, 1, 2);
            } else {
                mediaStyle.setShowActionsInCompactView(1, 2, 3);
            }
        }
        return mediaStyle;
    }

    @SuppressLint("MissingPermission")
    private synchronized Notification updateNotification() {
        Utils.debug("");
        if (!Utils.notificationAllowed(this, NOTIFICATION_CHANNEL_ID)) {
            return null;
        }
        try {
            boolean isFull = FULL_NOTIFICATION.equals(notificationType);
            Intent intent = new Intent(this, MainActivity.class);
            PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent,
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : PendingIntent.FLAG_UPDATE_CURRENT);
            boolean statusValid = false;
            if (null!=lastStatus && lastStatus.id.equals(MainActivity.activePlayer)) {
                statusValid = true;
            } else {
                lastStatus = null;
            }
            notificationBuilder
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setSmallIcon(R.drawable.ic_mono_icon)
                    .setContentTitle(null==MainActivity.activePlayerName || MainActivity.activePlayerName.isEmpty() ? getResources().getString(R.string.no_player) : MainActivity.activePlayerName)
                    .setCategory(Notification.CATEGORY_SERVICE)
                    .setContentIntent(pendingIntent)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setVibrate(null)
                    .setSound(null)
                    .setShowWhen(false)
                    .setStyle(getMediaStyle())
                    .setChannelId(NOTIFICATION_CHANNEL_ID);

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                notificationBuilder.clearActions();
                notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_prev, "Previous", getPendingIntent(PREV_TRACK)));
                if (!statusValid) {
                    notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_play, "Play", getPendingIntent(PLAY_TRACK)));
                    if (!isFull) {
                        notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_pause, "Pause", getPendingIntent(PAUSE_TRACK)));
                    }
                } else if (lastStatus.isPlaying) {
                    notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_pause, "Pause", getPendingIntent(PAUSE_TRACK)));
                } else {
                    notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_play, "Play", getPendingIntent(PLAY_TRACK)));
                }
                notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_next, "Next", getPendingIntent(NEXT_TRACK)));
                notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_action_quit, getString(R.string.quit), getPendingIntent(QUIT_APP)));
                notificationBuilder.setSubText(statusValid ? lastStatus.display() : getResources().getString(R.string.notification_meta_text));
            } else {
                notificationBuilder.clearActions();
                notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_prev, "Previous", getPendingIntent(PREV_TRACK)));
                if (statusValid && lastStatus.isPlaying) {
                    notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_pause, "Pause", getPendingIntent(PAUSE_TRACK)));
                } else {
                    notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_play, "Play", getPendingIntent(PLAY_TRACK)));
                }
                notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_next, "Next", getPendingIntent(NEXT_TRACK)));
                notificationBuilder.addAction(new NotificationCompat.Action(R.drawable.ic_action_quit, getString(R.string.quit), getPendingIntent(QUIT_APP)));
                notificationBuilder.setSubText(statusValid ? lastStatus.display() : getResources().getString(R.string.notification_meta_text));
            }

            Notification notification = notificationBuilder.build();
            Utils.debug("Build notification.");
            notificationManager.notify(MSG_ID, notification);
            return notification;
        } catch (Exception e) {
            Utils.error("Failed to create control notification", e);
        }
        return null;
    }

    public void quit() {
        stopForegroundService();
        new LocalPlayer(prefs, this).autoStop();
        System.exit(0);
    }

    private void createNotification() {
        Utils.debug("");
        Notification notification = updateNotification();
        if (null==notification) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Utils.debug("startForegroundService");
                startForegroundService(new Intent(this, ControlService.class));
            } else {
                Utils.debug("startService");
                startService(new Intent(this, ControlService.class));
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Utils.debug("ServiceCompat.startForeground");
                ServiceCompat.startForeground(this, MSG_ID, notification, Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK : 0);
            }
            foregroundRefused = false;
        } catch (IllegalStateException e) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e instanceof ForegroundServiceStartNotAllowedException) {
                Utils.warn("Can't start in the foreground from the background: " + e.getMessage());
                foregroundRefused = true;
            } else {
                throw e;
            }
        }
    }

    private void stopForegroundService() {
        Utils.debug("");
        if (null!=mediaSession) {
            mediaSession.setActive(false);
        }
        stopForeground(true);
        unregisterCallStateListener();
        stopSelf();
        isRunning = false;
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    private static abstract class CallStateListener extends TelephonyCallback implements TelephonyCallback.CallStateListener {
        @Override
        abstract public void onCallStateChanged(int state);
    }

    private boolean callStateListenerRegistered = false;
    private PhoneStateHandler phoneStateHandler = null;
    private final CallStateListener callStateListener = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ?
            new CallStateListener() {
                @Override
                public void onCallStateChanged(int state) {
                    if (null==phoneStateHandler) {
                        phoneStateHandler = new PhoneStateHandler();
                    }
                    phoneStateHandler.handle(getApplicationContext(), state);
                }
            }
            : null;
    private final PhoneStateListener phoneStateListener = (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) ?
            new PhoneStateListener() {
                @Override
                public void onCallStateChanged(int state, String phoneNumber) {
                    if (null==phoneStateHandler) {
                        phoneStateHandler = new PhoneStateHandler();
                    }
                    phoneStateHandler.handle(getApplicationContext(), state);
                }
            }
            : null;

    private void registerCallStateListener() {
        Utils.debug("callStateListenerRegistered:" + callStateListenerRegistered);
        if (!callStateListenerRegistered) {
            TelephonyManager telephonyManager = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
                    Utils.debug("Calling registerTelephonyCallback");
                    telephonyManager.registerTelephonyCallback(getMainExecutor(), callStateListener);
                } else {
                    Utils.error("Permission not granted");
                    return;
                }
            } else {
                telephonyManager.listen(phoneStateListener, PhoneStateListener.LISTEN_CALL_STATE);
            }
            callStateListenerRegistered = true;
        }
    }

    private void unregisterCallStateListener() {
        Utils.debug("callStateListenerRegistered:" + callStateListenerRegistered);
        if (callStateListenerRegistered) {
            TelephonyManager telephonyManager = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                telephonyManager.unregisterTelephonyCallback(callStateListener);
            } else {
                telephonyManager.listen(phoneStateListener, PhoneStateListener.LISTEN_NONE);
            }
            callStateListenerRegistered = false;
        }
    }
}
