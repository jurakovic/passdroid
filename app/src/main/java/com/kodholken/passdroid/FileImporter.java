/*    
    This file is part of the Passdroid password management software.
    
    Copyright (C) 2009-2012  Magnus Eriksson <eriksson.mag@gmail.com>

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/

package com.kodholken.passdroid;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Log;

/**
 * Reads a file to import: an export of Passdroid++ or the original Passdroid,
 * or one of another password manager or of an authenticator app, see
 * ThirdPartyImporter, each encrypted or in the clear.
 */
public class FileImporter {
    // Larger files are not read, e.g. a video picked by mistake would not
    // fit in memory. An export with thousands of entries is far smaller.
    static final int MAX_FILE_SIZE = 10 * 1024 * 1024;

    private byte [] data;
    // Another app's encrypted export, null if the file is none, or before
    // findEncryptedExport() has looked for it
    private EncryptedExport encryptedExport;
    private boolean encryptedExportSought;
    private PasswordEntry[] passwordEntries;
    private Map<String, String> settings;
    private Map<String, String> vaultSettings;
    private String format;
    private boolean authenticatorExport;
    private int skipped;

    /**
     * Importer constructor.
     *
     * @param data contents of the file to import.
     */
    public FileImporter(byte [] data) {
        this.data = data;
    }

    /**
     * Parse a file in the clear.
     *
     * @throws FileImporterException if the file is invalid or has an entry
     *         that is too large, see checkEntrySizes().
     */
    public void parse() throws FileImporterException {
        if (!isXml()) {
            setItems(ThirdPartyImporter.parse(data));
            return;
        }

        try {
            parse(createInputStream());
        } catch (IOException ex) {
            throw new FileImporterException(ex);
        }
        checkEntrySizes();
    }

    private void setItems(ThirdPartyImporter.Items items) throws FileImporterException {
        format = items.format;
        authenticatorExport = items.authenticator;
        skipped = items.skipped;
        passwordEntries = items.toPasswordEntries();
        checkEntrySizes();
    }

    /**
     * Refuse the file as a whole if one of its entries is too large to be
     * loaded once it is stored, see PasswordEntry.isTooLarge(). An import may
     * replace all entries of the vault, so leaving one out could lose it.
     */
    private void checkEntrySizes() throws FileImporterException {
        for (PasswordEntry entry : passwordEntries) {
            if (entry.isTooLarge()) {
                // The import screen offers a file that has entries, also
                // after a rotation
                passwordEntries = null;
                // Without the name of the entry: the error is logged, see
                // ThirdPartyImporter
                throw new FileImporterException("An entry has more than 1.5 MB of text, " +
                        "e.g. in its note, which is too much to store");
            }
        }
    }

    /**
     * @return whether the file starts with "<" after a byte order mark and
     *         whitespace, as the exports of Passdroid++ and Passdroid in the
     *         clear do, and no file ThirdPartyImporter reads.
     */
    private boolean isXml() {
        int i = 0;
        if (data.length >= 3 && data[0] == (byte) 0xEF &&
            data[1] == (byte) 0xBB && data[2] == (byte) 0xBF) {
            i = 3;
        }
        while (i < data.length && Character.isWhitespace(data[i])) {
            i++;
        }
        return i < data.length && data[i] == '<';
    }

    /**
     * Parse the XML of an export of Passdroid++ or Passdroid. The caller
     * checks the entries with checkEntrySizes().
     */
    public void parse(InputStream input) throws FileImporterException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        try {
            // Exports are always UTF-8. Decoding the file here, instead of
            // letting the parser pick the encoding, makes the check below see
            // the same characters as the parser.
            String xml = new String(readAll(input), StandardCharsets.UTF_8);
            if (xml.startsWith("\uFEFF")) {
                xml = xml.substring(1);
            }

            // Exports never have a document type declaration. It could declare
            // entities that expand to a lot of text when the file is read,
            // e.g. to use up the memory. Android's parser does not support
            // the feature that turns them off.
            if (hasDoctype(xml)) {
                throw new FileImporterException("Document type declarations are not supported");
            }

            DocumentBuilder builder = factory.newDocumentBuilder();
            Document doc = builder.parse(new InputSource(new StringReader(xml)));
            Element root = doc.getDocumentElement();
            if (root == null || !root.getTagName().equals("passdroid")) {
                throw new FileImporterException("Invalid file format: " + (root == null ? "<empty>" : root.getTagName()));
            }

            Node versionNode = root.getAttributes().getNamedItem("version");
            if (versionNode == null) {
                throw new FileImporterException("Missing version attribute on passdroid tag");
            }
            String version = versionNode.getNodeValue();
            Log.d(FileImporter.class.getName(), "Import file version: " + version);
            parseImportFile(version, root);
        } catch (ParserConfigurationException ex) {
            throw new FileImporterException(ex);
        } catch (IOException ex) {
            throw new FileImporterException(ex);
        } catch (SAXException ex) {
            throw new FileImporterException(ex);
        }
    }

    /**
     * @return true if the XML has a document type declaration. It can only
     *         come before the root element, where the rest is whitespace, the
     *         XML declaration, comments and processing instructions. Values
     *         in the elements can contain the same text.
     */
    static boolean hasDoctype(String xml) {
        int i = 0;
        while (true) {
            while (i < xml.length() && Character.isWhitespace(xml.charAt(i))) {
                i++;
            }

            String end;
            if (xml.startsWith("<?", i)) {
                i += 2;
                end = "?>";
            } else if (xml.startsWith("<!--", i)) {
                i += 4;
                end = "-->";
            } else {
                // Only a document type declaration starts with "<!" here
                return xml.startsWith("<!", i);
            }

            i = xml.indexOf(end, i);
            if (i == -1) {
                // The parser does not accept the file
                return false;
            }
            i += end.length();
        }
    }

    /**
     * Read the complete contents of a document to import, at most
     * MAX_FILE_SIZE bytes. Of a ZIP file, an export of another password
     * manager, only the file with the entries is read, so its attachments
     * don't count.
     *
     * @throws FileImporterException if the document is a ZIP file without
     *         such a file.
     */
    public static byte [] read(ContentResolver resolver, Uri uri)
            throws IOException, FileImporterException {
        InputStream stream = resolver.openInputStream(uri);
        if (stream == null) {
            throw new IOException("Unable to open file");
        }

        InputStream input = new BufferedInputStream(stream);
        try {
            if (startsLikeZip(input)) {
                return readZip(resolver, uri);
            }

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte [] buffer = new byte[4096];
            int nread;
            while ((nread = input.read(buffer)) != -1) {
                if (output.size() + nread > MAX_FILE_SIZE) {
                    throw new IOException("The file is too large");
                }
                output.write(buffer, 0, nread);
            }

            return output.toByteArray();
        } finally {
            input.close();
        }
    }

    /** Look at the first bytes, which are read again after it. */
    private static boolean startsLikeZip(InputStream input) throws IOException {
        byte [] start = new byte[4];
        int length = 0;
        int nread;
        input.mark(start.length);
        while (length < start.length &&
               (nread = input.read(start, length, start.length - length)) != -1) {
            length += nread;
        }
        input.reset();
        return ZipEntryReader.isZip(start);
    }

    private static byte [] readZip(ContentResolver resolver, Uri uri)
            throws IOException, FileImporterException {
        // Read at any position, unlike a stream
        ParcelFileDescriptor file = resolver.openFileDescriptor(uri, "r");
        if (file == null) {
            throw new IOException("Unable to open file");
        }

        FileInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(file);
        try {
            return ThirdPartyImporter.readZip(input.getChannel(), MAX_FILE_SIZE);
        } finally {
            input.close();
        }
    }

    private static byte [] readAll(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte [] buffer = new byte[4096];
        int nread;
        while ((nread = input.read(buffer)) != -1) {
            output.write(buffer, 0, nread);
        }
        return output.toByteArray();
    }

    /**
     * @return whether the file is encrypted: an export of Passdroid++ or
     *         Passdroid with a master password, or another app's with a
     *         password of its own, see getEncryptedFormat().
     * @throws FileImporterException if it is too short for any format, or
     *         another app's encrypted export that no password opens here.
     */
    public boolean isEncrypted() throws FileImporterException {
        if (data.length < 3) {
            throw new FileImporterException("Could not read signature");
        }

        return hasOwnSignature() || findEncryptedExport() != null;
    }

    /** @return whether the file is an encrypted export of Passdroid++ or Passdroid. */
    private boolean hasOwnSignature() {
        return hasSignature(FileExporter.ENCRYPTED_SIGNATURE) ||
               hasSignature(FileExporter.LEGACY_ENCRYPTED_SIGNATURE);
    }

    /**
     * Look for another app's encrypted export, only once, since that may read
     * the whole file.
     *
     * @return null if the file is none.
     */
    private EncryptedExport findEncryptedExport() throws FileImporterException {
        if (!encryptedExportSought && !hasOwnSignature() && !isXml()) {
            encryptedExport = ThirdPartyImporter.findEncrypted(data);
        }
        encryptedExportSought = true;
        return encryptedExport;
    }

    /**
     * @return the name of the format of another app's encrypted export, e.g.
     *         "Bitwarden JSON", once isEncrypted() has recognized it, or null
     *         for any other file. It has a password of its own, not a master
     *         password of Passdroid++, so parseEncryptedWithPassword() opens
     *         it, never parseEncrypted().
     */
    public String getEncryptedFormat() {
        return encryptedExport != null ? encryptedExport.format : null;
    }

    /**
     * @return whether another app's encrypted file may need more than a
     *         password, see EncryptedExport.mayNeedKeyFile().
     */
    public boolean mayNeedKeyFile() {
        return encryptedExport != null && encryptedExport.mayNeedKeyFile();
    }

    /**
     * Tries to extract the exported file version without any XML parsing. This
     * is needed since the (invalid) exported files are sometimes not accepted
     * by the SAX parser.
     * 
     * @return The extracted file version if it exists. Else null.
     * 
     * @throws IOException
     */
    private String getFileVersion() throws IOException {
        String version = null;
        BufferedReader br = new BufferedReader(
                new InputStreamReader(new ByteArrayInputStream(data)));

        String s;
        Pattern p = Pattern.compile(".*passdroid version=\"([0-9]+(\\.[0-9]+)?)\".*");
        while ((s = br.readLine()) != null) {
            Matcher m = p.matcher(s);
            if (m.matches()) {
                version = m.group(1);
                break;
            }
        }

        br.close();

        return version;
    }

    private InputStream createInputStream() throws IOException, FileImporterException {
        String version = getFileVersion();

        if (version == null) {
            throw new FileImporterException("Unable to get exported file version");
        }

        if (getFormatVersion(version) > 1) {
            // Version 1.7 or later is passed as is.
            return new ByteArrayInputStream(data);
        }

        /* 
         * If the version is 1.6 or earlier we need to pass the exported file
         * through a filter to escape some non-allowed characters so we
         * escape the non-allowed characters and create a new input stream
         * from the result.
         */

        BufferedReader br = new BufferedReader(
                new InputStreamReader(new ByteArrayInputStream(data)));

        String s;
        StringBuilder sb = new StringBuilder();
        Pattern p = Pattern.compile("(.*)<system name=\\\"([^\"]+)\\\">.*");
        while ((s = br.readLine()) != null) {
            Matcher m = p.matcher(s);
            if (m.matches()) {
                sb.append(m.group(1) + "<system name=\"" + 
                        Utils.escapeXMLChars(m.group(2)) + "\">\n");
            } else {
                sb.append(s + "\n");
            }
        }

        br.close();

        return new ByteArrayInputStream(sb.toString().getBytes("UTF-8"));
    }

    private void parseImportFile(String version, Node root) throws FileImporterException {
        int formatVersion = getFormatVersion(version);
        if (formatVersion > FileExporter.FORMAT_VERSION) {
            throw new FileImporterException("Import file format (" +
                    formatVersion + ") is newer than this app supports (" +
                    FileExporter.FORMAT_VERSION + "). Update the app to import it.");
        }

        new ImportFileParser_v_1_0().parse(root);
    }

    /**
     * Get the version of the file format from the version attribute of the
     * passdroid element. Since Passdroid++ 3.0 it is the format version, a
     * whole number, see FileExporter.FORMAT_VERSION. Earlier files have the
     * version of the app that exported them, <major>.<minor>:
     *
     *   1  Passdroid 1.6 and earlier, see createInputStream()
     *   2  Passdroid 1.7 to 2.3
     *   3  Passdroid++: CDATA values, the email, 2FA secret and date fields
     *      and the settings. Its first builds were numbered 2.4.
     *   4  Passdroid++: the pinned field
     *   5  Passdroid++: the tags field
     *
     * @throws FileImporterException if the version is invalid.
     */
    static int getFormatVersion(String version) throws FileImporterException {
        if (version.matches("[1-9][0-9]{0,8}")) {
            return Integer.parseInt(version);
        }

        Version appVersion;
        try {
            appVersion = Version.parse(version);
        } catch (NumberFormatException ex) {
            throw new FileImporterException("Invalid import file version: " + version);
        }

        if (appVersion.compareTo(new Version(1, 6)) <= 0) {
            return 1;
        }
        if (appVersion.compareTo(new Version(2, 3)) <= 0) {
            return 2;
        }
        if (appVersion.compareTo(new Version(2, 4)) <= 0) {
            return 3;
        }
        // No app version after 2.4 was written to the file
        throw new FileImporterException("Unknown import file version: " + version);
    }

    public PasswordEntry [] getPasswordEntries() {
        return passwordEntries;
    }

    /**
     * @return the name of the format of another app's export, e.g.
     *         "Bitwarden CSV", once it is parsed or decrypted, or null for an
     *         export of Passdroid++ or Passdroid. The entries of the former
     *         are no backup of the vault, so they are added to it instead of
     *         replacing its entries.
     */
    public String getFormat() {
        return format;
    }

    /**
     * @return whether the file is the export of an authenticator app, whose
     *         entries are 2FA secrets with their accounts. They may belong to
     *         entries the vault has already, see PasswordModel.mergeTotp().
     */
    public boolean isAuthenticatorExport() {
        return authenticatorExport;
    }

    /**
     * @return the number of items in another app's export that can't be
     *         imported, e.g. cards, or counter-based codes.
     */
    public int getSkipped() {
        return skipped;
    }

    /**
     * @return the app's settings in the file by name, or null if the file
     *         has no settings, like the exports of Passdroid 2.3 and earlier
     *         and those of other apps.
     */
    public Map<String, String> getSettings() {
        return settings;
    }

    /**
     * @return the settings of the vault the file was exported from, by
     *         name, see Vaults.getSettings(), or null if the file has none,
     *         like the files made before they existed and the exports of the
     *         original Passdroid and of other apps.
     */
    public Map<String, String> getVaultSettings() {
        return vaultSettings;
    }

    private class ImportFileParser_v_1_0 {
        public void parse(Node root) {
            ArrayList<PasswordEntry> entries = new ArrayList<PasswordEntry>();

            NodeList nodes = root.getChildNodes();
            for (int i = 0; i < nodes.getLength(); i++) {
                if (nodes.item(i).getNodeName().equals("system")) {
                    PasswordEntry entry = parseSystemNode(nodes.item(i));
                    entries.add(entry);
                } else if (nodes.item(i).getNodeName().equals("settings")) {
                    settings = parseSettingsNode(nodes.item(i));
                } else if (nodes.item(i).getNodeName().equals("vault-settings")) {
                    vaultSettings = parseSettingsNode(nodes.item(i));
                }
                // Other elements are skipped, as versions that don't know
                // <vault-settings> skip it
            }

            passwordEntries = entries.toArray(new PasswordEntry [entries.size()]);
        }

        private Map<String, String> parseSettingsNode(Node settingsNode) {
            Map<String, String> result = new LinkedHashMap<String, String>();

            NodeList nodes = settingsNode.getChildNodes();
            for (int i = 0; i < nodes.getLength(); i++) {
                Node node = nodes.item(i);
                if (!node.getNodeName().equals("setting")) {
                    continue;
                }

                Node name = node.getAttributes().getNamedItem("name");
                if (name != null) {
                    result.put(name.getNodeValue(), node.getTextContent());
                }
            }

            return result;
        }

        private PasswordEntry parseSystemNode(Node system) {
            String name  = system.getAttributes().getNamedItem("name").getNodeValue();
            String username = "";
            String password = "";
            String note = "";
            String url = "";
            // Files exported before these fields existed do not have them
            String email = "";
            String totp = "";
            String date = "";
            String tags = "";
            boolean pinned = false;

            NodeList nodes = system.getChildNodes();

            // The values are read with getTextContent() since a value
            // containing "]]>" is exported as several CDATA sections.
            for (int i = 0; i < nodes.getLength(); i++) {
                Node node = nodes.item(i);
                if (node.getNodeName().equals("username")) {
                    username = node.getTextContent();
                } else if (node.getNodeName().equals("password")) {
                    password = node.getTextContent();
                } else if (node.getNodeName().equals("note")) {
                    note = node.getTextContent();
                } else if (node.getNodeName().equals("url")) {
                    url = node.getTextContent();
                } else if (node.getNodeName().equals("email")) {
                    email = node.getTextContent();
                } else if (node.getNodeName().equals("totp")) {
                    totp = node.getTextContent();
                } else if (node.getNodeName().equals("date")) {
                    date = node.getTextContent();
                } else if (node.getNodeName().equals("tags")) {
                    tags = node.getTextContent();
                } else if (node.getNodeName().equals("pinned")) {
                    pinned = node.getTextContent().equals("true");
                }
            }

            PasswordEntry entry = new PasswordEntry();
            entry.setDecSystem(name);
            entry.setDecUsername(username);
            entry.setDecPassword(password);
            entry.setDecNote(note);
            entry.setDecUrl(url);
            entry.setDecEmail(email);
            entry.setDecTotp(totp);
            entry.setDecDate(date);
            // As the editors store them, e.g. for a file changed by hand
            entry.setDecTags(Tags.normalize(tags));
            entry.setPinned(pinned);

            return entry;
        }
    }

    /**
     * Decrypt and parse an encrypted export of Passdroid++ or Passdroid.
     *
     * @param key key derived from the master password that was used when the
     *            file was exported.
     * @throws FileImporterException if the key is wrong, or the file is
     *         invalid or has an entry that is too large, see checkEntrySizes().
     */
    public void parseEncrypted(byte[] key) throws FileImporterException {
        if (hasSignature(FileExporter.ENCRYPTED_SIGNATURE)) {
            EncryptedHeader header = new EncryptedHeader();

            byte [] aad = Arrays.copyOfRange(data, 0, header.length);
            byte [] nonce = Arrays.copyOfRange(data, header.length,
                    header.length + Crypto.GCM_NONCE_LENGTH);
            byte [] encrypted = Arrays.copyOfRange(data,
                    header.length + Crypto.GCM_NONCE_LENGTH, data.length);

            byte [] decrypted = Crypto.decryptAesGcm(key, nonce, encrypted, aad);
            if (decrypted == null) {
                throw FileImporterException.wrongKey("Decryption failed");
            }

            // The file is authenticated, so the key was right and the errors
            // from here on are errors of the file
            parse(new ByteArrayInputStream(decrypted));
            checkEntrySizes();
            return;
        }

        // File needs to be atleast 3 bytes to have room for encryption signature
        if (data.length < 3) {
            throw new FileImporterException("File too small: " + data.length);
        }

        // Skip the signature
        byte[] buffer = Arrays.copyOfRange(data, 3, data.length);

        byte[] decrypted = Crypto.decryptAesCbc(key, buffer);
        if (decrypted == null) {
            throw FileImporterException.wrongKey("Decryption failed");
        }

        // This format is not authenticated: a wrong key can also give data
        // that can not be parsed
        InputStream is = new ByteArrayInputStream(decrypted, 2 /* Skip salt */, decrypted.length - 2);
        try {
            parse(is);
        } catch (FileImporterException ex) {
            throw FileImporterException.wrongKey(ex.getMessage());
        }
        // The file was parsed, so the key was right
        checkEntrySizes();
    }

    /**
     * Decrypt and parse an encrypted file using the master password that was
     * used when the file was exported, or the password of another app's
     * export. This is slow and should not be called on the UI thread.
     *
     * @throws FileImporterException if the password is wrong, or the file is
     *         invalid or has an entry that is too large, see checkEntrySizes().
     */
    public void parseEncryptedWithPassword(String password) throws FileImporterException {
        if (findEncryptedExport() != null) {
            setItems(encryptedExport.decrypt(password));
        } else if (hasSignature(FileExporter.ENCRYPTED_SIGNATURE)) {
            EncryptedHeader header = new EncryptedHeader();
            parseEncrypted(MasterKey.deriveKey(password, header.salt,
                                               header.iterations));
        } else {
            parseEncrypted(Crypto.hmacFromPassword(password));
        }
    }

    private boolean hasSignature(byte [] signature) {
        if (data.length < signature.length) {
            return false;
        }

        for (int i = 0; i < signature.length; i++) {
            if (data[i] != signature[i]) {
                return false;
            }
        }

        return true;
    }

    /**
     * The unencrypted header of an encrypted file, @see
     * FileExporter#exportEncrypted(byte[], byte[], int, PasswordEntry[]).
     */
    private class EncryptedHeader {
        final int iterations;
        final byte [] salt;
        final int length;  // Length of the header in bytes

        EncryptedHeader() throws FileImporterException {
            int offset = FileExporter.ENCRYPTED_SIGNATURE.length;
            if (data.length < offset + 5) {
                throw new FileImporterException("File too small: " + data.length);
            }

            iterations = ByteBuffer.wrap(data, offset, 4).getInt();
            int saltLength = data[offset + 4] & 0xff;
            length = offset + 5 + saltLength;

            if (iterations < 1 || iterations > MasterKey.MAX_ITERATIONS) {
                throw new FileImporterException("Invalid iteration count: " + iterations);
            }

            if (data.length < length + Crypto.GCM_NONCE_LENGTH) {
                throw new FileImporterException("File too small: " + data.length);
            }

            salt = Arrays.copyOfRange(data, offset + 5, length);
        }
    }
}
