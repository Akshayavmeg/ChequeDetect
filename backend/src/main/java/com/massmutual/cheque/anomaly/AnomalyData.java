package com.massmutual.cheque.anomaly;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * M7 READ-ONLY view of the historical data the anomaly module may use. It is deliberately separate from the M6 FraudData port (which has no
 * amount access and is unchanged), so a module can only see what its own port exposes.
 *
 * <p>Only OPERATOR-CONFIRMED values ever appear here (amount, cheque date, payee). The OCR readings are not reachable through this interface at
 * all, so an unconfirmed reading cannot enter a baseline. Never exposed: OCR text, account numbers (only the M5-resolved internal account
 * reference), uploader, IP, image bytes. There is no write method.
 *
 * <p><b>Eligibility of a historical record</b> (the same for every history method): a DIFFERENT cheque; its current confirmation of the field
 * holds a value (CONFIRMED_AS_READ or CORRECTED, never unreadable or unconfirmed); that confirmation was made before {@code asOf}; its latest
 * COMPLETED M5 run resolved the SAME account reference (no other account is ever used as a fallback); and
 * <ul>
 *   <li><b>exact duplicates:</b> a cheque whose file is byte-identical (same SHA-256) to an earlier-uploaded cheque is excluded, so each distinct
 *       file counts once; any cheque identical to the subject itself is excluded too (the subject must not be compared with its own copy);</li>
 *   <li><b>M5 critical failures:</b> a cheque whose latest completed M5 run had a critical failure is excluded, because it is not trustworthy
 *       evidence of the account's normal behaviour.</li>
 * </ul>
 * Both exclusions are conservative assumptions that need MassMutual confirmation.
 */
public interface AnomalyData {

    /** The cheque's own current operator-confirmed amount. */
    record ConfirmedAmount(BigDecimal amount, OffsetDateTime confirmedAt) {}

    record ConfirmedDate(LocalDate date, OffsetDateTime confirmedAt) {}

    /** Payee as normalised (trimmed, single spaces, upper case). */
    record ConfirmedPayee(String payee, OffsetDateTime confirmedAt) {}

    record BaselineRecord(UUID chequeId, BigDecimal amount, OffsetDateTime confirmedAt) {}

    record DatedRecord(UUID chequeId, LocalDate date, OffsetDateTime confirmedAt) {}

    record PayeeRecord(UUID chequeId, String payee, OffsetDateTime confirmedAt) {}

    /** The account reference resolved by the latest COMPLETED M5 validation run of this cheque (empty when none or unresolved). */
    Optional<String> resolvedAccount(UUID chequeId);

    /** The cheque's current AMOUNT confirmation when it holds a value. Empty when unconfirmed or unreadable. The OCR reading is never returned. */
    Optional<ConfirmedAmount> confirmedAmount(UUID chequeId);

    /** The cheque's current CHEQUE_DATE confirmation when it holds a valid date. */
    Optional<ConfirmedDate> confirmedDate(UUID chequeId);

    /** The cheque's current PAYEE_NAME confirmation when it holds a value. */
    Optional<ConfirmedPayee> confirmedPayee(UUID chequeId);

    /** Eligible confirmed amounts of the account, newest confirmation first, at most {@code limit}. */
    List<BaselineRecord> baseline(UUID chequeId, String accountRef, OffsetDateTime asOf, int limit);

    /** Eligible confirmed cheque dates of the account, newest confirmation first. */
    List<DatedRecord> datedHistory(UUID chequeId, String accountRef, OffsetDateTime asOf, int limit);

    /** Eligible confirmed payees of the account, newest confirmation first. */
    List<PayeeRecord> payeeHistory(UUID chequeId, String accountRef, OffsetDateTime asOf, int limit);

    /** The account's reference payee list from the banking provider (mock data today), normalised. Empty = no list available. */
    Optional<Set<String>> referencePayees(String accountRef);
}
