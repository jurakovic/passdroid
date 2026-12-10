package com.kodholken.passdroid;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import android.annotation.SuppressLint;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

/**
 * The browsers whose web domain the autofill service trusts, each checked by
 * its package name and the SHA-256 fingerprint of its release signing
 * certificate. Any other app can claim any web domain, and a WebView's host
 * app reads what is filled into it, see PassdroidAutofillService.
 *
 * Copied from Google's list of privileged browsers for passkeys, without
 * the userdebug entries, on 2026-12-10:
 * https://www.gstatic.com/gpm-passkeys-privileged-apps/apps.json
 * A browser that isn't here, or whose certificate has changed, counts as an
 * app. Each package is also in the <queries> of AndroidManifest.xml, which
 * Android 11 and later need to let the app see it.
 */
public final class TrustedBrowsers {
    // Package name, release certificate SHA-256
    static final String [][] BROWSERS = {
        // Chrome
        { "com.android.chrome",
          "F0:FD:6C:5B:41:0F:25:CB:25:C3:B5:33:46:C8:97:2F:AE:30:F8:EE:74:11:DF:91:04:80:AD:6B:2D:60:DB:83" },
        // Firefox
        { "org.mozilla.firefox",
          "A7:8B:62:A5:16:5B:44:94:B2:FE:AD:9E:76:A2:80:D2:2D:93:7F:EE:62:51:AE:CE:59:94:46:B2:EA:31:9B:04" },
        // Firefox Focus
        { "org.mozilla.focus",
          "62:03:A4:73:BE:36:D6:4E:E3:7F:87:FA:50:0E:DB:C7:9E:AB:93:06:10:AB:9B:9F:A4:CA:7D:5C:1F:1B:4F:FC" },
        // Brave
        { "com.brave.browser",
          "9C:2D:B7:05:13:51:5F:DB:FB:BC:58:5B:3E:DF:3D:71:23:D4:DC:67:C9:4F:FD:30:63:61:C1:D7:9B:BF:18:AC" },
        // Edge
        { "com.microsoft.emmx",
          "01:E1:99:97:10:A8:2C:27:49:B4:D5:0C:44:5D:C8:5D:67:0B:61:36:08:9D:0A:76:6A:73:82:7C:82:A1:EA:C9" },
        // Samsung Internet
        { "com.sec.android.app.sbrowser",
          "34:DF:0E:7A:9F:1C:F1:89:2E:45:C0:56:B4:97:3C:D8:1C:CF:14:8A:40:50:D1:1A:EA:4A:C5:A6:5F:90:0A:42" },
        // Vivaldi
        { "com.vivaldi.browser",
          "E8:A7:85:44:65:5B:A8:C0:98:17:F7:32:76:8F:56:89:B1:66:2E:C4:B2:BC:5A:0B:C0:EC:13:8D:33:CA:3D:1E" },
        // DuckDuckGo
        { "com.duckduckgo.mobile.android",
          "BB:7B:B3:1C:57:3C:46:A1:DA:7F:C5:C5:28:A6:AC:F4:32:10:84:56:FE:EC:50:81:0C:7F:33:69:4E:B3:D2:D4" },
    };

    private TrustedBrowsers() {
    }

    /**
     * @return true if the package is one of the browsers and is signed with
     *         its certificate. False if Android doesn't let the app see the
     *         package.
     */
    public static boolean isTrusted(PackageManager pm, String packageName) {
        byte [] certificate = getFingerprint(packageName);
        if (certificate == null) {
            return false;
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                // Also takes a rotated signing key into account
                return pm.hasSigningCertificate(packageName, certificate,
                                                PackageManager.CERT_INPUT_SHA256);
            }
            return hasSignature(pm, packageName, certificate);
        } catch (PackageManager.NameNotFoundException ex) {
            return false;
        } catch (NoSuchAlgorithmException ex) {
            return false;
        }
    }

    /**
     * Android 8.x, which doesn't have hasSigningCertificate(): the package
     * must have a single signer, with the certificate.
     */
    @SuppressLint("PackageManagerGetSignatures")
    private static boolean hasSignature(PackageManager pm, String packageName,
                                        byte [] certificate)
            throws PackageManager.NameNotFoundException, NoSuchAlgorithmException {
        PackageInfo info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
        Signature [] signatures = info.signatures;
        if (signatures == null || signatures.length != 1) {
            return false;
        }

        byte [] fingerprint = MessageDigest.getInstance("SHA-256").
                              digest(signatures[0].toByteArray());
        return MessageDigest.isEqual(certificate, fingerprint);
    }

    /**
     * @return the certificate fingerprint of a browser, or null if the
     *         package isn't one of them.
     */
    static byte [] getFingerprint(String packageName) {
        for (String [] browser : BROWSERS) {
            if (browser[0].equals(packageName)) {
                return parseFingerprint(browser[1]);
            }
        }
        return null;
    }

    /**
     * @return the bytes of a fingerprint written as "F0:FD:...", or null if
     *         it isn't one.
     */
    static byte [] parseFingerprint(String fingerprint) {
        String [] parts = fingerprint.split(":", -1);
        byte [] bytes = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].matches("[0-9A-Fa-f]{2}")) {
                return null;
            }
            bytes[i] = (byte) Integer.parseInt(parts[i], 16);
        }
        return bytes;
    }
}
