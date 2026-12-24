package com.kodholken.passdroid;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * An export of another app that is encrypted with a password of its own. The
 * constructor of each format reads what the file has in the clear and refuses
 * settings of the key derivation that would take too much memory or time, see
 * ForeignCrypto, before anyone enters a password.
 *
 * As those of ThirdPartyImporter, an error never holds text of the file nor a
 * cause that may.
 */
abstract class EncryptedExport {
    /** The name of the format, to show to the user */
    final String format;

    EncryptedExport(String format) {
        this.format = format;
    }

    /**
     * @return whether the file may need something else than the password, a
     *         key file or a hardware key, which can't be used here. The file
     *         doesn't tell, and without it any password is wrong.
     */
    boolean mayNeedKeyFile() {
        return false;
    }

    /**
     * Decrypt the file and read its content. Any exception but a
     * FileImporterException means that the file is damaged.
     *
     * @throws FileImporterException if the password is wrong, see
     *         wrongPassword(), or the content can't be imported.
     */
    abstract ThirdPartyImporter.Items open(String password) throws Exception;

    /**
     * Decrypt the file and read its content. This is slow and should not be
     * called on the UI thread.
     *
     * @throws FileImporterException if the password is wrong or the file can't
     *         be imported.
     */
    final ThirdPartyImporter.Items decrypt(String password) throws FileImporterException {
        try {
            return open(password);
        } catch (FileImporterException ex) {
            throw ex;
        } catch (OutOfMemoryError ex) {
            throw new FileImporterException("Not enough memory to decrypt the file");
        } catch (Exception ex) {
            // Without the exception, which may hold text of the file. Thrown
            // on, a RuntimeException would end as a wrong password.
            throw damaged();
        }
    }

    /**
     * Read what a file unpacks to, at most as much as a file may have in the
     * clear.
     */
    static byte [] read(InputStream input) throws IOException, FileImporterException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte [] buffer = new byte[8192];
        int nread;
        while ((nread = input.read(buffer)) != -1) {
            if (output.size() + nread > FileImporter.MAX_FILE_SIZE) {
                throw new FileImporterException("The file is too large");
            }
            output.write(buffer, 0, nread);
        }
        return output.toByteArray();
    }

    static FileImporterException wrongPassword() {
        return FileImporterException.wrongKey("Wrong password");
    }

    static FileImporterException damaged() {
        return new FileImporterException("The file is damaged");
    }
}
