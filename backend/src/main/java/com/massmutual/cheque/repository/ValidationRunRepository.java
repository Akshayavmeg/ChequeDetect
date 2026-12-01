package com.massmutual.cheque.repository;

import com.massmutual.cheque.entity.ValidationRun;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ValidationRunRepository extends JpaRepository<ValidationRun, UUID> {

    Optional<ValidationRun> findFirstByChequeIdOrderByRunNumberDesc(UUID chequeId);

    List<ValidationRun> findByChequeIdOrderByRunNumberDesc(UUID chequeId);

    /** Other cheques whose LATEST completed run carries this bank code + account ref + cheque number. */
    @Query("""
        select r from ValidationRun r
        where r.status = 'COMPLETED' and r.chequeId <> :excludeId
          and r.resolvedBankCode = :bank and r.resolvedAccountRef = :acct and r.resolvedChequeNumber = :num
          and r.runNumber = (select max(r2.runNumber) from ValidationRun r2 where r2.chequeId = r.chequeId and r2.status = 'COMPLETED')
        """)
    List<ValidationRun> findLatestReferenceMatches(@Param("excludeId") UUID excludeId, @Param("bank") String bank,
            @Param("acct") String acct, @Param("num") String num, Pageable limit);
}
