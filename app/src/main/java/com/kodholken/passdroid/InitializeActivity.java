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
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.kodholken.passdroid.R;
import com.kodholken.passdroid.db.SystemData;
import com.kodholken.passdroid.db.Vaults;


import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.SQLException;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.WindowManager.LayoutParams;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

/**
 * The welcome screen: sets up the master password, or restores a backup
 * before there is one. It sets up the default vault, the first one.
 *
 * It can add a vault instead, with a name, and restore a backup into it as
 * on the welcome screen. The vault is only created once the master key is, so
 * back leaves nothing behind. There are two ways to add one, which differ in
 * the session and in what follows:
 * - With EXTRA_ADD_VAULT, from the list of vaults of the login screen, while
 *   logged out: the new vault becomes current and the user is logged into
 *   it. The list reports a restore, as after one on the welcome screen.
 * - With EXTRA_ADD_VAULT_IN_SESSION, from the settings, while logged in: the
 *   user stays logged into the vault they are in. The new vault doesn't
 *   become current, and the session, its key and the loaded entries stay as
 *   they are; the new vault's key is only needed for its key record and to
 *   encrypt the entries of a backup, and is wiped right away. The screen
 *   reports a restore itself before it closes, see showReport(). Here it is
 *   one of the session, as those that extend a timeout base class: a logout
 *   finishes it, and it creates nothing then, also when the logout delay has
 *   passed while the key was derived and the timeout broadcast hasn't come
 *   yet.
 *
 * The backup may also be the export of another password manager or of an
 * authenticator app, whose entries then fill the new vault; the notice says
 * how many of its items can't be imported.
 *
 * A restore reads the file and, for an encrypted one, asks for the password
 * it was exported with. If the app's settings in the file would change the
 * current ones, it asks whether to apply them. The backup's password can be
 * kept as the master password; otherwise, and for a file in the clear or of
 * another app, the backup waits for a master password in the screen's fields:
 * the password of another app, or one made for a file, is no good master
 * password. Either way the key record is created as in a setup. On the
 * welcome screen the entries of the file and the vault's settings in it are
 * stored after the login. A vault that is added is created with them, and
 * needs its name only then, so the file can be picked before the name is
 * typed. Keeping the backup's password creates the vault at once, so that
 * question has a field for the name if there is none yet or it is taken. Last,
 * the app's settings in the file are applied if the user chose to. A waiting
 * backup is dropped when the screen leaves the foreground, so nobody can
 * finish it with a password of their own later.
 */
public class InitializeActivity extends Activity {
    // Add a vault from the login screen, while logged out, and log into it
    public static final String EXTRA_ADD_VAULT = "add_vault";
    // Add a vault from the settings, while logged in, and stay logged into
    // the vault the user is in
    public static final String EXTRA_ADD_VAULT_IN_SESSION = "add_vault_in_session";

    // Kept across a rotation by RetainedText instead of the saved state
    private static final int [] SECRET_FIELDS = {
        R.id.master_password_1, R.id.master_password_2
    };

    private static final int SELECT_BACKUP_REQUEST = 1;

    private static final String STATE_LOGIN = "session_login";
    private static final String STATE_REPORT_TITLE = "report_title";
    private static final String STATE_REPORT_MESSAGE = "report_message";
    private static final String STATE_REPORT_FILE = "report_file";

    private String theme;  // The theme setting the activity was created with

    Button okButton;
    private Button restoreButton;
    private TextView restoreNotice;
    // Adds a vault, in either way
    private boolean addVault;
    // Adds a vault from the settings, as a screen of the session
    private boolean inSession;
    // The timeout receiver of a screen of the session, see TimeoutActivity;
    // null otherwise
    private BroadcastReceiver timeoutReceiver;
    // The login a screen of the session was started in, see TimeoutActivity
    private int sessionLoginId;
    private boolean initializing = false;
    private boolean decrypting = false;
    // Between onStart() and onStop()
    private boolean started = false;
    // A backup that waits for a master password, null if there is none
    private PendingRestore pending;
    // Asks whether to keep the backup's password, and for the name of a vault
    // to add if it needs one, while it is open
    private AlertDialog keepDialog;
    // Asks whether to apply the backup's app settings, while it is open
    private AlertDialog settingsDialog;
    // What a screen of the session reports once it has added a vault with a
    // backup, see showReport(): the title, null if there is nothing to
    // report, the styled text, and the backup's file if it is in the clear,
    // which the report asks to delete. They hold no secret, so the saved state
    // keeps them, and a rotation shows the report again.
    private String reportTitle;
    private CharSequence reportMessage;
    private Uri reportFile;
    // Shows the report, null before
    private AlertDialog reportDialog;

    /**
     * The decrypted content of a backup to restore.
     */
    private static class PendingRestore {
        final Uri uri;
        final String name;
        final PasswordEntry [] entries;
        // Items that can't be imported, see FileImporter.getSkipped(), and
        // whether they are accounts of an authenticator app
        final int skipped;
        final boolean authenticatorExport;
        // The app's settings, null if the file has none or the user chose
        // to keep the current ones
        final Map<String, String> settings;
        // The vault's settings, null if the file has none
        final Map<String, String> vaultSettings;
        final boolean cleartext;
        // The access the file picker granted, see Utils.keepDocumentAccess()
        final int grantFlags;

        /**
         * @param applySettings whether to apply the app's settings of the
         *                      file; the entries and the vault's settings
         *                      are restored either way.
         */
        PendingRestore(Uri uri, int grantFlags, String name,
                       FileImporter importer, boolean cleartext,
                       boolean applySettings) {
            this.uri = uri;
            this.grantFlags = grantFlags;
            this.name = name;
            this.entries = importer.getPasswordEntries();
            this.skipped = importer.getSkipped();
            this.authenticatorExport = importer.isAuthenticatorExport();
            this.settings = applySettings ? importer.getSettings() : null;
            this.vaultSettings = importer.getVaultSettings();
            this.cleartext = cleartext;
        }
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(newBase);
        theme = ThemeSetting.apply(this);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Kept out of screenshots, screen recordings and the recent apps,
        // like the login screen: the new master password is typed here and
        // can be shown with the eye buttons, and a backup being restored is
        // decrypted here. This screen doesn't extend a timeout base class,
        // which sets it.
        getWindow().setFlags(LayoutParams.FLAG_SECURE, LayoutParams.FLAG_SECURE);

        inSession = getIntent().getBooleanExtra(EXTRA_ADD_VAULT_IN_SESSION, false);
        addVault = inSession || getIntent().getBooleanExtra(EXTRA_ADD_VAULT, false);
        if (inSession) {
            // Added from the settings: the screen belongs to the login it was
            // first created in, as those that extend a timeout base class
            sessionLoginId = savedInstanceState != null ?
                             savedInstanceState.getInt(STATE_LOGIN) :
                             Session.getInstance().getLoginId();
            if (savedInstanceState != null) {
                // Shown in onResume()
                reportTitle = savedInstanceState.getString(STATE_REPORT_TITLE);
                reportMessage = savedInstanceState.getCharSequence(STATE_REPORT_MESSAGE);
                reportFile = savedInstanceState.getParcelable(STATE_REPORT_FILE);
            }

            // A logout by the timeout or when the screen turns off finishes
            // this screen, as it does those
            timeoutReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (!Session.getInstance().isTimeoutDue()) {
                        Utils.debug("Timeout broadcast ignored: no timeout is due");
                        return;
                    }

                    Utils.debug("Timeout broadcast: logout");
                    Session.getInstance().setLoggedIn(false);
                    finish();
                }
            };
            Session.registerTimeoutReceiver(this, timeoutReceiver);
        }

        setContentView(R.layout.initialize);
        FontSetting.applyToPasswordFields(this, R.id.master_password_1,
                                          R.id.master_password_2);

        if (addVault) {
            ((TextView) findViewById(R.id.initialize_heading)).setText(R.string.vault_add_title);
            ((TextView) findViewById(R.id.initialize_text)).setText(R.string.vault_add_text);
            findViewById(R.id.vault_name_label).setVisibility(View.VISIBLE);
            EditText name = (EditText) findViewById(R.id.vault_name);
            name.setFilters(new InputFilter [] {
                new InputFilter.LengthFilter(Vaults.MAX_NAME_LENGTH)
            });
            name.setVisibility(View.VISIBLE);
        }

        new PasswordLengthHint((EditText) findViewById(R.id.master_password_1),
                               (TextView) findViewById(R.id.master_password_hint));

        // Hidden again after a rotation; the fields keep their text
        new PasswordToggle((EditText) findViewById(R.id.master_password_1),
                           (ImageButton) findViewById(R.id.master_password_1_toggle),
                           false);
        new PasswordToggle((EditText) findViewById(R.id.master_password_2),
                           (ImageButton) findViewById(R.id.master_password_2_toggle),
                           false);
        Object retained = RetainedText.restore(this,
                getLastNonConfigurationInstance(), SECRET_FIELDS);
        if (retained instanceof PendingRestore) {
            pending = (PendingRestore) retained;
        }

        okButton = (Button) this.findViewById(R.id.ok_button);
        okButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                handleOK();
            }
        });

        restoreNotice = (TextView) findViewById(R.id.restore_notice);
        restoreButton = (Button) findViewById(R.id.restore_button);
        restoreButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (pending != null) {
                    dropRestore();
                } else {
                    selectBackup();
                }
            }
        });
        updateRestoreViews();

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
    public Object onRetainNonConfigurationInstance() {
        return RetainedText.collect(this, SECRET_FIELDS, pending);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (inSession) {
            outState.putInt(STATE_LOGIN, sessionLoginId);
            outState.putString(STATE_REPORT_TITLE, reportTitle);
            outState.putCharSequence(STATE_REPORT_MESSAGE, reportMessage);
            outState.putParcelable(STATE_REPORT_FILE, reportFile);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (inSession) {
            // Added from the settings, while logged in: counted as a screen
            // of the session, so that the logout timer starts only when the
            // app goes to the background, and finished if its login is over,
            // also if the user has logged in again since, as TimeoutActivity
            // does
            Session.getInstance().incResume();
            Session.clearTimeoutTimer(this);
            if (!Session.getInstance().isSameLogin(sessionLoginId)) {
                finish();
            } else {
                // Again after a rotation, or after recreate() for the
                // backup's theme
                showReport();
            }
        } else if (addVault && Session.getInstance().isLoggedIn()) {
            // Added from the login screen, while logged out: the user has
            // logged in meanwhile, e.g. to fill a login into another app
            finish();
        }
    }

    @Override
    protected void onPause() {
        // Added from the settings: the app has gone to the background if no
        // screen of the session is resumed, see TimeoutActivity
        if (inSession && Session.getInstance().decResume() == 0) {
            Session.setTimeoutTimer(this);
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (timeoutReceiver != null) {
            unregisterReceiver(timeoutReceiver);
        }
        super.onDestroy();
    }

    @Override
    protected void onStop() {
        super.onStop();
        started = false;

        // Decrypted entries don't wait in the background, only across a
        // rotation
        if (!isChangingConfigurations()) {
            dropRestore();
        }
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
        if (addVault) {
            // Back to the login screen, or to the settings
            finish();
            return;
        }

        // Back exits the application, as on the login screen. Without the
        // flag MainActivity would find no vault in onResume() and start this
        // screen again.
        Session.getInstance().setExitMain(true);
        finish();
    }

    private void handleOK() {
        String p1;
        EditText p2;


        p1 = ((EditText) findViewById(R.id.master_password_1)).getText().toString();
        p2 = (EditText) findViewById(R.id.master_password_2);

        String name = null;
        if (addVault) {
            name = checkVaultName();
            if (name == null) {
                return;
            }
        }

        if (!p1.equals(p2.getText().toString())) {
            Utils.alertDialog(this, getString(R.string.initialize_mismatch_title), getString(R.string.initialize_mismatch_text));
        } else if (MasterKey.isTooShort(p1)) {
            Utils.alertDialog(this, getString(R.string.master_password_too_short_title),
                              getString(R.string.master_password_too_short,
                                        MasterKey.MIN_PASSWORD_LENGTH));
        } else {
            initialize(p1, false, name);
        }
    }

    /**
     * Check the name typed for the vault to add, see findNameProblem().
     *
     * @return the name as it is stored, or null after a message about it.
     */
    private String checkVaultName() {
        int problem = findNameProblem();
        if (problem != 0) {
            Utils.alertDialog(this, getString(R.string.failure), getString(problem));
            return null;
        }
        return getVaultName();
    }

    /**
     * @return the name typed for the vault to add, as it is stored, or null
     *         if there is none.
     */
    private String getVaultName() {
        return Vaults.cleanName(
                ((EditText) findViewById(R.id.vault_name)).getText().toString());
    }

    /**
     * @return why the vault to add can't have the name typed for it, as the
     *         id of a string: there is none, or it is another vault's. 0 if
     *         it can.
     */
    private int findNameProblem() {
        String name = getVaultName();
        if (name == null) {
            return R.string.vault_name_required;
        }
        return Vaults.isNameTaken(this, Vaults.list(this), name, null) ?
               R.string.vault_name_taken : 0;
    }

    /**
     * Create the master key and log in, and restore the waiting backup if
     * there is one. An added vault is created with the backup's entries,
     * which are encrypted with its key before, so that the vault appears
     * with them or not at all. A vault added from the settings is only
     * created: the user stays logged into the vault they are in. It isn't
     * created if a logout is due by the time the key is derived, see
     * Session.isTimeoutDue().
     *
     * @param shortPassword true if the password is shorter than is required
     *                      for new master passwords, as a kept backup
     *                      password may be.
     * @param vaultName     the name of the vault to add, or null to set up
     *                      the default vault.
     */
    private void initialize(final String masterPassword,
                            final boolean shortPassword,
                            final String vaultName) {
        if (initializing) {
            return;
        }

        final MasterKey [] masterKey = new MasterKey[1];
        final PendingRestore restore = pending;
        // The backup's entries for the vault to add, null if there is none
        // or one of them can't be encrypted
        final PasswordEntry [] [] encrypted = new PasswordEntry[1] [];

        initializing = true;
        Utils.runWithProgress(this, "Creating key…", new Runnable() {
            @Override
            public void run() {
                masterKey[0] = MasterKey.create(masterPassword);
                if (masterKey[0] == null) {
                    return;
                }

                try {
                    if (vaultName != null && restore != null) {
                        encrypted[0] = encryptEntries(restore.entries,
                                                      masterKey[0].getKey());
                    }
                } finally {
                    if (inSession) {
                        // Added from the settings: nobody logs into the
                        // vault here, so creating it needs only its key
                        // record and the encrypted entries. Wiped here rather
                        // than once the vault is created, so that it is wiped
                        // also when the screen has finished meanwhile, e.g.
                        // at a logout, and the result is dropped.
                        Arrays.fill(masterKey[0].getKey(), (byte) 0);
                    }
                }
            }
        }, new Runnable() {
            @Override
            public void run() {
                initializing = false;
                if (masterKey[0] == null) {
                    Utils.alertDialog(InitializeActivity.this, "Failure",
                                      "Failed to create the master key.");
                    return;
                }

                if (restore != null && restore != pending) {
                    // Dropped meanwhile, when the screen left the foreground
                    Arrays.fill(masterKey[0].getKey(), (byte) 0);
                    return;
                }

                if (vaultName != null) {
                    if (inSession && Session.getInstance().isTimeoutDue()) {
                        // Added from the settings, and logged out meanwhile,
                        // e.g. by the timeout, or the logout delay has passed
                        // in the background while the key was derived and
                        // its broadcast hasn't come yet (the alarm is
                        // inexact, and broadcasts are held back while the
                        // app is cached): logged out now, as the timeout
                        // receiver would. Like the other screens of the
                        // session, this one is done, and creates nothing.
                        if (Session.getInstance().isLoggedIn()) {
                            Utils.debug("Logout: the logout delay passed " +
                                        "while the key was derived");
                            Session.getInstance().setLoggedIn(false);
                        }
                        finish();
                        return;
                    }
                    if (!inSession && Session.getInstance().isLoggedIn()) {
                        // Added from the login screen, and logged in
                        // meanwhile, e.g. to fill a login into another app:
                        // the current vault stays
                        Arrays.fill(masterKey[0].getKey(), (byte) 0);
                        finish();
                        return;
                    }

                    String id;
                    try {
                        if (restore != null && encrypted[0] == null) {
                            throw new SQLException("Encryption failed");
                        }
                        id = Vaults.create(InitializeActivity.this, vaultName,
                                           masterKey[0].getRecord(), encrypted[0],
                                           restore != null ? restore.vaultSettings : null);
                    } catch (SQLException ex) {
                        // A backup still waits, e.g. for another try once
                        // there is space on the storage
                        ex.printStackTrace();
                        Arrays.fill(masterKey[0].getKey(), (byte) 0);
                        Utils.alertDialog(InitializeActivity.this,
                                          getString(R.string.failure),
                                          getString(R.string.vault_create_failed));
                        return;
                    }

                    if (inSession) {
                        // Added from the settings: back to them, still logged
                        // into the same vault, which stays current, with its
                        // key and its entries. The list reloads, since it
                        // shows the vault's name once there are several.
                        Session.getInstance().setNeedReload(true);
                        if (restore != null) {
                            reportAdded(vaultName, restore);
                            return;
                        }
                        Toast.makeText(InitializeActivity.this,
                                       getString(R.string.vault_added, vaultName),
                                       Toast.LENGTH_SHORT).show();
                        finish();
                        return;
                    }

                    // Added from the login screen: logged out, so the current
                    // vault can change
                    Vaults.setCurrent(InitializeActivity.this, id);
                } else {
                    SystemData system = new SystemData(InitializeActivity.this);
                    system.setAttribute("key", masterKey[0].getRecord());
                }

                Session.getInstance().setKey(masterKey[0].getKey());
                Session.getInstance().setLoggedIn();
                if (restore != null) {
                    setRestore(null);
                    // An added vault was created with the backup's entries
                    if (vaultName != null || storeRestore(restore)) {
                        openRestored(restore, shortPassword);
                    }
                    return;
                }
                Utils.startPasswordActivity(InitializeActivity.this);
                finish();
            }
        });
    }

    /**
     * @return the entries of a backup encrypted with the key of a new vault,
     *         see PasswordEntry.toEncrypted(), or null if one of them can't
     *         be.
     */
    private static PasswordEntry [] encryptEntries(PasswordEntry [] entries, byte [] key) {
        PasswordEntry [] encrypted = new PasswordEntry[entries.length];
        for (int i = 0; i < entries.length; i++) {
            encrypted[i] = entries[i].toEncrypted(key);
            if (encrypted[i] == null) {
                return null;
            }
        }
        return encrypted;
    }

    /**
     * Let the user pick the backup with the system file picker. A vault to
     * add needs no name yet: it is checked when the vault is created.
     */
    private void selectBackup() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // Encrypted files have no well-known MIME type
        intent.setType("*/*");

        if (inSession) {
            // The file picker is another application, so the user gets more
            // time than usual before being logged out. Otherwise nobody is
            // logged in.
            Session.getInstance().setExtendedTimeout(true);
        }
        try {
            startActivityForResult(intent, SELECT_BACKUP_REQUEST);
        } catch (ActivityNotFoundException ex) {
            if (inSession) {
                Session.getInstance().setExtendedTimeout(false);
            }
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.no_file_app));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        // This is called before onResume(), so its checks are made here too:
        // a file picked in another login must not be read
        if (inSession) {
            Session.clearTimeoutTimer(this);
            if (!Session.getInstance().isSameLogin(sessionLoginId)) {
                finish();
                return;
            }
        } else if (addVault && Session.getInstance().isLoggedIn()) {
            finish();
            return;
        }

        if (requestCode != SELECT_BACKUP_REQUEST || resultCode != RESULT_OK ||
            data == null || data.getData() == null) {
            return;
        }

        Uri uri = data.getData();
        int grantFlags = data.getFlags();
        String name = Utils.getDisplayName(this, uri);
        try {
            FileImporter importer = new FileImporter(FileImporter.read(getContentResolver(), uri));
            if (importer.isEncrypted()) {
                askBackupPassword(importer, uri, grantFlags, name, false);
            } else {
                importer.parse();
                askRestoreSettings(importer, uri, grantFlags, name, null);
            }
        } catch (Exception ex) {
            // FileImporterException, or IOException when reading the file
            ex.printStackTrace();
            showReadError(name, ex);
        }
    }

    /**
     * Ask for the password an encrypted backup was exported with: a master
     * password, or for another app's file its own.
     *
     * @param wrong true if the password entered before was wrong.
     */
    private void askBackupPassword(final FileImporter importer, final Uri uri,
                                   final int grantFlags, final String name,
                                   boolean wrong) {
        View view = View.inflate(this, R.layout.password_dialog, null);
        final EditText field = (EditText) view.findViewById(R.id.dialog_password);
        FontSetting.applyToPasswordField(field);

        String format = importer.getEncryptedFormat();
        String message;
        if (format == null) {
            message = getString(wrong ? R.string.restore_password_wrong :
                                        R.string.restore_password_message);
        } else {
            message = getString(wrong ? R.string.restore_file_password_wrong :
                                        R.string.restore_file_password_message, format);
            if (wrong && importer.mayNeedKeyFile()) {
                message += "\n\n" + getString(R.string.import_key_file);
            }
            field.setHint(R.string.password);
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.restore_password_title)
            .setMessage(message)
            .setView(view)
            .setPositiveButton(R.string.ok, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    decryptBackup(importer, uri, grantFlags, name,
                                  field.getText().toString());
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
     * Decrypt the backup with a password in the background, since deriving
     * the key is slow.
     */
    private void decryptBackup(final FileImporter importer, final Uri uri,
                               final int grantFlags, final String name,
                               final String password) {
        if (decrypting) {
            return;
        }

        final FileImporterException [] error = new FileImporterException[1];

        decrypting = true;
        Utils.runWithProgress(this, "Decrypting…", new Runnable() {
            @Override
            public void run() {
                try {
                    importer.parseEncryptedWithPassword(password);
                } catch (FileImporterException ex) {
                    ex.printStackTrace();
                    error[0] = ex;
                }
            }
        }, new Runnable() {
            @Override
            public void run() {
                decrypting = false;
                if (!started) {
                    // Left meanwhile: the entries don't wait in the
                    // background
                    return;
                }

                if (error[0] == null) {
                    askRestoreSettings(importer, uri, grantFlags, name, password);
                } else if (error[0].isWrongKey()) {
                    askBackupPassword(importer, uri, grantFlags, name, true);
                } else {
                    // E.g. a newer file format
                    showReadError(name, error[0]);
                }
            }
        });
    }

    /**
     * Ask whether to apply the app's settings of the parsed or decrypted
     * backup, if they would change any of the current ones, and then go on
     * with the restore. The question can't be cancelled, and is closed with
     * the backup when the screen leaves the foreground, see dropRestore().
     *
     * @param password the password an encrypted backup was decrypted with,
     *                 or null for a file in the clear.
     */
    private void askRestoreSettings(final FileImporter importer, final Uri uri,
                                    final int grantFlags, final String name,
                                    final String password) {
        List<SettingsBackup.Change> changes =
                SettingsBackup.findChanges(this, importer.getSettings());
        if (changes.isEmpty()) {
            continueRestore(importer, uri, grantFlags, name, password, false);
            return;
        }

        DialogInterface.OnClickListener answer = new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                settingsDialog = null;
                continueRestore(importer, uri, grantFlags, name, password,
                                which == DialogInterface.BUTTON_POSITIVE);
            }
        };
        settingsDialog = new AlertDialog.Builder(this)
            .setTitle(R.string.restore_settings_title)
            // TextUtils.concat() keeps the styles of the changes
            .setMessage(TextUtils.concat(getString(R.string.restore_settings_question), "\n\n",
                                         SettingsBackup.describe(this, changes)))
            .setPositiveButton(R.string.restore_settings_apply, answer)
            .setNegativeButton(R.string.restore_settings_keep, answer)
            .setCancelable(false)
            .show();
    }

    /**
     * Let the backup wait for a master password, and for an encrypted export
     * of Passdroid++ or Passdroid offer to keep its password.
     *
     * @param password      the password an encrypted backup was decrypted
     *                      with, or null for a file in the clear.
     * @param applySettings whether to apply the app's settings of the
     *                      backup.
     */
    private void continueRestore(FileImporter importer, Uri uri, int grantFlags,
                                 String name, String password,
                                 boolean applySettings) {
        setRestore(new PendingRestore(uri, grantFlags, name, importer,
                                      password == null, applySettings));
        if (password != null && importer.getEncryptedFormat() == null) {
            askKeepPassword(password);
        }
    }

    /**
     * Offer to keep the backup's password as the master password. Otherwise
     * the backup waits for one in the screen's fields.
     *
     * Keeping it creates the vault at once. So if a vault is added whose name
     * is still missing or taken, the question says so and has a field for the
     * name, and it stays open until the name can be used. The field writes
     * into the screen's own, so that the name typed isn't lost with the
     * question, e.g. when the user chooses a new password or at a rotation.
     */
    private void askKeepPassword(final String password) {
        String message = MasterKey.isTooShort(password) ?
                getString(R.string.restore_keep_message_short,
                          MasterKey.MIN_PASSWORD_LENGTH) :
                getString(R.string.restore_keep_message);
        int nameProblem = addVault ? findNameProblem() : 0;
        final boolean asksName = nameProblem != 0;
        View view = null;
        if (asksName) {
            message += "\n\n" + getString(nameProblem);
            view = View.inflate(this, R.layout.vault_name_dialog, null);
            linkNameField((EditText) view.findViewById(R.id.dialog_vault_name));
        }

        final PendingRestore restore = pending;
        final AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.restore_keep_title)
            .setMessage(message)
            .setView(view)
            // Its listener is set below: with one given here, the button
            // always closes the question
            .setPositiveButton(R.string.restore_keep, null)
            .setNegativeButton(R.string.restore_new, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    findViewById(R.id.master_password_1).requestFocus();
                }
            })
            .create();
        if (asksName) {
            // A dialog has its own window, without the FLAG_SECURE of the
            // activity that keeps it out of screenshots
            dialog.getWindow().setFlags(LayoutParams.FLAG_SECURE, LayoutParams.FLAG_SECURE);
            dialog.getWindow().setSoftInputMode(LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        keepDialog = dialog;
        dialog.show();
        if (asksName) {
            view.findViewById(R.id.dialog_vault_name).requestFocus();
        }

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (restore != pending) {
                    // Dropped meanwhile; without a backup this would set up an
                    // empty vault
                    return;
                }

                String name = null;
                if (addVault) {
                    if (!asksName && findNameProblem() != 0) {
                        // Taken since the question was opened: asked again,
                        // with the field for another name
                        dialog.dismiss();
                        askKeepPassword(password);
                        return;
                    }
                    name = checkVaultName();
                    if (name == null) {
                        return;
                    }
                }
                dialog.dismiss();
                // A fresh key record, with a new salt and the current
                // iteration count, also for a legacy "sqt" export
                initialize(password, MasterKey.isTooShort(password), name);
            }
        });
    }

    /**
     * Link a dialog's field for the name of the vault to add to the screen's
     * own: it starts with the name typed there, and every change goes there
     * too.
     */
    private void linkNameField(EditText field) {
        final EditText screenField = (EditText) findViewById(R.id.vault_name);
        field.setFilters(screenField.getFilters());
        field.setText(screenField.getText().toString());
        field.setSelection(field.getText().length());
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                screenField.setText(s.toString());
                // setText() puts the cursor at the start
                screenField.setSelection(screenField.length());
            }
        });
    }

    /**
     * Store the entries and the vault's settings of the backup, together, in
     * the vault that the welcome screen set up, once its key record is
     * stored and the user is logged in. They replace the entries of the
     * current vault, so this is never for an added vault, which gets them
     * from Vaults.create(). If they can't be stored, the setup is undone, so
     * there is never a vault without them.
     *
     * @return false if they weren't stored, after a message about it.
     */
    private boolean storeRestore(PendingRestore restore) {
        if (PasswordModel.getInstance(this).setPasswords(restore.entries,
                                                         restore.vaultSettings)) {
            return true;
        }

        new SystemData(this).removeAttribute("key");
        Session.getInstance().setLoggedIn(false);
        Utils.alertDialog(this, getString(R.string.failure),
                          getString(R.string.restore_failed));
        return false;
    }

    /**
     * Open the list of the vault the backup was restored into, once its
     * entries are stored and the user is logged into it, and apply the app's
     * settings in the backup, see applySettings(). The list opens with the
     * vault's start view, which it reads itself.
     */
    private void openRestored(PendingRestore restore, boolean shortPassword) {
        Intent intent = new Intent(this, PasswordListActivity.class);
        intent.putExtra(PasswordListActivity.EXTRA_SHORT_PASSWORD, shortPassword);
        // The list reports the restore, so that its timeouts already apply
        // while the message is open
        intent.putExtra(PasswordListActivity.EXTRA_RESTORED, restore.entries.length);
        CharSequence changes = applySettings(restore);
        if (changes.length() > 0) {
            intent.putExtra(PasswordListActivity.EXTRA_RESTORED_SETTINGS, changes);
        }
        if (restore.cleartext) {
            // The list asks whether to delete the file. The access the file
            // picker granted ends with this screen, so it is kept until then.
            Utils.keepDocumentAccess(this, restore.uri, restore.grantFlags);
            intent.putExtra(PasswordListActivity.EXTRA_RESTORED_FILE, restore.uri);
        }
        startActivity(intent);
        finish();
    }

    /**
     * Apply the app's settings in a restored backup if the user chose to
     * (PendingRestore.settings).
     *
     * @return the settings the restore changed, the vault's first, then the
     *         app's, as styled text for the message about it; empty if it
     *         changed none. It is in the colors of the theme that the screen
     *         with the message gets, which the backup may have changed.
     */
    private CharSequence applySettings(PendingRestore restore) {
        List<SettingsBackup.Change> appChanges = restore.settings == null ?
                Collections.<SettingsBackup.Change>emptyList() :
                SettingsBackup.apply(this, restore.settings);
        Context next = ThemeSetting.forNextActivity(this);
        // The vault is new, so of its settings only a start view other than
        // the entries shows as a change
        SpannableStringBuilder changes = new SpannableStringBuilder(
                Vaults.describeChanges(next, Vaults.newSettings(), restore.vaultSettings));
        if (!appChanges.isEmpty()) {
            if (changes.length() > 0) {
                changes.append('\n');
            }
            changes.append(SettingsBackup.describe(next, appChanges));
        }
        return changes;
    }

    /**
     * Report a vault added from the settings with a backup, once it is
     * created, and apply the app's settings in the backup, see
     * applySettings(). The user stays logged into another vault, so no list
     * opens that could report it.
     */
    private void reportAdded(String vaultName, PendingRestore restore) {
        setRestore(null);
        // The screen stays open below the report, and is done with them
        for (int field : SECRET_FIELDS) {
            ((EditText) findViewById(field)).setText("");
        }

        reportTitle = getString(R.string.vault_added, vaultName);
        reportMessage = PasswordListActivity.describeRestore(this, restore.entries.length,
                                                             applySettings(restore),
                                                             restore.cleartext);
        reportFile = restore.cleartext ? restore.uri : null;

        if (theme.equals(ThemeSetting.get(this))) {
            showReport();
        } else {
            // onResume() of the new instance shows it, in the backup's theme
            recreate();
        }
    }

    /**
     * Show the report of an added vault, if there is one and it isn't open
     * already. For a file in the clear it asks whether to delete it, which
     * needs no more than the access the file picker granted to this screen.
     * Any answer closes the screen, back to the settings.
     */
    private void showReport() {
        if (reportTitle == null || reportDialog != null) {
            return;
        }

        DialogInterface.OnClickListener close = new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                finish();
            }
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
            .setTitle(reportTitle)
            .setMessage(reportMessage)
            .setCancelable(false);
        if (reportFile == null) {
            builder.setPositiveButton(R.string.ok, close);
        } else {
            builder.setPositiveButton(R.string.yes, new DialogInterface.OnClickListener() {
                       @Override
                       public void onClick(DialogInterface dialog, int which) {
                           deleteRestoredFile();
                       }
                   })
                   .setNegativeButton(R.string.no, close);
        }
        reportDialog = builder.show();
    }

    /**
     * Delete the file of the restored backup and close the screen. If it
     * can't be deleted, the report says so first.
     */
    private void deleteRestoredFile() {
        if (Utils.deleteDocument(this, reportFile)) {
            finish();
            return;
        }

        reportTitle = getString(R.string.failure);
        reportMessage = getString(R.string.restore_delete_failed);
        reportFile = null;
        reportDialog = null;
        showReport();
    }

    private void setRestore(PendingRestore restore) {
        pending = restore;
        updateRestoreViews();
    }

    private void dropRestore() {
        if (pending != null) {
            pending = null;
            updateRestoreViews();
        }
        // The questions are about the backup that was dropped
        if (keepDialog != null) {
            keepDialog.dismiss();
            keepDialog = null;
        }
        if (settingsDialog != null) {
            settingsDialog.dismiss();
            settingsDialog = null;
        }
    }

    /**
     * Show the notice and the button's label for the waiting backup, or for
     * none.
     */
    private void updateRestoreViews() {
        if (pending == null) {
            restoreNotice.setVisibility(View.GONE);
            restoreButton.setText(R.string.restore_backup);
        } else {
            String notice = getResources().getQuantityString(
                    R.plurals.restore_notice, pending.entries.length,
                    pending.name, pending.entries.length);
            if (pending.skipped > 0 && pending.authenticatorExport) {
                notice += "\n" + getString(R.string.totp_import_skipped, pending.skipped);
            } else if (pending.skipped > 0) {
                notice += " " + getResources().getQuantityString(
                        R.plurals.import_skipped, pending.skipped, pending.skipped);
            }
            restoreNotice.setText(notice);
            restoreNotice.setVisibility(View.VISIBLE);
            restoreButton.setText(R.string.restore_cancel);
        }
    }

    /**
     * Report a file that can not be restored, as the import does.
     */
    private void showReadError(String name, Exception ex) {
        Utils.alertDialog(this, getString(R.string.failure),
                          getString(R.string.import_description_failure)
                              .replace("%f", name)
                              .replace("%e", String.valueOf(ex.getMessage())));
    }
}
