package com.kodholken.passdroid;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.service.autofill.Dataset;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowManager.LayoutParams;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillManager;
import android.view.autofill.AutofillValue;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.RequiresApi;

/**
 * Lists the entries to fill into another app or a site, for AutofillActivity,
 * in the task of the app that asks. A screen of the session like the
 * others: it finishes at a logout, and leaving it starts the logout timer.
 *
 * In a trusted browser (see TrustedBrowsers) the entries whose URL matches
 * the site come first (UrlMatch), and only they are shown until "Show all
 * entries" or a search. A tap on one fills it. Any other entry, and every
 * entry in an app that isn't a trusted browser, asks first, naming the app
 * or the site. Only the entry the user picks is decrypted, and returned to
 * the system as the Dataset it fills in.
 */
@RequiresApi(Build.VERSION_CODES.O)
public class AutofillPickerActivity extends TimeoutListActivity {
    // Set by PassdroidAutofillService: the fields to fill (either may be
    // null), whether the login field takes an email, the app that asks, the
    // web domain of the fields (or null), and whether that domain comes from
    // a trusted browser
    static final String EXTRA_LOGIN_ID = "login_id";
    static final String EXTRA_PASSWORD_ID = "password_id";
    static final String EXTRA_EMAIL = "email";
    static final String EXTRA_PACKAGE = "package";
    static final String EXTRA_WEB_DOMAIN = "web_domain";
    static final String EXTRA_TRUSTED = "trusted";

    private static final String STATE_SHOW_ALL = "show_all";

    private AutofillId loginId;
    private AutofillId passwordId;
    private boolean email;
    private String packageName;
    // The site the entries are matched with, only from a trusted browser
    private String site;
    private String appName;

    // The entries of the model they were taken from, the matches and all
    // entries, the matches first
    private PasswordEntry [] source;
    private PasswordEntry [] matches = new PasswordEntry[0];
    private PasswordEntry [] all = new PasswordEntry[0];
    private final Set<PasswordEntry> matchSet = new HashSet<PasswordEntry>();

    private boolean showAll;
    private String filter;
    private boolean displayUsername;
    private PasswordAdapter adapter;
    private Button showAllButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (!Session.getInstance().isLoggedIn()) {
            finish();
            return;
        }

        setContentView(R.layout.autofill_picker);

        Intent intent = getIntent();
        loginId = intent.getParcelableExtra(EXTRA_LOGIN_ID);
        passwordId = intent.getParcelableExtra(EXTRA_PASSWORD_ID);
        email = intent.getBooleanExtra(EXTRA_EMAIL, false);
        packageName = intent.getStringExtra(EXTRA_PACKAGE);
        if (packageName == null || (loginId == null && passwordId == null)) {
            finish();
            return;
        }
        String webDomain = intent.getStringExtra(EXTRA_WEB_DOMAIN);
        site = intent.getBooleanExtra(EXTRA_TRUSTED, false) ? webDomain : null;
        appName = getAppName();

        TextView target = (TextView) findViewById(R.id.autofill_target);
        target.setText(getString(R.string.autofill_target,
                                 site != null ? site : appName));
        // The app can claim any domain, so it is not shown
        if (site == null && webDomain != null) {
            findViewById(R.id.autofill_web_page).setVisibility(View.VISIBLE);
        }

        displayUsername = PreferenceManager.getDefaultSharedPreferences(this).
                                            getBoolean("display_username", true);
        showAll = savedInstanceState != null &&
                  savedInstanceState.getBoolean(STATE_SHOW_ALL);

        showAllButton = (Button) findViewById(R.id.autofill_show_all);
        showAllButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAll = true;
                updateList();
            }
        });

        loadEntries();

        EditText search = (EditText) findViewById(R.id.search_field);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void afterTextChanged(Editable text) {
                filter = text.toString();
                updateList();
            }

            @Override
            public void beforeTextChanged(CharSequence s, int start, int count,
                                          int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before,
                                      int count) {
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) {
            return;
        }

        // The model loads the entries again after a change, e.g. in the
        // app's own task
        if (PasswordModel.getInstance(this).getPasswords() != source) {
            loadEntries();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_SHOW_ALL, showAll);
    }

    /**
     * Take the entries of the model, in its order, and put those whose URL
     * matches the site first. The URLs are decrypted only for this, and not
     * kept.
     */
    private void loadEntries() {
        source = PasswordModel.getInstance(this).getPasswords();
        byte [] key = Session.getInstance().getKey();

        List<PasswordEntry> matching = new ArrayList<PasswordEntry>();
        List<PasswordEntry> others = new ArrayList<PasswordEntry>();
        for (PasswordEntry entry : source) {
            if (site != null && key != null &&
                UrlMatch.matches(entry.decryptUrl(key), site)) {
                matching.add(entry);
            } else {
                others.add(entry);
            }
        }

        matchSet.clear();
        matchSet.addAll(matching);
        matches = matching.toArray(new PasswordEntry[0]);
        matching.addAll(others);
        all = matching.toArray(new PasswordEntry[0]);
        updateList();
    }

    /**
     * Show the matches alone while there are any, until "Show all entries"
     * or a search, which looks in all entries.
     */
    private void updateList() {
        boolean searching = filter != null && !filter.isEmpty();
        boolean onlyMatches = matches.length > 0 && !showAll && !searching;

        adapter = new PasswordAdapter(this, onlyMatches ? matches : all,
                                      displayUsername);
        adapter.setFilterString(searching ? filter : null);
        setListAdapter(adapter);
        showAllButton.setVisibility(onlyMatches ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onListItemClick(ListView l, View v, int position, long id) {
        super.onListItemClick(l, v, position, id);

        PasswordEntry entry = (PasswordEntry) adapter.getItem(position);
        if (matchSet.contains(entry)) {
            fill(entry);
        } else {
            confirmFill(entry);
        }
    }

    /**
     * Ask before filling an entry whose URL doesn't match the site, or into
     * an app.
     */
    private void confirmFill(final PasswordEntry entry) {
        String name = Utils.systemName(this, entry);
        String message = site != null ?
                getString(R.string.autofill_confirm_site, name, site) :
                getString(R.string.autofill_confirm_app, name, appName);

        AlertDialog dialog = new AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton(R.string.autofill_fill_button, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    fill(entry);
                }
            })
            .setNegativeButton(R.string.cancel, null)
            .create();
        // A dialog has its own window, without the FLAG_SECURE of the
        // activity
        dialog.getWindow().setFlags(LayoutParams.FLAG_SECURE, LayoutParams.FLAG_SECURE);
        dialog.show();
    }

    /**
     * Return the entry's login and password to the system, for the fields
     * the form has, and finish.
     */
    private void fill(PasswordEntry entry) {
        byte [] key = Session.getInstance().getKey();
        if (key == null) {
            finish();
            return;
        }

        String password = null;
        if (passwordId != null) {
            password = entry.decryptPassword(key);
            if (password == null) {
                Utils.alertDialog(this, getString(R.string.failure),
                                  getString(R.string.autofill_password_damaged));
                return;
            }
        }

        String login = loginId != null ? getLogin(entry) : null;
        if (login == null && password == null) {
            Utils.alertDialog(this, getString(R.string.failure),
                              getString(R.string.autofill_no_login));
            return;
        }

        Dataset.Builder dataset =
                new Dataset.Builder(PassdroidAutofillService.createPresentation(this));
        if (login != null) {
            dataset.setValue(loginId, AutofillValue.forText(login));
        }
        if (password != null) {
            dataset.setValue(passwordId, AutofillValue.forText(password));
        }

        Intent result = new Intent();
        result.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset.build());
        setResult(RESULT_OK, result);
        finish();
    }

    /**
     * @return the value of the login field: for an email field the entry's
     *         email, else its username; for any other its username, else
     *         its email. null if it has neither.
     */
    private String getLogin(PasswordEntry entry) {
        String first = email ? entry.getDecEmail() : entry.getDecUsername();
        String second = email ? entry.getDecUsername() : entry.getDecEmail();
        if (first != null && !first.isEmpty()) {
            return first;
        }
        return second != null && !second.isEmpty() ? second : null;
    }

    /**
     * @return the app's label and package, or the package alone if the
     *         label can't be read: Android 11 and later only let the app see
     *         apps with a launcher icon, see the <queries> in
     *         AndroidManifest.xml.
     */
    private String getAppName() {
        PackageManager pm = getPackageManager();
        try {
            ApplicationInfo info = pm.getApplicationInfo(packageName, 0);
            CharSequence label = pm.getApplicationLabel(info);
            if (label != null && label.length() > 0 &&
                !label.toString().equals(packageName)) {
                return getString(R.string.autofill_app_name, label, packageName);
            }
        } catch (PackageManager.NameNotFoundException ex) {
            // Not visible to the app
        }
        return packageName;
    }
}
