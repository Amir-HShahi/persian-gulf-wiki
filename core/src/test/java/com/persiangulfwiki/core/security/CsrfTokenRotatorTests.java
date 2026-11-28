package com.persiangulfwiki.core.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

// Runs against the repository SecurityConfig actually builds, not a mock of it: what is under
// test is the cookie that ends up on the response, which a mock would only echo back.
class CsrfTokenRotatorTests {

    private final CsrfTokenRotator rotator = new CsrfTokenRotator(SecurityConfig.csrfTokenRepository("example.test"));

    @Test
    void rotateSetsANewNonEmptyCookieInPlaceOfTheOneOnTheRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("XSRF-TOKEN", "token-before"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        rotator.rotate(request, response);

        Cookie xsrf = response.getCookie("XSRF-TOKEN");
        assertThat(xsrf).isNotNull();
        assertThat(xsrf.getValue()).isNotBlank().isNotEqualTo("token-before");
        assertThat(xsrf.getMaxAge()).isNotZero();
        assertThat(xsrf.isHttpOnly()).isFalse();
        assertThat(xsrf.getDomain()).isEqualTo("example.test");
        assertThat(response.getHeaders("Set-Cookie")).hasSize(1);
    }

    @Test
    void everyRotationProducesADifferentToken() {
        MockHttpServletResponse first = new MockHttpServletResponse();
        MockHttpServletResponse second = new MockHttpServletResponse();

        rotator.rotate(new MockHttpServletRequest(), first);
        rotator.rotate(new MockHttpServletRequest(), second);

        assertThat(first.getCookie("XSRF-TOKEN")).isNotNull();
        assertThat(second.getCookie("XSRF-TOKEN")).isNotNull();
        assertThat(first.getCookie("XSRF-TOKEN").getValue()).isNotEqualTo(second.getCookie("XSRF-TOKEN").getValue());
    }
}
