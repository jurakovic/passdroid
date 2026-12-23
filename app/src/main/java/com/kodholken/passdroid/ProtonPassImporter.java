package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporter.object;
import static com.kodholken.passdroid.ThirdPartyImporter.objects;
import static com.kodholken.passdroid.ThirdPartyImporter.string;
import static com.kodholken.passdroid.ThirdPartyImporter.strings;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.json.JSONObject;

/** Reads the data of Proton Pass's JSON export, which comes in a ZIP file. */
final class ProtonPassImporter {
    // The state of an item in the trash
    private static final int TRASHED = 2;
    // The names of the values of a Wi-Fi's security, from 1
    private static final String [] WIFI_SECURITY = { "WPA", "WPA2", "WPA3", "WEP" };

    private ProtonPassImporter() {
    }

    /** @param root the content of the file "data.json". */
    static ThirdPartyImporter.Items parse(JSONObject root) {
        ThirdPartyImporter.Items items = new ThirdPartyImporter.Items("Proton Pass JSON");
        JSONObject vaults = object(root, "vaults");
        for (Iterator<String> ids = vaults.keys(); ids.hasNext(); ) {
            JSONObject vault = object(vaults, ids.next());

            Map<String, JSONObject> folders = new HashMap<String, JSONObject>();
            for (JSONObject folder : objects(vault, "folders")) {
                folders.put(string(folder, "folderId"), folder);
            }

            for (JSONObject item : objects(vault, "items")) {
                if (item.optInt("state") == TRASHED) {
                    continue;
                }

                String type = string(object(item, "data"), "type");
                if (CsvImporter.TYPES.contains(type)) {
                    ThirdPartyEntry entry = readItem(item);
                    entry.setVault(string(vault, "name"));
                    entry.addFolder(folderPath(folders, string(item, "folderId")));
                    items.entries.add(entry);
                } else {
                    items.skipped++;
                }
            }
        }
        return items;
    }

    private static ThirdPartyEntry readItem(JSONObject item) {
        ThirdPartyEntry entry = new ThirdPartyEntry();
        entry.setPinned(item.optBoolean("pinned"));
        entry.setCreated(item.optLong("createTime") * 1000);

        JSONObject data = object(item, "data");
        JSONObject metadata = object(data, "metadata");
        entry.setName(string(metadata, "name"));
        entry.setNote(string(metadata, "note"));

        JSONObject content = object(data, "content");
        if (content.has("itemEmail") || content.has("itemUsername")) {
            entry.setEmail(string(content, "itemEmail"));
            entry.setUsername(string(content, "itemUsername"));
        } else {
            // Older files have one field for the username or the email
            String username = string(content, "username");
            if (username.indexOf('@') >= 0) {
                entry.setEmail(username);
            } else {
                entry.setUsername(username);
            }
        }
        entry.setPassword(string(content, "password"));
        entry.addSecret(string(content, "totpUri"));
        for (String url : strings(content, "urls")) {
            entry.addUrl(url);
        }
        for (JSONObject url : objects(content, "autofillUrls")) {
            entry.addUrl(string(url, "url"));
        }
        entry.setPasskey(!objects(content, "passkeys").isEmpty());

        // Of a Wi-Fi
        entry.addLine("SSID", string(content, "ssid"));
        int security = content.optInt("security");
        if (security >= 1 && security <= WIFI_SECURITY.length) {
            entry.addLine("Security", WIFI_SECURITY[security - 1]);
        }

        readFields(entry, objects(data, "extraFields"));
        for (JSONObject section : objects(content, "sections")) {
            readFields(entry, objects(section, "sectionFields"));
        }
        return entry;
    }

    /** Read custom fields: texts, 2FA secrets and dates. */
    private static void readFields(ThirdPartyEntry entry, List<JSONObject> fields) {
        for (JSONObject field : fields) {
            String label = string(field, "fieldName");
            JSONObject data = object(field, "data");
            entry.addLine(label, string(data, "content"));
            entry.addLine(label, string(data, "timestamp"));
            entry.addSecret(string(data, "totpUri"));
        }
    }

    /**
     * @return the names of a folder and of those it is in, from the
     *         outermost, separated by slashes; empty for no folder.
     */
    private static String folderPath(Map<String, JSONObject> folders, String id) {
        String path = "";
        // At most as many levels as there are folders, so that it ends also
        // if a damaged file has a folder inside itself
        for (int i = 0; i < folders.size() && folders.containsKey(id); i++) {
            path = string(folders.get(id), "name") + "/" + path;
            id = string(folders.get(id), "parentFolderId");
        }
        return path;
    }
}
