package com.kodholken.passdroid;

import com.kodholken.passdroid.db.Vaults;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Started by the shortcut of a vault on the home screen, see VaultShortcuts.
 * A screen without a window, which decides what to do and finishes at once:
 * - Logged out, it makes the vault current and opens the login screen
 *   afresh, which opens the vault's fingerprint prompt if it has fingerprint
 *   unlock turned on.
 * - Logged into the vault, it brings the app to the front as it is, e.g. with
 *   an open editor.
 * - Logged into another vault, it logs out of that one first and goes on as
 *   when logged out. The editors keep their changes as a draft, as at any
 *   logout.
 * - If the vault no longer exists, it says so and brings the app to the front
 *   as it is. Launchers don't start a disabled shortcut, so this is only for
 *   one that couldn't be disabled.
 *
 * The shortcuts on the home screen keep its name and the extra across updates
 * of the app, so neither may change.
 */
public class VaultShortcutActivity extends Activity {
    /** The id of the shortcut's vault, see Vaults. */
    public static final String EXTRA_VAULT = "vault";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Ends a session whose logout is due, e.g. after the app has been in
        // the background, before it is checked. The timer goes on: the app
        // may come to the front with another app's screen on top, such as
        // the file picker, and then no screen of the session would start it
        // again.
        Session.logoutIfDue(this);

        String id = getIntent().getStringExtra(EXTRA_VAULT);
        boolean exists = false;
        for (Vaults.Vault vault : Vaults.checkCurrent(this)) {
            if (vault.id.equals(id)) {
                exists = true;
            }
        }

        switch (VaultShortcuts.actionFor(Session.getInstance().isLoggedIn(), exists,
                                         Vaults.getCurrentId(this).equals(id))) {
        case OPEN:
            openApp(false);
            break;
        case SWITCH:
            switchVault(id);
            break;
        case LOG_OUT_AND_SWITCH:
            Session.logoutAndClose(this, "the shortcut of another vault");
            switchVault(id);
            break;
        case GONE:
            Toast.makeText(getApplicationContext(), R.string.vault_shortcut_gone,
                           Toast.LENGTH_LONG).show();
            openApp(false);
            break;
        }

        // Android requires it before onResume() of a screen without a window
        finish();
    }

    /**
     * Make a vault the current one and open the login screen on it. Only
     * while the user is logged out.
     */
    private void switchVault(String id) {
        Vaults.setCurrent(this, id);
        // The login screen opens the fingerprint prompt, also right after a
        // logout from the menu: the flag is only cleared when the login
        // screen stops, which it hasn't in a window beside the launcher
        Session.getInstance().setLoggedOutByUser(false);
        openApp(true);
    }

    /**
     * Bring the app to the front, or start it.
     *
     * @param fresh true to close its open screens and start it again, so that
     *              MainActivity prepares the current vault's database and
     *              starts the login screen, false to show it as it is.
     */
    private void openApp(boolean fresh) {
        // The intent launchers start the app with, so that a task started
        // here is the one they bring to the front too, see
        // MainActivity.onCreate()
        Intent intent = Intent.makeMainActivity(new ComponentName(this, MainActivity.class));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (fresh) {
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
        }
        startActivity(intent);
    }
}
