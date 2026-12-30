package com.kodholken.passdroid;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.preference.PreferenceActivity;
import android.view.WindowManager.LayoutParams;

public class TimeoutPreferenceActivity extends PreferenceActivity {
    private static final String STATE_LOGIN = "session_login";

    private BroadcastReceiver receiver;
    private String theme;  // The theme setting the activity was created with
    // The login the screen was started in, see Session.getLoginId()
    private int sessionLoginId;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(newBase);
        theme = ThemeSetting.apply(this);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        getWindow().setFlags(LayoutParams.FLAG_SECURE, LayoutParams.FLAG_SECURE);

        // A recreated screen belongs to the login it was first created in,
        // also in a later process. A state without it, saved by an older
        // version, gives 0, which is no login's number, so the screen closes.
        sessionLoginId = savedInstanceState != null ?
                         savedInstanceState.getInt(STATE_LOGIN) :
                         Session.getInstance().getLoginId();

        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                // E.g. the alarm of an earlier process, which an update or
                // swiping the app away ended, is not this session's timeout
                if (!Session.getInstance().isTimeoutDue()) {
                    Utils.debug("Timeout broadcast ignored: no timeout is due");
                    return;
                }

                Utils.debug("Timeout broadcast: logout");
                Session.getInstance().setLoggedIn(false);
                finish();
            }
        };

        Session.registerTimeoutReceiver(this, receiver);

        super.onCreate(savedInstanceState);
    }

    @Override
    protected void onPostCreate(Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);
        Utils.applySystemBarInsets(this);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_LOGIN, sessionLoginId);
    }

    /**
     * Whether the login the screen was started in is over, also if the user
     * has logged in again since, maybe into another vault. The screen must
     * not show or change anything then, and finishes in onResume().
     */
    protected boolean isLoginOver() {
        return !Session.getInstance().isSameLogin(sessionLoginId);
    }

    @Override
    protected void onPause() {
        if (Session.getInstance().decResume() == 0) {
            Session.setTimeoutTimer(this);
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        Session.getInstance().incResume();
        Session.clearTimeoutTimer(this);
        super.onResume();

        // The session may have timed out or the process may have been
        // restarted while we were in the background, and the user may have
        // logged in again since, maybe into another vault, e.g. to fill a
        // login into another app.
        if (isLoginOver()) {
            finish();
        } else if (!theme.equals(ThemeSetting.get(this))) {
            // The theme was changed in the settings
            recreate();
        }
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(receiver);
        super.onDestroy();
    }
}
