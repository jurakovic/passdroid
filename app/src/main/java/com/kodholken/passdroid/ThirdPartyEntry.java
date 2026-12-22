package com.kodholken.passdroid;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An item of another password manager's or an authenticator app's export. The
 * importer of the format hands over the values as they are in the file, and
 * toPasswordEntry() makes the entry of them, by the same rules for every
 * format. A value without a field of its own goes into the note, so that
 * nothing is lost.
 */
final class ThirdPartyEntry {
    private static final String UNNAMED = "Imported";

    // The links of Android apps: "android://<hash>@<package>/", as Chrome
    // writes them, and "androidapp://<package>". Taken apart by hand, since
    // URI finds no host in a package with an underscore.
    private static final Pattern ANDROID_APP = Pattern.compile(
            "android(?:app://|://(?:[^@/]*@)?)([A-Za-z0-9_.]+)(?:[/?#].*)?",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    // What some write for no URL
    private static final Pattern NO_URL = Pattern.compile(
            "https?:/*", Pattern.CASE_INSENSITIVE);
    // A web address on one line; the group is its host. Also an address that
    // URI refuses, and so UrlMatch.host() finds no host in, e.g. for a "|" in
    // the query, which browsers leave as it is. After the host comes a port
    // in digits, the path or nothing: "https://alice:secret@/" has no host,
    // and its login must not be taken for one.
    private static final Pattern WEB_URL = Pattern.compile(
            "https?://(?:[^/?#]*@)?([\\p{L}\\p{M}\\p{N}._-]+|\\[[0-9a-f:.]+\\])" +
            "(?::[0-9]*)?(?:[/?#].*)?",
            Pattern.CASE_INSENSITIVE);
    // An address, with or without a scheme, that has an "@" after the first
    // "/", "?" or "#". If that character is one of the login in front of the
    // host, what reads as the host is a part of the login: "admin" in
    // "http://admin:1#2@example.com". Only a host with a dot, and without a
    // port or a login of its own, is taken for one, as in
    // "https://example.com/@alice".
    private static final Pattern DOUBTFUL_HOST = Pattern.compile(
            "(?:[a-z][a-z0-9+.-]*://)?+(?![^/?#:@]*\\.[^/?#:@]*[/?#])[^/?#]*[/?#].*@.*",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern ISO_TIME = Pattern.compile(
            "([0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2})(?:\\.[0-9]+)?" +
            "(Z|[+-][0-9]{2}:[0-9]{2})?");

    private String name = "";
    private String email = "";
    private String username = "";
    private String password = "";
    private String note = "";
    private long created = 0;
    private String vault;
    private boolean pinned;
    private boolean archived;
    private boolean passkey;
    private final List<String> secrets = new ArrayList<String>();
    private final List<String> urls = new ArrayList<String>();
    private final List<String> tags = new ArrayList<String>();
    // Go into the note, below the item's own
    private final List<String> lines = new ArrayList<String>();

    /**
     * Make the item of an account in an authenticator app, by the rules of a
     * scanned setup QR code, see QrScan: the account is the email if it has an
     * "@", else the username.
     *
     * @param system  the service, e.g. "GitHub"; if it is empty, the account
     *                names the entry.
     * @param account e.g. "alice@example.com".
     * @param key     the base32 encoded key. For it and the settings see
     *                Totp.toUri().
     * @return null if Passdroid++ has no codes for the account.
     */
    static ThirdPartyEntry forTotp(String system, String account, String key,
                                   String algorithm, String digits, String period) {
        String uri = Totp.toUri(key, system, account, algorithm, digits, period);
        if (uri == null) {
            return null;
        }

        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setName(isBlank(system) ? account : system);
        if (account.contains("@")) {
            entry.setEmail(account.trim());
        } else {
            entry.setUsername(account.trim());
        }
        entry.addSecret(uri);
        return entry;
    }

    void setName(String name) {
        this.name = name;
    }

    void setEmail(String email) {
        this.email = email;
    }

    void setUsername(String username) {
        this.username = username;
    }

    void setPassword(String password) {
        this.password = password;
    }

    void setNote(String note) {
        this.note = note;
    }

    /**
     * @param created when the item was created, in milliseconds since the
     *                epoch, or 0 if it isn't known.
     */
    void setCreated(long created) {
        this.created = created;
    }

    void setPinned(boolean pinned) {
        this.pinned = pinned;
    }

    void setArchived(boolean archived) {
        this.archived = archived;
    }

    /**
     * @param passkey whether the item has a passkey, which can't be imported.
     *                The note says so, before the user deletes the item in
     *                the other app.
     */
    void setPasskey(boolean passkey) {
        this.passkey = passkey;
    }

    /**
     * @param vault the name of the vault the item was in, or null if the
     *              format has no vaults.
     */
    void setVault(String vault) {
        this.vault = vault;
    }

    String getVault() {
        return vault;
    }

    /** Add a 2FA secret, see Totp. The entry gets the first valid one. */
    void addSecret(String secret) {
        if (!isBlank(secret)) {
            secrets.add(secret.trim());
        }
    }

    /** Add a URL. The entry gets one of them, see findUrl(). */
    void addUrl(String url) {
        String trimmed = url.trim();
        if (!trimmed.isEmpty() && !NO_URL.matcher(trimmed).matches() &&
            !urls.contains(trimmed)) {
            urls.add(trimmed);
        }
    }

    void addTag(String tag) {
        tags.add(tag);
    }

    /**
     * Add the folder the item was in as one tag.
     *
     * @param path the names of the folder and of those it is in, from the
     *             outermost, separated by slashes.
     */
    void addFolder(String path) {
        StringBuilder tag = new StringBuilder();
        for (String level : path.split("/")) {
            if (!isBlank(level)) {
                tag.append(tag.length() > 0 ? "/" : "").append(level.trim());
            }
        }
        addTag(tag.toString());
    }

    /**
     * Add a value that the entry has no field for.
     *
     * @param label what the value is; empty for the value alone.
     */
    void addLine(String label, String value) {
        if (!isBlank(value)) {
            lines.add(isBlank(label) ? value : label.trim() + ": " + value);
        }
    }

    /**
     * @param tagVault whether to tag the entry with the name of its vault.
     * @return the decrypted entry, with every field set.
     */
    PasswordEntry toPasswordEntry(boolean tagVault) {
        List<String> noteLines = new ArrayList<String>(lines);

        String url = findUrl();
        String app = null;
        for (String candidate : urls) {
            Matcher matcher = ANDROID_APP.matcher(candidate);
            if (matcher.matches()) {
                app = app == null ? matcher.group(1) : app;
                noteLines.add("App: " + matcher.group(1));
            } else if (!candidate.equals(url)) {
                noteLines.add("URL: " + candidate);
            }
        }

        String totp = "";
        for (String secret : secrets) {
            String stored = totp.isEmpty() ? Totp.getSecretToStore(secret) : null;
            if (stored != null) {
                totp = stored;
            } else {
                noteLines.add("2FA: " + secret);
            }
        }

        if (passkey) {
            noteLines.add("Passkey: not imported");
        }

        // The name on one line, as the editors have it
        String system = name.replaceAll("\\s*[\\r\\n]+\\s*", " ").trim();
        if (system.isEmpty()) {
            String host = findHost(url);
            system = host != null ? host : app != null ? app : UNNAMED;
        }

        List<String> allTags = new ArrayList<String>(tags);
        if (tagVault && vault != null) {
            allTags.add(vault);
        }
        if (archived) {
            allTags.add("Archived");
        }

        PasswordEntry entry = new PasswordEntry();
        entry.setDecSystem(system);
        entry.setDecEmail(email);
        entry.setDecUsername(username);
        entry.setDecPassword(password);
        entry.setDecTotp(totp);
        entry.setDecUrl(url);
        entry.setDecDate(created > 0 ? DateField.toValue(new Date(created), true) : "");
        entry.setDecTags(joinTags(allTags));
        entry.setDecNote(joinNote(noteLines));
        entry.setPinned(pinned);
        return entry;
    }

    /**
     * @return the first URL with a host, which autofill can match with a
     *         site, else the first web address, empty if there is neither.
     */
    private String findUrl() {
        for (String url : urls) {
            if (!ANDROID_APP.matcher(url).matches() && UrlMatch.host(url) != null) {
                return url;
            }
        }
        for (String url : urls) {
            if (WEB_URL.matcher(url).matches()) {
                return url;
            }
        }
        return "";
    }

    /**
     * @return the host of a URL of findUrl() for the name of the entry,
     *         without the port, or null if it is empty or the host may be a
     *         part of a login: the lists show the name.
     */
    private static String findHost(String url) {
        if (DOUBTFUL_HOST.matcher(url).matches()) {
            return null;
        }

        String host = UrlMatch.host(url);
        Matcher matcher = WEB_URL.matcher(url);
        if (host == null && matcher.matches()) {
            host = UrlMatch.host(matcher.group(1));
            // E.g. with an underscore
            host = host != null ? host : matcher.group(1);
        }
        return host;
    }

    /**
     * @return the tags as an entry holds them, separated by commas, see Tags.
     *         A comma inside a tag, which would split it, becomes a space.
     */
    private static String joinTags(List<String> tags) {
        StringBuilder result = new StringBuilder();
        for (String tag : tags) {
            result.append(tag.replaceAll("[,\\s]+", " ")).append(',');
        }
        return Tags.normalize(result.toString());
    }

    /** @return the item's note with the lines below it. */
    private String joinNote(List<String> noteLines) {
        StringBuilder result = new StringBuilder(isBlank(note) ? "" : note);
        for (String line : noteLines) {
            if (result.length() > 0) {
                result.append('\n');
            }
            result.append(line);
        }
        return result.toString().replace("\r\n", "\n").replace('\r', '\n');
    }

    /**
     * @param time a time as ISO 8601 writes it, e.g. "2026-10-25T14:30:00Z",
     *             with or without fractions of a second. One without an
     *             offset is read as UTC.
     * @return the time in milliseconds since the epoch, or 0 if it isn't one.
     */
    static long parseIsoTime(String time) {
        Matcher matcher = ISO_TIME.matcher(time.trim());
        if (!matcher.matches()) {
            return 0;
        }

        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
        try {
            return format.parse(matcher.group(1) +
                    (matcher.group(2) != null ? matcher.group(2) : "Z")).getTime();
        } catch (ParseException ex) {
            return 0;
        }
    }

    private static boolean isBlank(String value) {
        return value.trim().isEmpty();
    }
}
