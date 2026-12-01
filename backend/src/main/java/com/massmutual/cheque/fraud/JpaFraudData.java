package com.massmutual.cheque.fraud;

import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.OcrExtraction;
import com.massmutual.cheque.entity.ValidationResultRow;
import com.massmutual.cheque.entity.ValidationRun;
import com.massmutual.cheque.exception.NotFoundException;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import com.massmutual.cheque.storage.FileStorageService;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** FraudData over the existing tables, read-only. */
@Component
public class JpaFraudData implements FraudData {

    private final ValidationRunRepository runs;
    private final ValidationResultRepository results;
    private final ChequeFieldConfirmationRepository confirmations;
    private final OcrExtractionRepository extractions;
    private final ChequeRepository cheques;
    private final FileStorageService storage;
    private final FraudReadRepository reads;
    private final ObjectMapper mapper;

    public JpaFraudData(ValidationRunRepository runs, ValidationResultRepository results, ChequeFieldConfirmationRepository confirmations,
            OcrExtractionRepository extractions, ChequeRepository cheques, FileStorageService storage, FraudReadRepository reads, ObjectMapper mapper) {
        this.runs = runs;
        this.results = results;
        this.confirmations = confirmations;
        this.extractions = extractions;
        this.cheques = cheques;
        this.storage = storage;
        this.reads = reads;
        this.mapper = mapper;
    }

    @Override
    public Optional<M5Snapshot> latestValidation(UUID chequeId) {
        return runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).filter(r -> "COMPLETED".equals(r.getStatus())).map(this::snapshot);
    }

    private M5Snapshot snapshot(ValidationRun r) {
        List<DuplicateRef> refs = new ArrayList<>();
        String outcome = null;
        for (ValidationResultRow row : results.findByRunId(r.getId())) {
            if (!"DUPLICATE".equals(row.getRule())) continue;
            outcome = row.getOutcome();
            if (row.getRefs() != null) {
                for (JsonNode n : mapper.readTree(row.getRefs())) refs.add(new DuplicateRef(n.get("id").asString(), n.get("matchedOn").asString()));
            }
        }
        return new M5Snapshot(r.getId(), r.getRunNumber(), r.getOverall(), r.isCriticalFailure(), r.isManualReviewRequired(), r.getResolvedAccountRef(), outcome, refs, r.getCompletedAt());
    }

    @Override
    public byte[] fileBytes(UUID chequeId) {
        Cheque c = cheques.findById(chequeId).orElseThrow(() -> new NotFoundException("Cheque not found."));
        return storage.read(c.getImagePath());
    }

    @Override
    public List<Region> ocrBoxes(UUID chequeId) {
        OcrExtraction e = extractions.findByChequeId(chequeId).orElse(null);
        List<Region> out = new ArrayList<>();
        if (e == null || e.getPayload() == null) return out;
        JsonNode regions = mapper.readTree(e.getPayload()).get("regions");
        if (regions == null) return out;
        for (JsonNode r : regions) { // boxes only: the "text" member is never read
            List<Integer> b = new ArrayList<>();
            r.get("bbox").forEach(x -> b.add(x.asInt()));
            out.add(new Region(r.get("page").asInt(), b));
        }
        return out;
    }

    @Override
    public OffsetDateTime ocrProcessedAt(UUID chequeId) {
        return extractions.findByChequeId(chequeId).map(OcrExtraction::getProcessedAt).orElse(null);
    }

    @Override
    public Double ocrConfidence(UUID chequeId) {
        OcrExtraction e = extractions.findByChequeId(chequeId).orElse(null);
        if (e == null || e.getPayload() == null) return null;
        JsonNode c = mapper.readTree(e.getPayload()).get("ocrConfidence");
        return c == null || c.isNull() ? null : c.asDouble();
    }

    @Override
    public int otherChequesForAccountSince(UUID chequeId, String accountRef, OffsetDateTime since) {
        return (int) reads.countOtherChequesForAccountSince(chequeId, accountRef, since);
    }

    @Override
    public Optional<String> confirmedValue(UUID chequeId, String field) {
        return confirmations.findByChequeIdAndFieldAndCurrentTrue(chequeId, field).filter(c -> c.getConfirmedValue() != null).map(c -> c.getConfirmedValue());
    }

    @Override
    public int otherChequesSamePayeeOtherAccounts(UUID chequeId, String accountRef, String payeeUpper) {
        return (int) reads.countOtherChequesSamePayeeOtherAccounts(chequeId, accountRef, payeeUpper);
    }

    @Override
    public int otherChequesSameAccountSameDate(UUID chequeId, String accountRef, String isoDate) {
        return (int) reads.countOtherChequesSameAccountSameDate(chequeId, accountRef, isoDate);
    }
}
