package com.kodholken.passdroid;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The accounts in one of the QR codes that Google Authenticator exports
 * accounts with, "otpauth-migration://offline?data=<base64>". An export of
 * more accounts than fit in one code has several, a batch. The data is a
 * protobuf message that Google doesn't document, as the importers of other
 * apps know it:
 *
 *   message MigrationPayload {
 *     repeated OtpParameters otp_parameters = 1;
 *     int32 version = 2;
 *     int32 batch_size = 3;
 *     int32 batch_index = 4;  // From 0
 *     int32 batch_id = 5;     // Random, also negative
 *   }
 *   message OtpParameters {
 *     bytes secret = 1;       // The key itself, not base32
 *     string name = 2;        // The account, also "Issuer:account"
 *     string issuer = 3;
 *     Algorithm algorithm = 4;
 *     DigitCount digits = 5;
 *     OtpType type = 6;
 *     int64 counter = 7;
 *   }
 *
 * The codes hold the secrets in the clear, so no text of one is ever logged
 * or part of an exception.
 */
final class GoogleAuthMigration {
    private static final String PREFIX = "otpauth-migration://offline?";

    // By the values of the enums, 0 being none, which is read as the default
    private static final String [] ALGORITHMS = { "SHA1", "SHA1", "SHA256", "SHA512" };
    private static final String [] DIGITS = { "6", "6", "8" };
    private static final int TYPE_TOTP = 2;
    // The app has no other
    private static final String PERIOD = "30";

    /** The decrypted entries of the accounts, see ThirdPartyEntry.forTotp() */
    final List<PasswordEntry> entries;
    /** The number of accounts Passdroid++ has no codes for */
    final int skipped;
    private final int batchId;
    private final int batchSize;
    private final int batchIndex;

    private GoogleAuthMigration(List<PasswordEntry> entries, int skipped,
                                int batchId, int batchSize, int batchIndex) {
        this.entries = Collections.unmodifiableList(entries);
        this.skipped = skipped;
        this.batchId = batchId;
        this.batchSize = batchSize;
        this.batchIndex = batchIndex;
    }

    /**
     * @param text the text of a QR code.
     * @return null if it is no such export, or a damaged one.
     */
    static GoogleAuthMigration parse(String text) {
        byte [] data = text != null ? getData(text.trim()) : null;
        if (data == null) {
            return null;
        }

        try {
            return parsePayload(new Reader(data, 0, data.length));
        } catch (IOException ex) {
            return null;
        }
    }

    /**
     * Count the QR codes that are still missing of the exports the scanned
     * ones are from.
     */
    static int countMissing(Collection<GoogleAuthMigration> scanned) {
        // By the id and the size of the batch
        Map<List<Integer>, Set<Integer>> batches =
                new HashMap<List<Integer>, Set<Integer>>();
        for (GoogleAuthMigration code : scanned) {
            List<Integer> batch = Arrays.asList(code.batchId, code.batchSize);
            Set<Integer> indexes = batches.get(batch);
            if (indexes == null) {
                indexes = new HashSet<Integer>();
                batches.put(batch, indexes);
            }
            indexes.add(code.batchIndex);
        }

        int missing = 0;
        for (Map.Entry<List<Integer>, Set<Integer>> batch : batches.entrySet()) {
            missing += batch.getKey().get(1) - batch.getValue().size();
        }
        return missing;
    }

    /** @return the decoded data of the URI, or null if it isn't valid. */
    private static byte [] getData(String uri) {
        if (!uri.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return null;
        }

        for (String parameter : uri.substring(PREFIX.length()).split("&")) {
            if (!parameter.startsWith("data=")) {
                continue;
            }

            try {
                // A '+' is one of base64, not a space
                String base64 = URLDecoder.decode(
                        parameter.substring("data=".length()).replace("+", "%2B"), "UTF-8");
                while (base64.length() % 4 != 0) {
                    base64 += "=";
                }
                return Base64.decode(base64);
            } catch (UnsupportedEncodingException | IllegalArgumentException |
                     Base64Exception ex) {
                return null;
            }
        }
        return null;
    }

    private static GoogleAuthMigration parsePayload(Reader reader) throws IOException {
        List<PasswordEntry> entries = new ArrayList<PasswordEntry>();
        int skipped = 0;
        int batchSize = 0;
        int batchIndex = 0;
        int batchId = 0;

        while (reader.next()) {
            if (reader.isMessage(1)) {
                ThirdPartyEntry entry = parseAccount(reader.readMessage());
                if (entry != null) {
                    entries.add(entry.toPasswordEntry(false));
                } else {
                    skipped++;
                }
            } else if (reader.isNumber(3)) {
                batchSize = reader.readNumber();
            } else if (reader.isNumber(4)) {
                batchIndex = reader.readNumber();
            } else if (reader.isNumber(5)) {
                batchId = reader.readNumber();
            } else {
                reader.skip();
            }
        }

        if (batchSize == 0) {
            // Not given, a code of its own
            batchSize = 1;
        }
        if ((entries.isEmpty() && skipped == 0) ||
            batchIndex < 0 || batchIndex >= batchSize) {
            return null;
        }
        return new GoogleAuthMigration(entries, skipped, batchId, batchSize, batchIndex);
    }

    /** @return null for an account that Passdroid++ has no codes for. */
    private static ThirdPartyEntry parseAccount(Reader reader) throws IOException {
        byte [] secret = new byte[0];
        String name = "";
        String issuer = "";
        int algorithm = 0;
        int digits = 0;
        int type = 0;

        while (reader.next()) {
            if (reader.isMessage(1)) {
                secret = reader.readBytes();
            } else if (reader.isMessage(2)) {
                name = new String(reader.readBytes(), StandardCharsets.UTF_8);
            } else if (reader.isMessage(3)) {
                issuer = new String(reader.readBytes(), StandardCharsets.UTF_8);
            } else if (reader.isNumber(4)) {
                algorithm = reader.readNumber();
            } else if (reader.isNumber(5)) {
                digits = reader.readNumber();
            } else if (reader.isNumber(6)) {
                type = reader.readNumber();
            } else {
                reader.skip();
            }
        }

        // E.g. counter-based codes, MD5, or a value of a newer version
        if ((type != 0 && type != TYPE_TOTP) ||
            algorithm < 0 || algorithm >= ALGORITHMS.length ||
            digits < 0 || digits >= DIGITS.length) {
            return null;
        }

        // The name may be the label of the setup QR code, "Issuer:account"
        int separator = name.indexOf(':');
        if (separator >= 0) {
            String prefix = name.substring(0, separator).trim();
            if (issuer.trim().isEmpty()) {
                issuer = prefix;
            }
            if (prefix.equalsIgnoreCase(issuer.trim())) {
                name = name.substring(separator + 1);
            }
        }

        return ThirdPartyEntry.forTotp(issuer, name, Totp.encodeBase32(secret),
                                       ALGORITHMS[algorithm], DIGITS[digits], PERIOD);
    }

    /**
     * Reads the fields of a protobuf message, see
     * https://protobuf.dev/programming-guides/encoding/. Call next() for each
     * field, and then the method that reads its value, or skip().
     */
    private static final class Reader {
        // The wire types, which tell how long a value is
        private static final int VARINT = 0;
        private static final int EIGHT_BYTES = 1;
        private static final int LENGTH_DELIMITED = 2;
        private static final int FOUR_BYTES = 5;

        private final byte [] data;
        private final int end;
        private int position;
        // Of the current field
        private long number;
        private int wireType;

        Reader(byte [] data, int start, int end) {
            this.data = data;
            this.position = start;
            this.end = end;
        }

        /** @return false at the end of the message. */
        boolean next() throws IOException {
            if (position == end) {
                return false;
            }

            long tag = readVarint();
            number = tag >>> 3;
            wireType = (int) (tag & 7);
            if (number == 0) {
                throw damaged();
            }
            return true;
        }

        boolean isNumber(int field) {
            return number == field && wireType == VARINT;
        }

        /** @return also for bytes and strings, which are encoded alike. */
        boolean isMessage(int field) {
            return number == field && wireType == LENGTH_DELIMITED;
        }

        int readNumber() throws IOException {
            return (int) readVarint();
        }

        byte [] readBytes() throws IOException {
            int start = advance(readVarint());
            return Arrays.copyOfRange(data, start, position);
        }

        Reader readMessage() throws IOException {
            int start = advance(readVarint());
            return new Reader(data, start, position);
        }

        void skip() throws IOException {
            switch (wireType) {
            case VARINT:
                readVarint();
                break;
            case EIGHT_BYTES:
                advance(8);
                break;
            case LENGTH_DELIMITED:
                advance(readVarint());
                break;
            case FOUR_BYTES:
                advance(4);
                break;
            default:
                // Groups, which are deprecated, and none
                throw damaged();
            }
        }

        /** @return the position before the bytes. */
        private int advance(long length) throws IOException {
            if (length < 0 || length > end - position) {
                throw damaged();
            }
            int start = position;
            position += (int) length;
            return start;
        }

        /** Seven bits a byte, the lowest first; at most 64 in ten bytes. */
        private long readVarint() throws IOException {
            long value = 0;
            for (int shift = 0; shift < 70; shift += 7) {
                byte b = data[advance(1)];
                value |= (long) (b & 0x7f) << shift;
                if (b >= 0) {
                    return value;
                }
            }
            throw damaged();
        }

        private static IOException damaged() {
            return new IOException("Damaged message");
        }
    }
}
