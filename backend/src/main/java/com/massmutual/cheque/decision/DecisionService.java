package com.massmutual.cheque.decision;

import com.massmutual.cheque.decision.DecisionModel.*;
import com.massmutual.cheque.dto.DecisionDtos;
import com.massmutual.cheque.dto.DecisionDtos.DecisionView;
import com.massmutual.cheque.dto.DecisionDtos.ReferralView;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.fraud.FraudProperties;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.validation.OcrSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Orchestrates one decision computation (design sections 4 and 9). Reads stored M5/M6/M7 results through {@link DecisionData}; it never starts an M5, M6 or M7 analysis,
 * never writes upstream tables and never changes cheques.status. Each computation appends a decision_runs row and an audit row (ids, codes and versions only).
 */
@Service
public class DecisionService {
    private final DecisionRunRepository runs;
    private final DecisionData data;
    private final DecisionEngine engine;
    private final DecisionProperties props;
    private final FraudProperties fraudProps;
    private final AuditLogRepository audit;
    private final UserRepository users;
    private final OcrSource ocrSource;
    private final ObjectMapper mapper;

    public DecisionService(DecisionRunRepository runs, DecisionData data, DecisionEngine engine, DecisionProperties props, FraudProperties fraudProps, AuditLogRepository audit,
            UserRepository users, OcrSource ocrSource, ObjectMapper mapper) {
        this.runs = runs;
        this.data = data;
        this.engine = engine;
        this.props = props;
        this.fraudProps = fraudProps;
        this.audit = audit;
        this.users = users;
        this.ocrSource = ocrSource;
        this.mapper = mapper;
    }

    @Transactional
    public DecisionView compute(UUID chequeId, String username, String ip) {
        if (!props.enabled()) throw new ApiException(HttpStatus.CONFLICT, "DECISION_ENGINE_DISABLED", "The decision engine is not enabled.");
        User user = users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow(() -> new InvalidCredentialsException("Unknown user."));
        ocrSource.cheque(chequeId); // 404 for an unknown cheque
        OffsetDateTime started = OffsetDateTime.now();
        int next = runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).map(r -> r.getRunNumber() + 1).orElse(1);
        String hash = configHash();
        DecisionRun run;
        try {
            Inputs in = data.load(chequeId);
            Result r = engine.decide(in, props.policy());
            run = DecisionRun.completed(chequeId, next, user.getId(), r.recommendation().name(), r.riskCategory().name(), r.decidingGate(), props.policyVersion(), hash,
                    in.m5() == null ? null : in.m5().runId(), in.fraud() == null ? null : in.fraud().runId(), mapper.writeValueAsString(snapshot(in)),
                    mapper.writeValueAsString(r.reasons()), mapper.writeValueAsString(r.evidence()), mapper.writeValueAsString(r.limitations()), started);
        } catch (RuntimeException e) { // never fail open and never leak details: a FAILED row, shown as manual review
            run = DecisionRun.failed(chequeId, next, user.getId(), props.policyVersion(), hash, "DECISION_ENGINE_ERROR", started);
        }
        try {
            run = runs.saveAndFlush(run);
        } catch (DataIntegrityViolationException e) { // (cheque_id, run_number) is unique: a concurrent computation won
            throw new ApiException(HttpStatus.CONFLICT, "DECISION_CONFLICT", "Another decision was computed at the same time. Please try again.");
        }
        if ("FAILED".equals(run.getStatus())) audit.save(new AuditLog("CHEQUE", chequeId, "DECISION_FAILED", user.getId(), "{\"runNumber\":%d,\"errorCode\":\"%s\"}".formatted(next, run.getErrorCode()), ip));
        else audit.save(new AuditLog("CHEQUE", chequeId, "DECISION_COMPUTED", user.getId(),
                "{\"runNumber\":%d,\"recommendation\":\"%s\",\"riskCategory\":\"%s\",\"policyVersion\":\"%s\"}".formatted(next, run.getRecommendation(), run.getRiskCategory(), run.getPolicyVersion()), ip));
        return view(run, false);
    }

    /** Detail read: ADMIN/REVIEWER only (enforced in the controller). Every view is audited. */
    @Transactional
    public DecisionView latest(UUID chequeId, String username, String ip) {
        ocrSource.cheque(chequeId);
        auditView(chequeId, username, ip);
        if (!props.enabled()) return DecisionView.notRun(chequeId);
        return runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).map(r -> view(r, isStale(r))).orElse(DecisionView.notRun(chequeId));
    }

    @Transactional
    public List<DecisionView> history(UUID chequeId, String username, String ip) {
        ocrSource.cheque(chequeId);
        auditView(chequeId, username, ip);
        if (!props.enabled()) return List.of();
        List<DecisionRun> all = runs.findByChequeIdOrderByRunNumberDesc(chequeId);
        return all.stream().map(r -> view(r, r == all.get(0) && isStale(r))).toList();
    }

    /** Neutral status for every authenticated role (including OPERATOR): nothing about categories, reasons or evidence. */
    @Transactional(readOnly = true)
    public ReferralView referral(UUID chequeId) {
        ocrSource.cheque(chequeId);
        if (!props.enabled()) return new ReferralView(chequeId, "NOT_ANALYSED");
        return runs.findFirstByChequeIdAndStatusOrderByRunNumberDesc(chequeId, "COMPLETED")
                .map(r -> new ReferralView(chequeId, "APPROVE".equals(r.getRecommendation()) ? "ANALYSED" : "REFERRED_FOR_REVIEW"))
                .orElse(new ReferralView(chequeId, "NOT_ANALYSED"));
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------------------
    private Map<String, Object> snapshot(Inputs in) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("m5RunId", in.m5() == null ? null : in.m5().runId());
        s.put("m5CurrentCompletedRunId", in.currentM5RunId());
        s.put("fraudRunId", in.fraud() == null ? null : in.fraud().runId());
        s.put("ocrProcessedAt", in.currentOcrProcessedAt());
        s.put("latestConfirmationAt", in.latestConfirmationAt());
        s.put("confirmationStatuses", in.confirmations() == null ? Map.of() : new java.util.TreeMap<>(in.confirmations())); // statuses only, never values
        s.put("m5Status", in.m5() == null ? null : in.m5().status());
        s.put("fraudStatus", in.fraud() == null ? null : in.fraud().status());
        s.put("policyVersion", props.policyVersion());
        s.put("engineVersion", DecisionEngine.ENGINE_VERSION);
        return s;
    }

    private boolean isStale(DecisionRun r) {
        if (!"COMPLETED".equals(r.getStatus()) || r.getInputsSnapshot() == null) return false;
        Inputs now = data.load(r.getChequeId());
        JsonNode s = mapper.readTree(r.getInputsSnapshot());
        return !Objects.equals(text(s, "m5RunId"), now.m5() == null ? null : now.m5().runId().toString())
                || !Objects.equals(text(s, "fraudRunId"), now.fraud() == null ? null : now.fraud().runId().toString())
                || !sameInstant(text(s, "ocrProcessedAt"), now.currentOcrProcessedAt())
                || !sameInstant(text(s, "latestConfirmationAt"), now.latestConfirmationAt());
    }

    private static String text(JsonNode n, String f) { JsonNode v = n.get(f); return v == null || v.isNull() ? null : v.asString(); }

    private static boolean sameInstant(String stored, OffsetDateTime current) {
        if (stored == null || current == null) return stored == null && current == null;
        return OffsetDateTime.parse(stored).toInstant().equals(current.toInstant());
    }

    private DecisionView view(DecisionRun r, boolean stale) {
        boolean failed = "FAILED".equals(r.getStatus());
        return new DecisionView(r.getChequeId(), r.getRunNumber(), r.getStatus(), failed ? Recommendation.MANUAL_REVIEW.name() : r.getRecommendation(),
                failed ? RiskCategory.NOT_ASSESSABLE.name() : r.getRiskCategory(), r.getDecidingGate(), r.getDecisionMode(), r.getPolicyVersion(), r.getEngineVersion(),
                json(r.getReasons()), json(r.getEvidenceStatus()), json(r.getLimitations()), r.getErrorCode(), stale, r.getCompletedAt(), DecisionDtos.NOTICE);
    }

    private JsonNode json(String s) { return s == null ? null : mapper.readTree(s); }

    private void auditView(UUID chequeId, String username, String ip) {
        users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).ifPresent(u -> audit.save(new AuditLog("CHEQUE", chequeId, "DECISION_VIEWED", u.getId(), null, ip)));
    }

    /** Hash of everything that shapes a decision: the M8 policy and the M6/M7 flags and thresholds in force. */
    private String configHash() {
        try {
            String s = mapper.writeValueAsString(props) + "|" + mapper.writeValueAsString(fraudProps);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
