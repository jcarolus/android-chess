package jwtc.android.chess;

import android.app.Application;
import android.os.Bundle;
import android.util.Log;
import androidx.lifecycle.AndroidViewModel;
import androidx.mediarouter.media.MediaRouteSelector;
import androidx.mediarouter.media.MediaRouter;
import androidx.mediarouter.media.MediaRouter.RouteInfo;
import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.Cast;
import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.ResultCallback;
import com.google.android.gms.common.api.Status;
import java.io.IOException;
import java.util.Timer;
import java.util.TimerTask;
import jwtc.android.chess.services.CastDisplayPayload;
import jwtc.android.chess.services.DisplayedPosition;

/** The connection to a Cast device. It outlives the start screen when that is recreated. */
public final class CastConnection extends AndroidViewModel {
    private static final String TAG = "CastConnection";

    private final MediaRouter mMediaRouter;
    private final MediaRouteSelector mMediaRouteSelector;
    private final MediaRouter.Callback mMediaRouterCallback;
    private CastDevice mSelectedDevice;
    private GoogleApiClient mApiClient;
    private Cast.Listener mCastListener;
    private ChessChannel mChessChannel;
    private boolean mApplicationStarted;
    private boolean mWaitingForReconnect;
    private String mSessionId;

    private Timer _timer;
    private volatile String _lastMessage;

    public CastConnection(Application application) {
        super(application);
        // Configure Cast device discovery
        mMediaRouter = MediaRouter.getInstance(application);
        mMediaRouteSelector =
                new MediaRouteSelector.Builder()
                        .addControlCategory(
                                CastMediaControlIntent.categoryForCast(
                                        BuildConfig.CAST_RECEIVER_APP_ID))
                        .build();
        mMediaRouterCallback = new MyMediaRouterCallback();
    }

    MediaRouteSelector routeSelector() {
        return mMediaRouteSelector;
    }

    void startDiscovery() {
        mMediaRouter.addCallback(
                mMediaRouteSelector,
                mMediaRouterCallback,
                MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY);
    }

    void stopDiscovery() {
        mMediaRouter.removeCallback(mMediaRouterCallback);
    }

    @Override
    protected void onCleared() {
        teardown(true);
    }

    /** Send a text message to the receiver */
    private void sendMessage(final String message) {
        if (mApiClient != null && mChessChannel != null && message != null) {
            try {
                if (!message.equals(_lastMessage)) {
                    // Log.i(TAG, "Try to send " + message);
                    Cast.CastApi.sendMessage(mApiClient, mChessChannel.getNamespace(), message)
                            .setResultCallback(
                                    new ResultCallback<Status>() {
                                        @Override
                                        public void onResult(Status result) {
                                            if (result.isSuccess()) {
                                                _lastMessage = message;
                                            } else {
                                                Log.e(TAG, "Sending message failed");
                                            }
                                        }
                                    });
                }
            } catch (Exception e) {
                Log.e(TAG, "Exception while sending message", e);
            }
        }
    }

    private void startBoardUpdates() {
        _lastMessage = null;
        if (_timer != null) {
            return;
        }
        _timer = new Timer(true);
        _timer.schedule(
                new TimerTask() {
                    @Override
                    public void run() {
                        sendMessage(CastDisplayPayload.encode(DisplayedPosition.current()));
                    }
                },
                0,
                500);
    }

    /** Callback for MediaRouter events */
    private class MyMediaRouterCallback extends MediaRouter.Callback {

        @Override
        public void onRouteSelected(MediaRouter router, RouteInfo info) {
            Log.d(TAG, "onRouteSelected");
            // Handle the user route selection.
            mSelectedDevice = CastDevice.getFromBundle(info.getExtras());

            launchReceiver();
        }

        @Override
        public void onRouteUnselected(MediaRouter router, RouteInfo info) {
            Log.d(TAG, "onRouteUnselected: info=" + info);
            teardown(false);
            mSelectedDevice = null;
        }
    }

    /** Google Play services callbacks */
    private class ConnectionCallbacks implements GoogleApiClient.ConnectionCallbacks {
        private final GoogleApiClient client;

        ConnectionCallbacks(GoogleApiClient client) {
            this.client = client;
        }

        @Override
        public void onConnected(Bundle connectionHint) {
            Log.d(TAG, "onConnected");

            if (mApiClient != client) {
                // We got disconnected while this runnable was pending
                // execution.
                return;
            }

            try {
                if (mWaitingForReconnect) {
                    mWaitingForReconnect = false;

                    // Check if the receiver app is still running
                    if ((connectionHint != null)
                            && connectionHint.getBoolean(Cast.EXTRA_APP_NO_LONGER_RUNNING)) {
                        Log.d(TAG, "App  is no longer running");
                        teardown(true);
                    } else {
                        // Re-create the custom message channel
                        try {
                            Cast.CastApi.setMessageReceivedCallbacks(
                                    mApiClient, mChessChannel.getNamespace(), mChessChannel);
                            startBoardUpdates();
                        } catch (IOException e) {
                            Log.e(TAG, "Exception while creating channel", e);
                        }
                    }
                } else {
                    // Launch the receiver app
                    Cast.CastApi.launchApplication(
                                    mApiClient, BuildConfig.CAST_RECEIVER_APP_ID, false)
                            .setResultCallback(
                                    new ResultCallback<Cast.ApplicationConnectionResult>() {
                                        @Override
                                        public void onResult(
                                                Cast.ApplicationConnectionResult result) {
                                            if (mApiClient != client) {
                                                // Casting stopped while the receiver was
                                                // launching.
                                                return;
                                            }
                                            Status status = result.getStatus();
                                            Log.d(
                                                    TAG,
                                                    "ApplicationConnectionResultCallback.onResult:"
                                                            + status.getStatusCode());
                                            if (status.isSuccess()) {
                                                ApplicationMetadata applicationMetadata =
                                                        result.getApplicationMetadata();
                                                mSessionId = result.getSessionId();
                                                String applicationStatus =
                                                        result.getApplicationStatus();
                                                boolean wasLaunched = result.getWasLaunched();
                                                Log.d(
                                                        TAG,
                                                        "application name: "
                                                                + applicationMetadata.getName()
                                                                + ", status: "
                                                                + applicationStatus
                                                                + ", sessionId: "
                                                                + mSessionId
                                                                + ", wasLaunched: "
                                                                + wasLaunched);
                                                mApplicationStarted = true;

                                                // Create the custom message
                                                // channel
                                                mChessChannel = new ChessChannel();
                                                try {
                                                    Cast.CastApi.setMessageReceivedCallbacks(
                                                            mApiClient,
                                                            mChessChannel.getNamespace(),
                                                            mChessChannel);
                                                    startBoardUpdates();
                                                } catch (IOException e) {
                                                    Log.e(
                                                            TAG,
                                                            "Exception while creating channel",
                                                            e);
                                                }

                                            } else {
                                                Log.e(TAG, "application could not launch");
                                                teardown(true);
                                            }
                                        }
                                    });
                }
            } catch (Exception e) {
                Log.e(TAG, "Failed to launch application", e);
            }
        }

        @Override
        public void onConnectionSuspended(int cause) {
            Log.d(TAG, "onConnectionSuspended");
            if (mApiClient == client) {
                mWaitingForReconnect = true;
            }
        }
    }

    /** Google Play services callbacks */
    private class ConnectionFailedListener implements GoogleApiClient.OnConnectionFailedListener {
        private final GoogleApiClient client;

        ConnectionFailedListener(GoogleApiClient client) {
            this.client = client;
        }

        @Override
        public void onConnectionFailed(ConnectionResult result) {
            Log.e(TAG, "onConnectionFailed ");

            if (mApiClient == client) {
                teardown(false);
            }
        }
    }

    /** Start the receiver app */
    private void launchReceiver() {
        try {
            mCastListener =
                    new Cast.Listener() {

                        @Override
                        public void onApplicationDisconnected(int errorCode) {
                            Log.d(TAG, "application has stopped");
                            if (mCastListener == this) {
                                teardown(true);
                            }
                        }
                    };
            // Connect to Google Play services
            Cast.CastOptions.Builder apiOptionsBuilder =
                    Cast.CastOptions.builder(mSelectedDevice, mCastListener);
            mApiClient =
                    new GoogleApiClient.Builder(getApplication())
                            .addApi(Cast.API, apiOptionsBuilder.build())
                            .build();
            mApiClient.registerConnectionCallbacks(new ConnectionCallbacks(mApiClient));
            mApiClient.registerConnectionFailedListener(new ConnectionFailedListener(mApiClient));

            mApiClient.connect();
        } catch (Exception e) {
            Log.e(TAG, "Failed launchReceiver", e);
        }
    }

    /** Custom message channel */
    class ChessChannel implements Cast.MessageReceivedCallback {

        /**
         * @return custom namespace
         */
        public String getNamespace() {
            return "urn:x-cast:nl.jwtc.chess.channel";
        }

        /*
         * Receive message from the receiver app
         */
        @Override
        public void onMessageReceived(CastDevice castDevice, String namespace, String message) {
            // Log.d(TAG, "onMessageReceived: " + message);
        }
    }

    /** Tear down the connection to the receiver */
    private void teardown(boolean selectDefaultRoute) {
        Log.d(TAG, "teardown");
        if (_timer != null) {
            _timer.cancel();
            _timer.purge();
            _timer = null;
        }
        _lastMessage = null;
        // Cleared first, so that callbacks caused by disconnecting are ignored.
        GoogleApiClient client = mApiClient;
        mApiClient = null;
        if (client != null) {
            if (mApplicationStarted && (client.isConnected() || client.isConnecting())) {
                try {
                    Cast.CastApi.stopApplication(client, mSessionId);
                    if (mChessChannel != null) {
                        Cast.CastApi.removeMessageReceivedCallbacks(
                                client, mChessChannel.getNamespace());
                    }
                } catch (IOException e) {
                    Log.e(TAG, "Exception while removing channel", e);
                }
            }
            // Also before the receiver has launched, or the connection would stay open.
            client.disconnect();
        }
        mApplicationStarted = false;
        mChessChannel = null;
        mCastListener = null;
        if (selectDefaultRoute) {
            mMediaRouter.selectRoute(mMediaRouter.getDefaultRoute());
        }
        mSelectedDevice = null;
        mWaitingForReconnect = false;
        mSessionId = null;
    }
}
