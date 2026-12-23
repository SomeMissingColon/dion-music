package com.eddyizm.tempus.requests;

import android.app.Activity;
import android.view.MenuItem;

import com.eddyizm.tempus.R;
import com.google.android.material.bottomnavigation.BottomNavigationView;

/** Shows the Request tab only where the flavor offers requests and a server is connected. */
public final class RequestsUi {
    private RequestsUi() {
    }

    public static void syncTab(Activity activity) {
        if (activity == null) return;
        BottomNavigationView nav = activity.findViewById(R.id.bottom_navigation);
        if (nav == null) return;
        MenuItem item = nav.getMenu().findItem(R.id.requestFragment);
        if (item != null) {
            item.setVisible(RequestsConfig.featureEnabled(activity) && RequestsConfig.isConnected());
        }
    }
}
