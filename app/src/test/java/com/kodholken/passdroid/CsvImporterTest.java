package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporterTest.SECRET;
import static com.kodholken.passdroid.ThirdPartyImporterTest.assertRefused;
import static com.kodholken.passdroid.ThirdPartyImporterTest.entries;
import static com.kodholken.passdroid.ThirdPartyImporterTest.entry;
import static com.kodholken.passdroid.ThirdPartyImporterTest.lines;
import static com.kodholken.passdroid.ThirdPartyImporterTest.parse;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.util.TimeZone;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Tests the CSV format of each password manager, with made-up items. */
public class CsvImporterTest {
    private TimeZone timeZone;

    @Before
    public void setTimeZone() {
        timeZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("GMT+02:00"));
    }

    @After
    public void restoreTimeZone() {
        TimeZone.setDefault(timeZone);
    }

    @Test
    public void bitwarden() throws Exception {
        String csv = "folder,favorite,type,name,notes,fields,reprompt,archivedDate," +
                     "login_uri,login_username,login_password,login_totp\n" +
                     "Work/Servers,1,login,GitHub,my note,\"PIN: 1234\nColor: blue\",1,," +
                     "\"https://github.com,gitlab.com,androidapp://com.github.android\"," +
                     "alice@example.com,\"p,w\"," + SECRET + "\n" +
                     ",,note,Safe,\"code\n42\",,0,2026-01-02T03:04:05.678Z,,,,\n" +
                     ",,card,Visa,,,0,,,,,\n";
        assertEquals("Bitwarden CSV", parse(csv).format);
        assertEquals(1, parse(csv).skipped);
        assertArrayEquals(new String [] {
            lines("system: GitHub", "username: alice@example.com", "password: p,w",
                  "totp: " + SECRET, "url: https://github.com", "tags: Work/Servers",
                  "pinned: yes", "note: my note", "PIN: 1234", "Color: blue",
                  "URL: gitlab.com", "App: com.github.android"),
            lines("system: Safe", "tags: Archived", "note: code", "42")
        }, entries(csv));
    }

    @Test
    public void bitwardenOrganization() throws Exception {
        // An organization's export has collections instead of the folder and
        // the favorite
        String csv = "collections,type,name,notes,fields,reprompt," +
                     "login_uri,login_username,login_password,login_totp\n" +
                     "\"Team/Web,Shared\",login,Shop,,,0,https://example.com,bob,pw,\n";
        assertEquals("Bitwarden CSV", parse(csv).format);
        assertEquals(lines("system: Shop", "username: bob", "password: pw",
                           "url: https://example.com", "tags: Team/Web, Shared"),
                     entry(csv));
    }

    @Test
    public void onePassword() throws Exception {
        String csv = "Title,Url,Username,Password,OTPAuth,Favorite,Archived,Tags,Notes\n" +
                     "Mail,https://example.com,alice,pw," +
                     "otpauth://totp/Mail?secret=" + SECRET + ",true,false,private;mail,note\n" +
                     "Old,,bob,pw2,,false,true,\"a,b\",\n";
        assertEquals("1Password CSV", parse(csv).format);
        assertArrayEquals(new String [] {
            lines("system: Mail", "username: alice", "password: pw", "totp: " + SECRET,
                  "url: https://example.com", "tags: private, mail", "pinned: yes",
                  "note: note"),
            lines("system: Old", "username: bob", "password: pw2", "tags: a, b, Archived")
        }, entries(csv));
    }

    @Test
    public void protonPass() throws Exception {
        String csv = "type,name,url,autofillUrls,email,username,password,note,totp," +
                     "createTime,modifyTime,vault\n" +
                     "login,Mail,\"https://a.example, https://b.example/x,y\"," +
                     "\"[{\"\"url\"\":\"\"https://a.example\"\",\"\"mode\"\":0}," +
                     "{\"\"url\"\":\"\"https://c.example\"\",\"\"mode\"\":2}]\"," +
                     "alice@example.com,alice,pw,note," + SECRET + ",1700000000,1700000001,Personal\n" +
                     "note,Idea,,,,,,text,,1700000000,1700000000,Personal\n" +
                     "wifi,Home,,,,,wifi pw,,,1700000000,1700000000,Personal\n" +
                     "custom,Thing,,,,,,,,1700000000,1700000000,Personal\n" +
                     "alias,Alias,,,x@example.com,,,,,1700000000,1700000000,Personal\n" +
                     "sshKey,Key,,,,,,,,1700000000,1700000000,Personal\n";
        assertEquals("Proton Pass CSV", parse(csv).format);
        assertEquals(2, parse(csv).skipped);
        assertArrayEquals(new String [] {
            lines("system: Mail", "email: alice@example.com", "username: alice",
                  "password: pw", "totp: " + SECRET, "url: https://a.example",
                  "date: 2023-11-15T00:13", "note: note", "URL: https://b.example/x,y",
                  "URL: https://c.example"),
            lines("system: Idea", "date: 2023-11-15T00:13", "note: text"),
            lines("system: Home", "password: wifi pw", "date: 2023-11-15T00:13"),
            lines("system: Thing", "date: 2023-11-15T00:13")
        }, entries(csv));

        // Two vaults
        assertArrayEquals(new String [] {
            lines("system: Mail", "tags: Personal"), lines("system: Shop", "tags: Work")
        }, entries("type,name,url,email,username,password,note,totp,createTime,modifyTime,vault\n" +
                   "login,Mail,,,,,,,,,Personal\nlogin,Shop,,,,,,,,,Work\n"));
    }

    @Test
    public void protonPassWithoutTheEmailColumn() throws Exception {
        // Older files have one column for the username or the email
        assertArrayEquals(new String [] {
            lines("system: Mail", "email: alice@example.com", "password: pw"),
            lines("system: Shop", "username: alice", "password: pw")
        }, entries("type,name,url,username,password,note,totp,createTime,modifyTime\n" +
                   "login,Mail,,alice@example.com,pw,,,,\n" +
                   "login,Shop,,alice,pw,,,,\n"));
    }

    @Test
    public void damagedProtonUrlsGoIntoTheNote() throws Exception {
        assertEquals(lines("system: Mail", "note: autofillUrls: [{"),
                     entry("type,name,url,autofillUrls,username,password,note,totp,createTime\n" +
                           "login,Mail,,[{,,,,,\n"));
    }

    @Test
    public void lastPass() throws Exception {
        String csv = "url,username,password,totp,extra,name,grouping,fav\r\r\n" +
                     "https://example.com,alice,pw," + SECRET + ",note,Mail,Work\\Web,1\r\r\n" +
                     "http://sn,,,,\"NoteType:Server\nHostname:h\",Box,,0\r\r\n" +
                     "http://,bob,pw,,,Empty,(none),0\r\r\n";
        assertEquals("LastPass CSV", parse(csv).format);
        assertArrayEquals(new String [] {
            lines("system: Mail", "username: alice", "password: pw", "totp: " + SECRET,
                  "url: https://example.com", "tags: Work/Web", "pinned: yes", "note: note"),
            lines("system: Box", "note: NoteType:Server", "Hostname:h"),
            // In no folder
            lines("system: Empty", "username: bob", "password: pw")
        }, entries(csv));

        // Older files have no 2FA secret
        assertEquals(lines("system: Mail", "username: alice", "password: pw"),
                     entry("url,username,password,extra,name,grouping,fav\n" +
                           ",alice,pw,,Mail,,0\n"));
    }

    @Test
    public void keePassXc() throws Exception {
        String csv = "\"Group\",\"Title\",\"Username\",\"Password\",\"URL\",\"Notes\"," +
                     "\"TOTP\",\"Icon\",\"Last Modified\",\"Created\"\n" +
                     "\"Root/Internet/Shops\",\"Shop\",\"alice\",\"p\"\"w\\\"," +
                     "\"https://example.com\",\"a\nb\",\"otpauth://totp/Shop:alice?secret=" +
                     SECRET + "&period=30&digits=6&issuer=Shop\",\"0\"," +
                     "\"2024-01-01T00:00:00Z\",\"2023-11-14T22:13:20Z\"\n" +
                     "\"Root\",\"Top\",\"\",\"pw\",\"\",\"\",\"\",\"0\",\"\",\"\"\n";
        assertEquals("KeePassXC CSV", parse(csv).format);
        assertArrayEquals(new String [] {
            lines("system: Shop", "username: alice", "password: p\"w\\", "totp: " + SECRET,
                  "url: https://example.com", "date: 2023-11-15T00:13",
                  "tags: Internet/Shops", "note: a", "b"),
            lines("system: Top", "password: pw")
        }, entries(csv));

        // Older files end with the notes
        assertEquals(lines("system: Shop", "username: alice", "password: pw", "tags: Web"),
                     entry("\"Group\",\"Title\",\"Username\",\"Password\",\"URL\",\"Notes\"\n" +
                           "\"Root/Web\",\"Shop\",\"alice\",\"pw\",\"\",\"\"\n"));
    }

    @Test
    public void keePass() throws Exception {
        String csv = "\"Account\",\"Login Name\",\"Password\",\"Web Site\",\"Comments\"\r\n" +
                     "\"Mail\",\"alice\",\"p\\\"w\\\\\",\"https://example.com\",\"a,\r\nb\"\r\n";
        assertEquals("KeePass CSV", parse(csv).format);
        assertEquals(lines("system: Mail", "username: alice", "password: p\"w\\",
                           "url: https://example.com", "note: a,", "b"),
                     entry(csv));
    }

    @Test
    public void firefox() throws Exception {
        String csv = "\"url\",\"username\",\"password\",\"httpRealm\",\"formActionOrigin\"," +
                     "\"guid\",\"timeCreated\",\"timeLastUsed\",\"timePasswordChanged\"\r\n" +
                     "\"https://www.example.com\",\"alice\",\"pw\",,\"https://www.example.com\"," +
                     "\"{0-1}\",\"1700000000123\",\"1700000000124\",\"1700000000125\"\r\n" +
                     "\"http://router.lan\",\"admin\",\"pw\",\"Router\",,\"{0-2}\"," +
                     "\"1700000000123\",\"1\",\"1\"\r\n" +
                     "\"chrome://FirefoxAccounts\",\"0123\",\"{\"\"version\"\":1}\"," +
                     "\"Firefox Accounts credentials\",,\"{0-3}\",\"1\",\"1\",\"1\"\r\n";
        assertEquals("Firefox CSV", parse(csv).format);
        assertEquals(0, parse(csv).skipped);
        assertArrayEquals(new String [] {
            lines("system: example.com", "username: alice", "password: pw",
                  "url: https://www.example.com", "date: 2023-11-15T00:13"),
            lines("system: router.lan", "username: admin", "password: pw",
                  "url: http://router.lan", "date: 2023-11-15T00:13",
                  "note: httpRealm: Router")
        }, entries(csv));
    }

    @Test
    public void applePasswords() throws Exception {
        String csv = "Title,URL,Username,Password,Notes,OTPAuth\n" +
                     "example.com (alice),https://example.com/,alice,pw,note," +
                     "otpauth://totp/x?secret=" + SECRET + "\n" +
                     "Bank (old),https://bank.example/,bob,pw,,\n";
        assertEquals("Apple Passwords CSV", parse(csv).format);
        assertArrayEquals(new String [] {
            lines("system: example.com", "username: alice", "password: pw",
                  "totp: " + SECRET, "url: https://example.com/", "note: note"),
            lines("system: Bank (old)", "username: bob", "password: pw",
                  "url: https://bank.example/")
        }, entries(csv));

        // Older files have only the first four columns
        assertEquals("Apple Passwords CSV",
                     parse("Title,URL,Username,Password\nMail,,alice,pw\n").format);
    }

    @Test
    public void chrome() throws Exception {
        String csv = "name,url,username,password,note\n" +
                     "example.com,https://example.com/login,alice,pw,note\n" +
                     ",android://aB_-c==@com.example.my_app/,bob,pw,\n";
        assertEquals("Chrome CSV", parse(csv).format);
        assertArrayEquals(new String [] {
            lines("system: example.com", "username: alice", "password: pw",
                  "url: https://example.com/login", "note: note"),
            lines("system: com.example.my_app", "username: bob", "password: pw",
                  "note: App: com.example.my_app")
        }, entries(csv));

        // Older files have no note
        assertEquals("Chrome CSV",
                     parse("name,url,username,password\nMail,,alice,pw\n").format);
    }

    @Test
    public void columnsComeInAnyOrderAndCase() throws Exception {
        String csv = " PASSWORD ,Fav,Username,name,GROUPING,extra,url\n" +
                     "pw,1,alice,Mail,Work,note,https://example.com\n";
        assertEquals("LastPass CSV", parse(csv).format);
        assertEquals(lines("system: Mail", "username: alice", "password: pw",
                           "url: https://example.com", "tags: Work", "pinned: yes",
                           "note: note"),
                     entry(csv));
    }

    @Test
    public void unknownColumnsGoIntoTheNote() throws Exception {
        assertEquals(lines("system: Mail", "username: alice", "password: pw",
                           "note: note", "Security Question: Pet", "blank label",
                           "Username: second"),
                     entry("name,Security Question,url,username,password,note,,Username\n" +
                           "Mail,Pet,,alice,pw,note,blank label,second\n"));
    }

    @Test
    public void missingAndEmptyValuesAtTheEndAreFine() throws Exception {
        assertArrayEquals(new String [] {
            lines("system: Mail", "username: alice"),
            lines("system: Shop", "username: bob", "password: pw")
        }, entries("name,url,username,password,note\nMail,,alice\n\nShop,,bob,pw,,,\n"));
    }

    @Test
    public void damagedRecordsRefuseTheFile() {
        String header = "url,username,password,extra,name,grouping,fav\n";
        assertRefused("Line 3 has more values than the header",
                      header + ",alice,pw,,Mail,,0\n,bob,s3cret,with,commas,Shop,,0\n");
        assertRefused("The quoted value that starts on line 2 never ends",
                      header + ",alice,\"s3cret,,Mail,,0\n,bob,pw,,Shop,,0\n");
        assertRefused("Line 2 has text after a closing quote",
                      header + ",alice,\"s3cret\"x\",,Mail,,0\n");
    }
}
