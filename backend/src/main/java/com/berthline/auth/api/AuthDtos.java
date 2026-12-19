package com.berthline.auth.api;

import com.berthline.auth.domain.AppUser;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** Request and response bodies of the auth endpoints. */
final class AuthDtos {

    private static final String PHONE = "^$|^\\+?[0-9]{10,15}$";
    private static final String PHONE_MESSAGE = "must be 10 to 15 digits, optionally starting with +";

    private AuthDtos() {
    }

    record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 8, max = 72) String password,
            @NotBlank @Size(max = 100) String fullName,
            @Pattern(regexp = PHONE, message = PHONE_MESSAGE) String phone) {
    }

    record LoginRequest(
            @NotBlank @Size(max = 254) String email,
            @NotBlank @Size(max = 72) String password) {
    }

    record UpdateProfileRequest(
            @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") @Size(max = 100) String fullName,
            @Pattern(regexp = PHONE, message = PHONE_MESSAGE) String phone) {
    }

    record ChangePasswordRequest(
            @NotBlank @Size(max = 72) String currentPassword,
            @NotBlank @Size(min = 8, max = 72) String newPassword) {
    }

    record UserResponse(Long id, String email, String fullName, String phone, String role,
            boolean tatkalVerified, Instant createdAt) {

        static UserResponse from(AppUser user) {
            return new UserResponse(user.getId(), user.getEmail(), user.getFullName(), user.getPhone(),
                    user.getRole().name(), user.isTatkalVerified(), user.getCreatedAt());
        }
    }

    record TokenResponse(String accessToken, String tokenType, long expiresInSeconds, UserResponse user) {
    }
}
