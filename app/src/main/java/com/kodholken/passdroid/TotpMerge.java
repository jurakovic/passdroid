package com.kodholken.passdroid;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What bringing the 2FA secrets of an authenticator app into a vault changes.
 * Most belong to accounts the vault has already, with their password, so a
 * secret goes to the entry of its account instead of into a second one.
 *
 * - A secret that any entry of the vault has, whatever the entry is called,
 *   is left out, so doing it twice changes nothing. One that is twice among
 *   the imported ones comes in once.
 * - If exactly one entry has the same system and account, and it has no
 *   secret yet, it gets the secret, and the item's note below its own, since
 *   notes hold recovery codes. Its other fields stay as they are. The account
 *   is the username or the email of the entry, ignoring case. An item without
 *   an account only goes to an entry with neither.
 * - Every other secret becomes a new entry: if there is no such entry, there
 *   are several, or the one there is has another secret, which is never
 *   replaced.
 *
 * A damaged entry, see PasswordEntry.isDecrypted(), never gets a secret.
 */
final class TotpMerge {
    /** The entries of the vault that get a secret, each one, decrypted */
    final PasswordEntry [] updated;
    /** The new entries, decrypted */
    final PasswordEntry [] added;
    /** The number of secrets the vault has already */
    final int present;

    private TotpMerge(List<PasswordEntry> updated, List<PasswordEntry> added,
                      int present) {
        this.updated = updated.toArray(new PasswordEntry[updated.size()]);
        this.added = added.toArray(new PasswordEntry[added.size()]);
        this.present = present;
    }

    /**
     * Nothing is stored, see PasswordModel.mergeTotp().
     *
     * @param imported the decrypted entries to bring in, each with a valid
     *                 2FA secret.
     * @param existing decrypted copies of all entries of the vault. Those
     *                 that get a secret are changed.
     */
    static TotpMerge plan(PasswordEntry [] imported, PasswordEntry [] existing) {
        Set<Totp> known = new HashSet<Totp>();
        // By system and account, an entry with a username and an email twice
        Map<List<String>, List<PasswordEntry>> accounts =
                new HashMap<List<String>, List<PasswordEntry>>();
        for (PasswordEntry entry : existing) {
            Totp totp = Totp.parse(entry.getDecTotp());
            if (totp != null) {
                known.add(totp);
            }
            if (entry.isDecrypted()) {
                addAccounts(accounts, entry);
            }
        }

        List<PasswordEntry> updated = new ArrayList<PasswordEntry>();
        List<PasswordEntry> added = new ArrayList<PasswordEntry>();
        int present = 0;
        for (PasswordEntry item : imported) {
            if (!known.add(Totp.parse(item.getDecTotp()))) {
                present++;
                continue;
            }

            String email = normalize(item.getDecEmail());
            List<PasswordEntry> matches = accounts.get(accountKey(
                    item, email.isEmpty() ? normalize(item.getDecUsername()) : email));
            if (matches != null && matches.size() == 1 &&
                isBlank(matches.get(0).getDecTotp())) {
                PasswordEntry entry = matches.get(0);
                entry.setDecTotp(item.getDecTotp());
                entry.setDecNote(joinNotes(entry.getDecNote(), item.getDecNote()));
                updated.add(entry);
            } else {
                added.add(item);
            }
        }
        return new TotpMerge(updated, added, present);
    }

    /** Add an entry of the vault under its username and its email. */
    private static void addAccounts(Map<List<String>, List<PasswordEntry>> accounts,
                                    PasswordEntry entry) {
        Set<String> names = new HashSet<String>(Arrays.asList(
                normalize(entry.getDecUsername()), normalize(entry.getDecEmail())));
        if (names.size() > 1) {
            // Empty stands for an entry with neither
            names.remove("");
        }

        for (String name : names) {
            List<String> key = accountKey(entry, name);
            List<PasswordEntry> entries = accounts.get(key);
            if (entries == null) {
                entries = new ArrayList<PasswordEntry>();
                accounts.put(key, entries);
            }
            entries.add(entry);
        }
    }

    private static List<String> accountKey(PasswordEntry entry, String account) {
        return Arrays.asList(normalize(entry.getDecSystem()), account);
    }

    /**
     * @return the value to compare: without the spaces around it, and in
     *         lower case. In the default locale e.g. a Turkish "I" doesn't
     *         lower-case to "i".
     */
    private static String normalize(String value) {
        return value != null ? value.trim().toLowerCase(Locale.ROOT) : "";
    }

    /** @return the entry's note with the item's below it, if it is new. */
    private static String joinNotes(String note, String added) {
        if (isBlank(added) || (note != null && note.contains(added.trim()))) {
            return note;
        }
        return isBlank(note) ? added : note + "\n" + added;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
