package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporterTest.SECRET;
import static com.kodholken.passdroid.ThirdPartyImporterTest.entries;
import static com.kodholken.passdroid.ThirdPartyImporterTest.entry;
import static com.kodholken.passdroid.ThirdPartyImporterTest.lines;
import static com.kodholken.passdroid.ThirdPartyImporterTest.parse;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class AegisImporterTest {
    /**
     * @param lines the content of "db", where single quotes stand for double
     *              ones.
     */
    private static String file(String ... lines) {
        return ("{'version': 1, 'header': {'slots': null, 'params': null}, 'db': {" +
                lines(lines) + "}}").replace('\'', '"');
    }

    private static String info(String algorithm, String digits, String period) {
        return "'info': {'secret': '" + SECRET + "', 'algo': " + algorithm +
               ", 'digits': " + digits + ", 'period': " + period + "}";
    }

    private static final String DEFAULTS = info("'SHA1'", "6", "30");

    @Test
    public void readsEveryField() throws Exception {
        String file = file(
            "'version': 3,",
            "'entries': [",
            " {'type': 'totp', 'uuid': 'e1', 'name': 'alice@example.com', 'issuer': 'GitHub',",
            "  'note': 'codes:\\n1 2', 'favorite': true, 'icon': null, " + DEFAULTS + ",",
            "  'groups': ['g1', 'g2', 'gone']},",
            " {'type': 'totp', 'uuid': 'e2', 'name': 'bob', 'issuer': 'Work Mail', 'note': '',",
            "  'favorite': false, " + info("'SHA256'", "8", "60") + ", 'groups': []}],",
            "'groups': [{'uuid': 'g1', 'name': 'Work'}, {'uuid': 'g2', 'name': 'Home, shared'}],",
            "'icons_optimized': true");
        assertEquals("Aegis", parse(file).format);
        assertEquals(true, parse(file).authenticator);
        assertEquals(0, parse(file).skipped);
        assertArrayEquals(new String [] {
            lines("system: GitHub", "email: alice@example.com", "totp: " + SECRET,
                  "tags: Work, Home shared", "pinned: yes", "note: codes:", "1 2"),
            lines("system: Work Mail", "username: bob",
                  "totp: otpauth://totp/Work%20Mail:bob?secret=" + SECRET +
                  "&issuer=Work%20Mail&algorithm=SHA256&digits=8&period=60")
        }, entries(file));
    }

    @Test
    public void readsTheGroupOfOlderFiles() throws Exception {
        assertEquals(lines("system: GitHub", "username: alice", "totp: " + SECRET, "tags: Work"),
                     entry(file("'version': 1, 'entries': [{'type': 'totp', 'name': 'alice',",
                                "'issuer': 'GitHub', 'group': 'Work', " + DEFAULTS + "}]")));
    }

    @Test
    public void accountNamesAnEntryWithoutAnIssuer() throws Exception {
        assertEquals(lines("system: alice@example.com", "email: alice@example.com",
                           "totp: " + SECRET),
                     entry(file("'entries': [{'type': 'totp', 'name': 'alice@example.com',",
                                "'issuer': '', " + DEFAULTS + "}]")));
    }

    @Test
    public void nullIsNoValue() throws Exception {
        // The defaults, as in a URI without the parameters
        assertEquals(lines("system: Imported", "totp: " + SECRET),
                     entry(file("'groups': null, 'entries': [{'type': 'totp', 'name': null,",
                                "'issuer': null, 'note': null, 'favorite': null,",
                                "'group': null, 'groups': null,",
                                info("null", "null", "null") + "}]")));
    }

    @Test
    public void countsWhatHasNoCodes() throws Exception {
        String file = file(
            "'entries': [",
            " {'type': 'hotp', 'name': 'a', 'issuer': 'A',",
            "  'info': {'secret': '" + SECRET + "', 'algo': 'SHA1', 'digits': 6, 'counter': 1}},",
            " {'type': 'steam', 'name': 'b', " + info("'SHA1'", "5", "30") + "},",
            " {'type': 'motp', 'name': 'c', " + info("'MD5'", "6", "10") + "},",
            " {'type': 'yandex', 'name': 'd', " + info("'SHA256'", "8", "30") + "},",
            " {'type': 'totp', 'name': 'e', " + info("'MD5'", "6", "30") + "},",
            " {'type': 'totp', 'name': 'f', " + info("'SHA1'", "10", "30") + "},",
            // Damaged: never read as the defaults, which give other codes
            " {'type': 'totp', 'name': 'g', " + info("'SHA1'", "'six'", "30") + "},",
            " {'type': 'totp', 'name': 'h', " + info("'SHA1'", "6", "0") + "},",
            " {'type': 'totp', 'name': 'i', 'info': {'secret': 'not base32!'}},",
            " {'type': 'totp', 'name': 'j'},",
            " {'type': 'totp', 'name': 'mail', " + DEFAULTS + "}]");
        assertEquals(lines("system: mail", "username: mail", "totp: " + SECRET), entry(file));
        assertEquals(10, parse(file).skipped);
    }
}
