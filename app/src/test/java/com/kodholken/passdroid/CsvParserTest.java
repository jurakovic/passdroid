package com.kodholken.passdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class CsvParserTest {
    /** @return the values of each record. */
    private static List<List<String>> parse(String text) throws Exception {
        return values(CsvParser.parse(text, false));
    }

    private static List<List<String>> values(List<CsvParser.Record> records) {
        List<List<String>> result = new ArrayList<List<String>>();
        for (CsvParser.Record record : records) {
            result.add(record.values);
        }
        return result;
    }

    private static List<List<String>> records(String [] ... records) {
        List<List<String>> result = new ArrayList<List<String>>();
        for (String [] record : records) {
            result.add(Arrays.asList(record));
        }
        return result;
    }

    private static String [] record(String ... values) {
        return values;
    }

    @Test
    public void separatesValuesAndRecords() throws Exception {
        List<List<String>> expected = records(record("a", "b", ""), record("", " c ", "d"));
        assertEquals(expected, parse("a,b,\n, c ,d"));
        assertEquals(expected, parse("a,b,\n, c ,d\n"));
        assertEquals(expected, parse("a,b,\r\n, c ,d\r\n"));
        assertEquals(expected, parse("a,b,\r, c ,d\r"));
        assertEquals(expected, parse("a,b,\r\r\n, c ,d\r\r\n"));
    }

    @Test
    public void readsQuotedValues() throws Exception {
        assertEquals(records(record("a,b", "", "say \"hi\"", "\""),
                             record("line 1\nline 2\r\nline 3", "x")),
                     parse("\"a,b\",\"\",\"say \"\"hi\"\"\",\"\"\"\"\n" +
                           "\"line 1\nline 2\r\nline 3\",x"));
        // A backslash is a character like any other
        assertEquals(records(record("a\\", "b\\\\c")), parse("\"a\\\",\"b\\\\c\""));
    }

    @Test
    public void quoteInsideAnUnquotedValueIsACharacter() throws Exception {
        assertEquals(records(record("a\"b", "5\"", " \"c\"")), parse("a\"b,5\", \"c\""));
    }

    @Test
    public void skipsRecordsWithoutValues() throws Exception {
        assertEquals(records(record("a", "b"), record("", "c")),
                     parse("\n\r\na,b\n\n,,\n\"\"\n \n,c\n\n"));
        assertEquals(records(), parse(""));
        assertEquals(records(), parse("\r\n\r\n"));
    }

    @Test
    public void readsBackslashEscapes() throws Exception {
        String text = "\"a\\\"b\",\"c\\\\\",\"\"\n\"d\\\\\\\"\",\"\\n\\,\",e\\\"";
        assertEquals(records(record("a\"b", "c\\", ""),
                             // Only quotes and backslashes are escaped, and
                             // only in quotes
                             record("d\\\"", "\\n\\,", "e\\\"")),
                     values(CsvParser.parse(text, true)));
    }

    @Test
    public void recordsKnowTheirLine() throws Exception {
        List<CsvParser.Record> records = CsvParser.parse(
                "a\n\"b\nb\r\nb\",c\r\r\n\r\nd\re\n\n\nf", false);
        int [] lines = { 1, 2, 6, 7, 10 };
        assertEquals(lines.length, records.size());
        for (int i = 0; i < lines.length; i++) {
            assertEquals(lines[i], records.get(i).line);
        }
    }

    @Test
    public void refusesDamagedQuotes() throws Exception {
        assertRefused("The quoted value that starts on line 2 never ends",
                      "a,b\nc,\"secret\nsecret,\nsecret");
        // The quotes of the value aren't doubled
        assertRefused("Line 3 has text after a closing quote",
                      "a,b\n\"c\nc\"secret\",d");
    }

    private static void assertRefused(String message, String text) {
        try {
            CsvParser.parse(text, false);
            fail("A damaged file was accepted");
        } catch (FileImporterException ex) {
            assertEquals(message, ex.getMessage());
        }
    }

    @Test
    public void readsTheFirstRecordAlone() throws Exception {
        assertEquals(Arrays.asList("a", "b"),
                     CsvParser.parseFirst("\na,b\n\"c\\\"d\",\"never ends").values);
        assertNull(CsvParser.parseFirst("\n\n"));
    }
}
