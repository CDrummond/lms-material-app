// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;

import com.craigd.lmsmaterial.app.Utils;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;

import androidx.core.content.ContextCompat;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Reads Android Auto connection changes without blocking media browsing. */
public final class AndroidAutoConnection {
    private static final Uri URI = Uri.parse("content://androidx.car.app.connection");
    private static final String STATE = "CarConnectionState";
    private static final String UPDATED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED";
    private static final int PROJECTION = 2;

    public interface Listener {
        void onConnectionChanged(boolean connected);
    }

    private final Context context;
    private final Handler handler;
    private final Listener listener;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            check();
        }
    };

    public AndroidAutoConnection(Context context, Handler handler, Listener listener) {
        this.context = context;
        this.handler = handler;
        this.listener = listener;
    }

    public void start() {
        ContextCompat.registerReceiver(context, receiver, new IntentFilter(UPDATED), ContextCompat.RECEIVER_EXPORTED);
        check();
    }

    public void stop() {
        context.unregisterReceiver(receiver);
        executor.shutdownNow();
    }

    private void check() {
        executor.execute(() -> {
            int state = readState(context.getContentResolver());
            if (state >= 0) {
                handler.post(() -> listener.onConnectionChanged(state == PROJECTION));
            }
        });
    }

    static int readState(ContentResolver resolver) {
        try (Cursor cursor = resolver.query(URI, new String[]{STATE}, null, null, null)) {
            if (null!=cursor && cursor.moveToFirst()) {
                return cursor.getInt(cursor.getColumnIndexOrThrow(STATE));
            }
        } catch (Exception e) {
            Utils.debug("Failed to read car connection state: " + e.getMessage());
        }
        return -1;
    }
}
