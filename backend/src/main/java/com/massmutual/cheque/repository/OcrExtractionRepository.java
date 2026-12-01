package com.massmutual.cheque.repository;

import com.massmutual.cheque.entity.OcrExtraction;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OcrExtractionRepository extends JpaRepository<OcrExtraction, UUID> {
    Optional<OcrExtraction> findByChequeId(UUID chequeId);
}
