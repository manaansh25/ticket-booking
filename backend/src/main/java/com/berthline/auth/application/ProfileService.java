package com.berthline.auth.application;

import com.berthline.auth.domain.AppUser;
import com.berthline.auth.domain.AuthError;
import com.berthline.auth.infrastructure.AppUserRepository;
import com.berthline.auth.infrastructure.RefreshTokenRepository;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import java.time.Clock;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProfileService {

    private final AppUserRepository users;
    private final RefreshTokenRepository tokens;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    ProfileService(AppUserRepository users, RefreshTokenRepository tokens,
            PasswordEncoder passwordEncoder, Clock clock) {
        this.users = users;
        this.tokens = tokens;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AppUser get(Long userId) {
        return users.findById(userId).filter(AppUser::isActive).orElseThrow(ProfileService::gone);
    }

    /** A null argument leaves that field unchanged; a blank phone removes it. */
    @Transactional
    public AppUser update(Long userId, String fullName, String phone) {
        AppUser user = users.findById(userId).filter(AppUser::isActive).orElseThrow(ProfileService::gone);
        String name = fullName == null ? user.getFullName() : fullName.strip();
        String number = phone == null ? user.getPhone() : (phone.isBlank() ? null : phone);
        user.updateProfile(name, number, clock.instant());
        return user;
    }

    /**
     * Ends every session. Access tokens already issued stay valid until they expire
     * (at most the access-token lifetime), the usual trade-off of stateless tokens.
     */
    @Transactional
    public void changePassword(Long userId, String currentPassword, String newPassword) {
        PasswordPolicy.requireWithinBcryptLimit(currentPassword);
        PasswordPolicy.requireWithinBcryptLimit(newPassword);
        AppUser user = users.findByIdForUpdate(userId).filter(AppUser::isActive).orElseThrow(ProfileService::gone);
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new ApiException(AuthError.WRONG_CURRENT_PASSWORD, "The current password is not correct.");
        }
        user.changePasswordHash(passwordEncoder.encode(newPassword), clock.instant());
        users.flush(); // write the change before the bulk update below
        tokens.revokeAllForUser(userId, clock.instant());
    }

    private static ApiException gone() {
        return new ApiException(CommonError.UNAUTHENTICATED, "Please sign in again.");
    }
}
