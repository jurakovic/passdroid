package com.kodholken.passdroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Locale;

import org.junit.Test;

public class TotpMergeTest {
    private static final String SECRET = "JBSWY3DPEHPK3PXP";
    private static final String OTHER_SECRET = "GEZDGNBVGY3TQOJQ";

    /** An entry of the vault. */
    private static PasswordEntry entry(String system, String username, String email,
                                       String totp) {
        PasswordEntry entry = new PasswordEntry();
        entry.setDecSystem(system);
        entry.setDecUsername(username);
        entry.setDecEmail(email);
        entry.setDecPassword("pw");
        entry.setDecTotp(totp);
        return entry;
    }

    /** An entry of an export, with its account in the field it belongs to. */
    private static PasswordEntry item(String system, String account, String totp) {
        boolean email = account.contains("@");
        PasswordEntry item = entry(system, email ? "" : account, email ? account : "", totp);
        item.setDecPassword("");
        item.setDecNote("");
        return item;
    }

    private static TotpMerge plan(PasswordEntry item, PasswordEntry ... existing) {
        return TotpMerge.plan(new PasswordEntry [] { item }, existing);
    }

    /** Check that an item gives its secret to the only entry of a vault. */
    private static void assertUpdated(PasswordEntry item, PasswordEntry existing) {
        TotpMerge merge = plan(item, existing);
        assertArrayEquals(new PasswordEntry [] { existing }, merge.updated);
        assertEquals(item.getDecTotp(), existing.getDecTotp());
        assertEquals(0, merge.added.length);
        assertEquals(0, merge.present);
    }

    /** Check that an item becomes a new entry, and the vault's stay. */
    private static void assertAdded(PasswordEntry item, PasswordEntry ... existing) {
        String [] secrets = new String[existing.length];
        for (int i = 0; i < existing.length; i++) {
            secrets[i] = existing[i].getDecTotp();
        }

        TotpMerge merge = plan(item, existing);
        assertArrayEquals(new PasswordEntry [] { item }, merge.added);
        assertEquals(0, merge.updated.length);
        assertEquals(0, merge.present);
        for (int i = 0; i < existing.length; i++) {
            assertEquals(secrets[i], existing[i].getDecTotp());
        }
    }

    private static void assertPresent(PasswordEntry item, PasswordEntry ... existing) {
        TotpMerge merge = plan(item, existing);
        assertEquals(1, merge.present);
        assertEquals(0, merge.updated.length);
        assertEquals(0, merge.added.length);
    }

    @Test
    public void entryOfTheAccountGetsTheSecret() {
        assertUpdated(item("GitHub", "alice", SECRET), entry("GitHub", "alice", "", ""));
        assertUpdated(item("GitHub", "alice@example.com", SECRET),
                      entry("GitHub", "alice", "alice@example.com", null));
        // The email in the field of the username, and the other way around
        assertUpdated(item("GitHub", "alice@example.com", SECRET),
                      entry("GitHub", "alice@example.com", null, " "));
        assertUpdated(item("GitHub", "alice", SECRET), entry("GitHub", "", "alice", ""));
        // The same in both fields is one entry
        assertUpdated(item("GitHub", "a@example.com", SECRET),
                      entry("GitHub", "a@example.com", "a@example.com", ""));
    }

    @Test
    public void caseAndSpacesAroundValuesDontCount() {
        Locale locale = Locale.getDefault();
        // Where "I" lower-cases to a dotless i
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            assertUpdated(item("github", "alice", SECRET), entry(" GITHUB ", "ALICE ", "", ""));
            assertUpdated(item("GITHUB ", " Alice@Example.com", SECRET),
                          entry("github", "", "alice@example.com", ""));
        } finally {
            Locale.setDefault(locale);
        }
    }

    @Test
    public void otherAccountsGetNoSecret() {
        assertAdded(item("GitHub", "alice", SECRET));
        assertAdded(item("GitHub", "alice", SECRET), entry("GitHub", "bob", "", ""));
        assertAdded(item("GitHub", "alice", SECRET), entry("github.com", "alice", "", ""));
        assertAdded(item("GitHub", "alice", SECRET), entry("Git Hub", "alice", "", ""));
    }

    @Test
    public void severalEntriesOfTheAccountGetNoSecret() {
        assertAdded(item("GitHub", "alice", SECRET),
                    entry("GitHub", "alice", "", ""), entry("GitHub", "", "alice", ""));
        // Also when only one of them has none
        assertAdded(item("GitHub", "alice", SECRET),
                    entry("GitHub", "alice", "", ""), entry("GitHub", "alice", "", OTHER_SECRET));
    }

    @Test
    public void secretIsNeverReplaced() {
        assertAdded(item("GitHub", "alice", SECRET), entry("GitHub", "alice", "", OTHER_SECRET));
        // Nor is what the user stored in its place
        assertAdded(item("GitHub", "alice", SECRET), entry("GitHub", "alice", "", "in the safe"));
    }

    @Test
    public void itemWithoutAnAccountNeedsAnEntryWithNone() {
        assertUpdated(item("GitHub", "", SECRET), entry("GitHub", "", null, ""));
        assertAdded(item("GitHub", "", SECRET), entry("GitHub", "alice", "", ""));
        assertAdded(item("GitHub", "", SECRET), entry("GitHub", "", "alice@example.com", ""));
        assertAdded(item("GitHub", "alice", SECRET), entry("GitHub", "", "", ""));
    }

    @Test
    public void secretOfAnyEntryIsPresent() {
        PasswordEntry item = item("GitHub", "alice", SECRET);
        assertPresent(item, entry("GitHub", "alice", "", SECRET));
        // Renamed, and with the entry of the account without a secret
        assertPresent(item, entry("Code", "bob", "", "jbsw y3dp ehpk 3pxp"),
                      entry("GitHub", "alice", "", ""));
        assertPresent(item, entry("Code", "", "", "otpauth://totp/x?secret=" + SECRET));
        assertPresent(item("GitHub", "alice", "otpauth://totp/a?secret=" + SECRET + "&digits=8"),
                      entry("Code", "", "", "otpauth://totp/b?digits=8&secret=" + SECRET));

        // Other codes
        assertAdded(item, entry("Code", "", "", "otpauth://totp/x?secret=" + SECRET + "&digits=8"));
    }

    @Test
    public void secretIsImportedOnce() {
        PasswordEntry existing = entry("GitHub", "alice", "", "");
        PasswordEntry mail = item("Mail", "alice", OTHER_SECRET);
        TotpMerge merge = TotpMerge.plan(new PasswordEntry [] {
            item("GitHub", "alice", SECRET), item("GitHub", "alice", SECRET),
            mail, item("Copy", "", OTHER_SECRET)
        }, new PasswordEntry [] { existing });
        assertArrayEquals(new PasswordEntry [] { existing }, merge.updated);
        assertArrayEquals(new PasswordEntry [] { mail }, merge.added);
        assertEquals(2, merge.present);

        // Again, with what the first import stored
        merge = TotpMerge.plan(new PasswordEntry [] {
            item("GitHub", "alice", SECRET), item("Mail", "alice", OTHER_SECRET)
        }, new PasswordEntry [] { existing, mail });
        assertEquals(0, merge.updated.length);
        assertEquals(0, merge.added.length);
        assertEquals(2, merge.present);
    }

    @Test
    public void entryGetsOneOfSeveralSecrets() {
        PasswordEntry existing = entry("GitHub", "alice", "", "");
        PasswordEntry second = item("GitHub", "alice", OTHER_SECRET);
        TotpMerge merge = TotpMerge.plan(
                new PasswordEntry [] { item("GitHub", "alice", SECRET), second },
                new PasswordEntry [] { existing });
        assertArrayEquals(new PasswordEntry [] { existing }, merge.updated);
        assertEquals(SECRET, existing.getDecTotp());
        assertArrayEquals(new PasswordEntry [] { second }, merge.added);
    }

    /** @return the note of an entry after it got a secret of an item. */
    private static String mergedNote(String note, String added) {
        PasswordEntry existing = entry("GitHub", "alice", "", "");
        existing.setDecNote(note);
        PasswordEntry item = item("GitHub", "alice", SECRET);
        item.setDecNote(added);
        assertUpdated(item, existing);
        return existing.getDecNote();
    }

    @Test
    public void noteIsAddedBelowTheEntrysOwn() {
        assertEquals("my note\ncodes: 1 2", mergedNote("my note", "codes: 1 2"));
        assertEquals("codes: 1 2", mergedNote("", "codes: 1 2"));
        assertEquals("codes: 1 2", mergedNote(null, "codes: 1 2"));
        assertEquals("my note", mergedNote("my note", ""));
        assertNull(mergedNote(null, " "));
        // Not a second time
        assertEquals("codes: 1 2\nmy note", mergedNote("codes: 1 2\nmy note", "codes: 1 2\n"));
    }

    @Test
    public void otherFieldsStay() {
        PasswordEntry existing = entry("GitHub", "Alice", "alice@example.com", "");
        existing.setId(7);
        existing.setDecUrl("https://github.com");
        existing.setDecDate("2026-10-25");
        existing.setDecTags("Work");
        existing.setPinned(false);

        PasswordEntry item = item("GITHUB", "alice", SECRET);
        item.setDecUrl("");
        item.setDecDate("");
        item.setDecTags("Codes");
        item.setPinned(true);
        assertUpdated(item, existing);

        assertEquals(7, existing.getId());
        assertEquals("GitHub", existing.getDecSystem());
        assertEquals("Alice", existing.getDecUsername());
        assertEquals("alice@example.com", existing.getDecEmail());
        assertEquals("pw", existing.getDecPassword());
        assertEquals("https://github.com", existing.getDecUrl());
        assertEquals("2026-10-25", existing.getDecDate());
        assertEquals("Work", existing.getDecTags());
        assertEquals(false, existing.isPinned());
    }

    @Test
    public void damagedEntryGetsNoSecret() {
        PasswordEntry damaged = entry("GitHub", "alice", "", "");
        damaged.setEncPassword("damaged");
        damaged.setDecPassword(null);
        assertAdded(item("GitHub", "alice", SECRET), damaged);

        // It doesn't stand in the way of an intact one
        PasswordEntry intact = entry("GitHub", "alice", "", "");
        assertArrayEquals(new PasswordEntry [] { intact },
                          plan(item("GitHub", "alice", SECRET), damaged, intact).updated);

        // A secret that did decrypt is in the vault
        damaged.setDecTotp(SECRET);
        assertPresent(item("GitHub", "alice", SECRET), damaged);
    }
}
