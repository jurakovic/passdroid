package com.kodholken.passdroid;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Reads the exports of other password managers and of authenticator apps,
 * whose format it tells by their content: parse() those in the clear, and
 * findEncrypted() finds those encrypted with a password, whose content comes
 * back to parse() once it is decrypted, see EncryptedExport.
 *
 * The files hold passwords or 2FA secrets in the clear, and the screens show
 * and log the errors. So an error never holds text of the file, nor a cause
 * that may.
 */
final class ThirdPartyImporter {
    /** What a file holds. */
    static final class Items {
        /** The name of the format, to show to the user */
        final String format;
        /**
         * Whether the file is from an authenticator app: each entry is a 2FA
         * secret with its account, see ThirdPartyEntry.forTotp()
         */
        final boolean authenticator;
        final List<ThirdPartyEntry> entries = new ArrayList<ThirdPartyEntry>();
        /**
         * The number of items of a type that can't be imported, e.g. cards,
         * or counter-based codes
         */
        int skipped = 0;

        Items(String format) {
            this(format, false);
        }

        Items(String format, boolean authenticator) {
            this.format = format;
            this.authenticator = authenticator;
        }

        /**
         * @return the decrypted entries. They are tagged with the name of
         *         their vault if they come from more than one.
         */
        PasswordEntry [] toPasswordEntries() {
            Set<String> vaults = new HashSet<String>();
            for (ThirdPartyEntry entry : entries) {
                if (entry.getVault() != null) {
                    vaults.add(entry.getVault());
                }
            }

            PasswordEntry [] result = new PasswordEntry[entries.size()];
            for (int i = 0; i < result.length; i++) {
                result[i] = entries.get(i).toPasswordEntry(vaults.size() > 1);
            }
            return result;
        }
    }

    // The files with the entries in exports that are ZIP files, which may
    // have attachments too. parse() reads them.
    private static final String [] ZIP_ENTRIES = {
        "export.data",            // 1Password's 1PUX
        "Proton Pass/data.json",
        "Proton Pass/data.pgp",   // Encrypted
        "data.json"               // Bitwarden
    };

    private ThirdPartyImporter() {
    }

    /**
     * Read the file with the entries out of an export that is a ZIP file.
     *
     * @param maxSize the largest size of the unpacked file in bytes.
     * @throws FileImporterException if there is no such file.
     */
    static byte [] readZip(SeekableByteChannel file, int maxSize)
            throws IOException, FileImporterException {
        ZipEntryReader zip = new ZipEntryReader(file);
        for (String name : ZIP_ENTRIES) {
            byte [] data = zip.read(name, maxSize);
            if (data != null) {
                return data;
            }
        }
        throw unknownFormat();
    }

    /**
     * Look whether a file is encrypted with a password of its own.
     *
     * @param data the contents of the file.
     * @return null for any other file, which parse() reads or refuses.
     * @throws FileImporterException if the file is encrypted in a way no
     *         password opens it here.
     */
    static EncryptedExport findEncrypted(byte [] data) throws FileImporterException {
        if (KdbxDatabase.isKeePass(data)) {
            return new KdbxDatabase(data);
        }

        String text;
        JSONObject root = null;
        try {
            text = decode(data).trim();
            if (text.startsWith("{")) {
                root = parseObject(text);
            }
        } catch (FileImporterException ex) {
            // No text or damaged JSON, which parse() refuses
            return null;
        }

        if (text.startsWith(ProtonEncryptedExport.START)) {
            return new ProtonEncryptedExport(data);
        }
        if (root == null) {
            return null;
        }

        if (isAegis(root) && root.opt("db") instanceof String) {
            return new AegisEncryptedExport(root);
        }
        if (isBitwardenEncrypted(root)) {
            if (!root.optBoolean("passwordProtected")) {
                throw new FileImporterException("The file is encrypted for one Bitwarden " +
                        "account. Export it as \"Password protected\" instead");
            }
            return new BitwardenEncryptedExport(root);
        }
        return null;
    }

    /**
     * @param data the contents of the file, or those decrypted.
     * @throws FileImporterException if the format isn't known, the file is
     *         encrypted or damaged, or it has nothing to import.
     */
    static Items parse(byte [] data) throws FileImporterException {
        String text = decode(data);
        if (text.trim().startsWith("-----BEGIN PGP")) {
            throw encrypted();
        }

        return checkNotEmpty(text.trim().startsWith("{") ? parseJson(text) :
                                                           CsvImporter.parse(text));
    }

    /** @throws FileImporterException if a file has nothing to import. */
    static Items checkNotEmpty(Items items) throws FileImporterException {
        if (items.entries.isEmpty()) {
            throw new FileImporterException(items.authenticator ?
                    "The file has no 2FA secrets to import" :
                    "The file has no logins or notes to import");
        }
        return items;
    }

    /** Parse a JSON file, whose format shows in the keys of its object. */
    private static Items parseJson(String text) throws FileImporterException {
        JSONObject root = parseObject(text);
        if (isBitwardenEncrypted(root)) {
            throw encrypted();
        }
        if (root.has("items")) {
            return BitwardenJsonImporter.parse(root);
        }
        if (root.has("accounts")) {
            return OnePasswordImporter.parse(root);
        }
        if (root.has("vaults")) {
            return ProtonPassImporter.parse(root);
        }
        if (isAegis(root)) {
            // Encrypted, the content is a text
            if (root.opt("db") instanceof String) {
                throw encrypted();
            }
            return AegisImporter.parse(object(root, "db"));
        }
        if (root.has("services") && root.has("schemaVersion")) {
            // Encrypted, the services are here, and the list is empty
            if (!string(root, "servicesEncrypted").isEmpty()) {
                throw encrypted();
            }
            return TwoFasImporter.parse(root);
        }
        throw unknownFormat();
    }

    private static boolean isBitwardenEncrypted(JSONObject root) {
        // The content of Proton Pass's encrypted export may say so too, but
        // has its vaults in the clear
        return root.optBoolean("encrypted") && !root.has("vaults");
    }

    private static boolean isAegis(JSONObject root) {
        return root.has("header") && root.has("db");
    }

    /** @return the object a JSON file consists of. */
    static JSONObject parseObject(String text) throws FileImporterException {
        try {
            return new JSONObject(text);
        } catch (JSONException ex) {
            // Without the exception, whose message holds the whole text on
            // Android
            throw new FileImporterException("The file is damaged, it is not valid JSON");
        }
    }

    /**
     * For a file that findEncrypted() doesn't know, such as the one of 2FAS,
     * and one that is encrypted inside another.
     */
    private static FileImporterException encrypted() {
        return new FileImporterException("The file is encrypted, export it " +
                                         "without encryption");
    }

    static FileImporterException unknownFormat() {
        return new FileImporterException("Unknown format. Passdroid++ imports its " +
                "own exports and those of Bitwarden, 1Password, Proton Pass, " +
                "LastPass, KeePassXC, KeePass, Firefox, Apple Passwords, Chrome, " +
                "Aegis and 2FAS, and KeePass databases (KDBX 4)");
    }

    /**
     * @return the text of a file in UTF-8, without a byte order mark. Another
     *         encoding, and a file that isn't text, is refused: read as
     *         UTF-8 anyway, it would import damaged passwords.
     */
    static String decode(byte [] data) throws FileImporterException {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException ex) {
            throw new FileImporterException("Unknown format, not a text file in UTF-8");
        }
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /**
     * Read a value of a JSON object. Not with optString(), which returns the
     * text "null" for a null on Android, but not in the unit tests, whose
     * JSON library is another one.
     *
     * @return the value as text, empty if there is none, it is null, or it is
     *         an object or a list.
     */
    static String string(JSONObject object, String key) {
        Object value = object.opt(key);
        return value instanceof String || value instanceof Number ||
               value instanceof Boolean ? value.toString() : "";
    }

    /** @return a whole number of a JSON object, -1 if there is none. */
    static int number(JSONObject object, String key) {
        try {
            return Integer.parseInt(string(object, key));
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    /**
     * @return an object in a JSON object, an empty one if there is none.
     */
    static JSONObject object(JSONObject object, String key) {
        JSONObject value = object.optJSONObject(key);
        return value != null ? value : new JSONObject();
    }

    /**
     * @return the objects in a list of a JSON object, none if there is no
     *         such list. Anything else in it is left out.
     */
    static List<JSONObject> objects(JSONObject object, String key) {
        List<JSONObject> result = new ArrayList<JSONObject>();
        JSONArray list = object.optJSONArray(key);
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject element = list.optJSONObject(i);
            if (element != null) {
                result.add(element);
            }
        }
        return result;
    }

    /**
     * @return the texts in a list of a JSON object, none if there is no such
     *         list. Anything else in it is left out.
     */
    static List<String> strings(JSONObject object, String key) {
        List<String> result = new ArrayList<String>();
        JSONArray list = object.optJSONArray(key);
        for (int i = 0; list != null && i < list.length(); i++) {
            if (list.opt(i) instanceof String) {
                result.add((String) list.opt(i));
            }
        }
        return result;
    }
}
