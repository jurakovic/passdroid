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

package com.kodholken.passdroid;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class PasswordEntry {
    // PKCS5Padding is the PKCS #7 padding for AES, the same as PKCS7Padding
    // of the Bouncy Castle provider that earlier versions asked for. Android
    // has deprecated asking for that provider.
    private static final String CBC = "AES/CBC/PKCS5Padding";

    /**
     * The most characters the encrypted values of an entry may have together,
     * about 1.5 MB of text. Android reads a row through a CursorWindow of
     * 2 MB, and one that doesn't fit throws when the entries are loaded, so
     * the vault could no longer be opened. The other 5% of the window are
     * for the pin, the window's own data and later columns.
     */
    static final int MAX_ENCRYPTED_LENGTH = 2000000;

    /**
     * The order of the list of entries: the pinned entries first, then the
     * others. In each group those whose system didn't decrypt come first, so
     * they are seen, then the entries by system and by username, ignoring
     * case, with no username as an empty one. The exact system and username,
     * then the id, break ties, so the order is total.
     *
     * Case is ignored with String.CASE_INSENSITIVE_ORDER, which compares
     * character by character without a locale. equalsIgnoreCase() and
     * toLowerCase() in the default locale disagree in a Turkish locale,
     * where "I" lower-cases to a dotless i: the order was then inconsistent,
     * which Arrays.sort() may refuse with an exception.
     */
    public static final Comparator<PasswordEntry> LIST_ORDER = new Comparator<PasswordEntry>() {
        @Override
        public int compare(PasswordEntry a, PasswordEntry b) {
            if (a.isPinned() != b.isPinned()) {
                return a.isPinned() ? -1 : 1;
            }

            String systemA = a.getDecSystem();
            String systemB = b.getDecSystem();
            if (systemA == null || systemB == null) {
                if (systemA != null || systemB != null) {
                    return systemA == null ? -1 : 1;
                }
                // Both null: by username and id
                systemA = systemB = "";
            }

            String userA = a.getDecUsername() != null ? a.getDecUsername() : "";
            String userB = b.getDecUsername() != null ? b.getDecUsername() : "";

            int result = String.CASE_INSENSITIVE_ORDER.compare(systemA, systemB);
            if (result == 0) {
                result = String.CASE_INSENSITIVE_ORDER.compare(userA, userB);
            }
            if (result == 0) {
                result = systemA.compareTo(systemB);
            }
            if (result == 0) {
                result = userA.compareTo(userB);
            }
            if (result == 0) {
                result = Long.compare(a.getId(), b.getId());
            }
            return result;
        }
    };

    private long id;

    private String encSystem;
    private String encUsername;
    private String encPassword;
    private String encNote;
    private String encUrl;
    private String encEmail;
    private String encTotp;
    private String encDate;
    private String encPinned;
    private String encTags;

    private String decSystem;
    private String decUsername;
    private String decPassword;
    private String decNote;
    private String decUrl;
    private String decEmail;
    private String decTotp;   // 2FA secret, see Totp
    private String decDate;   // See DateField
    private String decPinned; // "1" if the entry is pinned to the top of the lists
    private String decTags;   // Separated by commas, see Tags

    public void decryptAll(byte [] key) {
        decSystem   = decrypt(key, encSystem);
        decUsername = decrypt(key, encUsername);
        decPassword = decrypt(key, encPassword);
        if (encNote != null) {
            decNote = decrypt(key, encNote);
        } else {
            decNote = null;
        }
        
        if (encUrl != null) {
            decUrl = decrypt(key, encUrl);
        } else {
            decUrl = null;
        }

        // Entries added before these fields existed have no value for them
        decEmail = encEmail != null ? decrypt(key, encEmail) : null;
        decTotp  = encTotp  != null ? decrypt(key, encTotp)  : null;
        decDate  = encDate  != null ? decrypt(key, encDate)  : null;
        decPinned = encPinned != null ? decrypt(key, encPinned) : null;
        decTags  = encTags  != null ? decrypt(key, encTags)  : null;
    }

    /**
     * Decrypt only the fields that the list of entries shows, searches and
     * orders by: the system, the username, the email, the tags and the pin.
     * The others are decrypted when they are needed, with decryptPassword()
     * etc., and are not kept.
     */
    public void decryptListFields(byte [] key) {
        decSystem   = decrypt(key, encSystem);
        decUsername = decrypt(key, encUsername);
        decEmail    = encEmail != null ? decrypt(key, encEmail) : null;
        decPinned   = encPinned != null ? decrypt(key, encPinned) : null;
        decTags     = encTags  != null ? decrypt(key, encTags)  : null;
    }

    /**
     * Whether a search finds the entry, in the list of entries, its 2FA codes
     * and the autofill picker: the text is part of the decrypted system,
     * username, email or tags, ignoring case. A field that is null or didn't
     * decrypt matches nothing.
     *
     * Case is ignored by lower-casing with Locale.ROOT: in the default locale
     * e.g. a Turkish "I" doesn't lower-case to "i".
     *
     * @param text the search, null or empty to match every entry.
     */
    public boolean matchesSearch(String text) {
        if (text == null || text.isEmpty()) {
            return true;
        }

        String filter = text.toLowerCase(Locale.ROOT);
        return contains(decSystem, filter) || contains(decUsername, filter) ||
               contains(decEmail, filter) || contains(decTags, filter);
    }

    private static boolean contains(String value, String filter) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(filter);
    }

    public String decryptPassword(byte [] key) {
        return decrypt(key, encPassword);
    }

    public String decryptTotp(byte [] key) {
        return encTotp != null ? decrypt(key, encTotp) : null;
    }

    public String decryptNote(byte [] key) {
        return encNote != null ? decrypt(key, encNote) : null;
    }

    public String decryptUrl(byte [] key) {
        return encUrl != null ? decrypt(key, encUrl) : null;
    }

    public String decryptDate(byte [] key) {
        return encDate != null ? decrypt(key, encDate) : null;
    }

    /**
     * @return a copy of the entry with all fields decrypted, e.g. to edit or
     *         export it.
     */
    public PasswordEntry decryptedCopy(byte [] key) {
        PasswordEntry copy = new PasswordEntry();
        copy.id          = id;
        copy.encSystem   = encSystem;
        copy.encUsername = encUsername;
        copy.encPassword = encPassword;
        copy.encNote     = encNote;
        copy.encUrl      = encUrl;
        copy.encEmail    = encEmail;
        copy.encTotp     = encTotp;
        copy.encDate     = encDate;
        copy.encPinned   = encPinned;
        copy.encTags     = encTags;
        copy.decryptAll(key);
        return copy;
    }

    /**
     * A copy of the entry encrypted with another key, e.g. to add it to
     * another vault. It has every field the entry has, the pin and the tags,
     * while another field the entry never had stays null. It holds only the
     * encrypted values, and no id: it is a new entry. The entry itself is
     * left as it is.
     *
     * @return the copy, or null if a stored field can't be decrypted with
     *         key, see isDecrypted(), or a field can't be encrypted with
     *         newKey, see isEncrypted(), e.g. without one.
     */
    public PasswordEntry encryptedCopy(byte [] key, byte [] newKey) {
        PasswordEntry copy = decryptedCopy(key);
        copy.id = 0;

        boolean encrypted = copy.isDecrypted();
        if (encrypted) {
            copy.encryptAll(newKey);
            encrypted = copy.isEncrypted();
        }

        copy.dropDecrypted();
        return encrypted ? copy : null;
    }

    /**
     * A new entry with the values of this decrypted one, encrypted with a
     * key, e.g. to store it in a vault that is about to be created. It holds
     * only the encrypted values, and no id. The entry itself is left as it
     * is: it gets no encrypted values, so the entries of a backup can be
     * encrypted for a second key while the first is still at work, e.g.
     * after a rotation.
     *
     * @return the new entry, or null if it is too large to be loaded again,
     *         see isTooLarge(), or a field can't be encrypted, see
     *         isEncrypted(), e.g. without a key.
     */
    public PasswordEntry toEncrypted(byte [] key) {
        if (isTooLarge()) {
            return null;
        }

        PasswordEntry copy = new PasswordEntry();
        copy.decSystem   = decSystem;
        copy.decUsername = decUsername;
        copy.decPassword = decPassword;
        copy.decNote     = decNote;
        copy.decUrl      = decUrl;
        copy.decEmail    = decEmail;
        copy.decTotp     = decTotp;
        copy.decDate     = decDate;
        copy.decPinned   = decPinned;
        copy.decTags     = decTags;

        copy.encryptAll(key);
        boolean encrypted = copy.isEncrypted();
        copy.dropDecrypted();
        return encrypted ? copy : null;
    }

    /** Keep only the encrypted values. */
    private void dropDecrypted() {
        decSystem   = null;
        decUsername = null;
        decPassword = null;
        decNote     = null;
        decUrl      = null;
        decEmail    = null;
        decTotp     = null;
        decDate     = null;
        decPinned   = null;
        decTags     = null;
    }

    public void encryptAll(byte [] key) {
        encSystem   = encrypt(key, decSystem);
        encUsername = encrypt(key, decUsername);
        encPassword = encrypt(key, decPassword);
        
        if (decNote != null) {
            encNote = encrypt(key, decNote);
        } else {
            encNote = null;
        }
        
        if (decUrl != null) {
            encUrl      = encrypt(key, decUrl);
        } else {
            encUrl = null;
        }

        encEmail = decEmail != null ? encrypt(key, decEmail) : null;
        encTotp  = decTotp  != null ? encrypt(key, decTotp)  : null;
        encDate  = decDate  != null ? encrypt(key, decDate)  : null;

        // Always written, and of the same length either way, so a copy of
        // the database can't tell pinned from unpinned entries by null or
        // by length
        encPinned = encrypt(key, isPinned() ? "1" : "0");

        // Always written too, so a copy of the database can't tell by null
        // which entries were written before the tags existed: a login fills
        // those, see DbMigration.fillEmptyValues()
        encTags = decTags != null ? encrypt(key, decTags) : encryptNoTags(key);
    }

    /**
     * @param pinned whether the entry is pinned to the top of the lists.
     * @return the encrypted value of the pin, to write to the column alone,
     *         or null if it can't be encrypted, e.g. without a key.
     */
    public static String encryptPinned(byte [] key, boolean pinned) {
        return encrypt(key, pinned ? "1" : "0");
    }

    /**
     * @return the encrypted value of an entry without tags, to write to the
     *         column alone, or null if it can't be encrypted, e.g. without a
     *         key.
     */
    public static String encryptNoTags(byte [] key) {
        return encrypt(key, "");
    }

    /*
     * Since this method should only be used when converting really old
     * databases that does not have any note or URL columns we don't bother
     * converting these values.
     */
    public void convertEcbToCbc(byte [] key) {
        encSystem   = ecbToCbc(key, encSystem);
        encUsername = ecbToCbc(key, encUsername);
        encPassword = ecbToCbc(key, encPassword);
    }
    
    /*
     * This method is used to convert entries with zeroed out IVs and a salt
     * to entries with random IVs and no salt. The conversion takes place in
     * the same version where notes and URLs were introduced, hence we do not
     * need to convert the note and URL fields.
     */
    public void convertZeroIvToIv(byte [] key) {
        encSystem   = zeroIvToIv(key, encSystem);
        encUsername = zeroIvToIv(key, encUsername);
        encPassword = zeroIvToIv(key, encPassword);
    }

    private String ecbToCbc(byte [] key, String encrypted) {
        String decrypted = decryptEcb(key, encrypted);
        return encrypt(key, decrypted);
    }
    
    public String zeroIvToIv(byte [] key, String encrypted) {
        String decrypted = decryptZeroIv(key, encrypted);
        return encrypt(key, decrypted);
    }

    /**
     * @return the encrypted value, or null if it can't be encrypted, e.g.
     *         without a key.
     */
    private static String encrypt(byte [] key, String clear) {
        byte [] encrypted;
        byte [] complete;

        try {
            SecretKeySpec skeySpec = new SecretKeySpec(key, "AES");
            SecureRandom rnd = new SecureRandom();
            Cipher cipher = Cipher.getInstance(CBC);

            byte [] iv = new byte[16];
            rnd.nextBytes(iv);
            IvParameterSpec ivSpec = new IvParameterSpec(iv);
            
            cipher.init(Cipher.ENCRYPT_MODE, skeySpec, ivSpec);
            encrypted = cipher.doFinal(clear.getBytes(StandardCharsets.UTF_8));
            
            complete = new byte[encrypted.length + iv.length];
            System.arraycopy(iv, 0, complete, 0, iv.length);
            System.arraycopy(encrypted, 0, complete, iv.length, encrypted.length);
        } catch (Exception ex) {
            ex.printStackTrace();
            return null;
        }

        return Base64.encode(complete);
    }

    /**
     * @return the value, or null if it can't be decrypted, e.g. because the
     *         stored value is damaged: the fields have no authentication, so
     *         a damaged byte usually fails the padding check.
     */
    private String decrypt(byte [] key, String encrypted) {
        byte [] decBytes = decryptBytes(key, encrypted);
        if (decBytes == null) {
            return null;
        }

        String decrypted = new String(decBytes, StandardCharsets.UTF_8);
        Arrays.fill(decBytes, (byte) 0);
        return decrypted;
    }

    /**
     * @return the decrypted bytes of a value, or null if it can't be
     *         decrypted. The caller wipes them.
     */
    private static byte [] decryptBytes(byte [] key, String encrypted) {
        try {
            byte [] encBytes = Base64.decode(encrypted);

            SecretKeySpec skeySpec = new SecretKeySpec(key, "AES");
            Cipher cipher = Cipher.getInstance(CBC);

            byte [] iv = new byte[16];
            System.arraycopy(encBytes, 0, iv, 0, iv.length);
            IvParameterSpec ivSpec = new IvParameterSpec(iv);

            cipher.init(Cipher.DECRYPT_MODE, skeySpec, ivSpec);
            return cipher.doFinal(encBytes, iv.length, encBytes.length - iv.length);
        } catch (Exception ex) {
            ex.printStackTrace();
            return null;
        }
    }

    /**
     * Check that every field the entry has can be decrypted, without
     * creating a string of any value: the values are decrypted into byte
     * arrays, which are wiped. An entry where one doesn't is damaged.
     *
     * @return false if a stored field can't be decrypted.
     */
    public boolean canDecrypt(byte [] key) {
        String [] fields = {
            encSystem, encUsername, encPassword, encNote, encUrl, encEmail,
            encTotp, encDate, encPinned, encTags
        };
        for (String encrypted : fields) {
            if (encrypted == null) {
                continue;
            }

            byte [] decrypted = decryptBytes(key, encrypted);
            if (decrypted == null) {
                return false;
            }
            Arrays.fill(decrypted, (byte) 0);
        }
        return true;
    }

    /*
     * Whether the 2FA secret, note, URL or date has a value, see hasValue(),
     * found without creating a string of it, e.g. for the statistics.
     */

    /**
     * A secret of only spaces has no value here. The entry screen and the
     * 2FA codes screen show a code for any secret that isn't empty, so they
     * don't use this.
     */
    public boolean hasTotp(byte [] key) {
        return hasValue(key, encTotp);
    }

    public boolean hasNote(byte [] key) {
        return hasValue(key, encNote);
    }

    public boolean hasUrl(byte [] key) {
        return hasValue(key, encUrl);
    }

    public boolean hasDate(byte [] key) {
        return hasValue(key, encDate);
    }

    /**
     * The MAC of the password, e.g. to find passwords that several entries
     * use: equal passwords give equal MACs with the same key of the Mac. It
     * is computed from the decrypted bytes, which are wiped, so no string of
     * the password is created.
     *
     * @return null if the password has no value, see hasValue(), or can't
     *         be decrypted. The caller wipes the MAC when it is done with it.
     */
    public byte [] passwordMac(byte [] key, Mac mac) {
        byte [] decrypted = encPassword != null ? decryptBytes(key, encPassword) : null;
        if (decrypted == null) {
            return null;
        }

        try {
            return hasValue(decrypted) ? mac.doFinal(decrypted) : null;
        } finally {
            Arrays.fill(decrypted, (byte) 0);
        }
    }

    /**
     * @return whether a stored field has a value: false for null, a field
     *         that can't be decrypted, and a value that is empty or only
     *         spaces. The value is decrypted into a byte array, which is
     *         wiped.
     */
    private static boolean hasValue(byte [] key, String encrypted) {
        byte [] decrypted = encrypted != null ? decryptBytes(key, encrypted) : null;
        if (decrypted == null) {
            return false;
        }

        boolean result = hasValue(decrypted);
        Arrays.fill(decrypted, (byte) 0);
        return result;
    }

    /**
     * @return whether a UTF-8 value isn't empty or only spaces, as
     *         !String.trim().isEmpty() of its text: trim() removes the
     *         characters up to U+0020, which are the bytes up to 0x20 in
     *         UTF-8, while every byte of any other character is above it.
     */
    private static boolean hasValue(byte [] utf8) {
        for (byte b : utf8) {
            if ((b & 0xff) > 0x20) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return for an entry whose fields were decrypted with decryptAll(),
     *         e.g. a decryptedCopy(), false if any stored field failed to
     *         decrypt.
     */
    public boolean isDecrypted() {
        return isDecrypted(encSystem, decSystem) &&
               isDecrypted(encUsername, decUsername) &&
               isDecrypted(encPassword, decPassword) &&
               isDecrypted(encNote, decNote) &&
               isDecrypted(encUrl, decUrl) &&
               isDecrypted(encEmail, decEmail) &&
               isDecrypted(encTotp, decTotp) &&
               isDecrypted(encDate, decDate) &&
               isDecrypted(encPinned, decPinned) &&
               isDecrypted(encTags, decTags);
    }

    /**
     * @return for an entry whose list fields were decrypted with
     *         decryptListFields(), false if one of them failed to decrypt.
     */
    public boolean listFieldsDecrypted() {
        return isDecrypted(encSystem, decSystem) &&
               isDecrypted(encUsername, decUsername) &&
               isDecrypted(encEmail, decEmail) &&
               isDecrypted(encPinned, decPinned) &&
               isDecrypted(encTags, decTags);
    }

    private static boolean isDecrypted(String encrypted, String decrypted) {
        return encrypted == null || decrypted != null;
    }

    /**
     * @return after encryptAll(), false if a field with a value, the pin or
     *         the tags, which it always writes, weren't encrypted, so the
     *         entry must not be stored.
     */
    public boolean isEncrypted() {
        return isEncrypted(decSystem, encSystem) &&
               isEncrypted(decUsername, encUsername) &&
               isEncrypted(decPassword, encPassword) &&
               isEncrypted(decNote, encNote) &&
               isEncrypted(decUrl, encUrl) &&
               isEncrypted(decEmail, encEmail) &&
               isEncrypted(decTotp, encTotp) &&
               isEncrypted(decDate, encDate) &&
               encPinned != null && encTags != null;
    }

    private static boolean isEncrypted(String decrypted, String encrypted) {
        return decrypted == null || encrypted != null;
    }

    /**
     * @return whether the entry has more text than can be loaded again, see
     *         MAX_ENCRYPTED_LENGTH, so it must not be stored. It is known
     *         from the decrypted values, before they are encrypted.
     */
    public boolean isTooLarge() {
        return encryptedLength() > MAX_ENCRYPTED_LENGTH;
    }

    /**
     * @return the length encryptAll() gives the encrypted values of the
     *         decrypted ones, without the pin and the tags of an entry that
     *         has none (null), which MAX_ENCRYPTED_LENGTH leaves room for.
     */
    long encryptedLength() {
        String [] fields = {
            decSystem, decUsername, decPassword, decNote, decUrl, decEmail,
            decTotp, decDate, decTags
        };
        long length = 0;
        for (String clear : fields) {
            if (clear != null) {
                length += encryptedLength(clear);
            }
        }
        return length;
    }

    /** @return the length of the text encrypt() gives for a value. */
    private static long encryptedLength(String clear) {
        // The IV, then the value padded to the next full block, in Base64
        long bytes = 16 + (utf8Length(clear) / 16 + 1) * 16;
        return (bytes + 2) / 3 * 4;
    }

    /** Counted without a copy of the text, which may be a long one. */
    private static long utf8Length(String text) {
        long length = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x80) {
                length += 1;
            } else if (c < 0x800 || Character.isSurrogate(c)) {
                // The two surrogates of a pair are 4 bytes together. One
                // alone becomes "?", so it counts for one byte too many.
                length += 2;
            } else {
                length += 3;
            }
        }
        return length;
    }

    private String decryptZeroIv(byte [] key, String encrypted) {
        String decrypted;
        byte [] decBytes;

        try {
            byte [] encBytes = Base64.decode(encrypted);

            SecretKeySpec skeySpec = new SecretKeySpec(key, "AES");  

            Cipher cipher = Cipher.getInstance(CBC);
            byte [] iv = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 };
            IvParameterSpec ivSpec = new IvParameterSpec(iv);
            
            cipher.init(Cipher.DECRYPT_MODE, skeySpec, ivSpec);
            decBytes = cipher.doFinal(encBytes);
            decrypted = new String(decBytes, 2, decBytes.length - 2, "UTF8");
        } catch (Exception ex) {
            ex.printStackTrace();
            return null;
        }

        return decrypted;
    }

    private String decryptEcb(byte [] key, String encrypted) {
        String decrypted;
        byte [] decBytes;

        try {
            byte [] encBytes = Base64.decode(encrypted);

            SecretKeySpec skeySpec = new SecretKeySpec(key, "AES");  
            //Cipher cipher = Cipher.getInstance("AES");
            Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, skeySpec);  
            decBytes = cipher.doFinal(encBytes);
            decrypted = new String(decBytes, 2, decBytes.length - 2, "UTF8");
        } catch (Exception ex) {
            ex.printStackTrace();
            return null;
        }

        return decrypted;
    }

    public long getId() {
        return id;
    }
    public void setId(long id) {
        this.id = id;
    }
    public String getEncSystem() {
        return encSystem;
    }
    public void setEncSystem(String encSystem) {
        this.encSystem = encSystem;
    }
    public String getEncUsername() {
        return encUsername;
    }
    public void setEncUsername(String encUsername) {
        this.encUsername = encUsername;
    }
    public String getEncPassword() {
        return encPassword;
    }
    public void setEncPassword(String encPassword) {
        this.encPassword = encPassword;
    }
    public String getDecSystem() {
        return decSystem;
    }
    public void setDecSystem(String decSystem) {
        this.decSystem = decSystem;
    }
    public String getDecUsername() {
        return decUsername;
    }
    public void setDecUsername(String decUsername) {
        this.decUsername = decUsername;
    }
    public String getDecPassword() {
        return decPassword;
    }
    public void setDecPassword(String decPassword) {
        this.decPassword = decPassword;
    }
    public String getEncNote() {
        return encNote;
    }
    public void setEncNote(String encNote) {
        this.encNote = encNote;
    }
    public String getEncUrl() {
        return encUrl;
    }
    public void setEncUrl(String encUrl) {
        this.encUrl = encUrl;
    }
    public String getDecNote() {
        return decNote;
    }
    public void setDecNote(String decNote) {
        this.decNote = decNote;
    }
    public String getDecUrl() {
        return decUrl;
    }
    public void setDecUrl(String decUrl) {
        this.decUrl = decUrl;
    }
    public String getEncEmail() {
        return encEmail;
    }
    public void setEncEmail(String encEmail) {
        this.encEmail = encEmail;
    }
    public String getEncTotp() {
        return encTotp;
    }
    public void setEncTotp(String encTotp) {
        this.encTotp = encTotp;
    }
    public String getEncDate() {
        return encDate;
    }
    public void setEncDate(String encDate) {
        this.encDate = encDate;
    }
    public String getDecEmail() {
        return decEmail;
    }
    public void setDecEmail(String decEmail) {
        this.decEmail = decEmail;
    }
    public String getDecTotp() {
        return decTotp;
    }
    public void setDecTotp(String decTotp) {
        this.decTotp = decTotp;
    }
    public String getDecDate() {
        return decDate;
    }
    public void setDecDate(String decDate) {
        this.decDate = decDate;
    }
    public String getEncPinned() {
        return encPinned;
    }
    public void setEncPinned(String encPinned) {
        this.encPinned = encPinned;
    }
    public String getDecPinned() {
        return decPinned;
    }
    public void setDecPinned(String decPinned) {
        this.decPinned = decPinned;
    }

    /**
     * @return whether the entry is pinned to the top of the lists. An entry
     *         that has no pin, or whose pin wasn't decrypted, isn't.
     */
    public boolean isPinned() {
        return "1".equals(decPinned);
    }
    public void setPinned(boolean pinned) {
        decPinned = pinned ? "1" : "0";
    }
    public String getEncTags() {
        return encTags;
    }
    public void setEncTags(String encTags) {
        this.encTags = encTags;
    }
    public String getDecTags() {
        return decTags;
    }
    public void setDecTags(String decTags) {
        this.decTags = decTags;
    }
}
