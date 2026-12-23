package com.kodholken.passdroid;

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

    static FileImporterException wrongPassword() {
        return FileImporterException.wrongKey("Wrong password");
    }

    static FileImporterException damaged() {
        return new FileImporterException("The file is damaged");
    }
}
