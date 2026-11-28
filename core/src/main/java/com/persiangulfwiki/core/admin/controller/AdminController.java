package com.persiangulfwiki.core.admin.controller;

import com.persiangulfwiki.core.admin.dto.AdminUserListResponse;
import com.persiangulfwiki.core.admin.dto.AdminUserUpdateRequest;
import com.persiangulfwiki.core.admin.dto.RoleGrantRequest;
import com.persiangulfwiki.core.admin.dto.UserRoleFilter;
import com.persiangulfwiki.core.admin.dto.UserStatusRequest;
import com.persiangulfwiki.core.admin.service.AdminService;
import com.persiangulfwiki.core.common.dto.ApiResult;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import org.jspecify.annotations.Nullable;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@Tag(name = "Admin", description = "Admin-only user management: listing users, granting/revoking roles, and suspend/ban/reinstate")
@SecurityRequirement(name = "cookieAuth")
public class AdminController {

    private final AdminService adminService;
    private final MessageSource messageSource;

    @Operation(summary = "List users", description = "Admin only. Newest sign-up first. Filter by role with any "
            + "number of `role` values (a user matching any of them is listed), narrow by `blocked`, and search with `q`. "
            + "`counts` gives how many users each filter matches across all users, unaffected by the filters in this request.")
    @ApiResponse(responseCode = "200", description = "One page of matching users, the number matching across all pages, "
            + "and the per-filter counts.")
    @ApiResponse(responseCode = "401", description = "Access token cookie missing, invalid, or expired.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Either the account is authenticated but not an admin, or its email address "
            + "is not yet verified — both surface as a plain 403 with no way to distinguish them from the "
            + "response's status code alone; read `detail` for which one occurred.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "400", description = "`page` is negative, `size` is less than 1, `blocked` isn't true or "
            + "false, a `role` value isn't one of the allowed ones (`code` INVALID_USER_ROLE_FILTER), or `q` is shorter "
            + "than 2 or longer than 100 characters (`code` VALIDATION_FAILED, the failure in `errors`).", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Parameter(name = "page", description = "Zero-based page index. Must be 0 or greater.")
    @Parameter(name = "size", description = "Page size. Must be 1 or greater.")
    @Parameter(name = "role", description = "Repeatable, case-insensitive. Omit for every role.\n\n" + UserRoleFilter.VALUES_DOC)
    @Parameter(name = "blocked", description = "`true` lists only suspended or banned users, `false` only active ones. "
            + "Omit for both.")
    @Parameter(name = "q", description = "Optional search, 2 to 100 characters: lists users whose full name, username "
            + "or email contains it. Ignores case, accents, Arabic diacritics, spaces, half-spaces and punctuation, and "
            + "treats the Arabic and Persian forms of the same letter (ي/ی, ك/ک) and digits as equal. Combines with "
            + "`role` and `blocked`. A term made only of punctuation or spaces matches nobody.")
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/users")
    @ResponseStatus(HttpStatus.OK)
    public ApiResult<AdminUserListResponse> listUsers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(name = "role", required = false) @Nullable List<String> roles,
            @RequestParam(required = false) @Nullable Boolean blocked,
            @RequestParam(required = false) @Nullable
            @Size(min = 2, max = 100, message = "{validation.adminUserSearch.queryLength}") String q) {
        AdminUserListResponse data = adminService.listUsers(page, size, roles == null ? List.of() : roles,
                blocked == null ? null : !blocked, q);
        String message = messageSource.getMessage("success.adminUsersList", null, LocaleContextHolder.getLocale());
        return ApiResult.of(data, message);
    }

    @Operation(summary = "Grant or revoke a role", description = "Admin only. Granting a (role, expertise) pair the user already holds is a "
            + "409 conflict; revoking one they don't hold is a 404. Revoking the system's last "
            + "ADMIN is rejected with a 409, since nothing could grant the next one back. Every "
            + "grant/revoke of ADMIN itself is additionally logged at WARN level, on top of the "
            + "normal audit-log entry, since it's the highest-trust action in the system.")
    @ApiResponse(responseCode = "200", description = "Role grant/revoke applied. No payload — the response carries only a "
            + "confirmation message.")
    @ApiResponse(responseCode = "400", description = "Request failed field validation. `detail` is a fixed summary string "
            + "(\"validation failed\") — the actual failures are in the `errors` array, one entry per field with "
            + "`field` and `message`. `role` and `action` are required; `expertise` is one of ISLAND, PORT, "
            + "OIL_FIELD, SPECIES, STRAIT, FISHING_GROUND, PROVINCE and only meaningful for an "
            + "EXPERT_REVIEWER role — leave it null for a global "
            + "role such as MODERATOR or ADMIN. A `role`, `action` or `expertise` value outside its allowed set "
            + "(exact, upper case) is also a 400, but as an unreadable body: `code` is "
            + "HTTP_MESSAGE_NOT_READABLE and there is no `errors` array.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Access token cookie missing, invalid, or expired.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Either the account is authenticated but not an admin, or its email address "
            + "is not yet verified — both surface as a plain 403 with no way to distinguish them from the "
            + "response's status code alone; read `detail` for which one occurred.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "Target user not found, or (on revoke) the user doesn't hold that role.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Role already granted, or this revoke would leave zero ADMIN users.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true, description = "CSRF token. Call GET /api/auth/csrf first to receive the XSRF-TOKEN cookie, "
            + "then encode its value and send the encoded result in this header — see the API "
            + "description above for the required encoding algorithm; sending the raw cookie "
            + "value here is rejected.")
    // Revoking a role (including ADMIN itself) only stops *new* tokens from carrying it: an
    // access token issued before the revoke keeps working until it expires (up to
    // accessTokenTtlMinutes), since JwtAuthenticationFilter is stateless and doesn't re-check
    // the DB per request — same accepted latency window as AuthService.login's disabled-user
    // check.
    @PreAuthorize("hasRole('ADMIN')")
    @PatchMapping("/users/{id}/role")
    @ResponseStatus(HttpStatus.OK)
    public ApiResult<Void> updateRole(@PathVariable UUID id, @Valid @RequestBody RoleGrantRequest request) {
        adminService.grantOrRevokeRole(currentUserId(), id, request);
        String message = messageSource.getMessage("success.adminRoleUpdated", null, LocaleContextHolder.getLocale());
        return ApiResult.ofMessage(message);
    }

    @Operation(summary = "Suspend, ban, or reinstate a user", description = "Admin only. This codebase's `users` table only has a boolean `enabled` column "
            + "today — SUSPEND and BAN are administratively distinct but both persist as "
            + "enabled=false; REINSTATE sets enabled=true. Which of SUSPEND/BAN was requested "
            + "is preserved only in the audit log, not as separate persisted state.")
    @ApiResponse(responseCode = "200", description = "Status updated. No payload — the response carries only a "
            + "confirmation message.")
    @ApiResponse(responseCode = "400", description = "Request failed field validation. `detail` is a fixed summary string "
            + "(\"validation failed\") — the actual failure is in the `errors` array, one entry per field with "
            + "`field` and `message`. `action` (SUSPEND, BAN, or REINSTATE) is required.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Access token cookie missing, invalid, or expired.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Either the account is authenticated but not an admin, or its email address "
            + "is not yet verified — both surface as a plain 403 with no way to distinguish them from the "
            + "response's status code alone; read `detail` for which one occurred.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "Target user not found.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true, description = "CSRF token. Call GET /api/auth/csrf first to receive the XSRF-TOKEN cookie, "
            + "then encode its value and send the encoded result in this header — see the API "
            + "description above for the required encoding algorithm; sending the raw cookie "
            + "value here is rejected.")
    @PreAuthorize("hasRole('ADMIN')")
    @PatchMapping("/users/{id}/status")
    @ResponseStatus(HttpStatus.OK)
    public ApiResult<Void> updateStatus(@PathVariable UUID id, @Valid @RequestBody UserStatusRequest request) {
        adminService.updateStatus(currentUserId(), id, request);
        String message = messageSource.getMessage("success.adminStatusUpdated", null, LocaleContextHolder.getLocale());
        return ApiResult.ofMessage(message);
    }

    @Operation(summary = "Update a user's roles and status together", description = "Admin only. For an edit dialog "
            + "that saves roles and status with one button. All changes are applied or none are: if any role change "
            + "or the status change fails, nothing is saved. Role changes are applied in the order sent, with the "
            + "same rules as the single-role endpoint (granting a pair the user already holds is a 409, revoking one "
            + "they don't hold is a 404, revoking the last ADMIN is a 409). The status change works exactly like "
            + "the status endpoint. Send at least one of `roles` (up to 20 changes) or `status`.")
    @ApiResponse(responseCode = "200", description = "Every change was applied. No payload — the response carries "
            + "only a confirmation message.")
    @ApiResponse(responseCode = "400", description = "Request failed field validation (`code` VALIDATION_FAILED, the "
            + "failures in `errors`): neither `roles` nor `status` was sent, `roles` has more than 20 entries, or an "
            + "entry is missing `role`/`action` or the status is missing `action`. A `role`, `action` or `expertise` "
            + "value outside its allowed set (exact, upper case) is also a 400, but as an unreadable body: `code` is "
            + "HTTP_MESSAGE_NOT_READABLE and there is no `errors` array.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Access token cookie missing, invalid, or expired.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Either the account is authenticated but not an admin, or its email address "
            + "is not yet verified — both surface as a plain 403 with no way to distinguish them from the "
            + "response's status code alone; read `detail` for which one occurred.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "Target user not found, or a revoke names a role the user doesn't "
            + "hold. Nothing was saved.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "A grant names a role the user already holds, or a revoke would "
            + "leave zero ADMIN users. Nothing was saved.", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true, description = "CSRF token. Call GET /api/auth/csrf first to receive the XSRF-TOKEN cookie, "
            + "then encode its value and send the encoded result in this header — see the API "
            + "description above for the required encoding algorithm; sending the raw cookie "
            + "value here is rejected.")
    // Same token-latency caveat as updateRole: a revoke only affects newly issued tokens.
    @PreAuthorize("hasRole('ADMIN')")
    @PatchMapping("/users/{id}")
    @ResponseStatus(HttpStatus.OK)
    public ApiResult<Void> updateUser(@PathVariable UUID id, @Valid @RequestBody AdminUserUpdateRequest request) {
        adminService.updateUser(currentUserId(), id, request);
        String message = messageSource.getMessage("success.adminUserUpdated", null, LocaleContextHolder.getLocale());
        return ApiResult.ofMessage(message);
    }

    private UUID currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return UUID.fromString(authentication.getName());
    }
}
