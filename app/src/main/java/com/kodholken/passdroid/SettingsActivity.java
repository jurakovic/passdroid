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

import com.kodholken.passdroid.R;
import com.kodholken.passdroid.db.SystemData;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.SharedPreferences.OnSharedPreferenceChangeListener;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.preference.CheckBoxPreference;
import android.preference.Preference;
import android.preference.Preference.OnPreferenceChangeListener;
import android.preference.Preference.OnPreferenceClickListener;
import android.provider.Settings;
import android.view.autofill.AutofillManager;

import androidx.annotation.RequiresApi;

public class SettingsActivity extends TimeoutPreferenceActivity
                              implements OnSharedPreferenceChangeListener {
    private static final int REQUEST_AUTOFILL_SERVICE = 1;

    private CheckBoxPreference biometricPreference;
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
            getPreferenceScreen().removePreference(autofillPreference);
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

        // Biometric unlock may have been turned off, e.g. after the
        // master password was changed.
        boolean enabled = BiometricUnlock.isEnabled(this);
        boolean available = BiometricUnlock.isAvailable(this);

        biometricPreference.setChecked(enabled);
        biometricPreference.setEnabled(enabled || available);
        biometricPreference.setSummary(enabled || available ?
                                       R.string.biometric_setting_summary :
                                       R.string.biometric_not_available);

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
