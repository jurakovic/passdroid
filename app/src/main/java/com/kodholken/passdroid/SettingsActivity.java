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

import com.kodholken.passdroid.R;
import com.kodholken.passdroid.db.SystemData;
import com.kodholken.passdroid.db.Vaults;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.SharedPreferences.OnSharedPreferenceChangeListener;
import android.database.SQLException;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.preference.CheckBoxPreference;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.Preference.OnPreferenceChangeListener;
import android.preference.Preference.OnPreferenceClickListener;
import android.preference.PreferenceCategory;
import android.preference.PreferenceGroup;
import android.provider.Settings;
import android.text.InputFilter;
import android.view.View;
import android.view.WindowManager.LayoutParams;
import android.view.autofill.AutofillManager;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.RequiresApi;

/**
 * The settings, in groups (res/xml/settings.xml): first what belongs to the
 * vault the user is logged into, under the vault's name: its name, the
 * screen it opens with after a login, its shortcut on the home screen, its
 * master password, its fingerprint unlock, its import and export, and
 * deleting it. Then the app's settings, the same in every vault: "Add
 * vault…", which adds another vault with InitializeActivity while the user
 * stays logged into this one, and the autofill service; logout and
 * clipboard; appearance.
 */
public class SettingsActivity extends TimeoutPreferenceActivity
                              implements OnSharedPreferenceChangeListener {
    private static final int REQUEST_AUTOFILL_SERVICE = 1;

    private CheckBoxPreference biometricPreference;
    // The group of what belongs to the vault the user is logged into,
    // titled with its name
    private PreferenceCategory vaultGroup;
    // The name of the vault the user is logged into, see Vaults
    private Preference vaultNamePreference;
    // The view the list opens with after a login to that vault, see Vaults
    private ListPreference startViewPreference;
    // Adds the vault's shortcut to the home screen, see VaultShortcuts. null
    // before Android 8.0, which has no such shortcuts.
    private Preference shortcutPreference;
    // A master password is being checked before the vault is deleted
    private boolean checking;
    // Whether Passdroid++ is Android's autofill service. null before
    // Android 8.0, which has no autofill.
    private Preference autofillPreference;
    private boolean resumed;
    // A setting was changed while another screen was in front, e.g. by an
    // import. The check boxes and lists of this screen only read their
    // values when they are created, so it is created again.
    private boolean stale;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        addPreferencesFromResource(R.xml.settings);

        getPreferenceScreen().getSharedPreferences().registerOnSharedPreferenceChangeListener(this);

        findPreference("change_password").setIntent(
                new Intent(this, ChangePasswordActivity.class));
        findPreference("import_export").setIntent(
                new Intent(this, ImportExportActivity.class));
        // Adds a vault without leaving the vault the user is logged into
        findPreference("add_vault").setIntent(
                new Intent(this, InitializeActivity.class)
                    .putExtra(InitializeActivity.EXTRA_ADD_VAULT_IN_SESSION, true));

        // findPreference() looks into the groups too
        vaultGroup = (PreferenceCategory) findPreference("vault_group");
        vaultNamePreference = findPreference("vault_name");
        vaultNamePreference.setOnPreferenceClickListener(new OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                renameVault();
                return true;
            }
        });
        startViewPreference = (ListPreference) findPreference("start_view");
        startViewPreference.setOnPreferenceChangeListener(new OnPreferenceChangeListener() {
            @Override
            public boolean onPreferenceChange(Preference preference, Object newValue) {
                return storeStartView((String) newValue);
            }
        });
        shortcutPreference = findPreference("vault_shortcut");
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            vaultGroup.removePreference(shortcutPreference);
            shortcutPreference = null;
        } else {
            shortcutPreference.setOnPreferenceClickListener(new OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    addShortcut();
                    return true;
                }
            });
        }
        findPreference("delete_vault").setOnPreferenceClickListener(new OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                confirmDeleteVault();
                return true;
            }
        });

        biometricPreference = (CheckBoxPreference) findPreference("biometric_unlock");
        biometricPreference.setOnPreferenceChangeListener(new OnPreferenceChangeListener() {
            @Override
            public boolean onPreferenceChange(Preference preference, Object newValue) {
                if ((Boolean) newValue) {
                    // The preference is checked when the user has
                    // authenticated, see enableBiometricUnlock().
                    enableBiometricUnlock();
                    return false;
                }

                BiometricUnlock.disable(SettingsActivity.this);
                return true;
            }
        });

        autofillPreference = findPreference("autofill_service");
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            // The screen's removePreference() only looks at its direct
            // children, the groups
            ((PreferenceGroup) findPreference("app_group")).removePreference(autofillPreference);
            autofillPreference = null;
        } else {
            autofillPreference.setOnPreferenceClickListener(new OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    toggleAutofill();
                    return true;
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;

        if (stale && !isFinishing()) {
            recreate();
            return;
        }

        if (!Session.getInstance().isLoggedIn()) {
            // Finished by the base class
            return;
        }

        String name = Vaults.getName(this, Vaults.getCurrentId(this));
        vaultGroup.setTitle(getString(R.string.settings_vault_group, name));
        vaultNamePreference.setSummary(name);
        // Also after an import, which may have changed it
        startViewPreference.setValue(
                Vaults.getStartView(this, Vaults.getCurrentId(this)));

        // Biometric unlock may have been turned off, e.g. after the
        // master password was changed.
        boolean enabled = BiometricUnlock.isEnabled(this);
        boolean available = BiometricUnlock.isAvailable(this);

        biometricPreference.setChecked(enabled);
        biometricPreference.setEnabled(enabled || available);
        biometricPreference.setSummary(enabled || available ?
                                       R.string.biometric_setting_summary :
                                       R.string.biometric_not_available);

        // Also after another launcher was chosen
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            shortcutPreference != null) {
            updateShortcutPreference();
        }

        // Also after Android's settings, which may have changed it
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            autofillPreference != null) {
            updateAutofillPreference();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        // This is called before onResume() so check for timeout here as well
        Session.clearTimeoutTimer(this);
        if (!Session.getInstance().isLoggedIn()) {
            finish();
        }
        // onResume() shows whether autofill is on now
    }

    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
    }

    /**
     * Show whether the launcher can add a shortcut.
     */
    @RequiresApi(Build.VERSION_CODES.O)
    private void updateShortcutPreference() {
        boolean supported = VaultShortcuts.isSupported(this);
        shortcutPreference.setEnabled(supported);
        shortcutPreference.setSummary(supported ?
                                      R.string.vault_shortcut_summary :
                                      R.string.vault_shortcut_not_supported);
    }

    /**
     * Ask the launcher to add the shortcut of the vault the user is logged
     * into to the home screen.
     */
    @RequiresApi(Build.VERSION_CODES.O)
    private void addShortcut() {
        if (!Session.getInstance().isLoggedIn()) {
            return;
        }

        // The launcher asks in its own activity, like the file picker. No
        // result comes back: onResume() clears the timer, as always.
        Session.getInstance().setExtendedTimeout(true);
        String id = Vaults.getCurrentId(this);
        if (!VaultShortcuts.pin(this, id, Vaults.getName(this, id))) {
            Session.getInstance().setExtendedTimeout(false);
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.vault_shortcut_failed));
        }
    }

    /**
     * Show whether Passdroid++ is the autofill service.
     */
    @RequiresApi(Build.VERSION_CODES.O)
    private void updateAutofillPreference() {
        AutofillManager manager = getSystemService(AutofillManager.class);
        if (manager == null || !manager.isAutofillSupported()) {
            autofillPreference.setEnabled(false);
            autofillPreference.setSummary(R.string.autofill_setting_not_available);
            return;
        }

        autofillPreference.setEnabled(true);
        autofillPreference.setSummary(manager.hasEnabledAutofillServices() ?
                                      R.string.autofill_setting_on :
                                      R.string.autofill_setting_off);
    }

    /**
     * Turned off, ask Android to make Passdroid++ the autofill service, in
     * its own dialog. Turned on, ask whether to stop it.
     */
    @RequiresApi(Build.VERSION_CODES.O)
    private void toggleAutofill() {
        final AutofillManager manager = getSystemService(AutofillManager.class);
        if (manager == null || !manager.isAutofillSupported()) {
            return;
        }

        if (manager.hasEnabledAutofillServices()) {
            new AlertDialog.Builder(this)
                .setMessage(R.string.autofill_disable_question)
                .setPositiveButton(R.string.autofill_disable, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        manager.disableAutofillServices();
                        updateAutofillPreference();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
            return;
        }

        Intent intent = new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
                                   Uri.parse("package:" + getPackageName()));
        // Android's dialog is another app's activity, like the file picker
        Session.getInstance().setExtendedTimeout(true);
        try {
            startActivityForResult(intent, REQUEST_AUTOFILL_SERVICE);
        } catch (ActivityNotFoundException ex) {
            Session.getInstance().setExtendedTimeout(false);
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.autofill_setting_not_available));
        }
    }

    /**
     * Ask for a new name of the vault the user is logged into. It must not
     * be empty or another vault's, as when a vault is added.
     */
    private void renameVault() {
        View view = View.inflate(this, R.layout.vault_name_dialog, null);
        final EditText field = (EditText) view.findViewById(R.id.dialog_vault_name);
        field.setFilters(new InputFilter [] {
            new InputFilter.LengthFilter(Vaults.MAX_NAME_LENGTH)
        });
        field.setText(Vaults.getName(this, Vaults.getCurrentId(this)));
        field.setSelection(field.getText().length());

        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.vault_name_setting)
            .setView(view)
            .setPositiveButton(R.string.ok, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    storeVaultName(field.getText().toString());
                }
            })
            .setNegativeButton(R.string.cancel, null)
            .create();
        dialog.getWindow().setSoftInputMode(LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dialog.show();
        field.requestFocus();
    }

    private void storeVaultName(String text) {
        if (!Session.getInstance().isLoggedIn()) {
            return;
        }

        String id = Vaults.getCurrentId(this);
        String name = Vaults.cleanName(text);
        if (name == null) {
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.vault_name_required));
            return;
        }
        if (Vaults.isNameTaken(this, Vaults.list(this), name, id)) {
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.vault_name_taken));
            return;
        }

        try {
            Vaults.rename(this, id, name);
        } catch (SQLException ex) {
            ex.printStackTrace();
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.vault_rename_failed) + " " +
                              Utils.describeWriteError(this, ex));
            return;
        }
        vaultGroup.setTitle(getString(R.string.settings_vault_group, name));
        vaultNamePreference.setSummary(name);
        // The list shows the name
        Session.getInstance().setNeedReload(true);
    }

    /**
     * Store the view the list opens with after the next login to the vault
     * the user is logged into.
     *
     * @return false if it wasn't stored, so the setting keeps the stored one.
     */
    private boolean storeStartView(String view) {
        if (!Session.getInstance().isLoggedIn()) {
            return false;
        }

        try {
            Vaults.setStartView(this, Vaults.getCurrentId(this), view);
        } catch (SQLException ex) {
            ex.printStackTrace();
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.start_view_failed) + " " +
                              Utils.describeWriteError(this, ex));
            return false;
        }
        return true;
    }

    /**
     * Ask whether to delete the vault the user is logged into, and suggest
     * an export first, since it can't be undone.
     */
    private void confirmDeleteVault() {
        String name = Vaults.getName(this, Vaults.getCurrentId(this));
        new AlertDialog.Builder(this)
            .setTitle(R.string.vault_delete_setting)
            .setMessage(getString(R.string.vault_delete_question, name))
            .setPositiveButton(R.string.vault_delete, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    askDeletePassword(false);
                }
            })
            .setNeutralButton(R.string.vault_delete_export, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    startActivity(new Intent(SettingsActivity.this, FileExportActivity.class));
                }
            })
            .setNegativeButton(R.string.cancel, null)
            .show();
    }

    /**
     * Ask for the vault's master password before it is deleted, as before
     * an unencrypted export, so that whoever holds the unlocked app can't
     * delete it without knowing the password. The fingerprint isn't offered.
     *
     * @param wrong true if the password entered before was wrong.
     */
    private void askDeletePassword(boolean wrong) {
        View view = View.inflate(this, R.layout.password_dialog, null);
        final EditText field = (EditText) view.findViewById(R.id.dialog_password);
        FontSetting.applyToPasswordField(field);

        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.vault_delete_setting)
            .setMessage(wrong ? R.string.vault_delete_password_wrong :
                                R.string.vault_delete_password)
            .setView(view)
            .setPositiveButton(R.string.vault_delete, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    checkDeletePassword(field.getText().toString());
                }
            })
            .setNegativeButton(R.string.cancel, null)
            .create();
        // A dialog has its own window, without the FLAG_SECURE of the
        // activity that keeps it out of screenshots
        dialog.getWindow().setFlags(LayoutParams.FLAG_SECURE, LayoutParams.FLAG_SECURE);
        dialog.getWindow().setSoftInputMode(LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dialog.show();
        field.requestFocus();
    }

    /**
     * Check the master password against the vault's record in the
     * background, since it is slow. The right one deletes the vault, a
     * wrong one asks again. Nothing is deleted if the user has been logged
     * out meanwhile, since another vault may be the current one then.
     */
    private void checkDeletePassword(final String password) {
        if (checking) {
            return;
        }

        final String record = new SystemData(this).getKey();
        final boolean [] correct = new boolean[1];
        final int login = Session.getInstance().getLoginId();

        checking = true;
        Utils.runWithProgress(this, getString(R.string.checking), new Runnable() {
            @Override
            public void run() {
                MasterKey key = MasterKey.unlock(password, record);
                if (key != null) {
                    // Only the check is needed
                    Arrays.fill(key.getKey(), (byte) 0);
                    correct[0] = true;
                }
            }
        }, new Runnable() {
            @Override
            public void run() {
                checking = false;
                if (!Session.getInstance().isSameLogin(login)) {
                    finish();
                    return;
                }

                if (correct[0]) {
                    deleteVault();
                } else {
                    askDeletePassword(true);
                }
            }
        });
    }

    /**
     * Log out and delete the vault. The list, below this screen, finishes
     * after the logout, and the login screen opens another vault, or
     * finishes too if this was the last one, so that the setup starts.
     */
    private void deleteVault() {
        String id = Vaults.getCurrentId(this);
        Session.getInstance().logout();
        if (!Vaults.delete(this, id)) {
            Utils.error("Failed to delete the vault");
            Toast.makeText(this, R.string.vault_delete_failed, Toast.LENGTH_LONG).show();
        }
        finish();
    }

    private void enableBiometricUnlock() {
        if (MasterKey.isLegacy(new SystemData(this).getKey())) {
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.biometric_enable_upgrade_first));
            return;
        }

        BiometricUnlock.enable(this, Session.getInstance().getKey(),
                               new BiometricUnlock.Listener() {
            @Override
            public void onSuccess(byte [] key) {
                if (!isFinishing() && !isDestroyed()) {
                    biometricPreference.setChecked(true);
                }
            }

            @Override
            public void onFailure(String message) {
                if (message != null && !isFinishing() && !isDestroyed()) {
                    Utils.alertDialog(SettingsActivity.this,
                                      getString(R.string.failure), message);
                }
            }
        });
    }

    @Override
    protected void onDestroy() {
        getPreferenceScreen().getSharedPreferences().unregisterOnSharedPreferenceChangeListener(this);
        super.onDestroy();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        Session.getInstance().setNeedReload(true);

        if (!resumed) {
            stale = true;
            return;
        }

        if (ThemeSetting.PREFERENCE.equals(key)) {
            recreate();
        }
    }
}
