package com.persiangulfwiki.core;

import jakarta.servlet.http.Cookie;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// One browser's cookies across a sequence of MockMvc requests. MockMvc itself keeps nothing
// between requests, and CsrfTestSupport.xsrf() mints a fresh matching cookie and header for
// every request, so neither can see a response that deletes or replaces a cookie. This jar
// applies every Set-Cookie the way a browser does (a Max-Age of 0, an Expires in the past or
// an empty value deletes the cookie) and sends what is left on the next request. The
// X-XSRF-TOKEN header is derived from the stored XSRF-TOKEN cookie, exactly as the frontend
// derives it, and only when that cookie exists: the jar never invents a token.
//
// Cookies are keyed by name alone. Every test talks to one host, so Domain and Path never
// distinguish two cookies here.
public final class BrowserCookieJar {

    public static final String XSRF_COOKIE = "XSRF-TOKEN";
    public static final String XSRF_HEADER = "X-XSRF-TOKEN";

    private final MockMvc mockMvc;
    private final Map<String, String> cookies = new LinkedHashMap<>();

    public BrowserCookieJar(MockMvc mockMvc) {
        this.mockMvc = mockMvc;
    }

    /** Sends the stored cookies plus the masked CSRF header, then applies the response's Set-Cookie headers. */
    public ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        String xsrf = cookies.get(XSRF_COOKIE);
        if (xsrf != null) {
            request.header(XSRF_HEADER, CsrfTestSupport.maskCsrfToken(xsrf));
        }
        return performWithoutCsrfHeader(request);
    }

    /** Like {@link #perform} but adds no CSRF header, so a test can send none or its own. */
    public ResultActions performWithoutCsrfHeader(MockHttpServletRequestBuilder request) throws Exception {
        if (!cookies.isEmpty()) {
            request.cookie(cookies.entrySet().stream()
                    .map(entry -> new Cookie(entry.getKey(), entry.getValue()))
                    .toArray(Cookie[]::new));
        }
        ResultActions result = mockMvc.perform(request);
        apply(result.andReturn());
        return result;
    }

    public @Nullable String get(String name) {
        return cookies.get(name);
    }

    public void remove(String name) {
        cookies.remove(name);
    }

    /** Every Set-Cookie header the response sent for {@code name}, in order; empty when it sent none. */
    public static List<String> setCookieHeaders(MvcResult result, String name) {
        return result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(header -> name.equals(cookieName(header)))
                .toList();
    }

    private void apply(MvcResult result) {
        MockHttpServletResponse response = result.getResponse();
        for (String header : response.getHeaders(HttpHeaders.SET_COOKIE)) {
            String[] parts = header.split(";");
            int equals = parts[0].indexOf('=');
            String name = parts[0].substring(0, equals).trim();
            String value = parts[0].substring(equals + 1).trim();
            if (value.isEmpty() || isExpired(parts)) {
                cookies.remove(name);
            } else {
                cookies.put(name, value);
            }
        }
    }

    // Max-Age wins over Expires when a response sends both, as it does in a browser.
    private static boolean isExpired(String[] parts) {
        String expires = null;
        for (int i = 1; i < parts.length; i++) {
            String attribute = parts[i].trim();
            String lower = attribute.toLowerCase(Locale.ROOT);
            if (lower.startsWith("max-age=")) {
                return Long.parseLong(attribute.substring("max-age=".length())) <= 0;
            }
            if (lower.startsWith("expires=")) {
                expires = attribute.substring("expires=".length());
            }
        }
        return expires != null && isPast(expires);
    }

    private static boolean isPast(String expires) {
        try {
            return ZonedDateTime.parse(expires, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().isBefore(Instant.now());
        } catch (DateTimeParseException ex) {
            // An Expires a browser can't parse is ignored, so the cookie lives on.
            return false;
        }
    }

    private static String cookieName(String header) {
        int equals = header.indexOf('=');
        return equals < 0 ? header.trim() : header.substring(0, equals).trim();
    }
}
