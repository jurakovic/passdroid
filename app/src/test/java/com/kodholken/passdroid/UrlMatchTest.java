package com.kodholken.passdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Locale;

import org.junit.Test;

public class UrlMatchTest {
    @Test
    public void hostWithAndWithoutAScheme() {
        assertEquals("github.com", UrlMatch.host("https://github.com"));
        assertEquals("github.com", UrlMatch.host("http://github.com/login"));
        assertEquals("github.com", UrlMatch.host("github.com"));
        assertEquals("github.com", UrlMatch.host("  github.com  "));
        assertEquals("github.com", UrlMatch.host("github.com/login?next=1"));
    }

    @Test
    public void hostWithoutWwwCaseAPortOrATrailingDot() {
        assertEquals("example.com", UrlMatch.host("https://www.example.com/"));
        assertEquals("example.com", UrlMatch.host("HTTPS://Example.COM"));
        assertEquals("example.com", UrlMatch.host("example.com:8443/path"));
        assertEquals("localhost", UrlMatch.host("localhost:8080"));
        assertEquals("example.com", UrlMatch.host("https://example.com./"));
        assertEquals("login.example.com", UrlMatch.host("login.example.com."));
    }

    @Test
    public void hostIgnoresTheDefaultLocale() {
        Locale locale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertEquals("index.example", UrlMatch.host("INDEX.example"));
        } finally {
            Locale.setDefault(locale);
        }
    }

    @Test
    public void noHost() {
        assertNull(UrlMatch.host(null));
        assertNull(UrlMatch.host(""));
        assertNull(UrlMatch.host("   "));
        assertNull(UrlMatch.host("mailto:alice@example.com"));
        assertNull(UrlMatch.host("https://"));
        assertNull(UrlMatch.host("not a url"));
    }

    @Test
    public void sameHostsMatch() {
        assertTrue(UrlMatch.matches("https://github.com", "github.com"));
        assertTrue(UrlMatch.matches("github.com", "github.com"));
        assertTrue(UrlMatch.matches("https://www.github.com/login", "github.com"));
        assertTrue(UrlMatch.matches("github.com", "www.github.com"));
        assertTrue(UrlMatch.matches("GitHub.com", "github.com"));
        assertTrue(UrlMatch.matches("github.com:443", "github.com."));
    }

    @Test
    public void subdomainsMatch() {
        assertTrue(UrlMatch.matches("example.com", "login.example.com"));
        assertTrue(UrlMatch.matches("https://example.com", "a.b.example.com"));
        assertTrue(UrlMatch.matches("example.co.uk", "login.example.co.uk"));
    }

    @Test
    public void otherHostsDontMatch() {
        assertFalse(UrlMatch.matches("example.com", "evilexample.com"));
        assertFalse(UrlMatch.matches("example.com", "example.com.evil.net"));
        assertFalse(UrlMatch.matches("login.example.com", "example.com"));
        assertFalse(UrlMatch.matches("example.com", "example.org"));
    }

    @Test
    public void aBareTopLevelDomainDoesntMatch() {
        assertFalse(UrlMatch.matches("com", "example.com"));
        assertFalse(UrlMatch.matches("https://com", "example.com"));
    }

    @Test
    public void aHostOfOneLabelMatchesOnlyItself() {
        assertTrue(UrlMatch.matches("http://localhost:8080", "localhost"));
        assertFalse(UrlMatch.matches("localhost", "app.localhost"));
    }

    @Test
    public void noHostMatchesNothing() {
        assertFalse(UrlMatch.matches(null, "example.com"));
        assertFalse(UrlMatch.matches("", "example.com"));
        assertFalse(UrlMatch.matches("example.com", null));
        assertFalse(UrlMatch.matches("example.com", ""));
        assertFalse(UrlMatch.matches(null, null));
    }
}
