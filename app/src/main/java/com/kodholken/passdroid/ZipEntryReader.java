package com.kodholken.passdroid;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Reads single entries of a ZIP file into memory, found through the central
 * directory at its end, without reading the others.
 *
 * ZipInputStream would read all entries before the one wanted, which may be
 * large, and refuses stored entries that have their size after the data, which
 * some programs write. ZipFile reads only files with a path, and a document
 * picked by the user has none; a copy of it would put what it holds on the
 * storage once more.
 */
final class ZipEntryReader {
    // The signatures the records start with, read as little endian
    private static final int LOCAL_HEADER = 0x04034b50;
    private static final int CENTRAL_HEADER = 0x02014b50;
    private static final int END_RECORD = 0x06054b50;

    // The lengths of the records without the names, extra fields and comments
    private static final int LOCAL_HEADER_LENGTH = 30;
    private static final int CENTRAL_HEADER_LENGTH = 46;
    private static final int END_RECORD_LENGTH = 22;
    private static final int MAX_COMMENT_LENGTH = 0xffff;

    private static final int FLAG_ENCRYPTED = 1;
    private static final int STORED = 0;
    private static final int DEFLATED = 8;

    private final SeekableByteChannel zip;
    // The headers in the central directory by the names of their entries
    private final Map<String, ByteBuffer> headers = new HashMap<String, ByteBuffer>();

    /**
     * @param zip the file; the caller closes it.
     * @throws IOException if it can't be read or isn't a complete ZIP file.
     */
    ZipEntryReader(SeekableByteChannel zip) throws IOException {
        this.zip = zip;

        ByteBuffer end = findEndRecord();
        int count = end.getShort(10) & 0xffff;
        long position = end.getInt(16) & 0xffffffffL;
        if (count == 0xffff || position == 0xffffffffL) {
            // The real values are in the records of ZIP64, for files over
            // 4 GB or with more entries
            throw new IOException("The ZIP file is too large");
        }

        for (int i = 0; i < count; i++) {
            ByteBuffer header = read(position, CENTRAL_HEADER_LENGTH);
            if (header.getInt(0) != CENTRAL_HEADER) {
                throw damaged();
            }

            int nameLength = header.getShort(28) & 0xffff;
            byte [] name = read(position + CENTRAL_HEADER_LENGTH, nameLength).array();
            headers.put(new String(name, StandardCharsets.UTF_8), header);

            position += CENTRAL_HEADER_LENGTH + nameLength +
                        (header.getShort(30) & 0xffff) +  // Extra fields
                        (header.getShort(32) & 0xffff);   // Comment
        }
    }

    /**
     * @return whether the file starts like a ZIP file with entries.
     */
    static boolean isZip(byte [] start) {
        return start.length >= 4 && start[0] == 'P' && start[1] == 'K' &&
               start[2] == 3 && start[3] == 4;
    }

    boolean contains(String name) {
        return headers.containsKey(name);
    }

    /**
     * @param maxSize the largest size of the unpacked content in bytes.
     * @return the unpacked content of an entry, or null if there is no entry
     *         of that name.
     * @throws IOException if the entry is larger, can't be read or is
     *         damaged.
     */
    byte [] read(String name, int maxSize) throws IOException {
        ByteBuffer header = headers.get(name);
        if (header == null) {
            return null;
        }

        if ((header.getShort(8) & FLAG_ENCRYPTED) != 0) {
            throw new IOException("The ZIP file is encrypted");
        }
        int method = header.getShort(10) & 0xffff;
        int crc = header.getInt(16);
        // From the central directory: in the local header they may be 0, with
        // the real ones after the data
        long packedSize = header.getInt(20) & 0xffffffffL;
        long size = header.getInt(24) & 0xffffffffL;
        long position = header.getInt(42) & 0xffffffffL;
        if (size > maxSize) {
            throw tooLarge();
        }

        ByteBuffer local = read(position, LOCAL_HEADER_LENGTH);
        if (local.getInt(0) != LOCAL_HEADER) {
            throw damaged();
        }
        position += LOCAL_HEADER_LENGTH + (local.getShort(26) & 0xffff) +
                    (local.getShort(28) & 0xffff);

        byte [] content;
        if (method == STORED && packedSize == size) {
            content = read(position, (int) size).array();
        } else if (method == DEFLATED) {
            content = inflate(position, packedSize, maxSize);
        } else {
            throw damaged();
        }

        CRC32 actual = new CRC32();
        actual.update(content, 0, content.length);
        if ((int) actual.getValue() != crc) {
            throw damaged();
        }
        return content;
    }

    /**
     * Unpack data, at most maxSize bytes whatever size the header gives.
     */
    private byte [] inflate(long position, long packedSize, int maxSize) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte [] buffer = new byte[8192];
        long left = packedSize;

        // Without the header and the checksum of zlib, which ZIP files lack
        Inflater inflater = new Inflater(true);
        try {
            while (!inflater.finished()) {
                int unpacked = inflater.inflate(buffer);
                if (output.size() + unpacked > maxSize) {
                    throw tooLarge();
                }
                output.write(buffer, 0, unpacked);

                if (unpacked == 0 && !inflater.finished()) {
                    if (!inflater.needsInput() || left < 0) {
                        throw damaged();
                    } else if (left == 0) {
                        // One extra byte, as Inflater asks for without the
                        // header of zlib
                        inflater.setInput(new byte[1]);
                        left = -1;
                    } else {
                        int length = (int) Math.min(left, 8192);
                        inflater.setInput(read(position, length).array());
                        position += length;
                        left -= length;
                    }
                }
            }
        } catch (DataFormatException ex) {
            throw damaged();
        } finally {
            inflater.end();
        }
        return output.toByteArray();
    }

    /**
     * Find the record that ends the file. Only a comment can follow it, whose
     * length it has.
     */
    private ByteBuffer findEndRecord() throws IOException {
        long size = zip.size();
        int length = (int) Math.min(size, END_RECORD_LENGTH + MAX_COMMENT_LENGTH);
        ByteBuffer tail = read(size - length, length);
        for (int i = length - END_RECORD_LENGTH; i >= 0; i--) {
            if (tail.getInt(i) == END_RECORD &&
                i + END_RECORD_LENGTH + (tail.getShort(i + 20) & 0xffff) == length) {
                return ByteBuffer.wrap(tail.array(), i, END_RECORD_LENGTH).slice().
                        order(ByteOrder.LITTLE_ENDIAN);
            }
        }
        throw damaged();
    }

    /**
     * @return the bytes at a position, little endian, to read with the
     *         methods that take an index: the buffer isn't rewound, since
     *         older Android versions lack the rewind() a current SDK compiles
     *         to.
     */
    private ByteBuffer read(long position, int length) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        zip.position(position);
        while (buffer.hasRemaining()) {
            if (zip.read(buffer) < 0) {
                throw damaged();
            }
        }
        return buffer;
    }

    private static IOException damaged() {
        return new IOException("The ZIP file is damaged or incomplete");
    }

    private static IOException tooLarge() {
        return new IOException("The file is too large");
    }
}
