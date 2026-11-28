package com.persiangulfwiki.core.security;

import com.persiangulfwiki.core.oauth2.GoogleOAuth2FailureHandler;
import com.persiangulfwiki.core.oauth2.GoogleOAuth2SuccessHandler;

import jakarta.servlet.DispatcherType;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.web.cors.CorsConfigurationSource;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final PendingPasswordSetupFilter pendingPasswordSetupFilter;
    private final EmailVerificationRequiredFilter emailVerificationRequiredFilter;
    private final CorsConfigurationSource corsConfigurationSource;
    private final GoogleOAuth2SuccessHandler googleOAuth2SuccessHandler;
    private final GoogleOAuth2FailureHandler googleOAuth2FailureHandler;
    private final ProblemDetailAuthenticationEntryPoint problemDetailAuthenticationEntryPoint;
    private final ProblemDetailAccessDeniedHandler problemDetailAccessDeniedHandler;

    // A bean rather than a local so CsrfTokenRotator writes the exact same cookie (name,
    // Domain, flags) the filter reads. Static because GoogleOAuth2SuccessHandler, which this
    // class is constructed with, needs it through CsrfTokenRotator: an instance method would
    // need this class to exist first, a circular reference.
    @Bean
    static CookieCsrfTokenRepository csrfTokenRepository(@Value("${app.cookie.domain}") String cookieDomain) {
        CookieCsrfTokenRepository csrfTokenRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        // Without an explicit Domain, the XSRF-TOKEN cookie is host-only to the API's own
        // hostname (e.g. api.persiangulfwiki.ravensandrunse.me) — frontend JS on a sibling
        // host can never read it via document.cookie to populate X-XSRF-TOKEN, so the
        // double-submit check can never succeed. Widening to the shared registrable parent
        // domain makes it visible to both.
        csrfTokenRepository.setCookieCustomizer(cookie -> cookie.domain(cookieDomain));
        return csrfTokenRepository;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, CookieCsrfTokenRepository csrfTokenRepository)
            throws Exception {
        http
                // CORS preflight (OPTIONS) requests carry no cookies and no CSRF token by
                // design — they're sent bare to ask permission before the real request. This
                // must run and let preflight through cleanly before CSRF ever evaluates it,
                // so it goes first in the chain.
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .oauth2Login(oauth2 -> oauth2.successHandler(googleOAuth2SuccessHandler)
                        .failureHandler(googleOAuth2FailureHandler))
                // CSRF is ignored only for endpoints that neither read nor write an ambient
                // auth cookie. register and login are deliberately NOT on that list: both set
                // the session cookies, and both revoke whatever refresh-token cookie the
                // request still carries, so a cross-site page could otherwise force a login or
                // a logout on a victim's browser without ever reading a token.
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        // Default request handler (XorCsrfTokenRequestAttributeHandler) is left in
                        // place for BREACH protection. The frontend is responsible for XOR-masking
                        // and base64url-encoding the raw XSRF-TOKEN cookie value itself before
                        // sending it as X-XSRF-TOKEN — see AGENTS.md / frontend CSRF notes for the
                        // exact algorithm it must match.
                        //
                        // These three carry their own single-use, server-side-hashed token in the
                        // request body or query string and touch no ambient auth cookie, so a
                        // cross-site submission gains nothing the attacker couldn't do directly.
                        .ignoringRequestMatchers("/api/password/forgot-password",
                                "/api/password/reset-password",
                                "/api/email-verification/verify")
                        // The STATELESS policy below makes SessionManagementFilter treat every
                        // JWT-authenticated request as a fresh login, and the default
                        // CsrfAuthenticationStrategy answers each one by deleting XSRF-TOKEN, so
                        // every second write failed. The token is replaced instead only where the
                        // identity really changes: see CsrfTokenRotator's callers.
                        .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Boot's error page is an internal forward to /error that re-enters this chain
                        // — without this, it hits anyRequest().authenticated() and turns every error on
                        // a permitAll route into a 401.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // Only these are credential-free or purely cookie-authenticated by design;
                        // logout-all needs a valid SecurityContext (it reads authentication.getName()),
                        // so it must NOT be on this list — it falls through to anyRequest().authenticated().
                        .requestMatchers("/api/auth/register", "/api/auth/login", "/api/auth/refresh",
                                "/api/auth/logout", "/api/auth/csrf", "/api/password/forgot-password",
                                "/api/password/reset-password", "/api/email-verification/verify").permitAll()
                        // Framework-owned OAuth2 client routes (authorization redirect + callback) —
                        // Spring Security serves these itself, this only exposes them past the
                        // "everything else requires auth" default below.
                        .requestMatchers("/oauth2/**", "/login/oauth2/**").permitAll()
                        // Public API docs, not app data.
                        .requestMatchers(PublicRoutes.API_DOCS).permitAll()
                        // Deploy health check hits this unauthenticated — no app data exposed.
                        .requestMatchers(PublicRoutes.HEALTH).permitAll()
                        // Public wiki content: reading an article, subject, subject revision,
                        // citation, a kind's field vocabulary or the homepage marine data cards
                        // needs no account. Scoped to GET on purpose (see
                        // PublicRoutes.CONTENT_READS): POST /api/sources and every article and
                        // subject revision mutation fall through to anyRequest().authenticated()
                        // below and keep their CSRF requirement. Article and subject revision
                        // mutations carry no role check at all — see ArticleController's class
                        // comment for why gating authorship by moderator role would be
                        // self-defeating here.
                        //
                        // permitAll only lets the request in. Anything not yet approved (a
                        // revision, a translation, or an article with no approved translation)
                        // is still restricted to its authors and moderators, enforced in
                        // ArticleVisibilityService/ArticleRevisionService/SubjectRevisionService,
                        // not by this matcher.
                        //
                        // These routes, plus the docs and health routes above, are also where
                        // PendingPasswordSetupFilter and EmailVerificationRequiredFilter treat a
                        // restricted session as anonymous instead of rejecting it — a cookie must
                        // never make a public page less reachable than no cookie at all.
                        .requestMatchers(PublicRoutes.CONTENT_READS).permitAll()
                        .anyRequest().authenticated())
                // CsrfFilter takes its access-denied handler from here too, so a CSRF rejection
                // is a ProblemDetail like every other 403 instead of Boot's /error body.
                .exceptionHandling(ex -> ex.authenticationEntryPoint(problemDetailAuthenticationEntryPoint)
                        .accessDeniedHandler(problemDetailAccessDeniedHandler))
                // Both default to enabled and would otherwise turn an unauthenticated request
                // into a 302 to a phantom login page instead of a 401.
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(pendingPasswordSetupFilter, JwtAuthenticationFilter.class)
                // PendingPasswordSetupFilter must reject a pending-scope request before
                // EmailVerificationRequiredFilter ever runs its own check — a pending-scope
                // token carries no meaningful `verified` claim for that filter to read.
                .addFilterAfter(emailVerificationRequiredFilter, PendingPasswordSetupFilter.class);

        return http.build();
    }
}
