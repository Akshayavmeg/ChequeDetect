package com.massmutual.cheque.fraud;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FraudRunRepository extends JpaRepository<FraudAnalysisRun, UUID> {
    Optional<FraudAnalysisRun> findFirstByChequeIdOrderByRunNumberDesc(UUID chequeId);

    Optional<FraudAnalysisRun> findFirstByChequeIdAndStatusOrderByRunNumberDesc(UUID chequeId, String status);

    List<FraudAnalysisRun> findByChequeIdOrderByRunNumberDesc(UUID chequeId);

    List<FraudAnalysisRun> findByChequeIdAndStatus(UUID chequeId, String status);
}
