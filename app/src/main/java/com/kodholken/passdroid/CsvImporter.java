package com.kodholken.passdroid;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Reads the CSV exports of other password managers. The header tells the
 * format, see PRESETS: the names of its columns, in any order and case.
 */
final class CsvImporter {
    /** What a column holds, and so where its value goes. */
    private enum Column {
        TYPE,             // The type of the item, see TYPES
        NAME,
        APPLE_NAME,       // With " (<username>)" at the end
        EMAIL,
        USERNAME,
        PROTON_USERNAME,  // In files without the email column, also the email
        PASSWORD,
        SECRET,           // The 2FA secret
        URL,
        LASTPASS_URL,     // "http://sn" for a secure note
        URLS,             // Several, separated by commas
        PROTON_URLS,      // A JSON list of objects with a url
        NOTE,
        LINES,            // Lines for the note, with their labels
        OTHER,            // Goes into the note, labeled with the column
        CREATED_ISO,      // E.g. "2026-10-25T14:30:00Z"
        CREATED_SECONDS,  // Since the epoch
        CREATED_MILLIS,
        PINNED,
        ARCHIVED,
        ARCHIVED_DATE,    // Has a value if the item is archived
        FOLDER,           // With its path, separated by slashes
        FOLDERS,          // Several, separated by commas
        LASTPASS_FOLDER,  // Separated by backslashes, "(none)" for no folder
        KEEPASSXC_GROUP,  // Starts with the root group, which holds all others
        TAGS,             // Separated by commas or semicolons
        VAULT,
        IGNORED
    }

    /** The columns of a format. */
    private static final class Preset {
        final String format;
        // Names in lower case
        final Map<String, Column> columns = new HashMap<String, Column>();
        final Set<String> required = new HashSet<String>();

        Preset(String format) {
            this.format = format;
        }

        /** Add a column that every file of the format has. */
        Preset column(String name, Column column) {
            columns.put(key(name), column);
            required.add(key(name));
            return this;
        }

        /** Add a column that some files of the format lack. */
        Preset optional(String name, Column column) {
            columns.put(key(name), column);
            return this;
        }
    }

    private static final Preset KEEPASS = new Preset("KeePass CSV")
        .column("Account", Column.NAME)
        .column("Login Name", Column.USERNAME)
        .column("Password", Column.PASSWORD)
        .column("Web Site", Column.URL)
        .column("Comments", Column.NOTE);

    // The first one whose required columns the header has is used, so the ones
    // with the fewest come last: longer headers have those columns too.
    private static final List<Preset> PRESETS = Arrays.asList(
        new Preset("Bitwarden CSV")
            .column("type", Column.TYPE)
            .column("name", Column.NAME)
            .column("login_uri", Column.URLS)
            .column("login_username", Column.USERNAME)
            .column("login_password", Column.PASSWORD)
            .column("login_totp", Column.SECRET)
            .optional("folder", Column.FOLDER)
            .optional("collections", Column.FOLDERS)
            .optional("favorite", Column.PINNED)
            .optional("notes", Column.NOTE)
            .optional("fields", Column.LINES)
            .optional("archivedDate", Column.ARCHIVED_DATE)
            .optional("reprompt", Column.IGNORED),
        new Preset("1Password CSV")
            .column("Title", Column.NAME)
            .column("Url", Column.URL)
            .column("Username", Column.USERNAME)
            .column("Password", Column.PASSWORD)
            .column("Favorite", Column.PINNED)
            .column("Archived", Column.ARCHIVED)
            .column("Tags", Column.TAGS)
            .optional("OTPAuth", Column.SECRET)
            .optional("Notes", Column.NOTE),
        new Preset("Proton Pass CSV")
            .column("type", Column.TYPE)
            .column("name", Column.NAME)
            .column("url", Column.URLS)
            .column("username", Column.PROTON_USERNAME)
            .column("password", Column.PASSWORD)
            .column("note", Column.NOTE)
            .column("totp", Column.SECRET)
            .column("createTime", Column.CREATED_SECONDS)
            .optional("email", Column.EMAIL)
            .optional("vault", Column.VAULT)
            .optional("autofillUrls", Column.PROTON_URLS)
            .optional("modifyTime", Column.IGNORED),
        new Preset("LastPass CSV")
            .column("url", Column.LASTPASS_URL)
            .column("username", Column.USERNAME)
            .column("password", Column.PASSWORD)
            .column("extra", Column.NOTE)
            .column("name", Column.NAME)
            .column("grouping", Column.LASTPASS_FOLDER)
            .column("fav", Column.PINNED)
            .optional("totp", Column.SECRET),
        new Preset("KeePassXC CSV")
            .column("Group", Column.KEEPASSXC_GROUP)
            .column("Title", Column.NAME)
            .column("Username", Column.USERNAME)
            .column("Password", Column.PASSWORD)
            .column("URL", Column.URL)
            .column("Notes", Column.NOTE)
            .optional("TOTP", Column.SECRET)
            .optional("Created", Column.CREATED_ISO)
            .optional("Icon", Column.IGNORED)
            .optional("Last Modified", Column.IGNORED),
        KEEPASS,
        new Preset("Firefox CSV")
            .column("url", Column.URL)
            .column("username", Column.USERNAME)
            .column("password", Column.PASSWORD)
            .column("httpRealm", Column.OTHER)
            .column("formActionOrigin", Column.IGNORED)
            .column("guid", Column.IGNORED)
            .column("timeCreated", Column.CREATED_MILLIS)
            .optional("timeLastUsed", Column.IGNORED)
            .optional("timePasswordChanged", Column.IGNORED),
        new Preset("Apple Passwords CSV")
            .column("Title", Column.APPLE_NAME)
            .column("URL", Column.URL)
            .column("Username", Column.USERNAME)
            .column("Password", Column.PASSWORD)
            .optional("Notes", Column.NOTE)
            .optional("OTPAuth", Column.SECRET),
        new Preset("Chrome CSV")
            .column("name", Column.NAME)
            .column("url", Column.URL)
            .column("username", Column.USERNAME)
            .column("password", Column.PASSWORD)
            .optional("note", Column.NOTE)
    );

    // The types of items that are mainly a login or a text. Others, e.g.
    // cards and identities, are skipped.
    static final Set<String> TYPES = new HashSet<String>(
            Arrays.asList("login", "note", "wifi", "custom"));

    // The row with this URL holds the sync keys of Firefox itself
    private static final String FIREFOX_ACCOUNT = "chrome://FirefoxAccounts";

    // Between two URLs: a comma that another URL follows, with a scheme or a
    // host with a dot. A URL can have a comma too.
    private static final String URL_SEPARATOR =
            "\\s*,\\s*(?=[A-Za-z][A-Za-z0-9+.-]*://|[^\\s,/]+\\.[^\\s,/]+)";

    private final String [] header;
    private final Column [] columns;

    private CsvImporter(Preset preset, List<String> names) {
        header = new String[names.size()];
        columns = new Column[names.size()];
        // A second column of a name goes into the note like an unknown one
        Set<Column> used = EnumSet.noneOf(Column.class);
        for (int i = 0; i < columns.length; i++) {
            header[i] = names.get(i).trim();
            Column column = preset.columns.get(key(header[i]));
            columns[i] = column != null && (column == Column.IGNORED || used.add(column)) ?
                    column : Column.OTHER;
        }
    }

    static ThirdPartyImporter.Items parse(String text) throws FileImporterException {
        CsvParser.Record first;
        try {
            first = CsvParser.parseFirst(text);
        } catch (FileImporterException ex) {
            // Not CSV
            throw ThirdPartyImporter.unknownFormat();
        }

        Preset preset = first != null ? findPreset(first.values) : null;
        if (preset == null) {
            throw ThirdPartyImporter.unknownFormat();
        }

        List<CsvParser.Record> records = CsvParser.parse(text, preset == KEEPASS);
        CsvImporter importer = new CsvImporter(preset, first.values);
        ThirdPartyImporter.Items items = new ThirdPartyImporter.Items(preset.format);
        for (CsvParser.Record record : records.subList(1, records.size())) {
            importer.readRecord(record, items);
        }
        return items;
    }

    private static Preset findPreset(List<String> header) {
        Set<String> names = new HashSet<String>();
        for (String name : header) {
            names.add(key(name));
        }

        for (Preset preset : PRESETS) {
            if (names.containsAll(preset.required)) {
                return preset;
            }
        }
        return null;
    }

    /** @return the name of a column as it is compared. */
    private static String key(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }

    private void readRecord(CsvParser.Record record, ThirdPartyImporter.Items items)
            throws FileImporterException {
        List<String> values = record.values;
        for (int i = columns.length; i < values.size(); i++) {
            if (!values.get(i).trim().isEmpty()) {
                // LastPass writes such records. Which value belongs to which
                // column can't be told, and a guess could damage a password.
                throw new FileImporterException("Line " + record.line +
                                                " has more values than the header");
            }
        }

        if (FIREFOX_ACCOUNT.equals(get(values, Column.URL))) {
            return;
        }
        if (has(Column.TYPE) && !TYPES.contains(key(get(values, Column.TYPE)))) {
            items.skipped++;
            return;
        }

        ThirdPartyEntry entry = new ThirdPartyEntry();
        for (int i = 0; i < columns.length && i < values.size(); i++) {
            readValue(entry, i, values);
        }
        items.entries.add(entry);
    }

    private void readValue(ThirdPartyEntry entry, int index, List<String> values) {
        String value = values.get(index);
        switch (columns[index]) {
        case NAME:
            entry.setName(value);
            break;
        case APPLE_NAME:
            String suffix = " (" + get(values, Column.USERNAME) + ")";
            entry.setName(value.endsWith(suffix) ?
                    value.substring(0, value.length() - suffix.length()) : value);
            break;
        case EMAIL:
            entry.setEmail(value);
            break;
        case PROTON_USERNAME:
            if (!has(Column.EMAIL) && value.indexOf('@') >= 0) {
                entry.setEmail(value);
                break;
            }
            // Fall through
        case USERNAME:
            entry.setUsername(value);
            break;
        case PASSWORD:
            entry.setPassword(value);
            break;
        case SECRET:
            entry.addSecret(value);
            break;
        case LASTPASS_URL:
            if (value.trim().equals("http://sn")) {
                break;
            }
            // Fall through
        case URL:
            entry.addUrl(value);
            break;
        case URLS:
            for (String url : value.split(URL_SEPARATOR)) {
                entry.addUrl(url);
            }
            break;
        case PROTON_URLS:
            readProtonUrls(entry, header[index], value);
            break;
        case NOTE:
            entry.setNote(value);
            break;
        case LINES:
            entry.addLine("", value);
            break;
        case CREATED_ISO:
            entry.setCreated(ThirdPartyEntry.parseIsoTime(value));
            break;
        case CREATED_SECONDS:
            entry.setCreated(parseNumber(value) * 1000);
            break;
        case CREATED_MILLIS:
            entry.setCreated(parseNumber(value));
            break;
        case PINNED:
            entry.setPinned(isTrue(value));
            break;
        case ARCHIVED:
            entry.setArchived(isTrue(value));
            break;
        case ARCHIVED_DATE:
            entry.setArchived(!value.trim().isEmpty());
            break;
        case FOLDER:
            entry.addFolder(value);
            break;
        case FOLDERS:
            for (String folder : value.split(",")) {
                entry.addFolder(folder);
            }
            break;
        case LASTPASS_FOLDER:
            if (!value.trim().equals("(none)")) {
                entry.addFolder(value.replace('\\', '/'));
            }
            break;
        case KEEPASSXC_GROUP:
            entry.addFolder(value.indexOf('/') >= 0 ?
                    value.substring(value.indexOf('/') + 1) : "");
            break;
        case TAGS:
            for (String tag : value.split("[,;]")) {
                entry.addTag(tag);
            }
            break;
        case VAULT:
            entry.setVault(value.trim());
            break;
        case OTHER:
            entry.addLine(header[index], value);
            break;
        case TYPE:
        case IGNORED:
            break;
        }
    }

    /** @return whether the file has a column. */
    private boolean has(Column column) {
        return Arrays.asList(columns).contains(column);
    }

    /** @return the value of a column, empty if there is none. */
    private String get(List<String> values, Column column) {
        int index = Arrays.asList(columns).indexOf(column);
        return index >= 0 && index < values.size() ? values.get(index) : "";
    }

    private static boolean isTrue(String value) {
        String key = key(value);
        return key.equals("1") || key.equals("true");
    }

    /** @return the number, or 0 if the value isn't one. */
    private static long parseNumber(String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static void readProtonUrls(ThirdPartyEntry entry, String label, String value) {
        if (value.trim().isEmpty()) {
            return;
        }

        try {
            JSONArray urls = new JSONArray(value);
            for (int i = 0; i < urls.length(); i++) {
                JSONObject url = urls.optJSONObject(i);
                if (url != null) {
                    entry.addUrl(ThirdPartyImporter.string(url, "url"));
                }
            }
        } catch (JSONException ex) {
            entry.addLine(label, value);
        }
    }
}
