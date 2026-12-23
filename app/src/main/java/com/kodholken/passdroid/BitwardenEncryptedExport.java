package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporter.number;
import static com.kodholken.passdroid.ThirdPartyImporter.string;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;

import org.bouncycastle.crypto.params.Argon2Parameters;
import org.bouncycastle.util.encoders.Base64;
import org.json.JSONObject;

/**
 * Bitwarden's JSON export, "Password protected". Its encrypted content is the
 * JSON export in the clear, see BitwardenJsonImporter.
 */
final class BitwardenEncryptedExport extends EncryptedExport {
    private static final int PBKDF2 = 0;
    private static final int ARGON2ID = 1;

    private final int kdf;
    private final int iterations;
    // For Argon2id, in KiB
    private final int memory;
    private final int lanes;
    private final byte [] salt;
    // A random text, encrypted only to check the password with
    private final String validation;
    private final String content;

    BitwardenEncryptedExport(JSONObject root) throws FileImporterException {
        super("Bitwarden JSON");

        long kdf = number(root, "kdfType");
        long iterations = number(root, "kdfIterations");
        long memory = 0;
        long lanes = 0;
        if (kdf == PBKDF2) {
            ForeignCrypto.checkPbkdf2(iterations);
        } else if (kdf == ARGON2ID) {
            memory = 1024L * number(root, "kdfMemory");
            lanes = number(root, "kdfParallelism");
            ForeignCrypto.checkArgon2(iterations, memory, lanes);
        } else {
            throw ForeignCrypto.unsupportedSettings();
        }

        this.kdf = (int) kdf;
        this.iterations = (int) iterations;
        this.memory = (int) memory;
        this.lanes = (int) lanes;
        // The text itself, though it is base64
        salt = bytes(string(root, "salt"));
        validation = string(root, "encKeyValidation_DO_NOT_EDIT");
        content = string(root, "data");
    }

    @Override
    ThirdPartyImporter.Items open(String password) throws Exception {
        byte [] key = deriveKey(password);
        byte [] encryptionKey = ForeignCrypto.hkdfExpand(key, bytes("enc"));
        byte [] macKey = ForeignCrypto.hkdfExpand(key, bytes("mac"));

        if (decrypt(validation, encryptionKey, macKey) == null) {
            throw wrongPassword();
        }
        // The password is right, so the errors from here on are errors of the
        // file
        byte [] decrypted = decrypt(content, encryptionKey, macKey);
        if (decrypted == null) {
            throw damaged();
        }
        return ThirdPartyImporter.parse(decrypted);
    }

    private static byte [] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private byte [] deriveKey(String password) throws GeneralSecurityException {
        if (kdf == PBKDF2) {
            return MasterKey.deriveKey(password, salt, iterations);
        }
        return ForeignCrypto.argon2(Argon2Parameters.ARGON2_id,
                Argon2Parameters.ARGON2_VERSION_13, bytes(password),
                MessageDigest.getInstance("SHA-256").digest(salt), iterations, memory, lanes);
    }

    /**
     * @param text a text as Bitwarden encrypts it: the type, of which only 2
     *             is used here, AES-256-CBC with an HMAC-SHA256, then the IV,
     *             the encrypted text and the MAC of both, in base64:
     *             "2.IV|text|MAC".
     * @return null if the MAC doesn't match.
     */
    private static byte [] decrypt(String text, byte [] encryptionKey, byte [] macKey)
            throws GeneralSecurityException, FileImporterException {
        String [] parts = text.split("\\|");
        if (!text.startsWith("2.") || parts.length != 3) {
            throw damaged();
        }

        byte [] iv = Base64.decode(parts[0].substring(2));
        byte [] encrypted = Base64.decode(parts[1]);
        byte [] mac = Base64.decode(parts[2]);
        if (!MessageDigest.isEqual(mac, ForeignCrypto.hmacSha256(macKey, iv, encrypted))) {
            return null;
        }
        return ForeignCrypto.decryptAesCbc(encryptionKey, iv, encrypted);
    }
}
