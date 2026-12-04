package com.massmutual.cheque.repository;

import com.massmutual.cheque.entity.ReferenceChequeRecord;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ReferenceChequeRecordRepository extends JpaRepository<ReferenceChequeRecord, UUID> {

    boolean existsBySourceDatasetAndSourceFilename(String sourceDataset, String sourceFilename);

    List<ReferenceChequeRecord> findByAccountNumberAndChequeNumber(String accountNumber, String chequeNumber);

    List<ReferenceChequeRecord> findByAccountNumber(String accountNumber);

    java.util.Optional<ReferenceChequeRecord> findBySourceDatasetAndSourceFilename(String sourceDataset, String sourceFilename);

    List<ReferenceChequeRecord> findByChequeNumber(String chequeNumber);

    /** Records whose account number was uncertain or not visible in the source (stored as null, so never matchable). */
    long countByUncertainFieldsContaining(String text);

    @Query("select r.sourceDataset, r.provenance, r.datasetSplit, count(r) from ReferenceChequeRecord r group by r.sourceDataset, r.provenance, r.datasetSplit order by r.sourceDataset, r.datasetSplit")
    List<Object[]> summary();
}
