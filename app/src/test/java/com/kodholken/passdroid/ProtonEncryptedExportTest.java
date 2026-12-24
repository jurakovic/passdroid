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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Date;
import java.util.TimeZone;

import org.bouncycastle.bcpg.ArmoredOutputStream;
import org.bouncycastle.bcpg.CompressionAlgorithmTags;
import org.bouncycastle.bcpg.HashAlgorithmTags;
import org.bouncycastle.bcpg.S2K;
import org.bouncycastle.bcpg.SymmetricKeyAlgorithmTags;
import org.bouncycastle.openpgp.PGPCompressedDataGenerator;
import org.bouncycastle.openpgp.PGPEncryptedDataGenerator;
import org.bouncycastle.openpgp.PGPLiteralData;
import org.bouncycastle.openpgp.PGPLiteralDataGenerator;
import org.bouncycastle.openpgp.operator.bc.BcPBEKeyEncryptionMethodGenerator;
import org.bouncycastle.openpgp.operator.bc.BcPGPDataEncryptorBuilder;
import org.bouncycastle.openpgp.operator.bc.BcPGPDigestCalculatorProvider;
import org.bouncycastle.util.encoders.Base64;
import org.bouncycastle.util.encoders.Hex;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ProtonEncryptedExportTest {
    private static final String CONTENT = "{\"vaults\":{\"v\":{\"items\":[{\"state\":1," +
            "\"data\":{\"type\":\"login\",\"metadata\":{\"name\":\"Shop\"}," +
            "\"content\":{\"itemUsername\":\"alice\",\"password\":\"s3cret\"}}}]}}}";
    private static final String ENTRY = lines("system: Shop", "username: alice",
                                              "password: s3cret");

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

    private static byte [] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** @return how the key is derived in most tests, with little hashing. */
    private static BcPBEKeyEncryptionMethodGenerator password(String password) throws Exception {
        return new BcPBEKeyEncryptionMethodGenerator(password.toCharArray(),
                new BcPGPDigestCalculatorProvider().get(HashAlgorithmTags.SHA256), 0);
    }

    private static byte [] file(byte [] content, boolean compressed, boolean integrity,
                                BcPBEKeyEncryptionMethodGenerator method) throws Exception {
        ByteArrayOutputStream packets = new ByteArrayOutputStream();
        PGPCompressedDataGenerator compression = new PGPCompressedDataGenerator(
                compressed ? CompressionAlgorithmTags.ZLIB :
                             CompressionAlgorithmTags.UNCOMPRESSED);
        try (OutputStream literal = new PGPLiteralDataGenerator().open(
                 compressed ? compression.open(packets) : packets, PGPLiteralData.BINARY, "",
                 content.length, new Date(0))) {
            literal.write(content);
        }
        compression.close();

        PGPEncryptedDataGenerator encryption = new PGPEncryptedDataGenerator(
                new BcPGPDataEncryptorBuilder(SymmetricKeyAlgorithmTags.AES_256).
                        setWithIntegrityPacket(integrity));
        encryption.addMethod(method);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (OutputStream armored = ArmoredOutputStream.builder().build(output);
             OutputStream encrypted = encryption.open(armored, packets.size())) {
            packets.writeTo(encrypted);
        }
        return output.toByteArray();
    }

    private static byte [] file(String content, String password) throws Exception {
        return file(bytes(content), false, true, password(password));
    }

    @Test
    public void readsFilesOfProtonsLibrary() throws Exception {
        String [] expected = {
            lines("system: Shop", "email: alice@example.com", "username: alice",
                  "password: p4ss", "totp: " + SECRET, "url: https://example.com",
                  "date: 2023-11-15T00:13", "pinned: yes", "note: my note", "PIN: 1234")
        };
        for (String name : new String [] { "proton_pass_export.pgp",
                                           "proton_pass_argon2_export.pgp" }) {
            FileImporter importer = open(resource(name), "žaba p4ss");
            assertEquals("Proton Pass JSON", importer.getFormat());
            assertEquals(1, importer.getSkipped());
            assertArrayEquals(expected,
                              ThirdPartyImporterTest.entries(importer.getPasswordEntries()));
            assertWrongPassword(resource(name), "zaba p4ss");
        }
    }

    /** An export from Proton's own tests, whose password isn't known. */
    @Test
    public void findsTheMessageInAZipFile() throws Exception {
        File zip = folder.newFile();
        Files.write(zip.toPath(), resource("proton_pass_unknown_password.zip"));
        try (FileChannel channel = FileChannel.open(zip.toPath())) {
            byte [] data = ThirdPartyImporter.readZip(channel, 10000);
            assertEquals("Proton Pass JSON", ThirdPartyImporter.findEncrypted(data).format);
            assertWrongPassword(data, "password");
        }
    }

    @Test
    public void anyWrongPasswordIsRecognized() throws Exception {
        byte [] file = file(CONTENT, "p4ss");
        assertArrayEquals(new String [] { ENTRY }, entries(file, "p4ss"));
        // Each gives another random session key, which may be for an algorithm
        // that takes no key of this length
        for (int i = 0; i < 3000; i++) {
            assertWrongPassword(file, "wrong " + i);
        }
        assertWrongPassword(file, "");
    }

    @Test
    public void readsCompressedContent() throws Exception {
        assertArrayEquals(new String [] { ENTRY },
                          entries(file(bytes(CONTENT), true, true, password("p4ss")), "p4ss"));
    }

    @Test
    public void damageIsFound() throws Exception {
        // The lines with the version and at the end, which don't matter
        assertTrue(assertDamageIsFound(file(CONTENT, "p4ss"), "p4ss", 1) < 75);
        assertDamageIsFound(file(bytes(CONTENT), true, true, password("p4ss")), "p4ss", 1);
        assertRefused("The file is damaged", bytes("-----BEGIN PGP MESSAGE-----"));
        assertDamaged("The file is damaged, it is not valid JSON", file("{s3cret", "p4ss"), "p4ss");
    }

    @Test
    public void contentHasALimit() throws Exception {
        assertDamaged("The file is too large", file(new byte[FileImporter.MAX_FILE_SIZE + 1], true,
                                                    true, password("p4ss")), "p4ss");
    }

    @Test
    public void fileWithoutIntegrityProtectionIsRefused() throws Exception {
        assertRefused("The encryption of the file has no protection against changes",
                      file(bytes(CONTENT), false, false, password("p4ss")));
    }

    @Test
    public void messageForAKeyIsRefused() throws Exception {
        // A session key for an RSA key, and an empty packet of encrypted data
        byte [] packets = Hex.decode("840d03000000000000000001000101d20101");
        assertRefused("The file is not encrypted with a password",
                      bytes("-----BEGIN PGP MESSAGE-----\n\n" +
                            Base64.toBase64String(packets) + "\n-----END PGP MESSAGE-----\n"));
    }

    @Test
    public void argon2HasLimits() throws Exception {
        S2K.Argon2Params accepted = new S2K.Argon2Params(new byte[16], 1, 4, 10);
        assertArrayEquals(new String [] { ENTRY }, entries(file(bytes(CONTENT), false, true,
                new BcPBEKeyEncryptionMethodGenerator("p4ss".toCharArray(), accepted)), "p4ss"));

        // Changes the memory in the file: 2^10 KiB, after the salt, the
        // passes and the lanes
        String file = new String(resource("proton_pass_argon2_export.pgp"),
                                 StandardCharsets.UTF_8);
        String [] lines = file.split("\r?\n");
        byte [] first = Base64.decode(lines[2]);
        assertEquals(4, first[4]);  // The type of the S2K
        first[4 + 1 + 16 + 2] = 31;
        lines[2] = Base64.toBase64String(first);
        assertRefused("Decrypting the file takes 2097152 MiB", bytes(String.join("\n", lines)));
    }
}
