package com.massmutual.cheque.fielddetect;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface FieldAbsenceRepository extends JpaRepository<FieldAbsenceConfirmation, UUID> {
    List<FieldAbsenceConfirmation> findByChequeIdAndRevokedAtIsNull(UUID chequeId);
    Optional<FieldAbsenceConfirmation> findByChequeIdAndFieldClassAndRevokedAtIsNull(UUID chequeId, String fieldClass);
}
