package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporterTest.SECRET;
import static com.kodholken.passdroid.ThirdPartyImporterTest.entries;
import static com.kodholken.passdroid.ThirdPartyImporterTest.entry;
import static com.kodholken.passdroid.ThirdPartyImporterTest.lines;
import static com.kodholken.passdroid.ThirdPartyImporterTest.parse;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.TimeZone;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The tests write JSON with single quotes in place of the double ones. */
public class ProtonPassImporterTest {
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

    private static String file(String ... vaults) {
        StringBuilder file = new StringBuilder("{'version': '1.0', 'encrypted': false, 'vaults': {");
        for (int i = 0; i < vaults.length; i++) {
            file.append(i > 0 ? ", " : "").append("'v").append(i).append("': ").append(vaults[i]);
        }
        return file.append("}}").toString().replace('\'', '"');
    }

    private static String vault(String name, String ... items) {
        return "{'name': '" + name + "', 'items': [" + String.join(", ", items) + "]}";
    }

    /** @param more more keys of the item, each followed by a comma. */
    private static String item(String more, String type, String name, String content) {
        return "{'state': 1, " + more + " 'data': {'type': '" + type + "', 'metadata': " +
               "{'name': '" + name + "', 'note': ''}, 'extraFields': [], 'content': " +
               content + "}}";
    }

    @Test
    public void readsALogin() throws Exception {
        String file = file(vault("Personal", lines(
            "{'itemId': 'i1', 'state': 1, 'aliasEmail': null, 'createTime': 1700000000,",
            " 'modifyTime': 1700000001, 'pinned': true,",
            " 'data': {'type': 'login', 'metadata': {'name': 'Shop', 'note': 'my note'},",
            "  'extraFields': [",
            "   {'fieldName': 'PIN', 'type': 'hidden', 'data': {'content': '1234'}},",
            "   {'fieldName': 'since', 'type': 'timestamp',",
            "    'data': {'timestamp': '2026-01-02T00:00:00.000Z'}},",
            "   {'fieldName': 'second', 'type': 'totp', 'data': {'totpUri': 'GEZDGNBVGY3TQOJQ'}}],",
            "  'content': {'itemEmail': 'alice@example.com', 'itemUsername': 'alice',",
            "   'password': 'pw', 'urls': ['https://example.com', 'https://example.org'],",
            "   'autofillUrls': [{'url': 'https://example.com', 'mode': 0},",
            "                    {'url': 'https://example.net', 'mode': 2}],",
            "   'totpUri': 'otpauth://totp/Shop:alice?secret=" + SECRET + "&issuer=Shop',",
            "   'passkeys': [{'keyId': 'k1'}]}}}")));
        assertEquals("Proton Pass JSON", parse(file).format);
        assertEquals(lines("system: Shop", "email: alice@example.com", "username: alice",
                           "password: pw", "totp: " + SECRET, "url: https://example.com",
                           "date: 2023-11-15T00:13", "pinned: yes", "note: my note",
                           "PIN: 1234", "since: 2026-01-02T00:00:00.000Z",
                           "URL: https://example.org", "URL: https://example.net",
                           "2FA: GEZDGNBVGY3TQOJQ", "Passkey: not imported"),
                     entry(file));
    }

    @Test
    public void readsTheUsernameOfOlderFiles() throws Exception {
        // One field for the username or the email
        assertArrayEquals(new String [] {
            lines("system: Mail", "email: alice@example.com", "password: pw"),
            lines("system: Shop", "username: alice")
        }, entries(file(vault("Personal",
            item("", "login", "Mail", "{'username': 'alice@example.com', 'password': 'pw', " +
                                      "'urls': [], 'totpUri': '', 'passkeys': []}"),
            item("", "login", "Shop", "{'username': 'alice'}")))));

        // In files with both fields a username stays one
        assertEquals(lines("system: Mail", "username: a@example.com"),
                     entry(file(vault("Personal", item("", "login", "Mail",
                         "{'itemEmail': '', 'itemUsername': 'a@example.com'}")))));
    }

    @Test
    public void readsOtherTypes() throws Exception {
        String section = "'sections': [{'sectionName': 'S', 'sectionFields': [" +
                         "{'fieldName': 'Field', 'type': 'text', 'data': {'content': 'x'}}]}]";
        String file = file(vault("Personal",
            item("", "note", "Note", "{}"),
            item("", "wifi", "Wi-Fi", "{'ssid': 'Home', 'password': 'pw', 'security': 2, " +
                                      section + "}"),
            item("", "wifi", "Open", "{'ssid': 'Cafe', 'password': '', 'security': 0}"),
            item("", "custom", "Custom", "{" + section + "}"),
            item("", "alias", "Alias", "{}"), item("", "creditCard", "Card", "{}"),
            item("", "identity", "Me", "{}"), item("", "sshKey", "Key", "{}")));
        assertArrayEquals(new String [] {
            "system: Note",
            lines("system: Wi-Fi", "password: pw", "note: SSID: Home", "Security: WPA2",
                  "Field: x"),
            lines("system: Open", "note: SSID: Cafe"),
            lines("system: Custom", "note: Field: x")
        }, entries(file));
        assertEquals(4, parse(file).skipped);
    }

    @Test
    public void leavesOutTheTrash() throws Exception {
        String file = file(vault("Personal",
            item("", "login", "Shop", "{}"),
            item("", "login", "Deleted", "{}").replace("'state': 1", "'state': 2")));
        assertEquals("system: Shop", entry(file));
        assertEquals(0, parse(file).skipped);
    }

    @Test
    public void tagsTheFolderWithItsPath() throws Exception {
        String items = "'items': [" +
                       item("'folderId': 'f2',", "login", "In", "{}") + ", " +
                       item("'folderId': null,", "login", "Out", "{}") + ", " +
                       item("'folderId': 'f3',", "login", "Loop", "{}") + "]";
        assertArrayEquals(new String [] {
            lines("system: In", "tags: Work/Servers"), "system: Out",
            // A folder inside itself, in a damaged file
            lines("system: Loop", "tags: Loop/Loop/Loop")
        }, entries(file("{'name': 'Personal', 'folders': [" +
            "{'folderId': 'f2', 'parentFolderId': 'f1', 'name': 'Servers'}, " +
            "{'folderId': 'f1', 'parentFolderId': null, 'name': 'Work'}, " +
            "{'folderId': 'f3', 'parentFolderId': 'f3', 'name': 'Loop'}], " + items + "}")));
    }

    @Test
    public void tagsTheVaultIfThereAreSeveral() throws Exception {
        String [] entries = entries(file(vault("Personal", item("", "login", "A", "{}")),
                                         vault("Work", item("", "login", "B", "{}"))));
        // The vaults are the keys of an object, which has no order
        Arrays.sort(entries);
        assertArrayEquals(new String [] {
            lines("system: A", "tags: Personal"), lines("system: B", "tags: Work")
        }, entries);
    }

    @Test
    public void nullIsNoValue() throws Exception {
        assertEquals("system: Imported", entry(file(vault("Personal",
            "{'state': 1, 'pinned': null, 'folderId': null, 'createTime': null, 'data': " +
            "{'type': 'login', 'metadata': {'name': null, 'note': null}, 'extraFields': null, " +
            "'content': {'itemEmail': null, 'itemUsername': null, 'password': null, " +
            "'urls': null, 'totpUri': null, 'passkeys': null}}}"))));
    }
}
