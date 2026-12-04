package com.massmutual.cheque.repository;

import com.massmutual.cheque.entity.FieldValidationRun;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FieldValidationRunRepository extends JpaRepository<FieldValidationRun, UUID> {
    Optional<FieldValidationRun> findFirstByChequeIdOrderByRunNumberDesc(UUID chequeId);
    List<FieldValidationRun> findByChequeIdOrderByRunNumberDesc(UUID chequeId);
}
