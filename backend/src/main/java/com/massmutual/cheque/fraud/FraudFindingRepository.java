package com.massmutual.cheque.fraud;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FraudFindingRepository extends JpaRepository<FraudFindingRow, UUID> {
    List<FraudFindingRow> findByRunId(UUID runId);
}
