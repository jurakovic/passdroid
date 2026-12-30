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
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;

import com.kodholken.passdroid.db.Vaults;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.view.View;
import android.view.View.OnClickListener;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Imports a file into the vault the user is logged into. The screen reads
 * the picked file first, decrypting an encrypted one with the session key or
 * with the password the user enters, which another app's export always needs,
 * and shows what it holds: the number of entries and, in a check box each, the
 * vault's and the app's settings in it that would change. Import replaces the
 * vault's entries with those of the file, and sets the vault's settings and
 * applies the app's settings in it only if the user ticks them. A file without
 * entries can't be imported, so an import never empties a vault.
 *
 * The export of another password manager is no backup of the vault: the
 * screen shows its format and how many of its items can't be imported, and
 * Import adds its entries to those of the vault, except the ones the vault
 * has already. Neither is the export of an authenticator app, whose 2FA
 * secrets mostly belong to entries of the vault: the screen shows how many
 * go to those and how many become new ones, see TotpMerge, and Import does
 * that.
 */
public class FileImportActivity extends SherlockTimeoutActivity {
	private LinearLayout importLayout;
    private Button cancelButton;
    private Button importButton;
    private TextView importDesc2;
    // Lists the vault's settings in the file that would change, and whether
    // to set them. Shown only when some would.
    private CheckBox vaultSettingsBox;
    // Lists the app's settings in the file that would change, and whether
    // to apply them. Shown only when some would.
    private CheckBox appSettingsBox;
    // The picked file with its decrypted entries; null before it is read and
    // once it is imported
    private FileImporter fileImporter;
    private Uri importUri;
    private boolean selectingFile;
    private boolean prepared;
    // Whether the file is in the clear, so that the app offers to delete it
    // after the import
    private boolean cleartext;
    // Whether vaultSettingsBox and appSettingsBox were ticked, from the
    // saved state; null without one
    private Boolean savedApplyVaultSettings;
    private Boolean savedApplyAppSettings;

    private static final int IMPORT_PASSWORD_RESULT_ID = 1;
    private static final int SELECT_FILE_RESULT_ID = 2;

    private static final String STATE_IMPORT_URI = "importUri";
    private static final String STATE_SELECTING_FILE = "selectingFile";
    private static final String STATE_APPLY_VAULT_SETTINGS = "applyVaultSettings";
    private static final String STATE_APPLY_APP_SETTINGS = "applyAppSettings";

    private static final int COLOR_OK = Color.rgb(50, 150, 50);
    private static final int COLOR_ERROR = Color.rgb(255, 50, 50);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        this.setContentView(R.layout.file_import);

        importLayout = (LinearLayout) findViewById(R.id.import_layout);

        cancelButton = (Button) this.findViewById(R.id.cancel_button);
        cancelButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        importButton = (Button) this.findViewById(R.id.import_button);
        importDesc2 = (TextView) this.findViewById(R.id.import_desc_2);
        vaultSettingsBox = (CheckBox) this.findViewById(R.id.import_vault_settings);
        appSettingsBox = (CheckBox) this.findViewById(R.id.import_app_settings);

        // The file read before a rotation, see onRetainNonConfigurationInstance()
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof FileImporter) {
            fileImporter = (FileImporter) retained;
        }

        if (savedInstanceState != null) {
            importUri = savedInstanceState.getParcelable(STATE_IMPORT_URI);
            selectingFile = savedInstanceState.getBoolean(STATE_SELECTING_FILE);
            if (savedInstanceState.containsKey(STATE_APPLY_VAULT_SETTINGS)) {
                savedApplyVaultSettings =
                        savedInstanceState.getBoolean(STATE_APPLY_VAULT_SETTINGS);
            }
            if (savedInstanceState.containsKey(STATE_APPLY_APP_SETTINGS)) {
                savedApplyAppSettings = savedInstanceState.getBoolean(STATE_APPLY_APP_SETTINGS);
            }
        }
        prepared = false;
    }

    /**
     * Keep the file across a rotation, and the recreation after a theme
     * change, once its content is known and until it is imported, so that a
     * file decrypted with a password the user entered doesn't ask for it
     * again. It stays inside the process, unlike the saved state.
     */
    @Override
    public Object onRetainNonConfigurationInstance() {
        if (fileImporter != null && fileImporter.getPasswordEntries() != null) {
            return fileImporter;
        }
        return null;
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);

        outState.putParcelable(STATE_IMPORT_URI, importUri);
        outState.putBoolean(STATE_SELECTING_FILE, selectingFile);
        if (vaultSettingsBox.getVisibility() == View.VISIBLE) {
            outState.putBoolean(STATE_APPLY_VAULT_SETTINGS, vaultSettingsBox.isChecked());
        }
        if (appSettingsBox.getVisibility() == View.VISIBLE) {
            outState.putBoolean(STATE_APPLY_APP_SETTINGS, appSettingsBox.isChecked());
        }
    }

    @Override
    protected void onResume() {
    	super.onResume();

    	if (isFinishing() || prepared) {
    	    return;
    	}

    	if (importUri != null) {
    	    prepareImport();
    	} else if (!selectingFile) {
    	    selectImportFile();
    	}
    }

    /**
     * Let the user choose the file to import using the system file picker.
     */
    private void selectImportFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // Encrypted files have no well-known MIME type
        intent.setType("*/*");

        // The file picker is another application so we give the user more
        // time than usual before being logged out.
        Session.getInstance().setExtendedTimeout(true);
        try {
            startActivityForResult(intent, SELECT_FILE_RESULT_ID);
            selectingFile = true;
        } catch (ActivityNotFoundException ex) {
            Session.getInstance().setExtendedTimeout(false);
            showDialog(getString(R.string.failure),
                       "No application available for opening files.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        // Taken on every result of the password screen, also before a
        // logout, so that it never stays behind
        String password = null;
        if (requestCode == IMPORT_PASSWORD_RESULT_ID) {
            password = ImportPasswordActivity.takePassword();
        }

        // This is called before onResume() so check for timeout here as well.
        // The user may even have logged into another vault since, which the
        // file wasn't picked for.
        Session.clearTimeoutTimer(this);
        if (isLoginOver()) {
            finish();
            return;
        }

        if (requestCode == IMPORT_PASSWORD_RESULT_ID && resultCode == RESULT_OK && password != null) {
            if (fileImporter == null) {
                // The activity was recreated while the password was entered
                prepareImport();
            }

            importWithPassword(password);
        } else if (requestCode == SELECT_FILE_RESULT_ID) {
            selectingFile = false;

        	if (resultCode == RESULT_OK && data != null && data.getData() != null) {
        	    importUri = data.getData();
        	    prepareImport();
        	} else {
        		// Something went wrong when selecting import file or the
        		// user pressed the back button. Since we don't have any
        		// import file to work with we close down.
        		finish();
        	}
        }
    }

    /**
     * Decrypt the file with a password the user entered, and show what it
     * holds. Deriving the key from the password is slow so it is done in the
     * background.
     */
    private void importWithPassword(final String password) {
        if (fileImporter == null) {
            return;
        }

        final boolean [] decrypted = new boolean[1];
        final FileImporterException [] error = new FileImporterException[1];

        Utils.runWithProgress(this, "Decrypting…", new Runnable() {
            @Override
            public void run() {
                try {
                    fileImporter.parseEncryptedWithPassword(password);
                    decrypted[0] = true;
                } catch (FileImporterException ex) {
                    ex.printStackTrace();
                    error[0] = ex;
                }
            }
        }, new Runnable() {
            @Override
            public void run() {
                if (decrypted[0]) {
                    showContent(Utils.getDisplayName(FileImportActivity.this, importUri));
                } else if (error[0] != null && !error[0].isWrongKey()) {
                    showReadError(error[0]);
                } else {
                    String message = "Failed to decrypt the file. Please make sure you entered the correct password.";
                    if (fileImporter.mayNeedKeyFile()) {
                        message += "\n\n" + getString(R.string.import_key_file);
                    }
                    showDialog(getString(R.string.failure), message);
                }
            }
        });
    }

    /**
     * Import the file the screen shows and report what changed. For a file
     * in the clear, offer to delete it.
     */
    private void importChosen() {
        if (fileImporter == null) {
            // Already imported
            return;
        }

        CharSequence message;
        if (fileImporter.isAuthenticatorExport()) {
            message = mergeSecrets();
        } else if (fileImporter.getFormat() != null) {
            message = addEntries();
        } else {
            message = replaceEntries();
        }
        if (message == null) {
            showDialog(getString(R.string.failure), getString(R.string.import_failed));
            return;
        }

        // The stored entries leave memory, and a rotation reads the file
        // again. Import is turned off, since Back closes the message below
        // and leaves the screen open.
        fileImporter = null;
        vaultSettingsBox.setVisibility(View.GONE);
        appSettingsBox.setVisibility(View.GONE);
        importButton.setEnabled(false);

        if (cleartext) {
            // Below a list of settings or counts, otherwise on the line of
            // the message. Joined with TextUtils.concat(), which keeps the
            // styles of the settings, unlike joining strings.
            boolean lines = TextUtils.indexOf(message, '\n') >= 0;
            deleteFileDialog(getString(R.string.success),
                             TextUtils.concat(message, lines ? "\n\n" : " ",
                                              "Do you want to delete the imported file " +
                                              "from the device?"));
        } else {
            showDialog(getString(R.string.success), message);
        }
    }

    /**
     * Add the entries of another password manager's export to those of the
     * vault, except the ones it has already, see PasswordModel.addPasswords().
     *
     * @return the message about the import, or null if nothing was stored.
     */
    private CharSequence addEntries() {
        PasswordEntry [] entries = fileImporter.getPasswordEntries();
        int added = PasswordModel.getInstance(this).addPasswords(entries);
        if (added < 0) {
            return null;
        }

        String message = getResources().getQuantityString(R.plurals.import_added, added, added);
        int present = entries.length - added;
        if (present > 0) {
            message += " " + getResources().getQuantityString(R.plurals.import_present,
                                                              present, present);
        }
        return message;
    }

    /**
     * Bring the 2FA secrets of an authenticator app's export into the vault,
     * see PasswordModel.mergeTotp().
     *
     * @return the message about the import, or null if nothing was stored.
     */
    private CharSequence mergeSecrets() {
        TotpMerge merge = PasswordModel.getInstance(this).mergeTotp(
                fileImporter.getPasswordEntries());
        return merge != null ? describeMerged(this, merge, fileImporter.getSkipped()) : null;
    }

    /**
     * @param merge   what an import of 2FA secrets changes, or changed.
     * @param skipped the number of accounts that can't be imported.
     * @return the number of secrets for each thing that happens to them, one
     *         per line, without those that are 0.
     */
    static String describeCounts(Context context, TotpMerge merge, int skipped) {
        int [] [] counts = {
            { R.string.totp_import_updated, merge.updated.length },
            { R.string.totp_import_added, merge.added.length },
            { R.string.totp_import_present, merge.present },
            { R.string.totp_import_skipped, skipped }
        };
        List<String> lines = new ArrayList<String>();
        for (int [] count : counts) {
            if (count[1] > 0) {
                lines.add(context.getString(count[0], count[1]));
            }
        }
        return TextUtils.join("\n", lines);
    }

    /** @return the message after an import of 2FA secrets. */
    static String describeMerged(Context context, TotpMerge merge, int skipped) {
        return context.getString(R.string.totp_import_done) + "\n" +
               describeCounts(context, merge, skipped);
    }

    /**
     * Replace the entries of the vault with those of the file, with the
     * vault's and the app's settings in it if the user ticked them.
     *
     * @return the message about the import, or null if nothing was stored.
     */
    private CharSequence replaceEntries() {
        // A hidden box means that none of its settings would change
        boolean applyVaultSettings = vaultSettingsBox.getVisibility() == View.VISIBLE &&
                                     vaultSettingsBox.isChecked();
        boolean applyAppSettings = appSettingsBox.getVisibility() == View.VISIBLE &&
                                   appSettingsBox.isChecked();
        CharSequence settings = storeImport(applyVaultSettings, applyAppSettings);
        if (settings == null) {
            return null;
        }

        int count = fileImporter.getPasswordEntries().length;
        return TextUtils.concat(
                getResources().getQuantityString(R.plurals.import_done, count, count),
                settings);
    }

    /**
     * Store the imported file: its entries, which replace all entries, and
     * the vault's settings in it if the user chose to are stored together,
     * in one transaction, and the app's settings in it are applied after
     * them if the user chose to. A file without the vault's settings, made
     * before they were exported or by the original Passdroid, keeps the
     * vault's, and one without settings, like the exports of Passdroid 2.3
     * and earlier, the app's.
     *
     * @param applyVaultSettings whether to set the vault's settings in the
     *                           file; otherwise the vault keeps its own.
     * @param applyAppSettings   whether to apply the app's settings in the
     *                           file; otherwise the current ones stay.
     * @return null if nothing was stored. Otherwise styled text for the
     *         message about the import: the settings that changed, the
     *         vault's first, after an empty line, or nothing if none did.
     */
    private CharSequence storeImport(boolean applyVaultSettings, boolean applyAppSettings) {
        // None keeps the vault's, and describes no change
        Map<String, String> vaultSettings =
                applyVaultSettings ? fileImporter.getVaultSettings() : null;
        // Described before the file's settings replace the vault's
        SpannableStringBuilder changes = new SpannableStringBuilder(
                Vaults.describeChanges(this, Vaults.getSettings(this, Vaults.getCurrentId(this)),
                                       vaultSettings));
        if (!PasswordModel.getInstance(this).setPasswords(fileImporter.getPasswordEntries(),
                                                          vaultSettings)) {
            return null;
        }

        Map<String, String> settings = fileImporter.getSettings();
        if (applyAppSettings && settings != null) {
            List<SettingsBackup.Change> appChanges = SettingsBackup.apply(this, settings);
            if (!appChanges.isEmpty()) {
                if (changes.length() > 0) {
                    changes.append('\n');
                }
                changes.append(SettingsBackup.describe(this, appChanges));
            }
        }

        if (changes.length() == 0) {
            return "";
        }
        return TextUtils.concat("\n\n", getString(R.string.import_settings_changed), "\n",
                                changes);
    }

    /**
     * Report a file that can not be imported once a password was entered
     * for it, in the words prepareImport() uses on the screen.
     */
    private void showReadError(FileImporterException ex) {
        showDialog(getString(R.string.failure),
                   formatFailure(Utils.getDisplayName(this, importUri),
                                 String.valueOf(ex.getMessage())));
    }

    private void showDialog(String title, CharSequence message) {
        AlertDialog alertDialog;

        alertDialog = new AlertDialog.Builder(this).create();
        alertDialog.setTitle(title);
        alertDialog.setMessage(message);
        alertDialog.setButton(Dialog.BUTTON_POSITIVE, getString(R.string.ok), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                finish();
            }
        });
        alertDialog.show();
    }

    private void deleteFileDialog(String title, CharSequence message) {
        AlertDialog alertDialog;

        alertDialog = new AlertDialog.Builder(this).create();
        alertDialog.setTitle(title);
        alertDialog.setMessage(message);
        alertDialog.setButton(Dialog.BUTTON_POSITIVE, getString(R.string.yes), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                if (Utils.deleteDocument(FileImportActivity.this, importUri)) {
                    finish();
                } else {
                    showDialog(getString(R.string.failure),
                               "The imported file could not be deleted. Please delete it manually.");
                }
            }
        });
        alertDialog.setButton(Dialog.BUTTON_NEGATIVE, getString(R.string.no), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                finish();
            }
        });

        alertDialog.show();
    }

    /** @return the text for a file that can't be read or imported. */
    private String formatFailure(String file, String error) {
        // The file name is chosen by the user and may contain characters
        // that have a special meaning in replacement strings.
        return getString(R.string.import_description_failure)
                .replaceAll("%f", Matcher.quoteReplacement(file))
                .replaceAll("%e", Matcher.quoteReplacement(error));
    }

    /**
     * Read the picked file and show what it holds. A file in the clear is
     * parsed, and an encrypted one decrypted with the session key; one
     * encrypted with another master password, or another app's export with a
     * password of its own, waits for that password, see showPasswordNeeded().
     * Nothing is stored before the user taps Import.
     */
    private void prepareImport() {
        String filename = Utils.getDisplayName(this, importUri);

        importLayout.setVisibility(View.VISIBLE);
        prepared = true;

        if (fileImporter != null && fileImporter.getPasswordEntries() != null) {
            // Read before a rotation, see onRetainNonConfigurationInstance()
            try {
                cleartext = !fileImporter.isEncrypted();
            } catch (FileImporterException ex) {
                // Only for a file that is too short, or one that no password
                // opens here, and neither has entries
                cleartext = false;
            }
            showContent(filename);
            return;
        }

        try {
            fileImporter = new FileImporter(FileImporter.read(getContentResolver(), importUri));
            cleartext = !fileImporter.isEncrypted();
            if (cleartext) {
                fileImporter.parse();
            } else if (fileImporter.getEncryptedFormat() != null) {
                showPasswordNeeded(filename);
                return;
            } else {
                // The key of the current master password, which most exports
                // of this vault were made with
                fileImporter.parseEncrypted(Session.getInstance().getKey());
            }
            showContent(filename);
        } catch (Exception ex) {
            // FileImporterException, or IOException when reading the file
            ex.printStackTrace();
            if (ex instanceof FileImporterException &&
                ((FileImporterException) ex).isWrongKey()) {
                // Probably exported with another master password
                showPasswordNeeded(filename);
                return;
            }

            importDesc2.setText(formatFailure(filename, String.valueOf(ex.getMessage())));
            importDesc2.setTextColor(COLOR_ERROR);
            vaultSettingsBox.setVisibility(View.GONE);
            appSettingsBox.setVisibility(View.GONE);
            importButton.setEnabled(false);
        }
    }

    /**
     * Show that the file is encrypted with another master password, or for
     * another app's file its format and that it is encrypted with a password.
     * The button asks for the password, see importWithPassword().
     */
    private void showPasswordNeeded(String filename) {
        final String format = fileImporter.getEncryptedFormat();
        importDesc2.setText(format == null ?
                getString(R.string.import_other_password, filename) :
                getString(R.string.import_file_password, filename, format));
        importDesc2.setTextColor(COLOR_OK);
        vaultSettingsBox.setVisibility(View.GONE);
        appSettingsBox.setVisibility(View.GONE);
        importButton.setText(R.string.import_enter_password);
        importButton.setEnabled(true);
        importButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(FileImportActivity.this, ImportPasswordActivity.class);
                i.putExtra(ImportPasswordActivity.EXTRA_FORMAT, format);
                startActivityForResult(i, IMPORT_PASSWORD_RESULT_ID);
            }
        });
    }

    /**
     * Show what the parsed or decrypted file holds: the number of its
     * entries, for another app's export also its format and the number of
     * items that can't be imported, for an authenticator app's also what
     * happens to its 2FA secrets, and, when its vault settings or its app
     * settings would change any of the current ones, a check box for each
     * that lists those changes, ticked unless the user unticked it before a
     * rotation. The changes are read again on every call, so a rotation shows
     * them without saved state. A file without entries can't be imported,
     * since it would leave the vault empty.
     */
    private void showContent(String filename) {
        int count = fileImporter.getPasswordEntries().length;
        if (count == 0) {
            importDesc2.setText(getString(R.string.import_no_entries, filename));
            importDesc2.setTextColor(COLOR_ERROR);
            vaultSettingsBox.setVisibility(View.GONE);
            vaultSettingsBox.setChecked(false);
            appSettingsBox.setVisibility(View.GONE);
            appSettingsBox.setChecked(false);
            importButton.setText(R.string.import_button);
            importButton.setEnabled(false);
            return;
        }

        if (fileImporter.getFormat() == null) {
            importDesc2.setText(getResources().getQuantityString(R.plurals.import_contents,
                                                                 count, filename, count));
        } else if (fileImporter.isAuthenticatorExport()) {
            String contents = getResources().getQuantityString(
                    R.plurals.totp_import_contents, count, filename,
                    fileImporter.getFormat(), count);
            TotpMerge merge = PasswordModel.getInstance(this).planTotpMerge(
                    fileImporter.getPasswordEntries());
            contents += "\n" + describeCounts(this, merge, fileImporter.getSkipped());
            importDesc2.setText(contents);
        } else {
            String contents = getResources().getQuantityString(
                    R.plurals.import_other_contents, count, filename,
                    fileImporter.getFormat(), count);
            int skipped = fileImporter.getSkipped();
            if (skipped > 0) {
                contents += " " + getResources().getQuantityString(R.plurals.import_skipped,
                                                                   skipped, skipped);
            }
            importDesc2.setText(contents);
        }
        importDesc2.setTextColor(COLOR_OK);

        // The heading and the styled changes are joined with
        // TextUtils.concat(), which keeps the styles, unlike joining strings
        CharSequence vaultChanges =
                Vaults.describeChanges(this, Vaults.getSettings(this, Vaults.getCurrentId(this)),
                                       fileImporter.getVaultSettings());
        if (vaultChanges.length() == 0) {
            vaultSettingsBox.setVisibility(View.GONE);
            vaultSettingsBox.setChecked(false);
        } else {
            vaultSettingsBox.setText(TextUtils.concat(
                    getString(R.string.import_apply_vault_settings), "\n", vaultChanges));
            vaultSettingsBox.setChecked(savedApplyVaultSettings == null ||
                                        savedApplyVaultSettings);
            vaultSettingsBox.setVisibility(View.VISIBLE);
        }

        List<SettingsBackup.Change> changes =
                SettingsBackup.findChanges(this, fileImporter.getSettings());
        if (changes.isEmpty()) {
            appSettingsBox.setVisibility(View.GONE);
            appSettingsBox.setChecked(false);
        } else {
            appSettingsBox.setText(TextUtils.concat(getString(R.string.import_apply_app_settings),
                                                    "\n", SettingsBackup.describe(this, changes)));
            appSettingsBox.setChecked(savedApplyAppSettings == null || savedApplyAppSettings);
            appSettingsBox.setVisibility(View.VISIBLE);
        }

        importButton.setText(R.string.import_button);
        importButton.setEnabled(true);
        importButton.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                importChosen();
            }
        });
    }
}
