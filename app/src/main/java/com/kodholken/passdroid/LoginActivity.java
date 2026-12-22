/*    
    This file is part of the Passdroid password management software.
    
    Copyright (C) 2009-2012  Magnus Eriksson <eriksson.mag@gmail.com>

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/

package com.kodholken.passdroid;

import java.util.Arrays;
import java.util.List;

import com.kodholken.passdroid.R;
import com.kodholken.passdroid.db.DbMigration;
import com.kodholken.passdroid.db.SystemData;
import com.kodholken.passdroid.db.Vaults;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.View.OnKeyListener;
import android.view.Window;
import android.view.WindowManager.LayoutParams;
import android.widget.Button;
import android.widget.EditText;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

/**
 * Activity that displays the login screen and verifies the master password.
 *
 * It logs into the current vault. With more than one vault, the button at
 * the top shows it and lets the user choose another one, or add one, which
 * InitializeActivity sets up. A swipe on it to the left switches to the next
 * vault, one to the right to the one before. With one vault the button is
 * hidden, so that the screen looks as it did before there were vaults; a
 * vault is then added in the settings.
 */
public class LoginActivity extends Activity {
    // Started for a result, to unlock for autofill (see AutofillActivity):
    // after the login it returns RESULT_OK instead of opening the password
    // list, and back returns RESULT_CANCELED instead of leaving the app.
    // The list of vaults then offers only the vaults there are: a vault
    // added here would open the list instead of returning to the app that
    // asked.
    public static final String EXTRA_FOR_RESULT = "for_result";

    // Kept across a rotation by RetainedText instead of the saved state
    private static final int [] SECRET_FIELDS = { R.id.login_password };

    private Button vaultButton;
    private Button loginButton;
    private Button fingerprintButton;
    private EditText passwordView;
    private boolean loggingIn = false;
    // Used to show the fingerprint prompt automatically only once each time
    // the login screen is shown.
    private boolean biometricPromptShown = false;
    private String theme;  // The theme setting the activity was created with
    private boolean forResult;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(newBase);
        theme = ThemeSetting.apply(this);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Kept out of screenshots, screen recordings and the recent apps,
        // like the screens of a session: the master password is typed here,
        // and a password field shows each typed character for a moment.
        // This screen doesn't extend a timeout base class, which sets it.
        getWindow().setFlags(LayoutParams.FLAG_SECURE, LayoutParams.FLAG_SECURE);

        requestWindowFeature(Window.FEATURE_NO_TITLE);

        forResult = getIntent().getBooleanExtra(EXTRA_FOR_RESULT, false);

        // If we are already logged in we are done. This will return control
        // to the MainActivity which is responsible for creating and launching
        // the password list, or to the activity that asked for a login.
        if (Session.getInstance().isLoggedIn()) {
            finishLoggedIn();
            return;
        }

        setContentView(R.layout.login);

        passwordView = (EditText) findViewById(R.id.login_password);
        passwordView.setOnKeyListener(new OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    switch (keyCode) {
                    case KeyEvent.KEYCODE_DPAD_CENTER:
                    case KeyEvent.KEYCODE_ENTER:
                        handleLogin();
                        return true;
                    }
                }
                return false;
            }
        });
        RetainedText.restore(this, getLastNonConfigurationInstance(),
                             SECRET_FIELDS);

        loginButton = (Button) this.findViewById(R.id.login_button);

        loginButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                handleLogin();
            }
        });

        fingerprintButton = (Button) findViewById(R.id.fingerprint_button);
        fingerprintButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                startBiometricUnlock();
            }
        });

        vaultButton = (Button) findViewById(R.id.vault_button);
        vaultButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                handleVaultButton();
            }
        });
        // A swipe to the left goes to the next vault, one to the right to the
        // one before. A tap is still a click, handled above.
        HorizontalSwipe.attach(vaultButton, new HorizontalSwipe.Listener() {
            @Override
            public void onSwipe(boolean left) {
                switchVault(left);
            }
        });

        Utils.applySystemBarInsets(this);

        // From Android 13 back events are delivered through callbacks instead
        // of onBackPressed() (see android:enableOnBackInvokedCallback).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    new OnBackInvokedCallback() {
                        @Override
                        public void onBackInvoked() {
                            handleBack();
                        }
                    });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (Session.getInstance().isLoggedIn()) {
            finishLoggedIn();
            return ;
        }

        // The theme was changed in the settings while the user was logged
        // in, this activity stays below the password list
        if (!theme.equals(ThemeSetting.get(this))) {
            recreate();
            return;
        }

        // Here rather than in onCreate(), so that a font chosen in the
        // settings applies after a logout too
        if (passwordView != null) {
            FontSetting.applyToPasswordField(passwordView);
        }

        // Also after a vault was added or deleted
        List<Vaults.Vault> vaults = Vaults.checkCurrent(this);
        if (vaults.isEmpty()) {
            // The last vault was deleted: MainActivity, below, starts the
            // setup
            if (forResult) {
                setResult(RESULT_CANCELED);
            }
            finish();
            return;
        }
        updateVaultButton(vaults);

        // Show the fingerprint prompt automatically, unless the user just
        // logged out
        if (updateFingerprintButton() && !biometricPromptShown &&
            !Session.getInstance().isLoggedOutByUser()) {
            biometricPromptShown = true;
            startBiometricUnlock();
        }
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return RetainedText.collect(this, SECRET_FIELDS);
    }

    @Override
    protected void onStop() {
        super.onStop();

        // Emptied when the screen is left, e.g. for the password list or
        // another app, but kept across a rotation
        if (passwordView != null && !isChangingConfigurations()) {
            passwordView.setText("");
        }

        // Show the fingerprint prompt again when we come back, also after
        // the user logged out
        biometricPromptShown = false;
        Session.getInstance().setLoggedOutByUser(false);
    }

    /**
     * Show the current vault on the vault button when there is more than
     * one. With one vault the button is hidden, so that the screen looks as
     * it did before there were vaults.
     */
    private void updateVaultButton(List<Vaults.Vault> vaults) {
        if (vaults.size() > 1) {
            String current = Vaults.getCurrentId(this);
            for (Vaults.Vault vault : vaults) {
                if (vault.id.equals(current)) {
                    vaultButton.setText(getString(R.string.vault_button,
                                                  vault.getName(this)));
                }
            }
            vaultButton.setVisibility(View.VISIBLE);
        } else {
            vaultButton.setVisibility(View.GONE);
        }
    }

    private void handleVaultButton() {
        if (loggingIn) {
            return;
        }

        // The button is only shown with more than one vault
        List<Vaults.Vault> vaults = Vaults.checkCurrent(this);
        if (vaults.size() > 1) {
            chooseVault(vaults);
        }
    }

    /**
     * Switch to the next vault, or to the one before, in the order of the
     * list of vaults, wrapping around at the ends, as choosing it in the
     * list does. Nothing with one vault, while a login is under way, or once
     * the user is logged in (see selectVault()).
     */
    private void switchVault(boolean next) {
        if (loggingIn) {
            return;
        }

        // Also after a vault was added or deleted elsewhere
        List<Vaults.Vault> vaults = Vaults.checkCurrent(this);
        String id = Vaults.neighbor(vaults, Vaults.getCurrentId(this), next);
        if (id != null) {
            selectVault(id);
        }
    }

    /**
     * Let the user choose the vault to log into from the list of vaults, or
     * add one.
     */
    private void chooseVault(final List<Vaults.Vault> vaults) {
        String current = Vaults.getCurrentId(this);
        CharSequence [] names = new CharSequence[vaults.size()];
        int checked = -1;
        for (int i = 0; i < vaults.size(); i++) {
            names[i] = vaults.get(i).getName(this);
            if (vaults.get(i).id.equals(current)) {
                checked = i;
            }
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
            .setTitle(R.string.vault_choose)
            .setSingleChoiceItems(names, checked, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    dialog.dismiss();
                    selectVault(vaults.get(which).id);
                }
            });
        if (!forResult) {
            builder.setPositiveButton(R.string.vault_add, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    addVault();
                }
            });
        }
        AlertDialog dialog = builder.create();
        // A dialog has its own window, without the FLAG_SECURE of the
        // activity
        dialog.getWindow().setFlags(LayoutParams.FLAG_SECURE, LayoutParams.FLAG_SECURE);
        dialog.show();
    }

    /**
     * Make a vault the current one, the one the next login opens, and
     * prepare its database as MainActivity does at the start. The password
     * typed for the other vault is cleared, and the fingerprint prompt opens
     * if the vault has fingerprint unlock turned on.
     */
    private void selectVault(String id) {
        if (id.equals(Vaults.getCurrentId(this)) || Session.getInstance().isLoggedIn()) {
            return;
        }

        Vaults.setCurrent(this, id);
        SystemData system = new SystemData(this);
        system.verifyTable();
        DbMigration.preLoginMigration(system);

        passwordView.setText("");
        updateVaultButton(Vaults.checkCurrent(this));
        if (updateFingerprintButton()) {
            biometricPromptShown = true;
            startBiometricUnlock();
        }
    }

    /**
     * Set up a new vault and log into it. Back returns here.
     */
    private void addVault() {
        Intent intent = new Intent(this, InitializeActivity.class);
        intent.putExtra(InitializeActivity.EXTRA_ADD_VAULT, true);
        startActivity(intent);
    }

    /**
     * Show the fingerprint button if biometric unlock is turned on.
     *
     * @return true if the button is shown.
     */
    private boolean updateFingerprintButton() {
        boolean show = BiometricUnlock.isEnabled(this) &&
                       BiometricUnlock.isAvailable(this);
        fingerprintButton.setVisibility(show ? View.VISIBLE : View.GONE);
        return show;
    }

    private void startBiometricUnlock() {
        // The key is of this vault, and is checked against its record
        final String vault = Vaults.getCurrentId(this);
        BiometricUnlock.unlock(this, new BiometricUnlock.Listener() {
            @Override
            public void onSuccess(byte [] key) {
                if (isFinishing() || isDestroyed()) {
                    Arrays.fill(key, (byte) 0);
                } else if (Session.getInstance().isLoggedIn() ||
                           !vault.equals(Vaults.getCurrentId(LoginActivity.this))) {
                    // The user logged in on another login screen meanwhile, or
                    // chose another vault there or with a vault's shortcut
                    Arrays.fill(key, (byte) 0);
                    catchUp();
                } else {
                    biometricLogin(key);
                }
            }

            @Override
            public void onFailure(String message) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }

                // Biometric unlock may have been turned off
                updateFingerprintButton();
                if (message != null) {
                    Utils.alertDialog(LoginActivity.this,
                                      getString(R.string.failure), message);
                }
            }
        });
    }

    private void biometricLogin(byte [] key) {
        // The stored key should always match the current master key, since it
        // is removed when the key is changed. Check it anyway rather than
        // logging in with a key that can not decrypt the passwords.
        String record = new SystemData(this).getKey();
        if (MasterKey.isLegacy(record) || !MasterKey.verifyKey(key, record)) {
            BiometricUnlock.disable(this);
            updateFingerprintButton();
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.biometric_unlock_failed) + " " +
                              getString(R.string.biometric_turned_off));
            return;
        }

        loginDone(key, null, false);
    }

    /**
     * Back handler for Android 12 and earlier. Later versions use the
     * callback registered in onCreate().
     */
    @SuppressLint("GestureBackNavigation")
    @Override
    public void onBackPressed() {
        handleBack();
    }

    private void handleBack() {
        if (forResult) {
            // Back to the activity that asked for a login, e.g. in the app
            // whose login was to be filled
            setResult(RESULT_CANCELED);
            finish();
            return;
        }

        // A back key on the login menu should exit the application
        // so we need to indicate to MainActivity that it should exit
        // in onResume()
        Session.getInstance().setExitMain(true);
        finish();
    }

    /**
     * Finish once the user is logged in, with RESULT_OK if the login was
     * asked for a result.
     */
    private void finishLoggedIn() {
        if (forResult) {
            setResult(RESULT_OK);
        }
        finish();
    }

    /**
     * Catch up with another login screen, e.g. the one autofill opens in
     * another app, once a login here was given up because the user logged
     * in there, or chose another vault there or with a vault's shortcut,
     * meanwhile. In split screen, from Android 10 on, both screens stay
     * resumed, so onResume() doesn't run here to do it. Logged in, this
     * screen is done, as in onResume(); otherwise it shows the vault now
     * current, the one its next login opens.
     */
    private void catchUp() {
        if (Session.getInstance().isLoggedIn()) {
            finishLoggedIn();
            return;
        }

        updateVaultButton(Vaults.checkCurrent(this));
        updateFingerprintButton();
    }

    /**
     * Handler for when the user press the login button after entering the
     * master password. If the correct password is entered we flag the user as
     * logged in and return control to the MainActivity which will launch the
     * 
     */
    private void handleLogin() {
        if (loggingIn) {
            return;
        }

        final String password = passwordView.getText().toString();
        // Not left in the field, which stays below the password list for
        // the whole session
        passwordView.setText("");
        // The key is of this vault, and is checked against its record
        final String vault = Vaults.getCurrentId(this);
        final String record = new SystemData(this).getKey();
        final MasterKey [] keys = new MasterKey[2];

        loggingIn = true;
        Utils.runWithProgress(this, "Logging in…", new Runnable() {
            @Override
            public void run() {
                keys[0] = MasterKey.unlock(password, record);

                // Databases from Passdroid 2.3 and earlier are upgraded to the
                // current key derivation, which requires the password.
                if (keys[0] != null && MasterKey.isLegacy(record)) {
                    keys[1] = MasterKey.create(password);
                }
            }
        }, new Runnable() {
            @Override
            public void run() {
                loggingIn = false;
                // Another vault was chosen meanwhile, e.g. on the login
                // screen that autofill opens in another app, so the key is
                // not the current vault's, or the user logged in there and
                // the session has a key
                if (Session.getInstance().isLoggedIn() ||
                    !vault.equals(Vaults.getCurrentId(LoginActivity.this))) {
                    for (MasterKey key : keys) {
                        if (key != null) {
                            Arrays.fill(key.getKey(), (byte) 0);
                        }
                    }
                    catchUp();
                    return;
                }

                loginDone(keys[0] != null ? keys[0].getKey() : null, keys[1],
                          MasterKey.isTooShort(password));
            }
        });
    }

    /**
     * @param key         master key, derived from the entered password or
     *                    stored for biometric unlock. null if the password
     *                    was incorrect.
     * @param upgradedKey new key to re-encrypt a legacy database with, or null.
     * @param shortPassword true if the master password is shorter than is
     *                      required for new master passwords.
     */
    private void loginDone(byte [] key, MasterKey upgradedKey,
                           boolean shortPassword) {
        if (key == null) {
            Utils.alertDialog(this, "Login Failure",
            "The supplied password was incorrect.");
            passwordView.requestFocus();
            return;
        }

        Session.getInstance().setKey(key);
        Session.getInstance().setLoggedIn();

        DbMigration.postLoginMigration(this);

        if (upgradedKey != null) {
            if (DbMigration.changeKey(this, key, upgradedKey)) {
                Session.getInstance().setKey(upgradedKey.getKey());
                Session.getInstance().setNeedReload(true);
                Arrays.fill(key, (byte) 0);
            } else {
                // We keep using the legacy key and try again at next login
                Utils.error("Failed to upgrade the master key");
                Arrays.fill(upgradedKey.getKey(), (byte) 0);
            }
        }

        // Asked for a result, e.g. by autofill: the offer of a draft waits
        // until the list is opened, and the reminder about a short master
        // password until a login opens it. The reminder setting is stored
        // again here, as the list does after the other logins, so that every
        // login stores it.
        if (forResult) {
            ShortPasswordReminder.renew(this, Session.getInstance().getKey());
            finishLoggedIn();
            return;
        }

        Intent intent = new Intent(this, PasswordListActivity.class);
        intent.putExtra(PasswordListActivity.EXTRA_SHORT_PASSWORD, shortPassword);
        startActivity(intent);
    }
}
