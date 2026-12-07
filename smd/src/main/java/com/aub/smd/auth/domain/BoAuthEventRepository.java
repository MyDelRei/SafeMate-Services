package com.aub.smd.auth.domain;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BoAuthEventRepository extends JpaRepository<BoAuthEvent, Long> {

    List<BoAuthEvent> findByUsernameOrderByIdAsc(String username);
}
