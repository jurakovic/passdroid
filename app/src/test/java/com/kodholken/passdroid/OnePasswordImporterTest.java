package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporterTest.SECRET;
import static com.kodholken.passdroid.ThirdPartyImporterTest.entries;
import static com.kodholken.passdroid.ThirdPartyImporterTest.entry;
import static com.kodholken.passdroid.ThirdPartyImporterTest.lines;
import static com.kodholken.passdroid.ThirdPartyImporterTest.parse;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.util.TimeZone;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The tests write JSON with single quotes in place of the double ones. */
public class OnePasswordImporterTest {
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
        return ("{'accounts': [{'attrs': {'name': 'Alice'}, 'vaults': [" +
                String.join(", ", vaults) + "]}]}").replace('\'', '"');
    }

    private static String vault(String name, String ... items) {
        return "{'attrs': {'uuid': 'v', 'name': '" + name + "', 'type': 'U'}, 'items': [" +
               String.join(", ", items) + "]}";
    }

    /** @return an item with only a title and the given details. */
    private static String item(String category, String title, String details) {
        return "{'categoryUuid': '" + category + "', 'state': 'active', 'favIndex': 0, " +
               "'overview': {'title': '" + title + "'}, 'details': " + details + "}";
    }

    /** @return details with one section. */
    private static String section(String ... fields) {
        return "{'loginFields': [], 'sections': [{'title': 'Section', 'fields': [" +
               String.join(", ", fields) + "]}]}";
    }

    private static String field(String id, String title, String value) {
        return "{'id': '" + id + "', 'title': '" + title + "', 'value': " + value +
               ", 'guarded': false}";
    }

    @Test
    public void readsALogin() throws Exception {
        String file = file(vault("Private", lines(
            "{'uuid': 'i1', 'favIndex': 1, 'createdAt': 1700000000, 'updatedAt': 1700000001,",
            " 'state': 'archived', 'categoryUuid': '001',",
            " 'details': {",
            "  'loginFields': [",
            "   {'value': 'alice', 'name': 'user', 'fieldType': 'T', 'designation': 'username'},",
            "   {'value': 'pw', 'name': 'pass', 'fieldType': 'P', 'designation': 'password'},",
            "   {'value': 'Zagreb', 'name': 'branch', 'fieldType': 'T', 'designation': null},",
            "   {'value': '', 'name': 'empty', 'fieldType': 'T'},",
            "   {'value': 'on', 'name': 'remember', 'fieldType': 'C', 'designation': ''}],",
            "  'notesPlain': 'my note',",
            "  'sections': [{'title': 'Security', 'name': 's1', 'fields': [",
            "   {'id': 'TOTP_1', 'title': 'one-time password', 'value': {'totp': '" + SECRET + "'}},",
            "   {'id': 'TOTP_2', 'title': 'another', 'value': {'totp': 'GEZDGNBVGY3TQOJQ'}},",
            "   {'id': 'f1', 'title': 'PIN', 'value': {'concealed': '1234'}},",
            "   {'id': 'f2', 'title': '', 'value': {'string': 'no title'}},",
            "   {'id': 'f3', 'title': 'empty', 'value': {'string': ''}},",
            "   {'id': 'f4', 'title': 'null', 'value': {'string': null}}]}],",
            "  'passwordHistory': [{'value': 'old', 'time': 1600000000}]},",
            " 'overview': {'subtitle': 'alice', 'title': 'Shop', 'url': 'https://example.com',",
            "  'urls': [{'label': '', 'url': 'https://example.com'},",
            "           {'label': '', 'url': 'https://example.org'}],",
            "  'tags': ['Work/Web', 'shop, old'], 'ps': 100}}")));
        assertEquals("1Password 1PUX", parse(file).format);
        assertEquals(lines("system: Shop", "username: alice", "password: pw",
                           "totp: " + SECRET, "url: https://example.com",
                           "date: 2023-11-15T00:13", "tags: Work/Web, shop old, Archived",
                           "pinned: yes", "note: my note", "branch: Zagreb", "PIN: 1234",
                           "Security: no title", "URL: https://example.org",
                           "2FA: GEZDGNBVGY3TQOJQ"),
                     entry(file));
    }

    @Test
    public void readsTheFieldsOfOtherCategories() throws Exception {
        assertArrayEquals(new String [] {
            lines("system: Note", "note: text"),
            lines("system: Password", "password: pw"),
            lines("system: Database", "username: dba", "password: pw", "note: port: 5432"),
            // The password of the network, not that of the router
            lines("system: Router", "password: wifi",
                  "note: network: Home", "admin password: pw"),
            lines("system: Server", "username: root", "password: pw", "url: 10.0.0.1"),
            lines("system: Mail", "username: alice", "password: pop",
                  "note: SMTP password: smtp"),
            lines("system: API", "username: bot", "password: key", "note: hostname: h")
        }, entries(file(vault("Private",
            item("003", "Note", "{'notesPlain': 'text'}"),
            item("005", "Password", "{'password': 'pw', 'sections': []}"),
            item("102", "Database", section(field("port", "port", "{'string': '5432'}"),
                                            field("username", "username", "{'string': 'dba'}"),
                                            field("password", "password", "{'concealed': 'pw'}"))),
            item("109", "Router", section(field("network_name", "network", "{'string': 'Home'}"),
                                          field("password", "admin password", "{'concealed': 'pw'}"),
                                          field("wireless_password", "password",
                                                "{'concealed': 'wifi'}"))),
            item("110", "Server", section(field("url", "URL", "{'string': '10.0.0.1'}"),
                                          field("username", "username", "{'string': 'root'}"),
                                          field("password", "password", "{'concealed': 'pw'}"))),
            item("111", "Mail", section(field("pop_username", "username", "{'string': 'alice'}"),
                                        field("pop_password", "password", "{'concealed': 'pop'}"),
                                        field("smtp_password", "SMTP password",
                                              "{'concealed': 'smtp'}"))),
            item("112", "API", section(field("username", "username", "{'string': 'bot'}"),
                                       field("credential", "credential", "{'concealed': 'key'}"),
                                       field("hostname", "hostname", "{'string': 'h'}")))
        ))));
    }

    @Test
    public void keepsAPasswordItHasNoPlaceFor() throws Exception {
        String login = "{'loginFields': [{'value': 'pw', 'name': 'p', 'fieldType': 'P', " +
                       "'designation': 'password'}], 'password': '%s', 'sections': [{'fields': [" +
                       field("password", "old password", "{'concealed': 'pw3'}") + "]}]}";
        assertEquals(lines("system: Shop", "password: pw", "note: password: pw2",
                           "old password: pw3"),
                     entry(file(vault("Private", item("001", "Shop", String.format(login, "pw2"))))));
        // The same one twice
        assertEquals(lines("system: Shop", "password: pw", "note: old password: pw3"),
                     entry(file(vault("Private", item("001", "Shop", String.format(login, "pw"))))));
    }

    @Test
    public void readsEveryTypeOfValue() throws Exception {
        assertEquals(lines("system: Record", "note: date: 2020-01-01", "born: 1961-01-01",
                           "month: 2025-12", "mail: a@example.com", "old mail: b@example.com",
                           "phone: 123", "menu: x", "url: https://example.com",
                           "address: Street 1, Zagreb, 10000, hr", "file: scan.pdf"),
                     entry(file(vault("Private", item("113", "Record", section(
            // Noon in UTC, before and after the epoch
            field("a", "date", "{'date': 1577880060}"),
            field("b", "born", "{'date': -283953600}"),
            field("c", "month", "{'monthYear': 202512}"),
            field("d", "mail", "{'email': {'email_address': 'a@example.com', 'provider': null}}"),
            field("e", "old mail", "{'email': 'b@example.com'}"),
            field("f", "phone", "{'phone': '123'}"),
            field("g", "menu", "{'menu': 'x'}"),
            field("h", "url", "{'url': 'https://example.com'}"),
            field("i", "address", "{'address': {'street': 'Street 1', 'city': 'Zagreb', " +
                                  "'country': 'hr', 'zip': '10000', 'state': ''}}"),
            field("j", "file", "{'file': {'fileName': 'scan.pdf', 'documentId': 'd'}}"),
            // Not text, and nothing at all
            field("k", "key", "{'sshKey': {'privateKey': 'x'}}"),
            field("l", "no date", "{'date': null}"),
            field("m", "nothing", "{}"),
            field("n", "null", "null")))))));
    }

    @Test
    public void skipsOtherCategories() throws Exception {
        String file = file(vault("Private",
            item("001", "Shop", "{}"),
            item("002", "Card", "{}"), item("004", "Identity", "{}"),
            item("006", "Document", "{'documentAttributes': {'fileName': 'a.pdf'}}"),
            item("101", "Bank", "{}"), item("114", "SSH key", "{}"),
            item("999", "New", "{}")));
        assertEquals("system: Shop", entry(file));
        assertEquals(6, parse(file).skipped);
    }

    @Test
    public void tagsTheVaultIfThereAreSeveral() throws Exception {
        String login = item("001", "Shop", "{}");
        String card = item("002", "Card", "{}");
        assertArrayEquals(new String [] { "system: Shop" },
                          entries(file(vault("Private", login), vault("Cards", card))));
        assertArrayEquals(new String [] {
            lines("system: Shop", "tags: Private"), lines("system: Shop", "tags: Work")
        }, entries(file(vault("Private", login), vault("Work", login))));
    }

    @Test
    public void nullIsNoValue() throws Exception {
        assertEquals("system: Imported", entry(file(vault("Private",
            "{'categoryUuid': '001', 'state': null, 'favIndex': null, 'createdAt': null, " +
            "'overview': {'title': null, 'url': null, 'urls': null, 'tags': null}, " +
            "'details': {'loginFields': null, 'notesPlain': null, 'sections': null, " +
            "'password': null}}"))));
        assertEquals("system: Imported",
                     entry(file(vault("Private", "{'categoryUuid': '001'}"))));
    }
}
