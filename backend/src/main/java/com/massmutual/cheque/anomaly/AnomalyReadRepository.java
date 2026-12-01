package com.massmutual.cheque.anomaly;

import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Read-only queries for the anomaly module. It extends the bare {@code Repository} marker (not CrudRepository), so there is no save or delete
 * method, and every query returns a narrow projection: never the OCR snapshot columns of a confirmation row.
 *
 * <p>All history queries share ONE eligibility clause (see AnomalyData): another cheque, a current confirmation holding a value, confirmed before
 * the cutoff, same account via the latest completed M5 run, that run NOT a critical failure, the file not a byte-identical copy of an earlier
 * upload, and not identical to the subject's own file.
 */
public interface AnomalyReadRepository extends Repository<ChequeFieldConfirmation, UUID> {

    record AmountRow(UUID chequeId, String value, OffsetDateTime confirmedAt) {}

    String HAS_VALUE = " c.current = true and c.confirmationStatus in ('CONFIRMED_AS_READ', 'CORRECTED') and c.confirmedValue is not null ";

    String ELIGIBLE = """
         and c.chequeId <> :id and c.confirmedAt < :asOf
         and exists (select 1 from ValidationRun r
                     where r.chequeId = c.chequeId and r.status = 'COMPLETED' and r.criticalFailure = false and r.resolvedAccountRef = :acct
                       and r.runNumber = (select max(r2.runNumber) from ValidationRun r2 where r2.chequeId = c.chequeId and r2.status = 'COMPLETED'))
         and exists (select 1 from Cheque ck where ck.id = c.chequeId
                     and not exists (select 1 from Cheque d where d.id <> ck.id and d.fileSha256 = ck.fileSha256
                                     and (d.uploadedAt < ck.uploadedAt or (d.uploadedAt = ck.uploadedAt and d.id < ck.id))))
         and not exists (select 1 from Cheque ck2, Cheque s where ck2.id = c.chequeId and s.id = :id and ck2.fileSha256 = s.fileSha256)
         order by c.confirmedAt desc, c.chequeId
        """;

    @Query("select new com.massmutual.cheque.anomaly.AnomalyReadRepository$AmountRow(c.chequeId, c.confirmedValue, c.confirmedAt) from ChequeFieldConfirmation c "
            + "where c.chequeId = :id and c.field = :field and" + HAS_VALUE)
    Optional<AmountRow> currentConfirmed(@Param("id") UUID id, @Param("field") String field);

    @Query("""
        select r.resolvedAccountRef from ValidationRun r
        where r.chequeId = :id and r.status = 'COMPLETED' and r.resolvedAccountRef is not null
          and r.runNumber = (select max(r2.runNumber) from ValidationRun r2 where r2.chequeId = :id and r2.status = 'COMPLETED')
        """)
    Optional<String> latestResolvedAccount(@Param("id") UUID id);

    @Query("select new com.massmutual.cheque.anomaly.AnomalyReadRepository$AmountRow(c.chequeId, c.confirmedValue, c.confirmedAt) from ChequeFieldConfirmation c "
            + "where c.field = :field and" + HAS_VALUE + ELIGIBLE)
    List<AmountRow> history(@Param("id") UUID id, @Param("acct") String acct, @Param("asOf") OffsetDateTime asOf, @Param("field") String field, Pageable page);
}
