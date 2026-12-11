package com.kodholken.passdroid;

import java.util.List;
import java.util.Locale;

/**
 * Finds the login fields of a form that asks to be filled, see
 * PassdroidAutofillService. AutofillStructure reads the fields from the
 * view structure. Plain Java, so the unit tests cover it: the field ids are
 * kept as Objects, and the input types are the values of
 * android.text.InputType.
 */
public final class FieldClassifier {
    // android.text.InputType
    static final int TYPE_MASK_CLASS = 0x0000000f;
    static final int TYPE_MASK_VARIATION = 0x00000ff0;
    static final int TYPE_CLASS_TEXT = 0x00000001;
    static final int TYPE_CLASS_NUMBER = 0x00000002;
    static final int TYPE_TEXT_VARIATION_EMAIL_ADDRESS = 0x00000020;
    static final int TYPE_TEXT_VARIATION_PASSWORD = 0x00000080;
    static final int TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090;
    static final int TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS = 0x000000d0;
    static final int TYPE_TEXT_VARIATION_WEB_PASSWORD = 0x000000e0;
    static final int TYPE_NUMBER_VARIATION_PASSWORD = 0x00000010;

    /**
     * A text field of the form, in the order of the view structure.
     */
    public static final class Field {
        final Object id;            // The AutofillId
        final String [] hints;      // Autofill hints, or null
        final int inputType;
        final String htmlTag;       // null for a field that isn't on a web page
        final String htmlType;      // The type attribute, or null
        final String htmlAutocomplete;  // The autocomplete attribute, or null
        final String idEntry;       // The resource id entry, or the HTML id or name
        final String hint;          // The hint text, e.g. a placeholder
        final String webDomain;     // Of the field or its nearest ancestor, or null

        public Field(Object id, String [] hints, int inputType, String htmlTag,
                     String htmlType, String htmlAutocomplete, String idEntry,
                     String hint, String webDomain) {
            this.id = id;
            this.hints = hints;
            this.inputType = inputType;
            this.htmlTag = htmlTag;
            this.htmlType = htmlType;
            this.htmlAutocomplete = htmlAutocomplete;
            this.idEntry = idEntry;
            this.hint = hint;
            this.webDomain = webDomain;
        }
    }

    /**
     * The fields to fill. Either one may be null, but not both: a login
     * split over two pages asks for the login first, then the password.
     */
    public static final class LoginFields {
        public final Object usernameId;
        public final Object passwordId;
        // The login field takes an email: it gets the entry's email, else
        // its username. Any other login field gets the username, else the
        // email.
        public final boolean email;
        public final String webDomain;

        LoginFields(Object usernameId, Object passwordId, boolean email,
                    String webDomain) {
            this.usernameId = usernameId;
            this.passwordId = passwordId;
            this.email = email;
            this.webDomain = webDomain;
        }
    }

    private FieldClassifier() {
    }

    /**
     * @return the value of the login field: for an email field (see
     *         LoginFields.email) the entry's email, else its username; for
     *         any other its username, else its email. null if it has
     *         neither, or both are empty.
     */
    public static String loginValue(boolean email, String username,
                                    String emailAddress) {
        String first = email ? emailAddress : username;
        String second = email ? username : emailAddress;
        if (first != null && !first.isEmpty()) {
            return first;
        }
        return second != null && !second.isEmpty() ? second : null;
    }

    /**
     * @return the login fields, or null if the form has none, e.g. a lone
     *         search box.
     */
    public static LoginFields classify(List<Field> fields) {
        Field password = null;
        int passwordIndex = -1;
        for (int i = 0; i < fields.size(); i++) {
            if (isPassword(fields.get(i))) {
                password = fields.get(i);
                passwordIndex = i;
                break;
            }
        }

        Field login = null;
        if (password != null) {
            // The nearest field before the password that says it takes the
            // login, so that e.g. the email field of a newsletter above the
            // login form doesn't get it
            for (int i = passwordIndex - 1; i >= 0; i--) {
                if (saysLogin(fields.get(i))) {
                    login = fields.get(i);
                    break;
                }
            }
            // The last plain text field before the password
            if (login == null) {
                for (int i = passwordIndex - 1; i >= 0; i--) {
                    if (isPlainText(fields.get(i))) {
                        login = fields.get(i);
                        break;
                    }
                }
            }
            // The first field after the password that says it takes the
            // login
            if (login == null) {
                for (int i = passwordIndex + 1; i < fields.size(); i++) {
                    if (saysLogin(fields.get(i))) {
                        login = fields.get(i);
                        break;
                    }
                }
            }
        } else {
            // The first field that says it takes the login
            for (Field field : fields) {
                if (saysLogin(field)) {
                    login = field;
                    break;
                }
            }
        }
        // A field whose id or hint looks like one
        if (login == null) {
            for (Field field : fields) {
                if (field != password && !isPasswordLike(field) &&
                    !isSearch(field) &&
                    (containsLoginWord(field.idEntry) ||
                     containsLoginWord(field.hint))) {
                    login = field;
                    break;
                }
            }
        }

        if (password == null && login == null) {
            return null;
        }

        // Fields on two different sites, e.g. a password in a frame of
        // another one: only the password is filled, for its own site
        if (password != null && login != null &&
            !same(password.webDomain, login.webDomain)) {
            login = null;
        }

        return new LoginFields(login != null ? login.id : null,
                               password != null ? password.id : null,
                               login != null && isEmail(login),
                               password != null ? password.webDomain :
                                                  login.webDomain);
    }

    /**
     * A field for the current password. Not one for a new password, so that
     * sign-up and change-password forms keep the current password out of
     * the new one.
     */
    static boolean isPassword(Field field) {
        return isPasswordLike(field) && !isNewPassword(field);
    }

    private static boolean isPasswordLike(Field field) {
        if (hasHint(field, "password") || "password".equals(lower(field.htmlType))) {
            return true;
        }

        int inputClass = field.inputType & TYPE_MASK_CLASS;
        int variation = field.inputType & TYPE_MASK_VARIATION;
        if (inputClass == TYPE_CLASS_TEXT) {
            return variation == TYPE_TEXT_VARIATION_PASSWORD ||
                   variation == TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                   variation == TYPE_TEXT_VARIATION_WEB_PASSWORD;
        }
        return inputClass == TYPE_CLASS_NUMBER &&
               variation == TYPE_NUMBER_VARIATION_PASSWORD;
    }

    private static boolean isNewPassword(Field field) {
        return hasHint(field, "newPassword") ||
               hasToken(field.htmlAutocomplete, "new-password");
    }

    /**
     * A field that says it takes the login, see isLogin(), and is neither a
     * password field nor a search box.
     */
    private static boolean saysLogin(Field field) {
        return !isPasswordLike(field) && !isSearch(field) && isLogin(field);
    }

    /**
     * A field that says it takes the login: by its autofill hints, its
     * autocomplete attribute or its type.
     */
    private static boolean isLogin(Field field) {
        return hasHint(field, "username") ||
               hasToken(field.htmlAutocomplete, "username") ||
               isEmailByType(field);
    }

    private static boolean isEmailByType(Field field) {
        int variation = field.inputType & TYPE_MASK_VARIATION;
        return hasHint(field, "emailAddress") ||
               hasToken(field.htmlAutocomplete, "email") ||
               "email".equals(lower(field.htmlType)) ||
               ((field.inputType & TYPE_MASK_CLASS) == TYPE_CLASS_TEXT &&
                (variation == TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                 variation == TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS));
    }

    /**
     * A login field that takes an email: by its hints, autocomplete
     * attribute or type, or an id or hint with "mail" in it.
     */
    private static boolean isEmail(Field field) {
        if (isEmailByType(field)) {
            return true;
        }
        if (isLogin(field)) {
            // E.g. the hint "username"
            return false;
        }
        return contains(field.idEntry, "mail") || contains(field.hint, "mail");
    }

    /**
     * A text field that could hold a login: on a web page an input of type
     * text, email or tel, or one without a type; elsewhere a text field that
     * isn't for a password, or one without an input type.
     */
    private static boolean isPlainText(Field field) {
        if (isPasswordLike(field) || isSearch(field)) {
            return false;
        }

        if (field.htmlTag != null) {
            String type = lower(field.htmlType);
            return type == null || type.isEmpty() || type.equals("text") ||
                   type.equals("email") || type.equals("tel");
        }

        int inputClass = field.inputType & TYPE_MASK_CLASS;
        return field.inputType == 0 || inputClass == TYPE_CLASS_TEXT;
    }

    /**
     * A search box, e.g. "Search mail", which is never a login field: an HTML
     * input of type search, or a field with a word that starts with "search"
     * in its id entry or hint (searchQuery, site_search, not researcher_id),
     * unless its autofill hints or autocomplete attribute say that it takes
     * the login.
     */
    private static boolean isSearch(Field field) {
        if ("search".equals(lower(field.htmlType))) {
            return true;
        }
        return (hasWordStart(field.idEntry, "search") ||
                hasWordStart(field.hint, "search")) &&
               !isLoginByHint(field);
    }

    /**
     * A field whose autofill hints or autocomplete attribute, which are
     * there for autofill, say that it takes the login. Unlike its type, which
     * a search for an email can have too.
     */
    private static boolean isLoginByHint(Field field) {
        return hasHint(field, "username") || hasHint(field, "emailAddress") ||
               hasToken(field.htmlAutocomplete, "username") ||
               hasToken(field.htmlAutocomplete, "email");
    }

    /**
     * @return true if a word of the value starts with the word, ignoring
     *         case. A word starts at the start of the value, after a
     *         character that isn't a letter, or at a capital letter after a
     *         small one (camelCase).
     */
    static boolean hasWordStart(String value, String word) {
        if (value == null) {
            return false;
        }
        for (int i = 0; i + word.length() <= value.length(); i++) {
            if (value.regionMatches(true, i, word, 0, word.length()) &&
                isWordStart(value, i)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWordStart(String value, int index) {
        if (index == 0) {
            return true;
        }
        char before = value.charAt(index - 1);
        return !Character.isLetter(before) ||
               (Character.isLowerCase(before) &&
                Character.isUpperCase(value.charAt(index)));
    }

    private static boolean containsLoginWord(String value) {
        return contains(value, "user") || contains(value, "login") ||
               contains(value, "mail");
    }

    private static boolean hasHint(Field field, String hint) {
        if (field.hints == null) {
            return false;
        }
        for (String value : field.hints) {
            if (value != null && value.trim().equalsIgnoreCase(hint)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return true if a space separated attribute, e.g. autocomplete="section-a
     *         current-password", has a token.
     */
    private static boolean hasToken(String attribute, String token) {
        String value = lower(attribute);
        if (value == null) {
            return false;
        }
        for (String part : value.trim().split("\\s+")) {
            if (part.equals(token)) {
                return true;
            }
        }
        return false;
    }

    private static boolean contains(String value, String word) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(word);
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static String lower(String value) {
        return value != null ? value.toLowerCase(Locale.ROOT) : null;
    }
}
