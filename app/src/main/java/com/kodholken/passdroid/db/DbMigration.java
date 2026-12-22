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

package com.kodholken.passdroid.db;

import com.kodholken.passdroid.BiometricUnlock;
import com.kodholken.passdroid.MasterKey;
import com.kodholken.passdroid.PasswordEntry;
import com.kodholken.passdroid.Session;
import com.kodholken.passdroid.ShortPasswordReminder;
import com.kodholken.passdroid.Utils;
import com.kodholken.passdroid.Version;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.SQLException;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;

public class DbMigration {
    /**
     * The version of the data in the database, how the entries are encrypted.
     * Increase it, and add the conversion to postLoginMigration(), when that
     * changes.
     *
     *   1  Passdroid 0.9: AES-ECB
     *   2  Passdroid 0.95 to 1.x: AES-CBC with a zero IV
     *   3  Passdroid 2.0 and later: AES-CBC with a random IV
     *
     * Versions before Passdroid++ 3.0 stored the version of the app instead,
     * and converted the entries when it crossed one of these versions. The
     * version name of the app is not used for anything but display anymore.
     */
    public static final int DATA_VERSION = 3;

    /**
     * Store the data version if the database has none: in a new database, or
     * in place of the app version that earlier versions stored. This does not
     * need the key, so it is done before the login.
     */
    public static void preLoginMigration(SystemData system) {
        if (system.hasDataVersion()) {
            return;
        }

        String appVersion = system.getLegacyVersion();
        system.setDataVersion(appVersion == null ? DATA_VERSION :
                              getLegacyDataVersion(appVersion));
    }

    /**
     * Convert the entries to the current data version, then fill the pins and
     * the tags they don't have yet, see fillEmptyValues(). This needs the key,
     * so it is done after the login, every time. If it fails, it is tried
     * again at the next login.
     */
    public static void postLoginMigration(Context context) {
        SystemData system = new SystemData(context);
        int dataVersion = system.getDataVersion();

        boolean result;
        if (dataVersion == 1) {
            // The entries are encrypted again with a random IV
            Utils.debug("Data version 1 to " + DATA_VERSION + " conversion: ECB -> CBC");
            result = ecb2cbcConversion(context);
        } else if (dataVersion == 2) {
            Utils.debug("Data version 2 to " + DATA_VERSION + " conversion: zero IV -> IV");
            result = zeroIvToIvConversion(context);
        } else {
            // The values are written in the current format, so not into the
            // entries of a data version this app doesn't know
            if (dataVersion == DATA_VERSION) {
                fillEmptyValues(context);
            }
            return;
        }

        if (result) {
            Utils.debug("Database converted successfully");
            system.setDataVersion(DATA_VERSION);
            fillEmptyValues(context);
        } else {
            Utils.error("Database conversion failed");
        }
    }

    /**
     * Write the encrypted value of an entry without them, "not pinned" and no
     * tags, into every entry that has no pin or no tags: those written before
     * the database had the column (schema 4 for the pin, 5 for the tags), and
     * not since. Every entry written since has both, see
     * PasswordEntry.encryptAll(), so without this a copy of the database
     * would show which entries those are. Each value has its own random IV,
     * and is only written where the entry still has none. A database without
     * such entries costs two queries.
     *
     * A failure, e.g. because the storage is full, is logged and leaves the
     * rest for the next login. It never stops the login: an entry without a
     * pin reads as not pinned, and one without the tags has none.
     */
    private static void fillEmptyValues(Context context) {
        SQLiteDatabase db = null;
        try {
            db = new PasswordData(context).getReadableDatabase();
            // Each on its own: a database that had schema 4 has the pins, but
            // not the tags
            fillEmptyValues(db, "pinned");
            fillEmptyValues(db, "tags");
        } catch (SQLException ex) {
            Utils.error("Failed to fill the empty pins and tags: " + ex.getMessage());
        } finally {
            if (db != null) {
                db.close();
            }
        }
    }

    /**
     * @param column the column to fill, "pinned" or "tags".
     */
    private static void fillEmptyValues(SQLiteDatabase db, String column) {
        long [] ids = getIdsWithout(db, column);
        if (ids.length == 0) {
            return;
        }

        byte [] key = Session.getInstance().getKey();
        if (key == null) {
            Utils.error("No key to fill the empty values with: " + column);
            return;
        }

        Utils.debug("Filling the empty values of " + ids.length + " entries: " + column);
        int filled = 0;
        ContentValues values = new ContentValues();
        db.beginTransaction();
        try {
            for (long id : ids) {
                String empty = column.equals("pinned") ?
                        PasswordEntry.encryptPinned(key, false) :
                        PasswordEntry.encryptNoTags(key);
                if (empty == null) {
                    Utils.error("Failed to encrypt an empty value: " + column);
                    break;
                }
                values.put(column, empty);
                filled += db.update("data", values, "id=? AND " + column + " IS NULL",
                                    new String [] { Long.toString(id) });
            }
            // Also keeps the values written before one failed to encrypt
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        Utils.debug("Filled " + filled + " empty values: " + column);
    }

    /**
     * @return the ids of the entries that have no value in a column.
     */
    private static long [] getIdsWithout(SQLiteDatabase db, String column) {
        Cursor cur = db.query("data", new String [] { "id" }, column + " IS NULL",
                              null, null, null, null);
        try {
            long [] ids = new long[cur.getCount()];
            for (int i = 0; cur.moveToNext(); i++) {
                ids[i] = cur.getLong(0);
            }
            return ids;
        } finally {
            cur.close();
        }
    }

    /**
     * @param appVersion version of the app that last used the database, as
     *                   stored by the versions before Passdroid++ 3.0.
     * @return the data version of the database.
     */
    static int getLegacyDataVersion(String appVersion) {
        Version version;
        try {
            version = Version.parse(appVersion);
        } catch (NumberFormatException ex) {
            // Only the versions before 2.0 stored the entries differently.
            // Converting entries that are already in the current format
            // would destroy them.
            Utils.error("Invalid app version in the database: " + appVersion);
            return DATA_VERSION;
        }

        if (version.compareTo(new Version(0, 9)) <= 0) {
            return 1;
        }
        if (version.compareTo(new Version(2, 0)) < 0) {
            return 2;
        }
        return 3;
    }

    /*
     * Since we have two SQLiteOpenHelper derived classes (PasswordData and
     * SystemData) that work on the same database (a vault's, see Vaults) all
     * update processing needs to be done in a common function since we do not 
     * know which class will trigger the update callback. I.e. the onUpgrade()
     * implementations should call this, and only this, method.
     */
    public static void handleDatabaseUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        Utils.debug("handleDatabaseUpgrade()");
        if (oldVersion < 2 && newVersion >= 2) {
            Utils.debug("Adding table comlums 'note' and 'url' due to version " +
                        "upgrade from " + oldVersion + " to " + newVersion);
            db.execSQL("ALTER TABLE data ADD COLUMN note TEXT");
            db.execSQL("ALTER TABLE data ADD COLUMN url TEXT");
        }

        // The data table is created later if it does not exist yet, see
        // PasswordData.verifyTable()
        if (oldVersion < 3 && newVersion >= 3 && hasTable(db, "data")) {
            Utils.debug("Adding table columns 'email', 'totp' and 'date' due " +
                        "to version upgrade from " + oldVersion + " to " +
                        newVersion);
            db.execSQL("ALTER TABLE data ADD COLUMN email TEXT");
            db.execSQL("ALTER TABLE data ADD COLUMN totp TEXT");
            db.execSQL("ALTER TABLE data ADD COLUMN date TEXT");
        }

        // The rows get their pins at the next login, see fillEmptyValues()
        if (oldVersion < 4 && newVersion >= 4 && hasTable(db, "data")) {
            Utils.debug("Adding table column 'pinned' due to version upgrade " +
                        "from " + oldVersion + " to " + newVersion);
            db.execSQL("ALTER TABLE data ADD COLUMN pinned TEXT");
        }

        // And their tags, in the same way
        if (oldVersion < 5 && newVersion >= 5 && hasTable(db, "data")) {
            Utils.debug("Adding table column 'tags' due to version upgrade " +
                        "from " + oldVersion + " to " + newVersion);
            db.execSQL("ALTER TABLE data ADD COLUMN tags TEXT");
        }
    }

    private static boolean hasTable(SQLiteDatabase db, String table) {
        Cursor cur = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                                 new String [] { table });
        try {
            return cur.moveToFirst();
        } finally {
            cur.close();
        }
    }

    private static boolean zeroIvToIvConversion(Context context) {
        boolean result = false;

        final String [] columns = { "id", "system", "username", "password" };
        PasswordData passwordData = new PasswordData(context);
        SQLiteDatabase db = passwordData.getReadableDatabase();
        try {
            db.beginTransaction();
            Cursor cur = db.query("data", columns, null, null, null, null,
                                  "id DESC");

            PasswordEntry password;
            ContentValues values = new ContentValues();
            while (cur.moveToNext()) {
                password = new PasswordEntry();
                password.setId(cur.getLong(0));
                password.setEncSystem(cur.getString(1));
                password.setEncUsername(cur.getString(2));
                password.setEncPassword(cur.getString(3));

                password.convertZeroIvToIv(Session.getInstance().getKey());

                values.put("system", password.getEncSystem());
                values.put("username", password.getEncUsername());
                values.put("password", password.getEncPassword());

                db.update("data", values, "id=" + password.getId(), null);
            }
            cur.close();
            db.setTransactionSuccessful();
            result = true;
        } catch (SQLiteException ex) {
            ex.printStackTrace();
        } finally {
            db.endTransaction();
            db.close();
        }

        return result;
    }

    public static boolean ecb2cbcConversion(Context context) {
        boolean result = false;

        final String [] columns = { "id", "system", "username", "password" };
        PasswordData passwordData = new PasswordData(context);
        SQLiteDatabase db = passwordData.getReadableDatabase();
        try {
            db.beginTransaction();
            Cursor cur = db.query("data", columns, null, null, null, null,
            "id DESC");

            PasswordEntry password;
            ContentValues values = new ContentValues();
            while (cur.moveToNext()) {
                password = new PasswordEntry();
                password.setId(cur.getLong(0));
                password.setEncSystem(cur.getString(1));
                password.setEncUsername(cur.getString(2));
                password.setEncPassword(cur.getString(3));

                password.convertEcbToCbc(Session.getInstance().getKey());

                values.put("system", password.getEncSystem());
                values.put("username", password.getEncUsername());
                values.put("password", password.getEncPassword());

                db.update("data", values, "id=" + password.getId(), null);
            }
            cur.close();
            db.setTransactionSuccessful();
            result = true;
        } catch (SQLiteException ex) {
            ex.printStackTrace();
        } finally {
            db.endTransaction();
            db.close();
        }

        return result;
    }

    /**
     * Re-encrypt all password entries with a new key and store the new master
     * key record. This is used both when the master password is changed and
     * when a database using the legacy key derivation is upgraded. Nothing is
     * changed unless all entries could be decrypted with the old key.
     *
     * @param oldKey    key the entries are currently encrypted with.
     * @param masterKey new key and the record to store in the database.
     * @return true on success.
     */
    public static boolean changeKey(Context context, byte [] oldKey, MasterKey masterKey) {
        SQLiteDatabase db = null;
        boolean result = false;

        byte [] newKey = masterKey.getKey();

        try {
            PasswordData passwordData = new PasswordData(context);

            db = passwordData.getReadableDatabase();
            db.beginTransaction();
            Cursor cur = db.query("data", PasswordData.COLUMNS, null, null, null, null, "id DESC");

            int i = 0;
            PasswordEntry [] passwords = new PasswordEntry[cur.getCount()];
            while (cur.moveToNext()) {
                passwords[i] = PasswordData.readEntry(cur);

                passwords[i].decryptAll(oldKey);
                if (!passwords[i].isDecrypted()) {
                    Utils.error("Failed to decrypt entry " + passwords[i].getId());
                    cur.close();
                    return false;
                }

                i++;
            }
            cur.close();

            for (i = 0; i < passwords.length; i++) {
                passwords[i].encryptAll(newKey);
                if (!passwords[i].isEncrypted()) {
                    // Rolled back below, the old key stays
                    throw new SQLiteException("Failed to encrypt entry " +
                                              passwords[i].getId());
                }
                db.update("data", PasswordData.getValues(passwords[i]),
                          "id=" + passwords[i].getId(), null);
            }

            ContentValues values = new ContentValues();
            values.put("value", masterKey.getRecord());
            String [] attrs = { "key" };
            db.update("system", values, "attribute=?", attrs);

            // The key stored for biometric unlock is the old key
            String [] biometricAttrs = { BiometricUnlock.DB_ATTRIBUTE };
            db.delete("system", "attribute=?", biometricAttrs);

            // The reminder about a short master password is on again,
            // stored with the new key, see ShortPasswordReminder
            String reminder = ShortPasswordReminder.encrypt(newKey, true);
            if (reminder == null) {
                // Rolled back below, the old key stays
                throw new SQLiteException("Failed to encrypt the reminder setting");
            }
            String [] reminderAttrs = { ShortPasswordReminder.ATTRIBUTE };
            db.delete("system", "attribute=?", reminderAttrs);
            ContentValues reminderValues = new ContentValues();
            reminderValues.put("attribute", ShortPasswordReminder.ATTRIBUTE);
            reminderValues.put("value", reminder);
            if (db.insert("system", null, reminderValues) == -1) {
                throw new SQLiteException("Failed to store the reminder setting");
            }

            db.setTransactionSuccessful();
            result = true;
        } catch (SQLiteException ex) {
            ex.printStackTrace();
        } finally {
            if (db != null) {
                db.endTransaction();
                db.close();
            }
        }

        return result;
    }
}
