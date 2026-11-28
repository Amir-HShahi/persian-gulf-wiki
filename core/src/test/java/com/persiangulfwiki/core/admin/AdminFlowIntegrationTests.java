package com.persiangulfwiki.core.admin;

import tools.jackson.databind.ObjectMapper;
import com.persiangulfwiki.core.TestcontainersConfiguration;
import com.persiangulfwiki.core.admin.dto.AdminUserUpdateRequest;
import com.persiangulfwiki.core.admin.dto.GrantAction;
import com.persiangulfwiki.core.admin.dto.RoleGrantRequest;
import com.persiangulfwiki.core.admin.dto.UserStatusAction;
import com.persiangulfwiki.core.admin.dto.UserStatusRequest;
import com.persiangulfwiki.core.auth.dto.LoginRequest;
import com.persiangulfwiki.core.auth.dto.RegisterRequest;
import com.persiangulfwiki.core.subject.entity.SubjectKind;
import com.persiangulfwiki.core.user.entity.Role;
import com.persiangulfwiki.core.user.entity.User;
import com.persiangulfwiki.core.user.entity.UserRole;
import com.persiangulfwiki.core.user.repository.UserRepository;
import com.persiangulfwiki.core.user.repository.UserRoleRepository;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Comparator;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static com.persiangulfwiki.core.CsrfTestSupport.xsrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class AdminFlowIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserRoleRepository userRoleRepository;

    // No ADMIN_BOOTSTRAP_* env vars are set for this test context, so no admin exists yet —
    // seed one directly via the repositories, the same way AuthFlowIntegrationTests seeds a
    // disabled user, rather than depending on AdminBootstrapRunner (covered separately by
    // AdminBootstrapIntegrationTests).
    private User seedAdmin(String email, String username) throws Exception {
        registerContributor(username, email);
        User user = userRepository.findByEmail(email).orElseThrow();
        userRoleRepository.save(UserRole.builder().user(user).role(Role.ADMIN).build());

        // EmailVerificationRequiredFilter blocks unverified sessions from every endpoint
        // except a small allowlist that doesn't include /api/admin/**, so the acting admin's
        // own account needs emailVerified=true or every admin call in this test would 403
        // before ever reaching the @PreAuthorize check.
        user.setEmailVerified(true);
        userRepository.save(user);
        return user;
    }

    private void registerContributor(String username, String email) throws Exception {
        RegisterRequest register = new RegisterRequest(username, email, "Correct-Horse1!");
        mockMvc.perform(post("/api/auth/register")
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(register)))
                .andExpect(status().isCreated());
    }

    private Cookie loginAccessCookie(String email) throws Exception {
        LoginRequest login = new LoginRequest(email, "Correct-Horse1!");
        return mockMvc.perform(post("/api/auth/login")
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(login)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie("access_token");
    }

    private Cookie fetchCsrfCookie() throws Exception {
        Cookie csrfCookie = mockMvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isNoContent())
                .andReturn().getResponse().getCookie("XSRF-TOKEN");
        assertThat(csrfCookie).isNotNull();
        return csrfCookie;
    }

    // Mirrors AuthFlowIntegrationTests.maskCsrfToken: SecurityConfig wires the CSRF token
    // repository directly rather than via .spa(), so the default
    // XorCsrfTokenRequestAttributeHandler BREACH-masks the header value against the raw
    // cookie token.
    private String maskCsrfToken(String rawToken) {
        byte[] tokenBytes = rawToken.getBytes(StandardCharsets.UTF_8);
        byte[] random = new byte[tokenBytes.length];
        new SecureRandom().nextBytes(random);
        byte[] xored = new byte[tokenBytes.length];
        for (int i = 0; i < tokenBytes.length; i++) {
            xored[i] = (byte) (random[i] ^ tokenBytes[i]);
        }
        byte[] combined = new byte[random.length + xored.length];
        System.arraycopy(random, 0, combined, 0, random.length);
        System.arraycopy(xored, 0, combined, random.length, xored.length);
        return Base64.getUrlEncoder().encodeToString(combined);
    }

    @Test
    void nonAdminHittingAnyAdminEndpointIsForbidden() throws Exception {
        registerContributor("afalice", "af-alice@example.com");
        Cookie accessCookie = loginAccessCookie("af-alice@example.com");

        mockMvc.perform(get("/api/admin/users").cookie(accessCookie))
                .andExpect(status().isForbidden());

        Cookie csrfCookie = fetchCsrfCookie();
        RoleGrantRequest grant = new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + java.util.UUID.randomUUID() + "/role")
                        .cookie(accessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grant)))
                .andExpect(status().isForbidden());

        UserStatusRequest suspend = new UserStatusRequest(UserStatusAction.SUSPEND);
        mockMvc.perform(patch("/api/admin/users/" + java.util.UUID.randomUUID() + "/status")
                        .cookie(accessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(suspend)))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminGrantsModeratorAndGrantedUserSubsequentLoginReflectsIt() throws Exception {
        seedAdmin("admin1@example.com", "admin1");
        Cookie adminAccessCookie = loginAccessCookie("admin1@example.com");

        registerContributor("afbob", "af-bob@example.com");
        User bob = userRepository.findByEmail("af-bob@example.com").orElseThrow();

        Cookie csrfCookie = fetchCsrfCookie();
        RoleGrantRequest grant = new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + bob.getId() + "/role")
                        .cookie(adminAccessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grant)))
                .andExpect(status().isOk());

        Cookie bobAccessCookie = loginAccessCookie("af-bob@example.com");
        mockMvc.perform(get("/api/users/me").cookie(bobAccessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles", org.hamcrest.Matchers.hasItem("MODERATOR")));
    }

    @Test
    void grantingSameRoleTwiceIsConflict() throws Exception {
        seedAdmin("admin2@example.com", "admin2");
        Cookie adminAccessCookie = loginAccessCookie("admin2@example.com");

        registerContributor("afcarol", "af-carol@example.com");
        User carol = userRepository.findByEmail("af-carol@example.com").orElseThrow();

        Cookie csrfCookie = fetchCsrfCookie();
        RoleGrantRequest grant = new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + carol.getId() + "/role")
                        .cookie(adminAccessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grant)))
                .andExpect(status().isOk());

        mockMvc.perform(patch("/api/admin/users/" + carol.getId() + "/role")
                        .cookie(adminAccessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grant)))
                .andExpect(status().isConflict());
    }

    @Test
    void soleAdminCannotRevokeTheirOwnAdminRole() throws Exception {
        User admin = seedAdmin("admin3@example.com", "admin3");

        // Other tests in this class each seed their own admin against the same
        // Testcontainers Postgres instance (no @Transactional rollback between methods, and
        // JUnit doesn't guarantee execution order), so "sole admin" has to be enforced
        // explicitly here rather than assumed from this test's own setup alone.
        userRoleRepository.findAll().stream()
                .filter(userRole -> userRole.getRole() == Role.ADMIN && !userRole.getUser().getId().equals(admin.getId()))
                .forEach(userRoleRepository::delete);
        assertThat(userRoleRepository.countByRole(Role.ADMIN)).isEqualTo(1L);

        Cookie adminAccessCookie = loginAccessCookie("admin3@example.com");

        Cookie csrfCookie = fetchCsrfCookie();
        RoleGrantRequest revoke = new RoleGrantRequest(Role.ADMIN, null, GrantAction.REVOKE);
        mockMvc.perform(patch("/api/admin/users/" + admin.getId() + "/role")
                        .cookie(adminAccessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(revoke)))
                .andExpect(status().isConflict());

        assertThat(userRoleRepository.findByUserId(admin.getId()))
                .anyMatch(userRole -> userRole.getRole() == Role.ADMIN);
    }

    @Test
    void adminSuspendsUserAndThatUsersLoginIsThenRejected() throws Exception {
        seedAdmin("admin4@example.com", "admin4");
        Cookie adminAccessCookie = loginAccessCookie("admin4@example.com");

        registerContributor("afdave", "af-dave@example.com");
        User dave = userRepository.findByEmail("af-dave@example.com").orElseThrow();

        Cookie csrfCookie = fetchCsrfCookie();
        UserStatusRequest suspend = new UserStatusRequest(UserStatusAction.SUSPEND);
        mockMvc.perform(patch("/api/admin/users/" + dave.getId() + "/status")
                        .cookie(adminAccessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(suspend)))
                .andExpect(status().isOk());

        LoginRequest login = new LoginRequest("af-dave@example.com", "Correct-Horse1!");
        mockMvc.perform(post("/api/auth/login")
                        .with(xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(login)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
    }

    // RoleHierarchy interaction edge cases: multi-role users against
    // ROLE_ADMIN > ROLE_MODERATOR. Each test below issues a fresh access token (login or
    // refresh) after any role change, since JwtAuthenticationFilter builds authorities
    // solely from the token's own role claim — the hierarchy is expanded live by
    // DefaultMethodSecurityExpressionHandler at @PreAuthorize evaluation time from whatever
    // authorities that token carries, never baked into the token itself.

    @Test
    void moderatorOnlyUserCannotReachAdminOnlyEndpoint() throws Exception {
        seedAdmin("admin6@example.com", "admin6");
        Cookie adminAccessCookie = loginAccessCookie("admin6@example.com");

        registerContributor("affrank", "af-frank@example.com");
        User frank = userRepository.findByEmail("af-frank@example.com").orElseThrow();

        Cookie csrfCookie = fetchCsrfCookie();
        RoleGrantRequest grantModerator = new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + frank.getId() + "/role")
                        .cookie(adminAccessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grantModerator)))
                .andExpect(status().isOk());

        // The hierarchy is directional (ADMIN > MODERATOR means ADMIN implies MODERATOR,
        // never the reverse) — a MODERATOR-only user must still be rejected here, confirming
        // it wasn't accidentally configured backwards.
        Cookie frankAccessCookie = loginAccessCookie("af-frank@example.com");
        Cookie frankCsrfCookie = fetchCsrfCookie();
        RoleGrantRequest grantSomeoneElse = new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + java.util.UUID.randomUUID() + "/role")
                        .cookie(frankAccessCookie, frankCsrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(frankCsrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grantSomeoneElse)))
                .andExpect(status().isForbidden());
    }

    @Test
    void moderatorPlusExpertReviewerWithoutAdminCannotReachAdminOnlyEndpoint() throws Exception {
        seedAdmin("admin7@example.com", "admin7");
        Cookie adminAccessCookie = loginAccessCookie("admin7@example.com");

        registerContributor("afgrace", "af-grace@example.com");
        User grace = userRepository.findByEmail("af-grace@example.com").orElseThrow();

        Cookie csrfCookie = fetchCsrfCookie();
        RoleGrantRequest grantModerator = new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + grace.getId() + "/role")
                        .cookie(adminAccessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grantModerator)))
                .andExpect(status().isOk());

        Cookie csrfCookie2 = fetchCsrfCookie();
        RoleGrantRequest grantExpertReviewer = new RoleGrantRequest(Role.EXPERT_REVIEWER, SubjectKind.SPECIES, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + grace.getId() + "/role")
                        .cookie(adminAccessCookie, csrfCookie2)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie2.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grantExpertReviewer)))
                .andExpect(status().isOk());

        // EXPERT_REVIEWER is deliberately absent from the hierarchy (RoleHierarchyConfig) —
        // combining it with MODERATOR must not accidentally fold it into the ADMIN/MODERATOR
        // ladder.
        Cookie graceAccessCookie = loginAccessCookie("af-grace@example.com");
        mockMvc.perform(get("/api/users/me").cookie(graceAccessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles", org.hamcrest.Matchers.hasItem("MODERATOR")))
                .andExpect(jsonPath("$.data.roles", org.hamcrest.Matchers.hasItem("EXPERT_REVIEWER")));

        Cookie graceCsrfCookie = fetchCsrfCookie();
        RoleGrantRequest grantSomeoneElse = new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + java.util.UUID.randomUUID() + "/role")
                        .cookie(graceAccessCookie, graceCsrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(graceCsrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grantSomeoneElse)))
                .andExpect(status().isForbidden());
    }

    @Test
    void revokedAdminsFreshlyIssuedTokenNoLongerPassesModeratorHierarchyCheck() throws Exception {
        seedAdmin("admin8@example.com", "admin8");
        Cookie superAdminCookie = loginAccessCookie("admin8@example.com");

        // Henry gets ADMIN directly (never separately granted MODERATOR), so once ADMIN is
        // revoked he has no role left to reach a MODERATOR-gated check through — only
        // through the (now inapplicable) hierarchy.
        registerContributor("afhenry", "af-henry@example.com");
        User henry = userRepository.findByEmail("af-henry@example.com").orElseThrow();
        // /api/admin/** is behind EmailVerificationRequiredFilter same as any other endpoint,
        // and this test's assertions are about the hierarchy, not email verification — so
        // verify Henry upfront, same as seedAdmin does for the acting admin.
        henry.setEmailVerified(true);
        userRepository.save(henry);

        Cookie csrfCookie = fetchCsrfCookie();
        RoleGrantRequest grantAdmin = new RoleGrantRequest(Role.ADMIN, null, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + henry.getId() + "/role")
                        .cookie(superAdminCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grantAdmin)))
                .andExpect(status().isOk());

        Cookie henryAccessCookie = loginAccessCookie("af-henry@example.com");
        mockMvc.perform(get("/api/admin/users").cookie(henryAccessCookie))
                .andExpect(status().isOk());

        Cookie csrfCookie2 = fetchCsrfCookie();
        RoleGrantRequest revokeAdmin = new RoleGrantRequest(Role.ADMIN, null, GrantAction.REVOKE);
        mockMvc.perform(patch("/api/admin/users/" + henry.getId() + "/role")
                        .cookie(superAdminCookie, csrfCookie2)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie2.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(revokeAdmin)))
                .andExpect(status().isOk());

        // The access token Henry already holds still carries the old role claim and keeps
        // working until it expires (JwtAuthenticationFilter is stateless — see the comment
        // at AdminController's role endpoint), so asserting it fails here would test an
        // unrealistic instant-revocation model the JWT architecture doesn't provide. What's
        // actually guaranteed is that his NEXT issued token no longer grants access.
        Cookie henryFreshAccessCookie = loginAccessCookie("af-henry@example.com");

        mockMvc.perform(get("/api/admin/users").cookie(henryFreshAccessCookie))
                .andExpect(status().isForbidden());
    }

    @Test
    void grantedAdminsFreshlyIssuedTokenPassesBothAdminAndHierarchyDerivedModeratorChecks() throws Exception {
        seedAdmin("admin9@example.com", "admin9");
        Cookie superAdminCookie = loginAccessCookie("admin9@example.com");

        registerContributor("afiris", "af-iris@example.com");
        User iris = userRepository.findByEmail("af-iris@example.com").orElseThrow();
        iris.setEmailVerified(true);
        userRepository.save(iris);

        Cookie csrfCookie = fetchCsrfCookie();
        RoleGrantRequest grantAdmin = new RoleGrantRequest(Role.ADMIN, null, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + iris.getId() + "/role")
                        .cookie(superAdminCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grantAdmin)))
                .andExpect(status().isOk());

        // Iris's next issued token must pass a direct hasRole('ADMIN') check (the role she
        // was actually granted) as well as a hasRole('MODERATOR') check she only reaches via
        // the hierarchy — the positive-direction mirror of the negative cases above.
        Cookie irisAccessCookie = loginAccessCookie("af-iris@example.com");
        mockMvc.perform(get("/api/admin/users").cookie(irisAccessCookie))
                .andExpect(status().isOk());

        Cookie irisCsrfCookie = fetchCsrfCookie();
        RoleGrantRequest grantSomeoneElse = new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + java.util.UUID.randomUUID() + "/role")
                        .cookie(irisAccessCookie, irisCsrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(irisCsrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grantSomeoneElse)))
                .andExpect(status().isNotFound());
    }

    // expertise scopes an EXPERT_REVIEWER grant to one subject kind: it is stored and listed as
    // that kind, a revoke has to name the same kind to find the grant, and a value that is not a
    // subject kind (the free-form strings entityType used to take) is refused before anything
    // is stored.
    @Test
    void expertReviewerGrantIsScopedToItsExpertise() throws Exception {
        seedAdmin("admin10@example.com", "admin10");
        Cookie adminAccessCookie = loginAccessCookie("admin10@example.com");

        registerContributor("afjudy", "af-judy@example.com");
        User judy = userRepository.findByEmail("af-judy@example.com").orElseThrow();
        String rolePath = "/api/admin/users/" + judy.getId() + "/role";

        Cookie csrfCookie = fetchCsrfCookie();
        RoleGrantRequest grant = new RoleGrantRequest(Role.EXPERT_REVIEWER, SubjectKind.SPECIES, GrantAction.GRANT);
        mockMvc.perform(patch(rolePath)
                        .cookie(adminAccessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grant)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/users").param("size", "1000").cookie(adminAccessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(userRepository.count()))
                .andExpect(jsonPath("$.data.items[?(@.id == '" + judy.getId() + "')].roles[?(@.role == 'EXPERT_REVIEWER')].expertise",
                        org.hamcrest.Matchers.contains("SPECIES")));

        RoleGrantRequest revokeOtherKind = new RoleGrantRequest(Role.EXPERT_REVIEWER, SubjectKind.PORT, GrantAction.REVOKE);
        mockMvc.perform(patch(rolePath)
                        .cookie(adminAccessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(revokeOtherKind)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ROLE_NOT_GRANTED"));

        mockMvc.perform(patch(rolePath)
                        .cookie(adminAccessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"EXPERT_REVIEWER\",\"expertise\":\"Species\",\"action\":\"GRANT\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("HTTP_MESSAGE_NOT_READABLE"));

        assertThat(userRoleRepository.findByUserId(judy.getId()))
                .filteredOn(userRole -> userRole.getRole() == Role.EXPERT_REVIEWER)
                .extracting(UserRole::getExpertise)
                .containsExactly(SubjectKind.SPECIES);
    }

    @Test
    void userListFiltersByAnyOfTheRolesAndNarrowsByBlocked() throws Exception {
        seedAdmin("admin-filter@example.com", "adminfilter");
        Cookie adminAccessCookie = loginAccessCookie("admin-filter@example.com");

        registerContributor("affmod", "aff-mod@example.com");
        registerContributor("affexpert", "aff-expert@example.com");
        registerContributor("affplain", "aff-plain@example.com");
        registerContributor("affbanned", "aff-banned@example.com");
        User moderator = userRepository.findByEmail("aff-mod@example.com").orElseThrow();
        User expert = userRepository.findByEmail("aff-expert@example.com").orElseThrow();
        User plain = userRepository.findByEmail("aff-plain@example.com").orElseThrow();
        User banned = userRepository.findByEmail("aff-banned@example.com").orElseThrow();
        User admin = userRepository.findByEmail("admin-filter@example.com").orElseThrow();
        userRoleRepository.save(UserRole.builder().user(moderator).role(Role.MODERATOR).build());
        // Two expertise rows still make one expert reviewer.
        userRoleRepository.save(UserRole.builder().user(expert).role(Role.EXPERT_REVIEWER).expertise(SubjectKind.PORT).build());
        userRoleRepository.save(UserRole.builder().user(expert).role(Role.EXPERT_REVIEWER).expertise(SubjectKind.ISLAND).build());
        userRoleRepository.save(UserRole.builder().user(banned).role(Role.MODERATOR).build());
        banned.setEnabled(false);
        userRepository.save(banned);
        plain.setFullName("Plain Person");
        userRepository.save(plain);

        String moderatorOrExpert = mockMvc.perform(get("/api/admin/users").param("size", "10000")
                        .param("role", "moderator").param("role", "EXPERT_REVIEWER").cookie(adminAccessCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(moderatorOrExpert, "$.data.items[*].id");
        assertThat(ids).contains(moderator.getId().toString(), expert.getId().toString(), banned.getId().toString())
                .doesNotContain(plain.getId().toString(), admin.getId().toString())
                .doesNotHaveDuplicates();

        mockMvc.perform(get("/api/admin/users").param("size", "10000")
                        .param("role", "MODERATOR").param("blocked", "true").cookie(adminAccessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[?(@.id == '" + banned.getId() + "')]").isNotEmpty())
                .andExpect(jsonPath("$.data.items[?(@.id == '" + moderator.getId() + "')]").isEmpty())
                .andExpect(jsonPath("$.data.items[?(@.enabled == true)]").isEmpty());

        mockMvc.perform(get("/api/admin/users").param("size", "10000").param("role", "CONTRIBUTOR")
                        .cookie(adminAccessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[?(@.id == '" + plain.getId() + "')].displayName",
                        contains("Plain Person")))
                .andExpect(jsonPath("$.data.items[?(@.id == '" + plain.getId() + "')].avatarUrl",
                        contains(nullValue())))
                .andExpect(jsonPath("$.data.items[?(@.id == '" + moderator.getId() + "')]").isEmpty())
                .andExpect(jsonPath("$.data.items[?(@.id == '" + admin.getId() + "')]").isEmpty());

        // Counts ignore the request's filter and match what each single filter lists.
        String all = mockMvc.perform(get("/api/admin/users").param("size", "1").param("role", "ADMIN")
                        .cookie(adminAccessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.counts.all").value(userRepository.count()))
                .andReturn().getResponse().getContentAsString();
        Number adminCount = JsonPath.read(all, "$.data.counts.admin");
        Number adminTotal = JsonPath.read(all, "$.data.total");
        assertThat(adminTotal.longValue()).isEqualTo(adminCount.longValue());
        for (String[] filter : new String[][] {{"MODERATOR", "moderator"}, {"EXPERT_REVIEWER", "expertReviewer"},
                {"CONTRIBUTOR", "contributor"}}) {
            String body = mockMvc.perform(get("/api/admin/users").param("role", filter[0]).cookie(adminAccessCookie))
                    .andReturn().getResponse().getContentAsString();
            Number total = JsonPath.read(body, "$.data.total");
            Number count = JsonPath.read(body, "$.data.counts." + filter[1]);
            assertThat(total.longValue()).as(filter[0]).isEqualTo(count.longValue());
        }
        String blocked = mockMvc.perform(get("/api/admin/users").param("blocked", "true").cookie(adminAccessCookie))
                .andReturn().getResponse().getContentAsString();
        Number blockedTotal = JsonPath.read(blocked, "$.data.total");
        Number blockedCount = JsonPath.read(blocked, "$.data.counts.blocked");
        assertThat(blockedTotal.longValue()).isEqualTo(blockedCount.longValue()).isPositive();

        // Newest sign-up first.
        String newest = mockMvc.perform(get("/api/admin/users").param("size", "10000").cookie(adminAccessCookie))
                .andReturn().getResponse().getContentAsString();
        List<String> createdAt = JsonPath.read(newest, "$.data.items[*].createdAt");
        assertThat(createdAt.stream().map(Instant::parse).toList())
                .isSortedAccordingTo(Comparator.reverseOrder());
    }

    @Test
    void userListRejectsAnUnknownRoleFilter() throws Exception {
        seedAdmin("admin-badrole@example.com", "adminbadrole");
        Cookie adminAccessCookie = loginAccessCookie("admin-badrole@example.com");

        mockMvc.perform(get("/api/admin/users").param("role", "ADMIN").param("role", "OWNER").cookie(adminAccessCookie))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_USER_ROLE_FILTER"));
        mockMvc.perform(get("/api/admin/users").param("page", "-1").cookie(adminAccessCookie))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PAGING_PARAMETERS"));
    }

    @Test
    void userListSearchMatchesNameUsernameAndEmailAcrossLetterVariants() throws Exception {
        seedAdmin("admin-search@example.com", "adminsearch");
        Cookie adminAccessCookie = loginAccessCookie("admin-search@example.com");

        registerContributor("qsrch-zahra", "z.moradi.qsrch@example.com");
        registerContributor("qsrch-other", "other-qsrch@example.com");
        registerContributor("qsrch-banned", "banned-qsrch@example.com");
        User zahra = userRepository.findByEmail("z.moradi.qsrch@example.com").orElseThrow();
        User other = userRepository.findByEmail("other-qsrch@example.com").orElseThrow();
        User banned = userRepository.findByEmail("banned-qsrch@example.com").orElseThrow();
        zahra.setFullName("زهرا مرادی");
        userRepository.save(zahra);
        other.setFullName("Rate 100%% sure");
        userRepository.save(other);
        userRoleRepository.save(UserRole.builder().user(banned).role(Role.MODERATOR).build());
        banned.setEnabled(false);
        userRepository.save(banned);

        // Arabic ي for Persian ی, the space dropped, the username's case and the email's local part.
        for (String q : List.of("زهرا مرادي", "زهرامرادی", "QSRCH-ZAHRA", "z.moradi.qsrch")) {
            mockMvc.perform(get("/api/admin/users").param("q", q).cookie(adminAccessCookie))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items[*].id").value(contains(zahra.getId().toString())))
                    .andExpect(jsonPath("$.data.total").value(1));
        }

        String unfiltered = mockMvc.perform(get("/api/admin/users").cookie(adminAccessCookie))
                .andReturn().getResponse().getContentAsString();
        Number allUsers = JsonPath.read(unfiltered, "$.data.total");
        mockMvc.perform(get("/api/admin/users").param("q", "qsrch").cookie(adminAccessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.counts.all").value(allUsers.longValue()));

        // q ANDs onto role and blocked.
        mockMvc.perform(get("/api/admin/users").param("q", "qsrch").param("role", "MODERATOR")
                        .param("blocked", "true").cookie(adminAccessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id").value(contains(banned.getId().toString())))
                .andExpect(jsonPath("$.data.total").value(1));

        // % is not a wildcard; a term that folds to nothing matches nobody; a blank one is no search.
        mockMvc.perform(get("/api/admin/users").param("q", "%%").cookie(adminAccessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id").value(contains(other.getId().toString())));
        mockMvc.perform(get("/api/admin/users").param("q", "__").cookie(adminAccessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(0)))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/api/admin/users").param("q", "   ").cookie(adminAccessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(allUsers.longValue()));
    }

    @Test
    void userListRejectsASearchTermOutsideTheLengthBounds() throws Exception {
        seedAdmin("admin-badsearch@example.com", "adminbadsearch");
        Cookie adminAccessCookie = loginAccessCookie("admin-badsearch@example.com");

        for (String q : List.of("a", "a".repeat(101))) {
            mockMvc.perform(get("/api/admin/users").param("q", q).cookie(adminAccessCookie))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors", hasSize(1)));
        }
        mockMvc.perform(get("/api/admin/users").param("q", "a".repeat(100)).cookie(adminAccessCookie))
                .andExpect(status().isOk());
    }

    // V21 widened the expertise CHECK alongside SubjectKind; without that, each grant below would
    // fail at the insert as a constraint error.
    @Test
    void expertReviewerCanBeScopedToTheNewerKinds() throws Exception {
        seedAdmin("admin11@example.com", "admin11");
        Cookie adminAccessCookie = loginAccessCookie("admin11@example.com");

        registerContributor("afkate", "af-kate@example.com");
        User kate = userRepository.findByEmail("af-kate@example.com").orElseThrow();
        Cookie csrfCookie = fetchCsrfCookie();

        for (SubjectKind kind : List.of(SubjectKind.STRAIT, SubjectKind.FISHING_GROUND, SubjectKind.PROVINCE)) {
            RoleGrantRequest grant = new RoleGrantRequest(Role.EXPERT_REVIEWER, kind, GrantAction.GRANT);
            mockMvc.perform(patch("/api/admin/users/" + kate.getId() + "/role")
                            .cookie(adminAccessCookie, csrfCookie)
                            .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(grant)))
                    .andExpect(status().isOk());
        }

        assertThat(userRoleRepository.findByUserId(kate.getId()))
                .filteredOn(userRole -> userRole.getRole() == Role.EXPERT_REVIEWER)
                .extracting(UserRole::getExpertise)
                .containsExactlyInAnyOrder(SubjectKind.STRAIT, SubjectKind.FISHING_GROUND, SubjectKind.PROVINCE);
    }

    private ResultActions patchUser(UUID userId, Cookie accessCookie, Object body) throws Exception {
        Cookie csrfCookie = fetchCsrfCookie();
        return mockMvc.perform(patch("/api/admin/users/" + userId)
                .cookie(accessCookie, csrfCookie)
                .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    @Test
    void combinedUpdateAppliesRoleChangesAndStatusInOneRequest() throws Exception {
        seedAdmin("admin-combined6@example.com", "admincombined6");
        Cookie adminAccessCookie = loginAccessCookie("admin-combined6@example.com");

        registerContributor("acfrank", "ac-frank@example.com");
        User frank = userRepository.findByEmail("ac-frank@example.com").orElseThrow();

        AdminUserUpdateRequest update = new AdminUserUpdateRequest(
                List.of(new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT),
                        new RoleGrantRequest(Role.EXPERT_REVIEWER, SubjectKind.ISLAND, GrantAction.GRANT)),
                new UserStatusRequest(UserStatusAction.SUSPEND));
        patchUser(frank.getId(), adminAccessCookie, update)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").isNotEmpty());

        assertThat(userRoleRepository.findByUserId(frank.getId()))
                .extracting(UserRole::getRole, UserRole::getExpertise)
                .contains(tuple(Role.MODERATOR, null), tuple(Role.EXPERT_REVIEWER, SubjectKind.ISLAND));
        assertThat(userRepository.findById(frank.getId()).orElseThrow().isEnabled()).isFalse();

        // Status alone through the combined endpoint, then the single-purpose status endpoint
        // still works alongside it.
        patchUser(frank.getId(), adminAccessCookie,
                new AdminUserUpdateRequest(null, new UserStatusRequest(UserStatusAction.REINSTATE)))
                .andExpect(status().isOk());
        assertThat(userRepository.findById(frank.getId()).orElseThrow().isEnabled()).isTrue();

        Cookie csrfCookie = fetchCsrfCookie();
        mockMvc.perform(patch("/api/admin/users/" + frank.getId() + "/status")
                        .cookie(adminAccessCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", maskCsrfToken(csrfCookie.getValue()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UserStatusRequest(UserStatusAction.BAN))))
                .andExpect(status().isOk());
        assertThat(userRepository.findById(frank.getId()).orElseThrow().isEnabled()).isFalse();
    }

    @Test
    void combinedUpdateSavesNothingWhenAnyChangeFails() throws Exception {
        seedAdmin("admin-combined7@example.com", "admincombined7");
        Cookie adminAccessCookie = loginAccessCookie("admin-combined7@example.com");

        registerContributor("acgrace", "ac-grace@example.com");
        User grace = userRepository.findByEmail("ac-grace@example.com").orElseThrow();
        userRoleRepository.save(UserRole.builder().user(grace).role(Role.MODERATOR).build());

        // The ISLAND grant succeeds first, then the duplicate MODERATOR grant fails.
        AdminUserUpdateRequest conflicting = new AdminUserUpdateRequest(
                List.of(new RoleGrantRequest(Role.EXPERT_REVIEWER, SubjectKind.ISLAND, GrantAction.GRANT),
                        new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT)),
                new UserStatusRequest(UserStatusAction.BAN));
        patchUser(grace.getId(), adminAccessCookie, conflicting)
                .andExpect(status().isConflict());

        AdminUserUpdateRequest missingRole = new AdminUserUpdateRequest(
                List.of(new RoleGrantRequest(Role.EXPERT_REVIEWER, SubjectKind.PORT, GrantAction.GRANT),
                        new RoleGrantRequest(Role.ADMIN, null, GrantAction.REVOKE)),
                null);
        patchUser(grace.getId(), adminAccessCookie, missingRole)
                .andExpect(status().isNotFound());

        assertThat(userRoleRepository.findByUserId(grace.getId()))
                .noneMatch(userRole -> userRole.getRole() == Role.EXPERT_REVIEWER);
        assertThat(userRepository.findById(grace.getId()).orElseThrow().isEnabled()).isTrue();

        patchUser(UUID.randomUUID(), adminAccessCookie,
                new AdminUserUpdateRequest(null, new UserStatusRequest(UserStatusAction.SUSPEND)))
                .andExpect(status().isNotFound());
    }

    @Test
    void combinedUpdateRejectsAnEmptyOrOversizedRequest() throws Exception {
        seedAdmin("admin-combined8@example.com", "admincombined8");
        Cookie adminAccessCookie = loginAccessCookie("admin-combined8@example.com");

        registerContributor("acheidi", "ac-heidi@example.com");
        User heidi = userRepository.findByEmail("ac-heidi@example.com").orElseThrow();

        patchUser(heidi.getId(), adminAccessCookie, new AdminUserUpdateRequest(List.of(), null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors", hasSize(1)));

        List<RoleGrantRequest> tooMany = Collections.nCopies(AdminUserUpdateRequest.MAX_ROLE_CHANGES + 1,
                new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT));
        patchUser(heidi.getId(), adminAccessCookie, new AdminUserUpdateRequest(tooMany, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        patchUser(heidi.getId(), adminAccessCookie, new AdminUserUpdateRequest(
                List.of(new RoleGrantRequest(null, null, GrantAction.GRANT)), new UserStatusRequest(null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(2)));

        assertThat(userRoleRepository.findByUserId(heidi.getId()))
                .noneMatch(userRole -> userRole.getRole() == Role.MODERATOR);
    }

    @Test
    void combinedUpdateIsForbiddenForNonAdminsAndWithoutCsrfToken() throws Exception {
        seedAdmin("admin-combined9@example.com", "admincombined9");
        Cookie adminAccessCookie = loginAccessCookie("admin-combined9@example.com");

        registerContributor("acivan", "ac-ivan@example.com");
        User ivan = userRepository.findByEmail("ac-ivan@example.com").orElseThrow();
        // Verified, so the 403 below comes from the admin check, not the email-verification gate.
        ivan.setEmailVerified(true);
        userRepository.save(ivan);
        Cookie ivanAccessCookie = loginAccessCookie("ac-ivan@example.com");

        AdminUserUpdateRequest selfPromotion = new AdminUserUpdateRequest(
                List.of(new RoleGrantRequest(Role.ADMIN, null, GrantAction.GRANT)), null);
        patchUser(ivan.getId(), ivanAccessCookie, selfPromotion)
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/admin/users/" + ivan.getId())
                        .cookie(adminAccessCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(selfPromotion)))
                .andExpect(status().isForbidden());

        assertThat(userRoleRepository.findByUserId(ivan.getId()))
                .noneMatch(userRole -> userRole.getRole() == Role.ADMIN);
    }

    @Test
    void mutatingAdminEndpointsWithoutCsrfTokenAreForbidden() throws Exception {
        User admin = seedAdmin("admin5@example.com", "admin5");
        Cookie adminAccessCookie = loginAccessCookie("admin5@example.com");

        registerContributor("aferin", "af-erin@example.com");
        User erin = userRepository.findByEmail("af-erin@example.com").orElseThrow();

        RoleGrantRequest grant = new RoleGrantRequest(Role.MODERATOR, null, GrantAction.GRANT);
        mockMvc.perform(patch("/api/admin/users/" + erin.getId() + "/role")
                        .cookie(adminAccessCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(grant)))
                .andExpect(status().isForbidden());

        UserStatusRequest suspend = new UserStatusRequest(UserStatusAction.SUSPEND);
        mockMvc.perform(patch("/api/admin/users/" + erin.getId() + "/status")
                        .cookie(adminAccessCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(suspend)))
                .andExpect(status().isForbidden());

        RoleGrantRequest revoke = new RoleGrantRequest(Role.ADMIN, null, GrantAction.REVOKE);
        mockMvc.perform(patch("/api/admin/users/" + admin.getId() + "/role")
                        .cookie(adminAccessCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(revoke)))
                .andExpect(status().isForbidden());
    }
}
