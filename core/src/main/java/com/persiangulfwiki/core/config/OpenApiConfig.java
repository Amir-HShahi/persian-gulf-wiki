package com.persiangulfwiki.core.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Configuration
public class OpenApiConfig {

    // Sidebar order of the docs UI. springdoc emits the spec's tag list in no stable order and
    // Scalar renders it verbatim, so it is pinned here — each "Dev Test *" fixture tag sits right
    // after the feature whose states it mints. A tag missing from this list still renders, just
    // after all listed ones; add new controllers' tags here.
    private static final List<String> TAG_ORDER = List.of(
            "Authentication",
            "OAuth2",
            "Email Verification",
            "Password",
            "User",
            "Profiles",
            "Dev Test Users",
            "Admin",
            "Expert Reviewer",
            "Subjects",
            "Dev Test Subjects",
            "Subject Revisions",
            "Dev Test Subject Revisions",
            "Expert Verifications",
            "Dev Test Expert Verifications",
            "Attributes",
            "Dev Test Attributes",
            "Labels",
            "Dev Test Labels",
            "Sources",
            "Dev Test Sources",
            "Articles",
            "Dev Test Articles",
            "Revision Checks",
            "Dev Test Revision Checks",
            "Search",
            "Featured Articles",
            "Dev Test Featured Articles",
            "Article Media",
            "Dev Test Media",
            "Topics",
            "Dev Test Topics",
            "Moderation",
            "Dev Test Moderation Tasks",
            "Marine Data",
            "Dev Test Marine Data",
            // Mints no single feature's states but the whole demo dataset, so it closes the list.
            "Dev Demo Content");

    // Flattens ApiResult<T> to T on every documented response — see the class javadoc and the
    // "Response envelope" section of the API description below.
    @Bean
    ApiResultSchemaConverter apiResultSchemaConverter() {
        return new ApiResultSchemaConverter();
    }

    @Bean
    OpenAPI customOpenAPI(@Value("${app.jwt.access-token-cookie-name}") String cookieName,
                           Optional<BuildProperties> buildProperties) {
        String version = buildProperties.map(BuildProperties::getVersion).orElse("dev");
        Info info = apiInfo(version);
        // The conventional spec-level place to declare a logo, honoured by Redoc-style viewers.
        // Scalar is not one of them — it has no logo option and ignores this — so the logo our
        // own docs page shows is drawn in static/docs/index.html instead; this is here so the
        // spec stays self-describing for anything else pointed at /v3/api-docs. Root-relative
        // because the asset is served from the same origin as the spec, so it resolves on every
        // environment in the server list without hardcoding a host. Set as a statement rather
        // than chained into apiInfo() because addExtension returns void.
        info.addExtension("x-logo", Map.of("url", "/docs/logo.svg", "altText", "Persian Gulf Wiki"));
        return new OpenAPI()
                .components(new Components()
                .addSecuritySchemes("cookieAuth",
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.APIKEY)
                                        .in(SecurityScheme.In.COOKIE)
                                        .name(cookieName)
                                        .description("""
                                                httpOnly session cookie, set automatically by the server \
                                                via Set-Cookie from POST /api/auth/login or /api/auth/refresh. \
                                                Not readable or settable from client-side JS, and cannot be \
                                                pasted into this UI's auth panel — authenticated endpoints can \
                                                only be tested from a browser session that has actually logged \
                                                in, or an HTTP client that replays the real Set-Cookie response \
                                                (e.g. curl --cookie-jar, Postman's cookie jar).""")))
                .info(info)
                // Staging leads the list on purpose: docs UIs preselect the first server, and
                // staging is the host frontend devs are meant to point at while building.
                .servers(List.of(
                        new Server().url("https://pgw-staging-api.ravensandrunes.me")
                                .description("Staging"),
                        new Server().url("https://pgw-api.ravensandrunes.me").description("Production"),
                        new Server().url("http://localhost:8080").description("Local")));
    }

    private Info apiInfo(String version) {
        return new Info().title("Persian Gulf Wiki API").version(version)
                        .description("""
                                ## Response envelope — read this before using any response schema below

                                **The response schemas shown throughout this page are simplified: they show only \
                                the payload, not the envelope it actually arrives in.** On the wire, every \
                                successful (2xx) JSON response body is wrapped the same way:

                                ```json
                                { "data": <the schema documented for that endpoint>, "message": "..." }
                                ```

                                `data` holds the endpoint's payload — exactly the schema shown under that \
                                endpoint's success response — and `message` is a localized, human-readable \
                                confirmation string. So where an endpoint documents a `RegisterResponse`, the \
                                body you actually receive is `{ "data": { …RegisterResponse… }, "message": "…" }`, \
                                and you read the payload at `response.data`. The envelope is omitted from every \
                                individual schema purely to keep them readable — it is never absent from the \
                                actual response.

                                Endpoints that document **no success schema at all** still return the envelope, \
                                with `data` set to `null`: `{ "data": null, "message": "..." }`. There is simply \
                                no payload to document for them.

                                Two exceptions are genuinely unwrapped: a `204 No Content` response (e.g. issuing \
                                the CSRF cookie) has no body whatsoever, and error responses are never wrapped — \
                                they are RFC 7807 error objects, documented in full on each endpoint.

                                ## Response language

                                Every human-readable string this API returns — error `detail`, per-field \
                                validation `message`, and the `message` field in the success envelope above — is \
                                localized. The default language is **Farsi (fa)**. To get a different language, \
                                send an `Accept-Language` request header of `en` or `ar`; any other value, or no \
                                header at all, falls back to `fa`. This does not change any other part of the \
                                response — field names, enum values, status codes, and machine-readable `code` \
                                values are always the same regardless of language; only human-facing text \
                                changes.

                                ## CSRF header encoding

                                Every state-changing request that requires the `X-XSRF-TOKEN` header (see that \
                                header's description on each endpoint below) needs an **encoded** value, not the \
                                raw `XSRF-TOKEN` cookie value copied as-is. Sending the raw cookie value will be \
                                rejected with 403.

                                To compute the header value from the cookie value:

                                1. Take the `XSRF-TOKEN` cookie's current value (fetch it first via \
                                `GET /api/auth/csrf` if you don't have it yet) and get its raw bytes (UTF-8).
                                2. Generate a random byte sequence the same length as those bytes.
                                3. XOR the token bytes with the random bytes, byte by byte.
                                4. Concatenate `random bytes || xored bytes` (random first, then the XOR result).
                                5. Base64url-encode the concatenated bytes, with no padding (`=` stripped).
                                6. Send that string as `X-XSRF-TOKEN`.

                                A **new random byte sequence must be generated for every request** — the encoded \
                                value is single-use; do not cache or reuse it across requests. Example (JavaScript, \
                                runs entirely client-side, no library needed):

                                ```js
                                function encodeCsrfHeader(rawCookieValue) {
                                  const tokenBytes = new TextEncoder().encode(rawCookieValue);
                                  const randomBytes = crypto.getRandomValues(new Uint8Array(tokenBytes.length));
                                  const xored = tokenBytes.map((b, i) => b ^ randomBytes[i]);
                                  const combined = new Uint8Array([...randomBytes, ...xored]);
                                  return btoa(String.fromCharCode(...combined))
                                    .replace(/\\+/g, '-')
                                    .replace(/\\//g, '_')
                                    .replace(/=+$/, '');
                                }
                                ```

                                Endpoints that don't require this header at all are called out individually \
                                (forgot-password, reset-password, verify-email) — everything else, including \
                                register and login, needs the encoded header on every request.

                                ## CSRF token lifetime

                                The `XSRF-TOKEN` cookie stays valid for the whole session. It changes only when \
                                the identity behind the session changes: the responses to register, login, \
                                logout, logout-all and Google sign-in each set a new `XSRF-TOKEN` cookie, and the \
                                previous value stops working. No other response changes or clears it. Read the \
                                cookie's current value each time you encode the header, rather than keeping a \
                                copy from earlier in the session.

                                A request rejected for CSRF gets a 403 error object with `code` \
                                `CSRF_TOKEN_INVALID`: the header was missing or not encoded, or it did not match \
                                the cookie, or there was no cookie. To recover, call `GET /api/auth/csrf` to get \
                                a current cookie and retry the request once.

                                ## Local development: cookies won't show up on plain `localhost`

                                All auth/session/CSRF cookies this API sets carry a `Domain` attribute scoped to \
                                this API's real deployed parent domain (e.g. `persiangulfwiki.ravensandrunes.me`). \
                                Browsers reject a `Set-Cookie` whose `Domain` isn't a match for the host the \
                                request actually went to — so if your local frontend dev server runs on plain \
                                `http://localhost:xxxx` and calls this API directly, **every cookie this API sets \
                                will be silently dropped**. No request will error; the cookie just never gets \
                                stored, and every subsequent cookie-authenticated call will look unauthenticated.

                                This is expected, not a bug to report — pick one of these when developing locally:

                                1. **Proxy through your dev server** (recommended). Point your frontend dev \
                                server's built-in proxy at this API (Vite `server.proxy`, Next.js `rewrites()`, \
                                CRA's `proxy` field, etc.) so the browser only ever talks to `localhost`. You \
                                additionally need to rewrite the `Domain` attribute on proxied `Set-Cookie` \
                                responses to `localhost` (e.g. Vite/`http-proxy`'s `cookieDomainRewrite: \
                                "localhost"` option) — otherwise the proxy still passes the mismatched `Domain` \
                                through unchanged and the browser still drops the cookie.
                                2. **Run your dev frontend on a real subdomain instead of `localhost`.** Add a \
                                hosts-file entry pointing a subdomain of this API's parent domain (e.g. \
                                `dev.persiangulfwiki.ravensandrunes.me`) at `127.0.0.1`, and serve your dev \
                                frontend from there. This makes your local frontend genuinely same-site with the \
                                real API, so cookies work exactly as in production with no proxy rewriting needed.

                                Calling this API directly from bare `localhost` with no proxy and no hosts-file \
                                mapping is not supported — the `Domain` mismatch cannot be worked around from \
                                the browser or from request headers.
                                """);
    }

    @Bean
    OpenApiCustomizer tagOrderCustomizer() {
        return openApi -> {
            if (openApi.getTags() == null) {
                return;
            }
            List<Tag> tags = new ArrayList<>(openApi.getTags());
            tags.sort(Comparator.comparingInt(tag -> tagRank(tag.getName())));
            openApi.setTags(tags);
        };
    }

    private static int tagRank(String name) {
        int index = TAG_ORDER.indexOf(name);
        return index < 0 ? TAG_ORDER.size() : index;
    }

    // Free-form JSON fields (an article body, a subject change's before/after) are read as JsonNode, which
    // springdoc otherwise describes by its Java getters — including a nodeType enum the API never sends.
    @Bean
    OpenApiCustomizer jsonNodeSchemaCustomizer() {
        return openApi -> {
            if (openApi.getComponents() != null && openApi.getComponents().getSchemas() != null) {
                openApi.getComponents().getSchemas().computeIfPresent("JsonNode",
                        (_, _) -> new Schema<>().description("Any JSON value."));
            }
        };
    }

    // These two routes are registered by Spring Security's own oauth2Login() support, not by
    // a controller method in this codebase, so springdoc's annotation scan never sees them.
    // They're added here by hand so the Google sign-in flow shows up in the docs at all.
    @Bean
    OpenApiCustomizer oauth2FrameworkEndpointsCustomizer() {
        return openApi -> openApi.getPaths()
                .addPathItem("/oauth2/authorization/google", new PathItem()
                        .get(new Operation()
                                .addTagsItem("OAuth2")
                                .summary("Start Google sign-in")
                                .description("""
                                        Full-page browser redirect that starts signing in or registering with a \
                                        Google account. This is not something to call with `fetch`/`XHR` — \
                                        navigate the whole browser window to this URL (e.g. \
                                        `window.location.href = ...`) and let the browser follow the redirects. \
                                        No request body, headers, or query parameters are needed.

                                        The response redirects the browser to Google's consent screen. After \
                                        the user approves or denies, Google redirects the browser to the \
                                        callback endpoint below, which redirects again to one of this app's \
                                        own pages depending on the outcome.""")
                                .responses(new ApiResponses()
                                        .addApiResponse("302", new ApiResponse()
                                                .description(
                                                        "Redirects the browser to Google's consent screen.")
                                                .headers(Map.of("Location", new Header()
                                                        .description("Google's consent screen URL.")
                                                        .schema(new Schema<String>().type("string"))))))))
                .addPathItem("/login/oauth2/code/google", new PathItem()
                        .get(new Operation()
                                .addTagsItem("OAuth2")
                                .summary("Google sign-in callback")
                                .description("""
                                        Google redirects the browser here after the user approves or denies \
                                        consent. Nothing calls this endpoint directly — it only exists to be \
                                        the target of Google's own redirect from the sign-in URL above. The \
                                        `code` and `state` query parameters are supplied by Google; never set \
                                        them by hand.

                                        Once this endpoint finishes, it redirects the browser again, to one \
                                        of three app pages depending on outcome:
                                        - Signed in (existing account, or a Google account newly linked to a \
                                        matching email): the browser lands on the app already signed in, with \
                                        a session established via cookies.
                                        - Brand-new account with no password yet: the browser lands on a \
                                        password-setup page. From there, call \
                                        `POST /api/auth/oauth2/complete-registration` to finish registration.
                                        - Consent denied, or sign-in failed for any other reason: the browser \
                                        lands on an error page.

                                        In the first two outcomes the response also sets a new `XSRF-TOKEN` \
                                        cookie, and the previous one stops working (see "CSRF token lifetime" \
                                        above).

                                        The exact destination URLs are environment-specific and are not part \
                                        of this API's stable contract — only the three outcomes above are.""")
                                .addParametersItem(new Parameter()
                                        .name("code")
                                        .in("query")
                                        .required(false)
                                        .description("Authorization code issued by Google. Supplied by "
                                                + "Google's own redirect — never set this manually.")
                                        .schema(new Schema<String>().type("string")))
                                .addParametersItem(new Parameter()
                                        .name("state")
                                        .in("query")
                                        .required(false)
                                        .description("CSRF-protection value echoed back by Google. Supplied "
                                                + "by Google's own redirect — never set this manually.")
                                        .schema(new Schema<String>().type("string")))
                                .responses(new ApiResponses()
                                        .addApiResponse("302", new ApiResponse()
                                                .description("Redirects the browser to one of this app's own "
                                                        + "pages — signed in, password setup, or error. See "
                                                        + "the description above for which.")
                                                .headers(Map.of("Location", new Header()
                                                        .description("One of the app's own result pages.")
                                                        .schema(new Schema<String>().type("string"))))))));
    }
}
