package com.kodholken.passdroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.Random;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ZipEntryReaderTest {
    private static final int MAX_SIZE = 100000;
    private static final String DAMAGED = "The ZIP file is damaged or incomplete";
    private static final String TOO_LARGE = "The file is too large";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static byte [] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte [] random(int length) {
        byte [] data = new byte[length];
        new Random(1).nextBytes(data);
        return data;
    }

    private static void add(ZipOutputStream zip, int method, String name, byte [] data)
            throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setMethod(method);
        if (method == ZipEntry.STORED) {
            entry.setSize(data.length);
            entry.setCrc(crc(data));
        }
        zip.putNextEntry(entry);
        zip.write(data);
        zip.closeEntry();
    }

    private static long crc(byte [] data) {
        CRC32 crc = new CRC32();
        crc.update(data, 0, data.length);
        return crc.getValue();
    }

    /** @return a ZIP file with one entry. */
    private static byte [] zip(int method, String name, byte [] data) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ZipOutputStream zip = new ZipOutputStream(output);
        add(zip, method, name, data);
        zip.close();
        return output.toByteArray();
    }

    /**
     * Write a ZIP file with one stored entry as some programs do: the checksum
     * and the sizes are 0 in the header before the data and follow it. The
     * ZipInputStream of Java refuses such a file, and its ZipOutputStream
     * doesn't write one.
     */
    private static byte [] zipWithSizesAfterTheData(String name, byte [] data) {
        byte [] nameBytes = bytes(name);
        int crc = (int) crc(data);
        int central = 30 + nameBytes.length + data.length + 16;
        ByteBuffer zip = ByteBuffer.allocate(central + 46 + nameBytes.length + 22).
                order(ByteOrder.LITTLE_ENDIAN);
        // Signature, version, flags with bit 3, method, time, date, checksum,
        // sizes, lengths of the name and the extra fields
        zip.putInt(0x04034b50).putShort((short) 20).putShort((short) 8).putShort((short) 0);
        zip.putInt(0).putInt(0).putInt(0).putInt(0);
        zip.putShort((short) nameBytes.length).putShort((short) 0).put(nameBytes);
        zip.put(data);
        zip.putInt(0x08074b50).putInt(crc).putInt(data.length).putInt(data.length);
        // The central directory
        zip.putInt(0x02014b50).putShort((short) 20).putShort((short) 20);
        zip.putShort((short) 8).putShort((short) 0).putInt(0).putInt(crc);
        zip.putInt(data.length).putInt(data.length);
        zip.putShort((short) nameBytes.length).putShort((short) 0).putShort((short) 0);
        zip.putShort((short) 0).putShort((short) 0).putInt(0).putInt(0).put(nameBytes);
        // The end record
        zip.putInt(0x06054b50).putInt(0).putShort((short) 1).putShort((short) 1);
        zip.putInt(46 + nameBytes.length).putInt(central).putShort((short) 0);
        return zip.array();
    }

    private FileChannel open(byte [] file) throws IOException {
        File path = folder.newFile();
        Files.write(path.toPath(), file);
        return FileChannel.open(path.toPath());
    }

    private byte [] read(byte [] file, String name) throws IOException {
        try (FileChannel channel = open(file)) {
            return new ZipEntryReader(channel).read(name, MAX_SIZE);
        }
    }

    private void assertRefused(String message, byte [] file, String name) {
        try {
            read(file, name);
            fail("The file was read");
        } catch (IOException ex) {
            assertEquals(message, ex.getMessage());
        }
    }

    /** @return the position of the last record with a signature. */
    private static int find(byte [] file, int signature) {
        ByteBuffer buffer = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        int i = file.length - 4;
        while (buffer.getInt(i) != signature) {
            i--;
        }
        return i;
    }

    @Test
    public void readsStoredAndDeflatedEntries() throws Exception {
        byte [] text = bytes(String.join("", Collections.nCopies(5000, "abc ")));
        byte [] random = random(50000);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ZipOutputStream zip = new ZipOutputStream(output);
        // Larger than what may be read, but not read
        add(zip, ZipEntry.DEFLATED, "files/attachment", random(3 * MAX_SIZE));
        add(zip, ZipEntry.STORED, "files/photo", random(2 * MAX_SIZE));
        add(zip, ZipEntry.DEFLATED, "deflated", text);
        add(zip, ZipEntry.DEFLATED, "random", random);
        add(zip, ZipEntry.STORED, "ä/stored", text);
        add(zip, ZipEntry.STORED, "empty", new byte[0]);
        add(zip, ZipEntry.DEFLATED, "empty deflated", new byte[0]);
        zip.setComment("a comment");
        zip.close();

        byte [] file = output.toByteArray();
        assertArrayEquals(text, read(file, "deflated"));
        assertArrayEquals(random, read(file, "random"));
        assertArrayEquals(text, read(file, "ä/stored"));
        assertArrayEquals(new byte[0], read(file, "empty"));
        assertArrayEquals(new byte[0], read(file, "empty deflated"));
        assertRefused(TOO_LARGE, file, "files/attachment");
        assertRefused(TOO_LARGE, file, "files/photo");
        assertNull(read(file, "stored"));
        try (FileChannel channel = open(file)) {
            ZipEntryReader reader = new ZipEntryReader(channel);
            assertTrue(reader.contains("ä/stored"));
            assertFalse(reader.contains("stored"));
        }
    }

    @Test
    public void readsAStoredEntryWithItsSizeAfterTheData() throws Exception {
        byte [] data = bytes("{\"a\":1}");
        assertArrayEquals(data, read(zipWithSizesAfterTheData("a/data.json", data),
                                     "a/data.json"));
    }

    @Test
    public void refusesACutOffFile() throws Exception {
        byte [] file = zip(ZipEntry.DEFLATED, "data", random(5000));
        for (int length : new int [] { 0, 4, 21, 22, 1000, file.length - 22, file.length - 1 }) {
            assertRefused(DAMAGED, Arrays.copyOf(file, length), "data");
        }
        assertRefused(DAMAGED, bytes("No ZIP file, but long enough for its end"), "data");
    }

    @Test
    public void refusesDamagedData() throws Exception {
        for (int method : new int [] { ZipEntry.STORED, ZipEntry.DEFLATED }) {
            byte [] file = zip(method, "data", random(5000));
            file[2000] ^= 1;
            assertRefused(DAMAGED, file, "data");
        }

        // A central directory at a wrong place, and a header that isn't there
        byte [] file = zip(ZipEntry.STORED, "data", random(5000));
        file[find(file, 0x06054b50) + 16] ^= 1;
        assertRefused(DAMAGED, file, "data");
        file = zip(ZipEntry.STORED, "data", random(5000));
        file[find(file, 0x02014b50) + 42] ^= 1;
        assertRefused(DAMAGED, file, "data");
    }

    @Test
    public void refusesMoreThanTheHeaderSays() throws Exception {
        // Zeros pack well, and the directory has a small size for them
        byte [] file = zip(ZipEntry.DEFLATED, "data", new byte[50 * MAX_SIZE]);
        int header = find(file, 0x02014b50);
        ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).putInt(header + 24, 10);
        assertRefused(TOO_LARGE, file, "data");
    }

    @Test
    public void refusesWhatItCannotRead() throws Exception {
        byte [] file = zip(ZipEntry.STORED, "data", bytes("data"));
        file[find(file, 0x02014b50) + 8] |= 1;
        assertRefused("The ZIP file is encrypted", file, "data");

        // Another method, e.g. LZMA
        file = zip(ZipEntry.STORED, "data", bytes("data"));
        file[find(file, 0x02014b50) + 10] = 14;
        assertRefused(DAMAGED, file, "data");

        // The marks of ZIP64
        file = zip(ZipEntry.STORED, "data", bytes("data"));
        ByteBuffer.wrap(file).putInt(find(file, 0x06054b50) + 16, -1);
        assertRefused("The ZIP file is too large", file, "data");
        file = zip(ZipEntry.STORED, "data", bytes("data"));
        ByteBuffer.wrap(file).putShort(find(file, 0x06054b50) + 10, (short) -1);
        assertRefused("The ZIP file is too large", file, "data");
    }

    @Test
    public void knowsAZipFileByItsStart() throws Exception {
        assertTrue(ZipEntryReader.isZip(zip(ZipEntry.STORED, "data", bytes("data"))));
        assertFalse(ZipEntryReader.isZip(bytes("PK")));
        assertFalse(ZipEntryReader.isZip(bytes("PKxx")));
        assertFalse(ZipEntryReader.isZip(bytes("<?xml version=\"1.0\"?>")));
    }
}
