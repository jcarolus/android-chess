package jwtc.android.chess;

import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import androidx.core.view.MenuItemCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.mediarouter.app.MediaRouteActionProvider;
import jwtc.android.chess.activities.StartBaseActivity;

public class start extends StartBaseActivity {
    public static final String TAG = "start";

    private CastConnection castConnection;

    /** Called when the activity is first created. */
    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        castConnection = new ViewModelProvider(this).get(CastConnection.class);
    }

    @Override
    protected void onStart() {
        super.onStart();
        castConnection.startDiscovery();
    }

    @Override
    protected void onStop() {
        castConnection.stopDiscovery();
        super.onStop();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        super.onCreateOptionsMenu(menu);
        getMenuInflater().inflate(R.menu.start_topmenu, menu);
        MenuItem mediaRouteMenuItem = menu.findItem(R.id.media_route_menu_item);
        MediaRouteActionProvider mediaRouteActionProvider =
                (MediaRouteActionProvider) MenuItemCompat.getActionProvider(mediaRouteMenuItem);
        // Set the MediaRouteActionProvider selector for device discovery.
        mediaRouteActionProvider.setRouteSelector(castConnection.routeSelector());
        return true;
    }
}
