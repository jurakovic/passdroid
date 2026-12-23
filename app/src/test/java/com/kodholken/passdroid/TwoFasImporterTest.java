package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporterTest.SECRET;
import static com.kodholken.passdroid.ThirdPartyImporterTest.entries;
import static com.kodholken.passdroid.ThirdPartyImporterTest.entry;
import static com.kodholken.passdroid.ThirdPartyImporterTest.lines;
import static com.kodholken.passdroid.ThirdPartyImporterTest.parse;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TwoFasImporterTest {
    /**
     * @param lines the services, and what follows them, where single quotes
     *              stand for double ones.
     */
    private static String file(String ... lines) {
        return ("{'updatedAt': 1700000000000, 'schemaVersion': 4, 'appOrigin': 'android'," +
                " 'services': [" + lines(lines) + "}").replace('\'', '"');
    }

    private static String service(String name, String otp) {
        return "{'name': " + name + ", 'secret': '" + SECRET + "', 'otp': " + otp + "}";
    }

    @Test
    public void readsEveryField() throws Exception {
        String file = file(
            " {'name': 'GitHub', 'secret': '" + SECRET + "', 'updatedAt': 1700000000000,",
            "  'otp': {'label': 'GitHub:alice', 'account': 'alice', 'issuer': 'GitHub Inc',",
            "          'digits': 6, 'period': 30, 'algorithm': 'SHA1', 'counter': null,",
            "          'tokenType': 'TOTP', 'source': 'Link'},",
            "  'order': {'position': 0}, 'badge': null, 'groupId': 'g1'},",
            " {'name': 'Mail', 'secret': '" + SECRET + "',",
            "  'otp': {'account': 'bob@example.com', 'digits': 8, 'period': 60,",
            "          'algorithm': 'SHA512', 'tokenType': 'TOTP'},",
            "  'order': {'position': 1}, 'groupId': 'gone'}],",
            "'groups': [{'id': 'g1', 'name': 'Work, home', 'isExpanded': true}],",
            "'servicesEncrypted': null, 'reference': null");
        assertEquals("2FAS", parse(file).format);
        assertEquals(true, parse(file).authenticator);
        assertEquals(0, parse(file).skipped);
        assertArrayEquals(new String [] {
            lines("system: GitHub", "username: alice", "totp: " + SECRET, "tags: Work home"),
            lines("system: Mail", "email: bob@example.com",
                  "totp: otpauth://totp/Mail:bob%40example.com?secret=" + SECRET +
                  "&issuer=Mail&algorithm=SHA512&digits=8&period=60")
        }, entries(file));
    }

    @Test
    public void readsOlderFiles() throws Exception {
        // Without a type, groups and the settings of the codes
        assertEquals(lines("system: GitHub", "username: alice", "totp: " + SECRET),
                     entry(file(service("'GitHub'", "{'account': 'alice'}") + "]")));
        assertEquals(lines("system: GitHub", "totp: " + SECRET),
                     entry(file("{'name': 'GitHub', 'secret': '" + SECRET + "'}]")));
    }

    @Test
    public void issuerOrAccountNamesAServiceWithoutAName() throws Exception {
        assertEquals(lines("system: GitHub", "username: alice", "totp: " + SECRET),
                     entry(file(service("' '", "{'account': 'alice', 'issuer': 'GitHub'}") + "]")));
        assertEquals(lines("system: alice", "username: alice", "totp: " + SECRET),
                     entry(file(service("null", "{'account': 'alice', 'issuer': null}") + "]")));
        assertEquals(lines("system: Imported", "totp: " + SECRET),
                     entry(file(service("null", "null") + "], 'groups': null")));
    }

    @Test
    public void countsWhatHasNoCodes() throws Exception {
        String file = file(
            service("'A'", "{'tokenType': 'HOTP', 'counter': 1}") + ",",
            service("'B'", "{'tokenType': 'STEAM', 'digits': 5}") + ",",
            service("'C'", "{'tokenType': 'TOTP', 'algorithm': 'MD5'}") + ",",
            service("'D'", "{'tokenType': 'TOTP', 'algorithm': 'SHA224'}") + ",",
            service("'E'", "{'tokenType': 'TOTP', 'digits': 5}") + ",",
            // Damaged: never read as the default, which gives other codes
            service("'F'", "{'tokenType': 'TOTP', 'period': '30 s'}") + ",",
            "{'name': 'G', 'secret': '', 'otp': {'tokenType': 'TOTP'}},",
            service("'Mail'", "{'tokenType': 'TOTP'}") + "]");
        assertEquals(lines("system: Mail", "totp: " + SECRET), entry(file));
        assertEquals(7, parse(file).skipped);
    }
}
