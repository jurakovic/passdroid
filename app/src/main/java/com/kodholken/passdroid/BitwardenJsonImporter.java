package com.kodholken.passdroid;

import java.util.HashMap;
import java.util.Map;

import org.json.JSONArray;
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
            for (JSONObject folder : ThirdPartyImporter.objects(root, key)) {
                folders.put(ThirdPartyImporter.string(folder, "id"),
                            ThirdPartyImporter.string(folder, "name"));
            }
        }

        ThirdPartyImporter.Items items = new ThirdPartyImporter.Items("Bitwarden JSON");
        for (JSONObject item : ThirdPartyImporter.objects(root, "items")) {
            if (!ThirdPartyImporter.string(item, "deletedDate").isEmpty()) {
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
        entry.setName(ThirdPartyImporter.string(item, "name"));
        entry.setNote(ThirdPartyImporter.string(item, "notes"));
        entry.setPinned(item.optBoolean("favorite"));
        entry.setArchived(!ThirdPartyImporter.string(item, "archivedDate").isEmpty());
        entry.setCreated(ThirdPartyEntry.parseIsoTime(
                ThirdPartyImporter.string(item, "creationDate")));

        addFolder(entry, folders.get(ThirdPartyImporter.string(item, "folderId")));
        JSONArray collections = item.optJSONArray("collectionIds");
        for (int i = 0; collections != null && i < collections.length(); i++) {
            addFolder(entry, folders.get(String.valueOf(collections.opt(i))));
        }

        for (JSONObject field : ThirdPartyImporter.objects(item, "fields")) {
            entry.addLine(ThirdPartyImporter.string(field, "name"),
                          ThirdPartyImporter.string(field, "value"));
        }

        JSONObject login = item.optJSONObject("login");
        if (login != null) {
            entry.setUsername(ThirdPartyImporter.string(login, "username"));
            entry.setPassword(ThirdPartyImporter.string(login, "password"));
            entry.addSecret(ThirdPartyImporter.string(login, "totp"));
            for (JSONObject uri : ThirdPartyImporter.objects(login, "uris")) {
                entry.addUrl(ThirdPartyImporter.string(uri, "uri"));
            }
            entry.setPasskey(!ThirdPartyImporter.objects(login, "fido2Credentials").isEmpty());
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
