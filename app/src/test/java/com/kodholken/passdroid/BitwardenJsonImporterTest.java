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

public class BitwardenJsonImporterTest {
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

    // The single quotes stand for double ones
    private static String json(String ... lines) {
        return lines(lines).replace('\'', '"');
    }

    @Test
    public void readsLoginsAndNotes() throws Exception {
        String file = json(
            "{'encrypted': false,",
            " 'folders': [{'id': 'f1', 'name': 'Work/Servers'}, {'id': 'f2', 'name': 'Home'}],",
            " 'items': [",
            "  {'id': 'i1', 'organizationId': null, 'folderId': 'f1', 'type': 1, 'reprompt': 0,",
            "   'name': 'Shop', 'notes': 'my note', 'favorite': true, 'collectionIds': null,",
            "   'passwordHistory': [{'lastUsedDate': '2020-01-01T00:00:00Z', 'password': 'old'}],",
            "   'creationDate': '2023-11-14T22:13:20.123Z', 'deletedDate': null,",
            "   'archivedDate': null,",
            "   'fields': [{'name': 'PIN', 'value': '1234', 'type': 1, 'linkedId': null},",
            "              {'name': 'Linked', 'value': null, 'type': 3, 'linkedId': 100},",
            "              {'name': null, 'value': 'true', 'type': 2}],",
            "   'login': {'uris': [{'match': null, 'uri': 'https://example.com'},",
            "                      {'match': 1, 'uri': 'androidapp://com.example.app'}],",
            "             'username': 'alice@example.com', 'password': 'p\\'w',",
            "             'totp': '" + SECRET + "',",
            "             'fido2Credentials': [{'credentialId': 'c1', 'keyValue': 'k1'}]}},",
            "  {'id': 'i2', 'folderId': null, 'type': 2, 'name': 'Safe', 'notes': 'code\\n42',",
            "   'favorite': false, 'archivedDate': '2026-01-02T03:04:05Z',",
            "   'secureNote': {'type': 0}}",
            " ]}");
        assertEquals("Bitwarden JSON", parse(file).format);
        assertEquals(0, parse(file).skipped);
        assertArrayEquals(new String [] {
            lines("system: Shop", "username: alice@example.com", "password: p\"w",
                  "totp: " + SECRET, "url: https://example.com", "date: 2023-11-15T00:13",
                  "tags: Work/Servers", "pinned: yes", "note: my note", "PIN: 1234", "true",
                  "App: com.example.app", "Passkey: not imported"),
            lines("system: Safe", "tags: Archived", "note: code", "42")
        }, entries(file));
    }

    @Test
    public void readsTheCollectionsOfAnOrganization() throws Exception {
        assertEquals(lines("system: Shop", "username: bob", "tags: Team/Web, Shared all"),
                     entry(json(
            "{'encrypted': false,",
            " 'collections': [{'id': 'c1', 'organizationId': 'o1', 'name': 'Team/Web'},",
            "                 {'id': 'c2', 'organizationId': 'o1', 'name': 'Shared, all'}],",
            " 'items': [{'type': 1, 'name': 'Shop', 'folderId': null,",
            "            'collectionIds': ['c1', 'c2', 'gone', null],",
            "            'login': {'username': 'bob', 'password': null, 'totp': null}}]}")));
    }

    @Test
    public void nullIsNoValue() throws Exception {
        assertEquals("system: Imported", entry(json(
            "{'folders': null,",
            " 'items': [{'type': 1, 'name': null, 'notes': null, 'favorite': null,",
            "            'folderId': null, 'fields': null, 'creationDate': null,",
            "            'login': {'uris': null, 'username': null, 'password': null,",
            "                      'totp': null, 'fido2Credentials': []}}]}")));
    }

    @Test
    public void leavesOutOtherTypesAndTheTrash() throws Exception {
        String file = json(
            "{'items': [{'type': 3, 'name': 'Card', 'card': {'number': '4111'}},",
            "           {'type': 4, 'name': 'Me', 'identity': {}},",
            "           {'type': 5, 'name': 'Key', 'sshKey': {}},",
            "           {'type': 99, 'name': 'New type'},",
            "           {'type': 1, 'name': 'Deleted', 'deletedDate': '2026-01-02T03:04:05Z'},",
            "           {'type': 1, 'name': 'Mail', 'login': {}}]}");
        assertEquals("system: Mail", entry(file));
        // The trash doesn't count
        assertEquals(4, parse(file).skipped);
    }
}
