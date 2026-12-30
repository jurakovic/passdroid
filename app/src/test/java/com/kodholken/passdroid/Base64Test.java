package com.kodholken.passdroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.nio.charset.StandardCharsets;
import java.util.Random;

import org.junit.Test;

public class Base64Test {
    @Test
    public void roundTrip() throws Exception {
        for (int length = 1; length <= 4; length++) {
            byte [] data = new byte[length];
            for (int i = 0; i < length; i++) {
                data[i] = (byte) (0xfb - i);
            }
            assertArrayEquals(data, Base64.decode(Base64.encode(data)));
        }
    }

    @Test
    public void vectorsOfRfc4648() throws Exception {
        String [] [] vectors = {
            { "f", "Zg==" }, { "fo", "Zm8=" }, { "foo", "Zm9v" },
            { "foob", "Zm9vYg==" }, { "fooba", "Zm9vYmE=" },
            { "foobar", "Zm9vYmFy" }
        };
        for (String [] vector : vectors) {
            byte [] data = vector[0].getBytes(StandardCharsets.US_ASCII);
            assertEquals(vector[1], Base64.encode(data));
            assertArrayEquals(data, Base64.decode(vector[1]));
        }
        // Encoded, but not decoded, see decodeRejectsEmptyAndTruncatedInput()
        assertEquals("", Base64.encode(new byte[0]));
    }

    /**
     * As long as the note of a large entry. An encoder that copies the text
     * for every character it adds takes minutes.
     */
    @Test(timeout = 30000)
    public void roundTripOfAMegabyte() throws Exception {
        byte [] data = new byte[1024 * 1024];
        new Random(1).nextBytes(data);

        String encoded = Base64.encode(data);

        assertEquals((data.length + 2) / 3 * 4, encoded.length());
        assertArrayEquals(data, Base64.decode(encoded));
    }

    @Test
    public void decodeRejectsEmptyAndTruncatedInput() {
        for (String input : new String[] { "", "QQ", "QUJD=" }) {
            try {
                Base64.decode(input);
                fail("Decoded \"" + input + "\"");
            } catch (Base64Exception ex) {
                // Expected
            }
        }
    }
}
