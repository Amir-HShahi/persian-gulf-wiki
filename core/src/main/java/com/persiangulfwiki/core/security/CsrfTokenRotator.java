package com.persiangulfwiki.core.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.stereotype.Component;

// The CSRF token lives for the whole session and is replaced only when the identity behind
// the cookies changes (register, login, logout, logout-all, Google sign-in), so a token known
// before that point is useless after it. SecurityConfig turns off Spring's own per-login
// replacement, which on this stateless chain fired on every authenticated request.
@Component
@RequiredArgsConstructor
public class CsrfTokenRotator {

    private final CookieCsrfTokenRepository csrfTokenRepository;

    /**
     * Sets a new, non-empty XSRF-TOKEN cookie on the response; never clears it, so the client
     * can read the new value straight away without calling GET /api/auth/csrf.
     */
    public void rotate(HttpServletRequest request, HttpServletResponse response) {
        csrfTokenRepository.saveToken(csrfTokenRepository.generateToken(request), request, response);
    }
}
