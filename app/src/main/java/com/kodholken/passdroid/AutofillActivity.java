package com.kodholken.passdroid;

import java.util.List;

import com.kodholken.passdroid.db.DbMigration;
import com.kodholken.passdroid.db.SystemData;
import com.kodholken.passdroid.db.Vaults;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager.LayoutParams;
import android.widget.Toast;

import androidx.annotation.RequiresApi;

/**
 * Started by the system, in the task of the app that asks for a login, when
 * the user taps the suggestion "Passdroid++", see PassdroidAutofillService.
 * A translucent screen without a layout: it starts the login screen if the
 * user isn't logged in, then the picker, and passes the picker's result,
 * the entry to fill, back to the system. A cancel at either step fills
 * nothing.
 */
@RequiresApi(Build.VERSION_CODES.O)
public class AutofillActivity extends Activity {
    private static final int REQUEST_LOGIN = 1;
    private static final int REQUEST_PICK = 2;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(LayoutParams.FLAG_SECURE, LayoutParams.FLAG_SECURE);

        // Recreated, e.g. after a rotation: the screen it started is still
        // there, and its result comes here
        if (savedInstanceState != null) {
            return;
        }

        // Ends a session whose logout is due, e.g. after the app has been in
        // the background, before it is checked
        Session.clearTimeoutTimer(this);

        if (Session.getInstance().isLoggedIn()) {
            startPicker();
        } else {
            startLogin();
        }
    }

    private void startLogin() {
        // As MainActivity does before the login screen, which logs into the
        // current vault, or another one the user chooses there
        List<Vaults.Vault> vaults = Vaults.checkCurrent(this);
        SystemData system = new SystemData(this);
        system.verifyTable();
        DbMigration.preLoginMigration(system);

        if (vaults.isEmpty()) {
            Toast.makeText(this, R.string.autofill_no_vault, Toast.LENGTH_LONG).show();
            cancel();
            return;
        }

        Intent intent = new Intent(this, LoginActivity.class);
        intent.putExtra(LoginActivity.EXTRA_FOR_RESULT, true);
        startActivityForResult(intent, REQUEST_LOGIN);
    }

    private void startPicker() {
        Intent intent = new Intent(this, AutofillPickerActivity.class);
        intent.putExtras(getIntent());
        startActivityForResult(intent, REQUEST_PICK);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_LOGIN) {
            if (resultCode == RESULT_OK && Session.getInstance().isLoggedIn()) {
                startPicker();
            } else {
                cancel();
            }
        } else if (requestCode == REQUEST_PICK) {
            // The entry to fill, or a cancel
            setResult(resultCode, data);
            finish();
        }
    }

    private void cancel() {
        setResult(RESULT_CANCELED);
        finish();
    }
}
