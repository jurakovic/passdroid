package com.kodholken.passdroid;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Matches the URL of an entry with the web domain of a page that asks for a
 * login, see PassdroidAutofillService. Plain Java, so the unit tests cover
 * it.
 */
public final class UrlMatch {
    // A scheme, e.g. "https:" or "mailto:", but not a host followed by a
    // port, e.g. "example.com:8443". Entries often hold only the host, e.g.
    // "github.com", which has none.
    private static final Pattern SCHEME =
            Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:(?![0-9]+([/?#]|$))");

    private UrlMatch() {
    }

    /**
     * @return the host of a URL or a web domain, lowercased, without a
     *         trailing dot or a leading "www.", or null if it has none. A
     *         value without a scheme is read as https.
     */
    public static String host(String url) {
        if (url == null) {
            return null;
        }

        String value = url.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (!SCHEME.matcher(value).find()) {
            value = "https://" + value;
        }

        String host;
        try {
            host = new URI(value).getHost();
        } catch (URISyntaxException ex) {
            return null;
        }
        if (host == null) {
            return null;
        }

        // Without the default locale, in which e.g. a Turkish "I" doesn't
        // lower-case to "i"
        host = host.toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.startsWith("www.")) {
            host = host.substring(4);
        }
        return host.isEmpty() ? null : host;
    }

    /**
     * @return true if the host of an entry's URL is the host of the web
     *         domain or a parent of it: "example.com" matches
     *         "login.example.com", but not "evilexample.com" or
     *         "example.com.evil.net". A host of one label, e.g. "localhost",
     *         only matches itself.
     */
    public static boolean matches(String entryUrl, String webDomain) {
        String entryHost = host(entryUrl);
        String domainHost = host(webDomain);
        if (entryHost == null || domainHost == null) {
            return false;
        }

        return domainHost.equals(entryHost) ||
               (entryHost.indexOf('.') >= 0 &&
                domainHost.endsWith("." + entryHost));
    }
}
