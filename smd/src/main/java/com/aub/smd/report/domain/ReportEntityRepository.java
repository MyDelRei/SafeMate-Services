package com.aub.smd.report.domain;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReportEntityRepository extends JpaRepository<ReportEntity, Long> {

    List<ReportEntity> findByEnabledTrueOrderBySortOrderAscNameAsc();

    Optional<ReportEntity> findByCodeAndEnabledTrue(String code);
}
