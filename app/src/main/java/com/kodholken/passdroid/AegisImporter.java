package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporter.object;
import static com.kodholken.passdroid.ThirdPartyImporter.objects;
import static com.kodholken.passdroid.ThirdPartyImporter.string;
import static com.kodholken.passdroid.ThirdPartyImporter.strings;

import java.util.HashMap;
import java.util.Map;

import org.json.JSONObject;

/**
 * Reads the export of Aegis, see
 * https://github.com/beemdevelopment/Aegis/blob/master/docs/vault.md. An
 * encrypted one is decrypted by AegisEncryptedExport first.
 */
final class AegisImporter {
    private AegisImporter() {
    }

    /**
     * @param db the content of the vault, the object in "db" of a file in the
     *           clear.
     */
    static ThirdPartyImporter.Items parse(JSONObject db) {
        Map<String, String> groups = new HashMap<String, String>();
        for (JSONObject group : objects(db, "groups")) {
            groups.put(string(group, "uuid"), string(group, "name"));
        }

        ThirdPartyImporter.Items items = new ThirdPartyImporter.Items("Aegis", true);
        for (JSONObject item : objects(db, "entries")) {
            ThirdPartyEntry entry = readItem(item, groups);
            if (entry != null) {
                items.entries.add(entry);
            } else {
                items.skipped++;
            }
        }
        return items;
    }

    /** @return null for a type or a secret that Passdroid++ has no codes for. */
    private static ThirdPartyEntry readItem(JSONObject item, Map<String, String> groups) {
        // The others are hotp, steam, motp and yandex
        if (!string(item, "type").equals("totp")) {
            return null;
        }

        JSONObject info = object(item, "info");
        ThirdPartyEntry entry = ThirdPartyEntry.forTotp(
                string(item, "issuer"), string(item, "name"), string(info, "secret"),
                string(info, "algo"), string(info, "digits"), string(info, "period"));
        if (entry == null) {
            return null;
        }

        entry.setNote(string(item, "note"));
        entry.setPinned(item.optBoolean("favorite"));
        for (String id : strings(item, "groups")) {
            if (groups.containsKey(id)) {
                entry.addTag(groups.get(id));
            }
        }
        // The name of the only group, in files of older versions
        entry.addTag(string(item, "group"));
        return entry;
    }
}
