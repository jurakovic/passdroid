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
import java.util.Date;
import java.util.List;

import com.kodholken.passdroid.db.Vaults;

import android.annotation.SuppressLint;
import android.app.AlertDialog;

import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.AdapterView.OnItemLongClickListener;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

/**
 * The list of entries, with their 2FA codes as a second view.
 */
public class PasswordListActivity extends TimeoutListActivity
implements PasswordModelListener {
    // True if the user logged in with a master password that is shorter than
    // is required for new ones, see MasterKey.MIN_PASSWORD_LENGTH
    public static final String EXTRA_SHORT_PASSWORD = "short_password";
    // After a backup was restored on the welcome screen, or into a vault
    // added on the login screen: the number of entries, the settings it
    // changed, the vault's first, as the import's message lists them (if
    // any; styled text, a CharSequence, whose styles the intent keeps), and
    // the file if it isn't encrypted
    public static final String EXTRA_RESTORED = "restored";
    public static final String EXTRA_RESTORED_SETTINGS = "restored_settings";
    public static final String EXTRA_RESTORED_FILE = "restored_file";

    private static final int OPTION_MENU_ADD      = 1;
    private static final int OPTION_MENU_SETTINGS = 3;
    private static final int OPTION_MENU_ABOUT    = 4;
    private static final int OPTION_MENU_LOGOUT   = 6;
    private static final int OPTION_MENU_GENERATE = 7;
    private static final int OPTION_MENU_SEARCH   = 8;
    private static final int OPTION_MENU_VIEW     = 9;
    private static final int OPTION_MENU_STATISTICS = 10;

    private ListView list;
    private int listPosition;

    private TextView     emptyListHelp;

    private PasswordAdapter passwordAdapter = null;
    // The model the list listens to, null if it was finished at once
    private PasswordModel model;

    // The result of a restore and the reminder about a short master
    // password, while they are still to be shown or answered. A rotation
    // closes them without dismissing them, so they are shown again after
    // it, as is the offer of a draft, as long as the draft exists.
    private boolean restoreResultPending;
    private boolean reminderPending;
    private static final String STATE_RESTORE_RESULT = "restore_result_pending";
    private static final String STATE_REMINDER = "reminder_pending";

    // The text of the search, null while it is closed. A reload of the list
    // creates a new adapter, which gets it too.
    private String searchFilter = null;
    
    MenuItem searchMenuItem;

    // The 2FA codes view: the current codes of the entries that have a 2FA
    // secret, with a bar that shows how long they are valid, see showCodes().
    // The menu item switches between the views. The list opens with the
    // vault's start view, see Vaults.getStartView().
    private boolean codesShown;
    private static final String STATE_CODES = "codes_shown";
    private View entriesView;
    private View codesView;
    private ListView codesList;
    private TextView codesEmpty;
    private ProgressBar timeBar;
    // Only while the codes are shown, so that their decoded keys are only
    // kept then
    private TotpCodeAdapter codesAdapter;
    private MenuItem viewMenuItem;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private long checkedSecond;  // When the codes were last checked for a change

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            long period = TotpCodeAdapter.PERIOD * 1000L;
            timeBar.setProgress((int) (period - now % period));

            if (now / 1000 != checkedSecond && codesAdapter != null) {
                checkedSecond = now / 1000;
                codesAdapter.update(now);
            }

            handler.postDelayed(this, 50);
        }
    };

    public PasswordListActivity() {
        listPosition = 0;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // E.g. recreated after the process was killed, also when the user
        // has logged in again since
        if (isLoginOver()) {
            finish();
            return ;
        }

        setContentView(R.layout.password);

        list = (ListView) findViewById(android.R.id.list);
        initLongClickListener();
        initCodesView();

        // Make sure the password entries is loaded from the database
        Session.getInstance().setNeedReload(true);

        // Once after the login, and again after a rotation until answered
        if (savedInstanceState == null) {
            // The access to a restored file whose delete question wasn't
            // answered, e.g. because of a logout, isn't needed any more
            Uri restoredFile = getIntent().getParcelableExtra(EXTRA_RESTORED_FILE);
            Utils.releaseDocumentAccessExcept(this, restoredFile);

            restoreResultPending = getIntent().hasExtra(EXTRA_RESTORED);
            // Stored again after every login, for every vault
            boolean remind = ShortPasswordReminder.renew(this,
                                                         Session.getInstance().getKey());
            reminderPending = getIntent().getBooleanExtra(EXTRA_SHORT_PASSWORD, false) &&
                              remind;
            codesShown = startsWithCodes();
        } else {
            restoreResultPending = savedInstanceState.getBoolean(STATE_RESTORE_RESULT);
            reminderPending = savedInstanceState.getBoolean(STATE_REMINDER);
            codesShown = savedInstanceState.getBoolean(STATE_CODES);
        }
        applyView();
        showLoginDialogs();

        emptyListHelp = (TextView) findViewById(R.id.empty_list_help);
        
        getListView().setTextFilterEnabled(true);

        model = PasswordModel.getInstance(this);
        model.addListener(this);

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
    public void onResume() {
        super.onResume();

        // The activity finishes if its login is over
        if (isFinishing()) {
            return ;
        }

        if (Session.getInstance().needReload()) {
            loadPasswords();
            Session.getInstance().setNeedReload(false);
            list.setSelection(listPosition);
        } else {
            Utils.debug("Skipping loadPassword()");
        }

        // Entries may have been changed on the entry screen
        if (codesShown) {
            loadCodes();
            startTicker();
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(ticker);
        super.onPause();
    }
    
    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_RESTORE_RESULT, restoreResultPending);
        outState.putBoolean(STATE_REMINDER, reminderPending);
        outState.putBoolean(STATE_CODES, codesShown);
    }

    @Override
    protected void onDestroy() {
        // The model outlives the screen, which would otherwise be kept with
        // the decrypted entries of its list. It is the one it listens to:
        // a logout drops the model, and getInstance() would make a new one.
        if (model != null) {
            model.removeListener(this);
        }
        super.onDestroy();
    }

    @Override
    public boolean onSearchRequested() {
        searchMenuItem.expandActionView();
        return true;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        searchMenuItem = menu.add(Menu.NONE, OPTION_MENU_SEARCH, Menu.NONE, getString(R.string.options_search));
        
        searchMenuItem
        .setActionView(R.layout.collapsable_search)
        .setIcon(R.drawable.ic_menu_search)
        .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS | MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW);

        final EditText searchField = (EditText) searchMenuItem.getActionView().findViewById(R.id.search_field);
        final View searchClear = searchMenuItem.getActionView().findViewById(R.id.search_clear);

        // Empties the field and keeps the search open
        searchClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                searchField.setText("");
                searchField.requestFocus();
            }
        });

        searchField.addTextChangedListener(new TextWatcher() {
            @Override
            public void afterTextChanged(Editable arg0) {
                searchClear.setVisibility(arg0.length() > 0 ? View.VISIBLE : View.GONE);
                searchFilter = arg0.toString();
                if (passwordAdapter != null) {
                    passwordAdapter.setFilterString(searchFilter);
                    passwordAdapter.notifyDataSetChanged();
                }
                if (codesAdapter != null) {
                    codesAdapter.setFilterString(searchFilter);
                    codesAdapter.notifyDataSetChanged();
                }
            }

            @Override
            public void beforeTextChanged(CharSequence arg0, int arg1,
                    int arg2, int arg3) {
                // TODO Auto-generated method stub
                
            }

            @Override
            public void onTextChanged(CharSequence arg0, int arg1, int arg2,
                    int arg3) {
                // TODO Auto-generated method stub
                
            }    
        });

        searchMenuItem.setOnActionExpandListener(new MenuItem.OnActionExpandListener() {
            @Override
            public boolean onMenuItemActionExpand(MenuItem item) {
                searchFilter = "";
                searchField.post(new Runnable() {
                    @Override
                    public void run() {
                        searchField.setText("");
                        searchField.setFocusable(true);
                        searchField.setFocusableInTouchMode(true);
                        searchField.requestFocus();
                        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                        imm.showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT);
                    }
                });

                return true;
            }

            @Override
            public boolean onMenuItemActionCollapse(MenuItem item) {
                searchField.setFocusable(false);
                searchField.setFocusableInTouchMode(false);

                searchFilter = null;
                passwordAdapter.setFilterString(null);
                passwordAdapter.notifyDataSetChanged();
                if (codesAdapter != null) {
                    codesAdapter.setFilterString(null);
                    codesAdapter.notifyDataSetChanged();
                }

                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                imm.hideSoftInputFromWindow(searchField.getWindowToken(), InputMethodManager.HIDE_IMPLICIT_ONLY);

                return true;
            }
        });
        
        // Its icon and title are those of the other view, see updateViewMenuItem()
        viewMenuItem = menu.add(Menu.NONE, OPTION_MENU_VIEW, Menu.NONE,
                                getString(R.string.totp_list_title));
        viewMenuItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        updateViewMenuItem();

        menu.add(Menu.NONE, OPTION_MENU_ADD, Menu.NONE, getString(R.string.options_add))
        .setIcon(R.drawable.ic_menu_add);
        
        menu.add(Menu.NONE, OPTION_MENU_GENERATE, Menu.NONE,
                getString(R.string.options_generate_password))
        .setIcon(R.drawable.ic_menu_rotate);

        menu.add(Menu.NONE, OPTION_MENU_STATISTICS, Menu.NONE,
                getString(R.string.options_statistics));

        menu.add(Menu.NONE, OPTION_MENU_SETTINGS, Menu.NONE,
                getString(R.string.options_settings))
        .setIcon(R.drawable.ic_menu_preferences);

        menu.add(Menu.NONE, OPTION_MENU_ABOUT, Menu.NONE,
                getString(R.string.options_about))
        .setIcon(R.drawable.ic_menu_info_details);

        menu.add(Menu.NONE, OPTION_MENU_LOGOUT, Menu.NONE,
                getString(R.string.options_logout))
        .setIcon(R.drawable.ic_menu_close_clear_cancel);

        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        Intent i;

        switch (item.getItemId()) {
        case OPTION_MENU_ABOUT:
            i = new Intent(this, AboutActivity.class);
            startActivity(i);
            break;
        case OPTION_MENU_SETTINGS:
            startActivity(new Intent(this, SettingsActivity.class));
            rememberListPosition();
            break;
        case OPTION_MENU_ADD:
            startActivity(new Intent(this, AddActivity.class));
            rememberListPosition();
            break;
        case OPTION_MENU_VIEW:
            showCodes(!codesShown);
            break;
        case OPTION_MENU_STATISTICS:
            startActivity(new Intent(this, StatisticsActivity.class));
            rememberListPosition();
            break;
        case OPTION_MENU_GENERATE:
            Intent generateIntent = new Intent(this,
                    GeneratePasswordActivity.class);
            generateIntent.putExtra("displayPassword", 1);
            startActivity(generateIntent);
            break;
        case OPTION_MENU_LOGOUT:
            confirmLogout();
            break;
        default:
            return super.onOptionsItemSelected(item);
        }
        
        return true;
    }

    @Override
    protected void onListItemClick(ListView l, View v, int position, long id) {
        super.onListItemClick(l, v, position, id);

        //PasswordModel model = PasswordModel.getInstance(this);
        PasswordEntry entry = (PasswordEntry) passwordAdapter.getItem(position);

        Intent i = ShowActivity.createIntent(this, entry);

        rememberListPosition();

        i.setFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
        startActivity(i);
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

    /**
     * Close the search, else return to the vault's start view, else ask
     * whether to log out.
     */
    private void handleBack() {
        if (searchMenuItem != null && searchMenuItem.isActionViewExpanded()) {
            searchMenuItem.collapseActionView();
            return;
        }

        // Read again, since Settings or an import may have changed it
        boolean startsWithCodes = startsWithCodes();
        if (codesShown != startsWithCodes) {
            showCodes(startsWithCodes);
        } else {
            confirmLogout();
        }
    }

    /**
     * @return true if the current vault opens with its 2FA codes after a
     *         login, see Vaults.getStartView().
     */
    private boolean startsWithCodes() {
        return Vaults.START_VIEW_CODES.equals(
                Vaults.getStartView(this, Vaults.getCurrentId(this)));
    }

    /**
     * Keep the position of the entries, which a reload of the list returns
     * to. Only while they are shown: a hidden list isn't laid out, so after
     * a reload it has no position of its own until it is shown again.
     */
    private void rememberListPosition() {
        if (!codesShown) {
            listPosition = list.getFirstVisiblePosition();
        }
    }

    /**
     * Set up the 2FA codes view: a tap on a code copies it, a long press
     * opens its entry.
     */
    private void initCodesView() {
        entriesView = findViewById(R.id.entries_view);
        codesView = findViewById(R.id.codes_view);
        codesList = (ListView) findViewById(R.id.codes);
        codesEmpty = (TextView) findViewById(R.id.codes_empty);
        timeBar = (ProgressBar) findViewById(R.id.time_bar);
        timeBar.setMax(TotpCodeAdapter.PERIOD * 1000);

        codesList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view,
                                    int position, long id) {
                Totp totp = ((TotpCodeAdapter.Code) parent.getItemAtPosition(position)).totp;
                if (totp != null) {
                    Utils.copyTotpCode(PasswordListActivity.this, totp);
                }
            }
        });

        codesList.setOnItemLongClickListener(new OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view,
                                           int position, long id) {
                PasswordEntry entry =
                    ((TotpCodeAdapter.Code) parent.getItemAtPosition(position)).entry;
                startActivity(ShowActivity.createIntent(PasswordListActivity.this, entry));
                return true;
            }
        });
    }

    /**
     * Switch between the entries and their 2FA codes, and the subtitle with
     * them. The codes are loaded each time they are shown, and dropped with
     * their decoded keys when the entries are shown again.
     */
    private void showCodes(boolean show) {
        if (show == codesShown) {
            return;
        }

        rememberListPosition();
        codesShown = show;
        applyView();
        Utils.showVaultName(this, codesShown);

        if (show) {
            loadCodes();
            startTicker();
        } else {
            handler.removeCallbacks(ticker);
            codesList.setAdapter(null);
            codesAdapter = null;
        }
    }

    /**
     * Show the view of codesShown, and the menu item that switches to the
     * other one.
     */
    private void applyView() {
        entriesView.setVisibility(codesShown ? View.GONE : View.VISIBLE);
        codesView.setVisibility(codesShown ? View.VISIBLE : View.GONE);
        updateViewMenuItem();
    }

    /**
     * The clock in the entries, the list in the codes. Set on the item, not
     * with invalidateOptionsMenu(), which would make the search's action view
     * again and close it.
     */
    private void updateViewMenuItem() {
        if (viewMenuItem == null) {
            return;
        }

        if (codesShown) {
            viewMenuItem.setIcon(R.drawable.ic_menu_entries)
                        .setTitle(R.string.view_entries);
        } else {
            viewMenuItem.setIcon(R.drawable.ic_menu_totp)
                        .setTitle(R.string.totp_list_title);
        }
    }

    private void startTicker() {
        checkedSecond = 0;
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    /**
     * Set up a long click handler for the list view. The user will be presented
     * with an option to copy the password to clipboard.
     */
    private void initLongClickListener() {
        final Context context = this;

        list.setOnItemLongClickListener(new OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> a, View v,
                    int position, long id) {

                // Get the entry from the adapter since the list may be filtered
                final PasswordEntry entry =
                    (PasswordEntry) passwordAdapter.getItem(position);

                final AlertDialog alertDialog = new AlertDialog.Builder(context).create();
                alertDialog.setTitle("Copy to clipboard");
                alertDialog.setMessage("Copy the password to clipboard?");

                alertDialog.setButton(AlertDialog.BUTTON1, "Yes",
                        new DialogInterface.OnClickListener() { 
                    public void onClick(DialogInterface dialog, int which) {
                        Utils.copyPasswordToClipboard(context,
                                entry.decryptPassword(Session.getInstance().getKey()));
                    }
                });

                alertDialog.setButton(AlertDialog.BUTTON2, "No",
                        new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {}
                });

                alertDialog.show();

                return true;
            }
        });
    }

    /**
     * Show the next of the dialogs after a login: the result of a restore,
     * the offer of a draft, the reminder about a short master password.
     */
    private void showLoginDialogs() {
        if (isFinishing()) {
            return;
        }

        if (restoreResultPending) {
            showRestoreResult();
        } else if (EntryDraft.exists(this)) {
            // A list finds one only until the offer is answered: an editor
            // deletes the draft it stored when it is back in front
            offerDraft();
        } else {
            showReminderIfPending();
        }
    }

    private void showReminderIfPending() {
        if (reminderPending && !isFinishing()) {
            showShortPasswordReminder();
        }
    }

    /**
     * Report a backup that the setup screen restored before it opened this
     * list, see EXTRA_RESTORED, and offer to delete it if it isn't
     * encrypted, as the import does.
     */
    private void showRestoreResult() {
        final Runnable next = new Runnable() {
            @Override
            public void run() {
                restoreResultPending = false;
                showLoginDialogs();
            }
        };
        final DialogInterface.OnDismissListener nextOnDismiss = new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                next.run();
            }
        };

        final Uri file = getIntent().getParcelableExtra(EXTRA_RESTORED_FILE);
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
            .setTitle(R.string.success)
            .setMessage(describeRestore(this, getIntent().getIntExtra(EXTRA_RESTORED, 0),
                                        getIntent().getCharSequenceExtra(EXTRA_RESTORED_SETTINGS),
                                        file != null));
        if (file == null) {
            builder.setPositiveButton(R.string.ok, null)
                   .setOnDismissListener(nextOnDismiss);
        } else {
            builder.setCancelable(false)
                   .setPositiveButton(R.string.yes, new DialogInterface.OnClickListener() {
                       @Override
                       public void onClick(DialogInterface dialog, int which) {
                           boolean deleted = Utils.deleteDocument(PasswordListActivity.this, file);
                           Utils.releaseDocumentAccess(PasswordListActivity.this, file);
                           if (deleted) {
                               next.run();
                               return;
                           }
                           // Answered, also if a rotation closes the message
                           restoreResultPending = false;
                           new AlertDialog.Builder(PasswordListActivity.this)
                               .setTitle(R.string.failure)
                               .setMessage(R.string.restore_delete_failed)
                               .setPositiveButton(R.string.ok, null)
                               .setOnDismissListener(nextOnDismiss)
                               .show();
                       }
                   })
                   .setNegativeButton(R.string.no, new DialogInterface.OnClickListener() {
                       @Override
                       public void onClick(DialogInterface dialog, int which) {
                           Utils.releaseDocumentAccess(PasswordListActivity.this, file);
                           next.run();
                       }
                   });
        }
        builder.show();
    }

    /**
     * @param count     the number of entries restored.
     * @param settings  the settings the restore changed, see
     *                  EXTRA_RESTORED_SETTINGS; null or empty if none did.
     * @param askDelete whether to ask to delete the file, one in the clear.
     * @return the message about a restored backup, styled text. A vault added
     *         from the settings is reported with it too, by
     *         InitializeActivity itself.
     */
    static CharSequence describeRestore(Context context, int count, CharSequence settings,
                                        boolean askDelete) {
        CharSequence message = context.getResources().getQuantityString(
                R.plurals.restore_done, count, count);
        // Joined with TextUtils.concat(), which keeps the styles of the
        // settings, unlike joining strings
        if (!TextUtils.isEmpty(settings)) {
            message = TextUtils.concat(message, "\n\n",
                                       context.getString(R.string.import_settings_changed),
                                       "\n", settings);
        }
        if (askDelete) {
            message = TextUtils.concat(message, "\n\n",
                                       context.getString(R.string.restore_delete_question));
        }
        return message;
    }

    /**
     * Offer the unsaved changes kept at the last logout, see EntryDraft.
     */
    private void offerDraft() {
        final EntryDraft.Draft draft = EntryDraft.load(this, Session.getInstance().getKey());
        if (draft == null) {
            // E.g. stored with a legacy key that the login has replaced
            EntryDraft.delete(this);
            new AlertDialog.Builder(this)
                .setMessage(R.string.draft_lost)
                .setPositiveButton(R.string.ok, null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        showReminderIfPending();
                    }
                })
                .show();
            return;
        }

        final PasswordEntry entry = draft.entryId >= 0 ?
                PasswordModel.getInstance(this).getById(draft.entryId) : null;
        String name = draft.values.getDecSystem();
        if (name == null || name.trim().isEmpty()) {
            name = entry != null ? Utils.systemName(this, entry) :
                                   getString(R.string.draft_new_entry);
        }
        String time = DateField.format(this, DateField.toValue(new Date(draft.savedAt), true));

        new AlertDialog.Builder(this)
            .setTitle(R.string.draft_title)
            .setMessage(getString(R.string.draft_message, time, name))
            // Answered either way, so that an editor opened later doesn't
            // replace it unseen
            .setCancelable(false)
            .setPositiveButton(R.string.draft_continue, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    continueDraft(entry);
                    showReminderIfPending();
                }
            })
            .setNegativeButton(R.string.discard, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    EntryDraft.delete(PasswordListActivity.this);
                    showReminderIfPending();
                }
            })
            .show();
    }

    /**
     * Open the draft in the edit screen of its entry, or in the add screen
     * if it is of a new entry or its entry is gone.
     */
    private void continueDraft(PasswordEntry entry) {
        Intent intent;
        if (entry != null) {
            intent = new Intent(this, EditActivity.class);
            intent.putExtra(EditActivity.EXTRA_ID, entry.getId());
            intent.putExtra(EditActivity.EXTRA_DRAFT, true);
        } else {
            intent = new Intent(this, AddActivity.class);
            intent.putExtra(AddActivity.EXTRA_DRAFT, true);
        }
        startActivity(intent);
    }

    /**
     * Suggest changing a master password that is too short to be set now.
     * "Don't remind me" turns this off until the master password changes,
     * see ShortPasswordReminder.
     */
    private void showShortPasswordReminder() {
        new AlertDialog.Builder(this)
            .setTitle(R.string.master_password_short_title)
            .setMessage(getString(R.string.master_password_short_reminder,
                                  MasterKey.MIN_PASSWORD_LENGTH))
            .setPositiveButton(R.string.change, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    startActivity(new Intent(PasswordListActivity.this,
                                             ChangePasswordActivity.class));
                }
            })
            .setNegativeButton(R.string.later, null)
            .setNeutralButton(R.string.dont_remind, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    // If it can't be stored, the list reminds again after
                    // the next login
                    ShortPasswordReminder.set(PasswordListActivity.this,
                                              Session.getInstance().getKey(), false);
                }
            })
            .setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface dialog) {
                    // Answered; a rotation closes it without this
                    reminderPending = false;
                }
            })
            .show();
    }

    private void confirmLogout() {
        AlertDialog alertDialog = new AlertDialog.Builder(this).create();
        alertDialog.setTitle("Confirm logout");
        alertDialog.setMessage("Do you really want to log out?");

        alertDialog.setButton(AlertDialog.BUTTON1, "Yes",
                new DialogInterface.OnClickListener() { 
            public void onClick(DialogInterface dialog, int which) {
                Session.getInstance().logout();
                finish();
            }
        });

        alertDialog.setButton(AlertDialog.BUTTON2, "No",
                new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {}
        });

        alertDialog.show();
    }

    private void loadPasswords() {
        PasswordEntry [] entries =
            PasswordModel.getInstance(this).getPasswords();
        
        passwordAdapter = new PasswordAdapter(this, entries,
                                              PreferenceManager.getDefaultSharedPreferences(this).
                                              getBoolean("display_username", true)); 
        passwordAdapter.setFilterString(searchFilter);
        setListAdapter(passwordAdapter); 

        if (entries.length == 0) {
            emptyListHelp.setVisibility(View.VISIBLE);
            list.setVisibility(View.GONE);
        } else {
            emptyListHelp.setVisibility(View.GONE);
            list.setVisibility(View.VISIBLE);
        }

        // The name of the vault as the subtitle when there is more than one,
        // also after it was renamed, and "2FA codes" while they are shown.
        // Each reload of the list shows it, also one the model starts, e.g.
        // after an export loaded the entries.
        Utils.showVaultName(this, codesShown);
    }

    /**
     * Load the codes of the entries with a 2FA secret. The secrets are only
     * decrypted while the codes are shown, and only their code generators
     * are kept, with the code each row shows. A new adapter each time, as
     * for the entries, applies the font settings after a change in Settings.
     * A reload while the codes are shown, e.g. on return from an entry or
     * from Settings, keeps their place, which a new adapter would reset.
     */
    private void loadCodes() {
        // An adapter is only kept while the codes are shown, so without one
        // they are shown anew and start at the top
        boolean reload = codesAdapter != null;
        int position = 0;
        int top = 0;
        if (reload) {
            position = codesList.getFirstVisiblePosition();
            View first = codesList.getChildAt(0);
            top = first == null ? 0 : first.getTop() - codesList.getPaddingTop();
        }

        byte [] key = Session.getInstance().getKey();
        // The same setting as for the entries
        boolean showAccount = PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean("display_username", true);
        List<TotpCodeAdapter.Code> codes = new ArrayList<TotpCodeAdapter.Code>();
        for (PasswordEntry entry : PasswordModel.getInstance(this).getPasswords()) {
            String secret = entry.decryptTotp(key);
            if (secret != null && secret.length() > 0) {
                codes.add(new TotpCodeAdapter.Code(entry, Utils.systemName(this, entry),
                                                   Totp.parse(secret), showAccount));
            }
        }

        codesAdapter = new TotpCodeAdapter(this);
        codesAdapter.setFilterString(searchFilter);
        codesAdapter.setCodes(codes);
        codesList.setAdapter(codesAdapter);
        if (reload) {
            codesList.setSelectionFromTop(position, top);
        }
        codesEmpty.setVisibility(codes.isEmpty() ? View.VISIBLE : View.GONE);
        timeBar.setVisibility(codes.isEmpty() ? View.INVISIBLE : View.VISIBLE);
    }

    @Override
    public void onPasswordModelChange(PasswordModel model) {
        // The codes are loaded again in onResume()
        loadPasswords();
    }
}
