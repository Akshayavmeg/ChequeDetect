package com.massmutual.cheque.validation;

import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/** Duplicate lookups over this system's own tables (INTERNAL_RECORD evidence). Read-only. */
@Component
public class JpaDuplicateLookup implements DuplicateLookup {

    private final ChequeRepository cheques;
    private final ValidationRunRepository runs;

    public JpaDuplicateLookup(ChequeRepository cheques, ValidationRunRepository runs) {
        this.cheques = cheques;
        this.runs = runs;
    }

    @Override
    public List<UUID> chequesWithSameSha(String sha256, UUID excludeChequeId, int limit) {
        return cheques.findIdsByFileSha256(sha256, excludeChequeId, PageRequest.of(0, limit));
    }

    @Override
    public List<RunMatch> runsWithReference(UUID excludeChequeId, String bankCode, String accountRef, String chequeNumber, int limit) {
        return runs.findLatestReferenceMatches(excludeChequeId, bankCode, accountRef, chequeNumber, PageRequest.of(0, limit)).stream()
                .map(r -> new RunMatch(r.getChequeId(), r.isResolvedChequeNumberReliable()))
                .toList();
    }
}
