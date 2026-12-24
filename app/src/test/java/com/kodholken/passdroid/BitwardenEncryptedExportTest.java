package com.kodholken.passdroid;

import static com.kodholken.passdroid.EncryptedExportTest.assertDamageIsFound;
import static com.kodholken.passdroid.EncryptedExportTest.assertDamaged;
import static com.kodholken.passdroid.EncryptedExportTest.assertRefused;
import static com.kodholken.passdroid.EncryptedExportTest.assertWrongPassword;
import static com.kodholken.passdroid.EncryptedExportTest.entries;
import static com.kodholken.passdroid.EncryptedExportTest.open;
import static com.kodholken.passdroid.EncryptedExportTest.resource;
import static com.kodholken.passdroid.ThirdPartyImporterTest.lines;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.TimeZone;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.bouncycastle.crypto.params.Argon2Parameters;
import org.bouncycastle.util.encoders.Base64;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class BitwardenEncryptedExportTest {
    private static final String LOGIN = "{\"encrypted\":false,\"items\":[" +
            "{\"type\":1,\"name\":\"Shop\",\"login\":{\"username\":\"alice\"," +
            "\"password\":\"s3cret\"}},{\"type\":3,\"name\":\"Card\"}]}";
    private static final String LOGIN_ENTRY = lines("system: Shop", "username: alice",
                                                    "password: s3cret");
    private static final String PBKDF2 = "\"kdfType\":0,\"kdfIterations\":2,";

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

    /** Encrypt a text with keys derived from another one, as Bitwarden does. */
    private static String encrypt(byte [] key, String text) throws Exception {
        byte [] iv = bytes("0123456789abcdef");
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(ForeignCrypto.hkdfExpand(key, bytes("enc")), "AES"),
                    new IvParameterSpec(iv));
        byte [] encrypted = cipher.doFinal(bytes(text));
        byte [] mac = ForeignCrypto.hmacSha256(ForeignCrypto.hkdfExpand(key, bytes("mac")),
                                               iv, encrypted);
        return "2." + Base64.toBase64String(iv) + "|" + Base64.toBase64String(encrypted) +
               "|" + Base64.toBase64String(mac);
    }

    private static byte [] file(String settings, String validation, String data) {
        return bytes("{\"encrypted\":true,\"passwordProtected\":true,\"salt\":\"c2FsdA==\"," +
                     settings + "\"encKeyValidation_DO_NOT_EDIT\":\"" + validation +
                     "\",\"data\":\"" + data + "\"}");
    }

    /** @return a file with few iterations, to keep the tests fast. */
    private static byte [] file(String password, String content) throws Exception {
        byte [] key = MasterKey.deriveKey(password, bytes("c2FsdA=="), 2);
        return file(PBKDF2, encrypt(key, "check"), encrypt(key, content));
    }

    private static byte [] withSettings(String settings) {
        return file(settings, "2.a|b|c", "2.a|b|c");
    }

    @Test
    public void readsAFileWithPbkdf2() throws Exception {
        FileImporter importer = open(resource("bitwarden_encrypted_export.json"), "a");
        assertEquals("Bitwarden JSON", importer.getFormat());
        assertFalse(importer.isAuthenticatorExport());
        assertEquals(0, importer.getSkipped());
        assertArrayEquals(new String [] { lines(
                "system: KeePassXC", "username: keepassxc", "password: TYsbQUyeD3qrav",
                "totp: fsfsfsfsefefef", "url: https://keepassxc.org", "pinned: yes",
                "note: KeePassXC password manager",
                "URL: https://github.com/keepassxreboot/keepassxc")
        }, ThirdPartyImporterTest.entries(importer.getPasswordEntries()));
    }

    @Test
    public void readsAFileWithArgon2() throws Exception {
        FileImporter importer = open(resource("bitwarden_encrypted_argon2id_export.json"), "a");
        assertEquals(0, importer.getSkipped());
        assertArrayEquals(new String [] { lines(
                "system: KeePassXC", "username: keepassxc", "password: TYsbQUyeD3qrav",
                "totp: fsfsfsfsefefef", "url: https://keepassxc.org",
                "date: 2023-01-03T01:00", "pinned: yes", "note: KeePassXC password manager",
                "URL: https://github.com/keepassxreboot/keepassxc")
        }, ThirdPartyImporterTest.entries(importer.getPasswordEntries()));
    }

    @Test
    public void readsAFileWithAnyPassword() throws Exception {
        for (String password : new String [] { "p4ss", "žaba 😀", "" }) {
            byte [] file = file(password, LOGIN);
            assertArrayEquals(new String [] { LOGIN_ENTRY }, entries(file, password));
            assertEquals(1, open(file, password).getSkipped());
        }
    }

    @Test
    public void wrongPasswordIsRecognized() throws Exception {
        assertWrongPassword(resource("bitwarden_encrypted_export.json"), "b");
        assertWrongPassword(resource("bitwarden_encrypted_argon2id_export.json"), "");
        assertWrongPassword(file("p4ss", LOGIN), "p4sS");
    }

    @Test
    public void damageIsFound() throws Exception {
        // What isn't needed can change: the name of the settings that PBKDF2
        // doesn't have, and the whitespace
        assertTrue(assertDamageIsFound(file("p4ss", LOGIN), "p4ss", 1) < 10);

        String check = encrypt(MasterKey.deriveKey("p4ss", bytes("c2FsdA=="), 2), "check");
        for (String data : new String [] { "", "s3cret", "2.s3cret", "0.a|b|c", "2.a|b",
                                           "2.s3cret!|s3cret!|s3cret!", check.replace("2.", "2.A") }) {
            assertDamaged("The file is damaged", file(PBKDF2, check, data), "p4ss");
        }
        assertDamaged("The file is damaged", file(PBKDF2, "s3cret", check), "p4ss");
    }

    @Test
    public void contentIsCheckedAsInTheClear() throws Exception {
        assertDamaged("The file is damaged, it is not valid JSON", file("p4ss", "{s3cret"), "p4ss");
        assertDamaged("The file has no logins or notes",
                      file("p4ss", "{\"encrypted\":false,\"items\":[]}"), "p4ss");
        assertDamaged("The file is encrypted",
                      file("p4ss", new String(file("p4ss", LOGIN), StandardCharsets.UTF_8)), "p4ss");
    }

    @Test
    public void settingsHaveLimits() throws Exception {
        long memory = ForeignCrypto.maxMemory() / 1024;
        // Accepted, so that a password would be asked for
        assertTrue(new FileImporter(withSettings(
                "\"kdfType\":0,\"kdfIterations\":10000000,")).isEncrypted());
        assertTrue(new FileImporter(withSettings("\"kdfType\":1,\"kdfIterations\":2," +
                "\"kdfMemory\":" + memory + ",\"kdfParallelism\":4,")).isEncrypted());

        assertRefused("Decrypting the file would take too long",
                      withSettings("\"kdfType\":0,\"kdfIterations\":10000001,"));
        assertRefused("Decrypting the file takes " + (memory + 1) + " MiB", withSettings(
                "\"kdfType\":1,\"kdfIterations\":2,\"kdfMemory\":" + (memory + 1) +
                ",\"kdfParallelism\":4,"));
        // Would overflow an int as KiB
        assertRefused("Decrypting the file takes 4194304 MiB", withSettings(
                "\"kdfType\":1,\"kdfIterations\":2,\"kdfMemory\":4194304,\"kdfParallelism\":4,"));
        assertRefused("Decrypting the file would take too long", withSettings(
                "\"kdfType\":1,\"kdfIterations\":1000,\"kdfMemory\":17,\"kdfParallelism\":1,"));

        String [] unsupported = {
            "", "\"kdfType\":0,", "\"kdfType\":0,\"kdfIterations\":0,",
            "\"kdfType\":0,\"kdfIterations\":\"s3cret\",", "\"kdfType\":2,\"kdfIterations\":2,",
            "\"kdfType\":1,\"kdfIterations\":2,",
            "\"kdfType\":1,\"kdfIterations\":2,\"kdfMemory\":16,\"kdfParallelism\":0,"
        };
        for (String settings : unsupported) {
            assertRefused("The key derivation of the file has settings", withSettings(settings));
        }
    }

    @Test
    public void keyIsDerivedWithTheSaltAsText() throws Exception {
        byte [] key = ForeignCrypto.argon2(Argon2Parameters.ARGON2_id,
                Argon2Parameters.ARGON2_VERSION_13, bytes("p4ss"),
                MessageDigest.getInstance("SHA-256").digest(bytes("c2FsdA==")),
                1, 1024, 1);
        byte [] file = file("\"kdfType\":1,\"kdfIterations\":1,\"kdfMemory\":1," +
                            "\"kdfParallelism\":1,", encrypt(key, "check"), encrypt(key, LOGIN));
        assertArrayEquals(new String [] { LOGIN_ENTRY }, entries(file, "p4ss"));
    }
}
