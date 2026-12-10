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
import com.kodholken.passdroid.db.PasswordData;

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
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Activity that displays a password entry and let the user choose to edit,
 * delete or pin the entry. A pinned entry is first in the lists.
 *
 * The password and the 2FA secret are only decrypted when they are shown or
 * copied, and the 2FA secret once more for the live code, of which only the
 * code generator is kept. The entry is passed by its id, so that no
 * decrypted values are passed through the system in the intent.
 */
public class ShowActivity extends SherlockTimeoutActivity {	
    public static final String EXTRA_ID = "id";

    private static final int REQUEST_EDIT = 1;

    // Id of the menu item that pins and unpins the entry
    private static final int MENU_PIN = 1;

    private PasswordEntry entry;  // With the fields of the list decrypted
    // A stored field can't be decrypted. The entry can't be edited, since
    // saving would replace the damaged values with empty ones.
    private boolean damaged;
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
                          R.id.url, R.id.date);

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
     * URL opens in the browser, and the date is not copied.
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
                deletePassword();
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
     * Delete the entry and close the screen, or show why it failed.
     *
     * @return true if the entry was deleted.
     */
    private boolean deletePassword() {
        int rows;
        SQLiteDatabase db = null;
        try {
            db = new PasswordData(this).getWritableDatabase();
            rows = db.delete("data", "id=" + entry.getId(), null);
        } catch (SQLException ex) {
            ex.printStackTrace();
            showNotDeleted(Utils.describeWriteError(this, ex));
            return false;
        } finally {
            if (db != null) {
                db.close();
            }
        }

        if (rows != 1) {
            showNotDeleted(getString(R.string.error_entry_not_found));
            return false;
        }

        Session.getInstance().setNeedReload(true);
        finish();
        return true;
    }

    private void showNotDeleted(String reason) {
        Utils.alertDialog(this, getString(R.string.failure),
                          getString(R.string.entry_not_deleted, reason));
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
