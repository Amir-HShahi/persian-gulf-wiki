package com.persiangulfwiki.core.security;

import com.persiangulfwiki.core.web.ProblemDetails;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.LocaleResolver;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

// Replaces AccessDeniedHandlerImpl, whose sendError(403) ended in Boot's /error body instead
// of a ProblemDetail. Serves both CsrfFilter and ExceptionTranslationFilter, which run ahead
// of the DispatcherServlet, so GlobalExceptionHandler never sees these. A @PreAuthorize
// denial is thrown inside the DispatcherServlet and is still GlobalExceptionHandler's.
//
// The locale comes from the app's LocaleResolver rather than LocaleContextHolder, which
// outside the DispatcherServlet holds the container's locale, not the Farsi default.
@Slf4j
@Component
@RequiredArgsConstructor
public class ProblemDetailAccessDeniedHandler implements AccessDeniedHandler {

    static final String CSRF_TOKEN_INVALID = "CSRF_TOKEN_INVALID";
    static final String ACCESS_DENIED = "ACCESS_DENIED";

    private final ObjectMapper objectMapper;
    private final MessageSource messageSource;
    private final LocaleResolver localeResolver;

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
            AccessDeniedException accessDeniedException) throws IOException {
        boolean isCsrf = accessDeniedException instanceof CsrfException;
        // The exception's message carries the submitted token value, so only its type is logged.
        log.debug("access denied ({}) on {} {}", accessDeniedException.getClass().getSimpleName(),
                request.getMethod(), request.getRequestURI());

        String key = isCsrf ? "error.csrfTokenInvalid" : "error.accessDenied";
        String detail = messageSource.getMessage(key, null, localeResolver.resolveLocale(request));
        ProblemDetail problemDetail = ProblemDetails.of(
                HttpStatus.FORBIDDEN, detail, isCsrf ? CSRF_TOKEN_INVALID : ACCESS_DENIED, request);

        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8);
        objectMapper.writeValue(response.getWriter(), problemDetail);
    }
}
