package com.kodholken.passdroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

import org.junit.Test;

/**
 * Tests what every encrypted export of another app has in common. The tests of
 * the formats use the helpers here. The files are in
 * app/src/test/resources, see SOURCES.md there.
 */
public class EncryptedExportTest {
    static byte [] resource(String name) throws IOException {
        try (InputStream input = EncryptedExportTest.class.getResourceAsStream(name)) {
            assertNotNull(name, input);
            return input.readAllBytes();
        }
    }

    /** Read an encrypted file as the screens do. */
    static FileImporter open(byte [] data, String password) throws FileImporterException {
        FileImporter importer = new FileImporter(data);
        assertTrue(importer.isEncrypted());
        importer.parseEncryptedWithPassword(password);
        assertEquals(importer.getEncryptedFormat(), importer.getFormat());
        return importer;
    }

    /** @return the entries of an encrypted file, as ThirdPartyImporterTest has them. */
    static String [] entries(byte [] data, String password) throws FileImporterException {
        return ThirdPartyImporterTest.entries(open(data, password).getPasswordEntries());
    }

    static void assertWrongPassword(byte [] data, String password) throws Exception {
        FileImporter importer = new FileImporter(data);
        assertTrue(importer.isEncrypted());
        try {
            importer.parseEncryptedWithPassword(password);
            fail("The password was accepted");
        } catch (FileImporterException ex) {
            assertTrue(ex.getMessage(), ex.isWrongKey());
            assertNull(ex.getCause());
            assertNull(importer.getPasswordEntries());
        }
    }

    /**
     * Check that a file is refused before anyone enters a password.
     *
     * @param message the start of the expected message.
     */
    static void assertRefused(String message, byte [] data) {
        try {
            new FileImporter(data).isEncrypted();
            fail("The file was accepted");
        } catch (FileImporterException ex) {
            assertError(message, ex);
        }
    }

    /**
     * Check that a file is refused as damaged with the right password.
     *
     * @param message the start of the expected message.
     */
    static void assertDamaged(String message, byte [] data, String password) throws Exception {
        FileImporter importer = new FileImporter(data);
        assertTrue(importer.isEncrypted());
        try {
            importer.parseEncryptedWithPassword(password);
            fail("The file was accepted");
        } catch (FileImporterException ex) {
            assertError(message, ex);
        }
    }

    private static void assertError(String message, FileImporterException ex) {
        assertTrue(ex.getMessage(), ex.getMessage().startsWith(message));
        assertFalse(ex.getMessage(), ex.getMessage().contains("s3cret"));
        assertNull(ex.getCause());
        assertFalse(ex.isWrongKey());
    }

    /**
     * Change single bytes of a file and cut it off, and check that it is
     * refused each time with a FileImporterException without a cause or text
     * of the file, or read as before, if the change doesn't matter.
     *
     * @param step the distance of the changed bytes and of the lengths.
     * @return how many of the changed files were read.
     */
    static int assertDamageIsFound(byte [] data, String password, int step) throws Exception {
        String [] expected = entries(data, password);
        int read = 0;
        for (int i = 0; i < data.length; i += step) {
            byte [] changed = data.clone();
            changed[i] ^= 1;
            for (byte [] damaged : new byte [] [] { changed, Arrays.copyOf(data, i) }) {
                FileImporter importer = new FileImporter(damaged);
                try {
                    if (importer.isEncrypted()) {
                        importer.parseEncryptedWithPassword(password);
                    } else {
                        importer.parse();
                    }
                    assertArrayEquals(expected, ThirdPartyImporterTest.entries(
                            importer.getPasswordEntries()));
                    read++;
                } catch (FileImporterException ex) {
                    assertNull("Position " + i, ex.getCause());
                    assertFalse(ex.getMessage(), ex.getMessage().contains("s3cret"));
                }
            }
        }
        return read;
    }

    private static EncryptedExport throwing(Throwable thrown) {
        return new EncryptedExport("Test") {
            @Override
            ThirdPartyImporter.Items open(String password) throws Exception {
                if (thrown instanceof Error) {
                    throw (Error) thrown;
                }
                throw (Exception) thrown;
            }
        };
    }

    private static FileImporterException decrypt(EncryptedExport export) {
        try {
            export.decrypt("password");
            fail("No exception");
            return null;
        } catch (FileImporterException ex) {
            return ex;
        }
    }

    @Test
    public void otherExceptionsAreADamagedFile() {
        Exception [] exceptions = {
            new IllegalArgumentException("s3cret"), new IOException("s3cret"),
            new ArrayIndexOutOfBoundsException()
        };
        for (Exception exception : exceptions) {
            FileImporterException ex = decrypt(throwing(exception));
            assertError("The file is damaged", ex);
        }

        // Those of the formats stay as they are
        FileImporterException wrong = EncryptedExport.wrongPassword();
        assertTrue(wrong.isWrongKey());
        assertSame(wrong, decrypt(throwing(wrong)));
        assertError("The content", decrypt(throwing(new FileImporterException("The content"))));
    }

    @Test
    public void tooLittleMemoryIsAnError() {
        assertError("Not enough memory", decrypt(throwing(new OutOfMemoryError())));
    }
}
