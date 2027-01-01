package com.kodholken.passdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.Provider;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.junit.Test;

/**
 * The entries were encrypted with the Bouncy Castle provider before, the
 * default provider must read them and write the same format.
 */
public class PasswordEntryTest {
    private static final Provider BC = new BouncyCastleProvider();

    private static byte [] randomBytes(int length) {
        byte [] bytes = new byte[length];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    /**
     * Encrypt like earlier versions: the IV followed by the encrypted text.
     */
    private static String encryptWithBouncyCastle(byte [] key, String clear) throws Exception {
        byte [] iv = randomBytes(16);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS7Padding", BC);
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new IvParameterSpec(iv));
        byte [] encrypted = cipher.doFinal(clear.getBytes(StandardCharsets.UTF_8));

        byte [] complete = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, complete, 0, iv.length);
        System.arraycopy(encrypted, 0, complete, iv.length, encrypted.length);
        return Base64.encode(complete);
    }

    private static String decryptWithBouncyCastle(byte [] key, String encrypted) throws Exception {
        byte [] complete = Base64.decode(encrypted);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS7Padding", BC);
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new IvParameterSpec(complete, 0, 16));
        return new String(cipher.doFinal(complete, 16, complete.length - 16),
                          StandardCharsets.UTF_8);
    }

    private static String repeat(String text, int count) {
        StringBuilder result = new StringBuilder(text.length() * count);
        for (int i = 0; i < count; i++) {
            result.append(text);
        }
        return result.toString();
    }

    // Lengths around the block size, where the padding differs
    private static final String [] VALUES = {
        "", "a", "fifteen chars..", "sixteen chars...", "seventeen chars..",
        "åäö € 😀", "a much longer value that spans several blocks of AES"
    };

    @Test
    public void readsEntriesEncryptedWithBouncyCastle() throws Exception {
        byte [] key = randomBytes(32);

        for (String value : VALUES) {
            PasswordEntry entry = new PasswordEntry();
            entry.setEncSystem(encryptWithBouncyCastle(key, "system " + value));
            entry.setEncUsername(encryptWithBouncyCastle(key, value));
            entry.setEncPassword(encryptWithBouncyCastle(key, value + "!"));

            entry.decryptAll(key);

            assertEquals("system " + value, entry.getDecSystem());
            assertEquals(value, entry.getDecUsername());
            assertEquals(value + "!", entry.getDecPassword());
        }
    }

    @Test
    public void writesEntriesBouncyCastleReads() throws Exception {
        byte [] key = randomBytes(32);

        for (String value : VALUES) {
            PasswordEntry entry = new PasswordEntry();
            entry.setDecSystem("system " + value);
            entry.setDecUsername(value);
            entry.setDecPassword(value + "!");

            entry.encryptAll(key);

            assertEquals("system " + value, decryptWithBouncyCastle(key, entry.getEncSystem()));
            assertEquals(value, decryptWithBouncyCastle(key, entry.getEncUsername()));
            assertEquals(value + "!", decryptWithBouncyCastle(key, entry.getEncPassword()));
        }
    }

    @Test
    public void convertsZeroIvEntriesEncryptedWithBouncyCastle() throws Exception {
        // Passdroid 1.x: a zero IV and two random bytes before the text
        byte [] key = randomBytes(32);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS7Padding", BC);
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new IvParameterSpec(new byte[16]));
        cipher.update(randomBytes(2));
        String old = Base64.encode(cipher.doFinal("secret".getBytes(StandardCharsets.UTF_8)));

        PasswordEntry entry = new PasswordEntry();
        entry.setEncSystem(old);
        entry.setEncUsername(old);
        entry.setEncPassword(old);
        entry.convertZeroIvToIv(key);
        entry.decryptAll(key);

        assertEquals("secret", entry.getDecPassword());
    }

    @Test
    public void convertsEcbEntriesEncryptedWithBouncyCastle() throws Exception {
        // The first versions: ECB and two random bytes before the text
        byte [] key = randomBytes(32);
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS7Padding", BC);
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        cipher.update(randomBytes(2));
        String old = Base64.encode(cipher.doFinal("secret".getBytes(StandardCharsets.UTF_8)));

        PasswordEntry entry = new PasswordEntry();
        entry.setEncSystem(old);
        entry.setEncUsername(old);
        entry.setEncPassword(old);
        entry.convertEcbToCbc(key);
        entry.decryptAll(key);

        assertEquals("secret", entry.getDecPassword());
    }

    @Test
    public void encryptedLengthIsThatOfTheEncryptedValues() {
        byte [] key = randomBytes(32);

        // Characters of 1, 2, 3 and 4 bytes in UTF-8
        for (String character : new String [] { "a", "å", "€", "😀" }) {
            for (int count = 0; count <= 70; count++) {
                String value = repeat(character, count);
                PasswordEntry entry = new PasswordEntry();
                entry.setDecSystem("Mail");
                entry.setDecUsername("a" + value);
                entry.setDecPassword(value);
                entry.setDecTags(value + "ab");
                assertEncryptedLength(entry, key);

                // The fields that can be null
                entry.setDecNote(value + "abc");
                entry.setDecUrl("");
                entry.setDecEmail(value);
                entry.setDecTotp(value + value);
                entry.setDecDate("2026-10-25T14:30");
                assertEncryptedLength(entry, key);
            }
        }
    }

    private static void assertEncryptedLength(PasswordEntry entry, byte [] key) {
        entry.encryptAll(key);
        assertTrue(entry.isEncrypted());

        // All but the pin
        String [] fields = {
            entry.getEncSystem(), entry.getEncUsername(), entry.getEncPassword(),
            entry.getEncNote(), entry.getEncUrl(), entry.getEncEmail(),
            entry.getEncTotp(), entry.getEncDate(), entry.getEncTags()
        };
        int length = 0;
        for (String encrypted : fields) {
            length += encrypted != null ? encrypted.length() : 0;
        }
        assertEquals(length, entry.encryptedLength());
    }

    @Test
    public void anEntryOfMoreThanOneAndAHalfMegabytesIsTooLarge() {
        PasswordEntry entry = new PasswordEntry();
        assertFalse(entry.isTooLarge());

        entry.setDecSystem("Mail");
        entry.setDecUsername("alice");
        entry.setDecPassword("secret");
        entry.setDecTags("");
        assertFalse(entry.isTooLarge());

        entry.setDecNote(repeat("x", 1499000));
        assertFalse(entry.isTooLarge());
        entry.setDecNote(repeat("x", 1500000));
        assertTrue(entry.isTooLarge());

        // The bytes count, not the characters
        entry.setDecNote(repeat("€", 499600));
        assertFalse(entry.isTooLarge());
        entry.setDecNote(repeat("€", 500000));
        assertTrue(entry.isTooLarge());

        // All fields together
        entry.setDecNote(repeat("x", 800000));
        assertFalse(entry.isTooLarge());
        entry.setDecUrl(repeat("x", 800000));
        assertTrue(entry.isTooLarge());
    }

    private static PasswordEntry encryptedEntry(byte [] key) {
        return encryptedEntry(key, false);
    }

    private static PasswordEntry encryptedEntry(byte [] key, boolean pinned) {
        PasswordEntry entry = new PasswordEntry();
        entry.setId(42);
        entry.setDecSystem("Mail");
        entry.setDecEmail("alice@example.com");
        entry.setDecUsername("alice");
        entry.setDecPassword("secret");
        entry.setDecTotp("JBSWY3DPEHPK3PXP");
        entry.setDecNote("note");
        entry.setDecUrl("https://example.com");
        entry.setDecDate("2026-10-25T14:30");
        entry.setDecTags("Work, bank");
        entry.setPinned(pinned);
        entry.encryptAll(key);

        // As read from the database
        PasswordEntry stored = new PasswordEntry();
        stored.setId(entry.getId());
        stored.setEncSystem(entry.getEncSystem());
        stored.setEncEmail(entry.getEncEmail());
        stored.setEncUsername(entry.getEncUsername());
        stored.setEncPassword(entry.getEncPassword());
        stored.setEncTotp(entry.getEncTotp());
        stored.setEncNote(entry.getEncNote());
        stored.setEncUrl(entry.getEncUrl());
        stored.setEncDate(entry.getEncDate());
        stored.setEncPinned(entry.getEncPinned());
        stored.setEncTags(entry.getEncTags());
        return stored;
    }

    @Test
    public void onlyListFieldsAreDecryptedWhenLoading() {
        byte [] key = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key);

        entry.decryptListFields(key);

        assertEquals("Mail", entry.getDecSystem());
        assertEquals("alice@example.com", entry.getDecEmail());
        assertEquals("alice", entry.getDecUsername());
        assertEquals("Work, bank", entry.getDecTags());
        assertNull(entry.getDecPassword());
        assertNull(entry.getDecTotp());
        assertNull(entry.getDecNote());
        assertNull(entry.getDecUrl());
        assertNull(entry.getDecDate());

        // The others on demand, without keeping them
        assertEquals("secret", entry.decryptPassword(key));
        assertEquals("JBSWY3DPEHPK3PXP", entry.decryptTotp(key));
        assertEquals("note", entry.decryptNote(key));
        assertEquals("https://example.com", entry.decryptUrl(key));
        assertEquals("2026-10-25T14:30", entry.decryptDate(key));
        assertNull(entry.getDecPassword());
    }

    @Test
    public void decryptedCopyHasAllFields() {
        byte [] key = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key);
        entry.decryptListFields(key);

        PasswordEntry copy = entry.decryptedCopy(key);

        assertEquals(42, copy.getId());
        assertEquals("Mail", copy.getDecSystem());
        assertEquals("secret", copy.getDecPassword());
        assertEquals("JBSWY3DPEHPK3PXP", copy.getDecTotp());
        assertEquals("2026-10-25T14:30", copy.getDecDate());
        assertEquals("Work, bank", copy.getDecTags());
        assertNull(entry.getDecPassword());
    }

    @Test
    public void fieldsOfOldEntriesAreNull() {
        // Entries added before the email, 2FA secret, date, pin and tags
        // existed
        byte [] key = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key, true);
        entry.setEncEmail(null);
        entry.setEncTotp(null);
        entry.setEncDate(null);
        entry.setEncPinned(null);
        entry.setEncTags(null);

        entry.decryptListFields(key);

        assertNull(entry.getDecEmail());
        assertNull(entry.getDecTags());
        assertNull(entry.decryptTotp(key));
        assertNull(entry.decryptDate(key));
        assertNull(entry.getDecPinned());
        assertFalse(entry.isPinned());
    }

    /**
     * Damage a stored value as one changed byte does. The byte before the
     * last block is changed, which changes the last byte of the padding
     * (CBC) to one that is never valid, so the value never decrypts.
     */
    private static String damage(String encrypted) throws Base64Exception {
        byte [] complete = Base64.decode(encrypted);
        complete[complete.length - 17] ^= (byte) 0x80;
        return Base64.encode(complete);
    }

    @Test
    public void damagedSystemIsNullInTheList() throws Exception {
        byte [] key = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key);
        entry.setEncSystem(damage(entry.getEncSystem()));

        entry.decryptListFields(key);

        assertNull(entry.getDecSystem());
        assertEquals("alice", entry.getDecUsername());
        assertFalse(entry.listFieldsDecrypted());
        assertFalse(entry.canDecrypt(key));
    }

    @Test
    public void canDecryptFindsADamagedPassword() throws Exception {
        byte [] key = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key);
        entry.decryptListFields(key);
        assertTrue(entry.listFieldsDecrypted());
        assertTrue(entry.canDecrypt(key));

        entry.setEncPassword(damage(entry.getEncPassword()));

        // The list fields still decrypt, the password doesn't
        assertTrue(entry.listFieldsDecrypted());
        assertFalse(entry.canDecrypt(key));
        assertNull(entry.decryptPassword(key));
        assertFalse(entry.decryptedCopy(key).isDecrypted());
    }

    @Test
    public void damagedTagsDamageTheEntry() throws Exception {
        byte [] key = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key);
        entry.setEncTags(damage(entry.getEncTags()));

        entry.decryptListFields(key);

        assertNull(entry.getDecTags());
        // The other list fields are still there
        assertEquals("Mail", entry.getDecSystem());
        assertFalse(entry.listFieldsDecrypted());
        assertFalse(entry.canDecrypt(key));
        assertFalse(entry.decryptedCopy(key).isDecrypted());
        assertNull(entry.encryptedCopy(key, randomBytes(32)));
    }

    @Test
    public void canDecryptAnEntryWithoutTheNewerFields() {
        byte [] key = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key);
        entry.setEncEmail(null);
        entry.setEncTotp(null);
        entry.setEncDate(null);
        entry.setEncNote(null);
        entry.setEncUrl(null);
        entry.setEncPinned(null);
        entry.setEncTags(null);

        assertTrue(entry.canDecrypt(key));
        assertTrue(entry.decryptedCopy(key).isDecrypted());
        entry.decryptListFields(key);
        assertTrue(entry.listFieldsDecrypted());
    }

    @Test
    public void isEncryptedAfterEncryptingWithAKey() {
        byte [] key = randomBytes(32);
        PasswordEntry entry = new PasswordEntry();
        entry.setDecSystem("Mail");
        entry.setDecUsername("alice");
        entry.setDecPassword("secret");
        entry.setDecDate("2026-10-25");
        // No email, 2FA secret, note, URL or tags

        entry.encryptAll(key);
        assertTrue(entry.isEncrypted());
        assertNull(entry.getEncNote());

        // The pin is always written, so an entry without one isn't encrypted
        entry.setEncPinned(null);
        assertFalse(entry.isEncrypted());

        // So are the tags, also for an entry without any
        entry.encryptAll(key);
        assertTrue(entry.isEncrypted());
        entry.setEncTags(null);
        assertFalse(entry.isEncrypted());

        // Without a key nothing is encrypted, and nothing throws
        entry.encryptAll(null);
        assertNull(entry.getEncPassword());
        assertFalse(entry.isEncrypted());
    }

    @Test
    public void thePinSurvivesEncryptingAndLoading() {
        byte [] key = randomBytes(32);

        PasswordEntry pinned = encryptedEntry(key, true);
        PasswordEntry unpinned = encryptedEntry(key, false);
        pinned.decryptListFields(key);
        unpinned.decryptListFields(key);

        // The list fields include the pin, which is a list field only
        assertTrue(pinned.isPinned());
        assertFalse(unpinned.isPinned());
        assertTrue(pinned.listFieldsDecrypted());
        assertTrue(pinned.canDecrypt(key));
        assertTrue(pinned.decryptedCopy(key).isPinned());
        assertFalse(unpinned.decryptedCopy(key).isPinned());
        assertTrue(pinned.decryptedCopy(key).isDecrypted());
    }

    @Test
    public void thePinIsKeptWhenAnEntryIsEncryptedAgain() {
        // As a master password change does: decrypt all, encrypt with another key
        byte [] key = randomBytes(32);
        byte [] newKey = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key, true).decryptedCopy(key);

        entry.encryptAll(newKey);

        PasswordEntry stored = new PasswordEntry();
        stored.setEncPinned(entry.getEncPinned());
        stored.decryptListFields(newKey);
        assertTrue(stored.isPinned());
    }

    /**
     * @return whether an entry holds no decrypted value.
     */
    private static boolean holdsNoDecryptedValue(PasswordEntry entry) {
        return entry.getDecSystem() == null && entry.getDecUsername() == null &&
               entry.getDecPassword() == null && entry.getDecNote() == null &&
               entry.getDecUrl() == null && entry.getDecEmail() == null &&
               entry.getDecTotp() == null && entry.getDecDate() == null &&
               entry.getDecPinned() == null && entry.getDecTags() == null;
    }

    @Test
    public void anEncryptedCopyDecryptsWithTheNewKey() {
        // As for a copy into another vault, which has a key of its own
        byte [] key = randomBytes(32);
        byte [] newKey = randomBytes(32);

        for (boolean pinned : new boolean [] { true, false }) {
            PasswordEntry entry = encryptedEntry(key, pinned);
            entry.decryptListFields(key);

            PasswordEntry copy = entry.encryptedCopy(key, newKey);

            // A new entry, with only the encrypted values
            assertEquals(0, copy.getId());
            assertTrue(holdsNoDecryptedValue(copy));

            PasswordEntry decrypted = copy.decryptedCopy(newKey);
            assertTrue(decrypted.isDecrypted());
            assertEquals("Mail", decrypted.getDecSystem());
            assertEquals("alice@example.com", decrypted.getDecEmail());
            assertEquals("alice", decrypted.getDecUsername());
            assertEquals("secret", decrypted.getDecPassword());
            assertEquals("JBSWY3DPEHPK3PXP", decrypted.getDecTotp());
            assertEquals("note", decrypted.getDecNote());
            assertEquals("https://example.com", decrypted.getDecUrl());
            assertEquals("2026-10-25T14:30", decrypted.getDecDate());
            assertEquals("Work, bank", decrypted.getDecTags());
            assertEquals(pinned, decrypted.isPinned());

            // Not with the key of the entry. One value may pass the padding
            // check with a wrong key by chance, all of them don't.
            assertFalse(copy.canDecrypt(key));
        }
    }

    @Test
    public void anEncryptedCopyLeavesTheEntryAsItIs() {
        byte [] key = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key, true);
        entry.decryptListFields(key);
        String encPassword = entry.getEncPassword();
        String encPinned = entry.getEncPinned();

        PasswordEntry copy = entry.encryptedCopy(key, randomBytes(32));

        assertEquals(42, entry.getId());
        assertEquals(encPassword, entry.getEncPassword());
        assertEquals(encPinned, entry.getEncPinned());
        assertEquals("Mail", entry.getDecSystem());
        assertTrue(entry.isPinned());
        assertNull(entry.getDecPassword());
        assertTrue(entry.canDecrypt(key));
        assertFalse(encPassword.equals(copy.getEncPassword()));
    }

    @Test
    public void anEncryptedCopyOfAnOldEntryHasNoNewerFields() {
        // Added before the email, 2FA secret, note, URL, date, pin and tags
        // existed
        byte [] key = randomBytes(32);
        byte [] newKey = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key);
        entry.setEncEmail(null);
        entry.setEncTotp(null);
        entry.setEncNote(null);
        entry.setEncUrl(null);
        entry.setEncDate(null);
        entry.setEncPinned(null);
        entry.setEncTags(null);

        PasswordEntry copy = entry.encryptedCopy(key, newKey);

        assertNull(copy.getEncEmail());
        assertNull(copy.getEncTotp());
        assertNull(copy.getEncNote());
        assertNull(copy.getEncUrl());
        assertNull(copy.getEncDate());
        // The pin and the tags are written for every entry, unpinned and no
        // tags for one without
        PasswordEntry decrypted = copy.decryptedCopy(newKey);
        assertEquals("0", decrypted.getDecPinned());
        assertEquals("", decrypted.getDecTags());
        assertEquals("secret", decrypted.getDecPassword());
        assertTrue(decrypted.isDecrypted());
    }

    @Test
    public void noEncryptedCopyOfADamagedEntryOrWithoutANewKey() throws Exception {
        byte [] key = randomBytes(32);

        PasswordEntry damaged = encryptedEntry(key);
        damaged.setEncNote(damage(damaged.getEncNote()));
        assertNull(damaged.encryptedCopy(key, randomBytes(32)));

        // Nor with the wrong key, which decrypts nothing
        assertNull(encryptedEntry(key).encryptedCopy(randomBytes(32), randomBytes(32)));

        // Without a new key nothing is encrypted, and nothing throws
        assertNull(encryptedEntry(key).encryptedCopy(key, null));
    }

    /**
     * @return a decrypted entry without encrypted values, as read from a
     *         backup.
     */
    private static PasswordEntry importedEntry(boolean pinned) {
        PasswordEntry entry = new PasswordEntry();
        entry.setDecSystem("Mail");
        entry.setDecEmail("alice@example.com");
        entry.setDecUsername("alice");
        entry.setDecPassword("secret");
        entry.setDecTotp("JBSWY3DPEHPK3PXP");
        entry.setDecNote("note");
        entry.setDecUrl("https://example.com");
        entry.setDecDate("2026-10-25T14:30");
        entry.setDecTags("Work, bank");
        entry.setPinned(pinned);
        return entry;
    }

    /**
     * @return whether an entry holds no encrypted value.
     */
    private static boolean holdsNoEncryptedValue(PasswordEntry entry) {
        return entry.getEncSystem() == null && entry.getEncUsername() == null &&
               entry.getEncPassword() == null && entry.getEncNote() == null &&
               entry.getEncUrl() == null && entry.getEncEmail() == null &&
               entry.getEncTotp() == null && entry.getEncDate() == null &&
               entry.getEncPinned() == null && entry.getEncTags() == null;
    }

    @Test
    public void toEncryptedGivesEveryFieldEncryptedWithTheKey() {
        // As for a backup restored into a vault that is created with it
        byte [] key = randomBytes(32);

        for (boolean pinned : new boolean [] { true, false }) {
            PasswordEntry entry = importedEntry(pinned);
            entry.setId(42);

            PasswordEntry encrypted = entry.toEncrypted(key);

            // A new entry, with only the encrypted values
            assertEquals(0, encrypted.getId());
            assertTrue(holdsNoDecryptedValue(encrypted));

            PasswordEntry decrypted = encrypted.decryptedCopy(key);
            assertTrue(decrypted.isDecrypted());
            assertEquals("Mail", decrypted.getDecSystem());
            assertEquals("alice@example.com", decrypted.getDecEmail());
            assertEquals("alice", decrypted.getDecUsername());
            assertEquals("secret", decrypted.getDecPassword());
            assertEquals("JBSWY3DPEHPK3PXP", decrypted.getDecTotp());
            assertEquals("note", decrypted.getDecNote());
            assertEquals("https://example.com", decrypted.getDecUrl());
            assertEquals("2026-10-25T14:30", decrypted.getDecDate());
            assertEquals("Work, bank", decrypted.getDecTags());
            assertEquals(pinned, decrypted.isPinned());
        }
    }

    @Test
    public void toEncryptedLeavesTheEntryAsItIs() {
        PasswordEntry entry = importedEntry(true);
        entry.setId(42);

        byte [] key = randomBytes(32);
        byte [] otherKey = randomBytes(32);
        PasswordEntry first = entry.toEncrypted(key);
        PasswordEntry second = entry.toEncrypted(otherKey);

        // Encrypted for two keys, each entry with its own
        assertTrue(first.canDecrypt(key));
        assertTrue(second.canDecrypt(otherKey));
        assertFalse(first.canDecrypt(otherKey));

        assertEquals(42, entry.getId());
        assertTrue(holdsNoEncryptedValue(entry));
        assertEquals("Mail", entry.getDecSystem());
        assertEquals("alice@example.com", entry.getDecEmail());
        assertEquals("alice", entry.getDecUsername());
        assertEquals("secret", entry.getDecPassword());
        assertEquals("JBSWY3DPEHPK3PXP", entry.getDecTotp());
        assertEquals("note", entry.getDecNote());
        assertEquals("https://example.com", entry.getDecUrl());
        assertEquals("2026-10-25T14:30", entry.getDecDate());
        assertEquals("Work, bank", entry.getDecTags());
        assertTrue(entry.isPinned());
    }

    @Test
    public void toEncryptedWritesThePinAndTheTagsOfAnEntryWithoutThem() {
        byte [] key = randomBytes(32);
        PasswordEntry entry = new PasswordEntry();
        entry.setDecSystem("Mail");
        entry.setDecUsername("");
        entry.setDecPassword("secret");

        PasswordEntry encrypted = entry.toEncrypted(key);

        assertNull(encrypted.getEncEmail());
        assertNull(encrypted.getEncTotp());
        assertNull(encrypted.getEncNote());
        assertNull(encrypted.getEncUrl());
        assertNull(encrypted.getEncDate());
        PasswordEntry decrypted = encrypted.decryptedCopy(key);
        assertEquals("", decrypted.getDecUsername());
        assertEquals("0", decrypted.getDecPinned());
        assertEquals("", decrypted.getDecTags());
    }

    @Test
    public void toEncryptedGivesNoneWithoutAKeyOrForATooLargeEntry() {
        // Without a key nothing is encrypted, and nothing throws
        PasswordEntry entry = importedEntry(false);
        assertNull(entry.toEncrypted(null));
        assertTrue(holdsNoEncryptedValue(entry));

        entry.setDecNote(repeat("x", 1500000));
        assertTrue(entry.isTooLarge());
        assertNull(entry.toEncrypted(randomBytes(32)));
        assertTrue(holdsNoEncryptedValue(entry));
    }

    @Test
    public void everyEntryStoresAPinOfTheSameLength() {
        byte [] key = randomBytes(32);
        PasswordEntry pinned = encryptedEntry(key, true);
        // A new entry has no pin set
        PasswordEntry added = new PasswordEntry();
        added.setDecSystem("Mail");
        added.encryptAll(key);

        // Not null, and not by length: a copy of the database can't tell
        // which entries are pinned
        assertTrue(added.isEncrypted());
        assertEquals(pinned.getEncPinned().length(), added.getEncPinned().length());
        PasswordEntry stored = new PasswordEntry();
        stored.setEncPinned(added.getEncPinned());
        stored.decryptListFields(key);
        assertEquals("0", stored.getDecPinned());
        assertFalse(stored.isPinned());
    }

    @Test
    public void encryptPinnedGivesTheValueOfAWrittenPin() {
        byte [] key = randomBytes(32);

        String pinned = PasswordEntry.encryptPinned(key, true);
        String unpinned = PasswordEntry.encryptPinned(key, false);

        assertEquals(pinned.length(), unpinned.length());
        PasswordEntry entry = new PasswordEntry();
        entry.setEncPinned(pinned);
        entry.decryptListFields(key);
        assertTrue(entry.isPinned());
        entry.setEncPinned(unpinned);
        entry.decryptListFields(key);
        assertFalse(entry.isPinned());
        // Without a key nothing is encrypted, and nothing throws
        assertNull(PasswordEntry.encryptPinned(null, true));
    }

    @Test
    public void encryptPinnedGivesEachValueItsOwnIv() throws Exception {
        byte [] key = randomBytes(32);

        // As for the entries without a pin, which a login fills one by one
        byte [] first = Base64.decode(PasswordEntry.encryptPinned(key, false));
        byte [] second = Base64.decode(PasswordEntry.encryptPinned(key, false));

        // Equal values would show which entries have the same pin
        assertFalse(Arrays.equals(Arrays.copyOf(first, 16), Arrays.copyOf(second, 16)));
        assertFalse(Arrays.equals(first, second));
        assertEquals(first.length, second.length);
    }

    @Test
    public void everyEntryStoresTags() {
        byte [] key = randomBytes(32);
        // An entry from before the tags existed, as a master password change
        // or a copy to another vault encrypts it again
        PasswordEntry old = encryptedEntry(key);
        old.setEncTags(null);
        old = old.decryptedCopy(key);
        assertNull(old.getDecTags());

        old.encryptAll(key);

        // Not null: a copy of the database can't tell which entries were
        // written before the tags existed
        assertTrue(old.isEncrypted());
        PasswordEntry stored = new PasswordEntry();
        stored.setEncTags(old.getEncTags());
        stored.decryptListFields(key);
        assertEquals("", stored.getDecTags());
    }

    @Test
    public void encryptNoTagsGivesTheValueOfAnEntryWithoutTags() throws Exception {
        byte [] key = randomBytes(32);

        // As for the entries without a value, which a login fills one by one
        String first = PasswordEntry.encryptNoTags(key);
        String second = PasswordEntry.encryptNoTags(key);

        PasswordEntry entry = new PasswordEntry();
        entry.setEncTags(first);
        entry.decryptListFields(key);
        assertEquals("", entry.getDecTags());

        // Of the length the editors' empty field gives, and with an IV of its
        // own: equal values would show which entries were filled
        PasswordEntry added = new PasswordEntry();
        added.setDecSystem("Mail");
        added.setDecTags("");
        added.encryptAll(key);
        assertEquals(added.getEncTags().length(), first.length());
        assertFalse(Arrays.equals(Arrays.copyOf(Base64.decode(first), 16),
                                  Arrays.copyOf(Base64.decode(second), 16)));
        assertFalse(first.equals(second));

        // Without a key nothing is encrypted, and nothing throws
        assertNull(PasswordEntry.encryptNoTags(null));
    }

    @Test
    public void aDamagedPinIsNotPinnedAndDamagesTheEntry() throws Exception {
        byte [] key = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key, true);
        entry.setEncPinned(damage(entry.getEncPinned()));

        entry.decryptListFields(key);

        assertFalse(entry.isPinned());
        assertNull(entry.getDecPinned());
        // The other list fields are still there
        assertEquals("Mail", entry.getDecSystem());
        assertFalse(entry.listFieldsDecrypted());
        assertFalse(entry.canDecrypt(key));
        assertFalse(entry.decryptedCopy(key).isDecrypted());
    }

    @Test
    public void aPinWithAnotherValueIsNotPinned() {
        byte [] key = randomBytes(32);
        PasswordEntry entry = new PasswordEntry();
        entry.setDecPinned("yes");
        entry.setDecSystem("Mail");
        entry.encryptAll(key);

        // Only "1" pins: setPinned() writes "1" and "0"
        assertFalse(entry.isPinned());
        entry.setPinned(true);
        assertEquals("1", entry.getDecPinned());
        entry.setPinned(false);
        assertEquals("0", entry.getDecPinned());
    }

    private static PasswordEntry listEntry(long id, String system, String username) {
        PasswordEntry entry = new PasswordEntry();
        entry.setId(id);
        entry.setDecSystem(system);
        entry.setDecUsername(username);
        return entry;
    }

    private static String describe(PasswordEntry [] entries) {
        StringBuilder text = new StringBuilder();
        for (PasswordEntry entry : entries) {
            text.append(entry.getDecSystem()).append('/')
                .append(entry.getDecUsername()).append('/')
                .append(entry.getId()).append(' ');
        }
        return text.toString().trim();
    }

    @Test
    public void sortsDamagedEntriesAndNullUsernames() {
        PasswordEntry [] entries = {
            listEntry(1, "mail", "bob"),
            listEntry(2, null, "alice"),
            listEntry(3, "Bank", null),
            listEntry(4, "Mail", null),
            listEntry(5, "bank", "alice"),
            listEntry(6, null, null),
            listEntry(7, "Mail", "Alice"),
            listEntry(8, "Bank", null),
        };

        Arrays.sort(entries, PasswordEntry.LIST_ORDER);

        // Damaged first, then by system and username ignoring case; the
        // exact values and the id break ties
        assertEquals("null/null/6 null/alice/2 " +
                     "Bank/null/3 Bank/null/8 bank/alice/5 " +
                     "Mail/null/4 Mail/Alice/7 mail/bob/1",
                     describe(entries));
    }

    private static PasswordEntry pinnedListEntry(long id, String system, String username) {
        PasswordEntry entry = listEntry(id, system, username);
        entry.setPinned(true);
        return entry;
    }

    @Test
    public void pinnedEntriesComeFirstInTheUsualOrder() {
        PasswordEntry [] entries = {
            listEntry(1, "Bank", "alice"),
            pinnedListEntry(2, "Mail", "bob"),
            listEntry(3, "Alpha", null),
            pinnedListEntry(4, "Forum", null),
            listEntry(5, "Zed", null),
            pinnedListEntry(6, "mail", "alice"),
        };

        Arrays.sort(entries, PasswordEntry.LIST_ORDER);

        // The pinned entries, ordered by system and username among
        // themselves, then the others
        assertEquals("Forum/null/4 mail/alice/6 Mail/bob/2 " +
                     "Alpha/null/3 Bank/alice/1 Zed/null/5",
                     describe(entries));
    }

    @Test
    public void aPinnedEntryWhoseSystemDidntDecryptIsFirstOfThePinnedOnes() {
        PasswordEntry [] entries = {
            listEntry(1, null, "alice"),
            pinnedListEntry(2, "Mail", null),
            listEntry(3, "Bank", null),
            pinnedListEntry(4, null, null),
        };

        Arrays.sort(entries, PasswordEntry.LIST_ORDER);

        // A damaged entry is first in its group, which the pin decides
        assertEquals("null/null/4 Mail/null/2 null/alice/1 Bank/null/3",
                     describe(entries));
    }

    @Test
    public void orderWithPinsIsConsistentForEveryPair() {
        PasswordEntry [] entries = {
            pinnedListEntry(1, "Mail", "a"), listEntry(2, "Mail", "a"),
            pinnedListEntry(3, null, null), listEntry(4, null, null),
            pinnedListEntry(5, "bank", ""), listEntry(6, "Bank", ""),
        };

        for (PasswordEntry a : entries) {
            for (PasswordEntry b : entries) {
                assertEquals(a.getId() + " " + b.getId(),
                             Integer.signum(PasswordEntry.LIST_ORDER.compare(a, b)),
                             -Integer.signum(PasswordEntry.LIST_ORDER.compare(b, a)));
            }
        }
    }

    @Test
    public void orderDoesNotDependOnTheLocale() {
        String [] systems = { "ja", "Ia", "ia", "I", "i", "ı", "İ", "Ja" };
        Locale locale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.ROOT);
            String root = describe(sorted(systems));

            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertEquals(root, describe(sorted(systems)));

            // Consistent for every pair
            PasswordEntry [] entries = sorted(systems);
            for (PasswordEntry a : entries) {
                for (PasswordEntry b : entries) {
                    assertEquals(a.getDecSystem() + " " + b.getDecSystem(),
                                 Integer.signum(PasswordEntry.LIST_ORDER.compare(a, b)),
                                 -Integer.signum(PasswordEntry.LIST_ORDER.compare(b, a)));
                }
            }
        } finally {
            Locale.setDefault(locale);
        }
    }

    private static PasswordEntry [] sorted(String [] systems) {
        PasswordEntry [] entries = new PasswordEntry[systems.length];
        for (int i = 0; i < systems.length; i++) {
            entries[i] = listEntry(i, systems[i], "");
        }
        Arrays.sort(entries, PasswordEntry.LIST_ORDER);
        return entries;
    }

    private static PasswordEntry searchEntry(String system, String username, String email) {
        PasswordEntry entry = listEntry(1, system, username);
        entry.setDecEmail(email);
        return entry;
    }

    @Test
    public void searchMatchesPartOfTheSystemUsernameOrEmailInAnyCase() {
        assertTrue(searchEntry("My Bank", null, null).matchesSearch("bANK"));
        assertTrue(searchEntry(null, "Alice", null).matchesSearch("LIC"));
        assertTrue(searchEntry(null, null, "Bob@Example.com").matchesSearch("bob@EXAMPLE"));
        assertTrue(searchEntry("Mail", "alice", "bob@example.com").matchesSearch("MAIL"));

        assertFalse(searchEntry("My Bank", "Alice", "bob@example.com").matchesSearch("carol"));
        // Each field on its own, not across two
        assertFalse(searchEntry("Bank", "Alice", null).matchesSearch("bankalice"));
    }

    @Test
    public void searchMatchesPartOfATagInAnyCase() {
        PasswordEntry entry = searchEntry("PayPal", "alice", null);
        entry.setDecTags("Work, banking");

        assertTrue(entry.matchesSearch("bank"));
        assertTrue(entry.matchesSearch("BANK"));
        assertTrue(entry.matchesSearch("wor"));
        assertFalse(entry.matchesSearch("shopping"));

        // As in the list, where the entries have their list fields decrypted
        byte [] key = randomBytes(32);
        PasswordEntry stored = encryptedEntry(key);
        stored.decryptListFields(key);
        assertTrue(stored.matchesSearch("bank"));
    }

    @Test
    public void anEmptySearchMatchesEveryEntry() {
        assertTrue(searchEntry("Bank", "alice", "alice@example.com").matchesSearch(null));
        assertTrue(searchEntry("Bank", "alice", "alice@example.com").matchesSearch(""));
        assertTrue(searchEntry(null, null, null).matchesSearch(null));
        assertTrue(searchEntry(null, null, null).matchesSearch(""));
    }

    @Test
    public void aFieldThatIsNullOrDidntDecryptMatchesNothing() throws Exception {
        assertFalse(searchEntry(null, null, null).matchesSearch("a"));

        byte [] key = randomBytes(32);
        PasswordEntry entry = encryptedEntry(key);
        entry.setEncSystem(damage(entry.getEncSystem()));
        entry.decryptListFields(key);

        // The system "Mail" didn't decrypt, the username and email did
        assertFalse(entry.matchesSearch("mail"));
        assertTrue(entry.matchesSearch("alice"));
    }

    @Test
    public void searchDoesNotDependOnTheLocale() {
        Locale locale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            // In a Turkish locale "I" lower-cases to a dotless i
            assertTrue(searchEntry("Instagram", null, null).matchesSearch("insta"));
            assertTrue(searchEntry("instagram", null, null).matchesSearch("INSTA"));
            assertTrue(searchEntry(null, "MIKE", null).matchesSearch("mike"));
            PasswordEntry tagged = searchEntry("PayPal", null, null);
            tagged.setDecTags("BILLS");
            assertTrue(tagged.matchesSearch("bills"));
        } finally {
            Locale.setDefault(locale);
        }
    }
}
