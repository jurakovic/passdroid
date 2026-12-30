package com.kodholken.passdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;

import org.junit.Test;

public class EntryDraftTest {
    private static final byte [] KEY = key(1);
    private static final byte [] OTHER_KEY = key(2);

    private static byte [] key(int seed) {
        byte [] key = new byte[32];
        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) (seed * 31 + i);
        }
        return key;
    }

    private static PasswordEntry values() {
        PasswordEntry values = new PasswordEntry();
        values.setDecSystem("GitHub");
        values.setDecUsername("alice");
        values.setDecPassword("s3cret|with|bars");
        values.setDecNote("");
        values.setDecUrl("https://github.com");
        values.setDecEmail("alice@example.com");
        values.setDecTotp("JBSWY3DPEHPK3PXP");
        values.setDecDate(null);
        values.setDecTags("Work, bank");
        return values;
    }

    @Test
    public void encodeAndDecode() {
        PasswordEntry encrypted = new PasswordEntry();
        encrypted.setEncSystem("c3lzdGVt");
        encrypted.setEncUsername("");
        encrypted.setEncPassword("cGFzcw==");
        encrypted.setEncNote(null);
        encrypted.setEncUrl("dXJs");
        encrypted.setEncEmail(null);
        encrypted.setEncTotp("dG90cA==");
        encrypted.setEncDate("ZGF0ZQ==");
        encrypted.setEncTags("dGFncw==");

        for (long entryId : new long [] { -1, 42 }) {
            String value = EntryDraft.encode(encrypted, entryId, 1234567890123L);
            EntryDraft.Draft draft = EntryDraft.decode(value);

            assertNotNull(draft);
            assertEquals(entryId, draft.entryId);
            assertEquals(1234567890123L, draft.savedAt);
            assertEquals("c3lzdGVt", draft.values.getEncSystem());
            // An empty value is stored like a missing one
            assertNull(draft.values.getEncUsername());
            assertEquals("cGFzcw==", draft.values.getEncPassword());
            assertNull(draft.values.getEncNote());
            assertEquals("dXJs", draft.values.getEncUrl());
            assertNull(draft.values.getEncEmail());
            assertEquals("dG90cA==", draft.values.getEncTotp());
            assertEquals("ZGF0ZQ==", draft.values.getEncDate());
            assertEquals("dGFncw==", draft.values.getEncTags());
        }
    }

    @Test
    public void decodeRejectsOtherText() {
        assertNull(EntryDraft.decode(""));
        assertNull(EntryDraft.decode("v2|-1|0|a|b"));
        assertNull(EntryDraft.decode("v3" + fields(9)));
        assertNull(EntryDraft.decode("v2|x|0|||||||||"));
        // Nine fields in v2, and eight in v1, which had no tags
        assertNull(EntryDraft.decode("v2" + fields(8)));
        assertNull(EntryDraft.decode("v2" + fields(10)));
        assertNotNull(EntryDraft.decode("v2" + fields(9)));
        assertNull(EntryDraft.decode("v1" + fields(7)));
        assertNull(EntryDraft.decode("v1" + fields(9)));
        assertNotNull(EntryDraft.decode("v1" + fields(8)));
    }

    /**
     * @return a draft's text after the version, for a new entry with this
     *         many empty fields.
     */
    private static String fields(int count) {
        StringBuilder text = new StringBuilder("|-1|0");
        for (int i = 0; i < count; i++) {
            text.append('|');
        }
        return text.toString();
    }

    @Test
    public void decodesADraftOfTheVersionBeforeTheTags() {
        // Stored by a logout before an update of the app
        PasswordEntry values = values();
        values.setDecDate("2026-11-24T10:00");
        String value = EntryDraft.encrypt(KEY, values, 7, 1000);
        String v1 = "v1" + value.substring(2, value.lastIndexOf('|'));

        EntryDraft.Draft draft = EntryDraft.decrypt(v1, KEY);

        assertNotNull(draft);
        assertEquals(7, draft.entryId);
        assertEquals(1000, draft.savedAt);
        assertEquals("GitHub", draft.values.getDecSystem());
        assertEquals("s3cret|with|bars", draft.values.getDecPassword());
        assertEquals("2026-11-24T10:00", draft.values.getDecDate());
        assertNull(draft.values.getDecTags());
    }

    @Test
    public void encryptAndDecrypt() {
        PasswordEntry values = values();
        String value = EntryDraft.encrypt(KEY, values, 7, 1000);

        assertNotNull(value);
        assertTrue(value.startsWith("v2|7|1000|"));
        // Nothing is stored in the clear
        assertTrue(!value.contains("GitHub") && !value.contains("s3cret") &&
                   !value.contains("Work, bank"));

        EntryDraft.Draft draft = EntryDraft.decrypt(value, KEY);
        assertNotNull(draft);
        assertEquals(7, draft.entryId);
        assertEquals(1000, draft.savedAt);
        assertEquals("GitHub", draft.values.getDecSystem());
        assertEquals("alice", draft.values.getDecUsername());
        assertEquals("s3cret|with|bars", draft.values.getDecPassword());
        assertEquals("", draft.values.getDecNote());
        assertEquals("https://github.com", draft.values.getDecUrl());
        assertEquals("alice@example.com", draft.values.getDecEmail());
        assertEquals("JBSWY3DPEHPK3PXP", draft.values.getDecTotp());
        assertNull(draft.values.getDecDate());
        assertEquals("Work, bank", draft.values.getDecTags());

        // The values given are not changed
        assertNull(values.getEncPassword());
    }

    @Test
    public void otherKeyDoesNotDecrypt() {
        String value = EntryDraft.encrypt(KEY, values(), -1, 1000);

        assertNull(EntryDraft.decrypt(value, OTHER_KEY));
        assertNull(EntryDraft.decrypt(value, null));
    }

    @Test
    public void noKeyNoDraft() {
        assertNull(EntryDraft.encrypt(null, values(), -1, 1000));
    }

    @Test
    public void noDraftOfValuesTooLargeToLoad() {
        char [] note = new char[1500000];
        Arrays.fill(note, 'x');
        PasswordEntry values = values();
        values.setDecNote(new String(note));

        assertNull(EntryDraft.encrypt(KEY, values, -1, 1000));
    }

    @Test
    public void differ() {
        assertFalse(EntryDraft.differ(values(), values()));

        PasswordEntry changed = values();
        changed.setDecNote("PIN 1234");
        assertTrue(EntryDraft.differ(values(), changed));

        changed = values();
        changed.setDecDate("2026-11-24T10:00");
        assertTrue(EntryDraft.differ(values(), changed));

        changed = values();
        changed.setDecPassword("other");
        assertTrue(EntryDraft.differ(values(), changed));

        // As typed: not normalized, see Tags
        changed = values();
        changed.setDecTags("Work,bank");
        assertTrue(EntryDraft.differ(values(), changed));
    }
}
