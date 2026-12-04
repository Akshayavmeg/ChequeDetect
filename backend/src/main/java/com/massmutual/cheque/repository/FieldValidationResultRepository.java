package com.massmutual.cheque.repository;

import com.massmutual.cheque.entity.FieldValidationResult;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FieldValidationResultRepository extends JpaRepository<FieldValidationResult, UUID> {
    List<FieldValidationResult> findByRunIdOrderByOrd(UUID runId);
}
