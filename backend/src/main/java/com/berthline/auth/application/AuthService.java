package com.berthline.auth.application;

import com.berthline.auth.domain.AppUser;
import com.berthline.auth.domain.AuthError;
import com.berthline.auth.domain.Role;
import com.berthline.auth.infrastructure.AppUserRepository;
import com.berthline.auth.infrastructure.LoginRateLimiter;
import com.berthline.shared.config.JwtConfig;
import com.berthline.shared.config.SecurityProperties;
import com.berthline.shared.error.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Registration and sign-in. Deliberately not one big transaction: BCrypt takes a few
 * hundred milliseconds and must not hold a database connection while it runs.
 */
@Service
public class AuthService {

    public record Session(AppUser user, String accessToken, String refreshToken) {
    }

    private final AppUserRepository users;
    private final RefreshTokenService refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final LoginRateLimiter rateLimiter;
    private final SecurityProperties properties;
    private final Clock clock;
    /** Verified against when the email is unknown, so response time does not reveal which emails exist. */
    private final String dummyHash;

    AuthService(AppUserRepository users, RefreshTokenService refreshTokens, PasswordEncoder passwordEncoder,
            JwtEncoder jwtEncoder, LoginRateLimiter rateLimiter, SecurityProperties properties, Clock clock) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /** Public sign-up always creates a normal user; the role is never taken from input. */
    public Session register(String email, String password, String fullName, String phone) {
        PasswordPolicy.requireWithinBcryptLimit(password);
        AppUser user = new AppUser(normalise(email), passwordEncoder.encode(password), fullName.strip(),
                phone, Role.USER, clock.instant());
        try {
            // The unique index decides, so two simultaneous sign-ups cannot both succeed.
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(AuthError.EMAIL_ALREADY_REGISTERED, "An account with this email already exists.");
        }
        return openSession(user);
    }

    public Session login(String email, String password, String clientAddress) {
        String normalised = normalise(email);
        if (!rateLimiter.tryAcquire(clientAddress, normalised)) {
            throw new ApiException(AuthError.TOO_MANY_ATTEMPTS, "Too many sign-in attempts. Try again later.");
        }
        PasswordPolicy.requireWithinBcryptLimit(password);
        AppUser user = users.findByEmail(normalised).orElse(null);
        boolean matches = passwordEncoder.matches(password, user != null ? user.getPasswordHash() : dummyHash);
        if (user == null || !matches) {
            throw new ApiException(AuthError.INVALID_CREDENTIALS, "Email or password is incorrect.");
        }
        if (!user.isActive()) {
            throw new ApiException(AuthError.ACCOUNT_NOT_ACTIVE, "This account has been locked or disabled.");
        }
        rateLimiter.reset(clientAddress, normalised);
        return openSession(user);
    }

    public Session refresh(String refreshToken) {
        RefreshTokenService.Rotation rotation = refreshTokens.rotate(refreshToken);
        return new Session(rotation.user(), accessToken(rotation.user()), rotation.refreshToken());
    }

    public void logout(String refreshToken) {
        refreshTokens.revokeSession(refreshToken);
    }

    static String normalise(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private Session openSession(AppUser user) {
        return new Session(user, accessToken(user), refreshTokens.issue(user.getId()));
    }

    private String accessToken(AppUser user) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(JwtConfig.ISSUER)
                .subject(String.valueOf(user.getId()))
                .issuedAt(now)
                .expiresAt(now.plus(properties.accessTokenTtl()))
                .id(UUID.randomUUID().toString())
                .claim("role", user.getRole().name())
                .build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }
}
