package com.massmutual.cheque.repository;

import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChequeFieldConfirmationRepository extends JpaRepository<ChequeFieldConfirmation, UUID> {

    List<ChequeFieldConfirmation> findByChequeIdAndCurrentTrue(UUID chequeId);

    Optional<ChequeFieldConfirmation> findByChequeIdAndFieldAndCurrentTrue(UUID chequeId, String field);

    List<ChequeFieldConfirmation> findByChequeIdAndFieldOrderByVersionDesc(UUID chequeId, String field);

    /** Cheques whose current confirmed value for a field contains the (lower-case) text. Used only by the permitted global search. */
    @org.springframework.data.jpa.repository.Query("select f.chequeId from ChequeFieldConfirmation f where f.current = true and f.field = :field and lower(f.confirmedValue) like :pat escape '\\'")
    List<UUID> chequeIdsByConfirmedValue(@org.springframework.data.repository.query.Param("field") String field, @org.springframework.data.repository.query.Param("pat") String pat, org.springframework.data.domain.Pageable limit);
}
