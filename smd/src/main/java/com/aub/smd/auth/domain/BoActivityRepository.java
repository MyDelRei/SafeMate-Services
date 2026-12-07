package com.aub.smd.auth.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BoActivityRepository extends JpaRepository<BoActivity, Long> {

    List<BoActivity> findBySessionIdOrderByIdAsc(UUID sessionId);
}
