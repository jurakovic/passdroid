package com.kodholken.passdroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Random;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

import org.bouncycastle.crypto.params.Argon2Parameters;
import org.bouncycastle.util.encoders.Hex;
import org.junit.Test;

public class ForeignCryptoTest {
    private static final String TOO_MUCH_MEMORY = "Decrypting the file takes ";
    private static final String TOO_LONG = "Decrypting the file would take too long";
    private static final String UNSUPPORTED = "The key derivation of the file has settings";

    private static byte [] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String argon2(int type, int version, int iterations, int memory, int lanes) {
        return Hex.toHexString(ForeignCrypto.argon2(type, version, bytes("password"),
                                                    bytes("somesalt"), iterations, memory, lanes));
    }

    /**
     * Hashes made with the reference implementation. The vectors of RFC 9106
     * have a secret and associated data, which no format uses.
     */
    @Test
    public void argon2MatchesTheReferenceImplementation() {
        int id = Argon2Parameters.ARGON2_id;
        int d = Argon2Parameters.ARGON2_d;
        int v13 = Argon2Parameters.ARGON2_VERSION_13;
        int v10 = Argon2Parameters.ARGON2_VERSION_10;
        assertEquals("09316115d5cf24ed5a15a31a3ba326e5cf32edc24702987c02b6566f61913cf7",
                     argon2(id, v13, 2, 65536, 1));
        assertEquals("079f6391325e5abd176a714532606b86314eefcbab56837ddcff0a4dfd7b0436",
                     argon2(id, v13, 3, 256, 4));
        assertEquals("76a7e6a7eaec2f0ab00bc28dc769cc910ee2352177991d6dd8f17c2c605befdd",
                     argon2(id, v10, 3, 256, 4));
        assertEquals("955e5d5b163a1b60bba35fc36d0496474fba4f6b59ad53628666f07fb2f93eaf",
                     argon2(d, v13, 2, 65536, 1));
        assertEquals("78ea0f636e403d8eb94872540ef82d87b1afd6392ae2982b7fa0e5a021a9a3f6",
                     argon2(d, v13, 3, 256, 4));
        assertEquals("40d1f0ee1dbb4f062f5a2762ee102a93f5a10c4f17cd4bc28edb0066be35f802",
                     argon2(d, v10, 3, 256, 4));
    }

    /** The vectors of RFC 7914 are 64 bytes long, of which 32 are the start. */
    @Test
    public void scryptMatchesRfc7914() {
        assertEquals("77d6576238657b203b19ca42c18a0497f16b4844e3074ae8dfdffa3fede21442",
                     Hex.toHexString(ForeignCrypto.scrypt(bytes(""), bytes(""), 16, 1, 1)));
        assertEquals("fdbabe1c9d3472007856e7190d01e9fe7c6ad7cbc8237830e77376634b373162",
                     Hex.toHexString(ForeignCrypto.scrypt(bytes("password"), bytes("NaCl"),
                                                          1024, 8, 16)));
        assertEquals("7023bdcb3afd7348461c06cd81fd38ebfda8fbba904f8e3ea9b543f6545da1f2",
                     Hex.toHexString(ForeignCrypto.scrypt(bytes("pleaseletmein"),
                                                          bytes("SodiumChloride"), 16384, 8, 1)));
    }

    /** The first block of the test cases 1 to 3 of RFC 5869. */
    @Test
    public void hkdfExpandMatchesRfc5869() throws Exception {
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf",
                     Hex.toHexString(ForeignCrypto.hkdfExpand(
                Hex.decode("077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5"),
                Hex.decode("f0f1f2f3f4f5f6f7f8f9"))));

        byte [] info = new byte[80];
        for (int i = 0; i < info.length; i++) {
            info[i] = (byte) (0xb0 + i);
        }
        assertEquals("b11e398dc80327a1c8e7f78c596a49344f012eda2d4efad8a050cc4c19afa97c",
                     Hex.toHexString(ForeignCrypto.hkdfExpand(
                Hex.decode("06a6b88c5853361a06104c9ceb35b45cef760014904671014a193f40c15fc244"),
                info)));

        assertEquals("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d",
                     Hex.toHexString(ForeignCrypto.hkdfExpand(
                Hex.decode("19ef24a32c717b167f33a91d6f648bdf96596776afdb6377ac434c1c293ccb04"),
                new byte[0])));
    }

    /** The encryption of RFC 8439, section 2.4.2, which starts at block 1. */
    @Test
    public void chaCha20MatchesRfc8439() {
        byte [] key = new byte[32];
        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) i;
        }
        byte [] text = new byte[64 + 16];
        System.arraycopy(bytes("Ladies and Gentl"), 0, text, 64, 16);
        byte [] encrypted = ForeignCrypto.process(ForeignCrypto.chaCha20(
                key, Hex.decode("000000000000004a00000000")), text);
        assertEquals("6e2e359a2568f98041ba0728dd0d6981",
                     Hex.toHexString(encrypted, 64, 16));
    }

    @Test
    public void aesKdfMatchesTheRepeatedEncryption() throws Exception {
        Random random = new Random(1);
        byte [] key = new byte[32];
        byte [] seed = new byte[32];
        random.nextBytes(key);
        random.nextBytes(seed);
        for (int rounds : new int [] { 1, 2, 4095, 4096, 4097, 10000 }) {
            Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(seed, "AES"));
            byte [] expected = key.clone();
            for (int i = 0; i < rounds; i++) {
                expected = cipher.doFinal(expected);
            }
            assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(expected),
                              ForeignCrypto.aesKdf(key, seed, rounds));
        }
    }

    private interface Check {
        void run() throws FileImporterException;
    }

    /** @param message the start of the expected message. */
    private static void assertRefused(String message, Check check) {
        try {
            check.run();
            fail("The settings were accepted");
        } catch (FileImporterException ex) {
            assertTrue(ex.getMessage(), ex.getMessage().startsWith(message));
            assertFalse(ex.isWrongKey());
        }
    }

    private static void assertArgon2Refused(String message, long iterations, long memory,
                                            long lanes) {
        assertRefused(message, () -> ForeignCrypto.checkArgon2(iterations, memory, lanes));
    }

    @Test
    public void argon2HasLimits() throws Exception {
        long memory = ForeignCrypto.maxMemory();
        long work = ForeignCrypto.MAX_ARGON2_WORK;

        // The defaults of Bitwarden and KeePassXC
        ForeignCrypto.checkArgon2(3, 64 * 1024, 4);
        ForeignCrypto.checkArgon2(20, 64 * 1024, 4);

        ForeignCrypto.checkArgon2(1, 8, 1);
        assertArgon2Refused(UNSUPPORTED, 1, 7, 1);
        assertArgon2Refused(UNSUPPORTED, 1, 0, 1);
        assertArgon2Refused(UNSUPPORTED, 1, -1, 1);
        assertArgon2Refused(UNSUPPORTED, 0, 8, 1);
        assertArgon2Refused(UNSUPPORTED, -1, 8, 1);
        assertArgon2Refused(UNSUPPORTED, 1, 8, 0);
        ForeignCrypto.checkArgon2(1, 512, 64);
        assertArgon2Refused(UNSUPPORTED, 1, 511, 64);
        assertArgon2Refused(UNSUPPORTED, 1, 520, 65);

        ForeignCrypto.checkArgon2(1, memory, 1);
        assertArgon2Refused(TOO_MUCH_MEMORY, 1, memory + 1, 1);
        assertArgon2Refused(TOO_MUCH_MEMORY, 1, Long.MAX_VALUE, 1);

        ForeignCrypto.checkArgon2(work / 1024, 1024, 1);
        assertArgon2Refused(TOO_LONG, work / 1024 + 1, 1024, 1);
        assertArgon2Refused(TOO_LONG, Long.MAX_VALUE, 1024, 1);
    }

    @Test
    public void scryptHasLimits() throws Exception {
        // The defaults of Aegis
        ForeignCrypto.checkScrypt(32768, 8, 1);

        ForeignCrypto.checkScrypt(2, 1, 1);
        ForeignCrypto.checkScrypt(2, 1, 16);
        int [] [] unsupported = {
            { 0, 8, 1 }, { 1, 8, 1 }, { -1, 8, 1 }, { Integer.MIN_VALUE, 8, 1 },
            { 32767, 8, 1 }, { 1024, 0, 1 }, { 1024, -1, 1 }, { 1024, 8, 0 }, { 1024, 8, 17 }
        };
        for (int [] settings : unsupported) {
            assertRefused(UNSUPPORTED, () -> ForeignCrypto.checkScrypt(
                    settings[0], settings[1], settings[2]));
        }

        // 1 MiB for each r
        int r = (int) (ForeignCrypto.maxMemory() / 1024);
        ForeignCrypto.checkScrypt(8192, r, 1);
        assertRefused(TOO_MUCH_MEMORY, () -> ForeignCrypto.checkScrypt(8192, r + 1, 1));
        assertRefused(TOO_MUCH_MEMORY,
                      () -> ForeignCrypto.checkScrypt(1 << 30, Integer.MAX_VALUE, 1));
    }

    @Test
    public void aesKdfHasLimits() throws Exception {
        ForeignCrypto.checkAesKdf(1);
        ForeignCrypto.checkAesKdf(1000000000);
        assertRefused(UNSUPPORTED, () -> ForeignCrypto.checkAesKdf(0));
        assertRefused(UNSUPPORTED, () -> ForeignCrypto.checkAesKdf(-1));
        assertRefused(TOO_LONG, () -> ForeignCrypto.checkAesKdf(1000000001));
    }

    @Test
    public void pbkdf2HasLimits() throws Exception {
        ForeignCrypto.checkPbkdf2(1);
        ForeignCrypto.checkPbkdf2(10000000);
        assertRefused(UNSUPPORTED, () -> ForeignCrypto.checkPbkdf2(0));
        assertRefused(UNSUPPORTED, () -> ForeignCrypto.checkPbkdf2(-1));
        assertRefused(TOO_LONG, () -> ForeignCrypto.checkPbkdf2(10000001));
    }
}
