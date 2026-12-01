package com.massmutual.cheque.decision;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DecisionRunRepository extends JpaRepository<DecisionRun, UUID> {
    Optional<DecisionRun> findFirstByChequeIdOrderByRunNumberDesc(UUID chequeId);

    Optional<DecisionRun> findFirstByChequeIdAndStatusOrderByRunNumberDesc(UUID chequeId, String status);

    List<DecisionRun> findByChequeIdOrderByRunNumberDesc(UUID chequeId);
}
