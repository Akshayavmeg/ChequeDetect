package com.massmutual.cheque.validation;

import java.util.List;
import java.util.UUID;

/** Read access to this system's own records for the two duplicate checks (INTERNAL_RECORD evidence). */
public interface DuplicateLookup {

    record RunMatch(UUID chequeId, boolean reliable) {}

    /** Other cheques (never {@code excludeChequeId}) with the same file SHA-256. */
    List<UUID> chequesWithSameSha(String sha256, UUID excludeChequeId, int limit);

    /** Other cheques whose LATEST completed run has the same bank code + account ref + cheque number. */
    List<RunMatch> runsWithReference(UUID excludeChequeId, String bankCode, String accountRef, String chequeNumber, int limit);
}
