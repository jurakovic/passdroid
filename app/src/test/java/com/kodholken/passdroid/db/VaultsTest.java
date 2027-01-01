package com.kodholken.passdroid.db;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

import com.kodholken.passdroid.Constants;

/**
 * Tests for the vaults: their files, their Keystore keys, their ids and
 * names, the vault after and before another, and their settings.
 */
public class VaultsTest {
    private static final String ID = "0123456789abcdef";
    private static final String OTHER_ID = "fedcba9876543210";

    @Test
    public void theDefaultVaultIsTheDatabaseOfOneVault() {
        assertEquals("password.db", Constants.DBNAME);
        assertEquals(Constants.DBNAME, Vaults.fileName(Vaults.DEFAULT_ID));
        assertEquals(Vaults.DEFAULT_ID, Vaults.idOf(Constants.DBNAME));
    }

    @Test
    public void otherVaultsHaveFilesOfTheirOwn() {
        assertEquals("vault-" + ID + ".db", Vaults.fileName(ID));
        assertEquals(ID, Vaults.idOf("vault-" + ID + ".db"));
        assertEquals(ID, Vaults.idOf(Vaults.fileName(ID)));
    }

    @Test
    public void otherFilesAreNoVaults() {
        // Journals and the files of the write-ahead log
        assertNull(Vaults.idOf("password.db-journal"));
        assertNull(Vaults.idOf("password.db-wal"));
        assertNull(Vaults.idOf("password.db-shm"));
        assertNull(Vaults.idOf("vault-" + ID + ".db-journal"));
        assertNull(Vaults.idOf("vault-" + ID + ".db-wal"));

        // Other names
        assertNull(Vaults.idOf("other.db"));
        assertNull(Vaults.idOf("password"));
        assertNull(Vaults.idOf("Password.db"));
        assertNull(Vaults.idOf("vault-default.db"));
        assertNull(Vaults.idOf("vault-.db"));
        assertNull(Vaults.idOf("vault-0123456789ABCDEF.db"));
        assertNull(Vaults.idOf("vault-0123456789abcde.db"));
        assertNull(Vaults.idOf("vault-0123456789abcdef0.db"));
        assertNull(Vaults.idOf("vault-" + ID + ".sqlite"));
        assertNull(Vaults.idOf("x-vault-" + ID + ".db"));
        assertNull(Vaults.idOf("vault-../" + ID + ".db"));
        assertNull(Vaults.idOf(""));
        assertNull(Vaults.idOf(null));
    }

    @Test
    public void eachVaultHasAKeystoreKeyOfItsOwn() {
        // The key of the versions with one vault, so that fingerprint
        // unlock goes on working after an update
        assertEquals("passdroid_biometric_unlock", Vaults.keystoreAlias(Vaults.DEFAULT_ID));

        assertEquals("passdroid_biometric_unlock_" + ID, Vaults.keystoreAlias(ID));
        assertNotEquals(Vaults.keystoreAlias(ID), Vaults.keystoreAlias("fedcba9876543210"));
        assertNotEquals(Vaults.keystoreAlias(ID), Vaults.keystoreAlias(Vaults.DEFAULT_ID));
    }

    @Test
    public void newIdsAreRandomIdsOfVaults() {
        SecureRandom random = new SecureRandom();
        Set<String> ids = new HashSet<String>();
        for (int i = 0; i < 100; i++) {
            String id = Vaults.newId(random);
            assertTrue(id, Vaults.isId(id));
            assertEquals(id, Vaults.idOf(Vaults.fileName(id)));
            ids.add(id);
        }
        assertEquals(100, ids.size());
    }

    @Test
    public void namesAreStoredWithoutTheSpacesAround() {
        assertEquals("Work", Vaults.cleanName("Work"));
        assertEquals("Work stuff", Vaults.cleanName("  Work stuff \n"));
        assertNull(Vaults.cleanName(""));
        assertNull(Vaults.cleanName(" \t "));
        assertNull(Vaults.cleanName(null));
    }

    @Test
    public void withTwoVaultsEitherWayLeadsToTheOther() {
        List<Vaults.Vault> vaults = Arrays.asList(new Vaults.Vault(Vaults.DEFAULT_ID, null),
                                                  new Vaults.Vault(ID, "Work"));
        assertEquals(ID, Vaults.neighbor(vaults, Vaults.DEFAULT_ID, true));
        assertEquals(ID, Vaults.neighbor(vaults, Vaults.DEFAULT_ID, false));
        assertEquals(Vaults.DEFAULT_ID, Vaults.neighbor(vaults, ID, true));
        assertEquals(Vaults.DEFAULT_ID, Vaults.neighbor(vaults, ID, false));
    }

    @Test
    public void theNextAndThePreviousVaultWrapAroundAtTheEnds() {
        List<Vaults.Vault> vaults = Arrays.asList(new Vaults.Vault(Vaults.DEFAULT_ID, null),
                                                  new Vaults.Vault(ID, "Home"),
                                                  new Vaults.Vault(OTHER_ID, "Work"));
        assertEquals(ID, Vaults.neighbor(vaults, Vaults.DEFAULT_ID, true));
        assertEquals(OTHER_ID, Vaults.neighbor(vaults, ID, true));
        assertEquals(Vaults.DEFAULT_ID, Vaults.neighbor(vaults, OTHER_ID, true));

        assertEquals(OTHER_ID, Vaults.neighbor(vaults, Vaults.DEFAULT_ID, false));
        assertEquals(ID, Vaults.neighbor(vaults, OTHER_ID, false));
        assertEquals(Vaults.DEFAULT_ID, Vaults.neighbor(vaults, ID, false));
    }

    @Test
    public void noNeighborWithOneVaultOrForOneNotInTheList() {
        List<Vaults.Vault> one = Collections.singletonList(new Vaults.Vault(ID, null));
        assertNull(Vaults.neighbor(one, ID, true));
        assertNull(Vaults.neighbor(one, ID, false));

        List<Vaults.Vault> two = Arrays.asList(new Vaults.Vault(Vaults.DEFAULT_ID, null),
                                               new Vaults.Vault(ID, "Work"));
        assertNull(Vaults.neighbor(two, OTHER_ID, true));
        assertNull(Vaults.neighbor(two, OTHER_ID, false));
        assertNull(Vaults.neighbor(Collections.<Vaults.Vault>emptyList(), ID, true));
    }

    @Test
    public void idsOfVaults() {
        assertTrue(Vaults.isId(Vaults.DEFAULT_ID));
        assertTrue(Vaults.isId(ID));

        // E.g. a setting changed by hand: the default vault is current
        assertFalse(Vaults.isId(null));
        assertFalse(Vaults.isId(""));
        assertFalse(Vaults.isId("Default"));
        assertFalse(Vaults.isId("0123456789ABCDEF"));
        assertFalse(Vaults.isId("../password"));
    }

    @Test
    public void theStartViewIsTheCodesOnlyForTheirValue() {
        assertEquals(Vaults.START_VIEW_CODES, Vaults.startView("codes"));

        // No value, and values changed by hand
        String [] others = { "entries", null, "", "Codes", " codes", "list" };
        for (String other : others) {
            assertEquals(String.valueOf(other), Vaults.START_VIEW_ENTRIES,
                         Vaults.startView(other));
        }
    }

    @Test
    public void anImportTakesOnlyKnownVaultSettingsWithAllowedValues() {
        assertEquals(Collections.singletonMap(Vaults.START_VIEW_ATTRIBUTE, "codes"),
                     Vaults.validSettings(settings(Vaults.START_VIEW_ATTRIBUTE, "codes")));
        assertEquals(Collections.singletonMap(Vaults.START_VIEW_ATTRIBUTE, "entries"),
                     Vaults.validSettings(settings(Vaults.START_VIEW_ATTRIBUTE, "entries")));

        String [] invalid = { "Codes", "list", "", null };
        for (String value : invalid) {
            assertTrue(String.valueOf(value),
                       Vaults.validSettings(settings(Vaults.START_VIEW_ATTRIBUTE, value)).isEmpty());
        }

        // The other attributes of a vault's system table, whatever their
        // value, so that a file never writes over them
        String [] attributes = {
            "key", "biometric_key", "data_version", Vaults.NAME_ATTRIBUTE,
            "entry_draft", "short_password_reminder"
        };
        for (String name : attributes) {
            assertTrue(name, Vaults.validSettings(settings(name, "codes")).isEmpty());
            assertTrue(name, Vaults.validSettings(settings(name, "x")).isEmpty());

            Map<String, String> mixed = settings(name, "x");
            mixed.put(Vaults.START_VIEW_ATTRIBUTE, "codes");
            assertEquals(name, Collections.singletonMap(Vaults.START_VIEW_ATTRIBUTE, "codes"),
                         Vaults.validSettings(mixed));
        }

        // None, as for an import whose vault settings aren't to be set:
        // storeSettings() then writes nothing
        assertTrue(Vaults.validSettings(null).isEmpty());
        assertTrue(Vaults.validSettings(new HashMap<String, String>()).isEmpty());
    }

    @Test
    public void anImportShowsOnlyTheVaultSettingsItWouldChange() {
        Map<String, String> entries = settings(Vaults.START_VIEW_ATTRIBUTE, "entries");
        Map<String, String> codes = settings(Vaults.START_VIEW_ATTRIBUTE, "codes");
        assertEquals(codes, Vaults.changes(entries, codes));
        assertEquals(entries, Vaults.changes(codes, entries));

        // The same value, and values an import doesn't store
        assertTrue(Vaults.changes(entries, entries).isEmpty());
        String [] invalid = { "Codes", "", null };
        for (String value : invalid) {
            assertTrue(String.valueOf(value),
                       Vaults.changes(entries, settings(Vaults.START_VIEW_ATTRIBUTE, value))
                       .isEmpty());
        }

        // Other attributes of the vault, whatever their value, also next to
        // a changed start view, which is then the only change
        String [] attributes = { "key", Vaults.NAME_ATTRIBUTE };
        for (String name : attributes) {
            assertTrue(name, Vaults.changes(entries, settings(name, "codes")).isEmpty());
            assertTrue(name, Vaults.changes(entries, settings(name, "x")).isEmpty());

            Map<String, String> mixed = settings(name, "x");
            mixed.put(Vaults.START_VIEW_ATTRIBUTE, "codes");
            assertEquals(name, codes, Vaults.changes(entries, mixed));
        }

        // A file without the vault's settings, or an import whose vault
        // settings the user chose not to set
        assertTrue(Vaults.changes(entries, null).isEmpty());
    }

    @Test
    public void aRestoreShowsOnlyWhatDiffersFromANewVault() {
        Map<String, String> codes = settings(Vaults.START_VIEW_ATTRIBUTE, "codes");
        assertEquals(codes, Vaults.changes(Vaults.newSettings(), codes));

        // A backup of a vault that opens with its entries, as a new one, and
        // one without the vault's settings
        assertTrue(Vaults.changes(Vaults.newSettings(),
                                  settings(Vaults.START_VIEW_ATTRIBUTE, "entries")).isEmpty());
        assertTrue(Vaults.changes(Vaults.newSettings(), null).isEmpty());
    }

    private static Map<String, String> settings(String name, String value) {
        Map<String, String> settings = new HashMap<String, String>();
        settings.put(name, value);
        return settings;
    }
}
