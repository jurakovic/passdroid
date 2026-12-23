package com.kodholken.passdroid;

import static com.kodholken.passdroid.ThirdPartyImporter.object;
import static com.kodholken.passdroid.ThirdPartyImporter.objects;
import static com.kodholken.passdroid.ThirdPartyImporter.string;

import java.util.HashMap;
import java.util.Map;

import org.json.JSONObject;

/**
 * Reads the backup file of 2FAS that has no password.
 */
final class TwoFasImporter {
    private TwoFasImporter() {
    }

    /** @param root the content of the file, which isn't encrypted. */
    static ThirdPartyImporter.Items parse(JSONObject root) {
        Map<String, String> groups = new HashMap<String, String>();
        for (JSONObject group : objects(root, "groups")) {
            groups.put(string(group, "id"), string(group, "name"));
        }

        ThirdPartyImporter.Items items = new ThirdPartyImporter.Items("2FAS", true);
        for (JSONObject service : objects(root, "services")) {
            ThirdPartyEntry entry = readService(service, groups);
            if (entry != null) {
                items.entries.add(entry);
            } else {
                items.skipped++;
            }
        }
        return items;
    }

    /** @return null for a type or a secret that Passdroid++ has no codes for. */
    private static ThirdPartyEntry readService(JSONObject service,
                                               Map<String, String> groups) {
        JSONObject otp = object(service, "otp");
        // The others are HOTP and STEAM. Older versions, which had only
        // TOTP, wrote no type.
        String type = string(otp, "tokenType");
        if (!type.isEmpty() && !type.equals("TOTP")) {
            return null;
        }

        // The name is what the app shows
        String name = string(service, "name");
        ThirdPartyEntry entry = ThirdPartyEntry.forTotp(
                name.trim().isEmpty() ? string(otp, "issuer") : name,
                string(otp, "account"), string(service, "secret"),
                string(otp, "algorithm"), string(otp, "digits"), string(otp, "period"));
        if (entry == null) {
            return null;
        }

        String group = groups.get(string(service, "groupId"));
        if (group != null) {
            entry.addTag(group);
        }
        return entry;
    }
}
