package com.kodholken.passdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.TimeZone;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Tests the entry made of another password manager's item, the same for every
 * format, and the files that are refused. The tests of the formats use the
 * helpers here.
 */
public class ThirdPartyImporterTest {
    static final String SECRET = "JBSWY3DPEHPK3PXP";
    private static final String UNKNOWN = "Unknown format. ";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private TimeZone timeZone;

    @Before
    public void setTimeZone() {
        timeZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("GMT+02:00"));
    }

    @After
    public void restoreTimeZone() {
        TimeZone.setDefault(timeZone);
    }

    static ThirdPartyImporter.Items parse(String text) throws Exception {
        return ThirdPartyImporter.parse(text.getBytes(StandardCharsets.UTF_8));
    }

    /** @return the entries of a file, each as fields() gives it. */
    static String [] entries(String text) throws Exception {
        return entries(parse(text).toPasswordEntries());
    }

    static String [] entries(PasswordEntry [] entries) {
        String [] result = new String[entries.length];
        for (int i = 0; i < entries.length; i++) {
            result[i] = fields(entries[i]);
        }
        return result;
    }

    /** @return the only entry of a file, as fields() gives it. */
    static String entry(String text) throws Exception {
        String [] entries = entries(text);
        assertEquals(1, entries.length);
        return entries[0];
    }

    /**
     * @return every field of an entry that isn't empty, one per line. A field
     *         that is null shows as such; an import sets every field.
     */
    private static String fields(PasswordEntry entry) {
        String [] [] fields = {
            { "system", entry.getDecSystem() }, { "email", entry.getDecEmail() },
            { "username", entry.getDecUsername() }, { "password", entry.getDecPassword() },
            { "totp", entry.getDecTotp() }, { "url", entry.getDecUrl() },
            { "date", entry.getDecDate() }, { "tags", entry.getDecTags() },
            { "pinned", entry.isPinned() ? "yes" : "" }, { "note", entry.getDecNote() }
        };
        StringBuilder result = new StringBuilder();
        for (String [] field : fields) {
            if (!"".equals(field[1])) {
                result.append(result.length() > 0 ? "\n" : "").append(field[0]).
                       append(": ").append(field[1]);
            }
        }
        return result.toString();
    }

    static String lines(String ... lines) {
        return String.join("\n", lines);
    }

    /**
     * Check that a file is refused with a message, without the file's text in
     * it or a cause that may have it.
     *
     * @param message the start of the expected message.
     */
    static void assertRefused(String message, byte [] data) {
        try {
            ThirdPartyImporter.parse(data);
            fail("The file was accepted");
        } catch (FileImporterException ex) {
            assertTrue(ex.getMessage(), ex.getMessage().startsWith(message));
            assertFalse(ex.getMessage(), ex.getMessage().contains("s3cret"));
            assertNull(ex.getCause());
            assertFalse(ex.isWrongKey());
        }
    }

    static void assertRefused(String message, String text) {
        assertRefused(message, text.getBytes(StandardCharsets.UTF_8));
    }

    /** @return the entry of an item in fields() form. */
    private static String fieldsOf(ThirdPartyEntry entry) {
        return fields(entry.toPasswordEntry(false));
    }

    @Test
    public void everyFieldIsSet() {
        assertEquals("system: Imported", fieldsOf(new ThirdPartyEntry()));
    }

    @Test
    public void systemIsTheNameOnOneLine() {
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setName("  My \r\n bank  account\n");
        entry.addUrl("https://example.com");
        assertEquals(lines("system: My bank  account", "url: https://example.com"),
                     fieldsOf(entry));
    }

    @Test
    public void systemWithoutANameIsTheHostOrTheApp() {
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setName(" ");
        entry.addUrl("androidapp://com.example.my_app");
        assertEquals(lines("system: com.example.my_app", "note: App: com.example.my_app"),
                     fieldsOf(entry));

        entry.addUrl("https://www.Example.com/login");
        assertEquals(lines("system: example.com", "url: https://www.Example.com/login",
                           "note: App: com.example.my_app"),
                     fieldsOf(entry));
    }

    @Test
    public void firstUrlWithAHostIsTheUrl() {
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setName("Mail");
        entry.addUrl("http://");
        entry.addUrl("https://");
        entry.addUrl("");
        entry.addUrl("my router");
        entry.addUrl(" example.com ");
        entry.addUrl("android://aB-_c==@com.example.my_app/");
        entry.addUrl("https://example.org");
        entry.addUrl("example.com");
        assertEquals(lines("system: Mail", "url: example.com",
                           "note: URL: my router", "App: com.example.my_app",
                           "URL: https://example.org"),
                     fieldsOf(entry));
    }

    @Test
    public void webAddressThatIsNoValidUriIsTheUrlToo() {
        // Browsers leave these characters in a query as they are
        String [] urls = {
            "https://www.Example.com/login?next=a|b", "HTTP://example.com:8080/{a}",
            "https://alice@example.com/a b", "https://alice:p@ss@example.com/",
            "example.com:8080", "https://example.com/@alice", "https://example.com/?a@b|c"
        };
        for (String url : urls) {
            ThirdPartyEntry entry = new ThirdPartyEntry();
            entry.addUrl(url);
            assertEquals(lines("system: example.com", "url: " + url), fieldsOf(entry));
        }

        // A host that isn't valid either
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.addUrl("http://alice:s3cret@my_server:81/");
        assertEquals(lines("system: my_server", "url: http://alice:s3cret@my_server:81/"),
                     fieldsOf(entry));
        entry = new ThirdPartyEntry();
        entry.addUrl("http://[fe80::1]:81/a|b");
        assertEquals(lines("system: [fe80::1]", "url: http://[fe80::1]:81/a|b"),
                     fieldsOf(entry));
        entry = new ThirdPartyEntry();
        entry.addUrl("https://žaba.example/");
        assertEquals(lines("system: žaba.example", "url: https://žaba.example/"),
                     fieldsOf(entry));

        // The first one, if none has a host
        entry = new ThirdPartyEntry();
        entry.setName("Mail");
        entry.addUrl("my router");
        entry.addUrl("https://example.com/?a|b");
        entry.addUrl("https://example.org/?a|b");
        assertEquals(lines("system: Mail", "url: https://example.com/?a|b",
                           "note: URL: my router", "URL: https://example.org/?a|b"),
                     fieldsOf(entry));

        // One with a host comes before it
        entry.addUrl("https://example.net");
        assertEquals(lines("system: Mail", "url: https://example.net",
                           "note: URL: my router", "URL: https://example.com/?a|b",
                           "URL: https://example.org/?a|b"),
                     fieldsOf(entry));
    }

    @Test
    public void addressWithoutAHostGoesIntoTheNote() {
        String [] urls = {
            "https://alice:s3cret@/", "https://alice:s3cret@", "https://alice:12@/",
            "https://alice@/a|b", "https://alice%3As3cret%40example.com/",
            // A "#", "/" or "?" in the password that isn't escaped
            "http://admin:pa#ss@192.168.1.1/", "http://admin:pa/ss@192.168.1.1/",
            "http://admin:pa?ss@192.168.1.1/",
            // Several lines in one value
            "https://example.com\nhttps://example.org", "https://example.com/\nhttps://example.org/",
            // Links of apps without a package
            "android://hash@/", "androidapp://alice:s3cret@/"
        };
        for (String url : urls) {
            ThirdPartyEntry entry = new ThirdPartyEntry();
            entry.addUrl(url);
            assertEquals(lines("system: Imported", "note: URL: " + url), fieldsOf(entry));
        }
    }

    @Test
    public void loginInAnAddressIsNotTheSystem() {
        // Each reads as an address with another host: with an unescaped "#",
        // "/" or "?" the login or a part of the password is in its place
        String [] urls = {
            "http://admin:12#ss@192.168.1.1/", "http://admin:12/s|s@192.168.1.1/",
            "admin:12?ss@192.168.1.1", "ftp://admin:12/ss@192.168.1.1/",
            "https://alice:p@ss.word/x@example.com/", "https://alice:p@ss.word/x|y@example.com/",
            "http://domain/alice:s3cret@example.com/"
        };
        for (String url : urls) {
            ThirdPartyEntry entry = new ThirdPartyEntry();
            entry.addUrl(url);
            assertEquals(lines("system: Imported", "url: " + url), fieldsOf(entry));
        }
    }

    @Test
    public void firstValidSecretIsTheSecret() {
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setName("Mail");
        entry.addSecret(" ");
        entry.addSecret("steam://" + SECRET);
        // Only the key is kept, as for a scanned code
        entry.addSecret("otpauth://totp/Mail:alice?secret=" + SECRET + "&issuer=Mail");
        entry.addSecret("GEZDGNBVGY3TQOJQ");
        assertEquals(lines("system: Mail", "totp: " + SECRET,
                           "note: 2FA: steam://" + SECRET, "2FA: GEZDGNBVGY3TQOJQ"),
                     fieldsOf(entry));

        // Another period than the usual one keeps the link
        String uri = "otpauth://totp/Mail?secret=" + SECRET + "&period=60";
        entry = new ThirdPartyEntry();
        entry.addSecret(uri);
        assertEquals(lines("system: Imported", "totp: " + uri), fieldsOf(entry));
    }

    @Test
    public void noteHasTheOtherValuesBelowTheItemsOwn() {
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setName("Mail");
        entry.setNote("first\r\nsecond\rthird");
        entry.addLine("PIN", "1234");
        entry.addLine("Empty", " ");
        entry.addLine("", "no label");
        entry.addLine(" Address ", "street\r\ncity");
        assertEquals(lines("system: Mail", "note: first", "second", "third", "PIN: 1234",
                           "no label", "Address: street", "city"),
                     fieldsOf(entry));
    }

    @Test
    public void noteSaysThatAPasskeyIsNotImported() {
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setName("Mail");
        entry.setPasskey(true);
        entry.addUrl("https://example.com");
        entry.addUrl("https://example.org");
        assertEquals(lines("system: Mail", "url: https://example.com",
                           "note: URL: https://example.org", "Passkey: not imported"),
                     fieldsOf(entry));
    }

    @Test
    public void foldersAndTagsBecomeTags() {
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setName("Mail");
        entry.addFolder(" Work / Servers, old //");
        entry.addFolder("");
        entry.addFolder("/");
        entry.addTag("mail, private");
        entry.addTag("MAIL PRIVATE");
        entry.setArchived(true);
        assertEquals(lines("system: Mail", "tags: Work/Servers old, mail private, Archived"),
                     fieldsOf(entry));
    }

    @Test
    public void vaultIsATagOnlyIfThereAreSeveral() {
        ThirdPartyImporter.Items items = new ThirdPartyImporter.Items("Test");
        for (int i = 0; i < 2; i++) {
            ThirdPartyEntry entry = new ThirdPartyEntry();
            entry.setVault("Private, old");
            items.entries.add(entry);
        }
        assertEquals("", items.toPasswordEntries()[0].getDecTags());

        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setVault("Work");
        items.entries.add(entry);
        PasswordEntry [] entries = items.toPasswordEntries();
        assertEquals("Private old", entries[0].getDecTags());
        assertEquals("Private old", entries[1].getDecTags());
        assertEquals("Work", entries[2].getDecTags());
    }

    @Test
    public void dateIsTheLocalTimeOfTheCreation() {
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setCreated(1700000000000L);  // 2023-11-14 22:13:20 UTC
        assertEquals("2023-11-15T00:13", entry.toPasswordEntry(false).getDecDate());
        entry.setCreated(0);
        assertEquals("", entry.toPasswordEntry(false).getDecDate());
    }

    @Test
    public void parsesIsoTimes() {
        long time = 1700000000000L;
        assertEquals(time, ThirdPartyEntry.parseIsoTime("2023-11-14T22:13:20Z"));
        assertEquals(time, ThirdPartyEntry.parseIsoTime(" 2023-11-14T22:13:20 "));
        assertEquals(time, ThirdPartyEntry.parseIsoTime("2023-11-14T22:13:20.1234567Z"));
        assertEquals(time, ThirdPartyEntry.parseIsoTime("2023-11-15T00:13:20+02:00"));
        assertEquals(0, ThirdPartyEntry.parseIsoTime(""));
        assertEquals(0, ThirdPartyEntry.parseIsoTime("2023-11-14"));
        assertEquals(0, ThirdPartyEntry.parseIsoTime("yesterday"));
    }

    @Test
    public void jsonNullIsNoText() throws Exception {
        JSONObject object = new JSONObject(
                "{\"a\":null,\"b\":\"text\",\"c\":7,\"d\":true,\"e\":{},\"f\":[1]}");
        assertEquals("", ThirdPartyImporter.string(object, "a"));
        assertEquals("text", ThirdPartyImporter.string(object, "b"));
        assertEquals("7", ThirdPartyImporter.string(object, "c"));
        assertEquals("true", ThirdPartyImporter.string(object, "d"));
        assertEquals("", ThirdPartyImporter.string(object, "e"));
        assertEquals("", ThirdPartyImporter.string(object, "f"));
        assertEquals("", ThirdPartyImporter.string(object, "missing"));
    }

    @Test
    public void jsonListsGiveTheirObjects() throws Exception {
        JSONObject object = new JSONObject(
                "{\"list\":[{\"a\":1},null,\"text\",{\"a\":2}],\"null\":null,\"text\":\"[]\"}");
        assertEquals(2, ThirdPartyImporter.objects(object, "list").size());
        assertEquals(2, ThirdPartyImporter.objects(object, "list").get(1).getInt("a"));
        assertEquals(0, ThirdPartyImporter.objects(object, "null").size());
        assertEquals(0, ThirdPartyImporter.objects(object, "text").size());
        assertEquals(0, ThirdPartyImporter.objects(object, "missing").size());

        assertEquals(Arrays.asList("text"), ThirdPartyImporter.strings(object, "list"));
        assertEquals(0, ThirdPartyImporter.strings(object, "null").size());
        assertEquals(0, ThirdPartyImporter.strings(object, "missing").size());
    }

    private byte [] readZip(String ... names) throws Exception {
        File file = folder.newFile();
        ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file));
        for (String name : names) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(("content of " + name).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        zip.close();
        try (FileChannel channel = FileChannel.open(file.toPath())) {
            return ThirdPartyImporter.readZip(channel, 1000);
        }
    }

    @Test
    public void zipFilesHoldTheEntriesInOneFile() throws Exception {
        assertEquals("content of export.data", new String(
                readZip("export.attributes", "files/a___data.json", "export.data"), "UTF-8"));
        assertEquals("content of Proton Pass/data.json", new String(
                readZip("Proton Pass/data.json", "Proton Pass/files/a.pdf"), "UTF-8"));
        assertEquals("content of Proton Pass/data.pgp", new String(
                readZip("Proton Pass/files/a.pdf", "Proton Pass/data.pgp"), "UTF-8"));
        assertEquals("content of data.json", new String(
                readZip("attachments/1/a.pdf", "data.json"), "UTF-8"));
    }

    @Test
    public void otherZipFilesAreRefused() throws Exception {
        assertZipRefused(UNKNOWN, "holiday.jpg", "files/data.json");
        assertZipRefused(UNKNOWN);
    }

    private void assertZipRefused(String message, String ... names) throws Exception {
        try {
            readZip(names);
            fail("The file was accepted");
        } catch (FileImporterException ex) {
            assertTrue(ex.getMessage(), ex.getMessage().startsWith(message));
        }
    }

    @Test
    public void unknownFilesAreRefused() {
        assertRefused(UNKNOWN, "site,login,secret\nexample.com,alice,s3cret\n");
        // A file without a header, and texts that aren't CSV
        assertRefused(UNKNOWN, "example.com,alice,s3cret\n");
        assertRefused(UNKNOWN, "\"s3cret\" is the password");
        assertRefused(UNKNOWN, "\"s3cret");
        assertRefused(UNKNOWN, "   \n\n");
        // JSON of another program
        assertRefused(UNKNOWN, "{\"password\":\"s3cret\"}");
        assertRefused(UNKNOWN, "[{\"password\":\"s3cret\"}]");
    }

    @Test
    public void damagedJsonIsRefused() {
        String message = "The file is damaged, it is not valid JSON";
        assertRefused(message, "{\"items\":[{\"name\":\"s3cret\"");
        assertRefused(message, "\uFEFF\n{s3cret");
    }

    @Test
    public void otherEncodingsAreRefused() {
        String csv = "name,url,username,password\nMail,https://example.com,älice,s3cret\n";
        String message = "Unknown format, not a text file in UTF-8";
        assertRefused(message, csv.getBytes(StandardCharsets.ISO_8859_1));
        assertRefused(message, csv.getBytes(StandardCharsets.UTF_16));
        assertRefused(message, new byte [] { (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10 });
    }

    @Test
    public void byteOrderMarkIsSkipped() throws Exception {
        assertEquals(lines("system: Mail", "username: älice"),
                     entry("\uFEFFname,url,username,password\nMail,,älice,\n"));
    }

    @Test
    public void encryptedFilesAreRefused() {
        assertRefused("The file is encrypted",
                      "\n-----BEGIN PGP MESSAGE-----\n\ns3cret\n-----END PGP MESSAGE-----\n");
        // A key, or data without a message around it
        assertRefused("The file is encrypted", "-----BEGIN PGP PUBLIC KEY BLOCK-----\n\ns3cret\n");
        assertRefused("The file is encrypted", "{\"encrypted\":true,\"items\":[]}");
        // With a password of its own, inside another file: findEncrypted()
        // comes before parse()
        assertRefused("The file is encrypted", "{\"encrypted\":true," +
                      "\"passwordProtected\":true,\"data\":\"2.s3cret\"}");
        assertRefused("The file is encrypted", "{\"version\":1," +
                      "\"header\":{\"slots\":[{\"key\":\"s3cret\"}],\"params\":{}}," +
                      "\"db\":\"s3cret\"}");
        // 2FAS, whose encrypted file isn't read
        assertRefused("The file is encrypted", "{\"services\":[],\"schemaVersion\":4," +
                      "\"servicesEncrypted\":\"s3cret:salt:iv\"}");
    }

    private static EncryptedExport findEncrypted(String text) throws Exception {
        return ThirdPartyImporter.findEncrypted(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void onlyFilesWithAPasswordAreEncryptedExports() throws Exception {
        String [] others = {
            "name,url,username,password\nMail,,alice,s3cret\n", "", "  \n", "s3cret",
            // Refused by parse()
            "{\"encrypted\":true", "{\"items\":[]}",
            "{\"encrypted\":false,\"passwordProtected\":true,\"items\":[]}",
            "{\"services\":[],\"schemaVersion\":4,\"servicesEncrypted\":\"s3cret:salt:iv\"}",
            "{\"header\":{},\"db\":{\"entries\":[]}}", "{\"header\":{},\"db\":null}",
            "{\"db\":\"s3cret\"}", "-----BEGIN PGP PUBLIC KEY BLOCK-----\n\ns3cret\n",
            // The content of Proton Pass's encrypted export
            "{\"encrypted\":true,\"vaults\":{}}"
        };
        for (String text : others) {
            assertNull(text, findEncrypted(text));
        }
        assertNull(ThirdPartyImporter.findEncrypted(
                "{\"encrypted\":true}".getBytes(StandardCharsets.UTF_16)));
        assertNull(ThirdPartyImporter.findEncrypted(new byte [] { (byte) 0x89, 'P', 'N', 'G' }));
    }

    @Test
    public void bitwardenExportForOneAccountIsRefused() throws Exception {
        for (String more : new String [] { "", ",\"passwordProtected\":false" }) {
            try {
                findEncrypted("{\"encrypted\":true" + more + ",\"items\":[]}");
                fail("The file was accepted");
            } catch (FileImporterException ex) {
                assertTrue(ex.getMessage(), ex.getMessage().startsWith(
                        "The file is encrypted for one Bitwarden account"));
                assertFalse(ex.isWrongKey());
            }
        }
    }

    @Test
    public void jsonNumbersAreWholeNumbers() throws Exception {
        JSONObject object = new JSONObject("{\"a\":7,\"b\":\"8\",\"c\":1.5,\"d\":null," +
                "\"e\":2147483648,\"f\":\"many\",\"g\":-3,\"h\":2147483647}");
        assertEquals(7, ThirdPartyImporter.number(object, "a"));
        assertEquals(8, ThirdPartyImporter.number(object, "b"));
        assertEquals(-3, ThirdPartyImporter.number(object, "g"));
        assertEquals(Integer.MAX_VALUE, ThirdPartyImporter.number(object, "h"));
        for (String key : new String [] { "c", "d", "e", "f", "missing" }) {
            assertEquals(-1, ThirdPartyImporter.number(object, key));
        }
    }

    @Test
    public void filesWithoutEntriesAreRefused() {
        String message = "The file has no logins or notes to import";
        assertRefused(message, "name,url,username,password\n");
        assertRefused(message, "{\"encrypted\":false,\"items\":[]}");
        // Only a card
        assertRefused(message, "type,name,url,username,password,note,totp,createTime\n" +
                               "creditCard,Visa,,,,s3cret,,1700000000\n");
    }

    @Test
    public void authenticatorExportsWithoutSecretsAreRefused() {
        String message = "The file has no 2FA secrets to import";
        assertRefused(message, "{\"header\":{},\"db\":{\"entries\":[]}}");
        assertRefused(message, "{\"header\":{},\"db\":null}");
        assertRefused(message, "{\"services\":[],\"schemaVersion\":4}");
        // Only a counter-based code, and one that isn't valid
        assertRefused(message, "{\"header\":{},\"db\":{\"entries\":[" +
                      "{\"type\":\"hotp\",\"name\":\"s3cret\"," +
                      "\"info\":{\"secret\":\"" + SECRET + "\"}}]}}");
        assertRefused(message, "{\"schemaVersion\":4,\"services\":[" +
                      "{\"name\":\"s3cret\",\"secret\":\"s3cret!\"}]}");
        // Half of what an export is recognized by
        assertRefused(UNKNOWN, "{\"header\":{},\"s3cret\":1}");
        assertRefused(UNKNOWN, "{\"services\":[\"s3cret\"]}");
    }

    @Test
    public void authenticatorAccountIsTheEmailOrTheUsername() {
        assertEquals(lines("system: GitHub", "email: alice@example.com", "totp: " + SECRET),
                     fieldsOf(ThirdPartyEntry.forTotp(" GitHub ", " alice@example.com ",
                                                      "jbsw y3dp ehpk 3pxp", "", "", "")));
        // The default settings aren't kept, as for a scanned code
        assertEquals(lines("system: GitHub", "username: alice", "totp: " + SECRET),
                     fieldsOf(ThirdPartyEntry.forTotp("GitHub", "alice", SECRET,
                                                      "SHA1", "6", "30")));
        assertEquals(lines("system: alice", "username: alice", "totp: " + SECRET),
                     fieldsOf(ThirdPartyEntry.forTotp("", "alice", SECRET, "", "", "")));
        assertNull(ThirdPartyEntry.forTotp("GitHub", "alice", "", "", "", ""));
    }

    @Test
    public void importerKnowsTheFormatAndTheSkippedItems() throws Exception {
        ThirdPartyImporter.Items items = parse(
                "type,name,url,username,password,note,totp,createTime\n" +
                "login,Mail,,alice,s3cret,,,1700000000\n" +
                "creditCard,Visa,,,,{},,1700000000\n" +
                "identity,Me,,,,{},,1700000000\n");
        assertNotNull(items.format);
        assertFalse(items.authenticator);
        assertEquals(1, items.entries.size());
        assertEquals(2, items.skipped);
    }
}
