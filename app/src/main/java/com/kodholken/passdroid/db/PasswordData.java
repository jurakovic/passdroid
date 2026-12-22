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

import com.kodholken.passdroid.Constants;
import com.kodholken.passdroid.PasswordEntry;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.SQLException;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

public class PasswordData extends SQLiteOpenHelper {	
    /**
     * Columns of the data table in the order readEntry() expects them.
     */
    public static final String [] COLUMNS = {
        "id", "system", "username", "password", "note", "url", "email", "totp",
        "date", "pinned", "tags"
    };

    /**
     * Open the database of the current vault, see Vaults.
     */
    public PasswordData(Context ctx) {
        this(ctx, Vaults.getCurrentFile(ctx));
    }

    /**
     * @param dbName the file of a vault's database, see Vaults.fileName().
     */
    public PasswordData(Context ctx, String dbName) {
        super(ctx, dbName, null, Constants.DBVERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE data (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                   "system TEXT NOT NULL, username TEXT, password TEXT, note TEXT, url TEXT, " +
                   "email TEXT, totp TEXT, date TEXT, pinned TEXT, tags TEXT)");
    }

    /**
     * Read an entry from a cursor over COLUMNS. The values are not decrypted.
     */
    public static PasswordEntry readEntry(Cursor cur) {
        PasswordEntry entry = new PasswordEntry();
        entry.setId(cur.getLong(0));
        entry.setEncSystem(cur.getString(1));
        entry.setEncUsername(cur.getString(2));
        entry.setEncPassword(cur.getString(3));
        entry.setEncNote(cur.getString(4));
        entry.setEncUrl(cur.getString(5));
        entry.setEncEmail(cur.getString(6));
        entry.setEncTotp(cur.getString(7));
        entry.setEncDate(cur.getString(8));
        entry.setEncPinned(cur.getString(9));
        entry.setEncTags(cur.getString(10));
        return entry;
    }

    /**
     * The encrypted values of an entry to insert or update, without the id.
     */
    public static ContentValues getValues(PasswordEntry entry) {
        ContentValues values = new ContentValues();
        values.put("system",   entry.getEncSystem());
        values.put("username", entry.getEncUsername());
        values.put("password", entry.getEncPassword());
        values.put("note",     entry.getEncNote());
        values.put("url",      entry.getEncUrl());
        values.put("email",    entry.getEncEmail());
        values.put("totp",     entry.getEncTotp());
        values.put("date",     entry.getEncDate());
        values.put("pinned",   entry.getEncPinned());
        values.put("tags",     entry.getEncTags());
        return values;
    }

    /**
     * Insert an entry as a new row.
     *
     * @param entry the entry with its values encrypted, see getValues().
     * @return the id of the new row.
     * @throws SQLException if the database can't be written, e.g. because the
     *         storage is full.
     */
    public long insert(PasswordEntry entry) {
        SQLiteDatabase db = null;
        try {
            db = getWritableDatabase();
            return db.insertOrThrow("data", null, getValues(entry));
        } finally {
            if (db != null) {
                db.close();
            }
        }
    }

    /**
     * Write the pin of an entry, and nothing else.
     *
     * @param encPinned the encrypted value, see PasswordEntry.encryptPinned().
     * @return true if exactly one row was changed.
     * @throws SQLException if the database can't be written, e.g. because the
     *         storage is full.
     */
    public boolean setPinned(long id, String encPinned) {
        ContentValues values = new ContentValues();
        values.put("pinned", encPinned);

        SQLiteDatabase db = null;
        try {
            db = getWritableDatabase();
            return db.update("data", values, "id=" + id, null) == 1;
        } finally {
            if (db != null) {
                db.close();
            }
        }
    }
    
    /**
     * Do not perform any operations in this method except
     * DbMigration.handleDatabaseUpgrade(). @see DbMigration.handleDatabaseUpgrade()
     * for explanation.
     */
    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        DbMigration.handleDatabaseUpgrade(db, oldVersion, newVersion);
    }

    public void verifyTable() {
        SQLiteDatabase db = getReadableDatabase();
        try {
            db.rawQuery("SELECT * FROM data", null).close();
        } catch (SQLException ex) {
            onCreate(db);
        }
        db.close();
    }
}
