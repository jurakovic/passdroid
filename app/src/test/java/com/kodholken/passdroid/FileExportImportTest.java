package com.kodholken.passdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

/**
 * Round trip tests for exporting and importing the password database.
 */
public class FileExportImportTest {
    private static final String APP_VERSION = "3.0.0";
    // Low iteration count to keep the tests fast
    private static final int ITERATIONS = 1000;

    private static PasswordEntry createEntry(String system, String username,
                                             String password, String note,
                                             String url) {
        return createEntry(system, "", username, password, "", note, url, "");
    }

    private static PasswordEntry createEntry(String system, String email,
                                             String username, String password,
                                             String totp, String note,
                                             String url, String date) {
        PasswordEntry entry = new PasswordEntry();
        entry.setDecSystem(system);
        entry.setDecEmail(email);
        entry.setDecUsername(username);
        entry.setDecPassword(password);
        entry.setDecTotp(totp);
        entry.setDecNote(note);
        entry.setDecUrl(url);
        entry.setDecDate(date);
        entry.setDecTags("");
        return entry;
    }

    private static PasswordEntry pinned(PasswordEntry entry) {
        entry.setPinned(true);
        return entry;
    }

    private static PasswordEntry tagged(PasswordEntry entry, String tags) {
        entry.setDecTags(tags);
        return entry;
    }

    private static PasswordEntry [] createEntries() {
        return new PasswordEntry [] {
            createEntry("Mail", "user@example.com", "secret", "", ""),
            createEntry("Tom & Jerry's <\"shop\">", "a<b", "p]]>w&d<",
                        "line 1\nline 2", "https://example.com/?a=1&b=2"),
            createEntry("CDATA", "]]>", "]]]]>>", "x]]>y]]>", "]]"),
            createEntry("Unicode åäö", "ü", "€ß",
                        "", ""),
            pinned(tagged(createEntry("All fields", "alice@example.com", "alice",
                                      "pw", "JBSW Y3DP EHPK 3PXP", "note",
                                      "https://example.com", "2026-10-25T14:30"),
                          "Work, bank")),
            tagged(createEntry("Tags", "alice", "pw", "", ""),
                   "a]]>b, <tags>, x & y, Žaba 😀"),
            createEntry("Special <&>", "a]]>b@example.com", "", "",
                        "otpauth://totp/A:b?secret=JBSWY3DPEHPK3PXP&issuer=A",
                        "", "", "2001-02-03T04:05"),
            // Only a document type declaration before the root is rejected
            createEntry("<!DOCTYPE x>", "<!DOCTYPE", "<!DOCTYPE html>",
                        "<!-- x -->\n<!DOCTYPE html>", "")
        };
    }

    private static void assertEntriesEqual(PasswordEntry [] expected,
                                           PasswordEntry [] actual) {
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i].getDecSystem(), actual[i].getDecSystem());
            assertEquals(expected[i].getDecUsername(), actual[i].getDecUsername());
            assertEquals(expected[i].getDecPassword(), actual[i].getDecPassword());
            assertEquals(expected[i].getDecNote(), actual[i].getDecNote());
            assertEquals(expected[i].getDecUrl(), actual[i].getDecUrl());
            assertEquals(expected[i].getDecEmail(), actual[i].getDecEmail());
            assertEquals(expected[i].getDecTotp(), actual[i].getDecTotp());
            assertEquals(expected[i].getDecDate(), actual[i].getDecDate());
            assertEquals(expected[i].getDecTags(), actual[i].getDecTags());
            assertEquals(expected[i].getDecSystem(), expected[i].isPinned(),
                         actual[i].isPinned());
        }
    }

    @Test
    public void cleartextRoundTrip() throws Exception {
        PasswordEntry [] entries = createEntries();
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        new FileExporter(output, APP_VERSION).exportCleartext(entries);

        FileImporter importer = new FileImporter(output.toByteArray());
        assertFalse(importer.isEncrypted());
        importer.parse();
        assertEntriesEqual(entries, importer.getPasswordEntries());
    }

    @Test
    public void entryWithoutSystemIsNotExported() throws Exception {
        PasswordEntry entry = createEntry(null, "alice", "secret", "", "");

        try {
            new FileExporter(new ByteArrayOutputStream(), APP_VERSION).
                exportCleartext(new PasswordEntry [] { entry });
            fail("An entry without a system was exported");
        } catch (ExportException ex) {
            // Expected
        }
    }

    @Test
    public void fieldThatDidNotDecryptIsLeftOut() throws Exception {
        // What a decrypted copy of an entry with a damaged password has,
        // when the user exports anyway
        PasswordEntry entry = createEntry("Mail", "alice@example.com", "alice",
                                          null, "JBSWY3DPEHPK3PXP", "note",
                                          "https://example.com", "2026-10-25");
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        new FileExporter(output, APP_VERSION).exportCleartext(new PasswordEntry [] { entry });

        assertFalse(output.toString("UTF-8").contains("<password>"));
        FileImporter importer = new FileImporter(output.toByteArray());
        importer.parse();
        // The other fields are kept; the password imports empty
        entry.setDecPassword("");
        assertEntriesEqual(new PasswordEntry [] { entry }, importer.getPasswordEntries());
    }

    @Test
    public void cleartextIsUtf8() throws Exception {
        PasswordEntry [] entries = {
            createEntry("Zürich ✓ 𝄞", "ü@example.com", "ß", "€ 𝄞", "",
                        "Zürich ✓ 𝄞", "", "")
        };
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        new FileExporter(output, APP_VERSION).exportCleartext(entries);

        byte [] file = output.toByteArray();
        assertTrue(new String(file, StandardCharsets.UTF_8).contains("Zürich ✓ 𝄞"));
        // Valid UTF-8: decoding and encoding again gives the same bytes
        assertTrue(Arrays.equals(file, new String(file, StandardCharsets.UTF_8).
                                       getBytes(StandardCharsets.UTF_8)));
        FileImporter importer = new FileImporter(file);
        importer.parse();
        assertEntriesEqual(entries, importer.getPasswordEntries());
    }

    @Test
    public void invalidCharactersAreRemoved() throws Exception {
        // Control characters, e.g. in a pasted note, are not allowed in XML.
        // Tabs, line breaks and characters outside the BMP are.
        PasswordEntry [] entries = {
            createEntry("Sys\u0001tem", "a\u000Bb@example.com", "user\u0000",
                        "pass\uFFFEword", "JBSW\u001FY3DP",
                        "tab\tnew\nline \uD83D\uDE00 \uD800",
                        "https://example.com/\u0008", "2026-10-25T14:30")
        };
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        new FileExporter(output, APP_VERSION).exportCleartext(entries);

        FileImporter importer = new FileImporter(output.toByteArray());
        importer.parse();
        assertEntriesEqual(new PasswordEntry [] {
            createEntry("System", "ab@example.com", "user", "password",
                        "JBSWY3DP", "tab\tnew\nline \uD83D\uDE00 ",
                        "https://example.com/", "2026-10-25T14:30")
        }, importer.getPasswordEntries());
    }

    @Test
    public void fileWithDoctypeIsRejected() throws Exception {
        // An entity, e.g. one that expands to a lot of text, needs a
        // document type declaration
        String xml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<!DOCTYPE passdroid [<!ENTITY x \"expanded\">]>\n" +
            "<passdroid version=\"2.3\">\n" +
            "  <system name=\"Mail\">\n" +
            "    <username><![CDATA[alice]]></username>\n" +
            "    <password>&x;</password>\n" +
            "  </system>\n" +
            "</passdroid>\n";

        assertRejected(xml.getBytes("UTF-8"));
        assertRejected(("\uFEFF<!-- comment -->" + xml).getBytes("UTF-8"));

        // The file is read as UTF-8, whatever encoding it declares, so the
        // declaration can not be hidden in another encoding
        assertRejected(xml.replace("UTF-8", "UTF-16").getBytes("UTF-16"));
    }

    private static void assertRejected(byte [] file) throws Exception {
        FileImporter importer = new FileImporter(file);
        try {
            importer.parse(new ByteArrayInputStream(file));
            fail("A document type declaration was accepted");
        } catch (FileImporterException ex) {
            // Expected
        }
    }

    @Test
    public void fileWithoutNewFieldsImportsThemEmpty() throws Exception {
        // As exported before the email, 2FA secret and date were added
        String xml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<passdroid version=\"2.3\">\n" +
            "  <system name=\"Mail\">\n" +
            "    <username><![CDATA[alice]]></username>\n" +
            "    <password><![CDATA[secret]]></password>\n" +
            "    <note><![CDATA[note]]></note>\n" +
            "    <url><![CDATA[https://example.com]]></url>\n" +
            "  </system>\n" +
            "</passdroid>\n";

        FileImporter importer = new FileImporter(xml.getBytes("UTF-8"));
        importer.parse();
        assertEntriesEqual(new PasswordEntry [] {
            createEntry("Mail", "alice", "secret", "note", "https://example.com")
        }, importer.getPasswordEntries());

        // The current settings are kept
        assertNull(importer.getSettings());
        assertNull(importer.getVaultSettings());
    }

    private static int count(String text, String part) {
        return (text.length() - text.replace(part, "").length()) / part.length();
    }

    @Test
    public void exportCarriesThePins() throws Exception {
        PasswordEntry [] entries = {
            pinned(createEntry("First", "alice", "secret", "", "")),
            createEntry("Second", "bob", "secret", "", ""),
            pinned(createEntry("Third", "carol", "secret", "", ""))
        };
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        new FileExporter(output, APP_VERSION).exportCleartext(entries);

        // Only a pinned entry has the element, which an unpinned one leaves out
        String xml = output.toString("UTF-8");
        assertEquals(2, count(xml, "<pinned><![CDATA[true]]></pinned>"));
        assertEquals(2, count(xml, "<pinned>"));
        FileImporter importer = new FileImporter(output.toByteArray());
        importer.parse();
        assertEntriesEqual(entries, importer.getPasswordEntries());
        assertTrue(importer.getPasswordEntries()[0].isPinned());
        assertFalse(importer.getPasswordEntries()[1].isPinned());
    }

    @Test
    public void fileOfAnEarlierFormatImportsUnpinned() throws Exception {
        // Format 3, written before the pin existed, and a pin that isn't
        // "true", which doesn't pin
        String xml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<passdroid version=\"3\" app-version=\"3.2.0\">\n" +
            "  <system name=\"Mail\">\n" +
            "    <password><![CDATA[secret]]></password>\n" +
            "  </system>\n" +
            "  <system name=\"Bank\">\n" +
            "    <password><![CDATA[secret]]></password>\n" +
            "    <pinned><![CDATA[false]]></pinned>\n" +
            "  </system>\n" +
            "  <system name=\"Forum\">\n" +
            "    <password><![CDATA[secret]]></password>\n" +
            "    <pinned><![CDATA[1]]></pinned>\n" +
            "  </system>\n" +
            "</passdroid>\n";

        FileImporter importer = new FileImporter(xml.getBytes("UTF-8"));
        importer.parse();

        assertEquals(3, importer.getPasswordEntries().length);
        for (PasswordEntry entry : importer.getPasswordEntries()) {
            assertFalse(entry.getDecSystem(), entry.isPinned());
        }
    }

    @Test
    public void exportCarriesTheTags() throws Exception {
        PasswordEntry damaged = createEntry("Third", "carol", "secret", "", "");
        // What a decrypted copy has for tags that didn't decrypt, or that
        // the entry never had
        damaged.setDecTags(null);
        PasswordEntry [] entries = {
            tagged(createEntry("First", "alice", "secret", "", ""), "Work, bank"),
            createEntry("Second", "bob", "secret", "", ""), damaged
        };
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        new FileExporter(output, APP_VERSION).exportCleartext(entries);

        String xml = output.toString("UTF-8");
        assertEquals(1, count(xml, "<tags><![CDATA[Work, bank]]></tags>"));
        assertEquals(2, count(xml, "<tags>"));
        FileImporter importer = new FileImporter(output.toByteArray());
        importer.parse();
        damaged.setDecTags("");
        assertEntriesEqual(entries, importer.getPasswordEntries());
    }

    @Test
    public void importNormalizesTheTags() throws Exception {
        String xml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<passdroid version=\"5\" app-version=\"3.3.0\">\n" +
            "  <system name=\"Mail\">\n" +
            "    <tags><![CDATA[ Work, bank,,work ]]></tags>\n" +
            "  </system>\n" +
            "  <system name=\"Bank\">\n" +
            "    <tags> , </tags>\n" +
            "  </system>\n" +
            "</passdroid>\n";

        FileImporter importer = new FileImporter(xml.getBytes("UTF-8"));
        importer.parse();

        assertEntriesEqual(new PasswordEntry [] {
            tagged(createEntry("Mail", "", "", "", ""), "Work, bank"),
            createEntry("Bank", "", "", "", "")
        }, importer.getPasswordEntries());
    }

    @Test
    public void fileOfAnEarlierFormatImportsWithoutTags() throws Exception {
        // Format 4, written before the tags existed
        String xml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<passdroid version=\"4\" app-version=\"3.3.0\">\n" +
            "  <system name=\"Mail\">\n" +
            "    <username><![CDATA[alice]]></username>\n" +
            "    <password><![CDATA[secret]]></password>\n" +
            "    <pinned><![CDATA[true]]></pinned>\n" +
            "  </system>\n" +
            "</passdroid>\n";

        FileImporter importer = new FileImporter(xml.getBytes("UTF-8"));
        importer.parse();

        assertEntriesEqual(new PasswordEntry [] {
            pinned(createEntry("Mail", "alice", "secret", "", ""))
        }, importer.getPasswordEntries());
        assertEquals("", importer.getPasswordEntries()[0].getDecTags());
    }

    private static Map<String, String> createSettings() {
        Map<String, String> settings = new HashMap<String, String>();
        settings.put("theme", "dark");
        settings.put("close_logout", "false");
        settings.put("logout_delay", "300");
        settings.put("odd <&\"'>", "<&\"'>");
        return settings;
    }

    @Test
    public void settingsRoundTrip() throws Exception {
        PasswordEntry [] entries = createEntries();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        FileExporter exporter = new FileExporter(output, APP_VERSION);
        exporter.setSettings(createSettings());
        exporter.exportCleartext(entries);

        FileImporter importer = new FileImporter(output.toByteArray());
        importer.parse();
        assertEntriesEqual(entries, importer.getPasswordEntries());
        assertEquals(createSettings(), importer.getSettings());

        // Encrypted
        MasterKey masterKey = MasterKey.create("master password", ITERATIONS);
        output = new ByteArrayOutputStream();
        exporter = new FileExporter(output, APP_VERSION);
        exporter.setSettings(createSettings());
        exporter.exportEncrypted(masterKey.getKey(),
                                 MasterKey.getSalt(masterKey.getRecord()),
                                 MasterKey.getIterations(masterKey.getRecord()),
                                 entries);

        importer = new FileImporter(output.toByteArray());
        importer.parseEncrypted(masterKey.getKey());
        assertEntriesEqual(entries, importer.getPasswordEntries());
        assertEquals(createSettings(), importer.getSettings());
    }

    private static Map<String, String> createVaultSettings() {
        Map<String, String> settings = new HashMap<String, String>();
        settings.put("start_view", "codes");
        return settings;
    }

    @Test
    public void vaultSettingsRoundTrip() throws Exception {
        PasswordEntry [] entries = createEntries();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        FileExporter exporter = new FileExporter(output, APP_VERSION);
        exporter.setVaultSettings(createVaultSettings());
        exporter.setSettings(createSettings());
        exporter.exportCleartext(entries);

        // After the entries, and apart from the app's settings
        String xml = output.toString("UTF-8");
        assertTrue(xml, xml.indexOf("<vault-settings>") > xml.lastIndexOf("</system>"));
        assertTrue(xml, xml.indexOf("<vault-settings>") < xml.indexOf("<settings>"));
        assertTrue(xml, xml.contains("  <vault-settings>\n" +
                                     "    <setting name=\"start_view\">codes</setting>\n" +
                                     "  </vault-settings>\n"));

        FileImporter importer = new FileImporter(output.toByteArray());
        importer.parse();
        assertEntriesEqual(entries, importer.getPasswordEntries());
        assertEquals(createVaultSettings(), importer.getVaultSettings());
        assertEquals(createSettings(), importer.getSettings());
        assertFalse(importer.getSettings().containsKey("start_view"));

        // Encrypted
        MasterKey masterKey = MasterKey.create("master password", ITERATIONS);
        output = new ByteArrayOutputStream();
        exporter = new FileExporter(output, APP_VERSION);
        exporter.setVaultSettings(createVaultSettings());
        exporter.setSettings(createSettings());
        exporter.exportEncrypted(masterKey.getKey(),
                                 MasterKey.getSalt(masterKey.getRecord()),
                                 MasterKey.getIterations(masterKey.getRecord()),
                                 entries);

        importer = new FileImporter(output.toByteArray());
        importer.parseEncrypted(masterKey.getKey());
        assertEntriesEqual(entries, importer.getPasswordEntries());
        assertEquals(createVaultSettings(), importer.getVaultSettings());
        assertEquals(createSettings(), importer.getSettings());
    }

    @Test
    public void unknownElementsAreSkipped() throws Exception {
        // As a version before <vault-settings> reads it: the entries and the
        // settings are imported, the element it doesn't know is skipped
        String xml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<passdroid version=\"4\" app-version=\"3.2.0\">\n" +
            "  <system name=\"Mail\">\n" +
            "    <username><![CDATA[alice]]></username>\n" +
            "    <password><![CDATA[secret]]></password>\n" +
            "  </system>\n" +
            "  <later>\n" +
            "    <setting name=\"x\">y</setting>\n" +
            "  </later>\n" +
            "  <settings>\n" +
            "    <setting name=\"font\">monospace</setting>\n" +
            "  </settings>\n" +
            "</passdroid>\n";

        FileImporter importer = new FileImporter(xml.getBytes("UTF-8"));
        importer.parse();
        assertEntriesEqual(new PasswordEntry [] {
            createEntry("Mail", "alice", "secret", "", "")
        }, importer.getPasswordEntries());
        assertEquals(Collections.singletonMap("font", "monospace"), importer.getSettings());
        assertNull(importer.getVaultSettings());
    }

    @Test
    public void settingsWithoutNameAreIgnored() throws Exception {
        String xml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<passdroid version=\"2.3\">\n" +
            "  <settings>\n" +
            "    <setting>dark</setting>\n" +
            "    <setting name=\"font\">monospace</setting>\n" +
            "    <other name=\"theme\">dark</other>\n" +
            "  </settings>\n" +
            "</passdroid>\n";

        FileImporter importer = new FileImporter(xml.getBytes("UTF-8"));
        importer.parse();
        assertEquals(0, importer.getPasswordEntries().length);

        Map<String, String> expected = new HashMap<String, String>();
        expected.put("font", "monospace");
        assertEquals(expected, importer.getSettings());
    }

    private static byte [] exportEncrypted(MasterKey masterKey,
                                           PasswordEntry [] entries) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new FileExporter(output, APP_VERSION).exportEncrypted(
                masterKey.getKey(),
                MasterKey.getSalt(masterKey.getRecord()),
                MasterKey.getIterations(masterKey.getRecord()),
                entries);
        return output.toByteArray();
    }

    private static FileImporterException assertDecryptionFails(byte [] file, byte [] key) {
        try {
            new FileImporter(file).parseEncrypted(key);
            fail("Expected FileImporterException");
            return null;
        } catch (FileImporterException ex) {
            return ex;
        }
    }

    private static FileImporterException assertDecryptionFails(byte [] file, String password) {
        try {
            new FileImporter(file).parseEncryptedWithPassword(password);
            fail("Expected FileImporterException");
            return null;
        } catch (FileImporterException ex) {
            return ex;
        }
    }

    @Test
    public void encryptedRoundTrip() throws Exception {
        PasswordEntry [] entries = createEntries();
        MasterKey masterKey = MasterKey.create("master password", ITERATIONS);
        byte [] file = exportEncrypted(masterKey, entries);

        assertEquals('s', file[0]);
        assertEquals('q', file[1]);
        assertEquals('2', file[2]);

        FileImporter importer = new FileImporter(file);
        assertTrue(importer.isEncrypted());
        importer.parseEncrypted(masterKey.getKey());
        assertEntriesEqual(entries, importer.getPasswordEntries());

        importer = new FileImporter(file);
        importer.parseEncryptedWithPassword("master password");
        assertEntriesEqual(entries, importer.getPasswordEntries());
    }

    @Test
    public void encryptedWithWrongKeyFails() throws Exception {
        byte [] file = exportEncrypted(
                MasterKey.create("master password", ITERATIONS), createEntries());

        assertTrue(assertDecryptionFails(file,
                MasterKey.create("master password", ITERATIONS).getKey()).isWrongKey());
        assertTrue(assertDecryptionFails(file, "wrong password").isWrongKey());
    }

    @Test
    public void encryptedFileOfNewerFormatIsNotAWrongKey() throws Exception {
        MasterKey masterKey = MasterKey.create("master password", ITERATIONS);
        byte [] file = encrypt(masterKey,
                createFile(String.valueOf(FileExporter.FORMAT_VERSION + 1), "Mail"));

        // Another password would not help
        assertFalse(assertDecryptionFails(file, masterKey.getKey()).isWrongKey());
        assertFalse(assertDecryptionFails(file, "master password").isWrongKey());
        assertTrue(assertDecryptionFails(file, "wrong password").isWrongKey());
    }

    /**
     * @return an encrypted export of any XML, see FileExporter.exportEncrypted().
     */
    private static byte [] encrypt(MasterKey masterKey, byte [] xml) throws Exception {
        byte [] salt = MasterKey.getSalt(masterKey.getRecord());
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        header.write(FileExporter.ENCRYPTED_SIGNATURE);
        header.write(java.nio.ByteBuffer.allocate(4)
                .putInt(MasterKey.getIterations(masterKey.getRecord())).array());
        header.write(salt.length);
        header.write(salt);

        byte [] nonce = new byte[Crypto.GCM_NONCE_LENGTH];
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        file.write(header.toByteArray());
        file.write(nonce);
        file.write(Crypto.encryptAesGcm(masterKey.getKey(), nonce, xml,
                                        header.toByteArray()));
        return file.toByteArray();
    }

    @Test
    public void modifiedEncryptedFileIsRejected() throws Exception {
        byte [] file = exportEncrypted(
                MasterKey.create("master password", ITERATIONS), createEntries());

        // Modified data, which can not be told from a wrong key
        byte [] modified = file.clone();
        modified[modified.length - 20] ^= 1;
        assertTrue(assertDecryptionFails(modified, "master password").isWrongKey());

        // Modified salt, which is authenticated as well
        modified = file.clone();
        modified[10] ^= 1;
        assertTrue(assertDecryptionFails(modified, "master password").isWrongKey());

        // Truncated file
        assertFalse(assertDecryptionFails(java.util.Arrays.copyOf(file, 20),
                                          "master password").isWrongKey());
    }

    @Test
    public void unreasonableIterationCountIsRejected() throws Exception {
        byte [] file = exportEncrypted(
                MasterKey.create("master password", ITERATIONS), createEntries());

        file[3] = 0x7f;
        file[4] = (byte) 0xff;
        file[5] = (byte) 0xff;
        file[6] = (byte) 0xff;
        assertDecryptionFails(file, "master password");
    }

    @Test
    public void legacyEncryptedRoundTrip() throws Exception {
        PasswordEntry [] entries = createEntries();
        byte [] key = Crypto.hmacFromPassword("master password");
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        new FileExporter(output, APP_VERSION).exportEncryptedLegacy(key, entries);
        byte [] file = output.toByteArray();
        assertEquals('t', file[2]);

        FileImporter importer = new FileImporter(file);
        assertTrue(importer.isEncrypted());
        importer.parseEncrypted(key);
        assertEntriesEqual(entries, importer.getPasswordEntries());

        importer = new FileImporter(file);
        importer.parseEncryptedWithPassword("master password");
        assertEntriesEqual(entries, importer.getPasswordEntries());

        assertTrue(assertDecryptionFails(file, "wrong password").isWrongKey());
    }

    @Test
    public void exportHasFormatVersion() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new FileExporter(output, APP_VERSION).exportCleartext(createEntries());

        String xml = output.toString("UTF-8");
        assertTrue(xml, xml.contains("<passdroid version=\"" +
                                     FileExporter.FORMAT_VERSION +
                                     "\" app-version=\"" + APP_VERSION + "\">"));
    }

    @Test
    public void formatVersionOfEarlierFiles() throws Exception {
        // The version of the app that exported the file
        assertEquals(1, FileImporter.getFormatVersion("0.9"));
        assertEquals(1, FileImporter.getFormatVersion("1.6"));
        assertEquals(2, FileImporter.getFormatVersion("1.7"));
        assertEquals(2, FileImporter.getFormatVersion("2.3"));
        assertEquals(3, FileImporter.getFormatVersion("2.4"));
        // The format version
        assertEquals(3, FileImporter.getFormatVersion("3"));
        assertEquals(4, FileImporter.getFormatVersion("4"));
        assertEquals(5, FileImporter.getFormatVersion("5"));
    }

    @Test
    public void filesOfEarlierVersionsAreImported() throws Exception {
        // Passdroid 1.6 and earlier did not escape the system name
        assertImported("1.6", "Tom & Jerry", "Tom & Jerry");
        assertImported("2.3", "Tom &amp; Jerry", "Tom & Jerry");
        assertImported("2.4", "Tom &amp; Jerry", "Tom & Jerry");
        assertImported("3", "Tom &amp; Jerry", "Tom & Jerry");
        assertImported("4", "Tom &amp; Jerry", "Tom & Jerry");
        assertImported("5", "Tom &amp; Jerry", "Tom & Jerry");
    }

    @Test
    public void newerFileFormatIsRejected() throws Exception {
        assertImportRejected(String.valueOf(FileExporter.FORMAT_VERSION + 1));
        // No later app versions were written to files
        assertImportRejected("2.5");
        assertImportRejected("3.0");
        // Invalid versions
        assertImportRejected("0");
        assertImportRejected("3.0.0");
        assertImportRejected("x");
    }

    @Test
    public void ownFilesHaveNoFormat() throws Exception {
        // Also after a byte order mark and whitespace
        for (String start : new String [] { "", "\uFEFF", " \r\n", "\uFEFF\n" }) {
            String xml = start + new String(createFile("5", "Mail"), StandardCharsets.UTF_8).
                                 replaceFirst("<\\?xml.*\\?>\n", "");
            FileImporter importer = new FileImporter(xml.getBytes(StandardCharsets.UTF_8));
            importer.parse();

            assertNull(importer.getFormat());
            assertEquals(0, importer.getSkipped());
            assertEquals(1, importer.getPasswordEntries().length);
        }
    }

    @Test
    public void fileOfAnotherPasswordManagerIsImported() throws Exception {
        String csv = "type,name,url,username,password,note,totp,createTime\n" +
                     "login,Mail,https://example.com,alice,secret,note,,\n" +
                     "creditCard,Visa,,,,,,\n";
        FileImporter importer = new FileImporter(csv.getBytes(StandardCharsets.UTF_8));
        assertFalse(importer.isEncrypted());
        importer.parse();

        assertEquals("Proton Pass CSV", importer.getFormat());
        assertFalse(importer.isAuthenticatorExport());
        assertEquals(1, importer.getSkipped());
        assertEntriesEqual(new PasswordEntry [] {
            createEntry("Mail", "alice", "secret", "note", "https://example.com")
        }, importer.getPasswordEntries());
        assertNull(importer.getSettings());
        assertNull(importer.getVaultSettings());
    }

    @Test
    public void fileOfAnAuthenticatorAppIsImported() throws Exception {
        String json = "{\"version\":1,\"header\":{},\"db\":{\"entries\":[" +
                      "{\"type\":\"totp\",\"issuer\":\"Mail\",\"name\":\"alice\"," +
                      "\"info\":{\"secret\":\"JBSWY3DPEHPK3PXP\"}}," +
                      "{\"type\":\"steam\",\"name\":\"bob\"}]}}";
        FileImporter importer = new FileImporter(json.getBytes(StandardCharsets.UTF_8));
        assertFalse(importer.isEncrypted());
        importer.parse();

        assertEquals("Aegis", importer.getFormat());
        assertTrue(importer.isAuthenticatorExport());
        assertEquals(1, importer.getSkipped());
        assertEquals(1, importer.getPasswordEntries().length);
        assertEquals("JBSWY3DPEHPK3PXP", importer.getPasswordEntries()[0].getDecTotp());
        assertNull(importer.getSettings());
        assertNull(importer.getVaultSettings());
    }

    @Test
    public void encryptedFileOfAnotherAppHasAFormatBeforeItIsOpened() throws Exception {
        FileImporter importer = new FileImporter(
                EncryptedExportTest.resource("bitwarden_encrypted_export.json"));
        assertTrue(importer.isEncrypted());
        assertEquals("Bitwarden JSON", importer.getEncryptedFormat());
        assertNull(importer.getFormat());
        assertNull(importer.getPasswordEntries());

        try {
            importer.parseEncryptedWithPassword("b");
            fail("Wrong password accepted");
        } catch (FileImporterException ex) {
            assertTrue(ex.isWrongKey());
        }

        // The same importer takes another password
        importer.parseEncryptedWithPassword("a");
        assertEquals("Bitwarden JSON", importer.getFormat());
        assertEquals(1, importer.getPasswordEntries().length);
        assertNull(importer.getSettings());
        assertNull(importer.getVaultSettings());
        // Still, so that the screens don't offer to delete it
        assertTrue(importer.isEncrypted());
    }

    @Test
    public void otherFilesHaveNoEncryptedFormat() throws Exception {
        FileImporter own = new FileImporter(exportEncrypted(
                MasterKey.create("master password", ITERATIONS), createEntries()));
        assertTrue(own.isEncrypted());
        assertNull(own.getEncryptedFormat());

        for (String text : new String [] {
                 "name,url,username,password\nMail,,alice,secret\n",
                 "{\"encrypted\":false,\"items\":[]}", "{\"encrypted\":true", "<passdroid/>" }) {
            FileImporter importer = new FileImporter(text.getBytes(StandardCharsets.UTF_8));
            assertFalse(text, importer.isEncrypted());
            assertNull(text, importer.getEncryptedFormat());
        }
    }

    @Test
    public void fileWithAnEntryTooLargeToLoadIsRefused() throws Exception {
        char [] note = new char[1500000];
        Arrays.fill(note, 'x');
        String large = new String(note);
        PasswordEntry [] entries = {
            createEntry("Mail", "alice", "secret", "", ""),
            createEntry("Large", "alice", "secret", large, "")
        };

        ByteArrayOutputStream cleartext = new ByteArrayOutputStream();
        new FileExporter(cleartext, APP_VERSION).exportCleartext(entries);
        assertTooLarge(cleartext.toByteArray(), null, null);

        // Not as a wrong key, since another password wouldn't help
        MasterKey masterKey = MasterKey.create("master password", ITERATIONS);
        byte [] encrypted = exportEncrypted(masterKey, entries);
        assertTooLarge(encrypted, masterKey.getKey(), null);
        assertTooLarge(encrypted, null, "master password");

        // Nor in the format that isn't authenticated
        byte [] key = Crypto.hmacFromPassword("master password");
        ByteArrayOutputStream legacy = new ByteArrayOutputStream();
        new FileExporter(legacy, APP_VERSION).exportEncryptedLegacy(key, entries);
        assertTooLarge(legacy.toByteArray(), key, null);
        assertTooLarge(legacy.toByteArray(), null, "master password");

        // Another password manager's
        String csv = "name,url,username,password,note\n" +
                     "Mail,https://example.com,alice,secret,\n" +
                     "Large,https://example.com,alice,secret," + large + "\n";
        assertTooLarge(csv.getBytes(StandardCharsets.UTF_8), null, null);
    }

    /** @param key and password at most one, both null for a file in the clear. */
    private static void assertTooLarge(byte [] file, byte [] key, String password) {
        FileImporter importer = new FileImporter(file);
        try {
            if (key != null) {
                importer.parseEncrypted(key);
            } else if (password != null) {
                importer.parseEncryptedWithPassword(password);
            } else {
                importer.parse();
            }
            fail("An entry too large to load was accepted");
        } catch (FileImporterException ex) {
            assertFalse(ex.isWrongKey());
            assertTrue(ex.getMessage(), ex.getMessage().contains("more than 1.5 MB of text"));
        }
        // The import screen offers a file that has entries
        assertNull(importer.getPasswordEntries());
    }

    private static byte [] createFile(String version, String systemName)
            throws Exception {
        String xml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<passdroid version=\"" + version + "\">\n" +
            "  <system name=\"" + systemName + "\">\n" +
            "    <username>alice</username>\n" +
            "    <password>secret</password>\n" +
            "  </system>\n" +
            "</passdroid>\n";
        return xml.getBytes("UTF-8");
    }

    private static void assertImported(String version, String systemName,
                                       String expected) throws Exception {
        FileImporter importer = new FileImporter(createFile(version, systemName));
        importer.parse();
        assertEntriesEqual(new PasswordEntry [] {
            createEntry(expected, "alice", "secret", "", "")
        }, importer.getPasswordEntries());
    }

    private static void assertImportRejected(String version) throws Exception {
        FileImporter importer = new FileImporter(createFile(version, "Mail"));
        try {
            importer.parse();
            fail("Version " + version + " was accepted");
        } catch (FileImporterException ex) {
            // Expected
        }
    }
}
