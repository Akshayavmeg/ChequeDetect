package com.massmutual.cheque.fraud;

import com.massmutual.cheque.entity.ValidationRun;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Read-only aggregate queries over M5 tables (counts only; no M5 repository or entity is modified). */
public interface FraudReadRepository extends Repository<ValidationRun, UUID> {

    @Query("select count(distinct r.chequeId) from ValidationRun r where r.status = 'COMPLETED' and r.chequeId <> :id and r.resolvedAccountRef = :acct and r.completedAt >= :since")
    long countOtherChequesForAccountSince(@Param("id") UUID id, @Param("acct") String acct, @Param("since") OffsetDateTime since);

    @Query("""
        select count(distinct c.chequeId) from ChequeFieldConfirmation c
        where c.field = 'PAYEE_NAME' and c.current = true and upper(c.confirmedValue) = :payee and c.chequeId <> :id
          and exists (select 1 from ValidationRun r where r.chequeId = c.chequeId and r.status = 'COMPLETED' and r.resolvedAccountRef is not null and r.resolvedAccountRef <> :acct)
        """)
    long countOtherChequesSamePayeeOtherAccounts(@Param("id") UUID id, @Param("acct") String acct, @Param("payee") String payeeUpper);

    @Query("""
        select count(distinct c.chequeId) from ChequeFieldConfirmation c
        where c.field = 'CHEQUE_DATE' and c.current = true and c.confirmedValue = :date and c.chequeId <> :id
          and exists (select 1 from ValidationRun r where r.chequeId = c.chequeId and r.status = 'COMPLETED' and r.resolvedAccountRef = :acct)
        """)
    long countOtherChequesSameAccountSameDate(@Param("id") UUID id, @Param("acct") String acct, @Param("date") String date);
}
