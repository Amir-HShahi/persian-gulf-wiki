package com.persiangulfwiki.core.admin.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import java.util.List;

public record AdminUserUpdateRequest(
        @Schema(description = "Role grants/revokes, applied in order. Omit or leave empty to keep the user's roles.")
        @Size(max = AdminUserUpdateRequest.MAX_ROLE_CHANGES, message = "{validation.adminUserUpdate.tooManyRoleChanges}")
        @Nullable List<@Valid @NotNull RoleGrantRequest> roles,
        @Schema(description = "Status change. Omit to keep the user's status.")
        @Valid @Nullable UserStatusRequest status) {

    public static final int MAX_ROLE_CHANGES = 20;

    public List<RoleGrantRequest> roleChanges() {
        return roles == null ? List.of() : List.copyOf(roles);
    }

    @JsonIgnore
    @AssertTrue(message = "{validation.adminUserUpdate.empty}")
    public boolean isAnyChange() {
        return status != null || (roles != null && !roles.isEmpty());
    }
}
