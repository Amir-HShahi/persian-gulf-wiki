package com.persiangulfwiki.core.article;

import com.jayway.jsonpath.JsonPath;
import com.persiangulfwiki.core.TestcontainersConfiguration;
import com.persiangulfwiki.core.article.dto.CreateArticleRequest;
import com.persiangulfwiki.core.article.dto.CreateFeaturedArticleRequest;
import com.persiangulfwiki.core.article.dto.CreateTranslationRequest;
import com.persiangulfwiki.core.article.entity.RevisionStatus;
import com.persiangulfwiki.core.article.repository.ArticleRevisionRepository;
import com.persiangulfwiki.core.article.repository.ArticleTranslationRepository;
import com.persiangulfwiki.core.article.service.ArticleRevisionService;
import com.persiangulfwiki.core.auth.dto.LoginRequest;
import com.persiangulfwiki.core.auth.dto.RegisterRequest;
import com.persiangulfwiki.core.media.entity.MediaKind;
import com.persiangulfwiki.core.media.entity.ProcessingStatus;
import com.persiangulfwiki.core.media.entity.PublicationStatus;
import com.persiangulfwiki.core.media.repository.ArticleMediaRepository;
import com.persiangulfwiki.core.media.repository.MediaMetadataVersionRepository;
import com.persiangulfwiki.core.subject.entity.Subject;
import com.persiangulfwiki.core.subject.entity.SubjectKind;
import com.persiangulfwiki.core.subject.repository.SubjectRepository;
import com.persiangulfwiki.core.user.entity.Role;
import com.persiangulfwiki.core.user.entity.User;
import com.persiangulfwiki.core.user.entity.UserRole;
import com.persiangulfwiki.core.user.repository.UserRepository;
import com.persiangulfwiki.core.user.repository.UserRoleRepository;

import jakarta.servlet.http.Cookie;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.databind.ObjectMapper;

import static com.persiangulfwiki.core.CsrfTestSupport.xsrf;
import static com.persiangulfwiki.core.MediaTestSupport.seedMedia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// hasPanorama360 / tourUrl on every response that returns an article. Articles go through the real
// create route and moderation's approval step; gallery items are seeded as rows (publishing one
// takes the media pipeline). app.tour.base-url is http://localhost:3001 in the test config.
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ArticleTourFlowIntegrationTests {

    private static final String PASSWORD = "Correct-Horse1!";
    private static final String TOUR_BASE = "http://localhost:3001/";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserRoleRepository userRoleRepository;

    @Autowired
    private SubjectRepository subjectRepository;

    @Autowired
    private ArticleTranslationRepository articleTranslationRepository;

    @Autowired
    private ArticleRevisionRepository articleRevisionRepository;

    @Autowired
    private ArticleRevisionService articleRevisionService;

    @Autowired
    private ArticleMediaRepository articleMediaRepository;

    @Autowired
    private MediaMetadataVersionRepository mediaMetadataVersionRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private record Account(User user, Cookie cookie) {
    }

    // --- Helpers ---

    private Account account(@Nullable Role role) throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String username = "tour_" + tag;
        String email = "tour-" + tag + "@example.com";
        mockMvc.perform(post("/api/auth/register")
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest(username, email, PASSWORD))))
                .andExpect(status().isCreated());
        User user = userRepository.findByEmail(email).orElseThrow();
        user.setEmailVerified(true);
        user = userRepository.save(user);
        if (role != null) {
            userRoleRepository.save(UserRole.builder().user(user).role(role).build());
        }
        Cookie cookie = mockMvc.perform(post("/api/auth/login")
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, PASSWORD))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie("access_token");
        return new Account(user, cookie);
    }

    private UUID subject() {
        return subjectRepository.save(Subject.builder().kind(SubjectKind.ISLAND).build()).getId();
    }

    private UUID publishedArticle(Account author, @Nullable UUID subjectId) throws Exception {
        CreateArticleRequest request = new CreateArticleRequest(subjectId, "fa", "tour-" + UUID.randomUUID(),
                "عنوان", objectMapper.readTree("{\"text\":\"متن\"}"), null, null);
        String created = mockMvc.perform(post("/api/articles")
                        .cookie(author.cookie())
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID articleId = UUID.fromString(JsonPath.read(created, "$.data.id"));
        approveFirstRevision(articleId, "fa");
        return articleId;
    }

    private void approveFirstRevision(UUID articleId, String language) {
        UUID translationId = articleTranslationRepository.findByArticleIdAndLanguage(articleId, language)
                .orElseThrow().getId();
        UUID revisionId = articleRevisionRepository.findByTranslationIdOrderByRevisionNumberAsc(translationId)
                .getFirst().getId();
        articleRevisionService.applyModerationOutcome(revisionId, RevisionStatus.APPROVED);
    }

    private void panorama(UUID articleId, Account uploader, ProcessingStatus processing,
            PublicationStatus publication) {
        seedMedia(articleMediaRepository, mediaMetadataVersionRepository, articleId, uploader.user().getId(),
                MediaKind.PANORAMA_360, processing, publication);
    }

    private String getBody(String path, String... params) throws Exception {
        var request = get(path).header(HttpHeaders.ACCEPT_LANGUAGE, "fa");
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static String tourUrl(UUID articleId, String language) {
        return TOUR_BASE + "?articleId=" + articleId + "&language=" + language;
    }

    private static void assertTour(String body, String path, @Nullable String expectedUrl) {
        assertThat(JsonPath.<Boolean>read(body, path + ".hasPanorama360")).isEqualTo(expectedUrl != null);
        assertThat(JsonPath.<String>read(body, path + ".tourUrl")).isEqualTo(expectedUrl);
    }

    // --- Smoke ---

    // One article with a public panorama, read through every route that returns it.
    @Test
    void publicPanoramaShowsTheTourOnEveryArticleResponse() throws Exception {
        Account author = account(null);
        UUID subjectId = subject();
        UUID articleId = publishedArticle(author, subjectId);
        panorama(articleId, author, ProcessingStatus.READY, PublicationStatus.PUBLISHED);
        String url = tourUrl(articleId, "fa");

        assertTour(getBody("/api/articles/" + articleId), "$.data", url);

        String translation = getBody("/api/articles/" + articleId + "/translations/fa");
        assertTour(translation, "$.data", url);
        assertTour(getBody("/api/articles/by-slug/" + JsonPath.read(translation, "$.data.slug")), "$.data", url);

        String list = getBody("/api/articles", "language", "fa", "subjectId", subjectId.toString());
        assertThat(JsonPath.<List<String>>read(list, "$.data.items[*].id")).containsExactly(articleId.toString());
        assertTour(list, "$.data.items[0]", url);

        assertTour(getBody("/api/subjects/" + subjectId + "/articles"), "$.data[0]", url);
        assertTour(getBody("/api/articles/" + articleId + "/translations/fa/revisions"), "$.data[0]", url);

        // A profile is public once it has a name and an avatar; uploading one is not what this tests.
        jdbcTemplate.update("update users set full_name = 'Tour Author', avatar_key = 'avatars/tour' where id = ?",
                author.user().getId());
        String contributed = getBody("/api/profiles/" + author.user().getUsername() + "/contributed-articles");
        assertTour(contributed, "$.data.items[0].article", url);

        Account admin = account(Role.ADMIN);
        String window = mockMvc.perform(post("/api/featured-articles")
                        .cookie(admin.cookie())
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateFeaturedArticleRequest(articleId, Instant.now().minusSeconds(1), null))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertTour(window, "$.data", url);
        String current = getBody("/api/featured-articles/current", "language", "fa");
        assertThat(JsonPath.<String>read(current, "$.data.articleId")).isEqualTo(articleId.toString());
        assertTour(current, "$.data", url);
    }

    // The link opens the tour in the language of the translation the response shows.
    @Test
    void tourLinkFollowsTheShownTranslationsLanguage() throws Exception {
        Account author = account(null);
        UUID articleId = publishedArticle(author, null);
        mockMvc.perform(post("/api/articles/" + articleId + "/translations")
                        .cookie(author.cookie())
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateTranslationRequest("en",
                                "tour-en-" + UUID.randomUUID(), "Title", objectMapper.readTree(
                                        objectMapper.writeValueAsString(Map.of("text", "Body"))), null))))
                .andExpect(status().isCreated());
        approveFirstRevision(articleId, "en");
        panorama(articleId, author, ProcessingStatus.READY, PublicationStatus.PUBLISHED);

        String english = mockMvc.perform(get("/api/articles/" + articleId).header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(english, "$.data.language")).isEqualTo("en");
        assertTour(english, "$.data", tourUrl(articleId, "en"));
        assertTour(getBody("/api/articles/" + articleId + "/translations/en"), "$.data", tourUrl(articleId, "en"));
    }

    // --- Regression: only a public panorama counts, and the rest of the response is unchanged ---

    @Test
    void imagesAndUnpublishedOrUnprocessedPanoramasGiveNoTour() throws Exception {
        Account author = account(null);
        UUID subjectId = subject();
        UUID articleId = publishedArticle(author, subjectId);
        seedMedia(articleMediaRepository, mediaMetadataVersionRepository, articleId, author.user().getId(),
                MediaKind.IMAGE, ProcessingStatus.READY, PublicationStatus.PUBLISHED);
        panorama(articleId, author, ProcessingStatus.READY, PublicationStatus.PENDING);
        panorama(articleId, author, ProcessingStatus.PROCESSING, PublicationStatus.PENDING);
        panorama(articleId, author, ProcessingStatus.READY, PublicationStatus.HIDDEN);

        String article = getBody("/api/articles/" + articleId);
        assertTour(article, "$.data", null);
        assertThat(JsonPath.<String>read(article, "$.data.title")).isEqualTo("عنوان");
        assertThat(JsonPath.<String>read(article, "$.data.language")).isEqualTo("fa");

        String list = getBody("/api/articles", "language", "fa", "subjectId", subjectId.toString());
        assertTour(list, "$.data.items[0]", null);
        assertThat(JsonPath.<String>read(list, "$.data.items[0].title")).isEqualTo("عنوان");
        assertTour(getBody("/api/subjects/" + subjectId + "/articles"), "$.data[0]", null);
    }

    // The batched list lookup tells two articles on the same page apart.
    @Test
    void aListMarksOnlyTheArticleThatHasThePanorama() throws Exception {
        Account author = account(null);
        UUID subjectId = subject();
        UUID toured = publishedArticle(author, subjectId);
        UUID plain = publishedArticle(author, subjectId);
        panorama(toured, author, ProcessingStatus.READY, PublicationStatus.PUBLISHED);

        String list = getBody("/api/articles", "language", "fa", "subjectId", subjectId.toString());
        assertThat(JsonPath.<List<Boolean>>read(list, "$.data.items[?(@.id == '" + toured + "')].hasPanorama360"))
                .containsExactly(true);
        assertThat(JsonPath.<List<String>>read(list, "$.data.items[?(@.id == '" + toured + "')].tourUrl"))
                .containsExactly(tourUrl(toured, "fa"));
        assertThat(JsonPath.<List<Boolean>>read(list, "$.data.items[?(@.id == '" + plain + "')].hasPanorama360"))
                .containsExactly(false);
        assertThat(JsonPath.<List<String>>read(list, "$.data.items[?(@.id == '" + plain + "')].tourUrl"))
                .containsOnlyNulls().hasSize(1);
    }
}
