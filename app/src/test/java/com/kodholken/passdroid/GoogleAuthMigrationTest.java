package com.kodholken.passdroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

/**
 * The payloads are built here, field by field, as the app encodes them.
 */
public class GoogleAuthMigrationTest {
    private static final byte [] KEY = Totp.decodeBase32("JBSWY3DPEHPK3PXP");

    private static byte [] join(byte [] ... parts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (byte [] part : parts) {
            output.write(part, 0, part.length);
        }
        return output.toByteArray();
    }

    private static byte [] varint(long value) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        while ((value & ~0x7fL) != 0) {
            output.write((int) (value & 0x7f) | 0x80);
            value >>>= 7;
        }
        output.write((int) value);
        return output.toByteArray();
    }

    /** A field with a number. A negative one takes ten bytes. */
    private static byte [] number(int field, long value) {
        return join(varint(field << 3), varint(value));
    }

    private static byte [] bytes(int field, byte [] value) {
        return join(varint(field << 3 | 2), varint(value.length), value);
    }

    private static byte [] text(int field, String value) {
        return bytes(field, value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte [] account(byte [] key, String name, String issuer,
                                   int algorithm, int digits, int type) {
        return bytes(1, join(bytes(1, key), text(2, name), text(3, issuer),
                             number(4, algorithm), number(5, digits), number(6, type)));
    }

    /** An account with the usual settings. */
    private static byte [] account(String name, String issuer) {
        return account(KEY, name, issuer, 1, 1, 2);
    }

    private static byte [] batch(int size, int index, int id) {
        return join(number(2, 1), number(3, size), number(4, index), number(5, id));
    }

    private static String uri(byte [] ... payload) {
        return "otpauth-migration://offline?data=" +
               Base64.encode(join(payload)).replace("+", "%2B").replace("/", "%2F").
                      replace("=", "%3D");
    }

    private static GoogleAuthMigration parse(byte [] ... payload) {
        GoogleAuthMigration result = GoogleAuthMigration.parse(uri(payload));
        assertNotNull(result);
        return result;
    }

    /** Parse a code of one account, and check its entry. */
    private static void assertAccount(String system, String email, String username,
                                      String totp, byte [] account) {
        GoogleAuthMigration result = parse(account);
        assertEquals(0, result.skipped);
        assertEquals(1, result.entries.size());
        PasswordEntry entry = result.entries.get(0);
        assertArrayEquals(new String [] { system, email, username, totp },
                          new String [] { entry.getDecSystem(), entry.getDecEmail(),
                                          entry.getDecUsername(), entry.getDecTotp() });
    }

    /** @return a code with as many accounts as the app puts into one. */
    static String exportOfTenAccounts() {
        byte [] [] payload = new byte[11] [];
        for (int i = 0; i < 10; i++) {
            byte [] key = new byte[20];
            Arrays.fill(key, (byte) (31 * i + 7));
            payload[i] = account(key, "Example Company:alice.smith" + i + "@example.com",
                                 "Example Company", 1, 1, 2);
        }
        payload[10] = batch(3, 0, 1234567890);
        return uri(payload);
    }

    @Test
    public void readsAnotherToolsExample() {
        // Not built here: a code that the documentation of other tools has
        GoogleAuthMigration result = GoogleAuthMigration.parse(
                "otpauth-migration://offline?data=CjEKCkhlbGxvId6tvu8SGEV4YW1wbGU6YWxpY2VAZ" +
                "29vZ2xlLmNvbRoHRXhhbXBsZTAC");
        assertNotNull(result);
        assertEquals(0, result.skipped);
        assertEquals(1, result.entries.size());
        assertEquals("Example", result.entries.get(0).getDecSystem());
        assertEquals("alice@google.com", result.entries.get(0).getDecEmail());
        assertEquals("JBSWY3DPEHPK3PXP", result.entries.get(0).getDecTotp());
        assertEquals(0, GoogleAuthMigration.countMissing(Collections.singleton(result)));
    }

    @Test
    public void readsEveryAccount() {
        GoogleAuthMigration result = GoogleAuthMigration.parse(exportOfTenAccounts());
        assertNotNull(result);
        assertEquals(0, result.skipped);
        assertEquals(10, result.entries.size());
        for (int i = 0; i < 10; i++) {
            PasswordEntry entry = result.entries.get(i);
            assertEquals("Example Company", entry.getDecSystem());
            assertEquals("alice.smith" + i + "@example.com", entry.getDecEmail());
            assertTrue(entry.getDecTotp().matches("[A-Z2-7]{32}"));
        }
    }

    @Test
    public void accountMayStartWithTheIssuer() {
        String key = "JBSWY3DPEHPK3PXP";
        assertAccount("GitHub", "", "alice", key, account("alice", "GitHub"));
        assertAccount("GitHub", "", "alice", key, account("GitHub:alice", "GitHub"));
        assertAccount("GitHub", "a@example.com", "", key,
                      account("github: a@example.com", "GitHub "));
        assertAccount("GitHub", "", "alice", key, account("GitHub:alice", ""));
        // Not the issuer
        assertAccount("GitHub", "", "work:alice", key, account("work:alice", "GitHub"));
        // Neither
        assertAccount("alice", "", "alice", key, account("alice", ""));
        assertAccount("Imported", "", "", key, bytes(1, bytes(1, KEY)));
        assertAccount("Åsa", "", "björn", key, account("björn", "Åsa"));
    }

    @Test
    public void readsTheSettingsOfTheCodes() {
        String uri = "otpauth://totp/A:b?secret=JBSWY3DPEHPK3PXP&issuer=A";
        // Without values, the defaults
        assertAccount("A", "", "b", "JBSWY3DPEHPK3PXP", account(KEY, "b", "A", 0, 0, 0));
        assertAccount("A", "", "b", uri + "&algorithm=SHA256&digits=8&period=30",
                      account(KEY, "b", "A", 2, 2, 2));
        assertAccount("A", "", "b", uri + "&algorithm=SHA512&digits=6&period=30",
                      account(KEY, "b", "A", 3, 1, 2));
        assertAccount("A", "", "b", uri + "&algorithm=SHA1&digits=8&period=30",
                      account(KEY, "b", "A", 1, 2, 2));
    }

    @Test
    public void countsWhatHasNoCodes() {
        GoogleAuthMigration result = parse(
                account(KEY, "hotp", "A", 1, 1, 1),
                account(KEY, "md5", "A", 4, 1, 2),
                account(KEY, "newer", "A", 5, 1, 2),
                account(KEY, "newer", "A", 1, 3, 2),
                account(KEY, "newer", "A", 1, 1, 3),
                account(new byte[0], "no key", "A", 1, 1, 2),
                account("alice", "GitHub"));
        assertEquals(6, result.skipped);
        assertEquals(1, result.entries.size());

        // A code of only such accounts is an export too
        result = parse(account(KEY, "hotp", "A", 1, 1, 1));
        assertEquals(1, result.skipped);
        assertEquals(0, result.entries.size());
    }

    @Test
    public void countsTheMissingCodes() {
        assertEquals(0, GoogleAuthMigration.countMissing(
                Collections.<GoogleAuthMigration>emptyList()));

        GoogleAuthMigration first = parse(account("a", "A"), batch(3, 0, -5));
        GoogleAuthMigration second = parse(account("b", "A"), batch(3, 1, -5));
        GoogleAuthMigration third = parse(account("c", "A"), batch(3, 2, -5));
        assertEquals(2, GoogleAuthMigration.countMissing(Arrays.asList(first)));
        assertEquals(1, GoogleAuthMigration.countMissing(Arrays.asList(third, first)));
        assertEquals(1, GoogleAuthMigration.countMissing(Arrays.asList(first, second, second)));
        assertEquals(0, GoogleAuthMigration.countMissing(Arrays.asList(second, third, first)));

        // Of another export, and one without a batch
        GoogleAuthMigration other = parse(account("d", "A"), batch(2, 0, 7));
        GoogleAuthMigration single = parse(account("e", "A"));
        assertEquals(3, GoogleAuthMigration.countMissing(Arrays.asList(first, other, single)));
    }

    @Test
    public void skipsUnknownFields() {
        byte [] unknown = join(
                number(15, 300), bytes(16, new byte [] { 1, 2, 3 }),
                varint(17 << 3 | 1), new byte[8], varint(18 << 3 | 5), new byte[4],
                // A known number with another type
                bytes(3, new byte [] { 9 }));
        GoogleAuthMigration result = parse(
                unknown, bytes(1, join(number(7, 42), bytes(1, KEY), text(3, "GitHub"),
                                       varint(4 << 3 | 5), new byte [] { 9, 9, 9, 9 })),
                unknown, batch(2, 1, 1));
        assertEquals(1, result.entries.size());
        assertEquals("GitHub", result.entries.get(0).getDecSystem());
        assertEquals("JBSWY3DPEHPK3PXP", result.entries.get(0).getDecTotp());
        assertEquals(1, GoogleAuthMigration.countMissing(Collections.singleton(result)));
    }

    @Test
    public void readsTheDataAsItIs() {
        // Bytes that are written with a "+" and a "/" in base64
        byte [] key = new byte[20];
        Arrays.fill(key, (byte) 0xfb);
        for (int i = 1; i < key.length; i += 2) {
            key[i] = (byte) 0xff;
        }

        // Of each length, so that one has no padding, one "=" and one "=="
        for (String name : new String [] { "a", "ab", "abc" }) {
            String base64 = Base64.encode(account(key, name, "GitHub", 1, 1, 2));
            assertTrue(base64, base64.contains("+") && base64.contains("/"));
            for (String data : new String [] {
                    base64, base64.replace("=", ""), base64.replace("+", "%2b") }) {
                GoogleAuthMigration result = GoogleAuthMigration.parse(
                        " OTPAUTH-MIGRATION://offline?x=y&data=" + data + " ");
                assertNotNull(data, result);
                assertEquals(Totp.encodeBase32(key), result.entries.get(0).getDecTotp());
            }
        }
    }

    @Test
    public void otherTextsAreRefused() {
        assertNull(GoogleAuthMigration.parse(null));
        assertNull(GoogleAuthMigration.parse(""));
        assertNull(GoogleAuthMigration.parse("JBSWY3DPEHPK3PXP"));
        assertNull(GoogleAuthMigration.parse("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP"));
        String prefix = "otpauth-migration://offline";
        assertNull(GoogleAuthMigration.parse(prefix));
        assertNull(GoogleAuthMigration.parse(prefix + "?"));
        assertNull(GoogleAuthMigration.parse(prefix + "?data="));
        assertNull(GoogleAuthMigration.parse(prefix + "?data=%"));
        assertNull(GoogleAuthMigration.parse(prefix + "?data=%2"));
        assertNull(GoogleAuthMigration.parse(prefix + "?data=C"));
        assertNull(GoogleAuthMigration.parse(prefix + "?data=C*Eg"));
        assertNull(GoogleAuthMigration.parse(uri(account("a", "A")).replace("?data=", "?dat=")));
    }

    @Test
    public void damagedDataIsRefused() {
        byte [] payload = join(account("alice", "GitHub"), batch(1, 0, -5));
        // Cut off anywhere but between two fields
        int accountLength = account("alice", "GitHub").length;
        for (int length = 1; length < accountLength; length++) {
            assertNull(GoogleAuthMigration.parse(uri(Arrays.copyOf(payload, length))));
        }
        assertNull(GoogleAuthMigration.parse(uri(Arrays.copyOf(payload, payload.length - 1))));

        byte [] account = account("alice", "GitHub");
        // Lengths past the end, of the account and in it, and a negative one
        assertNull(GoogleAuthMigration.parse(uri(varint(1 << 3 | 2), varint(100), KEY)));
        assertNull(GoogleAuthMigration.parse(uri(
                bytes(1, join(varint(1 << 3 | 2), varint(11), KEY)), account)));
        assertNull(GoogleAuthMigration.parse(uri(account, varint(9 << 3 | 2), varint(-1))));
        assertNull(GoogleAuthMigration.parse(uri(
                account, varint(9 << 3 | 2), varint(1L << 32))));
        // A number of more than ten bytes
        byte [] endless = new byte[11];
        Arrays.fill(endless, (byte) 0xff);
        assertNull(GoogleAuthMigration.parse(uri(account, varint(9 << 3), endless)));
        // Field 0, and types that aren't used
        assertNull(GoogleAuthMigration.parse(uri(account, new byte [] { 0, 0 })));
        for (int type : new int [] { 3, 4, 6, 7 }) {
            assertNull(GoogleAuthMigration.parse(uri(account, varint(9 << 3 | type))));
        }

        // An index outside the batch, and no account
        assertNull(GoogleAuthMigration.parse(uri(account, batch(2, 2, 1))));
        assertNull(GoogleAuthMigration.parse(uri(account, batch(2, -1, 1))));
        assertNull(GoogleAuthMigration.parse(uri(account, batch(-1, 0, 1))));
        assertNull(GoogleAuthMigration.parse(uri(batch(1, 0, 1))));
    }
}
