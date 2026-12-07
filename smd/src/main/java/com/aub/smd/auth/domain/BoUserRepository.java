package com.aub.smd.auth.domain;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BoUserRepository extends JpaRepository<BoUser, Long> {

    /** Usernames are unique ignoring case (ux_bo_user_username on lower(username)). */
    Optional<BoUser> findByUsernameIgnoreCase(String username);
}
