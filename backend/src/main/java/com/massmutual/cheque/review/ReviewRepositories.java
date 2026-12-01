package com.massmutual.cheque.review;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface ManualReviewCaseRepository extends JpaRepository<ManualReviewCase, UUID> {
    Optional<ManualReviewCase> findFirstByChequeIdAndStatusNot(UUID chequeId, String status);
    Optional<ManualReviewCase> findFirstByChequeIdOrderByCaseNumberDesc(UUID chequeId);
    Page<ManualReviewCase> findByStatusOrderByOpenedAtAsc(String status, Pageable page);
    Page<ManualReviewCase> findByStatusAndAssignedToOrderByOpenedAtAsc(String status, UUID assignedTo, Pageable page);
    Page<ManualReviewCase> findAllByOrderByOpenedAtDesc(Pageable page);
}

interface ManualReviewEventRepository extends JpaRepository<ManualReviewEvent, UUID> {
    List<ManualReviewEvent> findByCaseIdOrderByCreatedAtAsc(UUID caseId);
}
