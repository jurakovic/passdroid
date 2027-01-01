package com.kodholken.passdroid.db;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.kodholken.passdroid.BiometricUnlock;
import com.kodholken.passdroid.Constants;
import com.kodholken.passdroid.PasswordEntry;
import com.kodholken.passdroid.R;
import com.kodholken.passdroid.SettingsBackup;
import com.kodholken.passdroid.Utils;
import com.kodholken.passdroid.VaultShortcuts;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.SQLException;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.preference.PreferenceManager;
import android.text.SpannableStringBuilder;

/**
 * The vaults. Each is a database of its own, with its own master key record,
 * entries and settings stored in it, so everything that works on a database
 * works on a vault. The first is in Constants.DBNAME, the database of the
 * versions with one vault, the others in vault-<id>.db.
 *
 * One vault is current: the one the login screen opens, and the one that
 * SystemData and PasswordData open unless they are given another file. It
 * is stored in the settings, so it is the same after the process restarts.
 *
 * A vault's own settings, such as the view the list opens with, are stored
 * in its system table and exported with its entries, see getSettings().
 *
 * A vault can have a shortcut on the home screen, which shows its name and
 * opens the login screen on it, see VaultShortcuts. It follows a rename, and
 * a delete disables it.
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

    /** The longest name of a vault, in characters. */
    public static final int MAX_NAME_LENGTH = 50;

    /**
     * The attribute of a vault's system table with the view the list of
     * entries opens with after a login to it, START_VIEW_ENTRIES or
     * START_VIEW_CODES. It is stored in the clear, like the name.
     */
    public static final String START_VIEW_ATTRIBUTE = "start_view";
    /** The list opens with the entries, also in a vault without the attribute. */
    public static final String START_VIEW_ENTRIES = "entries";
    /** The list opens with the 2FA codes. */
    public static final String START_VIEW_CODES = "codes";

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
     * @return a name as it is stored, without the spaces around it, or null
     *         if nothing is left.
     */
    public static String cleanName(String name) {
        String trimmed = name == null ? "" : name.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * @param exceptId the vault that is renamed, or null for a new one.
     * @return true if a name is another vault's, ignoring case, so that the
     *         list of vaults can tell them apart.
     */
    public static boolean isNameTaken(Context context, List<Vault> vaults,
                                      String name, String exceptId) {
        for (Vault vault : vaults) {
            if (!vault.id.equals(exceptId) &&
                String.CASE_INSENSITIVE_ORDER.compare(vault.getName(context), name) == 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param next true for the vault after the given one, false for the one
     *             before it.
     * @return the id of the vault after or before a vault in a list of
     *         vaults, wrapping around at the ends, or null if the list has
     *         no other vault or doesn't have that one.
     */
    public static String neighbor(List<Vault> vaults, String id, boolean next) {
        int size = vaults.size();
        for (int i = 0; i < size; i++) {
            if (vaults.get(i).id.equals(id)) {
                return size > 1 ? vaults.get((i + (next ? 1 : size - 1)) % size).id : null;
            }
        }
        return null;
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

    /**
     * Create a vault, its database with the system table, the data version,
     * the name, the entries and the vault's settings of a backup if it is
     * restored into the vault, and the master key record. Without a backup,
     * the data table is created when PasswordModel is made for the vault, or
     * when an entry is copied into it, see addEntry(). The vault doesn't
     * become current.
     *
     * The record comes last, since it makes the database a vault, see
     * list(): so the vault appears with the backup's entries or not at all.
     *
     * @param keyRecord     the record of the new master key, see MasterKey.
     * @param encrypted     the entries of the backup encrypted with the new
     *                      key, see PasswordEntry.toEncrypted(), or null
     *                      without a backup.
     * @param vaultSettings the vault's settings in the backup by name, see
     *                      storeSettings(), or null without a backup and for
     *                      one that has none.
     * @return the id of the new vault.
     * @throws SQLException if the database can't be written. Nothing is
     *         left behind then.
     */
    public static String create(Context context, String name, String keyRecord,
                                PasswordEntry [] encrypted,
                                Map<String, String> vaultSettings) {
        String id;
        SecureRandom random = new SecureRandom();
        do {
            id = newId(random);
        } while (context.getDatabasePath(fileName(id)).exists());

        try {
            SystemData system = new SystemData(context, fileName(id));
            system.verifyTable();
            DbMigration.preLoginMigration(system);
            system.setAttribute(NAME_ATTRIBUTE, name);
            if (encrypted != null) {
                storeEntries(context, id, encrypted, vaultSettings);
            }
            // Last, since it makes the database a vault, see list()
            system.setKey(keyRecord);
        } catch (SQLException ex) {
            context.deleteDatabase(fileName(id));
            throw ex;
        }
        return id;
    }

    /**
     * Store the entries and the vault's settings of a backup in the database
     * of a new vault, in one transaction.
     *
     * @throws SQLException if the database can't be written.
     */
    private static void storeEntries(Context context, String id, PasswordEntry [] encrypted,
                                     Map<String, String> vaultSettings) {
        PasswordData data = new PasswordData(context, fileName(id));
        data.verifyTable();

        SQLiteDatabase db = data.getWritableDatabase();
        try {
            db.beginTransaction();
            try {
                for (PasswordEntry entry : encrypted) {
                    db.insertOrThrow("data", null, PasswordData.getValues(entry));
                }
                storeSettings(db, vaultSettings);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        } finally {
            db.close();
        }
    }

    /**
     * @return the name of a vault, or "Default" if it has none, see
     *         Vault.getName().
     */
    public static String getName(Context context, String id) {
        String name = new SystemData(context, fileName(id)).getAttribute(NAME_ATTRIBUTE);
        return new Vault(id, name).getName(context);
    }

    /**
     * Rename a vault, and its shortcut on the home screen, if it has one.
     *
     * @throws SQLException if the database can't be written.
     */
    public static void rename(Context context, String id, String name) {
        SystemData system = new SystemData(context, fileName(id));
        if (system.hasAttribute(NAME_ATTRIBUTE)) {
            system.updateAttribute(NAME_ATTRIBUTE, name);
        } else {
            system.setAttribute(NAME_ATTRIBUTE, name);
        }
        VaultShortcuts.rename(context, id, name);
    }

    /**
     * @param stored the value of the start view attribute, null if there is
     *               none.
     * @return the start view: the codes for exactly START_VIEW_CODES, the
     *         entries for anything else, e.g. no value or one changed by
     *         hand.
     */
    static String startView(String stored) {
        return START_VIEW_CODES.equals(stored) ? START_VIEW_CODES : START_VIEW_ENTRIES;
    }

    /**
     * @return the view the list opens with after a login to a vault,
     *         START_VIEW_ENTRIES or START_VIEW_CODES. The entries if the
     *         vault has none, or its database can't be read.
     */
    public static String getStartView(Context context, String id) {
        try {
            return startView(new SystemData(context, fileName(id))
                             .getAttribute(START_VIEW_ATTRIBUTE));
        } catch (SQLException ex) {
            Utils.debug("Start view not read: " + ex.getMessage());
            return START_VIEW_ENTRIES;
        }
    }

    /**
     * Store the view the list opens with after a login to a vault. It
     * applies from the next login.
     *
     * @param view START_VIEW_ENTRIES or START_VIEW_CODES; anything else
     *             stores the entries.
     * @throws SQLException if the database can't be written.
     */
    public static void setStartView(Context context, String id, String view) {
        SystemData system = new SystemData(context, fileName(id));
        if (system.hasAttribute(START_VIEW_ATTRIBUTE)) {
            system.updateAttribute(START_VIEW_ATTRIBUTE, startView(view));
        } else {
            system.setAttribute(START_VIEW_ATTRIBUTE, startView(view));
        }
    }

    /**
     * @return the settings of a vault that an export of it carries, by name,
     *         every one of them, see FileExporter.setVaultSettings(). For now
     *         only the start view. A setting added here goes into
     *         newSettings() and validSettings() too, and into
     *         describeChanges() with its title and labels, so that an import
     *         and a restore store it and show it.
     */
    public static Map<String, String> getSettings(Context context, String id) {
        Map<String, String> settings = new TreeMap<String, String>();
        settings.put(START_VIEW_ATTRIBUTE, getStartView(context, id));
        return settings;
    }

    /**
     * @return the settings of a new vault, which has stored none, as
     *         getSettings() gives them: the start view with the entries. A
     *         restore, always into a new vault, describes the changes of the
     *         backup against them, see describeChanges().
     */
    public static Map<String, String> newSettings() {
        Map<String, String> settings = new TreeMap<String, String>();
        settings.put(START_VIEW_ATTRIBUTE, startView(null));
        return settings;
    }

    /**
     * @param settings a vault's settings by name, e.g. those of an imported
     *                 file, see FileImporter.getVaultSettings(); null if
     *                 there are none.
     * @return the known settings with an allowed value: the start view with
     *         exactly START_VIEW_ENTRIES or START_VIEW_CODES. Any other name
     *         or value is left out.
     */
    static Map<String, String> validSettings(Map<String, String> settings) {
        Map<String, String> valid = new TreeMap<String, String>();
        if (settings == null) {
            return valid;
        }

        String startView = settings.get(START_VIEW_ATTRIBUTE);
        if (START_VIEW_ENTRIES.equals(startView) || START_VIEW_CODES.equals(startView)) {
            valid.put(START_VIEW_ATTRIBUTE, startView);
        }
        return valid;
    }

    /**
     * @param current  a vault's settings, see getSettings() and
     *                 newSettings().
     * @param imported the settings of an imported file, null if it has
     *                 none or the user chose not to set them.
     * @return the settings an import would store, see validSettings(), whose
     *         value differs from the current one, by name with the new value.
     *         So nothing is shown as a change that the import wouldn't make.
     */
    static Map<String, String> changes(Map<String, String> current,
                                       Map<String, String> imported) {
        Map<String, String> changes = new TreeMap<String, String>();
        for (Map.Entry<String, String> setting : validSettings(imported).entrySet()) {
            if (!setting.getValue().equals(current.get(setting.getKey()))) {
                changes.put(setting.getKey(), setting.getValue());
            }
        }
        return changes;
    }

    /**
     * Describe the changes an import's settings would make to a vault's, the
     * way SettingsBackup.describe() describes the app's, see
     * SettingsBackup.appendChange(). It writes nothing: the import screen
     * shows it before the import, and the messages after an import and
     * after a restore list it first, the import's from the settings read
     * before the file's were stored, and the restore's from those of a new
     * vault.
     *
     * @param current  the vault's settings, see getSettings(), or for a
     *                 restore newSettings().
     * @param imported the settings of the imported file, null if it has
     *                 none or the user chose not to set them.
     * @return styled text with the colors of the context's theme, empty if
     *         nothing would change.
     */
    public static CharSequence describeChanges(Context context, Map<String, String> current,
                                               Map<String, String> imported) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        // For now the start view is the only one
        String startView = changes(current, imported).get(START_VIEW_ATTRIBUTE);
        if (startView != null) {
            SettingsBackup.appendChange(context, text,
                                        context.getString(R.string.start_view_setting),
                                        startViewLabel(context, startView),
                                        startViewLabel(context,
                                                       current.get(START_VIEW_ATTRIBUTE)));
        }
        return text;
    }

    /**
     * @return how the settings screen shows a start view, or null for none.
     */
    private static String startViewLabel(Context context, String view) {
        List<String> values = Arrays.asList(context.getResources()
                                            .getStringArray(R.array.start_view_values));
        String [] labels = context.getResources().getStringArray(R.array.start_view_entries);
        int i = values.indexOf(view);
        return i >= 0 && i < labels.length ? labels[i] : view;
    }

    /**
     * Store a vault's settings, e.g. those of an imported file, into the
     * system table of its database, inside the caller's transaction. Only
     * the settings validSettings() takes are written, so that a file never
     * writes another attribute, such as the key record, whatever names it
     * has. The settings it doesn't take keep their values.
     *
     * @param db       the vault's database, open for writing.
     * @param settings the settings by name, null if there are none.
     * @throws SQLException if the database can't be written.
     */
    public static void storeSettings(SQLiteDatabase db, Map<String, String> settings) {
        for (Map.Entry<String, String> setting : validSettings(settings).entrySet()) {
            ContentValues values = new ContentValues();
            values.put("value", setting.getValue());
            if (db.update("system", values, "attribute=?",
                          new String [] { setting.getKey() }) == 0) {
                values.put("attribute", setting.getKey());
                db.insertOrThrow("system", null, values);
            }
        }
    }

    /**
     * Add an entry to a vault other than the current one, e.g. a copy of an
     * entry of the current vault. The vault's database is prepared as when
     * it is chosen on the login screen, and gets its data table if it has
     * none yet, as when PasswordModel is made for it.
     *
     * @param encrypted the entry encrypted with the vault's key, see
     *                  PasswordEntry.encryptedCopy().
     * @return false if nothing was written because the vault's entries are of
     *         an older data version: the conversion its next login runs
     *         would destroy an entry of the current one, see DbMigration.
     * @throws SQLException if the database can't be written.
     */
    public static boolean addEntry(Context context, String id, PasswordEntry encrypted) {
        SystemData system = new SystemData(context, fileName(id));
        system.verifyTable();
        DbMigration.preLoginMigration(system);
        if (system.getDataVersion() != DbMigration.DATA_VERSION) {
            return false;
        }

        PasswordData data = new PasswordData(context, fileName(id));
        data.verifyTable();
        data.insert(encrypted);
        return true;
    }

    /**
     * Delete a vault for good: its database and the Keystore key of its
     * fingerprint unlock. Its shortcut on the home screen, if it has one, is
     * disabled, since an app can't remove it. If it was the current vault,
     * another one becomes current, see checkCurrent(). Only while the user is
     * logged out.
     *
     * @return false if the database could not be deleted.
     */
    public static boolean delete(Context context, String id) {
        boolean deleted = context.deleteDatabase(fileName(id));
        if (deleted) {
            BiometricUnlock.deleteKey(keystoreAlias(id));
            VaultShortcuts.disable(context, id);
        }
        checkCurrent(context);
        return deleted;
    }

    /**
     * @return a random id: 64 bits in hex.
     */
    static String newId(SecureRandom random) {
        byte [] bytes = new byte[8];
        random.nextBytes(bytes);
        StringBuilder id = new StringBuilder();
        for (byte b : bytes) {
            id.append(Character.forDigit((b >> 4) & 0xf, 16))
              .append(Character.forDigit(b & 0xf, 16));
        }
        return id.toString();
    }

    private static String getStoredId(Context context) {
        String id = PreferenceManager.getDefaultSharedPreferences(context)
            .getString(PREFERENCE, DEFAULT_ID);
        return isId(id) ? id : DEFAULT_ID;
    }
}
