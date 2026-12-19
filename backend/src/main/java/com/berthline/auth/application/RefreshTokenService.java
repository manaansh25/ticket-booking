package com.berthline.auth.application;

import com.berthline.auth.domain.AppUser;
import com.berthline.auth.domain.AuthError;
import com.berthline.auth.domain.RefreshToken;
import com.berthline.auth.infrastructure.AppUserRepository;
import com.berthline.auth.infrastructure.RefreshTokenRepository;
import com.berthline.shared.config.SecurityProperties;
import com.berthline.shared.error.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opaque, single-use refresh tokens. Each use replaces the token. Presenting an
 * already-used token means two parties hold it, so the whole session is revoked.
 */
@Service
public class RefreshTokenService {

    public record Rotation(AppUser user, String refreshToken) {
    }

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final RefreshTokenRepository tokens;
    private final AppUserRepository users;
    private final SecurityProperties properties;
    private final Clock clock;

    RefreshTokenService(RefreshTokenRepository tokens, AppUserRepository users,
            SecurityProperties properties, Clock clock) {
        this.tokens = tokens;
        this.users = users;
        this.properties = properties;
        this.clock = clock;
    }

    /** Starts a new session and returns the token to hand to the client. */
    @Transactional
    public String issue(Long userId) {
        String raw = newToken();
        save(userId, raw, UUID.randomUUID(), clock.instant());
        return raw;
    }

    // noRollbackFor: when reuse is detected the revocation must COMMIT even though we then reject.
    @Transactional(noRollbackFor = ApiException.class)
    public Rotation rotate(String raw) {
        String hash = hash(raw);
        // Lock first, then read: a concurrent rotation has committed by the time we look.
        Long userId = users.lockOwnerOfToken(hash).orElseThrow(RefreshTokenService::invalid);
        RefreshToken current = tokens.findByTokenHash(hash).orElseThrow(RefreshTokenService::invalid);
        Instant now = clock.instant();

        if (current.isRevoked()) {
            log.warn("Refresh token reuse for user {}; revoking the session", userId);
            tokens.revokeFamily(current.getFamilyId(), now);
            throw invalid();
        }
        AppUser user = users.findById(userId).orElseThrow(RefreshTokenService::invalid);
        if (current.isExpired(now) || !user.isActive()) {
            throw invalid();
        }
        String next = newToken();
        RefreshToken successor = save(userId, next, current.getFamilyId(), now);
        current.replaceWith(successor.getId(), now);
        return new Rotation(user, next);
    }

    /** Signing out ends the session the token belongs to. Unknown tokens are ignored. */
    @Transactional
    public void revokeSession(String raw) {
        String hash = hash(raw);
        if (users.lockOwnerOfToken(hash).isPresent()) {
            tokens.findByTokenHash(hash)
                    .ifPresent(token -> tokens.revokeFamily(token.getFamilyId(), clock.instant()));
        }
    }

    private RefreshToken save(Long userId, String raw, UUID familyId, Instant now) {
        return tokens.save(new RefreshToken(
                userId, hash(raw), familyId, now.plus(properties.refreshTokenTtl()), now));
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // A fast hash is enough: the input is 256 random bits, not a guessable password.
    private static String hash(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", ex);
        }
    }

    private static ApiException invalid() {
        return new ApiException(AuthError.INVALID_REFRESH_TOKEN, "Please sign in again.");
    }
}
