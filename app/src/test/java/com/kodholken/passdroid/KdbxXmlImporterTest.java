package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporterTest.SECRET;
import static com.kodholken.passdroid.ThirdPartyImporterTest.lines;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.nio.charset.StandardCharsets;

import org.bouncycastle.crypto.StreamCipher;
import org.bouncycastle.util.encoders.Base64;
import org.junit.Test;

/** Tests the XML inside a KeePass database; KdbxDatabaseTest reads databases. */
public class KdbxXmlImporterTest {
    private static byte [] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static StreamCipher stream() {
        return ForeignCrypto.chaCha20(new byte[32], new byte[12]);
    }

    /** @param groups the content of the outermost group. */
    private static String [] entries(String meta, String groups) throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<KeePassFile>\n<Meta>" + meta +
                     "</Meta>\n<Root>\n<Group>\n<UUID>AQ==</UUID>\n<Name>Passwords</Name>\n" +
                     groups + "\n</Group>\n<DeletedObjects/></Root></KeePassFile>";
        return ThirdPartyImporterTest.entries(
                KdbxXmlImporter.parse(bytes(xml), stream()).toPasswordEntries());
    }

    private static String entry(String ... texts) throws Exception {
        String [] entries = entries("", entryXml(texts));
        assertEquals(1, entries.length);
        return entries[0];
    }

    /** @param texts names and values, in turn. */
    private static String entryXml(String ... texts) {
        StringBuilder xml = new StringBuilder("<Entry>\n");
        for (int i = 0; i < texts.length; i += 2) {
            xml.append("<String><Key>").append(texts[i]).append("</Key><Value>").
                append(texts[i + 1]).append("</Value></String>\n");
        }
        return xml.append("</Entry>").toString();
    }

    private static String group(String name, String uuid, String content) {
        return "<Group><UUID>" + uuid + "</UUID><Name>" + name + "</Name>" + content + "</Group>";
    }

    @Test
    public void readsEveryField() throws Exception {
        // 2024-05-06T07:08:09Z in seconds since the year 1
        assertArrayEquals(new String [] {
            lines("system: Mail", "username: alice", "password: a &<b", "url: https://example.com",
                  "tags: work, home, old", "note: line 1", "line 2", "PIN: 1234",
                  "Codes: 1", "2", "URL: https://example.org", "URL: https://example.net")
        }, entries("", "<Entry><Tags>work;home, old;</Tags>" +
                   "<Times><CreationTime>not a time</CreationTime></Times>" +
                   entryXml("Notes", "line 1\nline 2", "Title", "Mail", "UserName", "alice",
                            "Password", "a &amp;&lt;b", "URL", "https://example.com",
                            "KP2A_URL", "https://example.org", "PIN", "1234",
                            "KP2A_URL_1", "https://example.net", "Codes", "1\n2", "Empty", "").
                            substring("<Entry>".length())));
    }

    @Test
    public void groupsAreFolders() throws Exception {
        assertArrayEquals(new String [] {
            "system: a", lines("system: b", "tags: Work"),
            lines("system: c", "tags: Work/Servers old"), "system: d"
        }, entries("", entryXml("Title", "a") +
                   group("Work", "Ag==", entryXml("Title", "b") +
                         group("Servers, old", "Aw==", entryXml("Title", "c"))) +
                   entryXml("Title", "d")));
    }

    @Test
    public void recycleBinAndHistoryAreLeftOut() throws Exception {
        String history = "<History>" + entryXml("Title", "old") + "</History></Entry>";
        String groups = entryXml("Title", "a").replace("</Entry>", history) +
                        group("Recycle Bin", "Ag==", entryXml("Title", "b") +
                              group("Deleted", "Aw==", entryXml("Title", "c")));
        assertArrayEquals(new String [] { "system: a" },
                          entries("<RecycleBinUUID>Ag==</RecycleBinUUID>", groups));
        // None: the group is one like the others
        assertEquals(3, entries("<RecycleBinUUID>AA==</RecycleBinUUID>", groups).length);
        assertEquals(3, entries("", groups).length);
    }

    @Test
    public void protectedValuesShareOneStream() throws Exception {
        StreamCipher stream = stream();
        String [] values = new String[4];
        String [] texts = { "first", "of the history", "žaba", "last" };
        for (int i = 0; i < values.length; i++) {
            values[i] = "<Value Protected=\"True\">" + Base64.toBase64String(
                    ForeignCrypto.process(stream, bytes(texts[i]))) + "</Value>";
        }
        String password = "<String><Key>Password</Key>%s</String>";
        assertArrayEquals(new String [] {
            lines("system: Imported", "password: first"),
            lines("system: Imported", "password: žaba", "note: PIN: last")
        }, entries("", "<Entry>" + String.format(password, values[0]) + "<History><Entry>" +
                   String.format(password, values[1]) + "</Entry></History></Entry>" +
                   "<Entry>" + String.format(password, values[2]) +
                   "<String><Key>PIN</Key>" + values[3] + "</String></Entry>"));
    }

    @Test
    public void readsTheSecretInEveryNotation() throws Exception {
        String usual = lines("system: Mail", "username: alice", "totp: " + SECRET);
        String [] [] notations = {
            { "otp", "otpauth://totp/Mail:alice?secret=" + SECRET + "&amp;period=30&amp;digits=6" },
            { "otp", "key=" + SECRET }, { "otp", "key=JBSWY3DPEHPK3PXP%3d&amp;step=30" },
            { "TimeOtp-Secret-Base32", SECRET },
            { "TimeOtp-Secret-Hex", "48656c6c6f21deadbeef" },
            { "TimeOtp-Secret-Base64", "SGVsbG8h3q2+7w==" },
            { "TOTP Seed", SECRET }
        };
        for (String [] text : notations) {
            assertEquals(text[0], usual,
                         entry("Title", "Mail", "UserName", "alice", text[0], text[1]));
        }
        assertEquals(lines("system: Mail", "totp: GEZDGNBVGY3TQOJQ"),
                     entry("Title", "Mail", "TimeOtp-Secret", "1234567890"));
    }

    @Test
    public void secretKeepsItsSettings() throws Exception {
        String uri = "totp: otpauth://totp/Mail?secret=" + SECRET + "&issuer=Mail";
        assertEquals(lines("system: Mail", uri + "&algorithm=SHA256&digits=8&period=60"),
                     entry("Title", "Mail", "TimeOtp-Length", "8", "TimeOtp-Period", "60",
                           "TimeOtp-Secret-Base32", SECRET, "TimeOtp-Algorithm", "HMAC-SHA-256"));
        assertEquals(lines("system: Mail", uri + "&algorithm=Sha256&digits=8&period=60"),
                     entry("Title", "Mail", "otp", "key=" + SECRET +
                           "&amp;step=60&amp;size=8&amp;otpHashMode=Sha256&amp;type=Totp"));
        assertEquals(lines("system: Mail", uri + "&digits=8&period=60"),
                     entry("Title", "Mail", "TOTP Settings", "60;8", "TOTP Seed", SECRET));
        assertEquals(lines("system: Mail", "totp: " + SECRET),
                     entry("Title", "Mail", "TOTP Settings", "30;6", "TOTP Seed", SECRET));
    }

    @Test
    public void unusableSecretGoesIntoTheNote() throws Exception {
        // Codes of Steam, ten digits, a secret that is damaged, and counters
        String [] [] texts = {
            { "TOTP Seed", SECRET, "TOTP Settings", "30;S" },
            { "TOTP Seed", SECRET, "TOTP Settings", ";" + "x" },
            { "TimeOtp-Secret-Base32", SECRET, "TimeOtp-Length", "10" },
            { "TimeOtp-Secret-Hex", "4z", "TimeOtp-Period", "30" },
            { "HmacOtp-Secret-Base32", SECRET, "HmacOtp-Counter", "3" }
        };
        for (String [] text : texts) {
            assertEquals(lines("system: Mail", "note: " + text[0] + ": " + text[1],
                               text[2] + ": " + text[3]),
                         entry("Title", "Mail", text[0], text[1], text[2], text[3]));
        }
        assertEquals(lines("system: Mail", "note: 2FA: steam://" + SECRET),
                     entry("Title", "Mail", "otp", "steam://" + SECRET));
        for (String otp : new String [] { "key=" + SECRET + "&amp;type=Hotp&amp;counter=3",
                                          "key=" + SECRET + "&amp;size=5", "key=not base32!" }) {
            assertEquals(lines("system: Mail", "note: otp: " + otp.replace("&amp;", "&")),
                         entry("Title", "Mail", "otp", otp));
        }
        // Settings without a secret, or with separators alone
        assertEquals(lines("system: Mail", "note: TOTP Settings: ;"),
                     entry("Title", "Mail", "TOTP Settings", ";"));
    }

    @Test
    public void passkeyLeavesNoKeyBehind() throws Exception {
        for (String prefix : new String [] { "KPEX", "KPXC" }) {
            assertEquals(lines("system: Mail", "note: Passkey: not imported"),
                         entry("Title", "Mail", prefix + "_PASSKEY_PRIVATE_KEY_PEM", "s3cret",
                               prefix + "_PASSKEY_USERNAME", "alice"));
        }
    }

    @Test
    public void timesAreSecondsSinceTheYear1() throws Exception {
        String [] [] times = {
            // 1970-01-01T00:00:01Z, the first one after the epoch
            { "AfeRdw4AAAA=", "1970-01-01T" }, { "APeRdw4AAAA=", "" },
            { "AAAAAAAAAAA=", "" }, { "/////////38=", "" }, { "AfiRdw4=", "" }, { "", "" }
        };
        for (String [] time : times) {
            String [] entries = entries("", "<Entry><Times><CreationTime>" + time[0] +
                                        "</CreationTime></Times></Entry>");
            String date = entries[0].replace("system: Imported", "").replace("\ndate: ", "");
            assertTrue(time[0] + " " + date, time[1].isEmpty() ? date.isEmpty() :
                    date.startsWith(time[1]) || date.startsWith("1969-12-31T"));
        }
    }

    @Test
    public void documentTypeDeclarationIsRefused() throws Exception {
        try {
            KdbxXmlImporter.parse(bytes("<!DOCTYPE x [<!ENTITY a \"s3cret\">]><KeePassFile/>"),
                                  stream());
            fail("The file was accepted");
        } catch (FileImporterException ex) {
            assertFalse(ex.isWrongKey());
            assertFalse(ex.getMessage(), ex.getMessage().contains("s3cret"));
        }
    }
}
