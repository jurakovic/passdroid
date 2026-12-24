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
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import org.bouncycastle.util.encoders.Base64;
import org.bouncycastle.util.encoders.Hex;
import org.junit.Test;

public class AegisEncryptedExportTest {
    private static final byte [] MASTER_KEY = bytes("the master key, 32 bytes long...");
    private static final byte [] NONCE = bytes("twelve bytes");
    private static final String CONTENT = "{\"version\":3,\"entries\":[" +
            "{\"type\":\"totp\",\"name\":\"alice\",\"issuer\":\"GitHub\",\"note\":\"s3cret\"," +
            "\"info\":{\"secret\":\"" + SECRET + "\"}},{\"type\":\"hotp\",\"name\":\"bob\"}]}";
    private static final String ENTRY = lines("system: GitHub", "username: alice",
                                              "totp: " + SECRET, "note: s3cret");
    // Settings of scrypt that keep the tests fast
    private static final String SCRYPT = "\"n\":2,\"r\":1,\"p\":1";
    // One for a fingerprint, which has no salt
    private static final String BIOMETRIC_SLOT = "{\"type\":2,\"key\":\"00\"," +
            "\"key_params\":{\"nonce\":\"00\",\"tag\":\"00\"}}";

    private static byte [] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * @param withEncrypted a text of JSON, where %1$s stands for the encrypted
     *                      data and %2$s for the parameters, both in quotes
     *                      or braces.
     */
    private static String encrypt(byte [] key, byte [] data, boolean hex, String withEncrypted) {
        byte [] encrypted = Crypto.encryptAesGcm(key, NONCE, data, new byte[0]);
        byte [] tag = Arrays.copyOfRange(encrypted, data.length, encrypted.length);
        encrypted = Arrays.copyOf(encrypted, data.length);
        return String.format(withEncrypted,
                "\"" + (hex ? Hex.toHexString(encrypted) : Base64.toBase64String(encrypted)) + "\"",
                "{\"nonce\":\"" + Hex.toHexString(NONCE) + "\",\"tag\":\"" +
                Hex.toHexString(tag) + "\"}");
    }

    private static String slot(String password) {
        byte [] key = ForeignCrypto.scrypt(bytes(password), bytes("salt"), 2, 1, 1);
        return encrypt(key, MASTER_KEY, true, "{\"type\":1,\"key\":%1$s,\"key_params\":%2$s," +
                       SCRYPT + ",\"salt\":\"" + Hex.toHexString(bytes("salt")) + "\"}");
    }

    private static byte [] file(String content, String ... slots) {
        return bytes(encrypt(MASTER_KEY, bytes(content), false,
                             "{\"version\":1,\"header\":{\"slots\":[" + String.join(",", slots) +
                             "],\"params\":%2$s},\"db\":%1$s}"));
    }

    @Test
    public void readsAFileOfAegis() throws Exception {
        FileImporter importer = open(resource("aegis_encrypted.json"), "test");
        assertEquals("Aegis", importer.getFormat());
        assertTrue(importer.isAuthenticatorExport());
        // Two counter-based ones, one of Steam and one of Yandex
        assertEquals(4, importer.getSkipped());
        assertArrayEquals(new String [] {
            lines("system: Deno", "username: Mason", "totp: 4SJHB4GSD43FZBAI7C2HLRJGPQ"),
            lines("system: SPDX", "username: James", "totp: otpauth://totp/SPDX:James?" +
                  "secret=5OM4WOOGPLQEF6UGN3CPEOOLWU&issuer=SPDX&algorithm=SHA256" +
                  "&digits=7&period=20"),
            lines("system: Airbnb", "username: Elijah", "totp: otpauth://totp/Airbnb:Elijah?" +
                  "secret=7ELGJSGXNCCTV3O6LKJWYFV2RA&issuer=Airbnb&algorithm=SHA512" +
                  "&digits=8&period=50")
        }, ThirdPartyImporterTest.entries(importer.getPasswordEntries()));
        assertWrongPassword(resource("aegis_encrypted.json"), "Test");
    }

    @Test
    public void anyPasswordSlotOpensAFile() throws Exception {
        byte [] file = file(CONTENT, BIOMETRIC_SLOT, slot("žaba 😀"), slot("backup"));
        for (String password : new String [] { "žaba 😀", "backup" }) {
            assertArrayEquals(new String [] { ENTRY }, entries(file, password));
            assertEquals(1, open(file, password).getSkipped());
        }
        assertWrongPassword(file, "Backup");
        assertWrongPassword(file, "");
    }

    @Test
    public void damageIsFound() throws Exception {
        // The version, which isn't read
        assertTrue(assertDamageIsFound(file(CONTENT, slot("p4ss")), "p4ss", 1) < 15);

        String file = new String(file(CONTENT, slot("p4ss")), StandardCharsets.UTF_8);
        // A nonce of another length, which not every provider refuses
        assertDamaged("The file is damaged",
                      bytes(file.replace(Hex.toHexString(NONCE), "00")), "p4ss");
        assertDamaged("The file is damaged",
                      bytes(file.replaceFirst("\"db\":\"[^\"]*", "\"db\":\"s3cret!")), "p4ss");
        assertDamaged("The file is damaged", file("{s3cret", slot("p4ss")), "p4ss");
    }

    @Test
    public void fileWithoutSecretsIsRefused() throws Exception {
        assertDamaged("The file has no 2FA secrets to import",
                      file("{\"entries\":[]}", slot("p4ss")), "p4ss");
    }

    @Test
    public void settingsHaveLimits() throws Exception {
        String slot = slot("p4ss");
        int r = (int) (ForeignCrypto.maxMemory() / 1024);
        assertRefused("Decrypting the file takes " + (r + 1) + " MiB", file(CONTENT, slot,
                slot.replace(SCRYPT, "\"n\":8192,\"r\":" + (r + 1) + ",\"p\":1")));

        String message = "The key derivation of the file has settings";
        assertRefused(message, file(CONTENT, slot.replace(SCRYPT, "\"n\":3,\"r\":1,\"p\":1")));
        assertRefused(message, file(CONTENT, slot.replace(SCRYPT, "\"n\":2")));
        // No slot for a password
        assertRefused(message, file(CONTENT));
        assertRefused(message, file(CONTENT, BIOMETRIC_SLOT));
        assertRefused(message, bytes("{\"header\":{},\"db\":\"s3cret\"}"));

        String [] slots = Collections.nCopies(AegisEncryptedExport.MAX_SLOTS, slot).
                toArray(new String[0]);
        assertArrayEquals(new String [] { ENTRY }, entries(file(CONTENT, slots), "p4ss"));
        assertRefused(message, file(CONTENT, Collections.nCopies(
                AegisEncryptedExport.MAX_SLOTS + 1, slot).toArray(new String[0])));
    }
}
