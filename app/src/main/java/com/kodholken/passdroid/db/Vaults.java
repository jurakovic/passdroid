package com.kodholken.passdroid.db;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.kodholken.passdroid.Constants;
import com.kodholken.passdroid.R;
import com.kodholken.passdroid.Utils;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.preference.PreferenceManager;

/**
 * The vaults. Each is a database of its own, with its own master key record,
 * entries and settings stored in it, so everything that works on a database
 * works on a vault. The first is in Constants.DBNAME, the database of the
 * versions with one vault, the others in vault-<id>.db.
 *
 * One vault is current: the one the login screen opens, and the one that
 * SystemData and PasswordData open unless they are given another file. It
 * is stored in the settings, so it is the same after the process restarts.
 */
public class Vaults {
    /** The id of the vault in Constants.DBNAME. */
    public static final String DEFAULT_ID = "default";

    /**
     * The setting with the id of the current vault, in the default
     * SharedPreferences. It is not exported, see SettingsBackup.
     */
    public static final String PREFERENCE = "current_vault";

    /** The attribute of a vault's system table with its name. */
    public static final String NAME_ATTRIBUTE = "vault_name";

    // The Keystore key of fingerprint unlock in the versions with one vault
    private static final String BIOMETRIC_KEY_ALIAS = "passdroid_biometric_unlock";

    // The file of a vault other than the default one: a random id of 64
    // bits in hex
    private static final Pattern FILE = Pattern.compile("vault-([0-9a-f]{16})\\.db");
    private static final Pattern ID = Pattern.compile("[0-9a-f]{16}");

    public static class Vault {
        public final String id;
        // null if the vault has none
        private final String name;

        Vault(String id, String name) {
            this.id = id;
            this.name = name;
        }

        /**
         * @return the name of the vault, or "Default" if it has none, as the
         *         default vault has until it is named.
         */
        public String getName(Context context) {
            return name != null ? name : context.getString(R.string.vault_default_name);
        }
    }

    /**
     * @return the file of a vault's database.
     */
    public static String fileName(String id) {
        return DEFAULT_ID.equals(id) ? Constants.DBNAME : "vault-" + id + ".db";
    }

    /**
     * @return the id of the vault whose database a file is, or null if it
     *         can't be one, e.g. a journal.
     */
    public static String idOf(String fileName) {
        if (Constants.DBNAME.equals(fileName)) {
            return DEFAULT_ID;
        }

        Matcher matcher = FILE.matcher(fileName == null ? "" : fileName);
        return matcher.matches() ? matcher.group(1) : null;
    }

    /**
     * @return the alias of the Keystore key of a vault's fingerprint unlock,
     *         see BiometricUnlock. The default vault keeps the one of the
     *         versions with one vault, so that fingerprint unlock goes on
     *         working after an update.
     */
    public static String keystoreAlias(String id) {
        return DEFAULT_ID.equals(id) ? BIOMETRIC_KEY_ALIAS : BIOMETRIC_KEY_ALIAS + "_" + id;
    }

    /**
     * @return true if a text is the id of a vault, the default one's or a
     *         random one.
     */
    static boolean isId(String id) {
        return DEFAULT_ID.equals(id) || (id != null && ID.matcher(id).matches());
    }

    /**
     * @return the vaults, sorted by name: the databases that have a master
     *         key record. Other files, e.g. journals, and databases without a
     *         record, e.g. the empty one the first start creates before the
     *         setup, aren't vaults.
     */
    public static List<Vault> list(Context context) {
        final List<Vault> vaults = new ArrayList<Vault>();
        for (String file : context.databaseList()) {
            String id = idOf(file);
            if (id != null) {
                Vault vault = read(context, id);
                if (vault != null) {
                    vaults.add(vault);
                }
            }
        }

        final Context appContext = context.getApplicationContext();
        Collections.sort(vaults, new Comparator<Vault>() {
            @Override
            public int compare(Vault a, Vault b) {
                // Without a locale, as the entries are sorted
                int names = String.CASE_INSENSITIVE_ORDER.compare(a.getName(appContext),
                                                                  b.getName(appContext));
                return names != 0 ? names : a.id.compareTo(b.id);
            }
        });
        return vaults;
    }

    /**
     * Read a vault's name, without creating or upgrading its database, as
     * SystemData would.
     *
     * @return the vault, or null if the database has no master key record.
     */
    private static Vault read(Context context, String id) {
        SQLiteDatabase db = null;
        Cursor cur = null;
        try {
            db = SQLiteDatabase.openDatabase(
                    context.getDatabasePath(fileName(id)).getPath(), null,
                    SQLiteDatabase.OPEN_READWRITE);
            cur = db.rawQuery("SELECT attribute, value FROM system WHERE attribute IN (?, ?)",
                              new String [] { "key", NAME_ATTRIBUTE });
            boolean hasKey = false;
            String name = null;
            while (cur.moveToNext()) {
                if ("key".equals(cur.getString(0))) {
                    hasKey = true;
                } else {
                    name = cur.getString(1);
                }
            }
            return hasKey ? new Vault(id, name) : null;
        } catch (SQLiteException ex) {
            // E.g. a database without the system table
            Utils.debug("Not a vault: " + fileName(id) + ": " + ex.getMessage());
            return null;
        } finally {
            if (cur != null) {
                cur.close();
            }
            if (db != null) {
                db.close();
            }
        }
    }

    /**
     * @return the id of the current vault. If its database is gone, e.g.
     *         because it was deleted, another vault becomes current first,
     *         see checkCurrent().
     */
    public static String getCurrentId(Context context) {
        String id = getStoredId(context);
        if (!context.getDatabasePath(fileName(id)).exists()) {
            checkCurrent(context);
            id = getStoredId(context);
        }
        return id;
    }

    /**
     * @return the file of the current vault's database.
     */
    public static String getCurrentFile(Context context) {
        return fileName(getCurrentId(context));
    }

    /**
     * Make a vault the current one. Only while the user is logged out, since
     * the session and the loaded entries are those of one vault.
     */
    public static void setCurrent(Context context, String id) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(PREFERENCE, id).apply();
    }

    /**
     * Make sure the current vault is one of the vaults: if it isn't, e.g.
     * because its database is gone, the first vault becomes current, or with
     * none the default vault, whose database a setup creates.
     *
     * @return the vaults, see list().
     */
    public static List<Vault> checkCurrent(Context context) {
        List<Vault> vaults = list(context);
        String current = getStoredId(context);
        for (Vault vault : vaults) {
            if (vault.id.equals(current)) {
                return vaults;
            }
        }

        String id = vaults.isEmpty() ? DEFAULT_ID : vaults.get(0).id;
        if (!id.equals(current)) {
            setCurrent(context, id);
        }
        return vaults;
    }

    private static String getStoredId(Context context) {
        String id = PreferenceManager.getDefaultSharedPreferences(context)
            .getString(PREFERENCE, DEFAULT_ID);
        return isId(id) ? id : DEFAULT_ID;
    }
}
