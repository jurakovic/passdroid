package com.kodholken.passdroid;

import static com.kodholken.passdroid.EncryptedExportTest.assertDamageIsFound;
import static com.kodholken.passdroid.EncryptedExportTest.assertDamaged;
import static com.kodholken.passdroid.EncryptedExportTest.assertRefused;
import static com.kodholken.passdroid.EncryptedExportTest.assertWrongPassword;
import static com.kodholken.passdroid.EncryptedExportTest.entries;
import static com.kodholken.passdroid.EncryptedExportTest.open;
import static com.kodholken.passdroid.EncryptedExportTest.resource;
import static com.kodholken.passdroid.ThirdPartyImporterTest.SECRET;
import static com.kodholken.passdroid.ThirdPartyImporterTest.lines;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.TimeZone;
import java.util.zip.GZIPOutputStream;

import org.bouncycastle.util.encoders.Hex;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class KdbxDatabaseTest {
    private static final String XML = "<KeePassFile><Root><Group><Name>Root</Name><Entry>" +
            "<String><Key>Title</Key><Value>Shop</Value></String>" +
            "<String><Key>Password</Key><Value>s3cret</Value></String>" +
            "</Entry></Group></Root></KeePassFile>";
    private static final String ENTRY = lines("system: Shop", "password: s3cret");
    private static final String UNSUPPORTED = "The key derivation of the file has settings";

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

    private static byte [] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte [] number(long value, int length) {
        return Arrays.copyOf(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).
                putLong(value).array(), length);
    }

    private static byte [] join(byte [] ... parts) {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        for (byte [] part : parts) {
            result.write(part, 0, part.length);
        }
        return result.toByteArray();
    }

    private static byte [] hash(String algorithm, byte [] ... parts) throws Exception {
        return MessageDigest.getInstance(algorithm).digest(join(parts));
    }

    private static byte [] field(int id, byte [] value) {
        return join(number(id, 1), number(value.length, 4), value);
    }

    private static byte [] setting(String name, byte [] value) {
        return join(new byte [] { 0x42 }, number(name.length(), 4), bytes(name),
                    number(value.length, 4), value);
    }

    /** The key derivation with AES and the fewest rounds, to keep the tests fast. */
    private static byte [] aesKdf(long rounds) {
        return join(number(0x100, 2),
                    setting("$UUID", Hex.decode("7c02bb8279a74ac0927d114a00648238")),
                    setting("S", new byte[32]), setting("R", number(rounds, 8)), new byte[1]);
    }

    private static byte [] argon2(long iterations, long memory, long lanes, int version) {
        return join(number(0x100, 2),
                    setting("$UUID", Hex.decode("9e298b1956db4773b23dfc3ec6f0a1e6")),
                    setting("S", new byte[32]), setting("I", number(iterations, 8)),
                    setting("M", number(memory, 8)), setting("P", number(lanes, 4)),
                    setting("V", number(version, 4)), new byte[1]);
    }

    /** @return a database with the password "p4ss", encrypted with ChaCha20. */
    private static byte [] database(byte [] kdf, byte [] content) throws Exception {
        byte [] seed = new byte[32];
        byte [] iv = new byte[12];
        byte [] header = join(Hex.decode("03d9a29a67fb4bb5"), number(1, 2), number(4, 2),
                field(2, Hex.decode("d6038a2b8b6f4cb5a524339a31dbb59a")),
                field(3, number(1, 4)), field(4, seed), field(7, iv), field(11, kdf),
                field(0, bytes("\r\n\r\n")));

        byte [] key = ForeignCrypto.aesKdf(hash("SHA-256", hash("SHA-256", bytes("p4ss"))),
                                           new byte[32], 1);
        byte [] macKey = hash("SHA-512", seed, key, new byte [] { 1 });
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (OutputStream gzip = new GZIPOutputStream(packed)) {
            gzip.write(content);
        }
        byte [] encrypted = ForeignCrypto.process(ForeignCrypto.chaCha20(
                hash("SHA-256", seed, key), iv), packed.toByteArray());

        byte [] file = join(header, hash("SHA-256", header), ForeignCrypto.hmacSha256(
                hash("SHA-512", number(-1, 8), macKey), header));
        for (int i = 0; i < 2; i++) {
            byte [] block = i == 0 ? encrypted : new byte[0];
            byte [] length = number(block.length, 4);
            file = join(file, ForeignCrypto.hmacSha256(hash("SHA-512", number(i, 8), macKey),
                                                       number(i, 8), length, block),
                        length, block);
        }
        return file;
    }

    /** @return the encrypted content: a header, which has the stream cipher, and the XML. */
    private static byte [] content(int stream, byte [] moreFields, String xml) {
        return join(field(1, number(stream, 4)), field(2, new byte[64]), moreFields,
                    field(0, new byte[0]), bytes(xml));
    }

    @Test
    public void readsDatabasesOfKeePass() throws Exception {
        // Argon2d and ChaCha20, with an attachment
        assertArrayEquals(new String [] {
            lines("system: Format400", "username: Format400", "password: Format400",
                  "date: 2017-03-14T16:17", "note: Format400: Format400")
        }, entries(resource("keepass_format400.kdbx"), "t"));

        // KDBX 4.1, encrypted with AES
        String [] entries = entries(resource("keepass_41_aes.kdbx"), "demopass");
        assertEquals(4, entries.length);
        assertEquals(lines("system: entry with no quality check", "username: jdoe",
                           "password: hunter2", "date: 2026-05-02T11:50"), entries[0]);

        // The key derivation with AES by its older id, not compressed, with the
        // history of an entry and an earlier KeePassXC's 2FA secret
        assertArrayEquals(new String [] {
            lines("system: Sample Entry", "username: User Name", "password: Password",
                  "totp: HXDMVJECJJWSRB3HWIZR4IFUGFTMXBOZ", "url: https://github.com/login",
                  "date: 2010-09-06T22:28", "note: Notes"),
            lines("system: Subgroup Entry", "username: Bank User Name",
                  "password: SecurePassword", "date: 2019-06-16T08:55",
                  "tags: Homebanking/Subgroup", "note: Important note",
                  "URL: https:/www.bank.com")
        }, entries(resource("keepass_aes_kdf.kdbx"), "a"));
    }

    @Test
    public void readsADatabaseOfKeePassXc() throws Exception {
        FileImporter importer = open(resource("keepassxc_cli.kdbx"), "žaba p4ss");
        assertEquals("KeePass KDBX", importer.getFormat());
        assertFalse(importer.isAuthenticatorExport());
        assertArrayEquals(new String [] {
            lines("system: GitHub", "username: alice", "password: first & žćš",
                  "totp: " + SECRET, "url: https://github.com", "date: 2024-05-06T09:08",
                  "tags: mail, work", "note: line 1", "line 2", "PIN: 1234",
                  "URL: https://gist.github.com", "Passkey: not imported"),
            lines("system: db", "password: third", "date: 2026-12-23T02:34",
                  "tags: Servers/Test")
        }, ThirdPartyImporterTest.entries(importer.getPasswordEntries()));
    }

    @Test
    public void readsDatabasesOfAnotherProgram() throws Exception {
        // Argon2id and Twofish
        assertArrayEquals(new String [] {
            lines("system: test", "username: test", "password: test", "date: 2019-10-19T00:14")
        }, entries(resource("keepass_rs_argon2id_twofish.kdbx"), "demopass"));
        // Argon2d and AES; one with a list of deleted entries
        for (String name : new String [] { "keepass_rs_argon2.kdbx",
                                           "keepass_rs_deleted_entry.kdbx" }) {
            assertArrayEquals(new String [] {
                lines("system: Test", "username: user", "password: pass",
                      "date: 2019-05-30T11:40"),
                lines("system: Imported", "date: 2021-04-26T11:56",
                      "note: No entry title, username or password - for testing")
            }, entries(resource(name), "demopass"));
        }
        assertArrayEquals(new String [] {
            lines("system: sha512 totp", "totp: otpauth://totp/sha512%20totp:none?secret=" +
                  "GEZDGNBVGY%3D%3D%3D%3D%3D%3D&period=30&digits=6&issuer=sha512%20totp" +
                  "&algorithm=SHA512", "date: 2022-07-10T02:01")
        }, entries(resource("keepass_rs_totp_sha512.kdbx"), "test"));
    }

    @Test
    public void wrongPasswordIsRecognized() throws Exception {
        assertWrongPassword(resource("keepass_format400.kdbx"), "T");
        assertWrongPassword(resource("keepass_aes_kdf.kdbx"), "");
        byte [] file = database(aesKdf(1), content(3, new byte[0], XML));
        assertArrayEquals(new String [] { ENTRY }, entries(file, "p4ss"));
        assertWrongPassword(file, "p4sS");

        FileImporter importer = new FileImporter(file);
        assertFalse(importer.mayNeedKeyFile());
        assertTrue(importer.isEncrypted());
        assertTrue(importer.mayNeedKeyFile());
        importer = new FileImporter(resource("bitwarden_encrypted_export.json"));
        assertTrue(importer.isEncrypted());
        assertFalse(importer.mayNeedKeyFile());
    }

    @Test
    public void otherVersionsAreRefused() throws Exception {
        assertRefused("The database is in the KDBX 3.0 format. Save it as KDBX 4",
                      resource("keepass_format300.kdbx"));
        byte [] file = database(aesKdf(1), content(3, new byte[0], XML));
        file[10] = 5;
        assertRefused("The database is in the KDBX 5.1 format", file);
        file[4] = 0x65;
        assertRefused("The database is one of KeePass 1", file);
    }

    @Test
    public void damageIsFound() throws Exception {
        // The minor version of the format changes the hash like all else
        assertEquals(0, assertDamageIsFound(
                database(aesKdf(1), content(3, new byte[0], XML)), "p4ss", 1));
        assertRefused("The file is damaged", Hex.decode("03d9a29a"));
    }

    @Test
    public void contentIsChecked() throws Exception {
        String message = "The file is damaged";
        assertDamaged(message, database(aesKdf(1), content(3, new byte[0], "<s3cret>")), "p4ss");
        // The stream cipher of KDBX 3, none, and a header that never ends
        assertDamaged(message, database(aesKdf(1), content(2, new byte[0], XML)), "p4ss");
        assertDamaged(message, database(aesKdf(1), content(0, new byte[0], XML)), "p4ss");
        assertDamaged(message, database(aesKdf(1), field(1, number(3, 4))), "p4ss");
        assertDamaged(message, database(aesKdf(1), join(number(2, 1), number(-1, 4))), "p4ss");
        assertDamaged("The file has no logins or notes to import", database(aesKdf(1),
                content(3, new byte[0], "<KeePassFile><Root/></KeePassFile>")), "p4ss");
    }

    @Test
    public void attachmentsDoNotCountForTheSize() throws Exception {
        byte [] attachment = field(3, new byte[FileImporter.MAX_FILE_SIZE]);
        assertArrayEquals(new String [] { ENTRY }, entries(database(aesKdf(1),
                content(3, join(attachment, attachment), XML)), "p4ss"));

        assertDamaged("The attachments in the file are too large", database(aesKdf(1),
                join(field(3, new byte[10]), number(3, 1), number(-1, 4))), "p4ss");
        assertDamaged("The file is too large", database(aesKdf(1), content(3, new byte[0],
                XML + new String(new char[FileImporter.MAX_FILE_SIZE]).replace('\0', ' '))),
                "p4ss");
    }

    private static void assertSettingsRefused(String message, byte [] kdf) throws Exception {
        assertRefused(message, database(kdf, new byte[0]));
    }

    @Test
    public void settingsHaveLimits() throws Exception {
        byte [] none = new byte[0];
        long memory = ForeignCrypto.maxMemory() * 1024;
        // Accepted, so that a password would be asked for
        assertTrue(new FileImporter(database(aesKdf(1000000000), none)).isEncrypted());
        assertTrue(new FileImporter(database(argon2(2, memory, 4, 0x13), none)).isEncrypted());
        assertTrue(new FileImporter(database(argon2(2, 65536, 4, 0x10), none)).isEncrypted());

        assertSettingsRefused("Decrypting the file would take too long", aesKdf(1000000001));
        assertSettingsRefused(UNSUPPORTED, aesKdf(0));
        assertSettingsRefused(UNSUPPORTED, aesKdf(-1));
        assertSettingsRefused("Decrypting the file takes ", argon2(2, memory + 1024, 4, 0x13));
        assertSettingsRefused("Decrypting the file would take too long",
                              argon2(Long.MAX_VALUE, 65536, 4, 0x13));
        assertSettingsRefused(UNSUPPORTED, argon2(2, -1, 4, 0x13));
        assertSettingsRefused(UNSUPPORTED, argon2(2, 65536, 65, 0x13));
        assertSettingsRefused(UNSUPPORTED, argon2(2, 65536, 4, 0x14));
        assertSettingsRefused(UNSUPPORTED, join(number(0x100, 2),
                                                setting("$UUID", new byte[16]), new byte[1]));
        assertSettingsRefused("The file is damaged", new byte[0]);
        assertSettingsRefused("The file is damaged", join(number(0x100, 2), new byte[1]));
    }
}
