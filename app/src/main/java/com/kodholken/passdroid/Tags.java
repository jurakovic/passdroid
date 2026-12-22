package com.kodholken.passdroid;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The tags of an entry. The entry holds them as one text, separated by
 * commas, so a tag can't contain a comma.
 */
public final class Tags {
    private static final String SEPARATOR = ",";

    private Tags() {
    }

    /**
     * The text to store for tags as they were typed or imported: the tags of
     * split(), joined with ", ". A tag that is there already is dropped,
     * ignoring case, so the first spelling is kept.
     *
     * Case is ignored by lower-casing with Locale.ROOT, as in
     * PasswordEntry.matchesSearch().
     *
     * @return the tags, e.g. "Work, bank" for " Work, bank,,work ", empty if
     *         there are none, and null for null.
     */
    public static String normalize(String tags) {
        if (tags == null) {
            return null;
        }

        StringBuilder result = new StringBuilder();
        Set<String> seen = new HashSet<String>();
        for (String tag : split(tags)) {
            if (!seen.add(tag.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (result.length() > 0) {
                result.append(SEPARATOR).append(' ');
            }
            result.append(tag);
        }
        return result.toString();
    }

    /**
     * @return the tags in a text, without the spaces around them and without
     *         empty ones; none for null.
     */
    public static List<String> split(String tags) {
        List<String> result = new ArrayList<String>();
        if (tags == null) {
            return result;
        }

        for (String part : tags.split(SEPARATOR)) {
            String tag = part.trim();
            if (!tag.isEmpty()) {
                result.add(tag);
            }
        }
        return result;
    }
}
