package com.persiangulfwiki.core.security;

import tools.jackson.databind.ObjectMapper;

import com.persiangulfwiki.core.BrowserCookieJar;
import com.persiangulfwiki.core.CsrfTestSupport;
import com.persiangulfwiki.core.TestcontainersConfiguration;
import com.persiangulfwiki.core.auth.dto.LoginRequest;
import com.persiangulfwiki.core.auth.dto.RegisterRequest;
import com.persiangulfwiki.core.config.SupportedLocales;
import com.persiangulfwiki.core.emailverification.dto.VerifyEmailRequest;
import com.persiangulfwiki.core.password.dto.ForgotPasswordRequest;
import com.persiangulfwiki.core.password.dto.ResetPasswordRequest;
import com.persiangulfwiki.core.user.entity.User;
import com.persiangulfwiki.core.user.repository.UserRepository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.persiangulfwiki.core.BrowserCookieJar.XSRF_COOKIE;
import static com.persiangulfwiki.core.BrowserCookieJar.XSRF_HEADER;
import static com.persiangulfwiki.core.CsrfTestSupport.xsrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// The CSRF token's lifecycle as a browser sees it. Every request here goes through a
// BrowserCookieJar, so a response that deletes or replaces XSRF-TOKEN takes effect on the next
// request, the way it does for the frontend. The token must survive every ordinary request and
// be replaced, never deleted, only where the identity changes; every CSRF rejection must be a
// translated error object with code CSRF_TOKEN_INVALID.
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class CsrfTokenLifecycleFlowIntegrationTests {

    private static final String PASSWORD = "Correct-Horse1!";
    private static final String PROFILE = "/api/users/me/profile";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private MessageSource messageSource;

    // --- The reported bug ---

    // Failed on master: PUT 200, then PUT 403, because the first response deleted XSRF-TOKEN.
    @Test
    void twoProfileUpdatesInARowBothSucceed() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUserEmail());

        updateProfile(browser, "First Name").andExpect(status().isOk());
        updateProfile(browser, "Second Name").andExpect(status().isOk());

        browser.perform(get("/api/users/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fullName").value("Second Name"));
    }

    @Test
    void tenWritesInARowAllSucceedAndEachPersists() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUserEmail());

        for (int i = 1; i <= 10; i++) {
            updateProfile(browser, "Name " + i).andExpect(status().isOk());
            browser.perform(get("/api/users/me"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.fullName").value("Name " + i));
            assertThat(browser.get(XSRF_COOKIE)).isNotBlank();
        }
    }

    // --- Ordinary requests leave the cookie alone ---

    @Test
    void authenticatedReadSendsNoXsrfCookie() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUserEmail());
        String before = browser.get(XSRF_COOKIE);

        MvcResult result = browser.perform(get("/api/users/me")).andExpect(status().isOk()).andReturn();

        assertThat(BrowserCookieJar.setCookieHeaders(result, XSRF_COOKIE)).isEmpty();
        assertThat(browser.get(XSRF_COOKIE)).isEqualTo(before);
    }

    @Test
    void authenticatedWriteSendsNoXsrfCookie() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUserEmail());
        String before = browser.get(XSRF_COOKIE);

        MvcResult result = updateProfile(browser, "Unchanged Token").andExpect(status().isOk()).andReturn();

        assertThat(BrowserCookieJar.setCookieHeaders(result, XSRF_COOKIE)).isEmpty();
        assertThat(browser.get(XSRF_COOKIE)).isEqualTo(before);
    }

    @Test
    void refreshBetweenTwoWritesLeavesTheTokenUsable() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUserEmail());

        updateProfile(browser, "Before Refresh").andExpect(status().isOk());
        MvcResult refresh = browser.perform(post("/api/auth/refresh")).andExpect(status().isOk()).andReturn();
        updateProfile(browser, "After Refresh").andExpect(status().isOk());

        assertThat(BrowserCookieJar.setCookieHeaders(refresh, XSRF_COOKIE)).isEmpty();
        browser.perform(get("/api/users/me"))
                .andExpect(jsonPath("$.data.fullName").value("After Refresh"));
    }

    // --- Identity changes replace the token ---

    @Test
    void registerSetsANewTokenThatTheNextWriteAccepts() throws Exception {
        BrowserCookieJar browser = new BrowserCookieJar(mockMvc);
        browser.perform(get("/api/auth/csrf")).andExpect(status().isNoContent());
        String before = browser.get(XSRF_COOKIE);
        String slug = UUID.randomUUID().toString().substring(0, 8);

        MvcResult register = browser.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new RegisterRequest("csrf_" + slug, "csrf-" + slug + "@example.com", PASSWORD))))
                .andExpect(status().isCreated())
                .andReturn();

        assertReplacedToken(register, before, browser);
        // An unverified account may still log out, and logout needs a valid CSRF pair.
        browser.perform(post("/api/auth/logout")).andExpect(status().isOk());
    }

    @Test
    void loginSetsANewTokenThatTheNextWriteAccepts() throws Exception {
        String email = verifiedUserEmail();
        BrowserCookieJar browser = new BrowserCookieJar(mockMvc);
        browser.perform(get("/api/auth/csrf")).andExpect(status().isNoContent());
        String before = browser.get(XSRF_COOKIE);

        MvcResult login = login(browser, email).andExpect(status().isOk()).andReturn();

        assertReplacedToken(login, before, browser);
        updateProfile(browser, "After Login").andExpect(status().isOk());
    }

    @Test
    void logoutSetsANewTokenThatTheNextLoginAccepts() throws Exception {
        String email = verifiedUserEmail();
        BrowserCookieJar browser = signedIn(email);
        String before = browser.get(XSRF_COOKIE);

        MvcResult logout = browser.perform(post("/api/auth/logout")).andExpect(status().isOk()).andReturn();

        assertReplacedToken(logout, before, browser);
        login(browser, email).andExpect(status().isOk());
    }

    @Test
    void logoutAllSetsANewTokenThatTheNextLoginAccepts() throws Exception {
        String email = verifiedUserEmail();
        BrowserCookieJar browser = signedIn(email);
        String before = browser.get(XSRF_COOKIE);

        MvcResult logoutAll = browser.perform(post("/api/auth/logout-all")).andExpect(status().isOk()).andReturn();

        assertReplacedToken(logoutAll, before, browser);
        login(browser, email).andExpect(status().isOk());
    }

    // The double-submit check compares header to cookie, so "the old token is rejected" means a
    // header still built from the pre-login value no longer matches the browser's cookie.
    @Test
    void headerBuiltFromTheTokenBeforeLoginIsRejected() throws Exception {
        String email = verifiedUserEmail();
        BrowserCookieJar browser = new BrowserCookieJar(mockMvc);
        browser.perform(get("/api/auth/csrf")).andExpect(status().isNoContent());
        String beforeLogin = browser.get(XSRF_COOKIE);
        login(browser, email).andExpect(status().isOk());

        assertCsrfRejected(browser.performWithoutCsrfHeader(profileRequest("Stale Token")
                .header(XSRF_HEADER, CsrfTestSupport.maskCsrfToken(beforeLogin))), PROFILE);
    }

    // --- CSRF rejections are translated error objects ---

    @Test
    void missingCsrfHeaderIsAnErrorObjectInFarsiByDefault() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUserEmail());

        assertCsrfRejected(browser.performWithoutCsrfHeader(profileRequest("No Header")), PROFILE)
                .andExpect(jsonPath("$.detail").value(csrfMessage(SupportedLocales.FARSI)));
    }

    @Test
    void missingCsrfHeaderIsTranslatedForEnglishAndArabic() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUserEmail());

        for (Locale locale : new Locale[] {Locale.ENGLISH, SupportedLocales.ARABIC}) {
            assertCsrfRejected(browser.performWithoutCsrfHeader(profileRequest("No Header")
                            .header(HttpHeaders.ACCEPT_LANGUAGE, locale.toLanguageTag())), PROFILE)
                    .andExpect(jsonPath("$.detail").value(csrfMessage(locale)));
        }
    }

    @Test
    void rawCookieValueSentAsTheHeaderIsRejected() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUserEmail());

        assertCsrfRejected(browser.performWithoutCsrfHeader(profileRequest("Raw Header")
                .header(XSRF_HEADER, browser.get(XSRF_COOKIE))), PROFILE);
    }

    @Test
    void headerWithoutTheCookieIsRejected() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUserEmail());
        String token = browser.get(XSRF_COOKIE);
        browser.remove(XSRF_COOKIE);

        assertCsrfRejected(browser.performWithoutCsrfHeader(profileRequest("No Cookie")
                .header(XSRF_HEADER, CsrfTestSupport.maskCsrfToken(token))), PROFILE);
    }

    // --- Adjacent behaviour that must not move ---

    // No route in the security chain denies an authenticated user by role, so a role denial is
    // always @PreAuthorize's, answered by the exception handler; it must keep its shape and code.
    @Test
    void roleDeniedRequestKeepsItsAccessDeniedErrorObject() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUserEmail());

        browser.perform(get("/api/admin/users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.detail").value(
                        messageSource.getMessage("error.accessDenied", null, SupportedLocales.FARSI)))
                .andExpect(jsonPath("$.instance").value("/api/admin/users"));
    }

    @Test
    void unauthenticatedWriteWithAValidTokenIsStillUnauthenticated() throws Exception {
        BrowserCookieJar browser = new BrowserCookieJar(mockMvc);
        browser.perform(get("/api/auth/csrf")).andExpect(status().isNoContent());

        updateProfile(browser, "Nobody")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void csrfExemptEndpointsStillWorkWithoutAToken() throws Exception {
        String email = verifiedUserEmail();
        BrowserCookieJar browser = new BrowserCookieJar(mockMvc);

        browser.perform(post("/api/password/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ForgotPasswordRequest(email))))
                .andExpect(status().isOk());
        // Unknown tokens: reaching the 401 proves the request got past CSRF to the endpoint.
        browser.perform(post("/api/password/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ResetPasswordRequest("unknown", PASSWORD))))
                .andExpect(status().isUnauthorized());
        browser.perform(post("/api/email-verification/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyEmailRequest("unknown"))))
                .andExpect(status().isUnauthorized());
        assertThat(browser.get(XSRF_COOKIE)).isNull();
    }

    // --- Helpers ---

    // Registered outside any jar: only the session that signedIn() opens is under test.
    private String verifiedUserEmail() throws Exception {
        String slug = UUID.randomUUID().toString().substring(0, 8);
        String email = "csrf-" + slug + "@example.com";
        mockMvc.perform(post("/api/auth/register")
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest("csrf_" + slug, email, PASSWORD))))
                .andExpect(status().isCreated());
        User user = userRepository.findByEmail(email).orElseThrow();
        user.setEmailVerified(true);
        userRepository.save(user);
        return email;
    }

    // What the frontend does on a fresh page: fetch a CSRF token, then log in with it.
    private BrowserCookieJar signedIn(String email) throws Exception {
        BrowserCookieJar browser = new BrowserCookieJar(mockMvc);
        browser.perform(get("/api/auth/csrf")).andExpect(status().isNoContent());
        login(browser, email).andExpect(status().isOk());
        return browser;
    }

    private ResultActions login(BrowserCookieJar browser, String email) throws Exception {
        return browser.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new LoginRequest(email, PASSWORD))));
    }

    private ResultActions updateProfile(BrowserCookieJar browser, String fullName) throws Exception {
        return browser.perform(profileRequest(fullName));
    }

    private MockHttpServletRequestBuilder profileRequest(String fullName) throws Exception {
        return put(PROFILE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("fullName", fullName)));
    }

    private static void assertReplacedToken(MvcResult result, String before, BrowserCookieJar browser) {
        assertThat(BrowserCookieJar.setCookieHeaders(result, XSRF_COOKIE)).hasSize(1);
        assertThat(browser.get(XSRF_COOKIE)).isNotBlank().isNotEqualTo(before);
    }

    private ResultActions assertCsrfRejected(ResultActions result, String path) throws Exception {
        return result
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.code").value("CSRF_TOKEN_INVALID"))
                .andExpect(jsonPath("$.instance").value(path))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.detail").isNotEmpty());
    }

    private String csrfMessage(Locale locale) {
        return messageSource.getMessage("error.csrfTokenInvalid", null, locale);
    }
}
