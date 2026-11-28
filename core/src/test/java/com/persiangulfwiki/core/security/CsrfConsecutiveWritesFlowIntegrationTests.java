package com.persiangulfwiki.core.security;

import tools.jackson.databind.ObjectMapper;

import com.jayway.jsonpath.JsonPath;
import com.persiangulfwiki.core.BrowserCookieJar;
import com.persiangulfwiki.core.TestcontainersConfiguration;
import com.persiangulfwiki.core.auth.dto.LoginRequest;
import com.persiangulfwiki.core.auth.dto.RegisterRequest;
import com.persiangulfwiki.core.moderation.repository.ModerationTaskRepository;
import com.persiangulfwiki.core.user.entity.Role;
import com.persiangulfwiki.core.user.entity.User;
import com.persiangulfwiki.core.user.entity.UserRole;
import com.persiangulfwiki.core.user.repository.UserRepository;
import com.persiangulfwiki.core.user.repository.UserRoleRepository;

import jakarta.servlet.http.Cookie;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Base64;
import java.util.UUID;

import static com.persiangulfwiki.core.BrowserCookieJar.XSRF_COOKIE;
import static com.persiangulfwiki.core.CsrfTestSupport.xsrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Two writes in a row on one browser session, for one representative endpoint of every feature
// that has authenticated writes. The bug this guards against lived in the security chain, not in
// any controller (every authenticated response deleted XSRF-TOKEN, so every second write was a
// 403), so the check is the same everywhere: through a BrowserCookieJar, both writes succeed and
// the cookie is still there afterwards. Prerequisites that are not under test are set up outside
// the jar, with CsrfTestSupport.xsrf().
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class CsrfConsecutiveWritesFlowIntegrationTests {

    private static final String PASSWORD = "Correct-Horse1!";

    enum WriteFamily {
        PROFILE, AVATAR, ARTICLE_REVISION, SUBJECT_REVISION, SOURCE, MODERATION, ADMIN_USER, EXPERT_REVIEWER,
        ATTRIBUTE_ADMIN, TOPIC_AND_LABEL_ADMIN, LOGOUT_ALL
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserRoleRepository userRoleRepository;

    @Autowired
    private ModerationTaskRepository moderationTaskRepository;

    @ParameterizedTest
    @EnumSource(WriteFamily.class)
    void twoWritesInARowBothSucceed(WriteFamily family) throws Exception {
        switch (family) {
            case PROFILE -> profileWrites();
            case AVATAR -> avatarWrites();
            case ARTICLE_REVISION -> articleRevisionWrites();
            case SUBJECT_REVISION -> subjectRevisionWrites();
            case SOURCE -> sourceWrites();
            case MODERATION -> moderationWrites();
            case ADMIN_USER -> adminUserWrites();
            case EXPERT_REVIEWER -> expertReviewerWrites();
            case ATTRIBUTE_ADMIN -> attributeAdminWrites();
            case TOPIC_AND_LABEL_ADMIN -> topicAndLabelAdminWrites();
            case LOGOUT_ALL -> logoutAllWrites();
        }
    }

    // --- One pair of writes per feature ---

    private void profileWrites() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUser("prof").email());
        write(browser, put("/api/users/me/profile"), "{\"fullName\": \"First\"}");
        write(browser, put("/api/users/me/profile"), "{\"fullName\": \"Second\"}");
    }

    // A second reservation replaces the first, so both are accepted.
    private void avatarWrites() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUser("avat").email());
        String reservation = """
                {"contentType": "image/png", "bytes": 1024, "sha256": "%s"}"""
                .formatted(Base64.getEncoder().encodeToString(new byte[32]));
        write(browser, post("/api/users/me/avatar"), reservation);
        write(browser, post("/api/users/me/avatar"), reservation);
    }

    // Create an article, then edit the draft revision it opened.
    private void articleRevisionWrites() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUser("artc").email());
        String created = write(browser, post("/api/articles"), articleBody());
        UUID articleId = UUID.fromString(JsonPath.read(created, "$.data.id"));
        UUID revisionId = firstRevisionId(browser, articleId);
        write(browser, patch("/api/articles/" + articleId + "/translations/fa/revisions/" + revisionId), """
                {"title": "Edited", "body": {"text": "edited"}, "summary": "Edited."}""");
    }

    private void subjectRevisionWrites() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUser("subj").email());
        write(browser, post("/api/subject-revisions"), subjectProposal("جزیره یک"));
        write(browser, post("/api/subject-revisions"), subjectProposal("جزیره دو"));
    }

    private void sourceWrites() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUser("srce").email());
        write(browser, post("/api/sources"), "{\"title\": \"First source\"}");
        write(browser, post("/api/sources"), "{\"title\": \"Second source\"}");
    }

    // An author's submitted revision opens a task; the moderator claims it, then decides it.
    private void moderationWrites() throws Exception {
        Account author = verifiedUser("mdau");
        UUID taskId = openModerationTask(author);
        BrowserCookieJar moderator = signedIn(verifiedUser("mdmo", Role.MODERATOR).email());
        write(moderator, post("/api/moderation/tasks/" + taskId + "/claim"), null);
        write(moderator, post("/api/moderation/tasks/" + taskId + "/decide"), "{\"decision\": \"APPROVE\"}");
    }

    private void adminUserWrites() throws Exception {
        UUID target = verifiedUser("adtg").userId();
        BrowserCookieJar admin = signedIn(verifiedUser("adad", Role.ADMIN).email());
        write(admin, patch("/api/admin/users/" + target + "/role"), "{\"role\": \"MODERATOR\", \"action\": \"GRANT\"}");
        write(admin, patch("/api/admin/users/" + target + "/status"), "{\"action\": \"SUSPEND\"}");
    }

    private void expertReviewerWrites() throws Exception {
        UUID first = expertApplication(verifiedUser("exa1"));
        UUID second = expertApplication(verifiedUser("exa2"));
        BrowserCookieJar admin = signedIn(verifiedUser("exad", Role.ADMIN).email());
        write(admin, patch("/api/expert-reviewer/applications/" + first), "{\"decision\": \"APPROVE\"}");
        write(admin, patch("/api/expert-reviewer/applications/" + second), "{\"decision\": \"REJECT\"}");
    }

    private void attributeAdminWrites() throws Exception {
        BrowserCookieJar admin = signedIn(verifiedUser("atad", Role.ADMIN).email());
        write(admin, post("/api/admin/attribute-groups"), attributeGroup());
        write(admin, post("/api/admin/attribute-groups"), attributeGroup());
    }

    // Create a topic, then rename it through the label admin.
    private void topicAndLabelAdminWrites() throws Exception {
        BrowserCookieJar admin = signedIn(verifiedUser("tpad", Role.ADMIN).email());
        String created = write(admin, post("/api/admin/topics"), """
                {"slug": "csrf-%s", "icon": "fish", "color": "#1288B6", "names": {"fa": "موضوع"}}"""
                .formatted(slug()));
        UUID topicId = UUID.fromString(JsonPath.read(created, "$.data.id"));
        write(admin, put("/api/admin/labels/TOPIC/" + topicId + "/en"), "{\"value\": \"Renamed\"}");
    }

    // logout-all ends the session, so it can only be the second of the pair.
    private void logoutAllWrites() throws Exception {
        BrowserCookieJar browser = signedIn(verifiedUser("lgal").email());
        write(browser, put("/api/users/me/profile"), "{\"fullName\": \"Before Logout\"}");
        write(browser, post("/api/auth/logout-all"), null);
    }

    // --- Helpers ---

    private record Account(UUID userId, String email, Cookie accessCookie) {
    }

    // The write under test: through the jar, with the jar's own CSRF pair, and the cookie must
    // still be there afterwards for the next one.
    private String write(BrowserCookieJar browser, MockHttpServletRequestBuilder request, @Nullable String json)
            throws Exception {
        if (json != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        String body = browser.perform(request)
                .andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString();
        assertThat(browser.get(XSRF_COOKIE)).isNotBlank();
        return body;
    }

    private Account verifiedUser(String prefix, Role... extraRoles) throws Exception {
        String slug = slug();
        String email = prefix + "-" + slug + "@example.com";
        mockMvc.perform(post("/api/auth/register")
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest(prefix + "_" + slug, email, PASSWORD))))
                .andExpect(status().isCreated());
        User user = userRepository.findByEmail(email).orElseThrow();
        user.setEmailVerified(true);
        userRepository.save(user);
        for (Role role : extraRoles) {
            userRoleRepository.save(UserRole.builder().user(user).role(role).build());
        }
        Cookie access = mockMvc.perform(post("/api/auth/login")
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, PASSWORD))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie("access_token");
        assertThat(access).isNotNull();
        return new Account(user.getId(), email, access);
    }

    private BrowserCookieJar signedIn(String email) throws Exception {
        BrowserCookieJar browser = new BrowserCookieJar(mockMvc);
        browser.perform(get("/api/auth/csrf")).andExpect(status().isNoContent());
        browser.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, PASSWORD))))
                .andExpect(status().isOk());
        return browser;
    }

    private UUID firstRevisionId(BrowserCookieJar browser, UUID articleId) throws Exception {
        String revisions = browser.perform(get("/api/articles/" + articleId + "/translations/fa/revisions"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(revisions, "$.data[0].id"));
    }

    private UUID openModerationTask(Account author) throws Exception {
        String created = mockMvc.perform(post("/api/articles")
                        .cookie(author.accessCookie())
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(articleBody()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID articleId = UUID.fromString(JsonPath.read(created, "$.data.id"));
        String revisions = mockMvc.perform(get("/api/articles/" + articleId + "/translations/fa/revisions")
                        .cookie(author.accessCookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        UUID revisionId = UUID.fromString(JsonPath.read(revisions, "$.data[0].id"));
        mockMvc.perform(post("/api/articles/" + articleId + "/translations/fa/revisions/" + revisionId + "/submit")
                        .cookie(author.accessCookie())
                        .with(xsrf()))
                .andExpect(status().isOk());
        return moderationTaskRepository.findByRevisionId(revisionId).orElseThrow().getId();
    }

    private UUID expertApplication(Account applicant) throws Exception {
        String created = mockMvc.perform(post("/api/expert-reviewer/applications")
                        .cookie(applicant.accessCookie())
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expertise\": \"ISLAND\", \"justification\": \"Field researcher.\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(created, "$.data.id"));
    }

    private static String articleBody() {
        return """
                {"canonicalLanguage": "fa", "slug": "csrf-%s", "title": "Title", "body": {"text": "body"}, "summary": "Summary."}"""
                .formatted(slug());
    }

    private static String subjectProposal(String faName) {
        return """
                {"kind": "ISLAND", "summary": "new subject", "payload": {"names": {"fa": "%s"}}}""".formatted(faName);
    }

    private static String attributeGroup() {
        return """
                {"key": "csrf_%s", "labels": {"fa": "گروه"}}""".formatted(slug().replace('-', '_'));
    }

    private static String slug() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
