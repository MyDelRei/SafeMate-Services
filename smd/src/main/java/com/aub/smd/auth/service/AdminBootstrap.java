package com.aub.smd.auth.service;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import com.aub.smd.auth.config.AuthProperties;
import com.aub.smd.auth.domain.BoRole;
import com.aub.smd.auth.domain.BoUser;
import com.aub.smd.auth.domain.BoUserRepository;

/**
 * Creates the first ADMIN from {@code smd.security.bootstrap-admin} (SMD_ADMIN_USERNAME / SMD_ADMIN_PASSWORD)
 * when that username does not exist yet. Never changes an existing user, never logs the password.
 * The password is stored as a one-way BCrypt hash.
 */
@Component
class AdminBootstrap implements ApplicationRunner {

    static final int MIN_PASSWORD_LENGTH = 8;

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final BoUserRepository users;
    private final PasswordEncoder encoder;
    private final AuthProperties properties;
    private final Clock clock;

    AdminBootstrap(BoUserRepository users, PasswordEncoder encoder, AuthProperties properties, Clock clock) {
        this.users = users;
        this.encoder = encoder;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        var admin = properties.bootstrapAdmin();
        String username = admin == null || admin.username() == null ? "" : admin.username().strip();
        String password = admin == null || admin.password() == null ? "" : admin.password();

        if (username.isEmpty() || password.isEmpty()) {
            if (users.count() == 0) {
                log.warn("No back office user exists. Set SMD_ADMIN_USERNAME and SMD_ADMIN_PASSWORD (see ~/.safemate/smd.config) "
                        + "and restart to create the first admin.");
            }
            return;
        }
        if (users.findByUsernameIgnoreCase(username).isPresent()) {
            log.info("Back office admin '{}' already exists; bootstrap password ignored", username);
            return;
        }
        if (password.length() < MIN_PASSWORD_LENGTH) {
            log.error("Back office admin '{}' NOT created: SMD_ADMIN_PASSWORD must be at least {} characters",
                    username, MIN_PASSWORD_LENGTH);
            return;
        }
        users.save(BoUser.create(username, encoder.encode(password), username, BoRole.ADMIN, clock.instant()));
        log.info("Back office admin '{}' created", username);
    }
}
