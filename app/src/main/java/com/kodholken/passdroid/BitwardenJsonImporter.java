package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporter.objects;
import static com.kodholken.passdroid.ThirdPartyImporter.string;
import static com.kodholken.passdroid.ThirdPartyImporter.strings;

import java.util.HashMap;
import java.util.Map;

import org.json.JSONObject;

/**
 * Reads Bitwarden's JSON export, of an account or of an organization, which
 * has collections instead of folders.
 */
final class BitwardenJsonImporter {
    // The types of the items that are imported. The others are cards,
    // identities, SSH keys etc.
    private static final int LOGIN = 1;
    private static final int SECURE_NOTE = 2;

    private BitwardenJsonImporter() {
    }

    /** @param root the content of the file, which isn't encrypted. */
    static ThirdPartyImporter.Items parse(JSONObject root) {
        Map<String, String> folders = new HashMap<String, String>();
        for (String key : new String [] { "folders", "collections" }) {
            for (JSONObject folder : objects(root, key)) {
                folders.put(string(folder, "id"), string(folder, "name"));
            }
        }

        ThirdPartyImporter.Items items = new ThirdPartyImporter.Items("Bitwarden JSON");
        for (JSONObject item : objects(root, "items")) {
            if (!string(item, "deletedDate").isEmpty()) {
                // In the trash
                continue;
            }

            int type = item.optInt("type");
            if (type == LOGIN || type == SECURE_NOTE) {
                items.entries.add(readItem(item, folders));
            } else {
                items.skipped++;
            }
        }
        return items;
    }

    private static ThirdPartyEntry readItem(JSONObject item, Map<String, String> folders) {
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setName(string(item, "name"));
        entry.setNote(string(item, "notes"));
        entry.setPinned(item.optBoolean("favorite"));
        entry.setArchived(!string(item, "archivedDate").isEmpty());
        entry.setCreated(ThirdPartyEntry.parseIsoTime(string(item, "creationDate")));

        addFolder(entry, folders.get(string(item, "folderId")));
        for (String id : strings(item, "collectionIds")) {
            addFolder(entry, folders.get(id));
        }

        for (JSONObject field : objects(item, "fields")) {
            entry.addLine(string(field, "name"), string(field, "value"));
        }

        JSONObject login = item.optJSONObject("login");
        if (login != null) {
            entry.setUsername(string(login, "username"));
            entry.setPassword(string(login, "password"));
            entry.addSecret(string(login, "totp"));
            for (JSONObject uri : objects(login, "uris")) {
                entry.addUrl(string(uri, "uri"));
            }
            entry.setPasskey(!objects(login, "fido2Credentials").isEmpty());
        }
        return entry;
    }

    /** @param name null if the item is in none. */
    private static void addFolder(ThirdPartyEntry entry, String name) {
        if (name != null) {
            entry.addFolder(name);
        }
    }
}
