package com.berthline.auth.application;

import com.berthline.auth.domain.AppUser;
import com.berthline.auth.domain.Role;
import com.berthline.auth.infrastructure.AppUserRepository;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Creates the first administrator from ADMIN_EMAIL / ADMIN_PASSWORD, if both are set.
 * It never changes an existing account: otherwise whoever registered that email first
 * would be promoted to administrator.
 */
@Component
class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final String email;
    private final String password;

    AdminBootstrap(AppUserRepository users, PasswordEncoder passwordEncoder, Clock clock,
            @Value("${berthline.admin.email:}") String email,
            @Value("${berthline.admin.password:}") String password) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email.isBlank() || password.isBlank()) {
            return;
        }
        String normalised = AuthService.normalise(email);
        users.findByEmail(normalised).ifPresentOrElse(
                existing -> {
                    if (existing.getRole() != Role.ADMIN) {
                        log.warn("ADMIN_EMAIL belongs to an existing non-admin account; nothing was changed");
                    }
                },
                () -> {
                    if (password.length() < 12) {
                        throw new IllegalStateException("ADMIN_PASSWORD must be at least 12 characters");
                    }
                    PasswordPolicy.requireWithinBcryptLimit(password);
                    users.save(new AppUser(normalised, passwordEncoder.encode(password), "Administrator",
                            null, Role.ADMIN, clock.instant()));
                    log.info("Created the initial administrator account");
                });
    }
}
