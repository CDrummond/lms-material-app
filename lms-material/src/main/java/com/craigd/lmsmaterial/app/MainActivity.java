/**
 * LMS-Material-App
 *
 * Copyright (c) 2020-2026 Craig Drummond <craig.p.drummond@gmail.com>
 * MIT license.
 */

package com.craigd.lmsmaterial.app;

import com.craigd.lmsmaterial.app.auto.LmsBrowseHelper;
import com.craigd.lmsmaterial.app.auto.PlayerAvailability;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Point;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Base64;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.HttpAuthHandler;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.net.InetAddress;
import java.net.MalformedURLException;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.URL;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import io.github.muddz.styleabletoast.StyleableToast;

public class MainActivity extends AppCompatActivity {
    private static final String PNG_DATA_PREFIX = "data:image/png;base64,";
    private static final String NP_SHARE_DIR = "now-playing";
    private static final String SETTINGS_URL = "mska://settings";
    private static final String QUIT_URL = "mska://quit";
    private static final String STARTPLAYER_URL = "mska://startplayer";
    public static final String LMS_USERNAME_KEY = "lms-username";
    public static final String LMS_PASSWORD_KEY = "lms-password";
    public static final String CURRENT_PLAYER_ID_KEY = "current_player_id";
    private static final int PAGE_TIMEOUT = 5000; // ms
    private static final int PAGE_GIVE_UP_TIMEOUT = 35000; // ms, with a network connection
    private static final int DISCONNECT_TIMEOUT = 6; // seconds
    private static final int DISCONNECT_TIMEOUT_WITHOUT_NETWORK = 10; // seconds
    // After this long in the background, or after the network changed meanwhile, the page is reloaded: the web UI
    // can keep showing a stale player, e.g. its progress clock still running hours after the player was forgotten
    // by LMS, or an empty queue after moving from Wi-Fi to mobile data.
    private static final long RELOAD_AFTER_BACKGROUND_MS = 30 * 60 * 1000;

    private SharedPreferences sharedPreferences;
    private WebView webView;
    private String url;
    private boolean reloadUrlAfterSettings = false; // Should URL be reloaded after settings closed, regardless if changed?
    private boolean pageError = false;
    private boolean settingsShown = false;
    private boolean isFullScreen = false;
    private int currentScale = 0;
    private ConnectionChangeListener connectionChangeListener;
    private double initialWebViewScale;
    private String onCall = null;
    private String notifications = null;
    private boolean showOverLockscreen = false;
    private UrlHandler urlHander;
    public static boolean isDark = true;
    private boolean pageLoaded = false;
    private long recreateTime = 0;
    private long pauseTime = 0;
    private Network pauseNetwork = null;
    private LocalPlayer localPlayer;
    private boolean interceptVolume = true;

    public static String activePlayer = null;
    public static String activePlayerName = null;
    private static boolean isCurrentActivity = false;
    private boolean swapVolKeysWhenLandscape = false;

    private Thread shareCleanThread = null;

    /**
     * @return true if activity is active
     */
    public static boolean isActive() {
        return isCurrentActivity;
    }

    private Messenger controlServiceMessenger;
    private final ServiceConnection controlServiceConnection = new ServiceConnection() {
        public void onServiceConnected(ComponentName className, IBinder service) {
            Utils.debug("Setup control messenger");
            controlServiceMessenger = new Messenger(service);
            if (null != activePlayer && null != activePlayerName) {
                sendMessageToService(ControlService.ACTIVE_PLAYER, new String[]{activePlayer, activePlayerName});
            }
        }

        public void onServiceDisconnected(ComponentName className) {
            Utils.debug("onServiceDisconnected:" + className.getClassName());
            controlServiceMessenger = null;
        }
    };

    private class Discovery extends ServerDiscovery {
        Discovery(Context context) {
            super(context, false);
        }

        public void discoveryFinished(List<Server> servers) {
            Utils.debug("Discovery finished");
            if (servers.isEmpty()) {
                Utils.debug("No server found, show settings");
                StyleableToast.makeText(context, getResources().getString(R.string.no_servers), Toast.LENGTH_SHORT, R.style.toast).show();
                navigateToSettingsActivity();
            } else {
                Utils.debug("Discovered server");
                SharedPreferences.Editor editor = sharedPreferences.edit();
                editor.putString(SettingsActivity.SERVER_PREF_KEY, servers.get(0).encode());
                editor.apply();
                String prevUrl = url;
                url = getConfiguredUrl();
                if (null!=url && !url.equals(prevUrl)) {
                    StyleableToast.makeText(context, getResources().getString(R.string.server_discovered) + "\n\n" + servers.get(0).describe(), Toast.LENGTH_SHORT, R.style.toast).show();
                    Utils.info("URL:" + url);
                    pageError = false;
                    loadUrl(url);
                }
            }
        }
    }

    // static class to keep lint happy...
    public static class ConnectionChangeListener extends BroadcastReceiver {
        private final MainActivity activity;

        ConnectionChangeListener(MainActivity activity) {
            this.activity = activity;
        }

        @Override
        public void onReceive(Context context, Intent intent) {
            if (ConnectivityManager.CONNECTIVITY_ACTION.equals(intent.getAction()) && null!=activity) {
                activity.runOnUiThread(activity::checkNetworkConnection);
            }
        }
    }

    public void promptForUserNameAndPassword(final HttpAuthHandler httpAuthHandler)  {
        View layout = getLayoutInflater().inflate(R.layout.auth_prompt, null);
        final EditText username = layout.findViewById(R.id.username);
        final EditText password = layout.findViewById(R.id.password);
        username.setText(sharedPreferences.getString(LMS_USERNAME_KEY, ""));
        password.setText(sharedPreferences.getString(LMS_PASSWORD_KEY, ""));
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setPositiveButton(R.string.ok, (dialog, which) -> {
            String user = username.getText().toString().trim();
            String pass = password.getText().toString().trim();
            if (!user.isEmpty() && !pass.isEmpty()) {
                dialog.dismiss();
                SharedPreferences.Editor editor = sharedPreferences.edit();
                editor.putString(LMS_USERNAME_KEY, user);
                editor.putString(LMS_PASSWORD_KEY, pass);
                editor.apply();

                httpAuthHandler.proceed(user, pass);
            }
        });
        builder.setNegativeButton(R.string.cancel, (dialog, which) -> {
            dialog.cancel();
            dialog.dismiss();
            reloadUrlAfterSettings=true;
            navigateToSettingsActivity();
        });
        AlertDialog dialog = builder.create();
        dialog.setView(layout);
        dialog.show();
    }

    private void navigateToSettingsActivity() {
        Utils.debug("Navigate to settings");
        if (!SettingsActivity.isVisible()) {
            if (KioskMode.isEnabled(sharedPreferences)) {
                KioskMode.askPin(this, sharedPreferences, this::openSettingsActivity);
            } else {
                openSettingsActivity();
            }
        }
    }

    private void openSettingsActivity() {
        if (!SettingsActivity.isVisible()) {
            stopDisconnectTimer();
            settingsShown = true;
            startActivity(new Intent(this, SettingsActivity.class));
        }
    }

    private String getBaseUrl() {
        Discovery.Server server = new Discovery.Server(sharedPreferences.getString(SettingsActivity.SERVER_PREF_KEY,null));
        return Utils.isEmpty(server.ip) ? "" : ("http://" + server.ip + ":" + server.port + "/material/");
    }

    private String getConfiguredUrl() {
        String baseUrl = getBaseUrl();
        if (Utils.isEmpty(baseUrl)) {
            return null;
        }

        try {
            String defaultPlayer = sharedPreferences.getString(SettingsActivity.DEFAULT_PLAYER_PREF_KEY, null);
            Uri.Builder builder = Uri.parse(baseUrl).buildUpon();
            if (defaultPlayer!=null && !defaultPlayer.isEmpty()) {
                builder.appendQueryParameter("player", defaultPlayer);
                if (sharedPreferences.getBoolean(SettingsActivity.SINGLE_PLAYER_PREF_KEY, false)) {
                    builder.appendQueryParameter("single", "1");
                }
            }
            builder.appendQueryParameter("nativePlayer", "1");
            builder.appendQueryParameter("nativeTheme", "1");
            builder.appendQueryParameter("nativeTextColor", "1");
            builder.appendQueryParameter("nativeConnectionStatus", "1");
            builder.appendQueryParameter("nativeNpShareC", "1");
            builder.appendQueryParameter("nativeNpShareS", "1");
            builder.appendQueryParameter("nativeUiChanges", "1");
            builder.appendQueryParameter("dontTrapBack", "1");
            if (sharedPreferences.getBoolean(SettingsActivity.PLAYER_START_MENU_ITEM_PREF_KEY, false)) {
                builder.appendQueryParameter("nativePlayerPower", "1");
            }
            if (!sharedPreferences.getBoolean(SettingsActivity.FULLSCREEN_PREF_KEY, false) &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                int factor = getScaleFactor();
                double adjust = factor==100 ? 1.0 : (100.0d / factor);
                int notifAreaSize = Utils.parseInt(sharedPreferences.getString(SettingsActivity.NOTIF_SIZE_PREF_KEY, "0"), 0);
                if (notifAreaSize<20) {
                    notifAreaSize = Utils.getTopPadding(this);
                }
                builder.appendQueryParameter("topPad", ""+(int)(notifAreaSize*adjust));
                builder.appendQueryParameter("botPad", ""+(int)Math.ceil(Utils.getBottomPadding(this)*adjust));
                if (!Utils.usingGestureNavigation(this)) {
                    builder.appendQueryParameter("dlgPad", ""+(int)Math.ceil(48*adjust));
                }
            }
            boolean addStartPlayer = sharedPreferences.getBoolean(SettingsActivity.PLAYER_START_MENU_ITEM_PREF_KEY, false);
            if (addStartPlayer) {
                builder.appendQueryParameter("ipAddresses", String.join(",", getLocalIpAddresses()));
            }
            return builder.build().toString()+
                    // Can't use Uri.Builder for the following as MaterialSkin expects that values to *not* be URL encoded!
                    "&hide=notif,scale" +
                    "&appSettings="+SETTINGS_URL+
                    (sharedPreferences.getBoolean(SettingsActivity.QUITMENU_PREF_KEY, false)
                        ? ("&appQuit="+QUIT_URL) : "") +
                    (addStartPlayer
                        ? ("&appLaunchPlayer="+STARTPLAYER_URL) : "") +
                    "&dontEmbed=pdf";
        } catch (Exception e) {
            Utils.error("Failed to build URL", e);
        }
        return null;
    }

    private void setDefaults() {
        SharedPreferences.Editor editor = sharedPreferences.edit();
        boolean modified = false;
        if (!sharedPreferences.contains(SettingsActivity.SCALE_PREF_KEY)) {
            // Convert from previous...
            if (sharedPreferences.contains("scale")) {
                editor.putInt(SettingsActivity.SCALE_PREF_KEY, sharedPreferences.getInt("scale", 0) + 5);
                editor.remove("scale");
            } else {
                editor.putInt(SettingsActivity.SCALE_PREF_KEY, 5);
            }
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.AUTODISCOVER_PREF_KEY)) {
            editor.putBoolean(SettingsActivity.AUTODISCOVER_PREF_KEY, true);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.KEEP_SCREEN_ON_PREF_KEY)) {
            editor.putBoolean(SettingsActivity.KEEP_SCREEN_ON_PREF_KEY, false);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.FULLSCREEN_PREF_KEY) ||
                (sharedPreferences.getBoolean(SettingsActivity.FULLSCREEN_PREF_KEY, false) && Utils.cutoutTopLeft(this))) {
            editor.putBoolean(SettingsActivity.FULLSCREEN_PREF_KEY, false);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.NOTIF_SIZE_PREF_KEY)) {
            editor.putString(SettingsActivity.NOTIF_SIZE_PREF_KEY, "0");
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.ORIENTATION_PREF_KEY)) {
            editor.putString(SettingsActivity.ORIENTATION_PREF_KEY, "auto");
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.ON_CALL_PREF_KEY)) {
            editor.putString(SettingsActivity.ON_CALL_PREF_KEY, PhoneStateHandler.DO_NOTHING);
            modified=true;
        }
        boolean haveNotifPerm = Utils.notificationAllowed(this, ControlService.NOTIFICATION_CHANNEL_ID);
        if (! PhoneStateHandler.DO_NOTHING.equals(sharedPreferences.getString(SettingsActivity.ON_CALL_PREF_KEY, PhoneStateHandler.DO_NOTHING)) &&
                (!haveNotifPerm ||
                        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)) {
            editor.putString(SettingsActivity.ON_CALL_PREF_KEY, PhoneStateHandler.DO_NOTHING);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.AFTER_CALL_PREF_KEY)) {
            editor.putBoolean(SettingsActivity.AFTER_CALL_PREF_KEY, true);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.NOTIFCATIONS_PREF_KEY) ||
                (!haveNotifPerm && !ControlService.NO_NOTIFICATION.equals(sharedPreferences.getString(SettingsActivity.NOTIFCATIONS_PREF_KEY, ControlService.NO_NOTIFICATION)))) {
            editor.putString(SettingsActivity.NOTIFCATIONS_PREF_KEY, ControlService.NO_NOTIFICATION);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.SHOW_OVER_LOCK_SCREEN_PREF_KEY)) {
            editor.putBoolean(SettingsActivity.SHOW_OVER_LOCK_SCREEN_PREF_KEY, true);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.SINGLE_PLAYER_PREF_KEY)) {
            editor.putBoolean(SettingsActivity.SINGLE_PLAYER_PREF_KEY, false);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.PLAYER_APP_PREF_KEY) ||
                "termux".equals(sharedPreferences.getString(SettingsActivity.PLAYER_APP_PREF_KEY, LocalPlayer.NO_PLAYER))) {
            editor.putString(SettingsActivity.PLAYER_APP_PREF_KEY, LocalPlayer.NO_PLAYER);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.HARDWARE_VOLUME_PREF_KEY)) {
            editor.putBoolean(SettingsActivity.HARDWARE_VOLUME_PREF_KEY, true);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.AUTO_START_PLAYER_APP_PREF_KEY)) {
            editor.putBoolean(SettingsActivity.AUTO_START_PLAYER_APP_PREF_KEY, false);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.PLAYER_START_MENU_ITEM_PREF_KEY)) {
            editor.putBoolean(SettingsActivity.PLAYER_START_MENU_ITEM_PREF_KEY, false);
            modified=true;
        }
        if (!sharedPreferences.contains(SettingsActivity.SWAP_VOL_KEYS_PREF_KEY)) {
            editor.putBoolean(SettingsActivity.SWAP_VOL_KEYS_PREF_KEY, false);
            modified=true;
        }
        if (modified) {
            editor.apply();
        }
        activePlayer = sharedPreferences.getString(CURRENT_PLAYER_ID_KEY, activePlayer);
        Utils.debug("Startup player set to:"+activePlayer);
    }

    private Boolean clearCache() {
        Boolean clear = sharedPreferences.getBoolean(SettingsActivity.CLEAR_CACHE_PREF_KEY,false);
        if (clear) {
            SharedPreferences.Editor editor = sharedPreferences.edit();
            editor.putBoolean(SettingsActivity.CLEAR_CACHE_PREF_KEY, false);
            editor.apply();
        }
        return clear;
    }

    private int getScaleFactor() {
        int pref = sharedPreferences.getInt(SettingsActivity.SCALE_PREF_KEY, 0);
        if (5==pref) {
            return 100;
        }
        if (pref<5) {
            return 100+(5*(pref-5));
        }
        return 100+(10*(pref-5));
    }

    private int getScale() {
        int factor = getScaleFactor();
        if (100==factor) {
            return 0;
        }
        return (int)Math.round(initialWebViewScale * factor);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (interceptVolume) {
            boolean swapDirection = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE &&
                    swapVolKeysWhenLandscape;
            switch (keyCode) {
                case KeyEvent.KEYCODE_VOLUME_UP:
                    if (0 == (event.getRepeatCount() % 2)) {
                        webView.evaluateJavascript(
                                swapDirection ? "decrementVolume()" : "incrementVolume()", null);
                    }
                    return true;
                case KeyEvent.KEYCODE_VOLUME_DOWN:
                    if (0 == (event.getRepeatCount() % 2)) {
                        webView.evaluateJavascript(
                                swapDirection ? "incrementVolume()" : "decrementVolume()", null);
                    }
                    return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, @NonNull KeyEvent event) {
        if (interceptVolume) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_VOLUME_UP:
                case KeyEvent.KEYCODE_VOLUME_DOWN:
                    return true;
            }
        }

        return super.onKeyUp(keyCode, event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int action = event.getAction();
        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (action == KeyEvent.ACTION_UP) {
                if (webView.getVisibility() == View.VISIBLE) {
                    webView.evaluateJavascript("navigateBack()", null);
                } else {
                    finishAffinity();
                    System.exit(0);
                }
            }
        } else {
            return super.dispatchKeyEvent(event);
        }
        return true;
    }

    private final Runnable pageLoadTimeout = () -> {
        if (Utils.isNetworkConnected(this)) {
            // Slow connection: keep waiting, but let the user open settings. Real errors are handled by
            // onReceivedError / onReceivedHttpError.
            waitForSlowPage();
            return;
        }
        Utils.debug("Page failed to load");
        discoverServer(false);
    };

    private final Runnable pageLoadGiveUp = () -> {
        Utils.debug("Page failed to load");
        hideProgress();
        discoverServer(false);
    };

    private void waitForSlowPage() {
        Utils.debug("Page not started yet, still waiting");
        showProgress(R.string.still_connecting, true);
        pageLoadHandler.postDelayed(pageLoadGiveUp, PAGE_GIVE_UP_TIMEOUT-PAGE_TIMEOUT);
    }

    private void showProgress(int text, boolean showSettings) {
        ((TextView)findViewById(R.id.textView)).setText(text);
        findViewById(R.id.progressSettings).setVisibility(showSettings ? View.VISIBLE : View.GONE);
        findViewById(R.id.progress).setVisibility(View.VISIBLE);
    }

    private void hideProgress() {
        findViewById(R.id.progress).setVisibility(View.GONE);
    }

    private void stopPageLoadWait() {
        pageLoadHandler.removeCallbacks(pageLoadTimeout);
        pageLoadHandler.removeCallbacks(pageLoadGiveUp);
        if (findViewById(R.id.progressSettings).getVisibility()==View.VISIBLE) {
            hideProgress();
        }
    }

    private final Handler pageLoadHandler = new Handler(Looper.getMainLooper());

    private void loadUrl(String u) {
        Utils.debug("Load URL:"+url);
        stopPageLoadWait();
        webView.loadUrl(u);
        if (SystemClock.elapsedRealtime()-recreateTime>1000) {
            pageLoadHandler.postDelayed(pageLoadTimeout, PAGE_TIMEOUT);
        }
    }

    private void discoverServer(boolean force) {
        discoverServer(force, true, true);
    }

    private void discoverServer(boolean force, boolean canOpenSettings, boolean showToast) {
        Utils.debug("force:"+force);
        if (force || sharedPreferences.getBoolean(SettingsActivity.AUTODISCOVER_PREF_KEY, true)) {
            Utils.debug("Start discovery");
            if (showToast) {
                runOnUiThread(() -> {
                    StyleableToast.makeText(getBaseContext(), getResources().getString(R.string.discovering_server), Toast.LENGTH_SHORT, R.style.toast).show();
                });
            }
            Discovery discovery = new Discovery(getApplicationContext());
            discovery.discover();
        } else if (canOpenSettings) {
            navigateToSettingsActivity();
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        Utils.debug("MainActivity.onConfigurationChanged");
        Point size = new Point();
        getWindowManager().getDefaultDisplay().getRealSize(size);
        webView.setLayoutParams(new RelativeLayout.LayoutParams(size.x, size.y));
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Utils.debug("MainActivity.onCreate");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            requestWindowFeature(Window.FEATURE_NO_TITLE);
            WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        } else {
            getWindow().setStatusBarColor(ContextCompat.getColor(this, R.color.colorBackground));
            getWindow().setNavigationBarColor(ContextCompat.getColor(this, R.color.colorBackground));
        }

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        sharedPreferences.registerOnSharedPreferenceChangeListener(libraryPrefListener);
        localPlayer = new LocalPlayer(sharedPreferences, this);
        setTheme();
        setDefaults();
        if (sharedPreferences.getBoolean(SettingsActivity.FULLSCREEN_PREF_KEY, false)) {
            setFullScreen(true, true);
        }
        manageControlService(false);
        onCall = sharedPreferences.getString(SettingsActivity.ON_CALL_PREF_KEY, PhoneStateHandler.DO_NOTHING);
        notifications = sharedPreferences.getString(SettingsActivity.NOTIFCATIONS_PREF_KEY, ControlService.NO_NOTIFICATION);
        swapVolKeysWhenLandscape = sharedPreferences.getBoolean(SettingsActivity.SWAP_VOL_KEYS_PREF_KEY, swapVolKeysWhenLandscape);
        setOrientation();
        ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.hide();
        }
        if (sharedPreferences.getBoolean(SettingsActivity.KEEP_SCREEN_ON_PREF_KEY, false)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        setContentView(R.layout.activity_main);
        findViewById(R.id.progressSettings).setOnClickListener(v -> {
            stopPageLoadWait();
            navigateToSettingsActivity();
        });

        manageShowOverLockscreen();
        webView = findViewById(R.id.webview);
        webView.setVisibility(View.GONE);
        webView.setBackgroundColor(Color.TRANSPARENT);
        webView.addJavascriptInterface(this, "NativeReceiver");
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true);
        }

        WebSettings webSettings = webView.getSettings();
        webSettings.setJavaScriptEnabled(true);
        webSettings.setJavaScriptCanOpenWindowsAutomatically(true);
        webSettings.setDomStorageEnabled(true);
        webSettings.setDatabaseEnabled(true);
        webSettings.setCacheMode(WebSettings.LOAD_DEFAULT);
        webSettings.setLoadWithOverviewMode(true);
        webSettings.setUseWideViewPort(false);
        // COMPATIBILITY_MODE keeps cover-art and similar passive sub-resources
        // working when the LMS server is reachable over https while still
        // blocking active mixed content like scripts. ALWAYS_ALLOW is the
        // strictly less-safe option from the WebSettings javadoc.
        webSettings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        webSettings.setTextZoom(100);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            webSettings.setAlgorithmicDarkeningAllowed(false);
        }
        initialWebViewScale = getResources().getDisplayMetrics().density;
        currentScale = getScale();
        webView.setInitialScale(100==currentScale ? 0 : currentScale);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setVerticalScrollBarEnabled(false);

        initVirtualKeyboardHandling();

        webView.setWebViewClient(new WebViewClient() {
            private boolean firstAuthReq = true;
            @Override
            public void onPageStarted(WebView view, String u, Bitmap favicon) {
                Utils.debug(u);
                if (u.startsWith(getBaseUrl())) {
                    stopPageLoadWait();
                    firstAuthReq=true;
                }
                localPlayer.autoStart(false);
                pageLoaded = true;
                webView.setVisibility(View.VISIBLE);
                sendMessageToService(ControlService.CHECK_COMET_CONNECTION, null);
                super.onPageStarted(view, u, favicon);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                readVolumeStep();
                startLibrarySync();
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                Utils.debug(request.getUrl() + ", mf:" + request.isForMainFrame() + ", sc:" + errorResponse.getStatusCode());
                if (request.isForMainFrame() && 404== errorResponse.getStatusCode() && request.getUrl().toString().startsWith(getBaseUrl())) {
                    pageError = true;
                    //discoverServer(false);
                    stopPageLoadWait();
                    navigateToSettingsActivity();
                }
                super.onReceivedHttpError(view, request, errorResponse);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                Utils.info(error.getErrorCode() + ", mf:" + request.isForMainFrame() + ", u:" + request.getUrl());
                if (request.isForMainFrame()) {
                    stopPageLoadWait();
                    webView.setVisibility(View.GONE);
                    pageError = true;
                    discoverServer(false);
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                Utils.info(url);

                switch (url) {
                    case SETTINGS_URL:
                        navigateToSettingsActivity();
                        return true;
                    case QUIT_URL:
                        stopControlService();
                        finishAffinity();
                        localPlayer.autoStop();
                        System.exit(0);
                        return true;
                    case STARTPLAYER_URL:
                        localPlayer.start();
                        return true;
                }

                Uri uri=Uri.parse(url);

                // Is URL for LMS server? If so we handle this
                /*
                NO - don't handle URLs, not required?
                SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
                String server = new Discovery.Server(sharedPreferences.getString(SettingsActivity.SERVER_PREF_KEY, "")).ip;
                if (server.equals(uri.getHost()) && uri.getPath().startsWith("/material") && !uri.getPath().contains("/docs/")) {
                    return false;
                }
                */

                // Nope, so launch an intent to handle the URL...

                // ...only allow http/https...
                String scheme = uri.getScheme();
                if (scheme == null || (!scheme.equals("http") && !scheme.equals("https"))) {
                    return true; // block and ignore
                }

                Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                String path = uri.getPath();
                if (null!=path && path.toLowerCase().endsWith(".pdf")) {
                    intent.setDataAndType(uri, "application/pdf");
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    PackageManager pm = getPackageManager();
                    List<ResolveInfo> activities = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL);
                    if (activities.isEmpty()) {
                        StyleableToast.makeText(getApplicationContext(),
                                getApplicationContext().getResources().getString(R.string.no_pdf_handler),
                                Toast.LENGTH_SHORT, R.style.toast).show();
                        return true;
                    }
                }
                try {
                    startActivity(intent);
                } catch (Exception e) {
                    Utils.error("Can't open PDF", e);
                    StyleableToast.makeText(getApplicationContext(),
                            getApplicationContext().getResources().getString(R.string.failed_start_activity),
                            Toast.LENGTH_SHORT, R.style.toast).show();
                }
                return true;
            }

            public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler httpAuthHandler, String host, String realm) {
                Utils.info("");
                stopPageLoadWait();
                // If this is the first time we have been asked for auth on this page, then use and settings stored in preferences.
                if (firstAuthReq) {
                    firstAuthReq = false;
                    String user = sharedPreferences.getString(LMS_USERNAME_KEY, null);
                    String pass = sharedPreferences.getString(LMS_PASSWORD_KEY, null);
                    if (user!=null && pass!=null) {
                        Utils.info("Try prev auth detail");
                        httpAuthHandler.proceed(user, pass);
                        return;
                    }
                }
                Utils.info("Prompt for auth details");
                promptForUserNameAndPassword(httpAuthHandler);
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
        });

        checkNetworkConnection();
        handleIntent(getIntent());
        clearShared();
    }

    private void checkNetworkConnection() {
        Utils.debug("Check network connection");
        if (Utils.isNetworkConnected(this)) {
            Utils.debug("Connected");
            webView.setVisibility(View.VISIBLE);

            if (connectionChangeListener != null) {
                unregisterReceiver(connectionChangeListener);
                connectionChangeListener = null;
            }
            hideProgress();

            url = getConfiguredUrl();
            if (url == null) {
                // No previous server, so try to find
                discoverServer(true);
            } else {
                // Try to connect to previous server
                Utils.info("URL:" + url);
                StyleableToast.makeText(getApplicationContext(),
                        new Discovery.Server(PreferenceManager.getDefaultSharedPreferences(getApplicationContext()).getString(SettingsActivity.SERVER_PREF_KEY, null)).describe(),
                        Toast.LENGTH_SHORT, R.style.toast).show();

                loadUrl(url);
            }
        } else if (connectionChangeListener==null) {
            Utils.debug("Not connected");
            // No network connection, show progress spinner until we are connected
            webView.setVisibility(View.GONE);
            showProgress(R.string.waiting_for_network, false);
            connectionChangeListener = new ConnectionChangeListener(this);
            registerReceiver(connectionChangeListener, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
        }
    }

    /*
    @JavascriptInterface
    public void updateStatus(String status) {
        Utils.debug(status);

        try {
            JSONObject json = new JSONObject(status);
        } catch (Exception e) {
        }
    }
    */

    @JavascriptInterface
    public void updatePlayer(String playerId, String playerName, String ip) {
        Utils.debug("Active player: "+playerId+", name: "+playerName+", ip:" + ip);
        if (!PlayerAvailability.isAllowed(PlayerAvailability.restrictedPlayer(sharedPreferences), playerId, playerName)) {
            Utils.debug("Ignoring non-default player " + playerId);
            return;
        }
        activePlayer = playerId;
        activePlayerName = playerName;
        // Save straight away: ControlService watches this, so Android Auto follows the player even when
        // this activity isn't bound to the service (it only binds when phone notifications are enabled).
        if (null!=playerId && !playerId.equals(sharedPreferences.getString(CURRENT_PLAYER_ID_KEY, null))) {
            sharedPreferences.edit().putString(CURRENT_PLAYER_ID_KEY, playerId).apply();
        }

        // Not remembered as this phone's player here (PlayerAvailability.rememberLocalPlayer): with two player apps
        // both are at this phone's address. ControlService learns it from LMS's player list when it's unambiguous.
        boolean local = isLocalPlayer(ip);
        interceptVolume = !sharedPreferences.getBoolean(SettingsActivity.HARDWARE_VOLUME_PREF_KEY, true) || !local;
        Utils.debug("interceptVolume:"+interceptVolume);
        sendMessageToService(ControlService.ACTIVE_PLAYER, new String[]{activePlayer, activePlayerName});
    }

    public static Set<String> getLocalIpAddresses() {
        Set<String> addresses = new TreeSet<>();
        try {
            for (Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces(); en.hasMoreElements();) {
                NetworkInterface intf = en.nextElement();
                for (Enumeration<InetAddress> enumIpAddr = intf.getInetAddresses(); enumIpAddr.hasMoreElements();) {
                    String addr = enumIpAddr.nextElement().getHostAddress();
                    if (null!=addr && !"127.0.0.1".equals(addr) && addr.split("\\.").length==4) {
                        addresses.add(addr);
                    }
                }
            }
        } catch (SocketException ignored) {
        }
        return addresses;
    }

    private boolean isLocalPlayer(String ipAddress) {
        return getLocalIpAddresses().contains(ipAddress.split(":")[0]);
    }

    @JavascriptInterface
    public int controlLocalPlayerPower(String playerId, String ipAddress, int state) {
        Utils.debug("Player Power, ID: "+playerId+", IP:"+ipAddress+", State: "+state);
        if (0==state && isLocalPlayer(ipAddress)) {
            localPlayer.stopPlayer(playerId);
            return 1;
        }
        return 0;
    }

    private String lastTextColor = null;
    @JavascriptInterface
    public void updateTextColor(final String color) {
        Utils.debug(color);
        if (null == color || color.length() < 4 || color.equals(lastTextColor)) {
            return;
        }
        lastTextColor = color;
        int r, g, b;
        try {
            if (color.length() < 5) {
                r = Integer.parseInt(""+color.charAt(1), 16);
                g = Integer.parseInt(""+color.charAt(2), 16);
                b = Integer.parseInt(""+color.charAt(3), 16);
            } else {
                r = Integer.parseInt(color.substring(1, 3), 16) / 8;
                g = Integer.parseInt(color.substring(3, 5), 16) / 8;
                b = Integer.parseInt(color.substring(5, 7), 16) / 8;
            }
            setAndroidColors(((r+g+b)/3)>4);
        } catch (Exception ignored) {  }
    }

    @JavascriptInterface
    public void updateTheme(final String theme) {
        if (null==theme || theme.length()<4) {
            return;
        }
        Utils.debug(theme);
        boolean darkTheme = !theme.contains("light");
        if (darkTheme!=isDark) {
            isDark = darkTheme;
            setTheme();
        }
        setAndroidColors(isDark || theme.contains("-colored"));
    }

    private void setAndroidColors(boolean dark) {
        try {
            runOnUiThread(() -> {
                try {
                    Window window = getWindow();
                    WindowInsetsControllerCompat wic = new WindowInsetsControllerCompat(window, window.getDecorView());
                    wic.setAppearanceLightStatusBars(!dark);
                    wic.setAppearanceLightNavigationBars(!dark);
                } catch (Exception ignored) {
                }
            });
        } catch (Exception ignored) {
        }
    }

    private void setTheme() {
        setTheme(isDark ? R.style.AppTheme : R.style.AppTheme_Light);
    }

    @JavascriptInterface
    public void updateConnectionStatus(boolean connected) {
        Utils.debug(""+connected);
        if (connected) {
            stopDisconnectTimer();
            if (ControlService.isActive()) {
                refreshControlService();
            }
        } else {
            startDisconnectTimer();
        }
    }

    @JavascriptInterface
    public void updateUiSettings(String settings) {
        Utils.debug(settings);
        try {
            JSONObject json = new JSONObject(settings);
            if (json.has("volumeStep")) {
                ControlService.setVolumeStep(json.getInt("volumeStep"));
            }
        } catch (JSONException e) {
            Utils.error("Failed to parse UI JSON", e);
            readVolumeStep();
        }
    }

    ScheduledExecutorService executorService = Executors.newSingleThreadScheduledExecutor();
    ScheduledFuture<?> disconnectHandler;
    private void startDisconnectTimer() {
        Utils.debug("");
        stopDisconnectTimer();
        disconnectHandler = executorService.schedule(() -> {
            Utils.debug("Disconnected delay timer invoked");
            discoverServer(false, false, false);
        }, Utils.isNetworkConnected(this) ? DISCONNECT_TIMEOUT : DISCONNECT_TIMEOUT_WITHOUT_NETWORK, TimeUnit.SECONDS);
    }

    private void stopDisconnectTimer() {
        Utils.debug("");
        if (null!=disconnectHandler) {
            disconnectHandler = null;
        }
    }

    private void showMessage(String msg, boolean error) {
        runOnUiThread(() -> {
            String js = "bus.$emit('show" + (error ? "Error',undefined,'" : "Message','") + msg + "')";
            Utils.debug(js);
            webView.evaluateJavascript(js, null);
        });
    }
    @JavascriptInterface
    public void npShare(String src, String filename, String action) {
        Utils.debug("len:" + (null==src ? -1 : src.length())+" fn:"+filename+" act:"+action);
        if (Utils.isEmpty(src) || src.length()<=PNG_DATA_PREFIX.length() || !src.startsWith(PNG_DATA_PREFIX) ||
            Utils.isEmpty(filename) || Utils.isEmpty(action) || (!"C".equals(action) && !"S".equals(action))) {
            return;
        }

        byte[] decoded = null;

        try {
            decoded = Base64.decode(src.substring(PNG_DATA_PREFIX.length()), Base64.DEFAULT);
        } catch (Exception e) {
            Utils.error(getResources().getString(R.string.failed), e);
        }
        if (null==decoded || decoded.length<10) {
            showMessage(getResources().getString(R.string.failed), true);
            return;
        }

        File file = Utils.saveToCache(this, NP_SHARE_DIR, filename, decoded);
        if (null==file) {
            showMessage(getResources().getString(R.string.failed), true);
            return;
        }

        Uri contentUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
        if ("C".equals(action)) {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newUri(getContentResolver(), "File", contentUri);
            clipboard.setPrimaryClip(clip);
            showMessage(getResources().getString(R.string.added_to_clipboard), false);
        } else {
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("image/png");
            shareIntent.putExtra(Intent.EXTRA_STREAM, contentUri);
            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(shareIntent, getResources().getString(R.string.share_now_playing)));
        }

        if (null!=shareCleanThread) {
            shareCleanThread.interrupt();
        }
        shareCleanThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(5 * 60 * 1000);
                    clearShared();
                } catch (InterruptedException ignored) {
                }
            }
        });
        shareCleanThread.start();
    }

    private synchronized void clearShared() {
        Utils.trimCache(this, NP_SHARE_DIR);
    }

    @Override
    protected void onPause() {
        Utils.info("");
        webView.onPause();
        webView.pauseTimers();
        pauseTime = SystemClock.elapsedRealtime();
        pauseNetwork = activeNetwork();
        super.onPause();
        isCurrentActivity = false;
    }

    /*
     * The phone UI and Android Auto use the same library. The shared value is the "active_library" pref
     * (null = All). The phone UI (Material skin) keeps its own copy in localStorage:
     * - on page load the pref is written into the skin, never the other way round: a reload (after a network
     *   change, or 30 minutes in the background) must not switch Android Auto to whatever the page had;
     * - a library picked in the phone UI (the skin's "libraryChanged" event, only sent on a real change) is
     *   written to the pref, and ControlService switches Android Auto to it;
     * - a library picked in Android Auto changes the pref, which is pushed into the skin while this activity
     *   exists, else on the next page load.
     * A library LMS doesn't know (removed or rebuilt) falls back to All, checked on page load here and on car
     * connect in ControlService.
     */
    private static final String LIBRARY_SYNC_JS =
            "(function(){var n=0;function hook(){" +
            "if(typeof bus==='undefined'||!bus.$store){if(++n<40)setTimeout(hook,250);return;}" +
            "var id=NativeReceiver.currentLibrary();if(''+bus.$store.state.library!==id)bus.$store.commit('setLibrary',id);" +
            "if(window.arLibrarySync)return;window.arLibrarySync=true;" +
            "bus.$on('libraryChanged',function(){try{NativeReceiver.libraryChanged(''+bus.$store.state.library);}catch(e){}});" +
            "}hook();})()";

    private final SharedPreferences.OnSharedPreferenceChangeListener libraryPrefListener = (prefs, key) -> {
        if (LmsBrowseHelper.ACTIVE_LIBRARY_PREF_KEY.equals(key)) {
            runOnUiThread(this::pushLibraryToPage);
        }
    };

    private void startLibrarySync() {
        if (null==webView) {
            return;
        }
        // Waits for the skin's store, writes the pref into it (before hooking the event, so no echo), then hooks.
        webView.evaluateJavascript(LIBRARY_SYNC_JS, null);
        executorService.execute(this::checkLibraryKnown);
    }

    /** The shared library in the skin's form: "-1" for All. Only [A-Za-z0-9_.-] (normalizeLibraryId). */
    @JavascriptInterface
    public String currentLibrary() {
        String lib = LmsBrowseHelper.normalizeLibraryId(sharedPreferences.getString(LmsBrowseHelper.ACTIVE_LIBRARY_PREF_KEY, null));
        return null==lib ? "-1" : lib;
    }

    private void pushLibraryToPage() {
        if (null==webView || !pageLoaded) {
            return;
        }
        // Safe to put into the script as is (see currentLibrary). The skin's setLibrary does nothing if it already
        // has this library.
        String id = currentLibrary();
        webView.evaluateJavascript("(function(){try{if(typeof bus!=='undefined'&&bus.$store&&''+bus.$store.state.library!=='" + id +
                "'){bus.$store.commit('setLibrary','" + id + "');}}catch(e){}})()", null);
    }

    @JavascriptInterface
    public void libraryChanged(String libraryId) {
        String lib = LmsBrowseHelper.normalizeLibraryId(libraryId);
        String current = sharedPreferences.getString(LmsBrowseHelper.ACTIVE_LIBRARY_PREF_KEY, null);
        if (null==lib ? null==current : lib.equals(current)) {
            return;
        }
        Utils.debug("Library from the phone UI: " + libraryId);
        if (null==lib) {
            sharedPreferences.edit().remove(LmsBrowseHelper.ACTIVE_LIBRARY_PREF_KEY).apply();
        } else {
            sharedPreferences.edit().putString(LmsBrowseHelper.ACTIVE_LIBRARY_PREF_KEY, lib).apply();
        }
    }

    /** Fall back to All if LMS no longer has the library. Left alone if LMS can't be asked. */
    private void checkLibraryKnown() {
        String lib = sharedPreferences.getString(LmsBrowseHelper.ACTIVE_LIBRARY_PREF_KEY, null);
        if (null==lib) {
            return;
        }
        JSONArray libraries = LmsBrowseHelper.fetchLibraries(new JsonRpc(getApplicationContext()));
        if (null!=libraries && !LmsBrowseHelper.isKnownLibrary(libraries, lib) &&
                lib.equals(sharedPreferences.getString(LmsBrowseHelper.ACTIVE_LIBRARY_PREF_KEY, null))) {
            Utils.debug("Unknown library " + lib + ", selecting all");
            sharedPreferences.edit().remove(LmsBrowseHelper.ACTIVE_LIBRARY_PREF_KEY).apply();
        }
    }

    private void readVolumeStep() {
        webView.evaluateJavascript("javascript:localStorage.getItem('lms-material::volumeStep')", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                if (!Utils.isEmpty(value)) {
                    Utils.debug("Vol step: " + value);
                    try {
                        int step = Integer.parseInt(value.replaceAll("\"", ""));
                        if (step>=1 && step<=10) {
                            ControlService.setVolumeStep(step);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        });
    }

    private static boolean deleteDir(File path, Set<String> ignore) {
        if (null!=path) {
            if (path.isDirectory()) {
                String[] plist = path.list();
                if (plist!=null) {
                    for (String entry : plist) {
                        if ((null == ignore || !ignore.contains(entry)) && !deleteDir(new File(path, entry), ignore)) {
                            return false;
                        }
                    }
                }
                Utils.info("Delete dir:" + path.getAbsolutePath());
                return path.delete();
            } else if (path.isFile()) {
                Utils.info("Delete file:" + path.getAbsolutePath());
                return path.delete();
            }
        }
        return false;
    }

    @Override
    protected void onResume() {
        Utils.info("");
        webView.onResume();
        webView.resumeTimers();
        super.onResume();
        isCurrentActivity = true;

        if (!settingsShown) {
            if (pageLoaded) {
                localPlayer.autoStart(true);
                Network network = activeNetwork();
                // Also from no network at all (the page's connections were lost then too). Not to no network: a
                // reload would fail and open Settings.
                boolean networkChanged = null!=network && !network.equals(pauseNetwork);
                if (pauseTime>0 && (networkChanged || SystemClock.elapsedRealtime()-pauseTime>RELOAD_AFTER_BACKGROUND_MS)) {
                    Utils.info("Reload URL after " + ((SystemClock.elapsedRealtime()-pauseTime)/60000) + " minutes in the background" +
                               (networkChanged ? ", network changed" : ""));
                    pageError = false;
                    webView.reload();
                }
            }
            if (!ControlService.NO_NOTIFICATION.equals(sharedPreferences.getString(SettingsActivity.NOTIFCATIONS_PREF_KEY, ControlService.NO_NOTIFICATION)) && Utils.notificationAllowed(this, ControlService.NOTIFICATION_CHANNEL_ID)) {
                if (!ControlService.isActive()) {
                    startControlService();
                } else {
                    refreshControlService();
                }
            }
            return;
        }
        settingsShown = false;
        String u = getConfiguredUrl();
        boolean cacheCleared = false;
        boolean needReload = false;
        int scale = getScale();
        if (scale!=currentScale) {
            currentScale = scale;
            webView.setInitialScale(100==scale ? 0 : scale);
            needReload = true;
        }
        if (clearCache()) {
            Utils.info("Clear cache");
            webView.clearCache(true);
            try {
                Set<String> ignore = new HashSet<>();
                ignore.add("lib");
                ignore.add("shared_prefs");
                deleteDir(this.getCacheDir(), ignore);
            } catch (Exception ignored) { }
            cacheCleared = true;
        }
        if (isFullScreen != sharedPreferences.getBoolean(SettingsActivity.FULLSCREEN_PREF_KEY, isFullScreen)) {
            setFullScreen(!isFullScreen, false);
            needReload = true;
        }
        Utils.info("URL:"+u);
        if (u==null) {
            Utils.info("Start settings");
            navigateToSettingsActivity();
        } else if (!u.equals(url)) {
            Utils.info("Load new URL");
            pageError = false;
            url = u;
            loadUrl(u);
        } else if (pageError || cacheCleared || needReload || reloadUrlAfterSettings) {
            Utils.info("Reload URL");
            pageError = false;
            webView.reload();
        }

        if (sharedPreferences.getBoolean(SettingsActivity.KEEP_SCREEN_ON_PREF_KEY, false)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        setOrientation();
        String onCallNow = sharedPreferences.getString(SettingsActivity.ON_CALL_PREF_KEY, PhoneStateHandler.DO_NOTHING);
        String notificationsNow = sharedPreferences.getString(SettingsActivity.NOTIFCATIONS_PREF_KEY, ControlService.NO_NOTIFICATION);
        manageControlService(!onCallNow.equals(onCall) || !notificationsNow.equals(notifications));
        onCall = onCallNow;
        notifications = notificationsNow;
        manageShowOverLockscreen();
        reloadUrlAfterSettings=false;
        swapVolKeysWhenLandscape = sharedPreferences.getBoolean(SettingsActivity.SWAP_VOL_KEYS_PREF_KEY, swapVolKeysWhenLandscape);
    }

    private Network activeNetwork() {
        ConnectivityManager connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        return null==connectivityManager ? null : connectivityManager.getActiveNetwork();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        Utils.debug(intent.getAction());
        handleIntent(intent);
        super.onNewIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent!=null && "android.intent.action.SEND".equals(intent.getAction())) {
            try {
                String url = intent.getStringExtra(Intent.EXTRA_TEXT);
                Utils.debug("Received: "+url);
                if (url!=null && !url.startsWith("http") && (url.contains("http://") || url.contains("https://"))) {
                    String[] parts = url.split("\\s");
                    for (String part: parts) {
                        part = part.trim();
                        if (part.startsWith("http://") || part.startsWith("https://")) {
                            url=part;
                            Utils.debug("Converted: "+url);
                            break;
                        }
                    }
                }
                new URL(url);
                if (null!=url && !url.isEmpty()) {
                    if (null==urlHander) {
                        urlHander = new UrlHandler(this);
                    }
                    urlHander.handle(url);
                }
            } catch (MalformedURLException e) {
                Utils.error("Malformed URL", e);
            }
        }
    }

    @SuppressLint("SourceLockedOrientationActivity")
    private void setOrientation() {
        String o = sharedPreferences.getString(SettingsActivity.ORIENTATION_PREF_KEY, null);
        if ("landscape".equals(o)) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        } else if ("portrait".equals(o)) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER);
        }
    }

    public void setPlayer(String id) {
        webView.evaluateJavascript("setCurrentPlayer(\"" + id +"\")", null);
    }

    @Override
    protected void onDestroy() {
        Utils.info("");
        sharedPreferences.unregisterOnSharedPreferenceChangeListener(libraryPrefListener);
        webView.destroy();
        webView = null;
        stopControlService();
        if (null!=connectionChangeListener) {
            // Registered while there's no network: left registered, its next broadcast ran checkNetworkConnection()
            // on this destroyed activity, without its WebView, and crashed the app.
            unregisterReceiver(connectionChangeListener);
            connectionChangeListener = null;
        }
        if (null!=activePlayer && !activePlayer.equals(sharedPreferences.getString(CURRENT_PLAYER_ID_KEY, null))) {
            SharedPreferences.Editor editor = sharedPreferences.edit();
            editor.putString(CURRENT_PLAYER_ID_KEY, activePlayer);
            editor.apply();
        }
        if (null!=shareCleanThread) {
            shareCleanThread.interrupt();
            clearShared();
        }
        super.onDestroy();
    }

    void manageControlService(boolean needRestart) {
        Utils.debug("needRestart:"+needRestart);
        boolean showNotif = !ControlService.NO_NOTIFICATION.equals(sharedPreferences.getString(SettingsActivity.NOTIFCATIONS_PREF_KEY, ControlService.NO_NOTIFICATION));
        if (showNotif && !Utils.notificationAllowed(this, ControlService.NOTIFICATION_CHANNEL_ID)) {
            showNotif = false;
            SharedPreferences.Editor editor = sharedPreferences.edit();
            editor.putString(SettingsActivity.NOTIFCATIONS_PREF_KEY, ControlService.NO_NOTIFICATION);
            editor.putString(SettingsActivity.ON_CALL_PREF_KEY, PhoneStateHandler.DO_NOTHING);
            editor.apply();
        }
        if (showNotif) {
            if (needRestart) {
                stopControlService();
            }
            startControlService();
        } else {
            stopControlService();
        }
    }

    void startControlService() {
        if (controlServiceMessenger!=null) {
            return;
        }
        Utils.debug("Start control service");
        Intent intent = new Intent(MainActivity.this, ControlService.class);
        bindService(intent, controlServiceConnection, Context.BIND_AUTO_CREATE);
    }

    void stopControlService() {
        if (controlServiceMessenger!=null) {
            Utils.debug("Stop control service");
            try {
                unbindService(controlServiceConnection);
            } catch (Exception e) {
                Utils.error("Failed to unbind control service");
            }
            stopService(new Intent(MainActivity.this, ControlService.class));
            controlServiceMessenger = null;
        }
    }

    private void sendMessageToService(int msgId, Object params) {
        if (controlServiceMessenger!=null) {
            Message msg = Message.obtain(null, msgId, params);
            try {
                controlServiceMessenger.send(msg);
            } catch (RemoteException e) {
                Utils.error("Failed to send id:" + msgId + " to service");
            }
        }
    }

    private void refreshControlService() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return;
        }
        if (controlServiceMessenger!=null) {
            Message msg = Message.obtain(null, ControlService.PLAYER_REFRESH);
            try {
                controlServiceMessenger.send(msg);
            } catch (RemoteException e) {
                Utils.error("Failed to refresh service");
            }
        }
    }

    private void manageShowOverLockscreen() {
        boolean showOver = sharedPreferences.getBoolean(SettingsActivity.SHOW_OVER_LOCK_SCREEN_PREF_KEY, true);
        if (showOver==showOverLockscreen) {
            return;
        }
        showOverLockscreen = showOver;
        // Allow to show above the lock screen
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(showOverLockscreen);
            setTurnScreenOn(showOverLockscreen);

            if (showOverLockscreen) {
                KeyguardManager keyguardManager = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
                if (keyguardManager != null) {
                    keyguardManager.requestDismissKeyguard(this, null);
                }
            }
        } else if (showOverLockscreen) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD |
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED |
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD |
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED |
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
    }

    /**
     * Adjust layout padding when virtual keyboard is shown.
     */
    private void initVirtualKeyboardHandling() {
        EdgeToEdge.enable(this);

        ViewCompat.setOnApplyWindowInsetsListener(getWindow().getDecorView(), (v, windowInsets) -> {
            Insets imeInsets = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            boolean keyboardVisible = windowInsets.isVisible(WindowInsetsCompat.Type.ime());
            v.setPadding(0, 0, 0, keyboardVisible ? imeInsets.bottom : 0);
            return windowInsets;
        });
    }

    private void setFullScreen(boolean on, boolean isStartup) {
        if (on) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                getWindow().getAttributes().layoutInDisplayCutoutMode =
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER;
            }
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (!isStartup) {
                recreate();
                recreateTime = SystemClock.elapsedRealtime();
            }
        }
        isFullScreen = on;
    }
}
