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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.kodholken.passdroid.db.PasswordData;
import com.kodholken.passdroid.db.Vaults;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.SQLException;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

public class PasswordModel {
    private static PasswordModel singleton = null;

    private boolean loaded;
    // The file of the vault's database, see Vaults
    private final String dbName;
    private PasswordData passwordData;
    private PasswordEntry [] passwords;
    private ArrayList<PasswordModelListener> listeners;

    private PasswordModel(Context context, String dbName) {
        this.dbName = dbName;
        passwordData = new PasswordData(context.getApplicationContext(), dbName);
        passwordData.verifyTable(); // Make sure data table exist
        loaded = false;
        listeners = new ArrayList<PasswordModelListener>();
    }

    /**
     * @return the model of the current vault: a new one if the current
     *         vault has changed since the last one was made, which only
     *         happens while the user is logged out.
     */
    public static PasswordModel getInstance(Context context) {
        String dbName = Vaults.getCurrentFile(context);
        if (singleton == null || !singleton.dbName.equals(dbName)) {
            singleton = new PasswordModel(context, dbName);
        }

        return singleton;
    }

    /**
     * Forget the decrypted entries when the user is logged out. The model is
     * dropped too, since it reads the database of one vault, and the next
     * login may be into another: a new one loads the entries after it.
     */
    public static void clear() {
        if (singleton != null) {
            singleton.passwords = null;
            singleton.loaded = false;
            singleton = null;
        }
    }

    public PasswordEntry[] getPasswords() {
        load();
        return passwords;
    }

    /**
     * @return the entry with an id, or null if there is none, e.g. because
     *         the user has been logged out.
     */
    public PasswordEntry getById(long id) {
        for (PasswordEntry entry : getPasswords()) {
            if (entry.getId() == id) {
                return entry;
            }
        }

        return null;
    }

    /**
     * @return copies of the entries with all fields decrypted, e.g. for an
     *         export, or to compare them with those to add or to give them
     *         2FA secrets. The model only keeps the fields that the list shows
     *         decrypted, see PasswordEntry.decryptListFields().
     */
    public PasswordEntry[] getDecryptedPasswords() {
        PasswordEntry [] entries = getPasswords();
        byte [] key = Session.getInstance().getKey();

        PasswordEntry [] copies = new PasswordEntry[entries.length];
        for (int i = 0; i < entries.length; i++) {
            copies[i] = entries[i].decryptedCopy(key);
        }

        return copies;
    }

    /**
     * Replace all entries, e.g. with those of an imported file, and store
     * the vault's settings in the file with them.
     *
     * @param vaultSettings the vault's settings in the file by name, see
     *                      Vaults.storeSettings(); null keeps the vault's.
     * @return false if nothing was stored.
     */
    public boolean setPasswords(PasswordEntry [] passwords,
                                Map<String, String> vaultSettings) {
        return storePasswords(passwords, new PasswordEntry[0], true, vaultSettings);
    }

    /**
     * Add entries to those of the vault, e.g. the ones of another password
     * manager's export, except those the vault already has, see findNew().
     *
     * @return the number of entries added, or -1 if nothing was stored.
     */
    public int addPasswords(PasswordEntry [] passwords) {
        PasswordEntry [] added = findNew(passwords, getDecryptedPasswords());
        return storePasswords(added, new PasswordEntry[0], false, null) ? added.length : -1;
    }

    /**
     * @param imported the decrypted entries of an authenticator app's export,
     *                 each with a 2FA secret.
     * @return what mergeTotp() would change now. Nothing is stored.
     */
    TotpMerge planTotpMerge(PasswordEntry [] imported) {
        return TotpMerge.plan(imported, getDecryptedPasswords());
    }

    /**
     * Bring the 2FA secrets of an authenticator app's export into the vault,
     * those of its own entries and new ones together, see TotpMerge.
     *
     * @param imported see planTotpMerge().
     * @return what changed, or null if nothing was stored.
     */
    TotpMerge mergeTotp(PasswordEntry [] imported) {
        TotpMerge merge = planTotpMerge(imported);
        return storePasswords(merge.added, merge.updated, false, null) ? merge : null;
    }

    /**
     * Find the entries the vault doesn't have, so that importing a file twice
     * adds its entries once. It has an entry if one of its own has the same
     * system, email, username, password, URL, 2FA secret and note, no value
     * being the same as an empty one. The pin, the tags and the date don't
     * count, since the user may change them after an import. Neither does a
     * damaged entry of the vault, which may differ in what didn't decrypt.
     *
     * @param passwords the decrypted entries to look for. Equal ones among
     *                  them are all found.
     * @param existing  the decrypted entries of the vault.
     */
    static PasswordEntry [] findNew(PasswordEntry [] passwords, PasswordEntry [] existing) {
        Set<List<String>> known = new HashSet<List<String>>();
        for (PasswordEntry entry : existing) {
            if (entry.isDecrypted()) {
                known.add(comparedValues(entry));
            }
        }

        List<PasswordEntry> result = new ArrayList<PasswordEntry>();
        for (PasswordEntry entry : passwords) {
            if (!known.contains(comparedValues(entry))) {
                result.add(entry);
            }
        }
        return result.toArray(new PasswordEntry[result.size()]);
    }

    private static List<String> comparedValues(PasswordEntry entry) {
        String [] values = {
            entry.getDecSystem(), entry.getDecEmail(), entry.getDecUsername(),
            entry.getDecPassword(), entry.getDecUrl(), entry.getDecTotp(),
            entry.getDecNote()
        };
        for (int i = 0; i < values.length; i++) {
            values[i] = values[i] != null ? values[i] : "";
        }
        return Arrays.asList(values);
    }

    /**
     * Store entries and the vault's settings together, or nothing.
     *
     * @param added   the decrypted entries to add.
     * @param updated the decrypted entries of the vault to write again, by
     *                their ids.
     * @param replace whether to delete the entries of the vault first; there
     *                is none to update then.
     * @return false if nothing was stored.
     */
    private boolean storePasswords(PasswordEntry [] added, PasswordEntry [] updated,
                                   boolean replace, Map<String, String> vaultSettings) {
        // The user has been logged out
        byte [] key = Session.getInstance().getKey();
        if (key == null) {
            return false;
        }

        boolean res = false;
        SQLiteDatabase db = passwordData.getWritableDatabase();

        db.beginTransaction();
        try {
            if (replace) {
                SQLiteStatement stmt = db.compileStatement("DELETE FROM data");
                stmt.execute();
            }
            for (PasswordEntry entry : added) {
                long id = db.insertOrThrow("data", null, encryptedValues(entry, key));
                entry.setId(id);
            }
            for (PasswordEntry entry : updated) {
                if (db.update("data", encryptedValues(entry, key),
                              "id=" + entry.getId(), null) != 1) {
                    throw new SQLException("Entry to update not found");
                }
            }
            // In the same transaction, so that the entries and the vault's
            // settings of a file are stored together or not at all
            Vaults.storeSettings(db, vaultSettings);
            db.setTransactionSuccessful();
            res = true;
        } catch (SQLException ex) {
            ex.printStackTrace();
        } finally {
            db.endTransaction();
        }
        db.close();

        if (res) {
            // Loaded again with only the fields the list shows decrypted
            this.passwords = null;
            loaded = false;
            notifyListeners();
        }

        return res;
    }

    /**
     * @return the values of an entry to write, encrypted.
     * @throws SQLException if the entry is too large to be loaded again, see
     *         PasswordEntry.isTooLarge(), or a value can't be encrypted, so
     *         that storePasswords() rolls back and the entries stay as they
     *         were.
     */
    private static ContentValues encryptedValues(PasswordEntry entry, byte [] key) {
        if (entry.isTooLarge()) {
            throw new SQLException("Entry too large");
        }

        entry.encryptAll(key);
        if (!entry.isEncrypted()) {
            throw new SQLException("Encryption failed");
        }
        return PasswordData.getValues(entry);
    }

    public void addListener(PasswordModelListener listener) {
        listeners.add(listener);
    }

    public void removeListener(PasswordModelListener listener) {
        listeners.remove(listener);
    }

    private void notifyListeners() {
        for (int i = 0; i < listeners.size(); i++) {
            listeners.get(i).onPasswordModelChange(this);
        }
    }

    private final void load() {
        // Nothing can be decrypted after a logout
        if (Session.getInstance().getKey() == null) {
            passwords = new PasswordEntry[0];
            loaded = false;
            return;
        }

        if (!loaded || Session.getInstance().needReload()) {
            Session.getInstance().setNeedReload(false);
            loadPasswords();
            loaded = true;
            notifyListeners();
        }
    }

    private void loadPasswords() {
        SQLiteDatabase db = passwordData.getReadableDatabase();
        Cursor cur = db.query("data", PasswordData.COLUMNS, null, null, null, null, "id DESC");

        int i = 0;
        passwords = new PasswordEntry[cur.getCount()];
        while (cur.moveToNext()) {
            passwords[i] = PasswordData.readEntry(cur);

            passwords[i].decryptListFields(Session.getInstance().getKey());

            i++;
        }
        cur.close();
        db.close();

        Arrays.sort(passwords, PasswordEntry.LIST_ORDER);
    }
}
