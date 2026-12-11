package com.kodholken.passdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

import com.kodholken.passdroid.FieldClassifier.Field;
import com.kodholken.passdroid.FieldClassifier.LoginFields;

public class FieldClassifierTest {
    private static final int TEXT = FieldClassifier.TYPE_CLASS_TEXT;
    private static final int TEXT_PASSWORD =
            TEXT | FieldClassifier.TYPE_TEXT_VARIATION_PASSWORD;
    private static final int TEXT_EMAIL =
            TEXT | FieldClassifier.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;

    /** A field of a native screen. */
    private static Field nativeField(String id, int inputType, String idEntry,
                                     String hint, String ... hints) {
        return new Field(id, hints.length > 0 ? hints : null, inputType, null,
                         null, null, idEntry, hint, null);
    }

    /** A field of a web page, described by its HTML alone. */
    private static Field webField(String id, String type, String autocomplete,
                                  String name, String domain) {
        return new Field(id, null, 0, "input", type, autocomplete, name, null,
                         domain);
    }

    private static LoginFields classify(Field ... fields) {
        return FieldClassifier.classify(new ArrayList<Field>(Arrays.asList(fields)));
    }

    @Test
    public void nativeLoginForm() {
        LoginFields login = classify(
                nativeField("title", TEXT, "title", null),
                nativeField("user", TEXT, "username_input", "Username", "username"),
                nativeField("pass", TEXT_PASSWORD, "password_input", "Password"));
        assertEquals("user", login.usernameId);
        assertEquals("pass", login.passwordId);
        assertFalse(login.email);
        assertNull(login.webDomain);
    }

    @Test
    public void passwordByItsHintOrInputType() {
        assertEquals("p", classify(nativeField("p", TEXT, null, null, "password")).passwordId);
        assertEquals("p", classify(nativeField("p", TEXT |
                FieldClassifier.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, null, null)).passwordId);
        assertEquals("p", classify(nativeField("p", TEXT |
                FieldClassifier.TYPE_TEXT_VARIATION_WEB_PASSWORD, null, null)).passwordId);
        assertEquals("p", classify(nativeField("p", FieldClassifier.TYPE_CLASS_NUMBER |
                FieldClassifier.TYPE_NUMBER_VARIATION_PASSWORD, null, null)).passwordId);
        assertEquals("p", classify(nativeField("p", TEXT, null, null, "Password")).passwordId);
    }

    @Test
    public void theFirstPasswordField() {
        LoginFields login = classify(
                nativeField("p1", TEXT_PASSWORD, null, null),
                nativeField("p2", TEXT_PASSWORD, null, null));
        assertEquals("p1", login.passwordId);
        assertNull(login.usernameId);
    }

    @Test
    public void webFormByHtmlInfoOnly() {
        LoginFields login = classify(
                webField("q", "search", null, "q", "example.com"),
                webField("user", "text", null, "login_name", "example.com"),
                webField("pass", "password", null, "pw", "example.com"));
        assertEquals("user", login.usernameId);
        assertEquals("pass", login.passwordId);
        assertFalse(login.email);
        assertEquals("example.com", login.webDomain);
    }

    @Test
    public void webFormByAutocomplete() {
        LoginFields login = classify(
                webField("other", "text", null, null, "example.com"),
                webField("user", "text", "section-login username", null, "example.com"),
                webField("pass", "password", "current-password", null, "example.com"));
        assertEquals("user", login.usernameId);
        assertEquals("pass", login.passwordId);
        assertFalse(login.email);
    }

    @Test
    public void emailFieldsTakeTheEmail() {
        assertTrue(classify(nativeField("e", TEXT, null, null, "emailAddress")).email);
        assertTrue(classify(nativeField("e", TEXT_EMAIL, null, null)).email);
        assertTrue(classify(nativeField("e", TEXT |
                FieldClassifier.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, null, null)).email);
        assertTrue(classify(webField("e", "email", null, null, "example.com")).email);
        assertTrue(classify(webField("e", "text", "email", null, "example.com")).email);

        LoginFields login = classify(
                webField("e", "email", null, null, "example.com"),
                webField("p", "password", null, null, "example.com"));
        assertEquals("e", login.usernameId);
        assertTrue(login.email);
    }

    @Test
    public void theValueOfTheLoginField() {
        // An email field takes the email, else the username
        assertEquals("alice@example.com",
                     FieldClassifier.loginValue(true, "alice", "alice@example.com"));
        assertEquals("alice", FieldClassifier.loginValue(true, "alice", null));
        assertEquals("alice", FieldClassifier.loginValue(true, "alice", ""));

        // Any other the username, else the email
        assertEquals("alice",
                     FieldClassifier.loginValue(false, "alice", "alice@example.com"));
        assertEquals("alice@example.com",
                     FieldClassifier.loginValue(false, null, "alice@example.com"));
        assertEquals("alice@example.com",
                     FieldClassifier.loginValue(false, "", "alice@example.com"));

        // Neither
        assertNull(FieldClassifier.loginValue(true, null, null));
        assertNull(FieldClassifier.loginValue(true, "", ""));
        assertNull(FieldClassifier.loginValue(false, null, null));
        assertNull(FieldClassifier.loginValue(false, "", ""));
    }

    @Test
    public void aUsernameFieldIsNoEmailField() {
        LoginFields login = classify(
                nativeField("u", TEXT, "email_or_username", null, "username"),
                nativeField("p", TEXT_PASSWORD, null, null));
        assertEquals("u", login.usernameId);
        assertFalse(login.email);
    }

    @Test
    public void aPasswordPageAlone() {
        LoginFields login = classify(
                webField("p", "password", "current-password", null, "accounts.example.com"));
        assertNull(login.usernameId);
        assertEquals("p", login.passwordId);
        assertEquals("accounts.example.com", login.webDomain);
    }

    @Test
    public void aLoginPageAlone() {
        LoginFields login = classify(
                webField("e", "email", "username", "identifier", "accounts.example.com"),
                webField("next", "submit", null, null, "accounts.example.com"));
        assertEquals("e", login.usernameId);
        assertNull(login.passwordId);
        assertTrue(login.email);
        assertEquals("accounts.example.com", login.webDomain);
    }

    @Test
    public void aNewPasswordIsSkipped() {
        LoginFields login = classify(
                webField("user", "text", "username", null, "example.com"),
                webField("old", "password", "current-password", null, "example.com"),
                webField("new", "password", "new-password", null, "example.com"),
                webField("again", "password", "new-password", null, "example.com"));
        assertEquals("old", login.passwordId);

        // A sign-up form: only the login
        login = classify(
                webField("email", "email", null, null, "example.com"),
                webField("new", "password", "new-password", null, "example.com"));
        assertEquals("email", login.usernameId);
        assertNull(login.passwordId);

        login = classify(nativeField("new", TEXT_PASSWORD, null, null, "newPassword"));
        assertNull(login);
    }

    @Test
    public void theTextFieldBeforeThePassword() {
        LoginFields login = classify(
                nativeField("a", TEXT, "first", null),
                nativeField("b", TEXT, "second", null),
                nativeField("p", TEXT_PASSWORD, null, null),
                nativeField("c", TEXT, "third", null));
        assertEquals("b", login.usernameId);
        assertEquals("p", login.passwordId);
        assertFalse(login.email);

        // Not a search box, nor another password field
        login = classify(
                nativeField("a", TEXT, "name", null),
                nativeField("s", TEXT, "search_box", null),
                nativeField("p", TEXT_PASSWORD, null, null));
        assertEquals("a", login.usernameId);
    }

    @Test
    public void theNearestLoginFieldBeforeThePassword() {
        // Not the email field of a newsletter above the login form
        LoginFields login = classify(
                webField("news", "email", null, "newsletter", "example.com"),
                webField("user", "text", "username", "login", "example.com"),
                webField("pass", "password", null, "pw", "example.com"));
        assertEquals("user", login.usernameId);
        assertFalse(login.email);

        login = classify(
                webField("news", "email", "email", "newsletter", "example.com"),
                webField("e", "email", null, "email", "example.com"),
                webField("pass", "password", null, "pw", "example.com"));
        assertEquals("e", login.usernameId);
        assertTrue(login.email);

        login = classify(
                nativeField("news", TEXT_EMAIL, "newsletter_email", "Your email"),
                nativeField("user", TEXT, "login_input", null, "username"),
                nativeField("code", TEXT, "captcha", null),
                nativeField("pass", TEXT_PASSWORD, null, null));
        assertEquals("user", login.usernameId);
        assertFalse(login.email);
    }

    @Test
    public void aLoginFieldAfterThePassword() {
        // The text field before the password comes first, e.g. with the email
        // field of a newsletter below the login form
        LoginFields login = classify(
                webField("user", "text", null, "login_name", "example.com"),
                webField("pass", "password", null, "pw", "example.com"),
                webField("news", "email", null, "newsletter", "example.com"));
        assertEquals("user", login.usernameId);
        assertFalse(login.email);

        // With no field before the password, the first one after it
        login = classify(
                nativeField("pass", TEXT_PASSWORD, null, null),
                nativeField("user", TEXT, null, null, "username"),
                nativeField("e", TEXT_EMAIL, null, null));
        assertEquals("user", login.usernameId);
        assertEquals("pass", login.passwordId);
        assertFalse(login.email);
    }

    @Test
    public void withoutAPasswordTheFirstLoginField() {
        LoginFields login = classify(
                webField("a", "email", null, null, "example.com"),
                webField("b", "text", "username", null, "example.com"));
        assertEquals("a", login.usernameId);
        assertNull(login.passwordId);
        assertTrue(login.email);
    }

    @Test
    public void anIdOrHintLikeALogin() {
        LoginFields login = classify(nativeField("u", TEXT, "user_name", null));
        assertEquals("u", login.usernameId);
        assertNull(login.passwordId);
        assertFalse(login.email);

        login = classify(nativeField("l", TEXT, null, "Login"));
        assertEquals("l", login.usernameId);
        assertFalse(login.email);

        login = classify(nativeField("m", TEXT, null, "Email or phone"));
        assertEquals("m", login.usernameId);
        assertTrue(login.email);

        login = classify(webField("m", "text", null, "Email", "example.com"));
        assertEquals("m", login.usernameId);
        assertTrue(login.email);
    }

    @Test
    public void aSearchBoxAloneMatchesNothing() {
        assertNull(classify(nativeField("s", TEXT, "search", "Search")));
        assertNull(classify(nativeField("s", TEXT, "search_src_text", "Search mail")));
        assertNull(classify(webField("s", "search", null, "user", "example.com")));
        assertNull(classify(nativeField("n", TEXT, "note", "Note")));

        // Also one whose type says it takes an email, and an HTML search
        // input whatever its autocomplete says
        assertNull(classify(nativeField("s", TEXT_EMAIL, "search_src_text",
                                        "Search by email")));
        assertNull(classify(webField("s", "search", "email", null, "example.com")));
        assertNull(classify(webField("s", "search", "username", null, "example.com")));
    }

    @Test
    public void searchOnlyAtTheStartOfAWord() {
        assertNull(classify(nativeField("s", TEXT, "searchQuery", null)));
        assertNull(classify(nativeField("s", TEXT, "site_search", null)));
        assertNull(classify(nativeField("s", TEXT, "siteSearch", null)));
        assertNull(classify(nativeField("s", TEXT, "SEARCH_USERS", null)));
        assertNull(classify(nativeField("q", TEXT, "q", "Search")));
        assertNull(classify(webField("s", "text", null, "site-search-user", "example.com")));

        // Not research
        LoginFields login = classify(
                nativeField("r", TEXT, "researcher_id", null),
                nativeField("p", TEXT_PASSWORD, null, null));
        assertEquals("r", login.usernameId);
        login = classify(
                webField("r", "text", null, "researcher_id", "example.com"),
                webField("p", "password", null, null, "example.com"));
        assertEquals("r", login.usernameId);
        login = classify(nativeField("u", TEXT, "research_user", "Researcher login"));
        assertEquals("u", login.usernameId);
    }

    @Test
    public void aLoginHintOutweighsTheWordSearch() {
        LoginFields login = classify(
                nativeField("u", TEXT, "search_username", null, "username"));
        assertEquals("u", login.usernameId);
        assertFalse(login.email);

        login = classify(
                nativeField("u", TEXT, "user_search", "Search", "username"),
                nativeField("p", TEXT_PASSWORD, null, null));
        assertEquals("u", login.usernameId);
        assertEquals("p", login.passwordId);

        login = classify(webField("u", "text", "username", "search_user", "example.com"));
        assertEquals("u", login.usernameId);

        login = classify(nativeField("e", TEXT, "search", null, "emailAddress"));
        assertEquals("e", login.usernameId);
        assertTrue(login.email);

        login = classify(webField("e", "text", "email", "searchEmail", "example.com"));
        assertEquals("e", login.usernameId);
        assertTrue(login.email);
    }

    @Test
    public void wordStarts() {
        assertTrue(FieldClassifier.hasWordStart("search", "search"));
        assertTrue(FieldClassifier.hasWordStart("Search mail", "search"));
        assertTrue(FieldClassifier.hasWordStart("site_search", "search"));
        assertTrue(FieldClassifier.hasWordStart("site-search", "search"));
        assertTrue(FieldClassifier.hasWordStart("2search", "search"));
        assertTrue(FieldClassifier.hasWordStart("siteSearch", "search"));
        assertTrue(FieldClassifier.hasWordStart("research search", "search"));
        assertFalse(FieldClassifier.hasWordStart("research", "search"));
        assertFalse(FieldClassifier.hasWordStart("RESEARCH", "search"));
        assertFalse(FieldClassifier.hasWordStart("sear", "search"));
        assertFalse(FieldClassifier.hasWordStart("", "search"));
        assertFalse(FieldClassifier.hasWordStart(null, "search"));
    }

    @Test
    public void noFields() {
        assertNull(classify());
    }

    @Test
    public void theWebDomainOfTheFields() {
        LoginFields login = classify(
                webField("u", "text", "username", null, "login.example.com"),
                webField("p", "password", null, null, "login.example.com"));
        assertEquals("login.example.com", login.webDomain);
        assertEquals("u", login.usernameId);
    }

    @Test
    public void fieldsOnTwoSitesFillOnlyThePassword() {
        LoginFields login = classify(
                webField("u", "text", "username", null, "example.com"),
                webField("p", "password", null, null, "evil.example"));
        assertNull(login.usernameId);
        assertEquals("p", login.passwordId);
        assertEquals("evil.example", login.webDomain);

        login = classify(
                nativeField("u", TEXT, null, null, "username"),
                webField("p", "password", null, null, "example.com"));
        assertNull(login.usernameId);
        assertEquals("example.com", login.webDomain);
    }

    @Test
    public void theIdsAreKeptAsTheyAre() {
        Object id = new Object();
        List<Field> fields = new ArrayList<Field>();
        fields.add(new Field(id, null, TEXT_PASSWORD, null, null, null, null,
                             null, null));
        assertSame(id, FieldClassifier.classify(fields).passwordId);
    }
}
