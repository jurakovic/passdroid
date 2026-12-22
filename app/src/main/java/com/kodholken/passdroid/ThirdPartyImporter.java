package com.kodholken.passdroid;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.json.JSONObject;

/**
 * Reads the unencrypted exports of other password managers, whose format it
 * tells by their content.
 *
 * The files hold passwords in the clear, and the screens show and log the
 * errors. So an error never holds text of the file, nor a cause that may.
 */
final class ThirdPartyImporter {
    /** What a file holds. */
    static final class Items {
        /** The name of the format, to show to the user */
        final String format;
        final List<ThirdPartyEntry> entries = new ArrayList<ThirdPartyEntry>();
        /** The number of items of a type that can't be imported, e.g. cards */
        int skipped = 0;

        Items(String format) {
            this.format = format;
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

    private ThirdPartyImporter() {
    }

    /**
     * @param data the contents of the file.
     * @throws FileImporterException if the format isn't known, the file is
     *         encrypted or damaged, or it has nothing to import.
     */
    static Items parse(byte [] data) throws FileImporterException {
        String text = decode(data);
        if (text.trim().startsWith("-----BEGIN PGP")) {
            throw new FileImporterException("The file is encrypted, export it " +
                                            "without encryption");
        }

        Items items = CsvImporter.parse(text);
        if (items.entries.isEmpty()) {
            throw new FileImporterException("The file has no logins or notes to import");
        }
        return items;
    }

    static FileImporterException unknownFormat() {
        return new FileImporterException("Unknown format. Passdroid++ imports its " +
                "own exports and those of Bitwarden, 1Password, Proton Pass, " +
                "LastPass, KeePassXC, KeePass, Firefox, Apple Passwords and Chrome");
    }

    /**
     * @return the text of a file in UTF-8, without a byte order mark. Another
     *         encoding, and a file that isn't text, is refused: read as
     *         UTF-8 anyway, it would import damaged passwords.
     */
    private static String decode(byte [] data) throws FileImporterException {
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
}
