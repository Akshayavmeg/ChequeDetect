package com.massmutual.cheque.dualocr;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Spring Data repositories for the three experimental tables (one file: they are tiny). */
interface DualOcrRunRepository extends JpaRepository<DualOcrRun, UUID> {
    Optional<DualOcrRun> findFirstByChequeIdOrderByRunNumberDesc(UUID chequeId);
}

interface DualOcrResultRepository extends JpaRepository<DualOcrResult, UUID> {
    List<DualOcrResult> findByRunId(UUID runId);
}

interface DualOcrSelectionRepository extends JpaRepository<DualOcrSelection, UUID> {
    List<DualOcrSelection> findByRunIdOrderBySelectedAtAsc(UUID runId);
}
