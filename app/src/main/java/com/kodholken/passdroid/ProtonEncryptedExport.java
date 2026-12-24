package com.kodholken.passdroid;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

import org.bouncycastle.bcpg.ArmoredInputStream;
import org.bouncycastle.bcpg.BCPGInputStream;
import org.bouncycastle.bcpg.PacketTags;
import org.bouncycastle.bcpg.S2K;
import org.bouncycastle.bcpg.SymmetricKeyEncSessionPacket;
import org.bouncycastle.openpgp.PGPCompressedData;
import org.bouncycastle.openpgp.PGPEncryptedData;
import org.bouncycastle.openpgp.PGPEncryptedDataList;
import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.PGPLiteralData;
import org.bouncycastle.openpgp.PGPPBEEncryptedData;
import org.bouncycastle.openpgp.bc.BcPGPObjectFactory;
import org.bouncycastle.openpgp.operator.bc.BcPBEDataDecryptorFactory;
import org.bouncycastle.openpgp.operator.bc.BcPGPDigestCalculatorProvider;

/**
 * Proton Pass's export encrypted with PGP, an OpenPGP message that a password
 * opens. Its encrypted content is the JSON file of the export in the clear,
 * see ProtonPassImporter.
 */
final class ProtonEncryptedExport extends EncryptedExport {
    static final String START = "-----BEGIN PGP MESSAGE-----";

    private final byte [] data;

    /** @param data the contents of a file that starts with START. */
    ProtonEncryptedExport(byte [] data) throws FileImporterException {
        super("Proton Pass JSON");
        this.data = data;

        try {
            check();
        } catch (IOException ex) {
            throw damaged();
        } catch (RuntimeException ex) {
            // BouncyCastle throws some for damaged packets
            throw damaged();
        }
    }

    /**
     * Look at the packets in front of the encrypted data without decrypting
     * anything: open() derives the key with the settings of the first one for
     * a password.
     */
    private void check() throws IOException, FileImporterException {
        BCPGInputStream packets = new BCPGInputStream(
                new ArmoredInputStream(new ByteArrayInputStream(data)));
        S2K s2k = null;
        int tag = packets.nextPacketTag();
        while (tag == PacketTags.SYMMETRIC_KEY_ENC_SESSION ||
               tag == PacketTags.PUBLIC_KEY_ENC_SESSION || tag == PacketTags.MARKER) {
            Object packet = packets.readPacket();
            if (s2k == null && packet instanceof SymmetricKeyEncSessionPacket) {
                s2k = ((SymmetricKeyEncSessionPacket) packet).getS2K();
            }
            tag = packets.nextPacketTag();
        }

        if (tag != PacketTags.SYM_ENC_INTEGRITY_PRO && tag != PacketTags.AEAD_ENC_DATA &&
            tag != PacketTags.SYMMETRIC_KEY_ENC) {
            throw damaged();
        }
        if (s2k == null) {
            throw new FileImporterException("The file is not encrypted with a password");
        }
        if (tag == PacketTags.SYMMETRIC_KEY_ENC) {
            // An outdated kind of packet. Changes of it couldn't be told.
            throw new FileImporterException("The encryption of the file has no " +
                                            "protection against changes");
        }
        if (s2k.getType() == S2K.ARGON_2) {
            // At most 2^31 KiB, the most the format allows
            int exponent = s2k.getMemorySizeExponent();
            ForeignCrypto.checkArgon2(s2k.getPasses(),
                                      exponent <= 31 ? 1L << exponent : Long.MAX_VALUE,
                                      s2k.getParallelism());
        }
        // The others hash at most 62 MiB
    }

    @Override
    ThirdPartyImporter.Items open(String password) throws Exception {
        PGPPBEEncryptedData encrypted = findEncryptedData();
        InputStream decrypted;
        try {
            decrypted = encrypted.getDataStream(new BcPBEDataDecryptorFactory(
                    password.toCharArray(), new BcPGPDigestCalculatorProvider()));
        } catch (PGPException ex) {
            throw wrongPassword();
        } catch (RuntimeException ex) {
            // A wrong password gives a random session key, which may be for an
            // algorithm that refuses its length
            throw wrongPassword();
        }

        Object packet = new BcPGPObjectFactory(decrypted).nextObject();
        if (packet instanceof PGPCompressedData) {
            packet = new BcPGPObjectFactory(
                    ((PGPCompressedData) packet).getDataStream()).nextObject();
        }
        byte [] content = read(((PGPLiteralData) packet).getInputStream());

        // Changes show only at the end, so nothing is parsed before
        byte [] buffer = new byte[4096];
        while (decrypted.read(buffer) != -1) {
            continue;
        }
        if (!encrypted.isAEAD() && !encrypted.verify()) {
            throw damaged();
        }
        return ThirdPartyImporter.parse(content);
    }

    /** @return the encrypted data, for the first password. */
    private PGPPBEEncryptedData findEncryptedData() throws IOException, FileImporterException {
        BcPGPObjectFactory packets = new BcPGPObjectFactory(
                new ArmoredInputStream(new ByteArrayInputStream(data)));
        Object packet = packets.nextObject();
        while (packet != null && !(packet instanceof PGPEncryptedDataList)) {
            packet = packets.nextObject();
        }
        if (packet != null) {
            for (PGPEncryptedData encrypted : (PGPEncryptedDataList) packet) {
                if (encrypted instanceof PGPPBEEncryptedData) {
                    return (PGPPBEEncryptedData) encrypted;
                }
            }
        }
        throw damaged();
    }
}
