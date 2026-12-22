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
import com.kodholken.passdroid.db.DbMigration;
import com.kodholken.passdroid.db.SystemData;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.view.View.OnClickListener;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;

public class ChangePasswordActivity extends TimeoutActivity {
    // Kept across a rotation by RetainedText instead of the saved state
    private static final int [] SECRET_FIELDS = {
        R.id.old_master_password, R.id.master_password_1, R.id.master_password_2
    };

    private boolean changing = false;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        this.setContentView(R.layout.change_password);
        FontSetting.applyToPasswordFields(this, R.id.old_master_password,
                                          R.id.master_password_1,
                                          R.id.master_password_2);

        new PasswordLengthHint((EditText) findViewById(R.id.master_password_1),
                               (TextView) findViewById(R.id.master_password_hint));

        // Hidden again after a rotation; the fields keep their text
        new PasswordToggle((EditText) findViewById(R.id.old_master_password),
                           (ImageButton) findViewById(R.id.old_master_password_toggle),
                           false);
        new PasswordToggle((EditText) findViewById(R.id.master_password_1),
                           (ImageButton) findViewById(R.id.master_password_1_toggle),
                           false);
        new PasswordToggle((EditText) findViewById(R.id.master_password_2),
                           (ImageButton) findViewById(R.id.master_password_2_toggle),
                           false);
        RetainedText.restore(this, getLastNonConfigurationInstance(),
                             SECRET_FIELDS);

        Button okButton = (Button) this.findViewById(R.id.ok_button);
        okButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                Utils.debug("OK clicked");
                handleOK();
            }
        });

        Button cancelButton = (Button) this.findViewById(R.id.cancel_button);
        cancelButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                Utils.debug("Cancel clicked");
                finish();
            }
        });
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return RetainedText.collect(this, SECRET_FIELDS);
    }

    private void handleOK() {
        if (changing) {
            return;
        }

        final EditText oldPasswordView = (EditText) this.findViewById(
                R.id.old_master_password);
        EditText newPassword1View = (EditText) this.findViewById(
                R.id.master_password_1);
        EditText newPassword2View = (EditText) this.findViewById(
                R.id.master_password_2);

        final String oldPassword = oldPasswordView.getText().toString();
        final String newPassword1 = newPassword1View.getText().toString();
        String newPassword2 = newPassword2View.getText().toString();

        // Check this first since verifying the old password is slow
        if (!newPassword1.equals(newPassword2)) {
            Utils.alertDialog(this, "Passwords mismatch",
            "The new passwords you entered does not match.");
            newPassword1View.requestFocus();
            newPassword1View.selectAll();
            return;
        }

        if (MasterKey.isTooShort(newPassword1)) {
            Utils.alertDialog(this, getString(R.string.master_password_too_short_title),
                              getString(R.string.master_password_too_short,
                                        MasterKey.MIN_PASSWORD_LENGTH));
            newPassword1View.requestFocus();
            newPassword1View.selectAll();
            return;
        }

        final String record = new SystemData(this).getKey();
        final MasterKey [] keys = new MasterKey[2];
        final int login = Session.getInstance().getLoginId();

        changing = true;
        Utils.runWithProgress(this, "Changing password…", new Runnable() {
            @Override
            public void run() {
                keys[0] = MasterKey.unlock(oldPassword, record);
                if (keys[0] != null) {
                    keys[1] = MasterKey.create(newPassword1);
                }
            }
        }, new Runnable() {
            @Override
            public void run() {
                changing = false;
                if (!Session.getInstance().isSameLogin(login)) {
                    // Logged out meanwhile, and another vault may be the
                    // current one, e.g. by its shortcut on the home screen:
                    // the change must not reach that vault
                    for (MasterKey key : keys) {
                        if (key != null) {
                            Arrays.fill(key.getKey(), (byte) 0);
                        }
                    }
                    finish();
                    return;
                }

                if (keys[0] == null) {
                    Utils.alertDialog(ChangePasswordActivity.this,
                                      "Invalid password",
                                      "The master password entered is incorrect.");
                    oldPasswordView.requestFocus();
                    oldPasswordView.selectAll();
                } else {
                    changeKey(keys[0], keys[1]);
                }
            }
        });
    }

    private void changeKey(MasterKey oldKey, MasterKey newKey) {
        boolean biometricUnlock = BiometricUnlock.isEnabled(this);
        boolean changed = newKey != null &&
                          DbMigration.changeKey(this, oldKey.getKey(), newKey);

        // The old key was derived again to check the old password
        Arrays.fill(oldKey.getKey(), (byte) 0);

        if (changed) {
            // The old key still decrypts the exports made before the change
            byte [] sessionKey = Session.getInstance().getKey();
            if (sessionKey != null) {
                Arrays.fill(sessionKey, (byte) 0);
            }
            Session.getInstance().setKey(newKey.getKey());
            Session.getInstance().setNeedReload(true);

            String message = "The password was changed successfully.";
            if (biometricUnlock) {
                // The stored key is removed by changeKey(), this removes the
                // Keystore key as well.
                BiometricUnlock.disable(this);
                message += " " + getString(R.string.biometric_turned_off);
            }

            AlertDialog alertDialog;

            alertDialog = new AlertDialog.Builder(this).create();
            alertDialog.setTitle("Password changed");
            alertDialog.setMessage(message);
            alertDialog.setButton("OK", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int which) {
                    finish();
                    return;
                } }); 
            alertDialog.show();
        } else {
            if (newKey != null) {
                Arrays.fill(newKey.getKey(), (byte) 0);
            }
            Utils.alertDialog(this, "Password change failed",
            "There was a failure when changing the password.");
        }
    }
}
