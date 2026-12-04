package com.massmutual.cheque.review;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface AssessmentReportRepository extends JpaRepository<AssessmentReport, UUID> {
    List<AssessmentReport> findByChequeIdOrderByVersionDesc(UUID chequeId);
    Optional<AssessmentReport> findFirstByChequeIdOrderByVersionDesc(UUID chequeId);
    Optional<AssessmentReport> findByChequeIdAndVersion(UUID chequeId, int version);
}
