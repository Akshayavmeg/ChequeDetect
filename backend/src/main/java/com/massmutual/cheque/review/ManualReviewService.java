package com.massmutual.cheque.review;

import com.massmutual.cheque.decision.DecisionProperties;
import com.massmutual.cheque.decision.DecisionService;
import com.massmutual.cheque.dto.ConfirmationDtos.ConfirmationsResponse;
import com.massmutual.cheque.dto.ConfirmationDtos.FieldState;
import com.massmutual.cheque.dto.ValidationRunResponse;
import com.massmutual.cheque.dualocr.DualOcrService;
import com.massmutual.cheque.enhance.EnhanceService;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.fielddetect.FieldDetectService;
import com.massmutual.cheque.fraud.FraudAnalysisService;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.review.ReviewDtos.CaseDetail;
import com.massmutual.cheque.review.ReviewDtos.CaseSummary;
import com.massmutual.cheque.review.ReviewDtos.Event;
import com.massmutual.cheque.review.ReviewDtos.Freshness;
import com.massmutual.cheque.review.ReviewDtos.Suggested;
import com.massmutual.cheque.service.OcrService;
import com.massmutual.cheque.validation.ConfirmationService;
import com.massmutual.cheque.validation.ConfirmationStatus;
import com.massmutual.cheque.validation.ValidationService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * M9 manual review. A review case is a human reviewer's workspace around ONE cheque: queue, claim, evidence, disputes, notes, outcome, full history. It aggregates the existing
 * OCR, Dual-OCR, enhancement, field-detection, confirmation, M5 validation, M6/M7 fraud-anomaly and M8 decision data READ-ONLY and never changes them. Recording an outcome only
 * records the reviewer's assessment: no approval, rejection, payment or account action exists anywhere. Every action is authenticated and audited (ids and codes, never cheque values).
 * REVIEWED_NO_CONCERN is refused unless the validation is fresh and not critical, all required operator confirmations hold a value, no field is disputed and (when the decision
 * engine is on) its latest recommendation is not stale: stale evidence is never treated as fresh and no existing validation requirement is bypassed.
 */
@Service
public class ManualReviewService {
    public static final Set<String> OUTCOMES = Set.of("REVIEWED_NO_CONCERN", "CONCERN_RECORDED", "ESCALATED", "UNRESOLVED_DISPUTED", "APPROVED", "REJECTED", "RETURNED_FOR_CORRECTION");
    static final Set<String> REASONS = Set.of("OPERATOR_REFERRAL", "REVIEWER_OPENED", "VALIDATION_FLAG", "DECISION_RECOMMENDATION", "OCR_REVIEW_RECOMMENDED", "OTHER");
    static final Set<String> DISPUTE_REASONS = Set.of("OCR_DISAGREEMENT", "DETECTION_MISSED", "ILLEGIBLE", "VALUE_MISMATCH", "OTHER");
    static final Set<String> RESOLUTIONS = Set.of("RESOLVED_BY_CONFIRMATION", "ACCEPTED_AS_UNREADABLE", "ESCALATED");
    static final Set<String> FIELDS = Set.of("bank_name", "cheque_number", "date", "payee", "amount_figures", "amount_words", "ifsc", "account_number");

    private final ManualReviewCaseRepository cases;
    private final ManualReviewEventRepository events;
    private final ChequeRepository cheques;
    private final OcrExtractionRepository extractions;
    private final UserRepository users;
    private final AuditLogRepository audit;
    private final ObjectMapper mapper;
    private final OcrService ocr;
    private final DualOcrService dual;
    private final EnhanceService enhance;
    private final FieldDetectService detect;
    private final ConfirmationService confirmations;
    private final ValidationService validation;
    private final DecisionService decision;
    private final DecisionProperties decisionProps;
    private final FraudAnalysisService fraud;
    private final PlatformTransactionManager tx;

    public ManualReviewService(ManualReviewCaseRepository cases, ManualReviewEventRepository events, ChequeRepository cheques, OcrExtractionRepository extractions, UserRepository users,
            AuditLogRepository audit, ObjectMapper mapper, OcrService ocr, DualOcrService dual, EnhanceService enhance, FieldDetectService detect, ConfirmationService confirmations,
            ValidationService validation, DecisionService decision, DecisionProperties decisionProps, FraudAnalysisService fraud, PlatformTransactionManager tx) {
        this.cases = cases; this.events = events; this.cheques = cheques; this.extractions = extractions; this.users = users; this.audit = audit; this.mapper = mapper; this.ocr = ocr;
        this.dual = dual; this.enhance = enhance; this.detect = detect; this.confirmations = confirmations; this.validation = validation; this.decision = decision;
        this.decisionProps = decisionProps; this.fraud = fraud; this.tx = tx;
    }

    // ---- queue ---------------------------------------------------------------------------------------------------------------------------------
    @Transactional(readOnly = true)
    public List<CaseSummary> list(String status, boolean mine, String username, int page, int size) {
        User u = user(username);
        PageRequest pr = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100));
        Page<ManualReviewCase> p;
        if (status == null || status.isBlank()) p = cases.findAllByOrderByOpenedAtDesc(pr);
        else if (!Set.of(ManualReviewCase.PENDING, ManualReviewCase.IN_REVIEW, ManualReviewCase.COMPLETED).contains(status)) throw bad("REVIEW_STATUS_INVALID", "Unknown status.");
        else p = mine ? cases.findByStatusAndAssignedToOrderByOpenedAtAsc(status, u.getId(), pr) : cases.findByStatusOrderByOpenedAtAsc(status, pr);
        return p.stream().filter(k -> cheques.existsById(k.getChequeId())).map(this::summary).toList(); // a deleted cheque's case leaves the queue
    }

    /** Cheques with finished OCR and no open case, with the reasons a person might want to look (read-only suggestions; nothing is opened automatically). */
    @Transactional(readOnly = true)
    public List<Suggested> suggested() {
        List<Suggested> out = new ArrayList<>();
        for (Cheque c : cheques.findAll(PageRequest.of(0, 200, org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "uploadedAt")))) {
            if (!"OCR_COMPLETED".equals(c.getStatus()) || cases.findFirstByChequeIdAndStatusNot(c.getId(), ManualReviewCase.COMPLETED).isPresent()) continue;
            List<String> why = new ArrayList<>();
            extractions.findByChequeId(c.getId()).ifPresent(e -> { if (Boolean.TRUE.equals(e.getManualReviewRecommended())) why.add("OCR_REVIEW_RECOMMENDED"); });
            ValidationRunResponse v = validation.latest(c.getId());
            if (Boolean.TRUE.equals(v.manualReviewRequired())) why.add("VALIDATION_FLAG");
            if (Boolean.TRUE.equals(v.criticalFailure())) why.add("VALIDATION_CRITICAL_FAILURE");
            if ("NOT_RUN".equals(v.status())) why.add("VALIDATION_NOT_RUN");
            if (Boolean.TRUE.equals(v.stale())) why.add("VALIDATION_STALE");
            if (!why.isEmpty()) out.add(new Suggested(c.getId(), c.getOriginalFilename(), c.getUploadedAt(), why));
        }
        return out;
    }

    /** The id of the open (not completed) case of a cheque, if any. */
    @Transactional(readOnly = true)
    public java.util.Optional<UUID> openCaseId(UUID chequeId) {
        return cases.findFirstByChequeIdAndStatusNot(chequeId, ManualReviewCase.COMPLETED).map(ManualReviewCase::getId);
    }

    // ---- case lifecycle ------------------------------------------------------------------------------------------------------------------------
    @Transactional
    public CaseSummary open(UUID chequeId, String reason, String username, String ip) {
        User u = user(username);
        String r = reason == null || reason.isBlank() ? (u.getRole() == Role.OPERATOR ? "OPERATOR_REFERRAL" : "REVIEWER_OPENED") : reason;
        if (!REASONS.contains(r)) throw bad("REVIEW_REASON_INVALID", "Unknown reason.");
        Cheque c = cheque(chequeId);
        if (!"OCR_COMPLETED".equals(c.getStatus())) throw new ApiException(HttpStatus.CONFLICT, "OCR_NOT_COMPLETED", "OCR has not completed for this cheque.");
        if (cases.findFirstByChequeIdAndStatusNot(chequeId, ManualReviewCase.COMPLETED).isPresent()) throw new ApiException(HttpStatus.CONFLICT, "REVIEW_ALREADY_OPEN", "This cheque already has an open review case.");
        int number = cases.findFirstByChequeIdOrderByCaseNumberDesc(chequeId).map(x -> x.getCaseNumber() + 1).orElse(1);
        ManualReviewCase k = cases.saveAndFlush(new ManualReviewCase(chequeId, number, r, u.getId()));
        event(k, "OPENED", u, Map.of("reason", r, "caseNumber", number));
        audit.save(new AuditLog("CHEQUE", chequeId, "MANUAL_REVIEW_OPENED", u.getId(), "{\"caseNumber\":%d,\"reason\":\"%s\"}".formatted(number, r), ip));
        return summary(k);
    }

    @Transactional
    public CaseSummary claim(UUID caseId, String username, String ip) {
        User u = reviewer(username);
        ManualReviewCase k = get(caseId);
        if (!ManualReviewCase.PENDING.equals(k.getStatus())) throw new ApiException(HttpStatus.CONFLICT, "REVIEW_NOT_PENDING", "Only a pending case can be claimed.");
        k.claim(u.getId());
        save(k);
        event(k, "CLAIMED", u, Map.of());
        audit.save(new AuditLog("CHEQUE", k.getChequeId(), "MANUAL_REVIEW_CLAIMED", u.getId(), "{\"caseNumber\":%d}".formatted(k.getCaseNumber()), ip));
        return summary(k);
    }

    @Transactional
    public CaseSummary release(UUID caseId, String username, String ip) {
        User u = reviewer(username);
        ManualReviewCase k = get(caseId);
        requireInReviewOwner(k, u);
        k.release();
        save(k);
        event(k, "RELEASED", u, Map.of());
        audit.save(new AuditLog("CHEQUE", k.getChequeId(), "MANUAL_REVIEW_RELEASED", u.getId(), "{\"caseNumber\":%d}".formatted(k.getCaseNumber()), ip));
        return summary(k);
    }

    /** Administrator assigns (or reassigns) an open case to a named reviewer. The case ends IN_REVIEW with that reviewer as assignee; history keeps who did it. */
    @Transactional
    public CaseSummary assign(UUID caseId, String assigneeName, String username, String ip) {
        User admin = user(username);
        if (admin.getRole() != Role.ADMIN) throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Only an administrator can assign a case.");
        ManualReviewCase k = get(caseId);
        if (ManualReviewCase.COMPLETED.equals(k.getStatus())) throw new ApiException(HttpStatus.CONFLICT, "REVIEW_COMPLETED", "A completed case cannot be reassigned.");
        User target = users.findByUsernameIgnoreCaseOrEmailIgnoreCase(assigneeName == null ? "" : assigneeName, assigneeName == null ? "" : assigneeName)
                .filter(u -> u.getRole() == Role.REVIEWER).orElseThrow(() -> bad("ASSIGNEE_INVALID", "The assignee must be an existing reviewer."));
        if (ManualReviewCase.IN_REVIEW.equals(k.getStatus())) k.release();
        k.claim(target.getId());
        save(k);
        event(k, "ASSIGNED", admin, Map.of("assignee", target.getUsername()));
        audit.save(new AuditLog("CHEQUE", k.getChequeId(), "MANUAL_REVIEW_ASSIGNED", admin.getId(), "{\"caseNumber\":%d}".formatted(k.getCaseNumber()), ip));
        return summary(k);
    }

    @Transactional
    public CaseSummary note(UUID caseId, String text, String username, String ip) {
        User u = reviewer(username);
        ManualReviewCase k = get(caseId);
        requireInReviewOwner(k, u);
        if (text == null || text.isBlank() || text.length() > 500) throw bad("REVIEW_NOTE_INVALID", "A note of 1 to 500 characters is required.");
        event(k, "NOTE", u, Map.of("note", text.strip()));
        audit.save(new AuditLog("CHEQUE", k.getChequeId(), "MANUAL_REVIEW_NOTE", u.getId(), "{\"caseNumber\":%d,\"length\":%d}".formatted(k.getCaseNumber(), text.strip().length()), ip)); // the note lives in the event row, not in the audit log
        return summary(k);
    }

    @Transactional
    public CaseSummary dispute(UUID caseId, String field, String reason, String username, String ip) {
        User u = reviewer(username);
        ManualReviewCase k = get(caseId);
        requireInReviewOwner(k, u);
        if (field == null || !FIELDS.contains(field)) throw bad("REVIEW_FIELD_INVALID", "Unknown field.");
        if (reason == null || !DISPUTE_REASONS.contains(reason)) throw bad("REVIEW_DISPUTE_REASON_INVALID", "Unknown dispute reason.");
        if (openDisputes(k).contains(field)) throw new ApiException(HttpStatus.CONFLICT, "FIELD_ALREADY_DISPUTED", "This field is already disputed.");
        event(k, "FIELD_DISPUTED", u, Map.of("field", field, "reason", reason));
        audit.save(new AuditLog("CHEQUE", k.getChequeId(), "MANUAL_REVIEW_FIELD_DISPUTED", u.getId(), "{\"caseNumber\":%d,\"field\":\"%s\",\"reason\":\"%s\"}".formatted(k.getCaseNumber(), field, reason), ip));
        return summary(k);
    }

    @Transactional
    public CaseSummary resolveDispute(UUID caseId, String field, String resolution, String username, String ip) {
        User u = reviewer(username);
        ManualReviewCase k = get(caseId);
        requireInReviewOwner(k, u);
        if (resolution == null || !RESOLUTIONS.contains(resolution)) throw bad("REVIEW_RESOLUTION_INVALID", "Unknown resolution.");
        if (!openDisputes(k).contains(field)) throw new ApiException(HttpStatus.CONFLICT, "FIELD_NOT_DISPUTED", "This field has no open dispute.");
        event(k, "FIELD_DISPUTE_RESOLVED", u, Map.of("field", field, "resolution", resolution));
        audit.save(new AuditLog("CHEQUE", k.getChequeId(), "MANUAL_REVIEW_DISPUTE_RESOLVED", u.getId(), "{\"caseNumber\":%d,\"field\":\"%s\",\"resolution\":\"%s\"}".formatted(k.getCaseNumber(), field, resolution), ip));
        return summary(k);
    }

    public CaseSummary complete(UUID caseId, String outcome, String comment, Integer expectedVersion, String username, String ip) {
        User u = reviewer(username);
        ManualReviewCase k0 = get(caseId);
        requireInReviewOwner(k0, u);
        if (outcome == null || !OUTCOMES.contains(outcome)) throw bad("REVIEW_OUTCOME_INVALID", "Unknown outcome.");
        if (comment != null && comment.length() > 1000) throw bad("REVIEW_COMMENT_INVALID", "The comment is limited to 1000 characters.");
        if (expectedVersion != null && expectedVersion != k0.getVersion()) throw new ApiException(HttpStatus.CONFLICT, "REVIEW_CONFLICT", "The case was changed by someone else. Reload and try again.");
        Freshness f = freshness(k0); // read outside the write transaction: an unavailable section must not poison it
        if (("REVIEWED_NO_CONCERN".equals(outcome) || "APPROVED".equals(outcome)) && !f.noConcernAllowed()) { // approving never skips the M9 preconditions
            throw new ApiException(HttpStatus.CONFLICT, "REVIEW_PRECONDITIONS_NOT_MET", ("APPROVED".equals(outcome) ? "Approval" : "No-concern") + " cannot be recorded: " + String.join(", ", f.blockers()));
        }
        if ("REJECTED".equals(outcome) && (comment == null || comment.isBlank())) throw bad("REJECTION_REASON_REQUIRED", "A reason is required to reject a cheque.");
        if ("RETURNED_FOR_CORRECTION".equals(outcome) && (comment == null || comment.isBlank())) throw bad("RETURN_REASON_REQUIRED", "Say what the operator must correct.");
        if ("UNRESOLVED_DISPUTED".equals(outcome) && f.openDisputes().isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "NO_OPEN_DISPUTE", "UNRESOLVED_DISPUTED needs at least one open dispute.");
        String snapshot = mapper.writeValueAsString(evidenceSnapshot(f));
        return new TransactionTemplate(tx).execute(st -> {
            ManualReviewCase k = get(caseId); // reload: the case may have changed while the evidence was read
            requireInReviewOwner(k, u);
            if (k.getVersion() != k0.getVersion()) throw new ApiException(HttpStatus.CONFLICT, "REVIEW_CONFLICT", "The case was changed by someone else. Reload and try again.");
            k.complete(u.getId(), outcome, comment == null || comment.isBlank() ? null : comment.strip(), snapshot);
            save(k);
            event(k, "COMPLETED", u, Map.of("outcome", outcome));
            audit.save(new AuditLog("CHEQUE", k.getChequeId(), "MANUAL_REVIEW_COMPLETED", u.getId(), "{\"caseNumber\":%d,\"outcome\":\"%s\"}".formatted(k.getCaseNumber(), outcome), ip));
            return summary(k);
        });
    }

    // ---- detail --------------------------------------------------------------------------------------------------------------------------------
    /** Deliberately NOT one transaction: a section that throws (for example a cheque with no OCR row) would otherwise mark the whole call rollback-only and turn into a 500. */
    public CaseDetail detail(UUID caseId, String username, String ip) {
        User u = user(username);
        ManualReviewCase k = get(caseId);
        UUID id = k.getChequeId();
        audit.save(new AuditLog("CHEQUE", id, "MANUAL_REVIEW_VIEWED", u.getId(), "{\"caseNumber\":%d}".formatted(k.getCaseNumber()), ip));
        Map<String, String> errs = new LinkedHashMap<>();
        Cheque c = cheque(id);
        JsonNode cheque = mapper.valueToTree(Map.of("chequeId", id, "file", c.getOriginalFilename(), "contentType", c.getContentType(), "uploadedAt", String.valueOf(c.getUploadedAt()), "status", c.getStatus(), "imageEndpoint", "/api/v1/cheques/" + id + "/image"));
        return new CaseDetail(summary(k), eventViews(k), freshness(k), cheque,
                section("ocr", () -> ocr.result(id), errs), section("dualOcr", () -> dual.latest(id), errs), section("enhancement", () -> enhance.latest(id), errs), section("fieldDetection", () -> detect.latest(id), errs),
                section("confirmations", () -> confirmations.get(id), errs), section("validation", () -> validation.latest(id), errs), section("decision", () -> decision.latest(id, username, ip), errs),
                section("fraud", () -> fraud.latest(id, username, ip), errs), errs, ReviewDtos.NOTICE);
    }

    private JsonNode section(String name, Supplier<Object> s, Map<String, String> errs) {
        try { return mapper.valueToTree(s.get()); }
        catch (ApiException e) { errs.put(name, e.getErrorCode()); return null; }
        catch (RuntimeException e) { errs.put(name, "UNAVAILABLE"); return null; }
    }

    // ---- freshness and preconditions ---------------------------------------------------------------------------------------------------------
    Freshness freshness(ManualReviewCase k) {
        UUID id = k.getChequeId();
        List<String> blockers = new ArrayList<>();
        ValidationRunResponse v = validation.latest(id);
        boolean fresh = "COMPLETED".equals(v.status()) && !Boolean.TRUE.equals(v.stale());
        if ("NOT_RUN".equals(v.status())) blockers.add("VALIDATION_NOT_RUN");
        else if (!"COMPLETED".equals(v.status())) blockers.add("VALIDATION_NOT_COMPLETED");
        else if (Boolean.TRUE.equals(v.stale())) blockers.add("VALIDATION_STALE");
        if (Boolean.TRUE.equals(v.criticalFailure())) blockers.add("VALIDATION_CRITICAL_FAILURE");
        List<String> missing = new ArrayList<>();
        try {
            ConfirmationsResponse cr = confirmations.get(id);
            for (String req : decisionProps.requiredConfirmations()) {
                FieldState fs = cr.fields().stream().filter(x -> x.field().equals(req)).findFirst().orElse(null);
                if (fs == null || fs.current() == null || !ConfirmationStatus.valueOf(fs.current().status()).hasValue()) missing.add(req);
            }
        } catch (ApiException e) { missing.addAll(decisionProps.requiredConfirmations()); }
        if (!missing.isEmpty()) blockers.add("CONFIRMATIONS_MISSING");
        List<String> disputes = new ArrayList<>(openDisputes(k));
        if (!disputes.isEmpty()) blockers.add("OPEN_FIELD_DISPUTES");
        Boolean decisionFresh = null;
        if (decisionProps.enabled()) {
            try {
                var d = decision.latest(id, "system", null);
                if (d != null && !"NOT_RUN".equals(d.status())) { decisionFresh = !Boolean.TRUE.equals(d.stale()); if (!decisionFresh) blockers.add("DECISION_STALE"); }
            } catch (RuntimeException e) { /* decision unavailable: shown in the detail's section errors, not a blocker by itself */ }
        }
        return new Freshness(fresh, v.status(), v.criticalFailure(), decisionFresh, missing, disputes, blockers.isEmpty(), blockers);
    }

    private Map<String, Object> evidenceSnapshot(Freshness f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("validationStatus", f.validationStatus()); m.put("validationFresh", f.validationFresh()); m.put("validationCriticalFailure", f.validationCriticalFailure());
        m.put("decisionFresh", f.decisionFresh()); m.put("missingConfirmations", f.missingConfirmations()); m.put("openDisputes", f.openDisputes()); m.put("blockersAtCompletion", f.blockers());
        return m; // statuses and codes only: never cheque values
    }

    private Set<String> openDisputes(ManualReviewCase k) {
        Map<String, Boolean> open = new LinkedHashMap<>();
        for (ManualReviewEvent e : events.findByCaseIdOrderByCreatedAtAsc(k.getId())) {
            if (!e.getEventType().startsWith("FIELD_DISPUTE")) continue;
            String f = mapper.readTree(e.getDetail()).get("field").asString();
            open.put(f, "FIELD_DISPUTED".equals(e.getEventType()));
        }
        Set<String> out = new java.util.TreeSet<>();
        open.forEach((f, o) -> { if (o) out.add(f); });
        return out;
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------------------------------------
    private void save(ManualReviewCase k) {
        try { cases.saveAndFlush(k); }
        catch (OptimisticLockingFailureException e) { throw new ApiException(HttpStatus.CONFLICT, "REVIEW_CONFLICT", "The case was changed by someone else. Reload and try again."); }
    }

    private void event(ManualReviewCase k, String type, User u, Map<String, Object> detail) {
        events.save(new ManualReviewEvent(k.getId(), k.getChequeId(), type, u.getId(), mapper.writeValueAsString(detail)));
    }

    private void requireInReviewOwner(ManualReviewCase k, User u) {
        if (!ManualReviewCase.IN_REVIEW.equals(k.getStatus())) throw new ApiException(HttpStatus.CONFLICT, "REVIEW_NOT_IN_REVIEW", "The case is not in review.");
        if (!u.getId().equals(k.getAssignedTo())) throw new ApiException(HttpStatus.FORBIDDEN, "REVIEW_NOT_ASSIGNEE", "Only the assigned reviewer can do this.");
    }

    private ManualReviewCase get(UUID id) { return cases.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Review case not found.")); }

    private Cheque cheque(UUID id) { return cheques.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Cheque not found.")); }

    private User user(String username) { return users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow(() -> new InvalidCredentialsException("Unknown user.")); }

    private User reviewer(String username) {
        User u = user(username);
        if (u.getRole() != Role.REVIEWER) throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Only a reviewer can work a review case.");
        return u;
    }

    private static ApiException bad(String code, String msg) { return new ApiException(HttpStatus.BAD_REQUEST, code, msg); }

    private CaseSummary summary(ManualReviewCase k) {
        Cheque c = cheques.findById(k.getChequeId()).orElse(null);
        return new CaseSummary(k.getId(), k.getChequeId(), c == null ? null : c.getOriginalFilename(), k.getCaseNumber(), k.getStatus(), k.getOpenedReason(), name(k.getOpenedBy()), k.getOpenedAt(),
                k.getAssignedTo() == null ? null : name(k.getAssignedTo()), k.getAssignedAt(), k.getOutcome(), k.getCompletedAt(), k.getVersion());
    }

    private List<Event> eventViews(ManualReviewCase k) {
        return events.findByCaseIdOrderByCreatedAtAsc(k.getId()).stream().map(e -> new Event(e.getEventType(), name(e.getActorId()), e.getCreatedAt(), e.getDetail() == null ? null : mapper.readTree(e.getDetail()))).toList();
    }

    private String name(UUID id) { return users.findById(id).map(User::getUsername).orElse("unknown"); }
}
