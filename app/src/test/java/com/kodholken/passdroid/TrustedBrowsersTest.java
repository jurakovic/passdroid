package com.kodholken.passdroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

public class TrustedBrowsersTest {
    @Test
    public void everyFingerprintIs32BytesOfHex() {
        for (String [] browser : TrustedBrowsers.BROWSERS) {
            assertEquals(browser[0], 2, browser.length);
            assertTrue(browser[0], browser[1].matches("[0-9A-F]{2}(:[0-9A-F]{2}){31}"));
            byte [] fingerprint = TrustedBrowsers.parseFingerprint(browser[1]);
            assertNotNull(browser[0], fingerprint);
            assertEquals(browser[0], 32, fingerprint.length);
        }
    }

    @Test
    public void noDuplicatePackages() {
        Set<String> packages = new HashSet<String>();
        for (String [] browser : TrustedBrowsers.BROWSERS) {
            assertTrue("Twice: " + browser[0], packages.add(browser[0]));
        }
        assertEquals(8, packages.size());
    }

    @Test
    public void fingerprintOfAPackage() {
        byte [] chrome = TrustedBrowsers.getFingerprint("com.android.chrome");
        assertNotNull(chrome);
        assertEquals((byte) 0xF0, chrome[0]);
        assertEquals((byte) 0x83, chrome[31]);
        assertNull(TrustedBrowsers.getFingerprint("com.example.browser"));
        assertNull(TrustedBrowsers.getFingerprint(null));
    }

    @Test
    public void parseFingerprint() {
        assertArrayEquals(new byte [] { 0x01, (byte) 0xab, (byte) 0xFF },
                          TrustedBrowsers.parseFingerprint("01:ab:FF"));
        assertNull(TrustedBrowsers.parseFingerprint("01:ab:F"));
        assertNull(TrustedBrowsers.parseFingerprint("01ab"));
        assertNull(TrustedBrowsers.parseFingerprint("01:zz"));
        assertNull(TrustedBrowsers.parseFingerprint(""));
    }
}
