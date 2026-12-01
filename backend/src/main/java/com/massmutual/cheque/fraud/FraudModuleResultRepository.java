package com.massmutual.cheque.fraud;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FraudModuleResultRepository extends JpaRepository<FraudModuleResultRow, UUID> {
    List<FraudModuleResultRow> findByRunId(UUID runId);
}
