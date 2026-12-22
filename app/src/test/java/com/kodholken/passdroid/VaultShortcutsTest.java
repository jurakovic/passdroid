package com.kodholken.passdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import com.kodholken.passdroid.VaultShortcuts.Action;
import com.kodholken.passdroid.db.Vaults;

import org.junit.Test;

public class VaultShortcutsTest {
    @Test
    public void goneVault() {
        // Never current, but the answer doesn't depend on it
        for (boolean current : new boolean [] { false, true }) {
            assertEquals(Action.GONE, VaultShortcuts.actionFor(true, false, current));
            assertEquals(Action.GONE, VaultShortcuts.actionFor(false, false, current));
        }
    }

    @Test
    public void loggedIntoTheVault() {
        assertEquals(Action.OPEN, VaultShortcuts.actionFor(true, true, true));
    }

    @Test
    public void loggedIntoAnotherVault() {
        assertEquals(Action.LOG_OUT_AND_SWITCH,
                     VaultShortcuts.actionFor(true, true, false));
    }

    @Test
    public void loggedOut() {
        assertEquals(Action.SWITCH, VaultShortcuts.actionFor(false, true, false));
        // Also for the current vault, so that the login screen opens afresh
        assertEquals(Action.SWITCH, VaultShortcuts.actionFor(false, true, true));
    }

    @Test
    public void everyVaultHasItsOwnId() {
        assertEquals("vault-default", VaultShortcuts.shortcutId(Vaults.DEFAULT_ID));
        assertEquals("vault-0123456789abcdef",
                     VaultShortcuts.shortcutId("0123456789abcdef"));
        assertNotEquals(VaultShortcuts.shortcutId("0123456789abcdef"),
                        VaultShortcuts.shortcutId("0123456789abcdee"));
    }
}
