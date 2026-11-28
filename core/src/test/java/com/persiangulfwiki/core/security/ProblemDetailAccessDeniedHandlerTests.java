package com.persiangulfwiki.core.security;

import com.persiangulfwiki.core.config.SupportedLocales;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.MessageSource;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.security.web.csrf.InvalidCsrfTokenException;
import org.springframework.security.web.csrf.MissingCsrfTokenException;
import org.springframework.web.servlet.LocaleResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProblemDetailAccessDeniedHandlerTests {

    private static final String SUBMITTED_TOKEN = "submitted-token-value";

    @Mock
    private MessageSource messageSource;

    @Mock
    private LocaleResolver localeResolver;

    // The app's mapper flattens ProblemDetail's extension properties (code, traceId, ...) to the
    // top level through this mixin; a bare mapper would nest them under "properties".
    private final ObjectMapper objectMapper = JsonMapper.builder()
            .addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class)
            .build();

    private ProblemDetailAccessDeniedHandler handler;

    private MockHttpServletRequest request;

    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        handler = new ProblemDetailAccessDeniedHandler(objectMapper, messageSource, localeResolver);
        request = new MockHttpServletRequest("PUT", "/api/users/me/profile");
        response = new MockHttpServletResponse();
    }

    @Test
    void invalidCsrfTokenIsCsrfTokenInvalid() throws Exception {
        when(localeResolver.resolveLocale(request)).thenReturn(SupportedLocales.FARSI);
        when(messageSource.getMessage("error.csrfTokenInvalid", null, SupportedLocales.FARSI)).thenReturn("csrf fa");

        handler.handle(request, response, new InvalidCsrfTokenException(
                new DefaultCsrfToken("X-XSRF-TOKEN", "_csrf", "expected"), SUBMITTED_TOKEN));

        JsonNode body = assertForbiddenJson();
        assertThat(body.get("code").asString()).isEqualTo("CSRF_TOKEN_INVALID");
        assertThat(body.get("detail").asString()).isEqualTo("csrf fa");
        // The exception's own message embeds the submitted token; it must not reach the client.
        assertThat(response.getContentAsString()).doesNotContain(SUBMITTED_TOKEN);
    }

    @Test
    void missingCsrfTokenIsCsrfTokenInvalid() throws Exception {
        when(localeResolver.resolveLocale(request)).thenReturn(SupportedLocales.FARSI);
        when(messageSource.getMessage("error.csrfTokenInvalid", null, SupportedLocales.FARSI)).thenReturn("csrf fa");

        handler.handle(request, response, new MissingCsrfTokenException(null));

        assertThat(assertForbiddenJson().get("code").asString()).isEqualTo("CSRF_TOKEN_INVALID");
    }

    @Test
    void otherAccessDenialIsAccessDenied() throws Exception {
        when(localeResolver.resolveLocale(request)).thenReturn(SupportedLocales.FARSI);
        when(messageSource.getMessage("error.accessDenied", null, SupportedLocales.FARSI)).thenReturn("denied fa");

        handler.handle(request, response, new AccessDeniedException("denied"));

        JsonNode body = assertForbiddenJson();
        assertThat(body.get("code").asString()).isEqualTo("ACCESS_DENIED");
        assertThat(body.get("detail").asString()).isEqualTo("denied fa");
    }

    @Test
    void detailUsesTheLocaleTheResolverPicks() throws Exception {
        when(localeResolver.resolveLocale(request)).thenReturn(SupportedLocales.ARABIC);
        when(messageSource.getMessage("error.csrfTokenInvalid", null, SupportedLocales.ARABIC)).thenReturn("csrf ar");

        handler.handle(request, response, new MissingCsrfTokenException(null));

        assertThat(assertForbiddenJson().get("detail").asString()).isEqualTo("csrf ar");
    }

    @Test
    void farsiDetailSurvivesTheResponseEncoding() throws Exception {
        String farsi = "توکن امنیتی";
        when(localeResolver.resolveLocale(request)).thenReturn(SupportedLocales.FARSI);
        when(messageSource.getMessage("error.csrfTokenInvalid", null, SupportedLocales.FARSI)).thenReturn(farsi);

        handler.handle(request, response, new MissingCsrfTokenException(null));

        assertThat(response.getCharacterEncoding()).isEqualToIgnoringCase("UTF-8");
        assertThat(assertForbiddenJson().get("detail").asString()).isEqualTo(farsi);
    }

    private JsonNode assertForbiddenJson() throws Exception {
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(MediaType.parseMediaType(response.getContentType()).isCompatibleWith(MediaType.APPLICATION_JSON))
                .isTrue();
        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertThat(body.get("status").asInt()).isEqualTo(403);
        assertThat(body.get("instance").asString()).isEqualTo("/api/users/me/profile");
        return body;
    }
}
