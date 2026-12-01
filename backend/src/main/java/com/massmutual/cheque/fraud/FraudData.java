package com.massmutual.cheque.fraud;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * READ-ONLY view of what M6 may use from OCR and M5. Modules depend on this interface only, so they can be tested with plain
 * in-memory data and can never write to M1-M5 tables. Deliberately absent: uploader, IP, amount, signature references, cheque text.
 */
public interface FraudData {

    record DuplicateRef(String chequeId, String matchedOn) {}

    /** Summary of the latest completed M5 validation run (null account/number = not confirmed or unresolved). */
    record M5Snapshot(UUID runId, int runNumber, String overall, boolean criticalFailure, boolean manualReviewRequired,
            String accountRef, String duplicateOutcome, List<DuplicateRef> duplicateRefs, OffsetDateTime completedAt) {}

    Optional<M5Snapshot> latestValidation(UUID chequeId);

    /** Stored file bytes (loaded only by the image modules). */
    byte[] fileBytes(UUID chequeId);

    /** OCR text-region boxes only (page + bbox). The recognised text is never exposed here. */
    List<Region> ocrBoxes(UUID chequeId);

    OffsetDateTime ocrProcessedAt(UUID chequeId);

    /** Mean OCR line confidence, shown beside fraud findings but never combined with them. */
    Double ocrConfidence(UUID chequeId);

    /** Number of OTHER cheques whose M5 run resolved this account since the given time. */
    int otherChequesForAccountSince(UUID chequeId, String accountRef, OffsetDateTime since);

    /** The operator-confirmed value of PAYEE_NAME or CHEQUE_DATE, if confirmed (never the unverified OCR reading). */
    Optional<String> confirmedValue(UUID chequeId, String field);

    /** Number of OTHER cheques with the same confirmed payee whose resolved account differs. */
    int otherChequesSamePayeeOtherAccounts(UUID chequeId, String accountRef, String payeeUpper);

    /** Number of OTHER cheques of the same resolved account with the same confirmed date. */
    int otherChequesSameAccountSameDate(UUID chequeId, String accountRef, String isoDate);
}
