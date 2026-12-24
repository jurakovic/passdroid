package com.kodholken.passdroid;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import org.bouncycastle.crypto.StreamCipher;
import org.bouncycastle.crypto.params.Argon2Parameters;
import org.bouncycastle.util.encoders.Hex;

/**
 * A database of KeePass, KeePassXC and other apps in the KDBX 4 format, see
 * https://keepass.info/help/kb/kdbx.html, that a password alone opens. Its
 * encrypted content is XML, see KdbxXmlImporter.
 *
 * All numbers are little endian. A header, with the settings of the
 * encryption in the clear, is followed by its hash, its MAC and the encrypted
 * content in blocks, each with a MAC.
 */
final class KdbxDatabase extends EncryptedExport {
    // The files of KeePass 1 start with the first signature too
    private static final byte [] SIGNATURE = Hex.decode("03d9a29a");
    private static final byte [] KEEPASS_1 = Hex.decode("65fb4bb5");
    private static final int VERSION = 4;

    // The fields of the header
    private static final int END = 0;
    private static final int CIPHER = 2;
    private static final int COMPRESSION = 3;
    private static final int MASTER_SEED = 4;
    private static final int IV = 7;
    private static final int KDF = 11;

    private static final String AES = "31c1f2e6bf714350be5805216afc5aff";
    private static final String CHACHA20 = "d6038a2b8b6f4cb5a524339a31dbb59a";
    private static final String TWOFISH = "ad68f29f576f4bb9a36ad47af965346c";

    private static final String ARGON2D = "ef636ddf8c29444b91f7a9a403e30a0c";
    private static final String ARGON2ID = "9e298b1956db4773b23dfc3ec6f0a1e6";
    private static final String AES_KDF = "7c02bb8279a74ac0927d114a00648238";
    // The id it has in KDBX 3, which the apps write in KDBX 4 too
    private static final String AES_KDF_3 = "c9d9f39a628a4460bf740d08c18a4fea";

    // The fields of the header inside the encrypted content
    private static final int INNER_STREAM = 1;
    private static final int INNER_KEY = 2;
    private static final int INNER_CHACHA20 = 3;
    // Far more than any has; the attachments aren't read into memory
    private static final int MAX_INNER_FIELD = 65536;
    // A file of 10 MB could unpack to a thousand times as much
    private static final long MAX_ATTACHMENTS = 512L * 1024 * 1024;

    private static final int HASH_LENGTH = 32;

    private final byte [] header;
    private final Map<Integer, byte []> fields = new HashMap<Integer, byte []>();
    private final Map<String, byte []> kdf = new HashMap<String, byte []>();
    private final byte [] headerMac;
    private final byte [] blocks;

    KdbxDatabase(byte [] data) throws FileImporterException {
        super("KeePass KDBX");

        ByteBuffer file = littleEndian(data);
        read(file, SIGNATURE.length);
        checkVersion(read(file, 4), read(file, 4));

        int id;
        do {
            id = read(file, 1)[0];
            fields.put(id, readValue(file));
        } while (id != END);

        header = Arrays.copyOf(data, file.position());
        byte [] hash = read(file, HASH_LENGTH);
        headerMac = read(file, HASH_LENGTH);
        blocks = read(file, file.remaining());
        if (!MessageDigest.isEqual(hash, digest("SHA-256", header))) {
            throw damaged();
        }

        readKdf(littleEndian(field(KDF)));
        checkKdf();
        String cipher = Hex.toHexString(field(CIPHER));
        if (!cipher.equals(AES) && !cipher.equals(CHACHA20) && !cipher.equals(TWOFISH)) {
            throw new FileImporterException("The database is encrypted in a way that " +
                                            "isn't supported");
        }
    }

    /** @return whether the file is a database of any version of KeePass. */
    static boolean isKeePass(byte [] data) {
        return data.length >= SIGNATURE.length &&
               Arrays.equals(Arrays.copyOf(data, SIGNATURE.length), SIGNATURE);
    }

    private static void checkVersion(byte [] signature, byte [] version)
            throws FileImporterException {
        ByteBuffer numbers = littleEndian(version);
        int minor = numbers.getShort() & 0xffff;
        int major = numbers.getShort() & 0xffff;
        if (Arrays.equals(signature, KEEPASS_1)) {
            throw new FileImporterException("The database is one of KeePass 1. Open it in " +
                    "KeePass 2 or KeePassXC and save it as KDBX 4, or export it as CSV");
        }
        if (major != VERSION) {
            throw new FileImporterException("The database is in the KDBX " + major + "." +
                    minor + " format. Save it as KDBX 4 in the other app, in the " +
                    "settings of the database, or export it as CSV");
        }
    }

    /** Read the settings of the key derivation, values of any type by name. */
    private void readKdf(ByteBuffer dictionary) throws FileImporterException {
        read(dictionary, 2);  // Its version
        while (read(dictionary, 1)[0] != 0) {
            String name = new String(readValue(dictionary), StandardCharsets.UTF_8);
            kdf.put(name, readValue(dictionary));
        }
    }

    private void checkKdf() throws FileImporterException {
        String id = Hex.toHexString(kdf("$UUID"));
        if (id.equals(ARGON2D) || id.equals(ARGON2ID)) {
            // The memory is in bytes
            ForeignCrypto.checkArgon2(number(kdf("I")), number(kdf("M")) / 1024,
                                      number(kdf("P")));
            long version = number(kdf("V"));
            if (version != Argon2Parameters.ARGON2_VERSION_10 &&
                version != Argon2Parameters.ARGON2_VERSION_13) {
                throw ForeignCrypto.unsupportedSettings();
            }
        } else if (id.equals(AES_KDF) || id.equals(AES_KDF_3)) {
            ForeignCrypto.checkAesKdf(number(kdf("R")));
        } else {
            throw ForeignCrypto.unsupportedSettings();
        }
    }

    @Override
    boolean mayNeedKeyFile() {
        return true;
    }

    @Override
    ThirdPartyImporter.Items open(String password) throws Exception {
        byte [] key = deriveKey(digest("SHA-256", digest("SHA-256",
                password.getBytes(StandardCharsets.UTF_8))));
        byte [] seed = field(MASTER_SEED);
        byte [] macKey = digest("SHA-512", seed, key, new byte [] { 1 });
        if (!MessageDigest.isEqual(headerMac,
                ForeignCrypto.hmacSha256(blockKey(macKey, -1), header))) {
            throw wrongPassword();
        }

        // The password is right, so the errors from here on are errors of the
        // file
        byte [] content = decrypt(digest("SHA-256", seed, key), joinBlocks(macKey));
        InputStream input = new ByteArrayInputStream(content);
        if (number(field(COMPRESSION)) != 0) {
            input = new GZIPInputStream(input);
        }
        StreamCipher stream = readInnerHeader(new DataInputStream(input));
        return KdbxXmlImporter.parse(read(input), stream);
    }

    private byte [] deriveKey(byte [] key) throws GeneralSecurityException,
                                                  FileImporterException {
        String id = Hex.toHexString(kdf("$UUID"));
        if (id.equals(AES_KDF) || id.equals(AES_KDF_3)) {
            return ForeignCrypto.aesKdf(key, kdf("S"), (int) number(kdf("R")));
        }
        return ForeignCrypto.argon2(
                id.equals(ARGON2D) ? Argon2Parameters.ARGON2_d : Argon2Parameters.ARGON2_id,
                (int) number(kdf("V")), key, kdf("S"), (int) number(kdf("I")),
                (int) (number(kdf("M")) / 1024), (int) number(kdf("P")));
    }

    /** @param index the number of the block, or -1 for the header. */
    private static byte [] blockKey(byte [] macKey, long index) {
        return digest("SHA-512", longBytes(index), macKey);
    }

    /** Check the blocks of the encrypted content and put them together. */
    private byte [] joinBlocks(byte [] macKey)
            throws GeneralSecurityException, FileImporterException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        ByteBuffer input = littleEndian(blocks);
        byte [] block;
        long index = 0;
        do {
            byte [] mac = read(input, HASH_LENGTH);
            byte [] length = read(input, 4);
            block = read(input, littleEndian(length).getInt());
            if (!MessageDigest.isEqual(mac, ForeignCrypto.hmacSha256(
                    blockKey(macKey, index), longBytes(index), length, block))) {
                throw damaged();
            }
            result.write(block, 0, block.length);
            index++;
        } while (block.length > 0);
        return result.toByteArray();
    }

    private byte [] decrypt(byte [] key, byte [] encrypted) throws Exception {
        byte [] iv = field(IV);
        String cipher = Hex.toHexString(field(CIPHER));
        if (cipher.equals(AES)) {
            return ForeignCrypto.decryptAesCbc(key, iv, encrypted);
        }
        if (cipher.equals(TWOFISH)) {
            return ForeignCrypto.decryptTwofishCbc(key, iv, encrypted);
        }
        return ForeignCrypto.process(ForeignCrypto.chaCha20(key, iv), encrypted);
    }

    /**
     * Read the header in front of the XML, and skip the attachments in it, so
     * that they don't count for the size.
     *
     * @return the cipher that encrypts the protected values of the XML once
     *         more.
     */
    private static StreamCipher readInnerHeader(DataInputStream input)
            throws IOException, FileImporterException {
        int stream = 0;
        byte [] key = null;
        long skipped = 0;
        int id;
        do {
            id = input.readByte();
            int length = Integer.reverseBytes(input.readInt());
            if (id == INNER_STREAM || id == INNER_KEY) {
                if (length < 0 || length > MAX_INNER_FIELD) {
                    throw damaged();
                }
                byte [] value = new byte[length];
                input.readFully(value);
                if (id == INNER_STREAM) {
                    stream = (int) number(value);
                } else {
                    key = value;
                }
            } else {
                skipped += length & 0xffffffffL;
                if (skipped > MAX_ATTACHMENTS) {
                    throw new FileImporterException("The attachments in the file are too large");
                }
                skip(input, length);
            }
        } while (id != END);

        if (key == null || stream != INNER_CHACHA20) {
            throw damaged();
        }
        byte [] hash = digest("SHA-512", key);
        return ForeignCrypto.chaCha20(Arrays.copyOf(hash, 32), Arrays.copyOfRange(hash, 32, 44));
    }

    private static void skip(DataInputStream input, int length) throws IOException {
        byte [] buffer = new byte[8192];
        for (int left = length; left > 0; left -= Math.min(left, buffer.length)) {
            input.readFully(buffer, 0, Math.min(left, buffer.length));
        }
    }

    private byte [] field(int id) throws FileImporterException {
        return present(fields.get(id));
    }

    private byte [] kdf(String name) throws FileImporterException {
        return present(kdf.get(name));
    }

    private static byte [] present(byte [] value) throws FileImporterException {
        if (value == null) {
            throw damaged();
        }
        return value;
    }

    /** Read a value with its length in front of it. */
    private static byte [] readValue(ByteBuffer input) throws FileImporterException {
        return read(input, littleEndian(read(input, 4)).getInt());
    }

    private static byte [] read(ByteBuffer input, int length) throws FileImporterException {
        if (length < 0 || length > input.remaining()) {
            throw damaged();
        }
        byte [] result = new byte[length];
        input.get(result);
        return result;
    }

    /** @return an unsigned number of up to 8 bytes, negative if it is larger. */
    private static long number(byte [] value) throws FileImporterException {
        if (value.length > 8) {
            throw damaged();
        }
        return littleEndian(Arrays.copyOf(value, 8)).getLong();
    }

    private static byte [] longBytes(long value) {
        return littleEndian(new byte[8]).putLong(value).array();
    }

    private static ByteBuffer littleEndian(byte [] data) {
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** @param data the parts of the data, one after the other. */
    private static byte [] digest(String algorithm, byte [] ... data) {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            for (byte [] part : data) {
                digest.update(part);
            }
            return digest.digest();
        } catch (GeneralSecurityException ex) {
            throw new RuntimeException(ex);  // SHA-2 is always supported
        }
    }
}
