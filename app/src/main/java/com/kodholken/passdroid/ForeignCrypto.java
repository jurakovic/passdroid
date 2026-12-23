package com.kodholken.passdroid;

import java.security.GeneralSecurityException;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.generators.SCrypt;
import org.bouncycastle.crypto.params.Argon2Parameters;

/**
 * The cryptography of other apps' encrypted exports, see EncryptedExport.
 * What Android lacks is BouncyCastle's, through its lightweight API: it isn't
 * registered as a provider, and Passdroid++'s own data uses only Crypto and
 * MasterKey, with the platform's algorithms.
 *
 * A file has the settings of its key derivation in the clear. The check
 * methods refuse those that would take more memory or time than a phone has,
 * before anything is derived.
 */
final class ForeignCrypto {
    private static final int KEY_LENGTH = 32;

    // Argon2's iterations times its memory in KiB, 16 GiB: about 80 times the
    // work of Bitwarden's defaults
    static final long MAX_ARGON2_WORK = 16L * 1024 * 1024;
    static final int MAX_ARGON2_LANES = 64;
    static final int MAX_SCRYPT_PARALLELIZATION = 16;

    private ForeignCrypto() {
    }

    /**
     * @return the most memory a key derivation may take, in KiB: half of the
     *         app's heap, since the file and its content need some too.
     */
    static long maxMemory() {
        return Runtime.getRuntime().maxMemory() / 2 / 1024;
    }

    private static void checkMemory(long memory) throws FileImporterException {
        if (memory > maxMemory()) {
            throw new FileImporterException("Decrypting the file takes " +
                    (memory + 1023) / 1024 + " MiB of memory, and only " + maxMemory() / 1024 +
                    " MiB can be used here. Lower the memory of its key " +
                    "derivation in the other app");
        }
    }

    private static FileImporterException takesTooLong() {
        return new FileImporterException("Decrypting the file would take too long. " +
                "Lower the iterations of its key derivation in the other app");
    }

    static FileImporterException unsupportedSettings() {
        return new FileImporterException("The key derivation of the file has settings " +
                                         "that are damaged or not supported");
    }

    /** @param memory in KiB. */
    static void checkArgon2(long iterations, long memory, long lanes)
            throws FileImporterException {
        // Each lane needs 8 blocks of 1 KiB
        if (iterations < 1 || lanes < 1 || lanes > MAX_ARGON2_LANES || memory < 8 * lanes) {
            throw unsupportedSettings();
        }
        checkMemory(memory);
        if (iterations > MAX_ARGON2_WORK / memory) {
            throw takesTooLong();
        }
    }

    /** The parameters are those of RFC 7914. */
    static void checkScrypt(int n, int r, int p) throws FileImporterException {
        if (n < 2 || Integer.bitCount(n) != 1 || r < 1 || p < 1 ||
            p > MAX_SCRYPT_PARALLELIZATION) {
            throw unsupportedSettings();
        }
        // It works on 128 * n * r bytes, p times. So the limit of the memory
        // is one of the time too.
        checkMemory((long) n * r / 8);
    }

    static void checkPbkdf2(long iterations) throws FileImporterException {
        if (iterations < 1) {
            throw unsupportedSettings();
        }
        if (iterations > MasterKey.MAX_ITERATIONS) {
            throw takesTooLong();
        }
    }

    /**
     * Derive a 256 bit key with settings that passed checkArgon2().
     *
     * @param type    a type of Argon2Parameters, e.g. ARGON2_id.
     * @param version a version of Argon2Parameters, e.g. ARGON2_VERSION_13.
     * @param memory  in KiB.
     */
    static byte [] argon2(int type, int version, byte [] password, byte [] salt,
                          int iterations, int memory, int lanes) {
        Argon2BytesGenerator generator = new Argon2BytesGenerator();
        generator.init(new Argon2Parameters.Builder(type)
                .withVersion(version)
                .withSalt(salt)
                .withIterations(iterations)
                .withMemoryAsKB(memory)
                .withParallelism(lanes)
                .build());
        byte [] key = new byte[KEY_LENGTH];
        generator.generateBytes(password, key);
        return key;
    }

    /** Derive a 256 bit key with settings that passed checkScrypt(). */
    static byte [] scrypt(byte [] password, byte [] salt, int n, int r, int p) {
        return SCrypt.generate(password, salt, n, r, p, KEY_LENGTH);
    }

    /**
     * The expand step of HKDF with SHA-256, see RFC 5869, for a key of 256
     * bits, which is its first block.
     */
    static byte [] hkdfExpand(byte [] key, byte [] info) throws GeneralSecurityException {
        return hmacSha256(key, info, new byte [] { 1 });
    }

    /** @param data the parts of the data, one after the other. */
    static byte [] hmacSha256(byte [] key, byte [] ... data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        for (byte [] part : data) {
            mac.update(part);
        }
        return mac.doFinal();
    }

    /** Decrypt AES in CBC mode with PKCS #7 padding. */
    static byte [] decryptAesCbc(byte [] key, byte [] iv, byte [] encrypted)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new IvParameterSpec(iv));
        return cipher.doFinal(encrypted);
    }
}
