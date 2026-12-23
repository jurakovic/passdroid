package com.kodholken.passdroid;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads CSV files as RFC 4180 describes them: the values of a record are
 * separated by commas, and a value in quotes can hold commas, line breaks and
 * quotes, which are doubled. More lenient than the RFC in two ways:
 *
 * - Any run of CR and LF ends a record, since some programs write "\r\r\n".
 *   Empty lines are skipped with it, and so are records without any value,
 *   e.g. ",,".
 * - A quote inside a value that doesn't start with one is a character of it.
 *
 * The files may hold passwords, so the errors name the line, never its text.
 */
final class CsvParser {
    static final class Record {
        /** The line of the text the record starts on, the first one is 1 */
        final int line;
        final List<String> values;

        Record(int line, List<String> values) {
            this.line = line;
            this.values = values;
        }
    }

    private final String text;
    private final boolean backslashEscapes;
    private int position = 0;
    private int line = 1;

    private CsvParser(String text, boolean backslashEscapes) {
        this.text = text;
        this.backslashEscapes = backslashEscapes;
    }

    /**
     * @param backslashEscapes whether a quote and a backslash in a quoted
     *                         value are written \" and \\, instead of "" for
     *                         the quote and the backslash as it is.
     * @return the records, also the header if the file has one.
     * @throws FileImporterException if a quoted value never ends, or goes on
     *         after its closing quote.
     */
    static List<Record> parse(String text, boolean backslashEscapes)
            throws FileImporterException {
        CsvParser parser = new CsvParser(text, backslashEscapes);
        List<Record> records = new ArrayList<Record>();
        Record record;
        while ((record = parser.next()) != null) {
            records.add(record);
        }
        return records;
    }

    /**
     * Read only the first record, whatever follows it, e.g. to tell from the
     * header how the rest is written.
     *
     * @return null if the text has no record.
     */
    static Record parseFirst(String text) throws FileImporterException {
        return new CsvParser(text, false).next();
    }

    private Record next() throws FileImporterException {
        while (position < text.length()) {
            int start = line;
            List<String> values = new ArrayList<String>();
            values.add(readValue());
            while (position < text.length() && text.charAt(position) == ',') {
                position++;
                values.add(readValue());
            }

            while (position < text.length() && isLineBreak(text.charAt(position))) {
                countLine();
                position++;
            }

            for (String value : values) {
                if (!value.trim().isEmpty()) {
                    return new Record(start, values);
                }
            }
        }
        return null;
    }

    /** Read a value, up to the comma, the line break or the end after it. */
    private String readValue() throws FileImporterException {
        if (position < text.length() && text.charAt(position) == '"') {
            return readQuotedValue();
        }

        int start = position;
        while (position < text.length() && !isSeparator(text.charAt(position))) {
            position++;
        }
        return text.substring(start, position);
    }

    private String readQuotedValue() throws FileImporterException {
        int start = line;
        StringBuilder value = new StringBuilder();
        position++;
        while (position < text.length()) {
            char c = text.charAt(position);
            countLine();
            position++;

            char next = position < text.length() ? text.charAt(position) : ',';
            if (backslashEscapes && c == '\\' && (next == '\\' || next == '"')) {
                value.append(next);
                position++;
            } else if (!backslashEscapes && c == '"' && next == '"') {
                value.append('"');
                position++;
            } else if (c == '"') {
                if (!isSeparator(next)) {
                    // Probably a quote that isn't escaped. Guessing where
                    // the value ends could damage a password.
                    throw new FileImporterException("Line " + line +
                            " has text after a closing quote");
                }
                return value.toString();
            } else {
                value.append(c);
            }
        }

        throw new FileImporterException("The quoted value that starts on line " +
                start + " never ends");
    }

    /**
     * Count the line that ends at the position, if one does: at an LF, or at
     * a CR that no other line break character follows, so that "\r\n" and
     * "\r\r\n" end one line.
     */
    private void countLine() {
        char c = text.charAt(position);
        if (c == '\n' ||
            (c == '\r' && (position + 1 == text.length() ||
                           !isLineBreak(text.charAt(position + 1))))) {
            line++;
        }
    }

    private static boolean isLineBreak(char c) {
        return c == '\r' || c == '\n';
    }

    private static boolean isSeparator(char c) {
        return c == ',' || isLineBreak(c);
    }
}
