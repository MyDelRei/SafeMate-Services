package com.aub.smd.auth.service;

import java.time.Clock;

import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.aub.smd.auth.domain.BoUser;
import com.aub.smd.auth.domain.BoUserRepository;
import com.aub.smd.auth.domain.BoUserStatus;

/**
 * Loads back office users from {@code bo_user} only. App end users are never looked up here.
 * Returns Spring's own {@link User} so the session stores no SMD classes.
 */
@Service
class BoUserDetailsService implements UserDetailsService {

    private final BoUserRepository users;
    private final Clock clock;

    BoUserDetailsService(BoUserRepository users, Clock clock) {
        this.users = users;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) {
        BoUser u = users.findByUsernameIgnoreCase(username == null ? "" : username.strip())
                .orElseThrow(() -> new UsernameNotFoundException("not found")); // shown as "bad credentials"
        return User.withUsername(u.getUsername())
                .password(u.getPasswordHash())
                .roles(u.getRole().name())
                .disabled(u.getStatus() != BoUserStatus.ACTIVE)
                .accountLocked(u.isLocked(clock.instant()))
                .build();
    }
}
