package com.kodholken.passdroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PasswordModelTest {
    private static PasswordEntry createEntry() {
        PasswordEntry entry = new PasswordEntry();
        entry.setDecSystem("Mail");
        entry.setDecEmail("alice@example.com");
        entry.setDecUsername("alice");
        entry.setDecPassword("pw");
        entry.setDecUrl("https://example.com");
        entry.setDecTotp("JBSWY3DPEHPK3PXP");
        entry.setDecNote("note");
        entry.setDecDate("2026-10-25");
        entry.setDecTags("Work");
        return entry;
    }

    /** @return whether an entry is new to a vault with another one. */
    private static boolean isNew(PasswordEntry entry, PasswordEntry existing) {
        return PasswordModel.findNew(new PasswordEntry [] { entry },
                                     new PasswordEntry [] { existing }).length == 1;
    }

    @Test
    public void entryWithTheSameValuesIsKnown() {
        assertEquals(false, isNew(createEntry(), createEntry()));
    }

    @Test
    public void entryThatDiffersInAValueIsNew() {
        PasswordEntry [] entries = new PasswordEntry[7];
        for (int i = 0; i < entries.length; i++) {
            entries[i] = createEntry();
        }
        entries[0].setDecSystem("mail");
        entries[1].setDecEmail("bob@example.com");
        entries[2].setDecUsername("bob");
        entries[3].setDecPassword("PW");
        entries[4].setDecUrl("");
        entries[5].setDecTotp("GEZDGNBVGY3TQOJQ");
        entries[6].setDecNote("note ");

        assertArrayEquals(entries, PasswordModel.findNew(entries,
                                                         new PasswordEntry [] { createEntry() }));
    }

    @Test
    public void pinTagsAndDateAreNotCompared() {
        // What the user may have changed after an import
        PasswordEntry existing = createEntry();
        existing.setPinned(true);
        existing.setDecTags("Work, mail");
        existing.setDecDate(null);
        assertEquals(false, isNew(createEntry(), existing));
    }

    @Test
    public void noValueIsTheSameAsAnEmptyOne() {
        // An entry stored before the email, the 2FA secret etc. existed
        PasswordEntry existing = new PasswordEntry();
        existing.setDecSystem("Mail");
        existing.setDecUsername("alice");
        existing.setDecPassword("pw");

        PasswordEntry entry = createEntry();
        entry.setDecEmail("");
        entry.setDecUrl("");
        entry.setDecTotp("");
        entry.setDecNote("");
        assertEquals(false, isNew(entry, existing));
    }

    @Test
    public void damagedEntryIsNeverTheSame() {
        PasswordEntry existing = createEntry();
        existing.setEncNote("damaged");
        existing.setDecNote(null);
        PasswordEntry entry = createEntry();
        entry.setDecNote("");
        assertEquals(true, isNew(entry, existing));
    }

    @Test
    public void equalNewEntriesAreAllNew() {
        PasswordEntry known = createEntry();
        PasswordEntry first = createEntry();
        first.setDecSystem("Shop");
        PasswordEntry second = createEntry();
        second.setDecSystem("Shop");

        // In their order
        assertArrayEquals(new PasswordEntry [] { first, second },
                          PasswordModel.findNew(new PasswordEntry [] { first, known, second },
                                                new PasswordEntry [] { createEntry() }));
        assertEquals(0, PasswordModel.findNew(new PasswordEntry[0],
                                              new PasswordEntry [] { createEntry() }).length);
    }
}
