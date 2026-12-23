package com.kodholken.passdroid;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.bouncycastle.crypto.StreamCipher;
import org.bouncycastle.util.encoders.Base64;
import org.bouncycastle.util.encoders.DecoderException;
import org.bouncycastle.util.encoders.Hex;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/**
 * Reads the XML inside a KeePass database, see KdbxDatabase: groups with
 * entries, each a list of named texts. The apps keep more than the usual
 * fields in texts with names of their own, such as the 2FA secret.
 */
final class KdbxXmlImporter {
    // From 0001-01-01, which the times count from, to 1970-01-01
    private static final long EPOCH_SECONDS = 62135596800L;
    // Of the year 9999, the last one KeePass knows
    private static final long MAX_SECONDS = 253402300799L;

    // The secret of a 2FA code in KeePassXC and others, see takeOtp()
    private static final String OTP = "otp";
    // The one in KeePass, by how it is written, and its
    // settings
    private static final String SECRET_TEXT = "TimeOtp-Secret";
    private static final String SECRET_HEX = "TimeOtp-Secret-Hex";
    private static final String SECRET_BASE32 = "TimeOtp-Secret-Base32";
    private static final String SECRET_BASE64 = "TimeOtp-Secret-Base64";
    private static final String DIGITS = "TimeOtp-Length";
    private static final String PERIOD = "TimeOtp-Period";
    private static final String ALGORITHM = "TimeOtp-Algorithm";
    // The same in earlier versions of KeePassXC, with "<period>;<digits>" as
    // the settings
    private static final String OLD_SECRET = "TOTP Seed";
    private static final String OLD_SETTINGS = "TOTP Settings";

    private final ThirdPartyImporter.Items items =
            new ThirdPartyImporter.Items("KeePass KDBX");
    // The UUID of the group with the deleted entries, null if there is none
    private String recycleBin;

    private KdbxXmlImporter() {
    }

    /**
     * @param xml    the XML in UTF-8.
     * @param stream the cipher of the protected values.
     */
    static ThirdPartyImporter.Items parse(byte [] xml, StreamCipher stream)
            throws IOException, SAXException, ParserConfigurationException,
                   FileImporterException {
        String text = ThirdPartyImporter.decode(xml);
        // For the reasons in FileImporter.parse()
        if (FileImporter.hasDoctype(text)) {
            throw new FileImporterException("Document type declarations are not supported");
        }
        Element root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(text))).getDocumentElement();
        decryptValues(root, stream);

        KdbxXmlImporter importer = new KdbxXmlImporter();
        importer.recycleBin = childText(child(root, "Meta"), "RecycleBinUUID").trim();
        Element group = child(child(root, "Root"), "Group");
        if (group != null) {
            // The name of the outermost group is the database's
            importer.readGroup(group, "");
        }
        return ThirdPartyImporter.checkNotEmpty(importer.items);
    }

    /**
     * Decrypt the protected values. One key stream runs through all of them in
     * the order of the document, also through those that aren't imported, such
     * as the history of an entry.
     */
    private static void decryptValues(Element element, StreamCipher stream) {
        if (element.getAttribute("Protected").equalsIgnoreCase("True")) {
            byte [] value = ForeignCrypto.process(stream, Base64.decode(element.getTextContent()));
            element.setTextContent(new String(value, StandardCharsets.UTF_8));
            return;
        }
        for (Element child = next(element.getFirstChild()); child != null;
             child = next(child.getNextSibling())) {
            decryptValues(child, stream);
        }
    }

    /** @param path the names of the group and of those it is in, as addFolder() has them. */
    private void readGroup(Element group, String path) {
        String uuid = childText(group, "UUID").trim();
        if (!uuid.isEmpty() && uuid.equals(recycleBin)) {
            return;
        }

        for (Element child = next(group.getFirstChild()); child != null;
             child = next(child.getNextSibling())) {
            if (child.getTagName().equals("Entry")) {
                items.entries.add(readEntry(child, path));
            } else if (child.getTagName().equals("Group")) {
                readGroup(child, path + "/" + childText(child, "Name"));
            }
        }
    }

    private static ThirdPartyEntry readEntry(Element element, String path) {
        Map<String, String> texts = new LinkedHashMap<String, String>();
        for (Element child = next(element.getFirstChild()); child != null;
             child = next(child.getNextSibling())) {
            if (child.getTagName().equals("String")) {
                texts.put(childText(child, "Key"), childText(child, "Value"));
            }
        }

        ThirdPartyEntry entry = new ThirdPartyEntry();
        String title = take(texts, "Title");
        String username = take(texts, "UserName");
        entry.setName(title);
        entry.setUsername(username);
        entry.setPassword(take(texts, "Password"));
        entry.addUrl(take(texts, "URL"));
        entry.setNote(take(texts, "Notes"));
        entry.setCreated(parseTime(childText(child(element, "Times"), "CreationTime")));
        entry.addFolder(path);
        for (String tag : childText(element, "Tags").split("[,;]")) {
            entry.addTag(tag);
        }

        takeOtp(entry, texts, title, username);
        takeSecret(entry, texts, title, username);
        for (Map.Entry<String, String> text : texts.entrySet()) {
            String name = text.getKey();
            if (name.startsWith("KP2A_URL")) {
                entry.addUrl(text.getValue());
            } else if (name.startsWith("KPEX_PASSKEY") || name.startsWith("KPXC_PASSKEY")) {
                // One of them is its private key, which stays out of the note
                entry.setPasskey(true);
            } else {
                entry.addLine(name, text.getValue());
            }
        }
        return entry;
    }

    /**
     * Take the 2FA secret of KeePassXC, a URI, or of a plugin for KeePass,
     * KeeOtp: "key=<base32>&step=30&size=6", with the settings only if they
     * aren't the usual ones. As it is, that would pass for a base32 key, which
     * would give wrong codes. If it can't be used, it ends in the note.
     */
    private static void takeOtp(ThirdPartyEntry entry, Map<String, String> texts,
                                String title, String username) {
        String otp = get(texts, OTP).trim();
        if (!otp.regionMatches(true, 0, "key=", 0, 4)) {
            entry.addSecret(take(texts, OTP));
            return;
        }

        Map<String, String> settings = new LinkedHashMap<String, String>();
        for (String setting : otp.split("&")) {
            String [] parts = setting.split("=", 2);
            settings.put(parts[0].toLowerCase(Locale.ROOT), parts[parts.length - 1]);
        }
        String type = get(settings, "type");
        String uri = !type.isEmpty() && !type.equalsIgnoreCase("totp") ? null :
                Totp.toUri(get(settings, "key").replaceAll("(?i)%3d", ""), title, username,
                           get(settings, "otphashmode"), get(settings, "size"),
                           get(settings, "step"));
        if (uri != null) {
            entry.addSecret(uri);
            texts.remove(OTP);
        }
    }

    /**
     * Take the 2FA secret out of the texts that KeePass, or an earlier version
     * of KeePassXC, has for it. If it can't be used, they stay, and end in the
     * note.
     */
    private static void takeSecret(ThirdPartyEntry entry, Map<String, String> texts,
                                   String title, String username) {
        String [] names = { SECRET_BASE32, SECRET_TEXT, SECRET_HEX, SECRET_BASE64 };
        for (String name : names) {
            String key = encodeBase32(name, get(texts, name));
            String uri = key == null ? null : Totp.toUri(key, title, username,
                    // E.g. "HMAC-SHA-256"
                    get(texts, ALGORITHM).replace("HMAC-", "").replace("-", ""),
                    get(texts, DIGITS), get(texts, PERIOD));
            if (uri != null) {
                entry.addSecret(uri);
                remove(texts, name, DIGITS, PERIOD, ALGORITHM);
                return;
            }
        }

        String [] settings = get(texts, OLD_SETTINGS).split(";", -1);
        String uri = Totp.toUri(get(texts, OLD_SECRET), title, username, "",
                                settings.length > 1 ? settings[1] : "", settings[0]);
        if (uri != null) {
            entry.addSecret(uri);
            remove(texts, OLD_SECRET, OLD_SETTINGS);
        }
    }

    /**
     * @param name how the secret is written, a name of a text.
     * @return the secret in base32, or null if there is none or it is damaged.
     */
    private static String encodeBase32(String name, String secret) {
        if (secret.isEmpty() || name.equals(SECRET_BASE32)) {
            return secret.isEmpty() ? null : secret;
        }
        try {
            return Totp.encodeBase32(
                    name.equals(SECRET_HEX) ? Hex.decode(secret) :
                    name.equals(SECRET_BASE64) ? Base64.decode(secret) :
                    secret.getBytes(StandardCharsets.UTF_8));
        } catch (DecoderException ex) {
            return null;
        }
    }

    /**
     * @param time the seconds since 0001-01-01, 8 bytes in base64.
     * @return the time in milliseconds since the epoch, or 0 if it isn't one.
     */
    private static long parseTime(String time) {
        byte [] value;
        try {
            value = Base64.decode(time);
        } catch (DecoderException ex) {
            return 0;
        }
        if (value.length != 8) {
            return 0;
        }

        long seconds = ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN).getLong();
        if (seconds <= EPOCH_SECONDS || seconds > EPOCH_SECONDS + MAX_SECONDS) {
            return 0;
        }
        return (seconds - EPOCH_SECONDS) * 1000;
    }

    private static String get(Map<String, String> texts, String name) {
        String text = texts.get(name);
        return text != null ? text : "";
    }

    /** @return a text, which isn't one of the others then, empty if there is none. */
    private static String take(Map<String, String> texts, String name) {
        String text = get(texts, name);
        texts.remove(name);
        return text;
    }

    private static void remove(Map<String, String> texts, String ... names) {
        for (String name : names) {
            texts.remove(name);
        }
    }

    /** @return the node or the first after it that is an element, or null. */
    private static Element next(Node node) {
        while (node != null && !(node instanceof Element)) {
            node = node.getNextSibling();
        }
        return (Element) node;
    }

    /** @return the first child of that name, null if there is none or no parent. */
    private static Element child(Element parent, String name) {
        Element child = parent != null ? next(parent.getFirstChild()) : null;
        while (child != null && !child.getTagName().equals(name)) {
            child = next(child.getNextSibling());
        }
        return child;
    }

    /** @return the text of a child, empty if there is none. */
    private static String childText(Element parent, String name) {
        Element child = child(parent, name);
        return child != null ? child.getTextContent() : "";
    }
}
