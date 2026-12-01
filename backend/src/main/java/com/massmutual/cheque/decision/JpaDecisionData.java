package com.massmutual.cheque.decision;

import com.massmutual.cheque.decision.DecisionModel.*;
import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.entity.ValidationRun;
import com.massmutual.cheque.fraud.FraudAnalysisRun;
import com.massmutual.cheque.fraud.FraudData;
import com.massmutual.cheque.fraud.FraudFindingRepository;
import com.massmutual.cheque.fraud.FraudModuleResultRepository;
import com.massmutual.cheque.fraud.FraudRunRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Reads the existing repositories only. OCR text, OCR confidence and cheque values are never loaded. */
@Component
public class JpaDecisionData implements DecisionData {
    private final ValidationRunRepository m5Runs;
    private final ValidationResultRepository m5Results;
    private final ChequeFieldConfirmationRepository confirmations;
    private final FraudRunRepository fraudRuns;
    private final FraudModuleResultRepository fraudModules;
    private final FraudFindingRepository fraudFindings;
    private final FraudData fraudData;
    private final ObjectMapper mapper;

    public JpaDecisionData(ValidationRunRepository m5Runs, ValidationResultRepository m5Results, ChequeFieldConfirmationRepository confirmations, FraudRunRepository fraudRuns,
            FraudModuleResultRepository fraudModules, FraudFindingRepository fraudFindings, FraudData fraudData, ObjectMapper mapper) {
        this.m5Runs = m5Runs;
        this.m5Results = m5Results;
        this.confirmations = confirmations;
        this.fraudRuns = fraudRuns;
        this.fraudModules = fraudModules;
        this.fraudFindings = fraudFindings;
        this.fraudData = fraudData;
        this.mapper = mapper;
    }

    @Override
    @Transactional(readOnly = true)
    public Inputs load(UUID chequeId) {
        List<ValidationRun> all = m5Runs.findByChequeIdOrderByRunNumberDesc(chequeId);
        ValidationRun latest = all.isEmpty() ? null : all.get(0);
        UUID currentCompleted = all.stream().filter(r -> "COMPLETED".equals(r.getStatus())).map(ValidationRun::getId).findFirst().orElse(null);
        M5 m5 = latest == null ? null : new M5(latest.getId(), latest.getStatus(), latest.getOverall(), latest.isCriticalFailure(), latest.isManualReviewRequired(), latest.getOcrProcessedAt(),
                latest.getCompletedAt(), latest.getBankingSource(), m5Results.findByRunId(latest.getId()).stream().sorted(Comparator.comparing(r -> r.getRule()))
                        .map(r -> new Rule(r.getRule(), r.getOutcome(), r.getSeverity(), r.isManualReview(), codes(r.getCodes()))).toList());

        Map<String, String> conf = new HashMap<>();
        OffsetDateTime latestAt = null;
        for (ChequeFieldConfirmation c : confirmations.findByChequeIdAndCurrentTrue(chequeId)) {
            conf.put(c.getField(), c.getConfirmationStatus());
            if (latestAt == null || c.getConfirmedAt().isAfter(latestAt)) latestAt = c.getConfirmedAt();
        }

        FraudAnalysisRun fr = fraudRuns.findFirstByChequeIdOrderByRunNumberDesc(chequeId).orElse(null);
        Fraud fraud = null;
        if (fr != null) {
            List<FraudModuleRow> modules = new ArrayList<>(fraudModules.findByRunId(fr.getId()).stream().map(m -> new FraudModuleRow(m.getModule(), m.getStatus(), m.getReasonCode())).toList());
            List<Finding> findings = fraudFindings.findByRunId(fr.getId()).stream().map(f -> new Finding(f.getModule(), f.getTier(), f.getCode(), f.getStrength())).toList();
            fraud = new Fraud(fr.getId(), fr.getStatus(), fr.getErrorCode(), fr.getReviewPriority(), fr.getM5RunId(), fr.getOcrProcessedAt(), modules, findings);
        }
        return new Inputs(fraudData.ocrProcessedAt(chequeId), currentCompleted, m5, conf, latestAt, fraud);
    }

    private List<String> codes(String json) {
        if (json == null) return List.of();
        JsonNode n = mapper.readTree(json);
        List<String> out = new ArrayList<>();
        if (n != null && n.isArray()) n.forEach(x -> out.add(x.asString()));
        return out;
    }
}
