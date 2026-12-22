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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.kodholken.passdroid.R;
import com.kodholken.passdroid.db.PasswordData;
import com.kodholken.passdroid.db.SystemData;
import com.kodholken.passdroid.db.Vaults;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.SQLException;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.util.TypedValue;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.WindowManager.LayoutParams;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Activity that displays a password entry and let the user choose to edit,
 * delete or pin the entry, or to copy or move it to another vault. A pinned
 * entry is first in the lists.
 *
 * The password and the 2FA secret are only decrypted when they are shown or
 * copied, and the 2FA secret once more for the live code, of which only the
 * code generator is kept. The entry is passed by its id, so that no
 * decrypted values are passed through the system in the intent.
 *
 * A copy or a move unlocks the other vault for that one write, with its
 * fingerprint unlock if it has it turned on, else with its master password,
 * and wipes its key right after. The user stays logged into this vault.
 */
public class ShowActivity extends SherlockTimeoutActivity {	
    public static final String EXTRA_ID = "id";

    private static final int REQUEST_EDIT = 1;

    // Ids of the menu items that pin and unpin the entry, and that copy and
    // move it to another vault
    private static final int MENU_PIN = 1;
    private static final int MENU_COPY = 2;
    private static final int MENU_MOVE = 3;

    private PasswordEntry entry;  // With the fields of the list decrypted
    // A stored field can't be decrypted. The entry can't be edited, since
    // saving would replace the damaged values with empty ones, nor copied or
    // moved to another vault.
    private boolean damaged;
    // The master password of another vault is being checked, for a copy or
    // a move
    private boolean transferring;
    private Totp totp;            // null if there is no valid 2FA secret
    private boolean hasTotp;      // The entry has a 2FA secret, maybe invalid
    private PasswordToggle passwordToggle;
    private PasswordToggle totpToggle;
    private AlertDialog qrDialog;  // Showing the 2FA secret, or null

    // Decrypt the password and the 2FA secret when they are shown or copied
    private final PasswordToggle.Source password = new PasswordToggle.Source() {
        @Override
        public String get() {
            return entry.decryptPassword(Session.getInstance().getKey());
        }
    };
    private final PasswordToggle.Source totpSecret = new PasswordToggle.Source() {
        @Override
        public String get() {
            return entry.decryptTotp(Session.getInstance().getKey());
        }
    };

    // Updates the 2FA code while the activity is in the foreground
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable codeUpdater = new Runnable() {
        @Override
        public void run() {
            showTotpCode();
            // Right after the next full second
            handler.postDelayed(this, 1000 - System.currentTimeMillis() % 1000);
        }
    };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        entry = PasswordModel.getInstance(this).getById(
                getIntent().getLongExtra(EXTRA_ID, -1));
        if (entry == null) {
            // E.g. restored after the process was killed, without a login
            finish();
            return;
        }
        // Before the menu is created
        damaged = !entry.canDecrypt(Session.getInstance().getKey());

        this.setContentView(R.layout.show);
        FontSetting.apply(this, R.id.system, R.id.email, R.id.username,
                          R.id.password, R.id.totp, R.id.totp_code, R.id.note,
                          R.id.url, R.id.date, R.id.tags);

        // The password is hidden until the user chooses to show it
        passwordToggle = new PasswordToggle(
                (TextView) findViewById(R.id.password),
                (ImageButton) findViewById(R.id.password_toggle), password);
        totpToggle = new PasswordToggle(
                (TextView) findViewById(R.id.totp),
                (ImageButton) findViewById(R.id.totp_toggle), totpSecret);

        findViewById(R.id.totp_qr).setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                showTotpQrCode();
            }
        });

        showEntry();
        setupClipboardActions();

        findViewById(R.id.damaged_notice).setVisibility(damaged ? View.VISIBLE :
                                                                  View.GONE);
    }

    @Override
    protected void onResume() {
        super.onResume();

        // The activity finishes if the user has been logged out
        if (!isFinishing() && hasTotp) {
            handler.post(codeUpdater);
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(codeUpdater);

        // Not left on the screen, e.g. when it is turned off
        if (qrDialog != null) {
            qrDialog.dismiss();
            qrDialog = null;
        }

        super.onPause();
    }

    private void showEntry() {
        byte [] key = Session.getInstance().getKey();

        showField(R.id.system_title, R.id.system, entry.getDecSystem());
        showField(R.id.email_title, R.id.email, entry.getDecEmail());
        showField(R.id.username_title, R.id.username, entry.getDecUsername());
        passwordToggle.setVisible(false);

        // Only the code generator is kept for the code, not the secret
        String secret = entry.decryptTotp(key);
        hasTotp = secret != null && secret.length() > 0;
        totp = hasTotp ? Totp.parse(secret) : null;
        totpToggle.setVisible(false);
        findViewById(R.id.totp_rows).setVisibility(hasTotp ? View.VISIBLE :
                                                             View.GONE);
        findViewById(R.id.totp_qr).setVisibility(totp != null ? View.VISIBLE :
                                                                View.GONE);
        showTotpCode();

        showField(R.id.note_title, R.id.note, entry.decryptNote(key));
        showField(R.id.url_title, R.id.url, entry.decryptUrl(key));
        showField(R.id.date_title, R.id.date,
                  DateField.format(this, entry.decryptDate(key)));
        showField(R.id.tags_title, R.id.tags, entry.getDecTags());
    }

    /**
     * Show the current 2FA code and how long it is valid.
     */
    private void showTotpCode() {
        TextView codeView = (TextView) findViewById(R.id.totp_code);
        TextView secondsView = (TextView) findViewById(R.id.totp_seconds_left);

        if (totp == null) {
            codeView.setText(R.string.totp_invalid);
            secondsView.setVisibility(View.GONE);
            return;
        }

        long now = System.currentTimeMillis();
        codeView.setText(Totp.format(totp.getCode(now)));
        secondsView.setText(getString(R.string.totp_seconds_left,
                                      totp.getSecondsLeft(now)));
        secondsView.setVisibility(View.VISIBLE);
    }

    /**
     * Show a field with its title, or hide them if the field is empty.
     */
    private void showField(int titleId, int valueId, String value) {
        int visibility = value != null && value.length() > 0 ? View.VISIBLE :
                                                               View.GONE;
        TextView valueView = (TextView) findViewById(valueId);
        valueView.setText(value);
        valueView.setVisibility(visibility);
        findViewById(titleId).setVisibility(visibility);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        // Show the saved changes, the model loads them again
        if (requestCode == REQUEST_EDIT && resultCode == RESULT_OK) {
            entry = PasswordModel.getInstance(this).getById(entry.getId());
            if (entry == null) {
                finish();
                return;
            }
            showEntry();
        }
    }
    
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (!damaged) {
            menu.add("Edit")
                .setIcon(R.drawable.ic_menu_edit)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
        }

        menu.add("Delete")
            .setIcon(R.drawable.ic_menu_delete) 
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM | MenuItem.SHOW_AS_ACTION_WITH_TEXT);

        // In the overflow menu. A damaged entry can be pinned too: only the
        // pin is written.
        menu.add(Menu.NONE, MENU_PIN, Menu.NONE,
                 entry != null && entry.isPinned() ? R.string.unpin_entry :
                                                     R.string.pin_entry);

        // Below it, with another vault to copy or move the entry to. Not for
        // a damaged entry, whose damaged values can't be encrypted again.
        if (entry != null && !damaged && Vaults.list(this).size() > 1) {
            menu.add(Menu.NONE, MENU_COPY, Menu.NONE, R.string.copy_to_vault);
            menu.add(Menu.NONE, MENU_MOVE, Menu.NONE, R.string.move_to_vault);
        }

        return super.onCreateOptionsMenu(menu);
    }
    
    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            // User press home back button
            finish();
            overridePendingTransition(0, 0);
            return true;
        }

        if (item.getItemId() == MENU_PIN) {
            togglePinned();
            return true;
        }

        if (item.getItemId() == MENU_COPY || item.getItemId() == MENU_MOVE) {
            chooseVault(item.getItemId() == MENU_MOVE);
            return true;
        }

        String option = item.getTitle().toString();
        
        if (option.equals("Edit")) {
            editPassword();
            return true;
        } else if (option.equals("Delete")) {
            confirmDelete();
            return true;
        }
        
        return false;
    }

    /**
     * Set up copying the values to the clipboard with a tap, or with a long
     * press if "Tap to copy" is off, so a value is not copied by accident.
     * The setting is read when the entry is opened. The system, email,
     * username, note and 2FA code are copied right away. The password and
     * the 2FA secret are copied after a confirmation, which also works while
     * they are hidden. The note is copied like a secret, marked as sensitive
     * and cleared later, since notes often hold recovery codes or PINs. The
     * URL opens in the browser, and the date and the tags are not copied.
     */
    private void setupClipboardActions() {
        boolean tap = PreferenceManager.getDefaultSharedPreferences(this).
            getBoolean("tap_to_copy", true);

        for (int id : new int [] { R.id.system, R.id.email, R.id.username }) {
            final TextView view = (TextView) findViewById(id);
            setCopyAction(view, tap, new Runnable() {
                @Override
                public void run() {
                    Utils.copyToClipboard(ShowActivity.this, view.getText().toString());
                }
            });
        }

        final TextView note = (TextView) findViewById(R.id.note);
        setCopyAction(note, tap, new Runnable() {
            @Override
            public void run() {
                Utils.copyPasswordToClipboard(ShowActivity.this, note.getText().toString());

                // Android 13 and later confirm copying to the clipboard themselves
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(ShowActivity.this, R.string.copied, Toast.LENGTH_SHORT).show();
                }
            }
        });

        setCopyAction(findViewById(R.id.password), tap, new Runnable() {
            @Override
            public void run() {
                confirmCopy("Copy the password to clipboard?", password);
            }
        });

        setCopyAction(findViewById(R.id.totp), tap, new Runnable() {
            @Override
            public void run() {
                confirmCopy(getString(R.string.copy_totp_secret), totpSecret);
            }
        });

        setCopyAction(findViewById(R.id.totp_code_row), tap, new Runnable() {
            @Override
            public void run() {
                copyTotpCode();
            }
        });
    }

    /**
     * Run the action on a tap on the view, or on a long press if tap is
     * false.
     */
    private static void setCopyAction(View view, boolean tap, final Runnable action) {
        if (tap) {
            view.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    action.run();
                }
            });
        } else {
            view.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    action.run();
                    return true;
                }
            });
        }
    }

    /**
     * Ask before copying a value, which is decrypted only then.
     */
    private void confirmCopy(String message, final PasswordToggle.Source value) {
        final AlertDialog alertDialog = new AlertDialog.Builder(this).create();
        alertDialog.setTitle("Copy to clipboard");
        alertDialog.setMessage(message);

        alertDialog.setButton(AlertDialog.BUTTON1, "Yes",
                new DialogInterface.OnClickListener() { 
            public void onClick(DialogInterface dialog, int which) {
                Utils.copyPasswordToClipboard(ShowActivity.this, value.get());
            }
        });

        alertDialog.setButton(AlertDialog.BUTTON2, "No",
                new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {}
        });

        alertDialog.show();
    }

    /**
     * Show the 2FA secret as a QR code, e.g. to move it to an authenticator
     * app. It has the system as the issuer and the username or the email as
     * the account, unless the secret is an otpauth URI with its own.
     */
    private void showTotpQrCode() {
        String account = entry.getDecUsername();
        if (account == null || account.length() == 0) {
            account = entry.getDecEmail();
        }

        String uri = Totp.toUri(totpSecret.get(), entry.getDecSystem(), account);
        int size = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                240, getResources().getDisplayMetrics()));
        int [] pixels = uri != null ? QrEncoder.encodeArgb(uri, size) : null;
        if (pixels == null) {
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.totp_invalid));
            return;
        }

        ImageView image = new ImageView(this);
        image.setImageBitmap(Bitmap.createBitmap(pixels, size, size,
                                                 Bitmap.Config.ARGB_8888));
        image.setContentDescription(getString(R.string.totp_qr_title));
        image.setPadding(0, size / 12, 0, 0);

        qrDialog = new AlertDialog.Builder(this)
            .setTitle(R.string.totp_qr_title)
            .setMessage(R.string.totp_qr_text)
            .setView(image)
            .setPositiveButton(R.string.ok, null)
            .create();
        // A dialog has its own window, without the FLAG_SECURE of the
        // activity that keeps it out of screenshots
        qrDialog.getWindow().setFlags(LayoutParams.FLAG_SECURE,
                                      LayoutParams.FLAG_SECURE);
        qrDialog.show();
    }

    private void copyTotpCode() {
        if (totp != null) {
            Utils.copyTotpCode(this, totp);
        }
    }

    /**
     * @return intent that shows an entry.
     */
    public static Intent createIntent(Context context, PasswordEntry entry) {
        Intent i = new Intent(context, ShowActivity.class);
        i.putExtra(EXTRA_ID, entry.getId());
        return i;
    }

    private void editPassword() {
        Intent i = new Intent(this, EditActivity.class);
        i.putExtra(EditActivity.EXTRA_ID, entry.getId());

        // Back returns here, saving returns here with the changes
        startActivityForResult(i, REQUEST_EDIT);
    }

    private void confirmDelete() {
        AlertDialog alertDialog = new AlertDialog.Builder(this).create();
        alertDialog.setTitle("Confirm delete");
        alertDialog.setMessage("Are you sure you want to delete " +
                               Utils.systemName(this, entry) + "?");

        alertDialog.setButton(AlertDialog.BUTTON1, "Yes",
                new DialogInterface.OnClickListener() { 
            public void onClick(DialogInterface dialog, int which) {
                // Close the screen, or show why it failed
                String reason = deleteEntry();
                if (reason == null) {
                    finish();
                } else {
                    Utils.alertDialog(ShowActivity.this, getString(R.string.failure),
                                      getString(R.string.entry_not_deleted, reason));
                }
            }
        });

        alertDialog.setButton(AlertDialog.BUTTON2, "No", 
                new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
            }
        });

        alertDialog.show();
    }

    /**
     * Delete the entry. Once exactly one row was deleted, the lists load the
     * entries again.
     *
     * @return null if the entry was deleted, else why it wasn't.
     */
    private String deleteEntry() {
        int rows;
        SQLiteDatabase db = null;
        try {
            db = new PasswordData(this).getWritableDatabase();
            rows = db.delete("data", "id=" + entry.getId(), null);
        } catch (SQLException ex) {
            ex.printStackTrace();
            return Utils.describeWriteError(this, ex);
        } finally {
            if (db != null) {
                db.close();
            }
        }

        if (rows != 1) {
            return getString(R.string.error_entry_not_found);
        }

        Session.getInstance().setNeedReload(true);
        return null;
    }

    /**
     * Let the user choose the vault to copy or move the entry to, from the
     * other vaults.
     *
     * @param move true to move the entry, false to copy it.
     */
    private void chooseVault(final boolean move) {
        if (transferring) {
            return;
        }

        String current = Vaults.getCurrentId(this);
        final List<Vaults.Vault> others = new ArrayList<Vaults.Vault>();
        for (Vaults.Vault vault : Vaults.list(this)) {
            if (!vault.id.equals(current)) {
                others.add(vault);
            }
        }
        if (others.isEmpty()) {
            // Not offered then; the menu catches up
            invalidateOptionsMenu();
            return;
        }

        CharSequence [] names = new CharSequence[others.size()];
        for (int i = 0; i < others.size(); i++) {
            names[i] = others.get(i).getName(this);
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(move ? R.string.move_to_vault_title : R.string.copy_to_vault_title)
            .setItems(names, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    Vaults.Vault vault = others.get(which);
                    unlockVault(vault.id, vault.getName(ShowActivity.this), move);
                }
            })
            .setNegativeButton(R.string.cancel, null)
            .create();
        // A dialog has its own window, without the FLAG_SECURE of the
        // activity, as the list of vaults on the login screen
        dialog.getWindow().setFlags(LayoutParams.FLAG_SECURE, LayoutParams.FLAG_SECURE);
        dialog.show();
    }

    /**
     * Unlock the vault to copy or move the entry to, with its fingerprint
     * unlock if it has it turned on, else with its master password. Its key
     * is used for this one write, and then wiped. "Use password" and a
     * cancelled prompt ask for the password, and so does a failure, with
     * its message.
     */
    private void unlockVault(final String vaultId, final String name, final boolean move) {
        final String record = new SystemData(this, Vaults.fileName(vaultId)).getKey();
        if (record == null || MasterKey.isLegacy(record) ||
            !BiometricUnlock.isEnabled(this, vaultId) || !BiometricUnlock.isAvailable(this)) {
            askVaultPassword(vaultId, name, move, null);
            return;
        }

        BiometricUnlock.unlock(this, vaultId,
                               getString(R.string.biometric_unlock_vault_title, name),
                               new BiometricUnlock.Listener() {
            @Override
            public void onSuccess(byte [] key) {
                if (isFinishing() || isDestroyed()) {
                    Arrays.fill(key, (byte) 0);
                    return;
                }

                // The stored key should always match the vault's master key,
                // since it is removed when the key is changed. Checked anyway,
                // as at the login, rather than writing an entry that vault
                // can't decrypt.
                if (!MasterKey.verifyKey(key, record)) {
                    Arrays.fill(key, (byte) 0);
                    BiometricUnlock.disable(ShowActivity.this, vaultId);
                    askVaultPassword(vaultId, name, move,
                                     getString(R.string.biometric_unlock_failed) + " " +
                                     getString(R.string.biometric_turned_off));
                    return;
                }

                transfer(vaultId, name, move, key);
            }

            @Override
            public void onFailure(String message) {
                if (!isFinishing() && !isDestroyed()) {
                    askVaultPassword(vaultId, name, move, message);
                }
            }
        });
    }

    /**
     * Ask for the master password of the vault to copy or move the entry to.
     *
     * @param notice shown in front of the prompt, e.g. that the password
     *               entered before was wrong, or null.
     */
    private void askVaultPassword(final String vaultId, final String name,
                                  final boolean move, String notice) {
        View view = View.inflate(this, R.layout.password_dialog, null);
        final EditText field = (EditText) view.findViewById(R.id.dialog_password);
        FontSetting.applyToPasswordField(field);

        String prompt = getString(move ? R.string.move_to_vault_password :
                                         R.string.copy_to_vault_password, name);
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(move ? R.string.move_to_vault_title : R.string.copy_to_vault_title)
            .setMessage(notice != null ? notice + " " + prompt : prompt)
            .setView(view)
            .setPositiveButton(move ? R.string.move_entry : R.string.copy_entry,
                               new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    checkVaultPassword(vaultId, name, move, field.getText().toString());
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
     * Derive the other vault's key from its master password in the
     * background, since it is slow, and check it against that vault's
     * record. The right one copies or moves the entry, a wrong one asks
     * again. A legacy record unlocks with the legacy key, which encrypts that
     * vault's entries until its next login upgrades them all, this one too.
     */
    private void checkVaultPassword(final String vaultId, final String name,
                                    final boolean move, final String password) {
        if (transferring) {
            return;
        }

        final String record = new SystemData(this, Vaults.fileName(vaultId)).getKey();
        final MasterKey [] key = new MasterKey[1];

        transferring = true;
        Utils.runWithProgress(this, getString(R.string.checking), new Runnable() {
            @Override
            public void run() {
                key[0] = MasterKey.unlock(password, record);
            }
        }, new Runnable() {
            @Override
            public void run() {
                transferring = false;
                if (key[0] == null) {
                    askVaultPassword(vaultId, name, move,
                                     getString(R.string.vault_password_wrong));
                    return;
                }

                transfer(vaultId, name, move, key[0].getKey());
            }
        });
    }

    /**
     * Copy the entry to another vault, encrypted with that vault's key, and
     * for a move delete it here once the copy is written. The two databases
     * are separate files, so there is no transaction across them: in this
     * order a failure can leave the entry in both vaults, but never in
     * neither. Nothing changes here for a copy, the session stays in this
     * vault, and the other key is wiped, whatever the outcome.
     *
     * @param otherKey the key of the other vault, which is wiped.
     */
    private void transfer(String vaultId, String name, boolean move, byte [] otherKey) {
        try {
            byte [] key = Session.getInstance().getKey();
            if (!Session.getInstance().isLoggedIn() || key == null) {
                // Logged out while the key was derived
                finish();
                return;
            }

            PasswordEntry copy = entry.encryptedCopy(key, otherKey);
            if (copy == null) {
                showNotTransferred(move, getString(R.string.error_not_encrypted));
                return;
            }
            if (!Vaults.addEntry(this, vaultId, copy)) {
                showNotTransferred(move, getString(R.string.error_vault_not_ready));
                return;
            }
        } catch (SQLException ex) {
            ex.printStackTrace();
            showNotTransferred(move, Utils.describeWriteError(this, ex));
            return;
        } finally {
            Arrays.fill(otherKey, (byte) 0);
        }

        if (!move) {
            Toast.makeText(this, getString(R.string.entry_copied, name),
                           Toast.LENGTH_SHORT).show();
            return;
        }

        String reason = deleteEntry();
        if (reason != null) {
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.entry_moved_not_deleted, name, reason));
            return;
        }

        // Back to the list or the 2FA codes screen, which no longer have it
        Toast.makeText(this, getString(R.string.entry_moved, name),
                       Toast.LENGTH_SHORT).show();
        finish();
    }

    private void showNotTransferred(boolean move, String reason) {
        Utils.alertDialog(this, getString(R.string.failure),
                          getString(move ? R.string.entry_not_moved :
                                           R.string.entry_not_copied, reason));
    }

    /**
     * Pin the entry to the top of the lists, or unpin it, by writing its pin
     * and nothing else, or show why it failed. The entry list shows the
     * change at once, through the model's listener, the 2FA codes screen when
     * it is in front again.
     */
    private void togglePinned() {
        byte [] key = Session.getInstance().getKey();
        if (!Session.getInstance().isLoggedIn() || key == null) {
            showNotPinned(getString(R.string.error_logged_out));
            return;
        }

        boolean pinned = !entry.isPinned();
        String encrypted = PasswordEntry.encryptPinned(key, pinned);
        if (encrypted == null) {
            showNotPinned(getString(R.string.error_not_encrypted));
            return;
        }

        boolean written;
        try {
            written = new PasswordData(this).setPinned(entry.getId(), encrypted);
        } catch (SQLException ex) {
            ex.printStackTrace();
            showNotPinned(Utils.describeWriteError(this, ex));
            return;
        }

        if (!written) {
            showNotPinned(getString(R.string.error_entry_not_found));
            return;
        }

        // Loads the entries again, which updates the list in the background
        Session.getInstance().setNeedReload(true);
        entry = PasswordModel.getInstance(this).getById(entry.getId());
        if (entry == null) {
            finish();
            return;
        }

        // Writing the pin repairs a damaged one, which may have been the
        // only damaged field. The menu follows the pin and the damage.
        damaged = !entry.canDecrypt(key);
        findViewById(R.id.damaged_notice).setVisibility(damaged ? View.VISIBLE :
                                                                  View.GONE);
        invalidateOptionsMenu();
        Toast.makeText(this, pinned ? R.string.entry_pinned : R.string.entry_unpinned,
                       Toast.LENGTH_SHORT).show();
    }

    private void showNotPinned(String reason) {
        Utils.alertDialog(this, getString(R.string.failure),
                          getString(R.string.pin_not_saved, reason));
    }
    
    // Only called before Android 13. Later versions use the default back
    // handling, including its animation.
    @SuppressLint("GestureBackNavigation")
    @Override
    public void onBackPressed() {
        super.onBackPressed();
        overridePendingTransition(0, 0);
    }
}
