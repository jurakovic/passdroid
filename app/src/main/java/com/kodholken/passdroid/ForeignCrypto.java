package com.kodholken.passdroid;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.bouncycastle.crypto.InvalidCipherTextException;
import org.bouncycastle.crypto.StreamCipher;
import org.bouncycastle.crypto.engines.ChaCha7539Engine;
import org.bouncycastle.crypto.engines.TwofishEngine;
import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.generators.SCrypt;
import org.bouncycastle.crypto.modes.CBCBlockCipher;
import org.bouncycastle.crypto.paddings.PKCS7Padding;
import org.bouncycastle.crypto.paddings.PaddedBufferedBlockCipher;
import org.bouncycastle.crypto.params.Argon2Parameters;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.crypto.params.ParametersWithIV;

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
    // About 30 seconds on a computer, and several times as long on a phone
    static final int MAX_AES_KDF_ROUNDS = 1000000000;
    private static final int AES_BLOCK = 16;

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

    static void checkAesKdf(long rounds) throws FileImporterException {
        if (rounds < 1) {
            throw unsupportedSettings();
        }
        if (rounds > MAX_AES_KDF_ROUNDS) {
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
     * The key derivation of KeePass's older databases: each half of the key is
     * encrypted with AES again and again, and both are hashed.
     *
     * AES in CBC mode over zeros gives the same: it encrypts the IV, the half
     * of the key, and then each block it has encrypted, XORed with a zero one.
     * So one call of the platform's cipher does thousands of rounds.
     *
     * @param key  32 bytes.
     * @param seed the AES key.
     */
    static byte [] aesKdf(byte [] key, byte [] seed, int rounds)
            throws GeneralSecurityException {
        byte [] zeros = new byte[4096 * AES_BLOCK];
        byte [] encrypted = new byte[zeros.length];
        byte [] result = new byte[key.length];
        for (int offset = 0; offset < key.length; offset += AES_BLOCK) {
            Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(seed, "AES"),
                        new IvParameterSpec(key, offset, AES_BLOCK));
            int length = 0;
            for (int left = rounds; left > 0; left -= length / AES_BLOCK) {
                length = (int) Math.min((long) left * AES_BLOCK, zeros.length);
                cipher.update(zeros, 0, length, encrypted, 0);
            }
            System.arraycopy(encrypted, length - AES_BLOCK, result, offset, AES_BLOCK);
        }
        return MessageDigest.getInstance("SHA-256").digest(result);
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

    /** Decrypt Twofish in CBC mode with PKCS #7 padding. */
    static byte [] decryptTwofishCbc(byte [] key, byte [] iv, byte [] encrypted)
            throws InvalidCipherTextException {
        PaddedBufferedBlockCipher cipher = new PaddedBufferedBlockCipher(
                CBCBlockCipher.newInstance(new TwofishEngine()), new PKCS7Padding());
        cipher.init(false, new ParametersWithIV(new KeyParameter(key), iv));
        byte [] output = new byte[cipher.getOutputSize(encrypted.length)];
        int length = cipher.processBytes(encrypted, 0, encrypted.length, output, 0);
        length += cipher.doFinal(output, length);
        return Arrays.copyOf(output, length);
    }

    /**
     * @param nonce 12 bytes, as in RFC 8439.
     * @return the cipher, which encrypts and decrypts alike, at the start of
     *         its key stream.
     */
    static StreamCipher chaCha20(byte [] key, byte [] nonce) {
        StreamCipher cipher = new ChaCha7539Engine();
        cipher.init(false, new ParametersWithIV(new KeyParameter(key), nonce));
        return cipher;
    }

    static byte [] process(StreamCipher cipher, byte [] data) {
        byte [] output = new byte[data.length];
        cipher.processBytes(data, 0, data.length, output, 0);
        return output;
    }
}
