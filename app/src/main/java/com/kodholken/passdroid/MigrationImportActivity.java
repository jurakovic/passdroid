package com.kodholken.passdroid;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Imports the accounts of Google Authenticator's export QR codes into the
 * vault the user is logged into. An export of many accounts has several
 * codes, so the screen collects them first, scanned with the camera or read
 * from images in any order, and shows what their 2FA secrets would change
 * and how many codes are missing. Import brings them into the vault, as
 * FileImportActivity does with an authenticator app's file, see TotpMerge. It
 * works from the first code on, so one that can't be read doesn't keep the
 * others out: scanning the export again later only adds what is missing.
 *
 * The codes hold the secrets in the clear. They are kept across a rotation
 * inside the process, never in the saved state, and dropped once they are
 * imported or the screen closes, e.g. at a logout.
 */
public class MigrationImportActivity extends TimeoutActivity {
    /** What onRetainNonConfigurationInstance() keeps. */
    private static final class Retained {
        final Map<String, GoogleAuthMigration> codes;

        Retained(Map<String, GoogleAuthMigration> codes) {
            this.codes = codes;
        }
    }

    // By their text, so that one scanned twice counts once
    private Map<String, GoogleAuthMigration> codes;
    private QrScan qrScan;
    private TextView status;
    private Button importButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.migration_import);

        status = (TextView) findViewById(R.id.migration_status);
        qrScan = new QrScan(this, findViewById(R.id.scan_button),
                            new QrScan.MigrationListener() {
            @Override
            public void onMigration(String text) {
                addCode(text);
            }
        });
        importButton = (Button) findViewById(R.id.import_button);
        importButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                importCodes();
            }
        });
        findViewById(R.id.cancel_button).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        Object retained = getLastNonConfigurationInstance();
        codes = retained instanceof Retained ? ((Retained) retained).codes :
                new LinkedHashMap<String, GoogleAuthMigration>();
        updateViews();
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return new Retained(codes);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        // Checks for a logout too
        if (!qrScan.onActivityResult(requestCode, resultCode, data)) {
            super.onActivityResult(requestCode, resultCode, data);
        }
    }

    /** @param text the text of a valid export code, see QrScan. */
    private void addCode(String text) {
        if (codes.containsKey(text)) {
            Toast.makeText(this, R.string.migration_scanned_before, Toast.LENGTH_LONG).show();
            return;
        }

        codes.put(text, GoogleAuthMigration.parse(text));
        updateViews();
    }

    /** @return the decrypted entries of the accounts in all codes. */
    private PasswordEntry [] getEntries() {
        List<PasswordEntry> entries = new ArrayList<PasswordEntry>();
        for (GoogleAuthMigration code : codes.values()) {
            entries.addAll(code.entries);
        }
        return entries.toArray(new PasswordEntry[entries.size()]);
    }

    private int countSkipped() {
        int skipped = 0;
        for (GoogleAuthMigration code : codes.values()) {
            skipped += code.skipped;
        }
        return skipped;
    }

    /**
     * Show the number of codes, what importing them would change and how many
     * are missing, or nothing before the first one.
     */
    private void updateViews() {
        PasswordEntry [] entries = getEntries();
        importButton.setEnabled(entries.length > 0);
        if (codes.isEmpty()) {
            status.setVisibility(View.GONE);
            return;
        }

        String text = getString(R.string.migration_scanned, codes.size()) + "\n" +
                      FileImportActivity.describeCounts(this,
                              PasswordModel.getInstance(this).planTotpMerge(entries),
                              countSkipped()) +
                      describeMissing();
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    /** @return the line with the number of missing codes, if there are any. */
    private String describeMissing() {
        int missing = GoogleAuthMigration.countMissing(codes.values());
        return missing > 0 ? "\n" + getString(R.string.migration_missing, missing) : "";
    }

    private void importCodes() {
        TotpMerge merge = PasswordModel.getInstance(this).mergeTotp(getEntries());
        if (merge == null) {
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.import_failed));
            return;
        }

        String message = FileImportActivity.describeMerged(this, merge, countSkipped()) +
                         describeMissing() + "\n\n" +
                         getString(R.string.migration_delete_images);
        // The stored secrets leave memory
        codes.clear();
        updateViews();

        new AlertDialog.Builder(this)
            .setTitle(R.string.success)
            .setMessage(message)
            .setPositiveButton(R.string.ok, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    finish();
                }
            })
            .setOnCancelListener(new DialogInterface.OnCancelListener() {
                @Override
                public void onCancel(DialogInterface dialog) {
                    finish();
                }
            })
            .show();
    }
}
