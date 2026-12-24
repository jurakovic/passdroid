package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporter.number;
import static com.kodholken.passdroid.ThirdPartyImporter.object;
import static com.kodholken.passdroid.ThirdPartyImporter.objects;
import static com.kodholken.passdroid.ThirdPartyImporter.string;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.bouncycastle.util.Arrays;
import org.bouncycastle.util.encoders.Base64;
import org.bouncycastle.util.encoders.Hex;
import org.json.JSONObject;

/**
 * The encrypted export of Aegis, see
 * https://github.com/beemdevelopment/Aegis/blob/master/docs/vault.md. Its
 * encrypted content is that of the export in the clear, see AegisImporter.
 *
 * A random master key encrypts the content. The file holds it several times,
 * each in a slot, encrypted with another key: one derived from a password, or
 * one of a phone's fingerprint sensor, which can't be used here.
 */
final class AegisEncryptedExport extends EncryptedExport {
    private static final int PASSWORD_SLOT = 1;
    // Aegis has one, or two with a separate password for its backups. More
    // would each take the time of a key derivation.
    static final int MAX_SLOTS = 16;

    private static final int NONCE_LENGTH = 12;
    private static final int TAG_LENGTH = 16;

    private final List<JSONObject> slots = new ArrayList<JSONObject>();
    // Of the encryption of the content
    private final JSONObject params;
    private final String content;

    AegisEncryptedExport(JSONObject root) throws FileImporterException {
        super("Aegis");

        JSONObject header = object(root, "header");
        for (JSONObject slot : objects(header, "slots")) {
            if (number(slot, "type") == PASSWORD_SLOT) {
                ForeignCrypto.checkScrypt(number(slot, "n"), number(slot, "r"),
                                          number(slot, "p"));
                slots.add(slot);
            }
        }
        if (slots.isEmpty() || slots.size() > MAX_SLOTS) {
            throw ForeignCrypto.unsupportedSettings();
        }
        params = object(header, "params");
        content = string(root, "db");
    }

    @Override
    ThirdPartyImporter.Items open(String password) throws Exception {
        byte [] masterKey = null;
        for (int i = 0; masterKey == null && i < slots.size(); i++) {
            JSONObject slot = slots.get(i);
            byte [] key = ForeignCrypto.scrypt(password.getBytes(StandardCharsets.UTF_8),
                    Hex.decode(string(slot, "salt")), number(slot, "n"), number(slot, "r"),
                    number(slot, "p"));
            masterKey = decrypt(key, Hex.decode(string(slot, "key")),
                                object(slot, "key_params"));
        }
        if (masterKey == null) {
            throw wrongPassword();
        }

        // The password is right, so the errors from here on are errors of the
        // file
        byte [] decrypted = decrypt(masterKey, Base64.decode(content), params);
        if (decrypted == null) {
            throw damaged();
        }
        return ThirdPartyImporter.checkNotEmpty(AegisImporter.parse(
                ThirdPartyImporter.parseObject(ThirdPartyImporter.decode(decrypted))));
    }

    /**
     * Decrypt AES-256 in GCM mode.
     *
     * @param params the nonce and the tag, in hex.
     * @return null if the key is wrong or the data was changed.
     */
    private static byte [] decrypt(byte [] key, byte [] encrypted, JSONObject params)
            throws FileImporterException {
        byte [] nonce = Hex.decode(string(params, "nonce"));
        byte [] tag = Hex.decode(string(params, "tag"));
        if (nonce.length != NONCE_LENGTH || tag.length != TAG_LENGTH) {
            throw damaged();
        }
        return Crypto.decryptAesGcm(key, nonce, Arrays.concatenate(encrypted, tag),
                                    new byte[0]);
    }
}
