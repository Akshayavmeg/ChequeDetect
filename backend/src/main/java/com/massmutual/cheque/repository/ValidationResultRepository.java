package com.massmutual.cheque.repository;

import com.massmutual.cheque.entity.ValidationResultRow;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ValidationResultRepository extends JpaRepository<ValidationResultRow, UUID> {
    List<ValidationResultRow> findByRunId(UUID runId);
}
