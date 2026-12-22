package com.kodholken.passdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;

import org.junit.Test;

public class TagsTest {
    @Test
    public void trimsAndDropsEmptyTagsAndRepeats() {
        assertEquals("Work, bank", Tags.normalize(" Work, bank,,work "));
        assertEquals("a, b, c", Tags.normalize("a,b,c"));
        assertEquals("a, b", Tags.normalize(",a, ,\t,b,"));
        // Spaces inside a tag are part of it
        assertEquals("credit card, a  b", Tags.normalize("credit card ,a  b"));
    }

    @Test
    public void theFirstSpellingIsKept() {
        assertEquals("bank", Tags.normalize("bank, Bank, BANK"));
        assertEquals("BANK, work", Tags.normalize("BANK, work, bank, Work"));
        // Only the whole tag repeats
        assertEquals("bank, banking", Tags.normalize("bank, banking"));
    }

    @Test
    public void normalizedTagsStayAsTheyAre() {
        for (String tags : new String [] { "Work, bank", "work", "" }) {
            assertEquals(tags, Tags.normalize(tags));
        }
        assertEquals("work", Tags.normalize(" work "));
    }

    @Test
    public void noTags() {
        assertEquals("", Tags.normalize(""));
        assertEquals("", Tags.normalize("  "));
        assertEquals("", Tags.normalize(" , ,,"));
        // A field the entry never had stays one
        assertNull(Tags.normalize(null));
    }

    @Test
    public void unicode() {
        assertEquals("Žaba, 银行, 😀", Tags.normalize("Žaba,žABA , 银行,😀, 😀"));
        assertEquals("Über", Tags.normalize("Über, über, ÜBER"));
    }

    @Test
    public void caseDoesNotDependOnTheLocale() {
        Locale locale = Locale.getDefault();
        try {
            // Where "I" lower-cases to a dotless i
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));

            assertEquals("MAIL, id", Tags.normalize("MAIL, mail, id, ID"));
        } finally {
            Locale.setDefault(locale);
        }
    }

    @Test
    public void splitGivesTheTags() {
        assertEquals(Arrays.asList("Work", "bank"), Tags.split("Work, bank"));
        assertEquals(Collections.singletonList("bank"), Tags.split("bank"));
        // Also of a text that isn't normalized, with its repeats
        assertEquals(Arrays.asList("Work", "bank", "work"),
                     Tags.split(" Work, bank,,work "));

        assertEquals(Collections.emptyList(), Tags.split(""));
        assertEquals(Collections.emptyList(), Tags.split(" , "));
        assertEquals(Collections.emptyList(), Tags.split(null));
    }
}
