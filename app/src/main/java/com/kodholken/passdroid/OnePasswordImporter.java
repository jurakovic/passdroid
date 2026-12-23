package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporter.object;
import static com.kodholken.passdroid.ThirdPartyImporter.objects;
import static com.kodholken.passdroid.ThirdPartyImporter.string;
import static com.kodholken.passdroid.ThirdPartyImporter.strings;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

import org.json.JSONObject;

/**
 * Reads the data of 1Password's 1PUX export, see
 * https://support.1password.com/1pux-format/.
 */
final class OnePasswordImporter {
    // The categories of the items that are mainly a login or a text. Others,
    // e.g. credit cards, identities and documents, are skipped.
    private static final String SERVER = "110";
    private static final Set<String> CATEGORIES = new HashSet<String>(Arrays.asList(
            "001",   // Login
            "003",   // Secure note
            "005",   // Password
            "100",   // Software license
            "102",   // Database
            "109",   // Wireless router
            SERVER,
            "111",   // Email account
            "112",   // API credential
            "113")); // Medical record

    // The fields of the categories' own sections that hold the username and
    // the password, if the item has no other one. The first ones come first.
    private static final String [] USERNAME_FIELDS = { "username", "pop_username" };
    private static final String [] PASSWORD_FIELDS = {
        "wireless_password", "password", "credential", "pop_password"
    };

    /** A field of a section. */
    private static final class Field {
        final String id;
        final String label;
        // The type of the value, e.g. "string", "concealed" or "totp"
        final String type;
        final String value;

        Field(String id, String label, String type, String value) {
            this.id = id;
            this.label = label;
            this.type = type;
            this.value = value;
        }
    }

    private OnePasswordImporter() {
    }

    /** @param root the content of the file "export.data". */
    static ThirdPartyImporter.Items parse(JSONObject root) {
        ThirdPartyImporter.Items items = new ThirdPartyImporter.Items("1Password 1PUX");
        for (JSONObject account : objects(root, "accounts")) {
            for (JSONObject vault : objects(account, "vaults")) {
                String vaultName = string(object(vault, "attrs"), "name");
                for (JSONObject item : objects(vault, "items")) {
                    if (CATEGORIES.contains(string(item, "categoryUuid"))) {
                        ThirdPartyEntry entry = readItem(item);
                        entry.setVault(vaultName);
                        items.entries.add(entry);
                    } else {
                        items.skipped++;
                    }
                }
            }
        }
        return items;
    }

    private static ThirdPartyEntry readItem(JSONObject item) {
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setPinned(item.optInt("favIndex") > 0);
        entry.setArchived(string(item, "state").equals("archived"));
        entry.setCreated(item.optLong("createdAt") * 1000);

        JSONObject overview = object(item, "overview");
        entry.setName(string(overview, "title"));
        for (String tag : strings(overview, "tags")) {
            entry.addTag(tag);
        }

        JSONObject details = object(item, "details");
        entry.setNote(string(details, "notesPlain"));

        // The fields of the login form
        String username = "";
        String password = "";
        for (JSONObject field : objects(details, "loginFields")) {
            String designation = string(field, "designation");
            String value = string(field, "value");
            if (username.isEmpty() && designation.equals("username")) {
                username = value;
            } else if (password.isEmpty() && designation.equals("password")) {
                password = value;
            } else if (!string(field, "fieldType").equals("C")) {
                // Not a check box
                entry.addLine(string(field, "name"), value);
            }
        }

        // The password of a password item
        String ownPassword = string(details, "password");
        if (password.isEmpty()) {
            password = ownPassword;
        } else if (!password.equals(ownPassword)) {
            entry.addLine("password", ownPassword);
        }

        List<Field> fields = readSections(details);
        entry.setUsername(username.isEmpty() ? take(fields, USERNAME_FIELDS) : username);
        entry.setPassword(password.isEmpty() ? take(fields, PASSWORD_FIELDS) : password);
        readUrls(entry, item, overview, fields);

        for (Field field : fields) {
            if (field.type.equals("totp")) {
                entry.addSecret(field.value);
            } else {
                entry.addLine(field.label, field.value);
            }
        }
        return entry;
    }

    private static void readUrls(ThirdPartyEntry entry, JSONObject item, JSONObject overview,
                                 List<Field> fields) {
        String url = string(overview, "url");
        List<JSONObject> urls = objects(overview, "urls");
        if (url.isEmpty() && urls.isEmpty() && string(item, "categoryUuid").equals(SERVER)) {
            url = take(fields, "url");
        }

        entry.addUrl(url);
        for (JSONObject other : urls) {
            entry.addUrl(string(other, "url"));
        }
    }

    /** @return the fields of all sections that have a value. */
    private static List<Field> readSections(JSONObject details) {
        List<Field> result = new ArrayList<Field>();
        for (JSONObject section : objects(details, "sections")) {
            for (JSONObject field : objects(section, "fields")) {
                String label = string(field, "title");
                if (label.trim().isEmpty()) {
                    label = string(section, "title");
                }

                // An object with the value under the name of its type
                JSONObject value = object(field, "value");
                for (Iterator<String> types = value.keys(); types.hasNext(); ) {
                    String type = types.next();
                    String text = readValue(value, type);
                    if (!text.isEmpty()) {
                        result.add(new Field(string(field, "id"), label, type, text));
                    }
                }
            }
        }
        return result;
    }

    /** @return the value as text, empty if there is none or it isn't text. */
    private static String readValue(JSONObject value, String type) {
        String text = string(value, type);
        JSONObject parts = object(value, type);
        if (type.equals("date") && text.matches("-?[0-9]{1,12}")) {
            // Seconds since the epoch, in UTC
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return format.format(new Date(Long.parseLong(text) * 1000));
        } else if (type.equals("monthYear") && text.matches("[0-9]{6}")) {
            return text.substring(0, 4) + "-" + text.substring(4);
        } else if (type.equals("email") && text.isEmpty()) {
            return string(parts, "email_address");
        } else if (type.equals("file")) {
            return string(parts, "fileName");
        } else if (type.equals("address")) {
            StringBuilder address = new StringBuilder();
            for (String key : new String [] { "street", "city", "state", "zip", "country" }) {
                String part = string(parts, key);
                if (!part.isEmpty()) {
                    address.append(address.length() > 0 ? ", " : "").append(part);
                }
            }
            return address.toString();
        }
        return text;
    }

    /**
     * Take the first field with one of the ids out of the list.
     *
     * @param ids the ids, the preferred ones first.
     * @return its value, empty if there is none.
     */
    private static String take(List<Field> fields, String ... ids) {
        for (String id : ids) {
            for (Field field : fields) {
                if (field.id.equals(id)) {
                    fields.remove(field);
                    return field.value;
                }
            }
        }
        return "";
    }
}
