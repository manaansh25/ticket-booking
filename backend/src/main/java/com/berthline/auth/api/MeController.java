package com.berthline.auth.api;

import com.berthline.auth.api.AuthDtos.ChangePasswordRequest;
import com.berthline.auth.api.AuthDtos.UpdateProfileRequest;
import com.berthline.auth.api.AuthDtos.UserResponse;
import com.berthline.auth.application.ProfileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user's own account. The user id always comes from the token, never the request. */
@Tag(name = "My account", description = "The signed-in user's profile")
@RestController
@RequestMapping("/api/v1/me")
class MeController {

    private final ProfileService profiles;

    MeController(ProfileService profiles) {
        this.profiles = profiles;
    }

    @Operation(summary = "View my profile")
    @GetMapping
    UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        return UserResponse.from(profiles.get(userId(jwt)));
    }

    @Operation(summary = "Update my name or phone")
    @PatchMapping
    UserResponse update(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UpdateProfileRequest request) {
        return UserResponse.from(profiles.update(userId(jwt), request.fullName(), request.phone()));
    }

    @Operation(summary = "Change my password")
    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ChangePasswordRequest request) {
        profiles.changePassword(userId(jwt), request.currentPassword(), request.newPassword());
    }

    private static Long userId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }
}
